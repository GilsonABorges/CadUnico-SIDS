package poc;

import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Experimento B: desempenho, falha do provedor, cache e varios consumidores.
 *
 * Cada cenario sobe o provedor simulado e a camada de integracao, aplica carga
 * por um tempo fixo e grava uma linha em desempenho.csv.
 */
public final class ExperimentoDesempenho {

    public record Cenario(String nome, CamadaIntegracao.Modo modo, long ttlCacheMs, boolean circuitBreaker,
                   int consumidores, int rpsPorConsumidor, String falha, int limitePorConsumidor) {}

    private final Path pasta;
    private final int duracaoSeg;
    private final int familias;
    private final int alteracoesPorSegundo;
    private final double fracaoRepeticao;
    private int porta = 18000;

    public ExperimentoDesempenho(Path pasta, int duracaoSeg, int familias, int alteracoesPorSegundo, double fracaoRepeticao) {
        this.pasta = pasta;
        this.duracaoSeg = duracaoSeg;
        this.familias = familias;
        this.alteracoesPorSegundo = alteracoesPorSegundo;
        this.fracaoRepeticao = fracaoRepeticao;
    }

    public static List<Cenario> cenariosPadrao() {
        var U = CamadaIntegracao.Modo.UNICA;
        var S = CamadaIntegracao.Modo.SEPARADA;
        return List.of(
                // B1: forma de implantacao, operacao normal
                new Cenario("B1_unica_normal", U, 0, true, 1, 50, "nenhuma", 0),
                new Cenario("B1_separada_normal", S, 0, true, 1, 50, "nenhuma", 0),
                // B2: efeito do cache (prazo de validade)
                new Cenario("B2_cache_desligado", U, 0, true, 1, 50, "nenhuma", 0),
                new Cenario("B2_cache_5s", U, 5_000, true, 1, 50, "nenhuma", 0),
                new Cenario("B2_cache_30s", U, 30_000, true, 1, 50, "nenhuma", 0),
                // B3: falha do provedor
                new Cenario("B3_queda_sem_cb", U, 0, false, 1, 50, "queda", 0),
                new Cenario("B3_queda_com_cb", U, 0, true, 1, 50, "queda", 0),
                new Cenario("B3_lentidao_sem_cb", U, 0, false, 1, 50, "lentidao", 0),
                new Cenario("B3_lentidao_com_cb", U, 0, true, 1, 50, "lentidao", 0),
                new Cenario("B3_queda_separada_com_cb", S, 0, true, 1, 50, "queda", 0),
                // B4: varios consumidores internos dividindo a mesma credencial do DF,
                // com limite de 100 requisicoes/s no provedor (premissa)
                new Cenario("B4_1_consumidor", U, 0, true, 1, 20, "nenhuma", 100),
                new Cenario("B4_5_consumidores", U, 0, true, 5, 20, "nenhuma", 100),
                new Cenario("B4_10_consumidores", U, 0, true, 10, 20, "nenhuma", 100),
                new Cenario("B4_20_consumidores", U, 0, true, 20, 20, "nenhuma", 100),
                new Cenario("B4_20_consumidores_cache_30s", U, 30_000, true, 20, 20, "nenhuma", 100)
        );
    }

    public void executar(List<Cenario> cenarios) throws Exception {
        executar(cenarios, "desempenho.csv");
    }

