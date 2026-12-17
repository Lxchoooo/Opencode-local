# Validação Next Generation

## Executado no host Linux x86_64

| Verificação | Resultado | Limite |
| --- | --- | --- |
| Base `354411b`: `bun test standalone/tests` com upstream e Bun fixados | 49 aprovados, zero falhas | Não é teste Android. |
| Candidato `2e31d1f`: mesma suíte Bun | 53 aprovados, zero falhas | Inclui regressões do diário (replanejamento, reinício, duplicatas e retenção). |
| `host-tools.py checks`, `background`, `goal_review` | Aprovados no motor candidato compilado | Agente e ferramentas no servidor local, com provedor determinístico; não é teste de modelo real. |
| `openrouter-refresh.py` | Aprovado | Catálogo simulado; sem cobrar ou autenticar em provedor real. |
| Testes dos benchmarks / PTY | 8 / 4 aprovados | Python, PTY nativo do host. |
| Sanitizador de diagnóstico do navegador | 3 aprovados (Kotlin 2.4.21/JUnit 4.13.2) | Teste JVM do componente; não substitui teste WebView real. |
| Recursos de seletor / diff | XML en e pt-BR válido, chaves sem duplicatas; `git diff --check` limpo | Não substitui build nem acessibilidade instrumentada. |

## Ainda não demonstrado

