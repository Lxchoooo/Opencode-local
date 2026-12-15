# Estado da variante Rust e evidências

Base preservada: `codex/harness-reliability`, commit `fbb5e15406165d5e5d59b39c80a6b13f9af14244`.
Variante: `rust/android-native`, projeto independente `rust-android/`.

## Revisão da implementação anterior

- `app/src/main/kotlin/ai/opencode/app/local/LocalEngineClient.kt:151` cria o processo separado do motor, com API HTTP local. A linha 183 documenta o uso prévio de `--smol` e a necessidade de JIT para o FFI do terminal.
- `LocalPerformance.kt` descreve explicitamente uma política de disco. O switch `low-memory` e a limpeza de caches antigos não constituem uma medição ou um limite de heap.
- `LocalMemorySnapshot.kt` já distingue PSS, RSS e valores indisponíveis e tenta observar processos do app e do motor. Esses valores não devem ser trocados entre si para anunciar ganhos.
- A UI anterior usa Compose e vários módulos e integrações. Nesta variante, a interface é composta por Rust via JNI com widgets Android e uma ponte Java pequena. O Android continua carregando ART e suas classes de framework.

Essas observações de código identificam componentes removidos da arquitetura nova. Não são um perfil do aparelho do usuário e não demonstram a origem exata dos 500 MB relatados.

## Arquitetura nova

Um processo do aplicativo contém os widgets Android, controle da interface em Rust e um worker Rust de agente. Não inicia Bun, Node, servidor HTTP local ou processo próprio de motor. A rede usa HTTPS em fluxo, e os arquivos ficam em um diretório com capacidades. O worker aguarda decisões humanas em canal, sem inferência durante a espera. Cada comando ou modificação exige confirmação individual.

Os limites de histórico, eventos, saída, arquivos e entradas estão no código. Ferramentas retornam dados reais, incluindo SHA-256, truncamento e códigos de saída. A conclusão do loop do modelo é apresentada como conclusão das etapas do modelo, sem converter isso automaticamente em prova de testes aprovados.

A ponte Java é necessária para o ciclo de vida e integração oficial Android. Esta variante não é uma interface Rust desenhada por uma WebView, nem uma camada Rust que continua carregando o motor Bun.

## Estado da verificação

A execução inicial do núcleo teve sete testes aprovados. A revisão seguinte teve dez testes aprovados, incluindo processos reais, cancelamento e saída limitada.
O build ARM64 dessa revisão passou na compilação nativa, montagem release com R8, lint e alinhamento de 16 KiB.
A versão mais recente teve **onze testes aprovados**, incluindo o teste de histórico excessivo, e a checagem de compilação do adapter JNI no host.

O artefato ARM64 é sem assinatura e identificado como UNSIGNED. A assinatura permanente do preview anterior está no workspace inacessível. Não foi publicada uma chave descartável para aparentar compatibilidade de futuras atualizações.

A execução do emulador passou, incluindo instalação, abertura, hierarquia da UI, entrada de texto nativa, rotação e ausência de exceção fatal. Os logs e screenshots estão nos artefatos do Actions. Uma medição x86_64 em emulador não valida desempenho ou consumo em um aparelho ARM64. Não foram feitas chamadas com modelos reais nem comparação equivalente antes/depois.

## Paridade e limites

A variante é alpha e tem escopo menor que o app anterior. Veja a lista explícita de integrações não portadas no README.
Menor tamanho do APK e ausência de runtimes adicionais são propriedades observáveis da construção; não provam, isoladamente, RAM, bateria, latência ou qualidade do agente.
Não houve remoção das funcionalidades da branch anterior ou modificação das releases existentes.

## Resultado verificado em 15/12/2026 UTC

