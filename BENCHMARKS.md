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


### Coleta automatizada de inicialização e PSS no Android

Com a variante de teste `.benchmark` preparada conforme [distribuição e migração](docs/next-generation/RELEASE_AND_MIGRATION.md):

```sh
python3 standalone/scripts/benchmark-android-start.py \
  --serial "$SERIAL" --build-ref "$COMMIT" --trials 5 --settle-seconds 5 \
  --output startup-candidate.json
```

O script encerra e abre apenas `.benchmark` para o usuário ativo, sem instalar, apagar dados, solicitar root ou tocar na versão diária. Mede `TotalTime` do Android ([primeira exibição](https://developer.android.com/topic/performance/baselineprofiles/manually-create-measure)), não o tempo de o motor ficar pronto. O PSS soma apenas os processos com o UID da fixture, não renderizadores isolados nem processos do sistema. Se algum processo não responder ou o conjunto mudar durante a amostragem, a rodada não entra no total de memória.

Compare builds no mesmo aparelho, com a mesma versão do SO, estados equivalentes da fixture e condições térmicas, de rede e compilação equivalentes. Cold start aqui significa processo encerrado, sem limpar os caches do SO. Com cinco amostras, o p95 pelo posto mais próximo é o maior valor. O código de versão vem do Android; guarde junto o SHA-256 do APK conferido antes da instalação, pois o commit é informado pelo operador. Esta coleta não mede jank, FPS, GPU ou bateria. A validação local usa ADB simulado e não comprova desempenho físico.

### Seletor: abertura e rolagem com catálogo local

O build `.benchmark` possui uma tela de fixture exclusiva, sem atalho no launcher. Ela abre o mesmo **One Picker** do app, com 320 modelos sintéticos, tema escuro fixo e sem sessão, chave, chamada de modelo ou acesso a arquivos. Não integra o APK de uso diário nem a prévia Rust. Faça os dois APKs de comparação com a mesma fixture, configuração de compilação e chave de teste; confira pacote, assinatura e hash antes de instalar. Os APKs que antecedem a fixture não têm essa tela.

No Moto G34, use ADB **por USB**, modo avião com Wi-Fi desligado, celular desbloqueado em retrato e sem sobreposições ou toque durante a coleta. Deixe a escala de animação normal. Fixe a mesma taxa de atualização e tamanho da fonte em todas as rodadas; repita o par separadamente para cada taxa desejada. Preserve a instalação diária. Use um APK `.benchmark` exclusivamente dedicado a testes.

```sh
python3 standalone/scripts/benchmark-android-picker.py \
  --serial "$SERIAL" --build-ref "$COMMIT" --apk-sha256 "$APK_SHA256" \
  --refresh-hz 120 --offline --trials 5 --output picker-candidate.json
```

O coletor só interrompe e abre o pacote de benchmark, verifica o foco antes de cada toque e confirma a abertura por um marcador próprio do app. Mede `gfxinfo` separadamente na abertura e em seis gestos padronizados de rolagem: quantidade de frames, jank do Android e tempos p50/p95/p99. Também faz amostras pontuais do PSS pelo UID da fixture, antes da abertura e depois da rolagem. Taxa nominal de tela, SHA do APK e condição offline são informados pelo operador; o script não modifica essas configurações. O JSON não inclui serial, conteúdo de tela, dados de sessão nem logs brutos.

Compare a mediana das rodadas pareadas, incluindo o p95 de cada rodada e os percentis altos, sem tratar o p95 de cinco rodadas como uma distribuição estável. A coleta não mede FPS efetivamente apresentados, GPU, consumo de bateria, pico de PSS, fluidez do chat inteiro ou latência de provedores. Para FPS e prazos por frame, use uma captura de [Android FrameTimeline](https://perfetto.dev/docs/data-sources/frametimeline). A instrumentação do coletor foi conferida com ADB simulado; **sem resultado físico do Moto G34** nesta etapa.
