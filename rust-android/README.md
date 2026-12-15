# OpenCode Local Rust

Variante Android independente na branch `rust/android-native`. O pacote
`ai.opencode.local.rust` usa armazenamento próprio e pode ser instalado junto da
versão OpenCode Local baseada em Bun.

O motor, o estado, a navegação e a composição dos widgets Android são escritos
em Rust. A ponte Java entrega eventos de plataforma, integra o seletor de
documentos, teclado, recursos de janela e leituras Android de memória. A
aplicação funciona sem root, Termux, Bun, Compose ou servidor local.

## Uso

- **Chat** envia mensagens em streaming para um endpoint HTTPS com Chat
  Completions. Ative ferramentas para usar o modo agente. O modo conversa
  permite usar um modelo textual sem suporte a chamadas de ferramentas.
- **Projetos** cria espaços separados e conversas persistentes. Importe JSON
  com uma lista de mensagens simples ou Markdown UTF-8 pelo seletor do
  Android. A exportação JSON ou Markdown contém as mensagens públicas da
  conversa. Comandos, credenciais e permissões não são importados.
- **Arquivos** abre, cria e salva textos do projeto privado, pesquisa trechos
  e importa documentos UTF-8. O editor confere a revisão lida antes de salvar.
- **Checkpoints** restaura escritas, edições e grupos de até oito arquivos
  após confirmação. O motor preserva a cópia anterior antes de publicar
  mudanças e detecta revisões posteriores. Alterações em Shell não entram no
  checkpoint; operações externas e exclusões de diretórios não são revertidas.
- **Ajustes** seleciona OpenRouter, OpenCode Zen, OpenAI ou um endpoint
  compatível. Ao abrir Ajustes ou trocar de provedor integrado, o aplicativo
  consulta o catálogo em segundo plano, com intervalo mínimo de 60 segundos
  para reaberturas. **Atualizar catálogo** solicita consulta manual. Endpoints
  personalizados só são consultados manualmente. É possível filtrar por nome,
  ID e ID canônico. O modo agente pode ser desligado. Chaves ficam em memória.
  PSS e RSS são leituras distintas e disponíveis no botão de memória.

Os resultados do catálogo exibem os metadados disponibilizados pelo provedor,
como ID canônico, limite de contexto, preço de texto, suporte a ferramentas,
imagens e níveis de raciocínio anunciados. A consulta distingue entradas
que exigem APIs diferentes de Chat Completions. Os preços publicados e as
capacidades anunciadas podem variar conforme a rota do provedor. A informação
no catálogo não confirma disponibilidade de inferência, e imagens ainda não são enviados por esta interface.

O seletor **Esforço** fica no chat e nos ajustes. As opções operacionais
controlam o limite de 8, 12 ou 18 rodadas de inferência no turno. As opções
nativas aparecem quando o catálogo da rota e do modelo anuncia níveis
compatíveis. Dados ausentes ou um modelo diferente fazem o motor usar o
padrão operacional. A escolha vale para a próxima solicitação e mantém as
mesmas regras de aprovação e verificação.

O worker conversa com o provedor, interpreta SSE, solicita aprovação para
escritas e comandos, entrega resultados estruturados ao modelo e retoma o
turno. As ferramentas incluem diretórios, leitura paginada, busca literal,
edição exata, gravação com SHA-256, alterações em grupo e Shell Android
com timeout. O Shell aprovado usa o UID do aplicativo; só os binários do
sistema disponíveis ao app podem ser presumidos. A comunicação com o provedor
inclui as mensagens e os resultados de ferramentas usados para a tarefa.
O motor preserva os blocos de continuidade recebidos em streaming durante
um turno com ferramentas e os devolve ao mesmo provedor. O diário privado
mantém esses dados enquanto a tarefa está pendente. Os blocos não aparecem
no chat, nas exportações ou no histórico de turnos concluídos.

Uma negativa de autorização impede nova solicitação idêntica no mesmo
turno, mesmo após outras ferramentas terminarem. Uma operação protegida
interrompida sem resultado confirmado também não é repetida automaticamente.
O resultado estruturado informa a recusa ou a incerteza ao modelo.

O histórico recente em memória, o contexto, as respostas, o catálogo, a fila
de eventos e a saída de processos têm limites explícitos. O histórico de
conversa usa gravação atômica. Um diário privado por conversa guarda o
pedido e os resultados confirmados antes de avançar. Ao retomar com o
mesmo provedor, modelo e modo, chamadas sem resultado durável recebem
estado incerto e não são reexecutadas automaticamente. O encerramento
da pendência exige confirmação e preserva os arquivos e checkpoints. A substituição de múltiplos arquivos é
sequencial com recuperação, sem atomicidade global nem proteção contra um
escritor externo não cooperante entre a última revisão e a publicação. O
histórico mantém até doze checkpoints por projeto, removendo os concluídos
mais antigos quando necessário.

## Verificações do projeto

O agente pode registrar verificações com comandos reais, dependências
e até oito arquivos de referência por etapa. A execução exige autorização
para o comando exato. O resultado só conta como válido após saída zero,
revisões estáveis nos arquivos declarados e dependências válidas. Uma
mudança nesses arquivos invalida o resultado. Executar uma dependência
outra vez invalida evidências dependentes da execução anterior.

