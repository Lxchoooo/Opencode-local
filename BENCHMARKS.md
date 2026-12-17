# Benchmarks: Next Generation

## Motor: comparativo reproduzível no host

Base `354411b` e motor do candidato [`b609050`](https://github.com/taldoshawn/Opencode-local/commit/b609050eaacbcc3e9bea603eaeee94954217f0be) compilados no mesmo Linux x86_64, com Bun 1.4.4 e OpenCode 2.5.1 em `d98c6c1`. Usamos a fixture da base nos dois, sem chamadas de rede a modelos de produção.

| Fixture | Base / candidato | Requisições (base / candidato) | Duração (base / candidato) | Pico PSS amostrado (KiB) |
| --- | --- | --- | --- | --- |
| Verificações | Passou / passou | 10 / 10 | 10,896 s / 10,916 s | 204706 / 201187 |
| Proteção de loop | Passou / passou | 6 / 6 | 9,782 s / 9,909 s | 192215 / 192650 |
| Espera e compactação | Passou / passou | 5 / 5 | 11,564 s / 11,662 s | 200116 / 199882 |

[Relatório JSON](docs/next-generation/comparison-host.json). Uma execução por cenário, com 1–2 amostras por processo; os tempos incluem startup e esperas da fixture. O resultado comprova ausência de chamadas adicionais nesses três cenários; diferenças pequenas não são evidência de melhoria ou regressão estatística. Não inclui Android, WebView, WARP, memória total dos filhos nem uso de GPU. A fixture de verificação do candidato também testou o novo histórico separadamente.

```sh
git show 354411b:standalone/tests/host-tools.py >/tmp/oc-compare-host-tools.py
python3 standalone/tests/compare-harness.py \
  --baseline /path/to/compiled-baseline --candidate /path/to/compiled-candidate \
  --baseline-ref 354411b --candidate-ref b609050 \
  --fixture-script /tmp/oc-compare-host-tools.py --output comparison.json
```

## Android: protocolo a executar

- Em aparelho e versão de SO idênticos, comparar APKs com dados de teste equivalentes, rede/temperatura e taxa de atualização controladas, sem mexer na instalação de uso diário.
- Registrar cinco cold starts e três sessões por cenário: idle, conversa extensa em streaming, navegador e tarefa com terminal. Usar `standalone/scripts/benchmark.py` para registrar memória por UID nos mesmos checkpoints; registrar mediana/p95 dos frames e PSS de cada processo com medições repetidas.
- Verificar abertura do teclado, scroll da conversa e seletor a 60/120 Hz, distinguir tela 120 Hz de frames efetivamente renderizados. Registrar prefixo de build do APK, taxa do painel, RAM, pressão de memória e dados de Perfetto quando disponíveis.
- **Resultado no Moto G34: não medido.** Sem essa medição não se afirma 60/120 FPS, economia de bateria nem ganho de RAM.
