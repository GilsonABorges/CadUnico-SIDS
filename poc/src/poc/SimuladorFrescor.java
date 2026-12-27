package poc;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Experimento A: simulacao de eventos discretos do ano de 2026.
 *
 * Gera as alteracoes do cadastro nos dias uteis, com volumes sorteados dos
 * relatorios P098 e P198, e as atualizacoes por integracao de dados dentro de
 * cada janela de indisponibilidade. Para cada alteracao, calcula o tempo ate
 * ela ficar disponivel ao consumidor em cada mecanismo de integracao.
 *
 * Premissas declaradas (parametros, nao dados medidos):
 *  - horario de atendimento: 8h as 18h, com horarios uniformes;
 *  - feriados nao sao modelados;
 *  - atraso entre a extracao e o dado disponivel no SIDS-DF no lote: 0, 7 e 15 dias
 *    (nao documentado nas fontes, por isso tratado como analise de sensibilidade);
 *  - arquivo diario de alteracoes: corte as 23h e dado disponivel as 6h do dia seguinte;
 *  - API: disponivel o tempo todo, ou indisponivel durante a janela de extracao.
 */
public final class SimuladorFrescor {

    /** Histograma com resolucao de 0,01 dia (cerca de 15 minutos), ate 120 dias. */
    static final class Histograma {
        final long[] bins = new long[12001];
        long n = 0, ateUmDia = 0;
        double soma = 0, min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
        void add(double v) {
            if (Double.isNaN(v)) return;
            n++; soma += v; min = Math.min(min, v); max = Math.max(max, v);
            if (v <= 1.0) ateUmDia++;
            bins[(int) Math.min(bins.length - 1, Math.round(v * 100))]++;
        }
        double percentil(double p) {
            long alvo = (long) Math.ceil(p / 100.0 * n);
            long acum = 0;
            for (int i = 0; i < bins.length; i++) { acum += bins[i]; if (acum >= alvo) return i / 100.0; }
            return max;
        }
    }

    record Alteracao(LocalDateTime instante, int familia) {}

    private final Random rnd;

    public SimuladorFrescor(long semente) {
        this.rnd = new Random(semente);
    }

    private boolean dentroDeJanela(LocalDateTime t) {
        for (LocalDate e : Dados.EXTRACOES_2026) {
            if (!t.isBefore(Dados.inicioJanela(e)) && t.isBefore(Dados.fimJanela(e))) return true;
        }
        return false;
    }

    /** Gera as alteracoes de 2026 ate o corte da ultima extracao do ano. */
    List<Alteracao> gerarAlteracoes() {
        List<Alteracao> lista = new ArrayList<>();
        LocalDateTime ultimoCorte = Dados.inicioJanela(Dados.EXTRACOES_2026.get(Dados.EXTRACOES_2026.size() - 1));
        LocalDate d = LocalDate.of(2026, 1, 1);
        while (d.isBefore(ultimoCorte.toLocalDate())) {
            boolean util = d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY;
            if (util) {
                int n = Dados.ATENDIMENTOS_DIA_UTIL[rnd.nextInt(Dados.ATENDIMENTOS_DIA_UTIL.length)];
                for (int i = 0; i < n; i++) {
                    LocalDateTime t = d.atTime(8, 0).plusSeconds(rnd.nextInt(10 * 3600));
                    if (!dentroDeJanela(t) && t.isBefore(ultimoCorte)) lista.add(new Alteracao(t, rnd.nextInt(Dados.FAMILIAS_DF)));
                }
            }
            d = d.plusDays(1);
        }
        // atualizacoes por integracao de dados, dentro de cada janela (exceto a ultima, fora do periodo)
        for (int k = 0; k < Dados.EXTRACOES_2026.size() - 1; k++) {
            LocalDate e = Dados.EXTRACOES_2026.get(k);
            LocalDateTime ini = Dados.inicioJanela(e);
            long seg = Duration.between(ini, Dados.fimJanela(e)).getSeconds();
            int n = Dados.INTEGRACAO_POR_JANELA[rnd.nextInt(Dados.INTEGRACAO_POR_JANELA.length)];
            for (int i = 0; i < n; i++) lista.add(new Alteracao(ini.plusSeconds((long) (rnd.nextDouble() * seg)), rnd.nextInt(Dados.FAMILIAS_DF)));
        }
        return lista;
    }

    /** Lote mensal: entra na primeira extracao cujo corte (inicio da janela) e posterior a alteracao. */
    static double diasLote(LocalDateTime t, int atrasoDias) {
        for (LocalDate e : Dados.EXTRACOES_2026) {
            LocalDateTime corte = Dados.inicioJanela(e);
            if (t.isBefore(corte)) {
                LocalDateTime disponivel = corte.plusDays(atrasoDias);
                return Duration.between(t, disponivel).toMinutes() / 1440.0;
            }
        }
        return Double.NaN;
    }

    /** Arquivo diario de alteracoes: corte as 23h, disponivel as 6h do dia seguinte. */
    static double diasDiario(LocalDateTime t) {
        LocalDateTime corte = t.toLocalDate().atTime(23, 0);
        if (!t.isBefore(corte)) corte = corte.plusDays(1);
        LocalDateTime disponivel = corte.toLocalDate().plusDays(1).atTime(6, 0);
        return Duration.between(t, disponivel).toMinutes() / 1440.0;
    }

