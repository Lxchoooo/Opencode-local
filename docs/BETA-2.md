# OpenCode Local 2.0 beta 1

A beta funciona localmente em Android ARM64. Não exige uma máquina Linux própria. Os provedores remotos, a pesquisa e o GitHub usam a internet. Permissões concedidas ao app e às ferramentas afetam o que elas podem fazer.

## Transferir uma conversa

1. No chat, escolha **Exportar → JSON** para continuar o histórico em outro projeto. Use **Markdown** para ler a conversa em outro aplicativo.
2. Antes de compartilhar, confira comandos, resultados, caminhos de arquivos, dados pessoais e informações confidenciais. A exportação inclui conteúdo que antes era omitido. Identificadores conhecidos, credenciais registradas e padrões comuns são filtrados. A filtragem pode falhar com valores desconhecidos ou fragmentados.
3. No app de destino selecione o projeto e use **Importar conversa em JSON**. Os comandos viram texto. A importação não executa ações, não concede permissões e não restaura tokens.
4. Transfira os arquivos do projeto separadamente. Antes de retomar, peça ao agente para conferir os arquivos, o estado do Git e as tarefas pendentes.

**Cobertura** · A beta inclui textos salvos no motor, saídas das ferramentas, comandos, erros, tentativas, nomes de anexos, arquivos identificados nas operações e histórico dos subagentes com vínculo confirmado. O histórico dos subagentes aparece após a conversa principal. O app indica quando uma sessão vinculada não pôde ser lida. O exportador não corta saídas por número de caracteres. Saídas que o motor já descartou ou resumiu não podem ser recuperadas. Dados internos de plugins, raciocínio privado e anexos binários ficam de fora. O JSON é uma transcrição importável. A importação limita o tamanho do arquivo a uma fração da memória máxima do processo.

## GitHub

Em **Integrações**, escolha GitHub e salve o token da conta. Para substituí-lo, repita a operação. Se houver configuração JSONC, preserve os comentários e edite o arquivo pelo editor. Use a permissão mínima para o projeto.

Cole o link inicial do repositório em **Testar acesso ao repositório**. O resultado mostra o nome e a branch principal. Um teste bem-sucedido confirma acesso aos metadados. Não comprova acesso à escrita, Actions, logs ou ao servidor MCP.

| Pedido ao agente | Ferramentas disponíveis |
| --- | --- |
| Conferir permissões, branch principal e PRs abertos | `github_repository` com `overview` por GraphQL |
| Consultar branches, commits, PRs, arquivos de PR ou releases | `branches`, `commits`, `pulls`, `files`, `releases` por REST |
| Diagnosticar compilação | `runs`, depois `jobs` com ID da execução e `logs` com ID do job. Páginas a partir de 1 |
| Acompanhar uma execução e listar artefatos | `github_action_wait` e `github_artifacts` com URL exata |
| Clonar, alterar branches e conferir conflitos | Git local quando disponível, sujeito à autenticação e às permissões do projeto |
| Enviar vários arquivos, criar ou revisar PRs, alterar o remoto | Ferramentas expostas pela integração GitHub MCP e autorizadas pela conta |

Uma URL de artefato não comprova que o arquivo foi baixado ou instalado. Revise o diff antes de autorizar publicações. Não cole tokens em prompts.

## Contexto, memória e execução

O agente pode registrar planos, decisões, progresso, falhas e verificações com `browser_project_context`. A memória é privada ao aplicativo e compartilhada pelas conversas vinculadas ao mesmo projeto. São retidas até 32 decisões e 96 outras notas. A ferramenta identifica falhas repetidas e sugere trocar a estratégia. Notas podem conter erros e devem ser conferidas com o estado do projeto.

A ação `index` busca caminhos e símbolos por palavras e sinônimos em lotes. Analisa o início de arquivos de código e ignora diretórios comuns de dependências e compilação. Não gera embeddings. Em pouca memória, diminui a quantidade de arquivos e sugere uma revisão de cada vez. Os novos perfis de investigação, programação, testes e otimização fazem análises de leitura. O agente principal executa as mudanças. As cotas sugeridas de tokens não garantem um teto de gastos.

O motor já dispõe de checkpoints de edições compatíveis, verificações de tarefas e retomada de algumas esperas. O planejamento depende do agente. Um processo encerrado pelo Android pode exigir reabrir a conversa e conferir o estado antes de prosseguir. Não há garantia de execução ininterrupta ou isolamento de comandos em máquina virtual. Use cópias de trabalho para testes destrutivos.

Com a pesquisa habilitada, `research_pages` lê até quatro introduções da Wikipédia. O navegador integrado permite ao agente consultar outras fontes de acordo com as permissões concedidas.

## Modelo automático

Ative em **Integrações**. Ao criar um chat local, a seleção considera provedor atual, custo de tokens reportado, tipo de anexo, palavras do pedido, janela de contexto e perfil de memória. Modelos com variante explicitamente fixada mantêm a seleção. Se não houver alternativa elegível, a escolha original permanece e pode gerar cobrança.

O **provedor reserva** é opcional. Ao informar outro ID de provedor e salvar, você autoriza que esse provedor receba o conteúdo da conversa e anexos em uma nova tentativa. O app só tenta a troca após recusa de envio HTTP 429 sem indício de entrega, com modelo alternativo elegível. Não cobre todo erro de cota que aconteça após o início da resposta. Salve o campo em branco para desativar a troca.
