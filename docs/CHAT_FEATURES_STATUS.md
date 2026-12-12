# Reconstrução Android 0.7

Base oficial Android a700677101aa002796345ab344f6e11f631a8d77, com alterações portadas da 0.6. Uma linha parcial não comprova todos os critérios.

|ID|Recurso|Situação|
|---|---|---|
|01|Chat dentro do chat|Parcial · Sessão real e citação editável sem envio. Teste de isolamento do rascunho passou. Falta validar restauração de posição|
|02|Mapa da conversa|Parcial · Relações de família e vínculos locais com ID de origem. Árvore multinível com teste de 10 mil sessões. Falta limpeza de excluídas|
|03|Mensagens fixadas e favoritas|Parcial · Fixação e favoritos por ID nas mensagens carregadas. Falta atalho no menu de mensagem|
|04|Pesquisa e navegação no chat|Parcial · Busca com realce e salto em resultados carregados. Falta paginação do histórico remoto|
|05|Prompts favoritos|Parcial · Biblioteca de prompts por escopo com edição, duplicação e inserção. Falta teste de UI|
|06|Sugestões inteligentes|Parcial · Sugestões declaradas e rascunhos contextuais conforme tamanho da resposta e erro de ferramenta|
|07|Modo exploração|Parcial · Termos de código em linha geram rascunhos de explicação por toque. Falta painel de definição local|
|08|Gráficos interativos|Parcial · Linha, barras relativas, unidade e valores selecionáveis. Distribuição em tabela. Falta testar movimento reduzido|
|09|Diagramas interativos|Parcial · Sequência com detalhes clicáveis. Faltam grafos com múltiplas saídas|
|10|Formulários e configuradores|Parcial · Texto, opções, toggle e slider. Limites de texto validados. Falta teste de UI|
|11|Questionários interativos|Parcial · Gabarito, detalhes e pontuação. Falta validação na tela|
|12|Simuladores e calculadoras|Parcial · Soma, produto, razão e tempo de transferência com teste de divisor zero|
|13|Comparadores visuais|Parcial · Campos comparáveis. Diferenças destacadas e variação relativa com unidade. Falta teste de UI|
|14|Miniaplicativos fixáveis|Parcial · Fixação por sessão, persistência e remoção. Falta teste após reinício|
|15|Cartões atualizáveis e sincronizados|Parcial · Grupo compartilhado por adesão e escopo. Falta teste entre telas|
|16|Componentes personalizados|Parcial · Importação JSON com validação e descarte, falta teste de acessibilidade|
|17|Organizador interativo|Parcial · Ordenação por botão. Falta arrastar e agrupar|
|18|Prévia de interfaces|Parcial · Prévia textual e troca de contraste. Falta editor de layout|
|19|Prévia de notificações|Parcial · Prévia inerte expansível. Faltam ações visuais|
|20|Anotações em imagens|Parcial · Editor herdado, pendente conferir ferramentas geométricas|
|21|Comparador de código|Parcial · Comparação de snapshots por bloco com navegação, antes, depois e diff. Teste de 500 pares de textos|
|22|Aprovação granular|Parcial · Seleção por trecho para restaurar snapshots com verificação de hash. Pedidos do servidor continuam com granularidade da API|
|23|Restauração e viagem no tempo|Parcial · Snapshots por arquivo, prévia e restauração com testes de conflito e adulteração|
|24|Árvore de arquivos interativa|Parcial · Navegação por diretório local existente. Falta busca na árvore|
|25|Mapa de dependências|Parcial · Extração de imports e declarações Gradle. Falta visualização de relações|
|26|Terminal interativo|Parcial · Terminal herdado, cancelamento em Tarefas e remoção do prazo de 30 segundos. Teste local com três processos|
|27|Diagnóstico inteligente de erros|Parcial · Erros reais com hipóteses para 429, ENOENT e EACCES|
|28|Gerador interativo de comandos|Parcial · Gerador Gradle e leitura por argv com teste de argumentos. Falta inserir diretamente no chat|
|29|Linha do tempo do agente|Parcial · Histórico de chamadas com status e duração se disponível|
|30|Checklist automático de tarefas|Parcial · Progresso pelo último todowrite concluído nas mensagens carregadas|
|31|Replay de execução|Parcial · Seletor cronológico limitado às chamadas carregadas|
|32|Fluxos de trabalho reutilizáveis|Parcial · Sequência salva por projeto com revisão e cancelamento. Apenas leitura local|
|33|Comparador de APKs|Parcial · Comparação de metadados reais e assinatura. Falta teste com dois APKs|
|34|Inspetor de permissões|Parcial · Permissões ADB, ADB root e su independentes. Falta painel por sessão|
|35|Equipe multiagente|Parcial · Família e modelo por sessão. Falta painel de equipe|
|36|Menções @modelo e @agente|Parcial · Seleção por catálogo e menções herdadas de agente. Falta teste integrado de escolha de modelo|
|37|Raio-X da resposta|Parcial · Modelo, tokens e duração registrados por mensagem. Ferramentas por ID. Teste de ausência de métricas|
|38|Visualizador de contexto|Parcial · Uso, janela, saldo e custo se informados|
|39|Monitor de desempenho|Parcial · PSS e RSS por processo, CPU por intervalo e modo econômico. Falta ensaio ARM64|
|40|Animações nativas refinadas|Parcial · Movimento e acessibilidade herdados|
|41|Ícones com estados animados|Parcial · Ícones nativos existentes. Cobertura por estado incompleta|
|42|Feedback visual e tátil|Parcial · Feedback tátil nas preferências. Falta conferir cartões|
|43|Personalização visual|Parcial · Temas AMOLED, claro e escuro existentes com novos controles de escala e cor primária|
|44|Pesquisa web com fontes inteligentes|Parcial · Ferramenta opcional com fontes da Wikipédia. Falta pesquisa geral com referências|
|45|Memória inteligente e chat temporário|Parcial · Notas por projeto com seleção local testada e exclusão de sessão. Falta sessão descartável real|
|46|Biblioteca de arquivos|Parcial · Índice, busca e exportação por streaming com testes de isolamento. Falta origem por sessão|
|47|Automações agendadas|Parcial · Manutenção periódica opcional com WorkManager. Falta validar após reboot|
|48|Geração e edição de imagens|Parcial · Geração e edição remotas com confirmação. Decodificação em fluxo testada sem faturar chamadas|
|49|Leitura e interação por voz|Parcial · TTS local e ditado existente. Falta ensaio com voz instalada|
