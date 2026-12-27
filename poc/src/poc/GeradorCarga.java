package poc;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicIntegerArray;

/**
 * Gerador de carga em malha aberta: cada consumidor dispara requisicoes em
 * taxa fixa, independentemente do tempo de resposta.
 *
 * Uma fracao das consultas repete uma familia consultada recentemente,
 * para representar consultas repetidas no mesmo atendimento.
 */
public final class GeradorCarga {

    public record Resultado(double latenciaMs, int status, String fonte, boolean desatualizado) {}

    private final String urlEntrada;
    private final ProvedorFederal provedor;
    private final double fracaoRepeticao;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(3))
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build();

    public GeradorCarga(String urlEntrada, ProvedorFederal provedor, double fracaoRepeticao) {
        this.urlEntrada = urlEntrada;
        this.provedor = provedor;
        this.fracaoRepeticao = fracaoRepeticao;
    }

    public List<Resultado> executar(int consumidores, int rpsPorConsumidor, int duracaoSeg) throws InterruptedException {
        ConcurrentLinkedQueue<Resultado> resultados = new ConcurrentLinkedQueue<>();
        AtomicIntegerArray recentes = new AtomicIntegerArray(1000);
        for (int i = 0; i < recentes.length(); i++) recentes.set(i, ThreadLocalRandom.current().nextInt(provedor.familias()));
        List<Thread> threads = new ArrayList<>();
        long fim = System.nanoTime() + duracaoSeg * 1_000_000_000L;
        long intervaloNs = 1_000_000_000L / rpsPorConsumidor;

        for (int c = 0; c < consumidores; c++) {
            String nome = "consumidor-" + (c + 1);
            threads.add(Thread.ofVirtual().start(() -> {
                long proximo = System.nanoTime();
                List<Thread> pendentes = new ArrayList<>();
                while (proximo < fim) {
                    long espera = proximo - System.nanoTime();
                    if (espera > 0) {
                        try { Thread.sleep(espera / 1_000_000, (int) (espera % 1_000_000)); } catch (InterruptedException e) { return; }
                    }
                    ThreadLocalRandom r = ThreadLocalRandom.current();
                    int nis;
                    if (r.nextDouble() < fracaoRepeticao) nis = recentes.get(r.nextInt(recentes.length()));
                    else {
                        nis = r.nextInt(provedor.familias());
                        recentes.set(r.nextInt(recentes.length()), nis);
                    }
                    final int alvo = nis;
                    pendentes.add(Thread.ofVirtual().start(() -> resultados.add(requisitar(alvo, nome))));
                    proximo += intervaloNs;
                }
                for (Thread t : pendentes) {
                    try { t.join(); } catch (InterruptedException e) { return; }
                }
            }));
        }
        for (Thread t : threads) t.join();
        return new ArrayList<>(resultados);
    }

    private Resultado requisitar(int nis, String consumidor) {
        long ini = System.nanoTime();
        try {
            HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(urlEntrada + "/consulta?nis=" + nis))
                    .timeout(Duration.ofSeconds(5))
                    .header("Authorization", CamadaIntegracao.TOKEN)
                    .header("X-Consumidor", consumidor).build(), HttpResponse.BodyHandlers.ofString());
            double ms = (System.nanoTime() - ini) / 1e6;
            if (resp.statusCode() != 200) return new Resultado(ms, resp.statusCode(), "erro", false);
            long v = Long.parseLong(CamadaIntegracao.campo(resp.body(), "versao"));
            String fonte = CamadaIntegracao.campoTexto(resp.body(), "fonte");
            boolean desatualizado = v < provedor.versaoAtual(nis);
            return new Resultado(ms, 200, fonte, desatualizado);
        } catch (Exception e) {
            return new Resultado((System.nanoTime() - ini) / 1e6, -1, "erro", false);
        }
    }
}
