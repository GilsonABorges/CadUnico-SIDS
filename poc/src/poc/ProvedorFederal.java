package poc;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Provedor federal simulado: base sintetica de familias e endpoint de consulta
 * individual, com injecao de latencia, de indisponibilidade, limite de
 * requisicoes por consumidor e capacidade de atendimento limitada.
 *
 * Os dados sao sinteticos. Nenhum dado pessoal real e usado.
 */
public final class ProvedorFederal {

    private final int familias;
    private final int[] rendaPerCapita;      // em reais
    private final byte[] membros;
    private final AtomicLongArray versao;    // incrementada a cada alteracao
    private HttpServer servidor;

    // controles de cenario
    public volatile int latenciaBaseMs = 30;
    public volatile int latenciaVariacaoMs = 10;
    public volatile boolean indisponivel = false;
    public volatile int limitePorConsumidorRps = 0;   // 0 = sem limite
    private volatile Semaphore capacidade = new Semaphore(64);

    // contadores
    public final AtomicLong requisicoes = new AtomicLong();
    public final AtomicLong recusadasLimite = new AtomicLong();
    private final Map<String, long[]> janelaPorConsumidor = new ConcurrentHashMap<>();

    private final Random rnd = new Random(7);
    private Thread atualizador;
    private volatile boolean rodando;

    public ProvedorFederal(int familias, long semente) {
        this.familias = familias;
        this.rendaPerCapita = new int[familias];
        this.membros = new byte[familias];
        this.versao = new AtomicLongArray(familias);
        Random r = new Random(semente);
        for (int i = 0; i < familias; i++) {
            rendaPerCapita[i] = r.nextInt(1500);
            membros[i] = (byte) (1 + r.nextInt(7));
        }
    }

    public int familias() { return familias; }

    public long versaoAtual(int nis) { return versao.get(nis); }

    public void definirCapacidade(int concorrentes) { this.capacidade = new Semaphore(concorrentes); }

    /** Fotografia da base, usada como carga mensal do consumidor. */
    public long[] fotografiaVersoes() {
        long[] v = new long[familias];
        for (int i = 0; i < familias; i++) v[i] = versao.get(i);
        return v;
    }

    /** Inicia alteracoes aleatorias na base, na taxa informada (alteracoes por segundo). */
    public void iniciarAlteracoes(int porSegundo) {
        rodando = true;
        atualizador = Thread.ofVirtual().start(() -> {
            long intervaloNs = porSegundo > 0 ? 1_000_000_000L / porSegundo : 0;
            while (rodando && porSegundo > 0) {
                int f = rnd.nextInt(familias);
                versao.incrementAndGet(f);
                rendaPerCapita[f] = rnd.nextInt(1500);
                try { Thread.sleep(intervaloNs / 1_000_000, (int) (intervaloNs % 1_000_000)); }
                catch (InterruptedException e) { return; }
            }
        });
    }

    public void pararAlteracoes() {
        rodando = false;
        if (atualizador != null) atualizador.interrupt();
    }

    public void iniciar(int porta) throws IOException {
        servidor = HttpServer.create(new InetSocketAddress("127.0.0.1", porta), 1024);
        servidor.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        servidor.createContext("/familias", this::tratar);
        servidor.start();
    }

    public void parar() {
        pararAlteracoes();
        if (servidor != null) servidor.stop(0);
    }

    private boolean excedeuLimite(String consumidor) {
        int limite = limitePorConsumidorRps;
        if (limite <= 0) return false;
        long agora = System.currentTimeMillis() / 1000;
        long[] jan = janelaPorConsumidor.computeIfAbsent(consumidor, k -> new long[]{agora, 0});
        synchronized (jan) {
            if (jan[0] != agora) { jan[0] = agora; jan[1] = 0; }
            jan[1]++;
            return jan[1] > limite;
        }
    }

    private void tratar(HttpExchange ex) throws IOException {
        requisicoes.incrementAndGet();
        String consumidor = ex.getRequestHeaders().getFirst("X-Consumidor");
        if (consumidor == null) consumidor = "anonimo";
        try {
            if (indisponivel) { responder(ex, 503, "{\"erro\":\"servico indisponivel\"}"); return; }
            if (excedeuLimite(consumidor)) {
                recusadasLimite.incrementAndGet();
                responder(ex, 429, "{\"erro\":\"limite de requisicoes\"}");
                return;
            }
            String q = ex.getRequestURI().getQuery();
            int nis = Integer.parseInt(q.substring(q.indexOf('=') + 1));
            if (nis < 0 || nis >= familias) { responder(ex, 404, "{\"erro\":\"registro inexistente\"}"); return; }
            Semaphore cap = capacidade;
            cap.acquire();
            try {
                int lat = latenciaBaseMs + (latenciaVariacaoMs > 0 ? rnd.nextInt(latenciaVariacaoMs + 1) : 0);
                Thread.sleep(lat);
            } finally {
                cap.release();
            }
            String corpo = "{\"nis\":" + nis + ",\"renda_per_capita\":" + rendaPerCapita[nis]
                    + ",\"membros\":" + membros[nis] + ",\"versao\":" + versao.get(nis) + "}";
            responder(ex, 200, corpo);
        } catch (InterruptedException e) {
            responder(ex, 500, "{\"erro\":\"interrompido\"}");
        } catch (RuntimeException e) {
            responder(ex, 400, "{\"erro\":\"requisicao invalida\"}");
        }
    }

    static void responder(HttpExchange ex, int status, String corpo) throws IOException {
        byte[] b = corpo.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(status, b.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(b); }
    }
}
