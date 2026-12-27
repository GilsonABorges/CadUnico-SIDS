package poc;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Experimento C: reconciliacao entre o lote mensal e a consulta por API.
 *
 * Usa as mesmas alteracoes do Experimento A (calendario de 2026, volumes da
 * P098 e da P198, 441 mil familias) e aplica as regras de reconciliacao da
 * proposta:
 *  - toda consulta registra a fonte (API), a versao e a data da ultima
 *    atualizacao do registro;
 *  - se a versao da API difere da base local, a divergencia e registrada e a
 *    base local nao e sobrescrita;
 *  - em cada carga do lote, a divergencia pendente e reavaliada consultando a
 *    API: se o lote ja traz a versao vigente, e consolidada; se a diferenca
 *    vem de alteracao posterior ao corte, continua pendente (nova alteracao);
 *    caso contrario, e persistente e vai para analise.
 *
 * Falha injetada: uma fracao das alteracoes nao e exportada nas extracoes
 * seguintes; o registro fica "preso" na versao anterior ate a familia ser
 * alterada de novo. Isso representa um erro de exportacao que o calendario
 * nao explica.
 *
 * Duas variantes da regra:
 *  - com a data da ultima atualizacao no contrato da API: distingue nova
 *    alteracao de divergencia persistente;
 *  - sem essa data: toda diferenca que sobra na carga e tratada como persistente.
 *
 * Premissas declaradas (parametros, nao dados medidos):
 *  - fracao de alteracoes nao exportadas: 0,5%;
 *  - uma consulta a API por atendimento, com o numero diario de atendimentos
 *    sorteado da P098 e da P198, entre 8h e 18h, fora das janelas;
 *  - cenarios de escolha da familia consultada: C1 ao acaso; C2 com 10,6% das
 *    consultas de familias alteradas nos ultimos 30 dias (proporcao de
 *    atendimentos dos CRAS do DF com encaminhamento para atualizacao cadastral,
 *    RMA 2024); C3 com 50% (teste de estresse);
 *  - a carga do lote fica disponivel 7 dias apos o corte da extracao.
 */
public final class ExperimentoReconciliacao {

    record Cenario(String nome, double fracaoRecentes) {}

    static final List<Cenario> CENARIOS = List.of(
            new Cenario("C1_ao_acaso", 0.0),
            new Cenario("C2_rma_2024", 0.106),
            new Cenario("C3_estresse", 0.5));

    static final double FRACAO_OMISSAO = 0.005;
    static final int ATRASO_CARGA_DIAS = 7;
    static final int JANELA_RECENTE_DIAS = 30;

    /** Resultado de uma rodada de um cenario. */
    static final class Resultado {
        long consultas, consultasComDivergencia, divergenciasRegistradas;
        long consolidadas;
        double somaDiasConsolidacao;
        long episodiosOmissao, episodiosDetectados;
        double somaDiasDeteccao;
        long sinalizadasComData, verdadeirasComData;
        long sinalizadasSemData, verdadeirasSemData;
    }

    private static long seg(LocalDateTime t) {
        return t.toEpochSecond(ZoneOffset.UTC);
    }

    /** Evento da linha do tempo: 0 = alteracao, 1 = consulta, 2 = carga do lote. */
    record Evento(long instante, int tipo, int indice) {}