    public void executar(List<Cenario> cenarios, String arquivo) throws Exception {
        Files.createDirectories(pasta);
        Path csv = pasta.resolve(arquivo);
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(csv))) {
            out.println("cenario;modo;cache_ttl_ms;circuit_breaker;consumidores;rps_por_consumidor;falha;"
                    + "requisicoes;sucesso_pct;contingencia_pct;erro_pct;cache_pct;desatualizado_pct;"
                    + "latencia_p50_ms;latencia_p95_ms;latencia_p99_ms;vazao_rps;chamadas_provedor;"
                    + "chamadas_provedor_por_s;recusadas_por_limite;aberturas_cb");
            for (Cenario c : cenarios) {
                System.out.println("Executando " + c.nome() + " ...");
                out.println(rodar(c));
                out.flush();
            }
        }
        System.out.println("Experimento B concluido: " + csv.toAbsolutePath());
    }

    private String rodar(Cenario c) throws Exception {
        ProvedorFederal prov = new ProvedorFederal(familias, 42);
        int portaProv = porta++;
        prov.iniciar(portaProv);
        prov.limitePorConsumidorRps = c.limitePorConsumidor();
        long[] baseLocal = prov.fotografiaVersoes();   // carga mensal no inicio do cenario
        prov.iniciarAlteracoes(alteracoesPorSegundo);

        CamadaIntegracao camada = new CamadaIntegracao(c.modo(), "http://127.0.0.1:" + portaProv, baseLocal,
                c.ttlCacheMs(), c.circuitBreaker(), 800);
        int portaCamada = porta;
        porta += 3;
        camada.iniciar(portaCamada);

        // falha injetada no terco central do cenario
        Thread falha = null;
        if (!"nenhuma".equals(c.falha())) {
            falha = Thread.ofVirtual().start(() -> {
                try {
                    Thread.sleep(duracaoSeg * 1000L / 3);
                    if ("queda".equals(c.falha())) prov.indisponivel = true;
                    else prov.latenciaBaseMs = 1500;
                    Thread.sleep(duracaoSeg * 1000L / 3);
                    prov.indisponivel = false;
                    prov.latenciaBaseMs = 30;
                } catch (InterruptedException ignored) { }
            });
        }

        // aquecimento rapido
        new GeradorCarga("http://127.0.0.1:" + camada.portaEntrada(), prov, fracaoRepeticao).executar(1, 20, 1);
        long chamadasAntes = prov.requisicoes.get();
        long recusadasAntes = prov.recusadasLimite.get();
        long cacheAntes = camada.acertosCache.get();

        GeradorCarga g = new GeradorCarga("http://127.0.0.1:" + camada.portaEntrada(), prov, fracaoRepeticao);
        long ini = System.nanoTime();
        List<GeradorCarga.Resultado> res = g.executar(c.consumidores(), c.rpsPorConsumidor(), duracaoSeg);
        double seg = (System.nanoTime() - ini) / 1e9;
        if (falha != null) falha.join();

        long chamadas = prov.requisicoes.get() - chamadasAntes;
        long recusadas = prov.recusadasLimite.get() - recusadasAntes;
        long aberturas = camada.aberturasCircuitBreaker();
        camada.parar();
        prov.parar();

        int n = res.size();
        long ok = res.stream().filter(r -> r.status() == 200 && !"contingencia".equals(r.fonte())).count();
        long cont = res.stream().filter(r -> "contingencia".equals(r.fonte())).count();
        long erro = res.stream().filter(r -> r.status() != 200).count();
        long cache = res.stream().filter(r -> "cache".equals(r.fonte())).count();
        long desat = res.stream().filter(GeradorCarga.Resultado::desatualizado).count();
        double[] lat = Estatistica.ordenar(res.stream().mapToDouble(GeradorCarga.Resultado::latenciaMs).toArray());

        return String.join(";", c.nome(), c.modo().name(), String.valueOf(c.ttlCacheMs()), String.valueOf(c.circuitBreaker()),
                String.valueOf(c.consumidores()), String.valueOf(c.rpsPorConsumidor()), c.falha(), String.valueOf(n),
                Estatistica.f(100.0 * ok / n), Estatistica.f(100.0 * cont / n), Estatistica.f(100.0 * erro / n),
                Estatistica.f(100.0 * cache / n), Estatistica.f(100.0 * desat / n),
                Estatistica.f(Estatistica.percentil(lat, 50)), Estatistica.f(Estatistica.percentil(lat, 95)),
                Estatistica.f(Estatistica.percentil(lat, 99)), Estatistica.f(n / seg),
                String.valueOf(chamadas), Estatistica.f(chamadas / seg), String.valueOf(recusadas), String.valueOf(aberturas));
    }
}
