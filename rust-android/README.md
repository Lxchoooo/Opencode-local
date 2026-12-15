# OpenCode Local Rust — variante independente

Código de uma variante Android com motor e composição da interface escritos em Rust.
A ponte Java usa somente APIs oficiais para o ciclo de vida, entrada de texto, eventos,
agendamento da interface e coleta de PSS. As telas são construídas em Rust por JNI com
widgets Android. Não usa Compose, WebView, Bun, Node, runtime JavaScript ou servidor
HTTP local. Há um processo do aplicativo e um worker de agente por vez.

**Estado: alpha com escopo reduzido. Não substitui funcionalmente a versão 0.8.8.**
Ainda não foi medida em aparelho físico Android ARM64. Há snapshots reais em emulador Android x86_64 no relatório de validação. Não há uma promessa de RAM mínima ou uma meta
de 300 MB demonstrada. A troca de linguagem por si só não comprova melhoria de desempenho.

## Isolamento da versão existente

- Branch `rust/android-native`, baseada em `fbb5e15406165d5e5d59b39c80a6b13f9af14244`.
- Projeto Gradle próprio dentro deste diretório; a configuração raiz existente é preservada.
- Pacote `ai.opencode.local.rust`, nome OpenCode Local Rust.
- Armazenamento próprio e independente. Não modifica as conversas ou projetos da versão atual.
- Os recursos originais permanecem na branch original e nas releases existentes.

## Caminho funcional implementado

Conversa com provedores HTTPS que suportam Chat Completions, streaming SSE incremental,
ferramentas estruturadas e worker único com limite de 12 etapas. Endpoint e modelo são
informados pelo usuário. A compatibilidade e a disponibilidade de modelos não foram testadas
com serviços reais. Não há inferência local de pesos.

O modelo pode listar e ler arquivos, solicitar diretórios e criação/alteração, e solicitar comandos Shell.
Cada escrita, criação de diretório ou comando requer confirmação humana individual. A edição usa SHA-256 da leitura anterior ou
`absent` para arquivos novos, publicação por arquivo temporário e verificação do conteúdo.
O acesso usa diretório com capacidades para impedir escape por caminhos ou symlinks.

O cancelamento é cooperativo. Uma leitura de rede bloqueada pode levar até 30 segundos
para retornar. Não há repetição automática de solicitações nem de efeitos externos.
A interface mostra HTTP e Retry-After sem tentar contornar limites.

Histórico e preferências não secretas ficam no armazenamento privado. A chave da API fica
em memória e deve ser reinserida após encerramento do processo. Backup Android desativado.
O provedor selecionado recebe mensagens e resultados das ferramentas relevantes.
Comandos rodam com o UID do app e podem acessar todos os dados disponíveis a esse UID, após autorização individual. Timeout de 1 a 120 s, stdout/stderr limitados a 16 KiB cada, grupo de processos encerrado na interrupção ou conclusão. Não há compiladores, Git ou SDKs adicionais embutidos.\nNão são solicitados root, acesso amplo ao armazenamento, acessibilidade ou captura.

## Limites de memória implementados

- Uma thread de trabalho, pilha inicial de 512 KiB.
- SSE processado em fluxo, buffer de leitura de 8 KiB e limite de 64 KiB por evento.
- Histórico local limitado a 96 KiB serializados, respostas e argumentos limitados a 16 KiB.
- No máximo 200 entradas por listagem, arquivo UTF-8 limitado a 1 MiB e leitura paginada.
- Canal de eventos limitado a 64 entradas e transcript visível limitado.
- Sem polling de interface quando o worker está ocioso.
- Sem modelos, OCR, analisadores, navegadores ou processos auxiliares carregados no início.

O limite em bytes de contexto não representa a janela de tokens de um modelo.
Não há descoberta de contexto real ou compactação semântica nesta alpha.
A lista usa TextView limitado em vez de materializar o histórico completo.

## Integridade e recuperação ainda limitadas

A revisão antes da publicação detecta mudanças observadas. Um escritor externo não cooperante
pode disputar o intervalo entre a última verificação e rename. Não há garantia universal de
compare-and-swap de arquivos. Não há transação multifile, rollback ou journal de operações
nesta alpha. Uma tarefa interrompida após escrita pode deixar os arquivos alterados e sem
o turno final persistido. Arquivos ficam exclusivamente no projeto privado, sem outros agentes.

