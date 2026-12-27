package poc;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Dados reais usados para calibrar a POC.
 *
 * Calendario de extracao da base mensal do Cadastro Unico em 2026:
 * Informe Cadastro Unico n. 80 (MDS), p. 5. Em cada extracao, o sistema fica
 * indisponivel das 19h da vespera ate as 7h do terceiro dia seguinte.
 *
 * Volumes diarios: relatorios administrativos P098 (espelho de 10/04/2026)
 * e P198 (espelho de 09/10/2026). Os valores abaixo sao o total de
 * atendimentos por dia util (inclusoes + atualizacoes pelo entrevistador)
 * e o total de atualizacoes por integracao de dados em cada janela.
 */
public final class Dados {

    private Dados() {}

    /** Datas de extracao de 2026 (Informe n. 80, p. 5). */
    public static final List<LocalDate> EXTRACOES_2026 = List.of(
            LocalDate.of(2026, 1, 9), LocalDate.of(2026, 2, 13), LocalDate.of(2026, 3, 13),
            LocalDate.of(2026, 4, 10), LocalDate.of(2026, 5, 8), LocalDate.of(2026, 6, 12),
            LocalDate.of(2026, 7, 10), LocalDate.of(2026, 8, 7), LocalDate.of(2026, 9, 11),
            LocalDate.of(2026, 10, 9), LocalDate.of(2026, 11, 13), LocalDate.of(2026, 12, 11));

    /** Inicio da janela de indisponibilidade: 19h da vespera da extracao. */
    public static LocalDateTime inicioJanela(LocalDate extracao) {
        return extracao.minusDays(1).atTime(19, 0);
    }

    /** Fim da janela de indisponibilidade: 7h do terceiro dia seguinte a vespera. */
    public static LocalDateTime fimJanela(LocalDate extracao) {
        return extracao.plusDays(3).atTime(7, 0);
    }

    /**
     * Totais diarios de atendimentos em dias uteis com atendimento de
     * entrevistador (coluna TOTAL DE ATENDIMENTOS), P098 e P198.
     * Sabados com 11 atendimentos (21/03 e 28/03) e os dias so com
     * integracao de dados foram excluidos.
     */
    public static final int[] ATENDIMENTOS_DIA_UTIL = {
            // P098 (marco/abril de 2026)
            754, 734, 662, 630, 592, 704, 719, 122, 691, 709, 711, 623, 725, 604, 689, 783, 867, 943,
            // P198 (setembro/outubro de 2026)
            934, 935, 928, 959, 852, 924, 971, 994, 968, 792, 749, 986, 932, 984, 883, 870, 996, 1014, 996
    };

    /** Atualizacoes por integracao de dados registradas em cada janela (P098 e P198). */
    public static final int[] INTEGRACAO_POR_JANELA = {19312, 3713};

    /** Familias inscritas no CadUnico do DF (resposta do orgao gestor, 25/11/2026, p. 1). */
    public static final int FAMILIAS_DF = 441_000;
}
