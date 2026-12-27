package poc;

/**
 * Circuit Breaker simples, com tres estados.
 * FECHADO: chamadas normais. Abre apos N falhas seguidas.
 * ABERTO: chamadas bloqueadas por um tempo; usa-se a contingencia.
 * MEIO_ABERTO: deixa passar uma chamada de teste; se der certo, fecha.
 */
public final class CircuitBreaker {

    public enum Estado { FECHADO, ABERTO, MEIO_ABERTO }

    private final int falhasParaAbrir;
    private final long tempoAbertoMs;
    private Estado estado = Estado.FECHADO;
    private int falhasSeguidas = 0;
    private long abertoDesde = 0;
    private boolean testeEmAndamento = false;
    private long aberturas = 0;

    public CircuitBreaker(int falhasParaAbrir, long tempoAbertoMs) {
        this.falhasParaAbrir = falhasParaAbrir;
        this.tempoAbertoMs = tempoAbertoMs;
    }

    /** Indica se a chamada pode ser feita ao provedor agora. */
    public synchronized boolean permite() {
        if (estado == Estado.FECHADO) return true;
        if (estado == Estado.ABERTO && System.currentTimeMillis() - abertoDesde >= tempoAbertoMs) {
            estado = Estado.MEIO_ABERTO;
            testeEmAndamento = false;
        }
        if (estado == Estado.MEIO_ABERTO && !testeEmAndamento) {
            testeEmAndamento = true;
            return true;
        }
        return false;
    }

    public synchronized void sucesso() {
        falhasSeguidas = 0;
        estado = Estado.FECHADO;
        testeEmAndamento = false;
    }

    public synchronized void falha() {
        falhasSeguidas++;
        if (estado == Estado.MEIO_ABERTO || falhasSeguidas >= falhasParaAbrir) {
            if (estado != Estado.ABERTO) aberturas++;
            estado = Estado.ABERTO;
            abertoDesde = System.currentTimeMillis();
            testeEmAndamento = false;
        }
    }

    public synchronized long aberturas() { return aberturas; }
}