- Gradle local não obteve a distribuição fixada e não havia SDK Android configurado. Os testes JVM Android, lint do app e build ARM64 passaram no GitHub Actions (ver abaixo); não houve teste em dispositivo.
- Assertivas novas no teste instrumentado de WebView não foram executadas neste ambiente.
- Moto G34, FPS, uso de RAM/bateria, streaming em produção, atualização sobre APK assinado, dispositivos com fontes grandes e migração de dados: sem medição/teste nesta etapa.
- O [build ARM64 assinado](https://github.com/taldoshawn/Opencode-local/actions/runs/50069350350) citado no inventário é da base, não do candidato. O workflow não publicador usa assinatura de revisão; não instalar por cima do APK de uso diário nem desinstalar o original para contornar divergência.

GitHub Actions para o código desta etapa: [harness](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445218) e [ARM64 revisão](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445178). Ambos concluíram com sucesso no commit `3c906f4`. O comparativo host completo está em [BENCHMARKS.md](BENCHMARKS.md).

## APK ARM64 de revisão de `3c906f4`

- [Artefato do Actions](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445178/artifacts/17141013726): `standalone-arm64-review.zip`, SHA-256 `64aba0537b3d559d23eb510f80a47a871740232824945ed363738c0c4bb5e383`. Conferido localmente.
- `app-debug.apk`: SHA-256 `13cb89a78587334554418553c5be1cb9e045a63392c044cab706d43faded7771`, confere com `SHA256SUMS` do artefato. Manifesto lido do APK: `ai.opencode.standalone.recovery`, versionCode 1, versionName 0.1.0.
- CI verificou assinatura v2, alinhamento e execução empacotada: 14 bibliotecas ARM64 alinhadas, 7 checksums de runtime. Não foi executado no Moto G34. Assinatura apenas de revisão: **não é atualização** da release assinada versão interna 12.
- [Relatório JVM Android](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445218/artifacts/17141664875): módulos server, transcript, composer, session, drawer e app; `lintDebug` aprovado.

## Histórico nativo de verificações (etapa 2)

- Motor: 54 testes Bun aprovados. Fixture de integração com servidor Linux e provedor determinístico confirmou as transições reais pela REST, preservação de snapshots e ausência do metadado no tráfego ao modelo.
- Transcript: 25 testes JUnit no host (8 novos), com Kotlin 2.4.21, usando classes reais de parsing, processamento de atividades e modelos; a execução isolada usa substitutos mínimos de infraestrutura de recursos/Compose. Não é um teste Android ou de TalkBack.
- Recursos localizados: 25 pares de chaves/argumentos en e pt-BR verificados. Testes Android e APK desta etapa aprovados no respectivo commit (detalhes abaixo).
- Verificação independente do APK da etapa 1 com ferramentas SDK oficiais: `aapt2` confirmou ARM64 e package/versionCode; `apksigner` confirmou o certificado de revisão SHA-256 `61698f6302aa7d6e495d996ddec010e3e97d9c248e0001ba39e38b43e02ae227`; `zipalign -c -P 16 4` passou.

## CI da etapa 2 — `9e3ba4a`

- [Harness checks](https://github.com/taldoshawn/Opencode-local/actions/runs/50112263863): host, JVM Android e lint aprovados. No [XML publicado](https://github.com/taldoshawn/Opencode-local/actions/runs/50112263863/artifacts/17145636084), `VerificationHistoryTests`: 8 testes, zero falhas, erros ou ignorados.
- [Build ARM64 de revisão](https://github.com/taldoshawn/Opencode-local/actions/runs/50112263478) aprovado. [ZIP do APK](https://github.com/taldoshawn/Opencode-local/actions/runs/50112263478/artifacts/17145170477) SHA-256 `41779b9e1c7c47ab452246b8988b8eb1721f402583c5ecc3049d3841decbfbb6`; APK SHA-256 `3863d7821359415a9e74d8c667e8631a38e2d1efd6b6dff0cefbd561194fb267`, conferido contra `SHA256SUMS`. Manifesto verificado: `ai.opencode.standalone.recovery`, `versionCode=1`, `versionName=0.1.0`; ABI `arm64-v8a`.
- CI verificou assinatura v2 e 14 bibliotecas ARM64 alinhadas, com 7 checksums de runtime. Certificado de revisão SHA-256 `d981166f7d231eb91cdfb0d2a0b85223b8d190a2ab1637e53aaff37e4e1c71f0`, distinto da release anterior. Não é atualização da instalação existente. Sem teste em Moto G34, migração, TalkBack ou FPS.

## Proteção da distribuição ARM64

- 14 testes Python locais (identidade do APK: 5; recibos e ordem de versões: 9) passaram. O inventário das 17 releases públicas foi aceito no modo somente leitura: piso histórico `12` e nenhum recibo posterior no momento da auditoria.
- A saída real de `aapt2` e `apksigner` da release `v0.8.2-warp-preview` foi reconhecida pelo verificador com o pacote e certificado esperados. YAML e scripts Bash passaram validação estática; nenhuma chave foi lida ou usada para uma nova distribuição.
- O workflow manual assinado/público **não foi disparado**: sem novo APK de distribuição, sem tag criada e sem teste de atualização em aparelho. O build de revisão e os testes em push continuam separados da publicação.

### CI da etapa 3 — `03161e2`

- [Harness checks](https://github.com/taldoshawn/Opencode-local/actions/runs/50119507855): 54 testes Bun, 9 testes de recibos e 5 de identidade do APK passaram. Testes JVM Android e `lintDebug` passaram na terceira tentativa; as duas primeiras pararam no download de dependências com HTTP 429 do Maven Central.
- [Build ARM64 de revisão](https://github.com/taldoshawn/Opencode-local/actions/runs/50119508016): assinatura v2, 14 bibliotecas ARM64 alinhadas e 7 checksums do runtime verificados. [ZIP de revisão](https://github.com/taldoshawn/Opencode-local/actions/runs/50119508016/artifacts/17147986456), SHA-256 `8460f7ebb789490a5b3698e1d0fdd767745d0bbc95575af72f94eed566c7a234`. Não é atualização de distribuição. Nenhuma release pública ou migração no Moto G34 foi executada.

## Etapa de recuperação, contexto, interface e SAF

- Motor integrado no Linux x86_64 com Bun 1.4.4 e upstream fixado: 61 Bun passaram. O binário recompilado aprovou `goal_review`, `loop_restart`, `loop_descriptions`, `loop_repair`, `permissions`, `checks` e `write_checkpoint`.
- A fixture real de reinício matou o processo do motor depois de três falhas; o novo processo conservou a sessão e bloqueou a quarta execução sem produzir efeito adicional. O bloqueio é limitado a falhas assentadas, não garante reconciliação de comandos interrompidos.
- A fixture de contexto retornou a evidência em linha 1, coluna UTF-16 4804, com resposta dentro de 1024 bytes.
- Host JVM: 11 cenários do importador com sistema de arquivos real; um ensaio separado em dois processos verificou que o estágio ativo não é removido e que o estágio abandonado após encerramento abrupto pode ser recuperado. O adaptador SAF foi compilado contra o SDK Android 35. Também passaram seis casos de mascaramento/permissões e quatro casos de lógica do seletor em harnesses JVM; não são testes instrumentados.
- 14 testes Python de benchmark, incluindo seis da CLI com ADB simulado. Os 14 testes Python existentes de validação de distribuição também passaram. Não há números físicos de desempenho ou validação de migração no Moto G34. CI Android e APK ARM64 desta etapa devem ser registrados após conferência dos jobs.

## Cache isolado de dependências Android — `49c36b4`

- [Primeira execução](https://github.com/taldoshawn/Opencode-local/actions/runs/50132049462/job/154581717270) com cache vazio parou por HTTP 429 do Maven; nenhuma entrada foi gravada. Na [tentativa fria aprovada](https://github.com/taldoshawn/Opencode-local/actions/runs/50132049462/job/154593393318), testes JVM e lint passaram e o log confirmou a gravação da chave isolada.
- Na [nova execução no mesmo SHA](https://github.com/taldoshawn/Opencode-local/actions/runs/50132049462/job/154614411577), o CI restaurou a chave exata (~1,18 GB), não baixou a distribuição Gradle novamente, e repetiu testes e lint com sucesso. Gradle: 15m44s no frio e 14m53s no aquecido. Tempo do job pelos logs (inclui cache e artefatos): cerca de 16m44s e 16m01s. Uma única comparação no mesmo SHA demonstra reutilização, não ganho sustentado nem eliminação de erros 429.
- O cache inclui somente dependências e wrapper, em namespace específico do harness Android. Não contém chave de assinatura ou cache de configuração e não muda os workflows de release.

## APK isolado para teste — `2a0d8b5`

- [Harness checks](https://github.com/taldoshawn/Opencode-local/actions/runs/50153797767): host, Android JVM e lint aprovados. [Build ARM64](https://github.com/taldoshawn/Opencode-local/actions/runs/50153797697) aprovado; [ZIP do APK](https://github.com/taldoshawn/Opencode-local/actions/runs/50153797697/artifacts/17162184266) SHA-256 `ad57f662aec8a3675361d4b4301eff126a568125fe90577ccdc638c132f64071`.
- `OpenCode-Local-Teste-arm64.apk`: package `ai.opencode.standalone.benchmark`, separado da instalação diária. O CI conferiu rótulo, ABI, assinatura v2, zipalign de 16 KiB, 14 bibliotecas alinhadas e 7 checksums de runtime. Use pasta descartável para testar; não houve execução no Moto G34, publicação nem validação de migração de dados.
- [Protótipo do checkpoint Rust](https://github.com/taldoshawn/Opencode-local/actions/runs/50155188699): testes no host e link Android ARM64 aprovados. Não roda dentro deste APK. O teste WebView ainda não executou: a falta do PulseAudio e a inspeção direta do QEMU bloquearam o emulador; nova verificação no commit `6c8afa7`.

## WebView real em emulador Android — `6c8afa7`

- [Execução instrumentada](https://github.com/taldoshawn/Opencode-local/actions/runs/50157828322/job/154672370681): Android 35 x86_64, WebView do sistema, fixture local e o mesmo caminho MCP do app. O verificador do XML confirmou **1 teste executado, 0 falhas, 0 ignorados** (método `realSystemWebViewIsControlledThroughSameMcpAsAgent`). [Arquivo com os resultados](https://github.com/taldoshawn/Opencode-local/actions/runs/50157828322/artifacts/17165590991). A captura opcional não foi produzida.
- O fix `6c8afa7` verifica o launcher do SDK, não o QEMU fora de seu ambiente de bibliotecas; runtime do app não alterado. O resultado não valida o APK entregue num Moto G34 físico, sites reais, métricas de desempenho nem a integração do Rust.

## Identidade persistida no checkpoint Rust — `dd593ab`

- [CI Rust](https://github.com/taldoshawn/Opencode-local/actions/runs/50161801561) aprovou formatação, 11 testes de host e link do executável Android ARM64. Um caso auxiliar aparece ignorado na suíte porque o teste de retomada o executa como subprocesso.
- O formato opt-in guarda IDs opacos da tarefa e do workspace junto dos eventos na gravação atômica. O CI confirmou recusa de identidade incompatível, sem adoção silenciosa do formato legado. Uma retomada sem arquivo falha em vez de reiniciar a tarefa.
- Nenhum teste executou o Rust em Android, nem integrou o núcleo ao aplicativo. O APK entregue permanece igual.

## Protocolo experimental Rust — `be0a4c5`

- [Rust CI](https://github.com/taldoshawn/Opencode-local/actions/runs/50164636873): 12 testes no host e link ARM64 aprovados. O subprocesso real recusou segunda inicialização, IDs de escopo diferentes e uma nova intenção pendente; a inspeção do estado não reexecutou ferramentas. O ensaio que combina encerramento abrupto com o modo vinculado está no descendente `0a0b117` e precisa de validação própria. Não é execução do Rust no app.

## Compatibilidade entre APKs de teste assinados no CI

- O APK entregue [2a0d8b5](https://github.com/taldoshawn/Opencode-local/actions/runs/50153797697/job/154658167327) e o APK posterior não entregue [8731ce2](https://github.com/taldoshawn/Opencode-local/actions/runs/50155749974/job/154666067298) têm o mesmo package `ai.opencode.standalone.benchmark`, mas certificados SHA-256 distintos (`e5ecb502…ef61a` e `4e48fa71…72763`). Esses APKs não são candidatos a atualização direta um do outro. Não desinstale para contornar essa incompatibilidade: há risco de perder os dados locais dessa instalação de teste.
- Antes de oferecer uma segunda prévia, verifique o par package/certificado. Uma edição experimental separada deve ter identificação própria; uma série que promete atualizar a mesma instalação precisa de assinatura estável dedicada e teste de atualização. Nenhuma mudança de assinatura ou publicação foi feita.

### Encerramento abrupto com checkpoint vinculado — `0a0b117`

- [CI Rust](https://github.com/taldoshawn/Opencode-local/actions/runs/50166038571): 13 testes host passaram, incluindo encerramento abrupto entre intenção e confirmação no modo vinculado. Houve recusa do ID errado, leitura sem gravar, recuperação explícita e idempotente, e desbloqueio só após confirmação do ID correto. O link ARM64 passou, sem execução física.
- [Novo teste Android x86_64](https://github.com/taldoshawn/Opencode-local/actions/runs/50167206419) usa um emulador descartável para executar o binário Rust fora do app. Pendente. Não adiciona o Rust ao APK entregue.
- A [primeira execução x86_64 no emulador](https://github.com/taldoshawn/Opencode-local/actions/runs/50167206419/job/154705471179) abriu o Android 35, iniciou o binário Rust e falhou antes de gravar: a biblioteca padrão do Rust 1.91.1 devolveu `try_lock() not supported` no Android. [A implementação Android de `flock`](https://github.com/rust-lang/rust/pull/157038) entrou no Rust 1.98. O [novo candidato e6f431a](https://github.com/taldoshawn/Opencode-local/commit/e6f431a85cbe33f6ddfb9a70cde64caf85382336) fixa 1.98.0 no teste x86_64; não remove o lock nem muda o APK. Aguardando reexecução.
- O [reteste com Rust 1.98.0](https://github.com/taldoshawn/Opencode-local/actions/runs/50170054176/job/154715379483) passou no Android 35 x86_64. O binário iniciou e gravou sob lock, recusou outro escopo e uma segunda operação pendente, persistiu a revisão uma só vez e aceitou nova operação só após confirmação. O SHA-256 mudou de `bcdf70f4…c645f` para `318b70b7…60b78` na primeira recuperação e permaneceu igual na segunda. [Resultado de runtime](https://github.com/taldoshawn/Opencode-local/actions/runs/50170054176/artifacts/17169644418). Esta prova é do binário pelo shell do emulador, não do app ou de um dispositivo ARM64.
- [6294a34](https://github.com/taldoshawn/Opencode-local/commit/6294a345bc045db6e7808635a5202c319bea38c4) fixa a mesma versão no link ARM64; o host mantém o teste de compatibilidade em Rust 1.91.1. Sem APK novo.
- [Link ARM64 com Rust 1.98.0 aprovado](https://github.com/taldoshawn/Opencode-local/actions/runs/50172738570/job/154724788534): ELF64 AArch64, interpretador `/system/bin/linker64` e quatro segmentos LOAD alinhados. Testes do host também aprovados. Link não é execução ARM64 nem resultado da prévia em desenvolvimento.

## Primeira prévia Rust ARM64 assinada — `4e2ef45`

- [Build ARM64](https://github.com/taldoshawn/Opencode-local/actions/runs/50176789636/job/154738930424) compilou, verificou e publicou o APK experimental como artefato do Actions, sem release.
- No [XML do teste x86_64](https://github.com/taldoshawn/Opencode-local/actions/runs/50176789636/artifacts/17173951446), o teste do seletor parou na comparação da altura do contêiner (470 dp nos dois casos), antes de verificar as medidas dos textos. O checkpoint não chegou a rodar dentro do app. Não é um passe de layout nem de instrumentação; este APK não é o da entrega.
- Próximo candidato mede o texto efetivamente renderizado em 280 dp, em português, a 1×/2×, com o controle de esforço visível. O CI tenta os testes independentes mesmo quando um deles falha, mas a falha ainda reprova a execução.

## Prévia Rust com teste dentro do app — `2c91e7c`

- [Reteste instrumentado](https://github.com/taldoshawn/Opencode-local/actions/runs/50179037489/job/154760338054) após HTTP 429 do Maven: APK experimental instalado em Android 15/API 35 x86_64. [XML](https://github.com/taldoshawn/Opencode-local/actions/runs/50179037489/artifacts/17176222834): um caso de checkpoint executado no contexto do app, sem falhas nem ignorados. Verificou escopo por tarefa/workspace, retomada explícita sem replay e recuperação idempotente. Não testa o motor completo.
- No mesmo artefato: 26 testes selecionados sem falhas (2 adaptador, 2 transferência, 21 transcript, 1 seletor). O seletor conferiu “Contexto” e “Saída” completos em pt-BR, 280 dp, fontes 1× e 2× em Robolectric. [Harness checks](https://github.com/taldoshawn/Opencode-local/actions/runs/50179037495) aprovado, inclusive JVM e lint.
- [APK ARM64 assinado](https://github.com/taldoshawn/Opencode-local/actions/runs/50179037489/artifacts/17173884300): pacote `ai.opencode.standalone.rustcheckpoint`, assinatura v2 de teste, 15 bibliotecas ARM64 alinhadas a 16 KiB e 7 checksums internos. ZIP e checksum do APK validados; SHA-256 APK: `7bac2a8b5693b9853882d8ebd39e88b54fdd901cd1995aee8ea2e098dfb17ce2`. Não houve release, execução ARM64 em dispositivo físico, teste Android 17 ou migração do banco e sessões.

## Verificação local do próximo candidato

- Rust 1.91.1: formatação e 18 testes passaram (um auxiliar ignorado como teste independente e chamado pelos testes de interrupção); 30 repetições da suíte de recuperação passaram após a correção da trava; `cargo check` AArch64 Android passou. A paridade de decisões em memória é validada pelo mesmo roteiro no Bun e no Rust; não é paridade do backend.
- Bun 1.4.4 com fonte upstream fixada: 62 testes passaram. As 25 verificações Python de benchmark/instrumentação passaram e o verificador mais estrito aceitou o relatório Android real da prévia anterior, de exatamente um caso em `emulator-5554`.
- Nos ensaios JVM locais, 9 testes de importação/transferência e 3 do seletor passaram. A compilação ARM64 e as provas Android do candidato dependem do CI. A fixture de perf usou ADB simulado nos testes locais, sem medição de aparelho.

## Retomada de exportação e espera local

- No candidato `be62fe3`, o [job Android 15](https://github.com/taldoshawn/Opencode-local/actions/runs/50187222062/job/154774996495) não chegou a compilar o app: houve cache miss e o Gradle não encontrou dois componentes transitivos do plugin Kotlin antes da instrumentação. A próxima corrida volta ao cache somente leitura do setup-gradle que passou na prévia anterior; não altera as versões do SDK, Gradle ou Kotlin.
- A exportação aguarda o seletor com um identificador temporário privado, sem incluir texto da sessão no estado salvo da tela. Nos testes JVM, 14 casos de transferência/importação passaram, inclusive recriação simulada, cancelamento, expiração e falha de destino. A interação SAF precisa de teste Android separado.
- O Rust retomou a observação de fixture após interrupção com o mesmo ID, exige autorização novamente, bloqueia resultados desatualizados e oferece recibos estáveis para deduplicar aviso e retomada no consumidor. Ainda não é integração com o provedor, o app ou seu motor padrão; o efeito externo não é prometido exatamente uma vez. Passaram 24 testes Rust host (dois auxiliares executados em subprocessos), checagem ARM64 e quatro cenários locais de espera no motor Bun de referência.
