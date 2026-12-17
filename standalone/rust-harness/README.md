# Núcleo de checkpoint Rust (etapa inicial)

Protótipo independente do OpenCode Local. Modela intenções, estados de tarefa e recuperação de interrupções. A referência arquitetural é o harness público do Codex; não importa código do Codex e não contém um agente de IA, executor de comandos, integração de provedor ou frontend. O APK de teste continua usando o motor TypeScript/Bun. Nenhum ajuste de WARP ou de cotas faz parte do protótipo.

O protótipo grava um histórico pequeno e de formato versionado em uma pasta privada já existente, com bloqueio de escritor, arquivo temporário, sincronização, troca atômica e sincronização do diretório. Ao reabrir, uma intenção sem confirmação aparece como `NeedsReview`. Só evidência positiva de efeito aplicado ou não aplicado pode liberar a próxima operação; no utilitário de demonstração essa evidência é declarada pelo operador, não verificada pelo app. Nem o journal nem o CLI executam ou repetem ferramentas. O estado `Completed` encerra a máquina de estados, mas não comprova que uma tarefa do usuário foi bem-sucedida.

```sh
cargo +1.91.1 test --manifest-path standalone/rust-harness/Cargo.toml --locked --offline --all-targets
rustup target add --toolchain 1.91.1 aarch64-linux-android
cargo +1.91.1 check --manifest-path standalone/rust-harness/Cargo.toml --locked --offline --all-targets --target aarch64-linux-android
```

Para gerar um binário Android posteriormente, use o NDK já fixado pelo projeto e `CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER` apontando para `aarch64-linux-android33-clang`, com `-C link-arg=-Wl,-z,max-page-size=16384`. `cargo check` não executa o linker, não gera APK e não roda em um aparelho.

Limites: até 4.096 eventos, sem compactação; checksum detecta corrupção acidental, não autentica o arquivo; a identidade da tarefa ainda depende da seleção de um caminho privado distinto pelo chamador. Próxima etapa: vincular tarefa e workspace ao formato, ligar um adaptador de teste no Android sem mudar o motor padrão e provar paridade com a implementação atual. Os testes no Linux incluem interrupção de um subprocesso, não simulação ou verificação de queda de energia. Ainda não há benchmark pareado de RAM ou latência no Moto G34.