- Código compilado: `05fb452ffe58d4a168c88401a4436d9dd38f0c09`.
- [Execução de CI aprovada](https://github.com/taldoshawn/Opencode-local/actions/runs/49441811938).
- [APK ARM64 sem assinatura, hashes e metadados](https://github.com/taldoshawn/Opencode-local/actions/runs/49441811938/artifacts/16833602052).
- [Screenshots, hierarquias e medições do emulador](https://github.com/taldoshawn/Opencode-local/actions/runs/49441811938/artifacts/16833937198).
- Os artefatos têm retenção de 30 dias. O código e este relatório permanecem na branch.
- APK ARM64: **1.984.059 bytes**, cerca de 1,89 MiB. O arquivo ZIP do artefato tem 1.181.529 bytes; esses tamanhos não representam RAM.
- SHA-256 do ZIP do artefato informado pelo GitHub: `2b1bb005307f81f1047d6f484a7fef3681eb753a2ac45361baad9d78a726436d`. O SHA-256 específico do APK está no arquivo SHA256SUMS dentro do ZIP.

| Snapshot Android 15/API 35 x86_64 | PSS em KiB | RSS em KiB |
| --- | ---: | ---: |
| Após abertura e coleta de hierarquia | 17.373 | 137.996 |
| Após rotação | 17.247 | 138.936 |

A primeira leitura equivale aproximadamente a **16,97 MiB PSS / 134,76 MiB RSS**. É uma leitura pontual logo após abrir uma sessão vazia, com código de release, sem inferência e sem tarefa de programação. Não é média de uso prolongado, memória durante inferência, teste de bateria ou resultado em ARM64 físico. Não foi medida a versão anterior no mesmo emulador e com o mesmo escopo. A alpha também tem menos integrações. **Nenhuma redução percentual comparável foi demonstrada.**

## Falhas reais encontradas e correções

1. O setup Android tentou instalar o antigo pacote SDK `tools`, removido do catálogo. A configuração foi corrigida para `platform-tools`.
2. O emulador 37.3.10 exigiu 7.372,80 MB de userdata e encontrou somente 3.860,14 MB livres. A opção de partição menor não reduziu a exigência da imagem. A CI agora remove ferramentas dispensáveis do runner, libera os arquivos reproduzíveis de compilação e exige pelo menos 10 GiB livres antes de iniciar o AVD. A execução seguinte passou.
3. A revisão do código identificou perda de visibilidade de autorizações recentes quando o transcript atingia seu limite. O buffer visível agora preserva o trecho mais recente e mostra os resultados reais das ferramentas.
4. A restauração de histórico fazia iteração de arquivo byte a byte. Foi substituída por leitura em bloco limitada. Preferências também têm leitura limitada. Essas alterações foram testadas, sem inventar uma medição de aceleração.
5. A indisponibilidade do executor do workspace impediu acesso ao keystore privado. A construção foi realizada pelo Actions. O APK ARM64 permanece explicitamente sem assinatura; não foi usada chave descartável nesse artefato. A chave efêmera usada exclusivamente no emulador não foi publicada e foi excluída durante a CI.

## Arquivos adicionados

- `rust-android/Cargo.toml` e `.gitignore`: workspace e perfil otimizado.
- `rust-android/engine/Cargo.toml` e `engine/src/lib.rs`: motor, streaming, histórico, ferramentas, permissões, processos e onze testes.
- `rust-android/android-native/Cargo.toml` e `android-native/src/lib.rs`: composição da interface em Rust, JNI e estado compartilhado.
- `rust-android/android/settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `app/build.gradle.kts` e `app/proguard-rules.pro`: build Android independente.
- `rust-android/android/app/src/main/AndroidManifest.xml`, `java/ai/opencode/rust/MainActivity.java` e `res/values/styles.xml`: ciclo de vida, callbacks oficiais, medição PSS/RSS, pacote independente e tema.
- `rust-android/scripts/package-notices.py`: avisos de licença e metadados de dependências.
- `rust-android/tests/android-smoke.sh`: instalação, abertura, rotação e evidências reais do emulador.
- `.github/workflows/rust-android.yml`: testes, ARM64, lint, verificações ELF/APK e emulador.
- `rust-android/README.md` e `VALIDATION.md`: arquitetura, uso, limitações e evidências.

## Pendências que impedem afirmar reconstrução completa

Assinar o APK ARM64 com chave permanente recuperada ou provisionada em armazenamento privado persistente; instalar e medir em aparelho físico ARM64; testar inferência e ferramentas com provedores reais; validar uso prolongado e recuperação; e portar as integrações listadas no README. **Nenhum modelo real foi validado nesta execução.** O aplicativo anterior, suas conversas e releases permanecem preservados.
