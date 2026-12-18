# Motor de laboratório e arquivo de sessões

A entrada normal continua em TypeScript/Bun. Esta experiência não registra MCP, não usa
WARP, não lê o perfil pessoal e não encaminha falhas ao Bun. Para voltar, encerre o
processo de teste e inicie normalmente. Não reenvie operações de resultado incerto.

## Reprodução em diretório descartável

Na raiz, com Rust 1.89, compilador C e Python 3.11+ com SQLite JSON:

```sh
cargo test --manifest-path standalone/rust-harness/Cargo.toml --locked --offline --all-targets
cd standalone/rust-engine
cargo fetch --locked
cargo fmt --check
cargo clippy --locked --offline -- -D warnings
cargo build --locked --offline
cargo test --locked --offline
python3 -B smoke.py
```

O cliente cria credencial aleatória por processo, testa HTTP e SSE em loopback e interrompe
o executável antes e depois da aprovação. O SQLite registra evento, resultado e recibo
na mesma transação. O contador é o número de recibos daquele tipo. A garantia não se
estende a efeitos externos. A entrada aceita até 4 KiB de texto. O banco não tem
limpeza automática. Use somente fixtures.

## Contrato parcial

| Referência | Implementação | Falta para paridade |
| --- | --- | --- |
| LocalEngineClient | --experimental-mock DIRETÓRIO, cabeçalho Basic pela entrada padrão até EOF, URL aleatória no stdout, /api/info 401 e 200, POST /shutdown | versão intencional rust-mock-v1, sem fingir 2.5.1 nem inicializar serviços do aparelho |
| LivePrompts, LiveRequests | POST /api/session, /api/session/ses_mock/model, prompt com id e text, permission/ask_ID/reply com decision once ou reject | modelo fixture/echo ou loopback, sem anexos, catálogo real ou múltiplos provedores |
| LiveEvents | GET /api/event, X-Session-ID, Last-Event-ID, até quatro leitores por 15 s, lotes de 64 eventos, IDs duráveis | esquema experimental, deltas do eco persistidos juntos. No provedor local, abort fecha o socket e preserva o prefixo |
| Ferramentas | /counter e /validate-json TEXTO pedem autorização. POST abort com requestID cancela espera | sem shell, filesystem, permissões permanentes ou agente de desenvolvimento completo |
| Recuperação | repetir o mesmo ID e texto não duplica, texto divergente dá 409. GET message retorna as 32 respostas recentes | sem paginação completa nem uso direto no histórico do app |

## Provedor local e seleção explícita

O executável aceita os argumentos abaixo. O diretório privado deve existir.
O cabeçalho Basic de teste entra por stdin, com EOF. O teste smoke.py cria esse
valor ao acaso e exercita ambas as opções sem acessar serviços externos.

```text
local-engine --experimental-mock DIRETÓRIO [PORTA MODELO] [--archive PASTA_DA_MIGRAÇÃO]
```

Sem porta e modelo o backend de laboratório usa eco. Com ambos, o Rust envia um
único POST HTTP para 127.0.0.1 na porta escolhida, em /v1/chat/completions, sem
redirecionamentos, proxy ou credencial do app. O operador deve conhecer o serviço
local. Só o texto do novo prompt é enviado. O adaptador espera SSE com choices[0],
delta.content, finish_reason stop e [DONE]. As chamadas de ferramentas do provedor
são recusadas. Os comandos locais continuam exigindo decisão explícita.

Cada trecho é persistido antes de ser transmitido. Há um fluxo ativo por banco,
até 64 KiB de saída e timeout de inatividade de cinco segundos. Em caso de erro,
429, desconexão ou reinício, a resposta interrompida fica disponível. Repetir o
mesmo ID não reabre o provedor. Cancelar não garante que o servidor remoto tenha
interrompido sua própria computação. A chave de exclusão do banco bloqueia outra
instância enquanto a primeira estiver ativa.

Na variante rustCheckpoint, RustMockEngine.open(context) devolve null e deixa a
inicialização normal com o cliente Bun. Selection.Experimental aceita um Loopback
opcional e archive=true para a pasta session-archive-v1 em noBackupFilesDir.
O chamador precisa fechar o processo anterior. A seleção não reenvia operações.
Não há troca automática entre motores nem integração com o chat diário.

## Fluxo da prévia v3