    /** Consulta por API: imediata, ou ao fim da janela se a API ficar indisponivel nela. */
    double diasApi(LocalDateTime t, boolean indisponivelNaJanela) {
        if (!indisponivelNaJanela) return 0.0;
        for (LocalDate e : Dados.EXTRACOES_2026) {
            if (!t.isBefore(Dados.inicioJanela(e)) && t.isBefore(Dados.fimJanela(e))) {
                return Duration.between(t, Dados.fimJanela(e)).toMinutes() / 1440.0;
            }
        }
        return 0.0;
    }


    /** Ultimo corte (inicio de janela) cujo dado ja esta disponivel no instante t, dado o atraso. */
    static LocalDateTime ultimoCorteVisivel(LocalDateTime t, int atrasoDias) {
        LocalDateTime ultimo = null;
        for (LocalDate e : Dados.EXTRACOES_2026) {
            LocalDateTime c = Dados.inicioJanela(e);
            if (!c.plusDays(atrasoDias).isAfter(t)) ultimo = c;
        }
        return ultimo;
    }

    /**
     * Percentual de familias da base local com alguma alteracao ainda nao refletida,
     * medido ao meio-dia de cada dia util, entre a primeira e a ultima extracao do ano.
     */
    static double[] percentualBaseDesatualizada(List<Alteracao> alt, int atrasoDias, boolean diario) {
        List<Alteracao> ord = new ArrayList<>(alt);
        ord.sort(java.util.Comparator.comparing(Alteracao::instante));
        List<Double> medidas = new ArrayList<>();
        LocalDate d = Dados.EXTRACOES_2026.get(0).plusDays(3 + atrasoDias);
        LocalDate fim = Dados.EXTRACOES_2026.get(Dados.EXTRACOES_2026.size() - 1).minusDays(1);
        java.util.BitSet marcadas = new java.util.BitSet(Dados.FAMILIAS_DF);
        while (d.isBefore(fim)) {
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) {
                LocalDateTime t = d.atTime(12, 0);
                LocalDateTime desde = diario ? d.minusDays(1).atTime(23, 0) : ultimoCorteVisivel(t, atrasoDias);
                if (desde != null) {
                    marcadas.clear();
                    for (Alteracao a : ord) {
                        if (a.instante().isBefore(desde)) continue;
                        if (!a.instante().isBefore(t)) break;
                        marcadas.set(a.familia());
                    }
                    medidas.add(100.0 * marcadas.cardinality() / Dados.FAMILIAS_DF);
                }
            }
            d = d.plusDays(1);
        }
        return medidas.stream().mapToDouble(Double::doubleValue).toArray();
    }

    /** Executa varias rodadas e grava frescor.csv. */
    public static void executar(Path pasta, int rodadas, long semente) throws IOException {
        Files.createDirectories(pasta);
        String[] nomes = {"lote_atraso_0d", "lote_atraso_7d", "lote_atraso_15d", "arquivo_diario",
                "api_sempre_disponivel", "api_indisponivel_na_janela"};
        Histograma[] h = new Histograma[nomes.length];
        for (int i = 0; i < nomes.length; i++) h[i] = new Histograma();
        long totalAlteracoes = 0;

        for (int r = 0; r < rodadas; r++) {
            SimuladorFrescor sim = new SimuladorFrescor(semente + r);
            List<Alteracao> alt = sim.gerarAlteracoes();
            totalAlteracoes += alt.size();
            for (Alteracao a : alt) {
                h[0].add(diasLote(a.instante(), 0));
                h[1].add(diasLote(a.instante(), 7));
                h[2].add(diasLote(a.instante(), 15));
                h[3].add(diasDiario(a.instante()));
                h[4].add(sim.diasApi(a.instante(), false));
                h[5].add(sim.diasApi(a.instante(), true));
            }
        }

        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(pasta.resolve("frescor.csv")))) {
            out.println("mecanismo;alteracoes;minimo_dias;mediana_dias;media_dias;p95_dias;maximo_dias;percentual_ate_1_dia");
            for (int i = 0; i < nomes.length; i++) {
                Histograma x = h[i];
                out.println(String.join(";", nomes[i], String.valueOf(x.n),
                        Estatistica.f(x.min), Estatistica.f(x.percentil(50)), Estatistica.f(x.soma / x.n),
                        Estatistica.f(x.percentil(95)), Estatistica.f(x.max), Estatistica.f(100.0 * x.ateUmDia / x.n)));
            }
        }
        SimuladorFrescor s0 = new SimuladorFrescor(semente);
        List<Alteracao> alt0 = s0.gerarAlteracoes();
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(pasta.resolve("frescor_base_local.csv")))) {
            out.println("mecanismo;medicoes;media_pct_familias_desatualizadas;p95_pct;maximo_pct");
            Object[][] casos = {{"lote_atraso_0d", 0, false}, {"lote_atraso_7d", 7, false}, {"lote_atraso_15d", 15, false}, {"arquivo_diario", 0, true}};
            for (Object[] c : casos) {
                double[] o = Estatistica.ordenar(percentualBaseDesatualizada(alt0, (Integer) c[1], (Boolean) c[2]));
                out.println(String.join(";", (String) c[0], String.valueOf(o.length), Estatistica.f(Estatistica.media(o)),
                        Estatistica.f(Estatistica.percentil(o, 95)), Estatistica.f(o[o.length - 1])));
            }
        }
        System.out.printf("Experimento A concluido: %d rodadas, %d alteracoes simuladas no total.%n", rodadas, totalAlteracoes);
    }
}
