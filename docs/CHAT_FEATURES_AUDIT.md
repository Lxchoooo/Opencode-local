# Auditoria da base recuperada

A referência é a 0.6 recuperada e a base Android a700677. Não há histórico completo da 0.7 anterior. Os nomes de arquivos identificam o ponto de integração atual.

|ID|Recurso|Base|Arquivo ou símbolo|Integração e lacunas|
|---|---|---|---|---|
|01|Chat dentro do chat|Parcial|ChatWorkspace + HomeFeature|Sessão real e citação editável sem envio. Teste de isolamento do rascunho passou. Falta validar restauração de posição|
|02|Mapa da conversa|Parcial|ChatWorkspace + SessionFeatureModels|Relações de família e vínculos locais com ID de origem. Falta árvore multinível e limpeza de excluídas|
|03|Mensagens fixadas e favoritas|Ausente|ChatWorkspace|Fixação e favoritos por ID nas mensagens carregadas. Falta atalho no menu de mensagem|
|04|Pesquisa e navegação no chat|Parcial|TranscriptJump + ChatWorkspace|Busca com realce e salto em resultados carregados. Falta paginação do histórico remoto|
|05|Prompts favoritos|Ausente|ChatWorkspace|Biblioteca de prompts por escopo com edição, duplicação e inserção. Falta teste de UI|
|06|Sugestões inteligentes|Ausente|NativeCard|Sugestões declaradas e rascunhos contextuais conforme tamanho da resposta e erro de ferramenta|
|07|Modo exploração|Ausente|ChatWorkspace|Exploração por rascunho, sem envio automático|
|08|Gráficos interativos|Ausente|NativeCard|Linha, barras relativas, unidade e valores selecionáveis. Falta distribuição|
|09|Diagramas interativos|Ausente|NativeCard|Sequência com detalhes clicáveis. Faltam grafos com múltiplas saídas|
|10|Formulários e configuradores|Ausente|NativeCard|Texto, opções, toggle e slider. Falta validação avançada|
|11|Questionários interativos|Ausente|NativeCard|Gabarito, detalhes e pontuação. Falta validação na tela|
|12|Simuladores e calculadoras|Ausente|NativeCard|Soma, produto, razão e tempo de transferência com teste de divisor zero|
|13|Comparadores visuais|Ausente|NativeCard|Campos comparáveis. Falta destacar diferenças|
|14|Miniaplicativos fixáveis|Ausente|CardLibrary|Fixação por sessão, persistência e remoção. Falta teste após reinício|
|15|Cartões atualizáveis e sincronizados|Ausente|NativeCard|Grupo compartilhado por adesão e escopo. Falta teste entre telas|
|16|Componentes personalizados|Ausente|CardLibrary|Importação JSON com validação e descarte, falta teste de acessibilidade|
|17|Organizador interativo|Ausente|NativeCard|Ordenação por botão. Falta arrastar e agrupar|
|18|Prévia de interfaces|Ausente|NativeCard|Prévia textual e troca de contraste. Falta editor de layout|
|19|Prévia de notificações|Ausente|NativeCard|Prévia inerte expansível. Faltam ações visuais|
|20|Anotações em imagens|Parcial|ImageDrawingEditor|Editor herdado, pendente conferir ferramentas geométricas|
|21|Comparador de código|Parcial|DiffPreview|Comparação de snapshots por bloco com navegação, antes, depois e diff. Teste de 500 pares de textos|
|22|Aprovação granular|Parcial|LocalFiles + ProjectArchive|Seleção por trecho para restaurar snapshots com verificação de hash. Pedidos do servidor continuam com granularidade da API|
|23|Restauração e viagem no tempo|Parcial|ProjectArchive|Snapshots por arquivo, prévia e restauração com testes de conflito e adulteração|
|24|Árvore de arquivos interativa|Parcial|LocalSettingsActivity|Navegação por diretório local existente. Falta busca na árvore|
|25|Mapa de dependências|Ausente|ProjectArchive|Extração de imports e declarações Gradle. Falta visualização de relações|
|26|Terminal interativo|Parcial|ManualShell + WirelessAdb|Terminal herdado, cancelamento em Tarefas e remoção do prazo de 30 segundos. Teste local com três processos|
|27|Diagnóstico inteligente de erros|Ausente|ChatWorkspace|Erros reais com hipóteses para 429, ENOENT e EACCES|
|28|Gerador interativo de comandos|Ausente|Workflow|Gerador Gradle e leitura por argv com teste de argumentos. Falta inserir diretamente no chat|
|29|Linha do tempo do agente|Parcial|ChatWorkspace|Histórico de chamadas com status e duração se disponível|
|30|Checklist automático de tarefas|Parcial|ChatWorkspace|Progresso pelo último todowrite concluído nas mensagens carregadas|
|31|Replay de execução|Ausente|ChatWorkspace|Seletor cronológico limitado às chamadas carregadas|
|32|Fluxos de trabalho reutilizáveis|Ausente|Workflow|Sequência salva por projeto com revisão e cancelamento. Apenas leitura local|
|33|Comparador de APKs|Ausente|ProjectArchive|Comparação de metadados reais e assinatura. Falta teste com dois APKs|
|34|Inspetor de permissões|Parcial|LocalDeviceBridge|Permissões ADB, ADB root e su independentes. Falta painel por sessão|
|35|Equipe multiagente|Parcial|SessionFeatureModels|Família e modelo por sessão. Falta painel de equipe|
|36|Menções @modelo e @agente|Parcial|SessionFeatureBindings + AutocompleteModels|Seleção por catálogo e menções herdadas de agente. Falta teste integrado de escolha de modelo|
|37|Raio-X da resposta|Parcial|ChatWorkspace|Modelo, tokens e duração registrados por mensagem. Ferramentas por ID. Teste de ausência de métricas|
|38|Visualizador de contexto|Parcial|ChatWorkspace + SessionContextRing|Uso, janela, saldo e custo se informados|
|39|Monitor de desempenho|Parcial|LocalPerformance|PSS e RSS por processo, CPU por intervalo e modo econômico. Falta ensaio ARM64|
|40|Animações nativas refinadas|Existente|OpenCodeMotionScheme|Movimento e acessibilidade herdados|
|41|Ícones com estados animados|Existente|OpenCodeIcon|Ícones nativos existentes. Cobertura por estado incompleta|
|42|Feedback visual e tátil|Existente|HomeSettingsFeature|Feedback tátil nas preferências. Falta conferir cartões|
|43|Personalização visual|Parcial|OpenCodeTheme + AppearanceSettingsView|Temas AMOLED, claro e escuro existentes com novos controles de escala e cor primária|
|44|Pesquisa web com fontes inteligentes|Parcial|Research|Ferramenta opcional com fontes da Wikipédia. Falta pesquisa geral com referências|
|45|Memória inteligente e chat temporário|Ausente|ChatWorkspace + SessionFeatureDelivery|Notas por projeto com seleção local testada e exclusão de sessão. Falta sessão descartável real|
|46|Biblioteca de arquivos|Parcial|ProjectArchive|Índice, busca e exportação por streaming com testes de isolamento. Falta origem por sessão|
|47|Automações agendadas|Ausente|ScheduledMaintenance|Manutenção periódica opcional com WorkManager. Falta validar após reboot|
|48|Geração e edição de imagens|Ausente|RemotePictures|Geração e edição remotas com confirmação. Decodificação em fluxo testada sem faturar chamadas|
|49|Leitura e interação por voz|Parcial|ChatReader|TTS local e ditado existente. Falta ensaio com voz instalada|