Na variante rustCheckpoint, abra Configurações locais → Motor → Conversa experimental
em Rust. A opção só aparece quando a atividade privada foi instalada. Se o binário
não estiver empacotado, a tela mostra a indisponibilidade. O chat principal permanece
com Bun. Esta conversa isolada usa controles Android na atividade de prévia e não
substitui o compositor nem o histórico Compose da sessão principal.

1. Escolha o eco ou informe porta e modelo do simulador local. Nenhum provedor é
   selecionado automaticamente após um erro. Não há descoberta de planos.
2. Abra Nova conversa, envie uma mensagem e confira o texto. Para autorização,
   envie /counter ou /validate-json {}. Confirme uma vez ou negue. Voltar ao Bun
   fecha a prévia. A seleção do motor não persiste entre aberturas.
3. Com streaming em andamento, use Cancelar resposta. Reconectar sem reenviar
   consulta a fotografia do banco e seu cursor consistente. A observação tolera
   duas falhas de transporte consecutivas por abertura, sem repetir o POST.
4. Para histórico, selecione juntos backup.sqlite e archive-v1.sqlite no seletor
   Arquivos, usando somente o par de teste produzido por migrate.py. Cada arquivo
   tem limite de 128 MiB. Confira contagens e SHA-256. Cancele ou confirme a cópia
   privada e marque a opção de histórico antes de abrir o motor. Não há substituição
   de uma cópia existente. A próxima tentativa limpa uma cópia incompleta.
5. Em Histórico migrado, escolha uma conversa, examine partes e use Continuar em
   nova conversa Rust. A nova sessão registra o ID original e o digest do backup.
   O texto anterior não entra no prompt. Para voltar à consulta normal, abra a
   prévia sem marcar o histórico. A cópia confirmada continua privada no aplicativo.

POST /api/session com id ses_... cria uma sessão ou recupera a mesma origem.
O campo source referencia o arquivo verificado. GET /api/session retorna as
100 últimas sessões e GET /api/session/ID/message as 32 últimas mensagens.
A sessão ses_mock preserva os dados antigos. O corte de migração da tabela turns
usa uma transação. A chave de cada turno permanece única no banco. O cliente
não assume que uma falha de transporte significa ausência de efeito.

Há uma tentativa de provedor por ID de turno. 403 gera client_forbidden terminal.
429 gera rate_limited e registra Retry-After em segundos ou data HTTP, quando
válido. O bloqueio de novas admissões de provedor vale para o banco até o horário
registrado, inclusive após reinício. Não há repetição temporizada. A opção
--supervised recebe a credencial por uma linha de stdin e encerra o processo
ao perder o canal do dono. O processo do Bun não é controlado por esse canal.

## Android experimental

Em checkout descartável com NDK 27.2.12479018, após cargo fetch --locked na crate,
execute na raiz com um único emulador de testes. Prepare também os pré-requisitos
da variante rustCheckpoint descritos no workflow rust-checkpoint-app-smoke.
Repita em API 35 e 37, conferindo versão e ABI. Use somente credenciais de teste.

```sh
bash standalone/scripts/stage-rust-mock.sh x86_64
bash standalone/scripts/gradle-ci.sh -PstandaloneTestAbi=x86_64 -PstandaloneTestBuildType=rustCheckpoint \
  -Pandroid.testInstrumentationRunnerArguments.rustMock=true \
  '-Pandroid.testInstrumentationRunnerArguments.class=ai.opencode.app.local.RustCheckpointInstrumentedTest#previewSelectsEchoSendsReconnectsAndReturnsToBun' \
  :app:connectedRustCheckpointAndroidTest
```

Repita com o método mockPromptRequiresExplicitOptIn. Os testes pressupõem o
pacote isolado sem sufixo de slot. Verifique que o relatório contém o teste
executado, sem skip, em cada API. O teste da atividade entra diretamente na
atividade da prévia. Confira também o acesso pela tela de Motor, o seletor real
de documentos e a rotação com fonte grande. Só depois da validação em dispositivo
prepare o binário arm64-v8a e a variante isolada para conferir certificado de teste,
identidade, ABI, ELF e ZIP a 16 KiB. Não publique automaticamente.

Para repetir a ponte no host, use KOTLIN_JARS com kotlin-compiler.jar, kotlin-stdlib.jar,
kotlin-script-runtime.jar, kotlin-reflect.jar, kotlinx-coroutines-core-jvm.jar,
trove4j.jar, annotations.jar, junit.jar, hamcrest-core.jar e json.jar. Defina
ANDROID_JAR com o caminho do android.jar 37.1. Após compilar o Rust, execute na raiz:

