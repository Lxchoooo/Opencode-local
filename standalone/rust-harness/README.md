# Núcleo de checkpoint Rust (etapa inicial)

Protótipo independente do OpenCode Local. Modela intenções, estados de tarefa e recuperação de interrupções. A referência arquitetural é o harness público do Codex; não importa código do Codex e não contém um agente de IA, executor de comandos, integração de provedor ou frontend. O APK de teste continua usando o motor TypeScript/Bun. Nenhum ajuste de WARP ou de cotas faz parte do protótipo.

O protótipo grava um histórico pequeno e de formato versionado em uma pasta privada já existente, com bloqueio de escritor, arquivo temporário, sincronização, troca atômica e sincronização do diretório. Ao reabrir, uma intenção sem confirmação aparece como `NeedsReview`. Só evidência positiva de efeito aplicado ou não aplicado pode liberar a próxima operação; no utilitário de demonstração essa evidência é declarada pelo operador, não verificada pelo app. Nem o journal nem o CLI executam ou repetem ferramentas. O estado `Completed` encerra a máquina de estados, mas não comprova que uma tarefa do usuário foi bem-sucedida.

```sh
cargo +1.91.1 test --manifest-path standalone/rust-harness/Cargo.toml --locked --offline --all-targets
rustup target add --toolchain 1.91.1 aarch64-linux-android
cargo +1.91.1 check --manifest-path standalone/rust-harness/Cargo.toml --locked --offline --all-targets --target aarch64-linux-android
```

Para gerar um binário Android posteriormente, use o NDK já fixado pelo projeto e `CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER` apontando para `aarch64-linux-android33-clang`, com `-C link-arg=-Wl,-z,max-page-size=16384`. `cargo check` não executa o linker, não gera APK e não roda em um aparelho.

Limites: até 4.096 eventos, sem compactação; checksum detecta corrupção acidental, não autentica o arquivo; a variante `checkpoint-bound` valida os identificadores de tarefa/workspace além do caminho privado. A prévia Android executou o adaptador de checkpoint no emulador, mantendo TypeScript/Bun como motor padrão. A execução Android usa Rust 1.98 ou mais novo para o bloqueio de arquivo; a checagem de tipos não exige esse suporte em tempo de execução. Os testes no Linux incluem interrupção de um subprocesso, não simulação ou verificação de queda de energia. Ainda não há benchmark pareado de RAM ou latência no Moto G34.

## Paridade da proteção contra repetição

`RetryGuard` modela, em memória, a admissão e o resultado observado pelo `HarnessRetry` do motor TypeScript. O núcleo usa chaves de sessão/operação derivadas pelo chamador, sem receber o conteúdo das ferramentas. Mantém os limites atuais: 512 operações recentes, janela de 60 s, bloqueio após 2/3/4 falhas conforme o esforço e contador saturado em 255. Consultar ou recusar não conta como falha. Sucesso limpa a chave e progresso limpa a sessão.

O teste Rust e o teste Bun leem o mesmo [roteiro determinístico](tests/fixtures/harness-retry-parity.tsv) e verificam contagem, tipo da falha, tempo restante, isolamento, regressão do relógio e expiração. No roteiro, `shell0` e `shell1` representam o mesmo comando com descrições diferentes: Bun comprova a normalização já existente; o núcleo Rust recebe a identidade já derivada. Outros testes Rust exercitam despejo da operação menos recente e resultados simultâneos. O núcleo não substitui o SQLite, não executa ou repete ferramentas e ainda não é chamado pelo app ou pelo motor ativo.

```sh
bun test standalone/tests/harness-retry.test.ts standalone/tests/harness-retry-parity.test.ts
cargo +1.91.1 test --manifest-path standalone/rust-harness/Cargo.toml --locked --offline --all-targets
```

## Paridade da espera em segundo plano

`WaitJournal` é um contrato local para observar uma operação remota que **já existe**. O chamador registra IDs opacos da sessão, do job, do alvo e do recibo antes de conectar o observador. Ao reabrir, o prazo original e os IDs continuam iguais; uma confirmação nova de permissão emite uma geração nova de observação. Respostas de outro alvo ou de uma geração anterior são recusadas. Cancelar interrompe só a observação local, sem alterar a operação remota nem acordar o modelo. Prazo vencido e permissão revogada são estados locais, distintos de uma conclusão remota.

Enquanto espera, o núcleo não solicita inferência. Quando recebe um estado terminal correspondente, grava primeiro o resultado, então disponibiliza um aviso com ID de recibo estável. O app deve deduplicar e admitir o aviso de forma durável antes de confirmá-lo ao journal; somente depois aparece o pedido de retomada da sessão, também deduplicável por recibo, sem novo prompt do usuário. Se houver interrupção antes da confirmação, o mesmo ID reaparece. Sem um consumidor que grave e deduplique a admissão do aviso e da retomada, não há garantia de execução única fora do journal.

Os testes locais usam uma caixa de entrada de teste que confirma recibos estáveis e encerram de fato um subprocesso durante a espera. Eles não contatam GitHub, APKLint ou um modelo, não disparam execuções e não evidenciam desligamento abrupto do dispositivo. Os testes separados do motor TypeScript em `standalone/tests/host-tools.py` verificam essas interações com servidor local controlado: `github_wait_restart`, `wait_cancel`, `wait_revoked` e `wait_reapprove`. Este journal Rust ainda não foi conectado a esse motor nem ao app.
