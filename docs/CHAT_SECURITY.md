# Limites de confiança

O servidor local só escuta em loopback e valida autenticação. O endpoint Android usa um segredo efêmero de sessão e recusa cabeçalhos Origin. Isso não isola programas que já receberam acesso aos dados privados do processo.

## Comandos do dispositivo

O aplicativo oferece três vagas compartilhadas entre os comandos do dispositivo via MCP e o fluxo local de leitura. O shell normal do motor possui seu próprio agendador. A autorização de ADB Wi-Fi não depende de su no processo do app. O comando privilegiado via ADB exige a concessão específica e verifica UID 0 no dispositivo. Acesso ao shell é uma capacidade ampla. Quem permite um shell pode permitir que programas nele solicitem privilégios adicionais ao sistema.

Não há temporizador Android de 30 segundos para execução. Os tempos de conexão, autenticação e leitura inicial do pedido permanecem. O cliente MCP 2.5.1 usa o prazo padrão de 12 horas em packages/core/src/mcp/client.ts. O shell interno pode passar uma tarefa de primeiro plano para segundo plano após dois minutos. O gerador de fluxos de leitura mantém seu prazo independente de dois minutos por etapa.

Em Tarefas é possível interromper um comando MCP individual. A revogação da permissão cancela os trabalhos afetados. Cancelar fecha o fluxo ADB ou encerra o processo local direto. Um programa que já se desvinculou da sessão pode sobreviver. Não há repetição automática de comandos. A saída guardada pelo app fica limitada a 64 KiB por comando. A central mantém metadados em memória, sem registrar linhas de comando, conteúdo ou credenciais.

## Dados

As notas de projeto só entram na mensagem se habilitadas. A exclusão de uma sessão impede a inclusão dessas notas e não implica descarte do histórico do servidor. Prompts, cartões e notas são armazenados no espaço do aplicativo. Não inserir segredos nesses campos. Texto recuperado por páginas, modelos e consultas externas é dado não confiável.

O envio ao Toolvito (sucessor do APKLint) depende da escolha explícita e da autorização da cópia indicada por hash. Não há fallback automático para execução local. A permissão de upload no navegador é independente. A imagem enviada para edição e o texto de geração saem do aparelho somente após confirmação. Consultas de pesquisa externa são opcionais.

## Referências e conversas temporárias

A sessão temporária é criada no servidor e excluída por ação explícita. Fechar a tela não apaga a sessão. Quando o servidor confirma a exclusão pelo aplicativo, a rotina remove marcações, referências de ramificações, cartões fixados e valores vinculados ao escopo. Dados legados sem identificador de escopo podem permanecer. Esta função não controla retenção externa. O acesso a ADB ou su é uma opção do dispositivo compartilhada pelos chats locais. Revogar o acesso não desfaz alterações executadas anteriormente.

O registro de favoritos não guarda o corpo das mensagens. A visualização do terminal limita a saída exibida e oculta linhas que contêm indicadores comuns de credenciais. A filtragem é heurística. Revise o conteúdo antes de compartilhá-lo.