Histórico só é publicado depois de um turno completo, com escrita temporária e fsync.
Um crash preserva o histórico anterior; não retoma automaticamente a tarefa interrompida.
Não há promessa de execução em segundo plano. O Android pode suspender ou encerrar o processo.

## Funcionalidades da versão anterior ainda não portadas

Visão híbrida, OCR, janela flutuante, ADB, APKLint, navegador, MCP, GitHub Actions persistentes,
subagentes, revisão independente, inteligência semântica, importação/exportação,
seleção automática de catálogos, SAF e projetos externos não estão disponíveis.
Não há substitutos simulados para essas integrações.

## Construção e verificações

`cargo test --workspace` e `cargo check --workspace` em `rust-android/`.
O workflow `.github/workflows/rust-android.yml` executa testes reais do núcleo,
cross-compila ARM64 com NDK 27, verifica alinhamento de 16 KiB, compila a variante
release com R8 e executa lint. Reutiliza os recursos do ícone atual. Um APK x86_64 separado, assinado somente com uma chave descartável de teste não publicada, é instalado no emulador para verificar interface, rotação, logs e coletar PSS. Os resultados x86_64 não representam medições em ARM64. Nenhuma chave descartável é usada no artefato ARM64 entregue.

A CI entrega um APK **sem assinatura**, identificado como UNSIGNED, e hashes.
Esse arquivo não é instalável até ser assinado. A chave permanente anterior está no
workspace indisponível e não foi recuperada nem substituída por uma chave descartável.
Para assinar localmente, forneça `RUST_KEYSTORE` e `RUST_STORE_PASSWORD`,
com alias `opencode-rust`. Nunca envie o keystore para o repositório.
Não publicar uma release instalável antes de definir uma assinatura permanente.

## Validação em aparelho físico ARM64 ainda necessária

Instalação e atualização com assinatura permanente, streaming e ferramentas com modelo real,
rede lenta e cancelamento, permissão individual, rotação, teclado, acessibilidade,
crash durante escrita e histórico, bateria, CPU, latência e PSS/RSS do processo.
O botão de memória coleta PSS real com Android Debug.MemoryInfo e RSS de /proc/self/status no momento do toque,
sem confundir PSS com RSS ou transformar uma leitura pontual em média.

Compare a versão antiga e esta no mesmo aparelho, release otimizada, mesmo projeto/modelo:
início frio, idle após 60 s, conversa em streaming, edição e uso prolongado.
Registre `adb shell dumpsys meminfo <pacote>` e `adb shell cat /proc/<pid>/status`
quando permitido. Inclua todos os processos da variante antiga. Não há resultados
antes/depois disponíveis neste commit.

As licenças das dependências são empacotadas em `assets/third-party-notices.txt` a partir dos fontes resolvidos pelo Cargo. A CI também publica Cargo.lock e metadados das dependências junto do APK, permitindo identificar as versões efetivamente compiladas.

## Resultado da execução verificada

[CI completa aprovada](https://github.com/taldoshawn/Opencode-local/actions/runs/49441811938), fonte `05fb452ffe58d4a168c88401a4436d9dd38f0c09`. Onze testes do motor passaram; ARM64 compilado, R8, lint e alinhamento de 16 KiB aprovados. O APK ARM64 sem assinatura tem **1.984.059 bytes**.

O APK x86_64 exclusivo de teste foi instalado e aberto no emulador Android 15/API 35. As verificações automatizadas de hierarquia da interface, campo nativo de texto, rotação e ausência de exceção fatal passaram. Snapshot após abertura: **17.373 KiB PSS / 137.996 KiB RSS**. Após rotação: **17.247 KiB PSS / 138.936 KiB RSS**.

Esses dados são de uma alpha com menos recursos que a versão anterior, em emulador x86_64, sem chamada a modelo e sem tarefa real de programação. Não comprovam redução percentual frente aos 500 MB relatados nem consumo no aparelho ARM64 do usuário. Veja [VALIDATION.md](VALIDATION.md) para artefatos, falhas encontradas, escopo e pendências.
