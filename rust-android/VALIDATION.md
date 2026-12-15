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

## Rust Android 0.2.0

A [execução 49451843031](https://github.com/taldoshawn/Opencode-local/actions/runs/49451843031)
compilou a revisão `e479a6c28cb0c1bc69a094ab7fea8606df84c8b1`. O motor e o adaptador
JNI passaram em 17 testes e checagem Rust no host. A compilação do APK ARM64
otimizado passou no lint, no alinhamento ELF/APK de 16 KiB e na verificação de
conteúdo que exige uma única biblioteca nativa ARM64.

A variante implementa projetos e conversas separados, importação JSON e
Markdown via seletor de documentos, exportação, editor, pesquisa, catálogo do
provedor, streaming e o ciclo de autorização, chamada da ferramenta e retorno
do resultado ao modelo. Checkpoints registram revisões, versões anteriores e
resultado de publicação. A restauração verifica os arquivos antes de começar e
recusa revisões alteradas depois. O código se inspira na separação entre sessão,
aprovação e execução do Codex, sem copiar componentes do Codex.

O APK assinado tem 2.119.386 bytes. Foi assinado localmente com a chave
permanente reaproveitada do preview e verificado pelo apksigner. A identificação
do aplicativo é `ai.opencode.local.rust` e a versão Android é `versionCode=2`.

- SHA-256 do APK assinado: `3ce76448d891cab8920c7172f0994dbe96e6ac82d6b32f5596a84f2ddf45c1aa`.
- SHA-256 do certificado de assinatura: `3ceaf4d0d00cce5a4ed7d0ed8bf81d50b68b419e0b2e63bd192c6a26b69cd47f`.
- [Ver a versão no GitHub](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.2.0-rust-preview).

O catálogo público do OpenRouter retornou 469 entradas, incluindo
`z-ai/glm-5.3:free` e `~z-ai/glm-latest:free`. O catálogo público do Zen retornou
129 entradas. A conexão direta Rust da Cloud não alcançou o Zen. Pelo proxy
disponível nesse ambiente, o endpoint de inferência para
`deepseek-v4.1-flash-free` retornou HTTP 429 e Retry-After. Esses resultados
confirmam a listagem pública, mas não uma inferência bem-sucedida.

Ainda faltam a validação em aparelho ARM64, avaliação de modelos reais,
comparação de memória com a edição anterior na mesma carga e portabilidade
das integrações enumeradas no README.

O primeiro teste de dispositivo registrou uma falha real na criação de
arquivo, causada pela operação de hard link. A versão corrigida publica por
renomeação que recusa sobrescrever o destino. Um teste de regressão preserva
a criação concorrente. O novo teste Android passou da abertura à criação de
projeto e arquivo, edição, reabertura, restauração de checkpoint, navegação de
provedor e rotação. O [artefato de evidências do emulador](https://github.com/taldoshawn/Opencode-local/actions/runs/49451843031/artifacts/16838551981)
contém as hierarquias, as capturas e os registros do Android 15 x86_64.

| Momento do teste                      | PSS em KiB | RSS em KiB |
| ------------------------------------- | ---------: | ---------: |
| Logo após abrir o chat vazio          |     17.746 |    137.676 |
| Após o percurso do editor e a rotação |     20.677 |    121.360 |

O segundo snapshot também registrou 5.286 KiB de Swap PSS. A primeira leitura
equivale a aproximadamente 17,3 MiB PSS e 134,4 MiB RSS. São leituras pontuais
do emulador sem inferência, sem medições no aparelho do usuário.

## Rust Android 0.3.0

A [CI 49454231695](https://github.com/taldoshawn/Opencode-local/actions/runs/49454231695)
validou a revisão `f3b721a6292f9dac4dee9e85f5baf31c76274ece`. Os 19 testes
Rust passaram. O APK ARM64 de release foi otimizado com R8 e aprovado
no lint e nas verificações de alinhamento ELF/APK de 16 KiB.

O emulador Android 15 x86_64 abriu a variante, criou um projeto, editou
e reabriu um arquivo, restaurou um checkpoint, exibiu a tela de verificações
e passou pela rotação. O teste também selecionou um endpoint local
deliberadamente indisponível, enviou uma tarefa, encerrou o processo,
reabriu o aplicativo, retomou a tarefa persistida e encerrou a pendência.
Esse teste não realizou inferência externa. A aprovação, execução de
comandos e invalidação das verificações foram exercitadas em testes Rust
com comandos reais no host. O [artefato do teste de dispositivo](https://github.com/taldoshawn/Opencode-local/actions/runs/49454231695/artifacts/16840013427)
contém os snapshots, hierarquias e medições.

| Snapshot no emulador | PSS em KiB | RSS em KiB |
| --- | ---: | ---: |
| Após abertura do chat vazio | 17.060 | 137.492 |
| Após o percurso e rotação | 19.104 | 115.596 |

O segundo snapshot registrou 286 KiB de Swap PSS. A leitura inicial
equivale a aproximadamente 16,7 MiB de PSS e 134,3 MiB de RSS. Os
snapshots não demonstram redução de RAM em aparelho físico ARM64 ou
durante uma inferência real.

O APK ARM64 assinado tem 2.229.978 bytes, pacote `ai.opencode.local.rust`,
`versionCode=3` e o mesmo certificado da 0.2.0. SHA-256 do APK
`e0607468c74e69943c191400669c8de5cc2c3527e780f448dad316f25134d60f`.
[Release 0.3.0 no GitHub](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.3.0-rust-preview).

O diário da tarefa persiste antes da execução de ferramentas. Resultados
pendentes continuam incertos e não são repetidos automaticamente. A tela
de verificações lê evidências do disco e a validade se restringe aos
arquivos declarados. Na 0.3.0 o rótulo **interrompida** indica ausência
de resultado gravado e pode aparecer se a tela for aberta durante a
execução. A branch de desenvolvimento do GitHub Actions distingue esse
caso como **sem resultado**. Retomar uma tarefa exige ação explícita.

O [porte inicial do acompanhamento do GitHub Actions](https://github.com/taldoshawn/Opencode-local/tree/rust/github-actions/rust-android)
está na revisão `5de8095` em branch separada. Passou por 20 testes no
host e checagem Rust para Android ARM64. O porte ainda depende de
validação em dispositivo e não está incluído neste APK.

## Rust Android 0.4.0

A [CI 49455966502](https://github.com/taldoshawn/Opencode-local/actions/runs/49455966502)
validou o código `0983bca943b2357d95a80376d3106065d8d7f018`. Passaram
20 testes Rust sem rede, um teste de leitura real do GitHub Actions,
a compilação ARM64, o lint, a verificação de alinhamento de 16 KiB e a
instalação e execução em emulador Android 15 x86_64.

O teste real consultou o run privado `49454231695` e confirmou a
identidade, a conclusão e a presença de jobs e artefatos. O teste
determinístico verifica espera com backoff, rejeição de ID divergente
e ausência de consultas antecipadas após um pedido de espera. O
emulador verificou editor, checkpoints, tela de verificações, campo do
token GitHub e retomada da tarefa após encerrar o processo. Não foi
usado um modelo externo no teste Android.

| Snapshot no emulador | PSS em KiB | RSS em KiB |
| --- | ---: | ---: |
| Após abertura do chat vazio | 17.488 | 138.088 |
| Após o percurso e rotação | 20.326 | 116.088 |

O segundo snapshot também registrou 274 KiB de Swap PSS.
[Logs e evidências do emulador](https://github.com/taldoshawn/Opencode-local/actions/runs/49455966502/artifacts/16841416122).

O [APK publicado](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.4.0-rust-preview)
tem 2.242.266 bytes e SHA-256
`1ccb3881bf792c853f8195c9c9f1ad8db92cfbc5c363bef893e0544a787d98a5`.
O certificado é o mesmo das versões Rust anteriores.

A branch [rust/github-resume](https://github.com/taldoshawn/Opencode-local/tree/rust/github-resume/rust-android)
implementa o disparo autorizado e a retomada da consulta do ID original
antes de pedir nova inferência. O [teste ao vivo da API](https://github.com/taldoshawn/Opencode-local/actions/runs/49457076916)
disparou o workflow isolado de teste e acompanhou a execução real até o
sucesso, sem publicar artefatos ou releases. O APK 0.4.0 cobre somente
o acompanhamento de execuções existentes. O restante está em validação
para a versão seguinte. PSS e RSS no aparelho físico ARM64 seguem sem
medição nesta execução.

## Rust Android 0.5.0

A [CI 49458297629](https://github.com/taldoshawn/Opencode-local/actions/runs/49458297629)
aprovou o código `88d98cc9018f135e80b9ae918ce4a29509e2240a` com 22 testes
Rust sem rede, teste real de disparo e acompanhamento, build ARM64, lint,
alinhamento de 16 KiB e instalação e uso em emulador. O teste real disparou
o [workflow isolado 49458401638](https://github.com/taldoshawn/Opencode-local/actions/runs/49458401638)
e conferiu a conclusão usando o ID retornado. Ele não publicou nem
alterou releases. Os testes Rust também cobrem o vínculo da espera
persistida ao ID autorizado, a verificação do prazo e a reinserção da
credencial sem persistir o token.

O primeiro teste de emulador da 0.5.0 teve uma falha de infraestrutura.
O XML mostrou um aviso de que o Pixel Launcher não respondia por cima da
atividade. O teste passou a repetir a abertura apenas diante desse aviso
específico, preservando o diagnóstico para avisos do aplicativo. A nova
execução verificou o editor, checkpoints, tela de verificação,
retomada ordinária de uma tarefa após encerrar o processo e rotação.
A retomada de uma espera real foi testada pelo vínculo no motor;
o percurso Android usou uma falha de rede controlada.

| Snapshot Android 15 x86_64 | PSS em KiB | RSS em KiB |
| --- | ---: | ---: |
| Após abertura do chat vazio | 18.136 | 138.876 |
| Após o percurso e rotação | 19.649 | 116.740 |

Após a rotação também foram registrados 282 KiB de Swap PSS.
[Capturas, hierarquias e métricas](https://github.com/taldoshawn/Opencode-local/actions/runs/49458297629/artifacts/16841394151).

O [APK ARM64 publicado](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.5.0-rust-preview)
tem 2.262.746 bytes, mesmo pacote e certificado das prévias Rust anteriores
e `versionCode=5`. SHA-256 do APK
`15e1a12bd206fbdba90eb335bb81c12d26ab5efffa1a961b6a08486c216febd2`.

O [MCP Streamable HTTP](https://github.com/taldoshawn/Opencode-local/tree/rust/mcp/rust-android)
passou em 25 testes Rust, incluindo uma sessão HTTP completa com descoberta,
validação e chamada em um fixture local. A descoberta no MCP público também
passou na [CI 49459097111](https://github.com/taldoshawn/Opencode-local/actions/runs/49459097111).
O [editor com símbolos de Tree-sitter](https://github.com/taldoshawn/Opencode-local/tree/rust/code-outline/rust-android)
passou em 27 testes locais com seis famílias de linguagens. A
[CI 49459715557](https://github.com/taldoshawn/Opencode-local/actions/runs/49459715557)
está validando a integração Android e as medições de memória. Essas
duas etapas ainda não integram o APK 0.5.0.

## Rust Android 0.6.0

A [CI 49459097111](https://github.com/taldoshawn/Opencode-local/actions/runs/49459097111)
aprovou a revisão `68d71df72ae670d197b815ef8f735a52833e2d48`, com 25 testes
Rust, consulta ao catálogo MCP público do DeepWiki, build ARM64, lint e teste
em emulador. Os testes do motor verificaram negociação de sessão MCP,
descoberta, validação de parâmetros, chamada HTTP e correlação pelo ID da
resposta SSE. O teste externo apenas enumerou ferramentas públicas. O teste
Android verificou o campo de configuração MCP e os fluxos de editor,
checkpoint, verificação, recuperação após reinício e rotação.

| Snapshot Android 15 x86_64 | PSS em KiB | RSS em KiB |
| --- | ---: | ---: |
| Após abertura do chat vazio | 19.260 | 139.004 |
| Após o percurso e rotação | 20.477 | 121.564 |

Após a rotação, o Swap PSS foi 268 KiB. O
[artefato de evidências](https://github.com/taldoshawn/Opencode-local/actions/runs/49459097111/artifacts/16841868037)
contém os dados do emulador. As medições não incluem inferência nem um
telefone ARM64.

O [APK ARM64 publicado](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.6.0-rust-preview)
tem 2.287.322 bytes, pacote `ai.opencode.local.rust`, `versionCode=6` e a
assinatura permanente das prévias Rust. O SHA-256 é
`2e0f49b523684194cfd049e8296e0c65e8e54189154cb4ab1774f3857466b0b1`.

## Rust Android 0.7.0

A [CI 49459715557](https://github.com/taldoshawn/Opencode-local/actions/runs/49459715557)
aprovou a revisão `9e1e18ccc46274ced03d2f4cf2a5b439ca2784f8`: 27 testes Rust,
build ARM64 com alinhamento de 16 KiB, lint e teste de interface no emulador.
O teste Android escreveu e reabriu um arquivo Rust, verificou a função
`hello` na linha 1 na tela de símbolos e voltou ao editor. Os testes do
motor verificaram seis gramáticas, paginação e indicação de erro sintático.
A operação não consulta LSP nem fornece diagnósticos de compilador.

| Snapshot Android 15 x86_64 | PSS em KiB | RSS em KiB |
| --- | ---: | ---: |
| Após abertura do chat vazio | 19.739 | 140.124 |
| Após símbolos, editor, recuperação e rotação | 20.044 | 116.696 |

Após o percurso, o Swap PSS foi 326 KiB. A
[evidência de dispositivo](https://github.com/taldoshawn/Opencode-local/actions/runs/49459715557/artifacts/16842711668)
contém as hierarquias e as leituras. O
[APK ARM64 publicado](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.7.0-rust-preview)
tem 11.073.242 bytes, pacote e assinatura das prévias anteriores e
`versionCode=7`. O aumento de tamanho do APK inclui as tabelas das seis
gramáticas. O SHA-256 é
`426d8f5452a8ceccf788ebed27a7b646cd4e17e69c8d5de3a967f57e9081c18e`.
