package poc;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Camada de integracao do DF: API Gateway, servico de integracao com
 * Circuit Breaker e adaptador do contrato federal.
 *
 * Pode ser implantada de duas formas:
 *  UNICA: os tres papeis no mesmo processo, um unico servidor HTTP;
 *  SEPARADA: gateway, servico e adaptador como servidores HTTP distintos.
 *
 * A contingencia usa a base local (fotografia da carga mensal).
 */
public final class CamadaIntegracao {

    public enum Modo { UNICA, SEPARADA }

    public static final String TOKEN = "token-poc";

    private final Modo modo;
    private final String urlProvedor;
    private final long[] baseLocalVersoes;
    private final long ttlCacheMs;
    private final boolean usarCircuitBreaker;
    private final int timeoutMs;
    private final CircuitBreaker cb;
    private final HttpClient http;
    private final ConcurrentHashMap<Integer, long[]> cache = new ConcurrentHashMap<>(); // nis -> {versao, expiraEm}
    private final List<HttpServer> servidores = new ArrayList<>();

    public final AtomicLong acertosCache = new AtomicLong();
    public final AtomicLong contingencias = new AtomicLong();

    private int portaEntrada;
    private int portaServico;
    private int portaAdaptador;

    public CamadaIntegracao(Modo modo, String urlProvedor, long[] baseLocalVersoes, long ttlCacheMs,
                            boolean usarCircuitBreaker, int timeoutMs) {
        this.modo = modo;
        this.urlProvedor = urlProvedor;
        this.baseLocalVersoes = baseLocalVersoes;
        this.ttlCacheMs = ttlCacheMs;
        this.usarCircuitBreaker = usarCircuitBreaker;
        this.timeoutMs = timeoutMs;
        this.cb = new CircuitBreaker(5, 2000);
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
    }

    public long aberturasCircuitBreaker() { return cb.aberturas(); }

    public int portaEntrada() { return portaEntrada; }

    public void iniciar(int portaBase) throws IOException {
        if (modo == Modo.UNICA) {
            portaEntrada = portaBase;
            criar(portaEntrada, "/consulta", this::tratarGateway);
        } else {
            portaEntrada = portaBase;
            portaServico = portaBase + 1;
            portaAdaptador = portaBase + 2;
            criar(portaEntrada, "/consulta", this::tratarGateway);
            criar(portaServico, "/servico", this::tratarServico);
            criar(portaAdaptador, "/adaptador", this::tratarAdaptador);
        }
    }

    public void parar() {
        for (HttpServer s : servidores) s.stop(0);
    }

    private void criar(int porta, String caminho, com.sun.net.httpserver.HttpHandler h) throws IOException {
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", porta), 1024);
        s.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
        s.createContext(caminho, h);
        s.start();
        servidores.add(s);
    }

    private static int nisDa(HttpExchange ex) {
        String q = ex.getRequestURI().getQuery();
        return Integer.parseInt(q.substring(q.indexOf('=') + 1));
    }

    // ---------- API Gateway: autenticacao e cache ----------
    private void tratarGateway(HttpExchange ex) throws IOException {
        if (!TOKEN.equals(ex.getRequestHeaders().getFirst("Authorization"))) {
            ProvedorFederal.responder(ex, 401, "{\"erro\":\"nao autorizado\"}");
            return;
        }
        String consumidor = ex.getRequestHeaders().getFirst("X-Consumidor");
        int nis = nisDa(ex);
        long agora = System.currentTimeMillis();
        if (ttlCacheMs > 0) {
            long[] c = cache.get(nis);
            if (c != null && c[1] > agora) {
                acertosCache.incrementAndGet();
                ProvedorFederal.responder(ex, 200, json(nis, c[0], "cache"));
                return;
            }
        }
        String[] r = (modo == Modo.UNICA) ? servico(nis, consumidor) : chamarServicoRemoto(nis, consumidor);
        if (ttlCacheMs > 0 && "api".equals(r[1])) cache.put(nis, new long[]{Long.parseLong(r[0]), agora + ttlCacheMs});
        ProvedorFederal.responder(ex, 200, json(nis, Long.parseLong(r[0]), r[1]));
    }