    static Resultado rodar(long semente, Cenario c) {
        SimuladorFrescor sim = new SimuladorFrescor(semente);
        List<SimuladorFrescor.Alteracao> alteracoes = new ArrayList<>(sim.gerarAlteracoes());
        alteracoes.sort(Comparator.comparing(SimuladorFrescor.Alteracao::instante));
        Random rnd = new Random(semente * 31 + 7);

        int n = Dados.FAMILIAS_DF;
        int nAlt = alteracoes.size();
        long[] altInst = new long[nAlt];
        int[] altFam = new int[nAlt];
        boolean[] altOmitida = new boolean[nAlt];
        for (int i = 0; i < nAlt; i++) {
            altInst[i] = seg(alteracoes.get(i).instante());
            altFam[i] = alteracoes.get(i).familia();
            altOmitida[i] = rnd.nextDouble() < FRACAO_OMISSAO;
        }

        // cortes e cargas
        List<LocalDate> ext = Dados.EXTRACOES_2026;
        long[] corte = new long[ext.size()];
        long[] carga = new long[ext.size()];
        for (int k = 0; k < ext.size(); k++) {
            corte[k] = seg(Dados.inicioJanela(ext.get(k)));
            carga[k] = seg(Dados.inicioJanela(ext.get(k)).plusDays(ATRASO_CARGA_DIAS));
        }

        // consultas: dias uteis entre a primeira carga e a ultima carga, fora das janelas
        List<Long> consultas = new ArrayList<>();
        LocalDate d = Dados.inicioJanela(ext.get(0)).plusDays(ATRASO_CARGA_DIAS).toLocalDate().plusDays(1);
        LocalDate fim = Dados.inicioJanela(ext.get(ext.size() - 1)).plusDays(ATRASO_CARGA_DIAS).toLocalDate();
        while (d.isBefore(fim)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                int q = Dados.ATENDIMENTOS_DIA_UTIL[rnd.nextInt(Dados.ATENDIMENTOS_DIA_UTIL.length)];
                for (int i = 0; i < q; i++) {
                    LocalDateTime t = d.atTime(8, 0).plusSeconds(rnd.nextInt(10 * 3600));
                    if (!dentroDeJanela(t)) consultas.add(seg(t));
                }
            }
            d = d.plusDays(1);
        }
        consultas.sort(null);

        // linha do tempo
        List<Evento> ev = new ArrayList<>(nAlt + consultas.size() + 24);
        for (int i = 0; i < nAlt; i++) ev.add(new Evento(altInst[i], 0, i));
        for (int i = 0; i < consultas.size(); i++) ev.add(new Evento(consultas.get(i), 1, i));
        for (int k = 0; k < ext.size(); k++) {
            ev.add(new Evento(corte[k], 3, k));   // corte: fotografa o que sera carregado
            ev.add(new Evento(carga[k], 2, k));   // carga: lote passa a ser a base local
        }
        ev.sort(Comparator.comparingLong(Evento::instante).thenComparingInt(Evento::tipo));

        int[] versaoReal = new int[n];         // versao na fonte (o que a API devolve)
        long[] ultimaAtualizacao = new long[n];  // data da ultima atualizacao na fonte
        int[] versaoExportada = new int[n];    // versao que a extracao consegue exportar
        int[] baseLocal = new int[n];          // versao na base local do SIDS-DF
        Map<Integer, int[]> fotografias = new HashMap<>();
        int[] inicioEpisodio = new int[n];     // indice do corte em que o registro ficou preso (-1 = nao preso)
        Arrays.fill(inicioEpisodio, -1);
        boolean[] episodioDetectado = new boolean[n];

        // divergencias pendentes: familia -> instante do registro
        Map<Integer, Long> pendentesComData = new HashMap<>();
        Map<Integer, Long> pendentesSemData = new HashMap<>();
        boolean baseCarregada = false;

        // fila de alteracoes recentes (indices em ordem de tempo) para o sorteio de familias recentes
        int inicioRecentes = 0, fimRecentes = 0;