A tela **Verificações** exibe resultados, bloqueios e códigos de saída.
O motor verifica arquivos declarados, com limite de 32 por plano. O estado
não representa uma análise de todos os arquivos, serviços externos,
ambiente ou dependências não declarados.

## Acompanhamento do GitHub Actions

A ferramenta `github_wait_run` solicita autorização de leitura para observar
uma execução informada por proprietário, repositório e ID. O motor consulta
o GitHub com intervalo crescente e respeita Retry-After e os limites da API.
Durante a espera não consulta o modelo. Ao concluir, devolve a conclusão
real, até três páginas de jobs e a primeira página de artefatos, com limites
explícitos. O cancelamento encerra o acompanhamento local.

O agente pode solicitar autorização individual para disparar um workflow
por nome ou ID, referência e parâmetros. O motor exige a resposta da API
com ID real do run. Se o resultado é incerto, a interface não associa outra
execução pelo horário nem repete o disparo. O token precisa ter permissão
de escrita em Actions para disparar e apenas leitura para acompanhar.

Repositórios privados aceitam um token GitHub separado, apenas em memória.
O token do provedor nunca é enviado ao GitHub. Não há cancelamento
remoto de workflows nem download automático de logs ou artefatos. Se o
Android encerrar o processo, a pendência permanece no diário. Ao tocar
em **Retomar**, o motor reabre a consulta autorizada do mesmo run dentro
do prazo original antes de fazer nova inferência. Para uma espera que
usou credencial, reinsira o token GitHub após encerrar o processo. O diário
guarda a identidade do run e o prazo, sem guardar o token. Ele não retoma
comandos de Shell nem outras operações com efeitos externos.

O [teste de integração 49455966502](https://github.com/taldoshawn/Opencode-local/actions/runs/49455966502)
consultou o run privado `49454231695` com o token restrito do runner e
confirmou o ID, a conclusão, jobs e artefatos reais. Essa verificação
independente não envolve chamadas a modelo. A execução no Android
ainda depende dos resultados do job de dispositivo.

## Servidor MCP

Esta branch integra um servidor MCP HTTPS via Streamable HTTP. Configure
a URL e, se necessário, um token separado em Ajustes. O token permanece
em memória e só é enviado ao servidor MCP escolhido. Descoberta e chamada
exigem autorização individual. A aprovação identifica o destino real.

O motor negocia a sessão, limita catálogo e respostas, expõe o schema de cada ferramenta quando solicitado, confere o ID de
cada resposta e valida tipos básicos, propriedades e campos obrigatórios
dos argumentos. O servidor continua responsável pelas regras completas
do schema. Resultados externos são entregues como dados. Imagens e outros
conteúdos multimodais não são repassados nesta versão. A perda da conexão
não dispara de novo uma chamada incerta. Esta integração não cobre MCP
stdio, o transporte SSE legado, notificações de progresso ou OAuth.

## Símbolos no editor

A tela **Símbolos do arquivo** e a ferramenta `code_outline` leem a
árvore sintática do arquivo salvo para JavaScript, TypeScript, Java,
Kotlin, Python e Rust. As gramáticas Tree-sitter são usadas sob demanda;
o Android não inicia servidores de linguagem para essa leitura.

A saída inclui classes, funções, imports, posições e erros do parser,
paginados por ocorrência. O arquivo está limitado a 192 KiB e a operação
tem um orçamento de 500 ms. Ela preserva o rascunho do editor e mostra
a versão gravada em disco. Os resultados são sintáticos. Referências
resolvidas, renomeação semântica e diagnósticos de compilador ainda
precisam de serviços de linguagem.

## Transferência de projetos

Em **Projetos**, use **Importar projeto TAR** ou **Exportar projeto TAR**.
O seletor do Android concede acesso apenas ao documento escolhido. Um
arquivo TAR importado cria um projeto e uma conversa novos. A exportação
inclui arquivos do projeto selecionado, inclusive binários, sem incluir
conversas, tokens, checkpoints ou metadados Git.

O motor Rust copia os arquivos em fluxo. Aceita TAR sem compressão,
com até 2.048 entradas e 64 MiB de arquivos. Links simbólicos, entradas
especiais e caminhos fora do projeto são rejeitados. A importação só
registra o projeto depois de concluir a extração. Um erro de gravação
no provedor do Android pode deixar o documento de destino incompleto.

## Construção

O projeto independente fica neste diretório. Execute `cargo test --locked
--workspace` para o motor e o adaptador. O workflow
[Android Rust](../.github/workflows/rust-android.yml) compila ARM64 otimizado,
executa lint e verifica alinhamento de 16 KiB. A variante x86_64 exclusiva
de testes é instalada no emulador Android 15 para validar a interface.
O APK de distribuição recebe a assinatura permanente fora do runner antes
de ser publicado nas Releases. A chave não faz parte do código ou artefatos.

## Escopo desta versão

Os recursos do app anterior incluem visão de tela, janela flutuante, ADB,
APKLint, navegador, MCP, monitoramento do GitHub, delegação, análise semântica
e outras modalidades. Esses recursos ainda não têm paridade na edição Rust.
O suporte a provedores cobre Chat Completions com SSE e catálogo onde disponível,
sem verificação de todos os modelos nem dos parâmetros nativos de esforço.
Consulte [VALIDATION.md](VALIDATION.md) para o histórico de builds e medições.