    private String[] chamarServicoRemoto(int nis, String consumidor) {
        try {
            HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + portaServico + "/servico?nis=" + nis))
                    .timeout(Duration.ofMillis(timeoutMs * 2L)).header("X-Consumidor", consumidor).build(), HttpResponse.BodyHandlers.ofString());
            return new String[]{campo(resp.body(), "versao"), campoTexto(resp.body(), "fonte")};
        } catch (Exception e) {
            contingencias.incrementAndGet();
            return new String[]{String.valueOf(baseLocalVersoes[nis]), "contingencia"};
        }
    }

    // ---------- Servico de integracao: Circuit Breaker e contingencia ----------
    private void tratarServico(HttpExchange ex) throws IOException {
        int nis = nisDa(ex);
        String[] r = servico(nis, ex.getRequestHeaders().getFirst("X-Consumidor"));
        ProvedorFederal.responder(ex, 200, json(nis, Long.parseLong(r[0]), r[1]));
    }

    /** Retorna {versao, fonte}. */
    private String[] servico(int nis, String consumidor) {
        if (usarCircuitBreaker && !cb.permite()) {
            contingencias.incrementAndGet();
            return new String[]{String.valueOf(baseLocalVersoes[nis]), "contingencia"};
        }
        try {
            long v = (modo == Modo.UNICA) ? adaptador(nis, consumidor) : chamarAdaptadorRemoto(nis, consumidor);
            if (usarCircuitBreaker) cb.sucesso();
            return new String[]{String.valueOf(v), "api"};
        } catch (Exception e) {
            boolean limite = e instanceof LimiteExcedido || (e.getMessage() != null && e.getMessage().equals("adaptador 429"));
            if (usarCircuitBreaker && !limite) cb.falha();
            contingencias.incrementAndGet();
            return new String[]{String.valueOf(baseLocalVersoes[nis]), "contingencia"};
        }
    }

    private long chamarAdaptadorRemoto(int nis, String consumidor) throws Exception {
        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + portaAdaptador + "/adaptador?nis=" + nis))
                .timeout(Duration.ofMillis(timeoutMs + 200L)).header("X-Consumidor", consumidor).build(), HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) throw new IOException("adaptador " + resp.statusCode());
        return Long.parseLong(campo(resp.body(), "versao"));
    }

    // ---------- Adaptador do contrato federal ----------
    private void tratarAdaptador(HttpExchange ex) throws IOException {
        int nis = nisDa(ex);
        try {
            long v = adaptador(nis, ex.getRequestHeaders().getFirst("X-Consumidor"));
            ProvedorFederal.responder(ex, 200, "{\"versao\":" + v + "}");
        } catch (LimiteExcedido e) {
            ProvedorFederal.responder(ex, 429, "{\"erro\":\"limite\"}");
        } catch (Exception e) {
            ProvedorFederal.responder(ex, 502, "{\"erro\":\"provedor\"}");
        }
    }

    /** O contrato federal e um so: todos os consumidores internos saem com a mesma credencial do DF. */
    static final String CREDENCIAL_DF = "df";

    /** Recusa por limite de taxa: nao e falha do provedor e nao conta para o Circuit Breaker. */
    static final class LimiteExcedido extends IOException {
        LimiteExcedido() { super("limite de requisicoes"); }
    }

    /** Chama o provedor e traduz a resposta para o formato interno (aqui, a versao do registro). */
    private long adaptador(int nis, String consumidor) throws Exception {
        HttpResponse<String> resp = http.send(HttpRequest.newBuilder(URI.create(urlProvedor + "/familias?nis=" + nis))
                .timeout(Duration.ofMillis(timeoutMs)).header("X-Consumidor", CREDENCIAL_DF).build(),
                HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() == 429) throw new LimiteExcedido();
        if (resp.statusCode() != 200) throw new IOException("provedor " + resp.statusCode());
        return Long.parseLong(campo(resp.body(), "versao"));
    }

    // ---------- utilitarios de JSON minimo ----------
    static String json(int nis, long versao, String fonte) {
        return "{\"nis\":" + nis + ",\"versao\":" + versao + ",\"fonte\":\"" + fonte + "\"}";
    }

    static String campo(String json, String nome) {
        int i = json.indexOf("\"" + nome + "\":");
        int ini = i + nome.length() + 3;
        int fim = ini;
        while (fim < json.length() && (Character.isDigit(json.charAt(fim)) || json.charAt(fim) == '-')) fim++;
        return json.substring(ini, fim);
    }

    static String campoTexto(String json, String nome) {
        int i = json.indexOf("\"" + nome + "\":\"");
        int ini = i + nome.length() + 4;
        return json.substring(ini, json.indexOf('"', ini));
    }
}