        Resultado r = new Resultado();
        for (Evento e : ev) {
            switch (e.tipo()) {
                case 0 -> {
                    int i = e.indice(), f = altFam[i];
                    versaoReal[f]++;
                    ultimaAtualizacao[f] = altInst[i];
                    if (!altOmitida[i]) versaoExportada[f] = versaoReal[f];
                    fimRecentes = i + 1;
                }
                case 3 -> {
                    int k = e.indice();
                    fotografias.put(k, versaoExportada.clone());
                    for (int f = 0; f < n; f++) {
                        boolean preso = versaoExportada[f] != versaoReal[f];
                        if (preso && inicioEpisodio[f] < 0) {
                            inicioEpisodio[f] = k;
                            episodioDetectado[f] = false;
                            r.episodiosOmissao++;
                        } else if (!preso) {
                            inicioEpisodio[f] = -1;
                        }
                    }
                }
                case 2 -> {
                    int k = e.indice();
                    int[] lote = fotografias.remove(k);
                    System.arraycopy(lote, 0, baseLocal, 0, n);
                    baseCarregada = true;
                    long agora = e.instante();
                    // regra com a data da ultima atualizacao
                    var itC = pendentesComData.entrySet().iterator();
                    while (itC.hasNext()) {
                        var p = itC.next();
                        int f = p.getKey();
                        if (baseLocal[f] == versaoReal[f]) {
                            r.consolidadas++;
                            r.somaDiasConsolidacao += (agora - p.getValue()) / 86400.0;
                            itC.remove();
                        } else if (ultimaAtualizacao[f] >= corte[k]) {
                            // nova alteracao depois do corte: continua pendente
                        } else {
                            r.sinalizadasComData++;
                            boolean verdadeira = lote[f] < versaoRealNoCorte(f, corte[k], altInst, altFam);
                            if (verdadeira) {
                                r.verdadeirasComData++;
                                if (inicioEpisodio[f] >= 0 && !episodioDetectado[f]) {
                                    episodioDetectado[f] = true;
                                    r.episodiosDetectados++;
                                    r.somaDiasDeteccao += (agora - corte[inicioEpisodio[f]]) / 86400.0;
                                }
                            }
                            itC.remove();
                        }
                    }
                    // regra sem a data: toda diferenca restante e persistente
                    var itS = pendentesSemData.entrySet().iterator();
                    while (itS.hasNext()) {
                        var p = itS.next();
                        int f = p.getKey();
                        if (baseLocal[f] != versaoReal[f]) {
                            r.sinalizadasSemData++;
                            if (lote[f] < versaoRealNoCorte(f, corte[k], altInst, altFam)) r.verdadeirasSemData++;
                        }
                        itS.remove();
                    }
                }
                case 1 -> {
                    if (!baseCarregada) break;
                    long t = e.instante();
                    while (inicioRecentes < fimRecentes && altInst[inicioRecentes] < t - JANELA_RECENTE_DIAS * 86400L) inicioRecentes++;
                    int f;
                    if (rnd.nextDouble() < c.fracaoRecentes() && inicioRecentes < fimRecentes) {
                        f = altFam[inicioRecentes + rnd.nextInt(fimRecentes - inicioRecentes)];
                    } else {
                        f = rnd.nextInt(n);
                    }
                    r.consultas++;
                    if (versaoReal[f] != baseLocal[f]) {
                        r.consultasComDivergencia++;
                        if (!pendentesComData.containsKey(f)) {
                            pendentesComData.put(f, t);
                            r.divergenciasRegistradas++;
                        }
                        pendentesSemData.putIfAbsent(f, t);
                    }
                }
                default -> { }
            }
        }
        return r;
    }

    /** Instantes das alteracoes de cada familia, em ordem, para saber a versao real no corte. */
    private static Map<Integer, long[]> historico;

    /** Versao real da familia no instante do corte (numero de alteracoes ate o corte). */
    private static int versaoRealNoCorte(int f, long corte, long[] altInst, int[] altFam) {
        long[] h = historico.get(f);
        if (h == null) return 0;
        int lo = 0, hi = h.length;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (h[mid] < corte) lo = mid + 1; else hi = mid;
        }
        return lo;
    }

    private static void montarHistorico(long[] altInst, int[] altFam) {
        Map<Integer, List<Long>> tmp = new HashMap<>();
        for (int i = 0; i < altInst.length; i++) tmp.computeIfAbsent(altFam[i], k -> new ArrayList<>()).add(altInst[i]);
        historico = new HashMap<>();
        for (var e : tmp.entrySet()) {
            long[] v = e.getValue().stream().mapToLong(Long::longValue).toArray();
            Arrays.sort(v);
            historico.put(e.getKey(), v);
        }
    }

    private static boolean dentroDeJanela(LocalDateTime t) {
        for (LocalDate e : Dados.EXTRACOES_2026) {
            if (!t.isBefore(Dados.inicioJanela(e)) && t.isBefore(Dados.fimJanela(e))) return true;
        }
        return false;
    }

    /** Executa os cenarios em varias rodadas e grava reconciliacao.csv. */
    public static void executar(Path pasta, int rodadas, long semente) throws IOException {
        Files.createDirectories(pasta);
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(pasta.resolve("reconciliacao.csv")))) {
            out.println("cenario;fracao_recentes;rodadas;consultas_media;pct_consultas_com_divergencia;"
                    + "divergencias_registradas_media;pct_consolidadas;dias_medios_ate_consolidacao;"
                    + "registros_presos_media;pct_presos_detectados;dias_medios_ate_deteccao;"
                    + "alarmes_com_data_media;pct_alarmes_verdadeiros_com_data;"
                    + "alarmes_sem_data_media;pct_alarmes_falsos_sem_data");
            for (Cenario c : CENARIOS) {
                Resultado tot = new Resultado();
                for (int k = 0; k < rodadas; k++) {
                    SimuladorFrescor simPrep = new SimuladorFrescor(semente + k);
                    List<SimuladorFrescor.Alteracao> alt = new ArrayList<>(simPrep.gerarAlteracoes());
                    alt.sort(Comparator.comparing(SimuladorFrescor.Alteracao::instante));
                    long[] ai = new long[alt.size()];
                    int[] af = new int[alt.size()];
                    for (int i = 0; i < ai.length; i++) { ai[i] = seg(alt.get(i).instante()); af[i] = alt.get(i).familia(); }
                    montarHistorico(ai, af);
                    Resultado r = rodar(semente + k, c);
                    tot.consultas += r.consultas;
                    tot.consultasComDivergencia += r.consultasComDivergencia;
                    tot.divergenciasRegistradas += r.divergenciasRegistradas;
                    tot.consolidadas += r.consolidadas;
                    tot.somaDiasConsolidacao += r.somaDiasConsolidacao;
                    tot.episodiosOmissao += r.episodiosOmissao;
                    tot.episodiosDetectados += r.episodiosDetectados;
                    tot.somaDiasDeteccao += r.somaDiasDeteccao;
                    tot.sinalizadasComData += r.sinalizadasComData;
                    tot.verdadeirasComData += r.verdadeirasComData;
                    tot.sinalizadasSemData += r.sinalizadasSemData;
                    tot.verdadeirasSemData += r.verdadeirasSemData;
                }
                double R = rodadas;
                out.println(String.join(";", c.nome(), Estatistica.f(c.fracaoRecentes()), String.valueOf(rodadas),
                        Estatistica.f(tot.consultas / R),
                        Estatistica.f(100.0 * tot.consultasComDivergencia / tot.consultas),
                        Estatistica.f(tot.divergenciasRegistradas / R),
                        Estatistica.f(100.0 * tot.consolidadas / tot.divergenciasRegistradas),
                        Estatistica.f(tot.somaDiasConsolidacao / tot.consolidadas),
                        Estatistica.f(tot.episodiosOmissao / R),
                        Estatistica.f(100.0 * tot.episodiosDetectados / tot.episodiosOmissao),
                        Estatistica.f(tot.episodiosDetectados == 0 ? Double.NaN : tot.somaDiasDeteccao / tot.episodiosDetectados),
                        Estatistica.f(tot.sinalizadasComData / R),
                        Estatistica.f(tot.sinalizadasComData == 0 ? Double.NaN : 100.0 * tot.verdadeirasComData / tot.sinalizadasComData),
                        Estatistica.f(tot.sinalizadasSemData / R),
                        Estatistica.f(tot.sinalizadasSemData == 0 ? Double.NaN : 100.0 * (tot.sinalizadasSemData - tot.verdadeirasSemData) / tot.sinalizadasSemData)));
                System.out.println("Executado " + c.nome());
            }
        }
        System.out.printf("Experimento C concluido: %d rodadas por cenario.%n", rodadas);
    }
}