```sh
python3 -B standalone/rust-engine/host-bridge.py
```

O script compila os arquivos Kotlin de rustCheckpoint e a classe de testes JVM,
gera os dados sintéticos e verifica os hashes após o teste. Ele não compila a
atividade Compose do módulo principal, os recursos, o APK ou o APK de testes.

O teste JVM RustCheckpointAdapterTests usa OPENCODE_TEST_MOCK_BINARY com caminho
absoluto do binário Linux. Aqui foi compilado diretamente com Kotlin 2.1.20,
JUnit 4.13.2, android.jar 37.1 para tipos Android e org.json
20250517 no classpath de execução. Sem a variável o caso é ignorado.
A variante experimental não oferece troca de motor na interface diária.
Execute separadamente EngineInstrumentedTest#privateExportSurvivesReopenAndConsumesTicketsEvenOnFailure
para cache e armazenamento interno. Testar o seletor Arquivos exige ainda criar,
cancelar, girar durante a seleção e conferir a entrega única no destino escolhido.

## Migração offline de fixture fechada

O esquema de origem segue packages/core/src/session/sql.ts em d98c6c1. Use um
snapshot sintético fechado, sem WAL, em diretório privado. O backup inclui o banco
inteiro, inclusive dados fora das sessões. Não use bancos pessoais.

```sh
python3 migrate.py fixture.sqlite destino
python3 migrate.py fixture.sqlite destino --confirm-sha256 "$HASH_DA_PREVIA"
```

A prévia mostra contagens e digest sem criar destino. A confirmação gera backup.sqlite
antes de publicar archive-v1.sqlite por link atômico. Uma repetição verifica a cópia.
Conflitos falham sem sobrescrever. O original permanece a fonte ativa. Para reverter,
deixe de usar o diretório de saída. A ordem de consulta é session_id,seq em messages
e message_id,ordinal em parts. O arquivo v1 preserva as colunas de session_v2,
session_message e session_part. Não restaura referências externas a blobs, projetos,
fila ou instruções. A continuação cria outra sessão com referência à origem.

### Consulta pelo Rust

Com --archive, o servidor abre archive-v1.sqlite e backup.sqlite somente para leitura.
Antes do sinal de prontidão confere a versão, a integridade SQLite, as relações,
o JSON e todas as colunas e linhas das três tabelas contra o backup. A migração
Python verifica o SHA-256. O leitor Rust confere o formato do digest, sem
recalculá-lo. A comparação pressupõe um backup privado confiável. Não protege
contra adulteração coordenada dos dois bancos.

Rotas autenticadas GET, com ?offset=N opcional e nextOffset para continuar:

- /api/archive/session
- /api/archive/session/ID/message
- /api/archive/message/ID/part

Cada página contém até 32 registros e cerca de 512 KiB. Um campo binário ou
registro maior que o limite pode impedir a consulta. O arquivo não é usado para
restaurar tarefas, autorizar ferramentas nem gerar prompts. Se a verificação falhar,
a inicialização solicitada falha antes de abrir o banco de trabalho. Para voltar,
inicie sem --archive ou selecione Bun explicitamente.

## Comparativo físico pendente

Somente em Moto G34 autorizado, siga BENCHMARKS.md com pacotes isolados, mesmo
brilho, taxa de tela, versão do sistema, carga e temperatura inicial. Alterne base e
candidato em cinco pares. Use benchmark-android-start.py e benchmark-android-picker.py
com o mesmo roteiro. Meça em separado o chat real com o mesmo modelo, prompt curto,
rede e limites. Registre do envio ao primeiro delta visível e ao fim, além de seis
rolagens idênticas. Colete dumpsys meminfo por PID do app, runtime, filhos e navegador
em repouso, no fluxo e após estabilização. Some PSS simultâneo sem contar PIDs duas
vezes. Compare medianas e p95, destacando uso normal abaixo de 300 MB como objetivo.
Em blocos iguais de 30 minutos sem carregador, registre dumpsys battery e dumpsys
thermalservice no início, a cada cinco minutos e no fim. Se não houver contador de
carga ou atribuição confiável, marque indisponível. Não extrapole do emulador.
