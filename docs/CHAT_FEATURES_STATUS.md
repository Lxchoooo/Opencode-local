# Reconstrução Android 0.7

Base oficial Android android/v0.9.4 de anomalyco/opencode-mobile, com alterações portadas da 0.6. Teste local indica cobertura automatizada da função principal. A tabela não certifica todos os critérios de aceitação em ARM64.

|ID|Recurso|Situação|
|---|---|---|
|01|Chat dentro do chat|Parcial · Seleção nativa e menu da mensagem abrem trecho editável antes de criar sessão. Teste de isolamento do rascunho. Falta ensaio visual de retorno.|
|02|Mapa da conversa|Teste local · Árvore de vínculos e limpeza após exclusão confirmada. Testes com 10 mil nós, ciclos e órfãos.|
|03|Mensagens fixadas e favoritas|Parcial · Menus na seleção e na mensagem, painel de favoritos por projeto e remoção de referências indisponíveis. Teste de isolamento no Android e salto único para referências carregadas. O salto depende da presença da mensagem na página.|
|04|Pesquisa e navegação no chat|Parcial · Busca cancelável, paginação por solicitação, anterior/próximo, realce, índice de títulos testado e salto por ID. Até 300 resultados carregados.|
|05|Prompts favoritos|Teste local · Biblioteca de prompts por escopo com edição, duplicação e inserção. Teste de interface com Compose em 360 dp.|
|06|Sugestões inteligentes|Parcial · Sugestões declaradas e rascunhos contextuais conforme tamanho da resposta e erro de ferramenta|
|07|Modo exploração|Parcial · Trecho contextual, glossário técnico local e pergunta explícita por rascunho. Teste de extração dos termos.|
|08|Gráficos interativos|Teste local · Linhas, barras, participação no total, tabela, toque e movimento reduzido. Testes de distribuição e total zero.|
|09|Diagramas interativos|Teste local · Sequência e DAG de até 12 nós com referências validadas. Testes de ramificação e rejeição de ciclos.|
|10|Formulários e configuradores|Teste local · Comprimento, faixa e opções validados antes da inserção. Testes de limites e espaços.|
|11|Questionários interativos|Teste local · Gabarito oculto até correção, detalhes e pontuação. Testes de respostas ausentes e inválidas.|
|12|Simuladores e calculadoras|Teste local · Soma, produto, razão e tempo de transferência com teste de divisor zero|
|13|Comparadores visuais|Teste local · Campos comparáveis. Diferenças destacadas e variação relativa com unidade. Teste de interface com Compose em 360 dp.|
|14|Miniaplicativos fixáveis|Parcial · Fixação por sessão, persistência e remoção. Fixação mantida ao alternar cartões em Compose. Reabertura do armazenamento em disco testada. Falta reinício do processo Android.|
|15|Cartões atualizáveis e sincronizados|Parcial · Compartilhamento voluntário na mesma sessão. Testes das chaves de isolamento. Calculadora e gráfico validados em Compose, com e sem adesão. Falta execução simultânea em duas telas.|
|16|Componentes personalizados|Parcial · Importação JSON com validação e descarte, falta teste de acessibilidade|
|17|Organizador interativo|Parcial · Arraste, setas e agrupamento por prioridade. Troca por botão verificada em Compose. Falta gesto de arrastar.|
|18|Prévia de interfaces|Teste local · Tema, texto, três cores e estado ativo/inativo em prévia inerte. Teste do esquema.|
|19|Prévia de notificações|Teste local · Prévia compacta e expandida com até três legendas inertes. Teste de tamanho e validação.|
|20|Anotações em imagens|Teste local · Caneta, setas, círculo e região retangular. Desfazer e refazer. Exportação JPEG e integridade da fonte verificadas por pixels.|
|21|Comparador de código|Teste local · Comparação de snapshots por bloco com navegação, antes, depois e diff. Teste de 500 pares de textos|
|22|Aprovação granular|Parcial · Seleção por trecho para restaurar snapshots com verificação de hash. Pedidos do servidor continuam com granularidade da API|
|23|Restauração e viagem no tempo|Teste local · Snapshots por arquivo, prévia e restauração com testes de conflito e adulteração|
|24|Árvore de arquivos interativa|Teste local · Busca recursiva no projeto selecionado, navegação por segmento, metadados, cópia e páginas de 50. Testes de isolamento, paginação e links simbólicos.|
|25|Mapa de dependências|Parcial · Referências de imports e Gradle com candidatos locais e links não resolvidos. Teste de módulo Gradle. Sem resolução completa de build.|
|26|Terminal interativo|Parcial · Detalhes do comando, código quando informado e janelas de saída mascarada. Cancelamento em Tarefas quando disponível. Testes de filtragem.|
|27|Diagnóstico inteligente de erros|Parcial · Hipóteses sobre 429, acesso, arquivo ausente, disco cheio e porta em uso. Falta ensaio visual.|
|28|Gerador interativo de comandos|Teste local · Tarefas Gradle validadas, cópia e inserção em rascunho. Testes de limites e injeção de argumentos.|
|29|Linha do tempo do agente|Parcial · Eventos reais com estado animado, duração se disponível, inspeção e salto. Falta ensaio visual.|
|30|Checklist automático de tarefas|Parcial · Checklist com progresso do último todowrite e detalhe de prioridade. Falta ensaio visual.|
|31|Replay de execução|Parcial · Replay por cursor, anterior e próximo. Não reexecuta chamadas. Limitado às 256 chamadas carregadas mais recentes.|
|32|Fluxos de trabalho reutilizáveis|Parcial · Fluxos personalizados por projeto com criação, edição, duplicação, exclusão e reordenação. Shell normal com revisão explícita, cancelamento e parada na primeira falha. Sequências predefinidas preservadas. Persistência, isolamento e execução com falha testados. Falta ensaio em ARM64.|
|33|Comparador de APKs|Teste local · Comparação de metadados reais e assinatura. Dois APKs instalados comparados no Android 13. Arquivo inválido rejeitado.|
|34|Inspetor de permissões|Parcial · Painel por sessão com requisições e revogação de permissões globais ADB, ADB root e su. Pareamento Wi-Fi real e UID 0 via MCP testados em emulador, com su local desativado, fechamento das configurações, três chamadas concorrentes longas e revogação. Falta aparelho ARM64 com root.|
|35|Equipe multiagente|Parcial · Equipe derivada das chamadas task e subagent, estado, tempo, resultado e sessão quando disponíveis. Falta ensaio com agentes simultâneos.|
|36|Menções @modelo e @agente|Parcial · Seleção por catálogo e menções herdadas de agente. Seleção de modelo beta com emoji no rascunho testada no redutor. Teste de catálogo e persistência pelo motor. Falta validação de toque da menção.|
|37|Raio-X da resposta|Teste local · Modelo, tokens e duração registrados por mensagem. Ferramentas por ID. Teste de ausência de métricas|
|38|Visualizador de contexto|Parcial · Barra de uso, saldo, janela e custo com verificação de modelo. Não estima categorias ausentes.|
|39|Monitor de desempenho|Parcial · PSS e RSS por processo, CPU por intervalo, modo econômico e histórico opcional de 60 amostras em primeiro plano. Falta ensaio ARM64|
|40|Animações nativas refinadas|Parcial · Movimento herdado, entrada de gráfico com movimento reduzido e expansão de detalhes. Sem medição de frames em ARM64.|
|41|Ícones com estados animados|Parcial · Ícones de estado, transição e indicador de progresso nas chamadas visíveis. Falta conferir acessibilidade.|
|42|Feedback visual e tátil|Parcial · HapticsClient nos cartões, gestos e marcações. Falta aparelho físico.|
|43|Personalização visual|Parcial · Temas AMOLED, claro e escuro existentes com novos controles de escala e cor primária|
|44|Pesquisa web com fontes inteligentes|Parcial · Wikipédia e Brave Search opcional. Fontes numeradas e teste de filtragem. Chave externa não usada.|
|45|Memória inteligente e chat temporário|Parcial · Memória opt-in, conversa temporária sem injeção de notas e exclusão explícita pelo motor. Fechar a tela não exclui. Falta ensaio de retenção após reinício.|
|46|Biblioteca de arquivos|Parcial · Biblioteca por projeto com origem por sessão para arquivos adicionados pelo histórico. Testes de isolamento e exportação.|
|47|Automações agendadas|Parcial · Manutenção e fluxos personalizados periódicos com WorkManager, revisão e autorização por hash, pausa, horário inicial da manutenção e histórico. Worker real testado no Android, com recusa de comandos alterados. Falta validar após reboot.|
|48|Geração e edição de imagens|Parcial · Geração e edição remotas com confirmação. Decodificação em fluxo testada sem faturar chamadas|
|49|Leitura e interação por voz|Parcial · TTS local e ditado existente. Falta ensaio com voz instalada|
