package poc;

import java.util.Arrays;

/** Funcoes simples de estatistica descritiva. */
public final class Estatistica {

    private Estatistica() {}

    public static double percentil(double[] ordenado, double p) {
        if (ordenado.length == 0) return Double.NaN;
        double pos = p / 100.0 * (ordenado.length - 1);
        int i = (int) Math.floor(pos);
        int j = Math.min(i + 1, ordenado.length - 1);
        double f = pos - i;
        return ordenado[i] * (1 - f) + ordenado[j] * f;
    }

    public static double media(double[] v) {
        if (v.length == 0) return Double.NaN;
        double s = 0;
        for (double x : v) s += x;
        return s / v.length;
    }

    public static double[] ordenar(double[] v) {
        double[] c = v.clone();
        Arrays.sort(c);
        return c;
    }

    public static String f(double v) {
        if (Double.isNaN(v)) return "";
        return String.format(java.util.Locale.ROOT, "%.3f", v);
    }
}
