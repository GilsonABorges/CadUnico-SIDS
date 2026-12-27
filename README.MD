# Integração CadÚnico × SIDS-DF – artefatos do artigo (SBRC 2027)

Este repositório reúne os artefatos do artigo submetido à Trilha Principal do SBRC 2027 sobre a integração entre a base nacional do Cadastro Único (CadÚnico) e o Sistema Integrado de Desenvolvimento Social do Distrito Federal (SIDS-DF).

Não há dados pessoais neste repositório. Os dados de entrada são contagens agregadas, e a prova de conceito usa apenas dados sintéticos.

## Conteúdo

| Pasta | O que contém |
|---|---|
| `dados/` | Operações diárias registradas no CadÚnico do Distrito Federal em dois ciclos de 2026 e valores agregados de fontes públicas usados como parâmetros |
| `poc/` | Código da prova de conceito (Java 21, sem bibliotecas externas) e instruções de execução |
| `resultados/` | Resultados da execução usada no artigo |

## Dados (`dados/`)

- `P098_operacoes_diarias.csv`: espelho do CadÚnico extraído em 10/04/2026, período de 14/03/2026 a 10/04/2026.
- `P198_operacoes_diarias.csv`: espelho do CadÚnico extraído em 09/10/2026, período de 12/09/2026 a 08/10/2026.
- `parametros_externos.md`: valores agregados do RMA e do Censo SUAS usados no artigo, com a fonte de cada um.

Os relatórios P098 e P198 foram gerados pelo órgão gestor da assistência social do Distrito Federal e cedidos aos autores. Colunas: `data`, `inclusoes`, `atualizacoes_entrevistador`, `atualizacoes_integracao`, `total_atualizacoes`, `total_atendimentos`.

Totais conferidos com os relatórios originais:

| Relatório | Inclusões | Atualizações pelo entrevistador | Atualizações por integração | Total de atendimentos |
|---|---|---|---|---|
| P098 | 1.642 | 10.642 | 19.312 | 31.596 |
| P198 | 3.164 | 14.503 | 3.713 | 21.380 |

As datas ausentes nos arquivos são dias sem atendimento, como fins de semana, feriados e dias sem expediente.

## Prova de conceito (`poc/`)

Requisito: JDK 21. No Windows, `poc/executar_poc.bat` roda os Experimentos A e B, e `poc/executar_C.bat`, o Experimento C. Em qualquer sistema:

```
cd poc
javac -encoding UTF-8 -d out src/poc/*.java
java -Xmx2g -cp out poc.Main tudo
java -Xmx3g -cp out poc.Main reconciliacao
```

Os parâmetros, as premissas e a descrição dos experimentos estão em `poc/README.md`.

## Resultados (`resultados/`)

- `frescor.csv` e `frescor_base_local.csv`: Experimento A (execução de 25/12/2026, ver `execucao.txt`).
- `desempenho.csv`: Experimento B, cenários B1 a B3 (mesma execução).
- `desempenho_B4.csv`: Experimento B, cenários B4, com a credencial única do Distrito Federal. Estes resultados substituem as linhas B4 de `desempenho.csv`, geradas antes da correção do adaptador.
- `reconciliacao.csv`: Experimento C (execução de 26/12/2026, ver `execucao_reconciliacao.txt`; os parâmetros `duracao`, `alteracoes` e `repeticao` registrados nesse arquivo pertencem ao Experimento B e não são usados pelo C).

## Uso de inteligência artificial

O código da prova de conceito foi desenvolvido com apoio do Claude (Anthropic) e revisado pelos autores.
