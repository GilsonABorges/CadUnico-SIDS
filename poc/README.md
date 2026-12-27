# POC – Integração CadÚnico × sistema local (artigo SBRC 2027)

A POC tem três experimentos, todos em Java 21, sem bibliotecas externas.

**Experimento A – frescor dos dados.** Simula o ano de 2026 com o calendário de extrações do Informe nº 80 e mede, para cada alteração cadastral, quantos dias se passam até ela ficar visível na base local. Compara o lote mensal (com atraso de carga de 0, 7 e 15 dias), o arquivo incremental diário e a consulta por API (sempre disponível ou indisponível durante a janela de extração). Também mede o percentual de famílias da base local com alguma alteração ainda não refletida.

**Experimento B – desempenho e resiliência da camada de integração.** Sobe, na própria máquina, um provedor federal simulado (HTTP) e a camada de integração proposta (gateway, cache, *Circuit Breaker* com contingência na base local e adaptador). Mede latência (p50, p95, p99), vazão, uso de cache, contingência e recusas por limite de taxa em 15 cenários (B1 a B4).

**Experimento C – reconciliação entre o lote e a API.** Usa as mesmas alterações do Experimento A e aplica as regras de reconciliação da proposta: cada consulta à API registra fonte, versão e data da última atualização; a divergência com a base local é registrada sem sobrescrevê-la; em cada carga, a divergência é consolidada, mantida como nova alteração ou encaminhada para análise como persistente. Uma fração das alterações não é exportada nas extrações (falha injetada), e o experimento mede quantas dessas falhas a reconciliação detecta, em quanto tempo, e quantos alarmes falsos surgem com e sem a data da última atualização no contrato da API.

## Como executar

Requisito: JDK 21 (verifique com `java -version`).

No Windows, execute `executar_poc.bat`, que compila e roda os Experimentos A e B, e `executar_C.bat`, que roda o Experimento C. Em qualquer sistema, dentro desta pasta:

```
javac -encoding UTF-8 -d out src/poc/*.java
java -Xmx2g -cp out poc.Main tudo
```

A execução de A e B leva cerca de 10 minutos; a do C, cerca de 2 minutos (`java -Xmx3g -cp out poc.Main reconciliacao`). Os resultados são gravados na pasta `resultados`:

- `frescor.csv` – Experimento A, por mecanismo (dias até a alteração ficar visível);
- `frescor_base_local.csv` – Experimento A, percentual de famílias desatualizadas na base local;
- `desempenho.csv` – Experimento B, por cenário;
- `reconciliacao.csv` – Experimento C, por cenário;
- `execucao.txt` – parâmetros usados, máquina e data da execução.

Para rodar só uma parte: `java -cp out poc.Main frescor` ou `java -cp out poc.Main desempenho --cenarios B3`.

## Premissas

- Calendário de extrações 2026 do Informe nº 80, p. 5; janela de indisponibilidade das 19h da véspera às 7h do terceiro dia.
- Volume de alterações a partir dos espelhos P098 e P198 (atendimentos por dia útil e atualizações de integração concentradas na janela).
- 441 mil famílias, conforme a resposta do órgão gestor (25/11/2026, p. 1).
- Atendimento das 8h às 18h, em dias úteis; feriados não considerados.
- Atraso de carga local de 0, 7 e 15 dias: cenários hipotéticos, porque o tempo de carga não foi informado.
- Arquivo incremental diário: corte às 23h e disponibilidade às 6h do dia seguinte (premissa).
- No Experimento B, o provedor federal é simulado; latência, limite de taxa e falhas são parâmetros, não medições da API real.
- Experimento B: 50 requisições/s, 30% de consultas repetidas, 30 s por cenário.
- Cenários B4: todos os consumidores internos usam a mesma credencial do DF junto ao provedor, com limite de 100 requisições/s (premissa; o limite real da API não foi informado). Recusa por limite vai para a base local e não abre o *Circuit Breaker*.

Para rodar só um grupo de cenários sem apagar o `desempenho.csv` completo: `java -cp out poc.Main desempenho --cenarios B4`. O resultado sai em `resultados/desempenho_B4.csv`. No Windows, `executar_B4.bat` faz o mesmo.
- Experimento C: 0,5% das alterações não são exportadas nas extrações seguintes (falha injetada); uma consulta à API por atendimento, com o número diário de atendimentos da P098 e da P198; carga do lote 7 dias após o corte.
- Experimento C, escolha da família consultada: C1 ao acaso; C2 com 10,6% das consultas de famílias alteradas nos últimos 30 dias, proporção de atendimentos dos CRAS do DF com encaminhamento para atualização cadastral em 2024 (Painel RMA – CRAS, MDS); C3 com 50% (teste de estresse).
