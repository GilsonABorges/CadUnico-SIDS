package poc;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.Locale;

/**
 * POC: integracao entre o CadUnico (provedor federal simulado) e um sistema
 * consumidor distrital.
 *
 * Uso:
 *   java -cp out poc.Main frescor        (Experimento A)
 *   java -cp out poc.Main desempenho     (Experimento B)
 *   java -cp out poc.Main tudo           (A e B)
 *   java -cp out poc.Main reconciliacao  (Experimento C)
 *
 * Opcoes (depois do comando):
 *   --rodadas N          rodadas do Experimento A (padrao 30)
 *   --duracao S          segundos por cenario do Experimento B (padrao 30)
 *   --familias N         tamanho da base sintetica (padrao 441000)
 *   --alteracoes N       alteracoes por segundo na base durante o Experimento B (padrao 50)
 *   --repeticao F        fracao de consultas repetidas (padrao 0.3)
 *   --cenarios PREFIXO   roda so os cenarios cujo nome comeca com o prefixo (ex.: B3)
 */
public final class Main {

    public static void main(String[] args) throws Exception {
        Locale.setDefault(Locale.ROOT);
        String comando = args.length > 0 ? args[0] : "tudo";
        String filtro = "";
        int rodadas = 30, duracao = 30, familias = Dados.FAMILIAS_DF, alteracoes = 50;
        double repeticao = 0.3;
        for (int i = 1; i + 1 < args.length; i += 2) {
            switch (args[i]) {
                case "--rodadas" -> rodadas = Integer.parseInt(args[i + 1]);
                case "--duracao" -> duracao = Integer.parseInt(args[i + 1]);
                case "--familias" -> familias = Integer.parseInt(args[i + 1]);
                case "--alteracoes" -> alteracoes = Integer.parseInt(args[i + 1]);
                case "--repeticao" -> repeticao = Double.parseDouble(args[i + 1]);
                case "--cenarios" -> filtro = args[i + 1];
                default -> throw new IllegalArgumentException("Opcao desconhecida: " + args[i]);
            }
        }
        Path pasta = Path.of("resultados");
        Files.createDirectories(pasta);
        Files.writeString(pasta.resolve(comando.equals("reconciliacao") ? "execucao_reconciliacao.txt" : "execucao.txt"), String.join(System.lineSeparator(),
                "data_hora=" + LocalDateTime.now(),
                "java=" + System.getProperty("java.version"),
                "sistema=" + System.getProperty("os.name") + " " + System.getProperty("os.version"),
                "processadores=" + Runtime.getRuntime().availableProcessors(),
                "memoria_max_mb=" + Runtime.getRuntime().maxMemory() / (1024 * 1024),
                "comando=" + comando, "rodadas=" + rodadas, "duracao_s=" + duracao, "familias=" + familias,
                "alteracoes_por_s=" + alteracoes, "fracao_repeticao=" + repeticao, ""));

        if (comando.equals("frescor") || comando.equals("tudo")) SimuladorFrescor.executar(pasta, rodadas, 2026);
        if (comando.equals("reconciliacao")) ExperimentoReconciliacao.executar(pasta, rodadas, 2026);
        final String f = filtro;
        if (comando.equals("desempenho") || comando.equals("tudo")) {
            new ExperimentoDesempenho(pasta, duracao, familias, alteracoes, repeticao)
                    .executar(ExperimentoDesempenho.cenariosPadrao().stream()
                            .filter(c -> c.nome().startsWith(f)).toList(),
                            f.isEmpty() ? "desempenho.csv" : "desempenho_" + f + ".csv");
        }
        System.out.println("Resultados em: " + pasta.toAbsolutePath());
    }
}
