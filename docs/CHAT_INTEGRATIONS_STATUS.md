# Validação das integrações Android

## Descompilação

O APKLint mudou para Toolvito e o limite efetivo passou a 500 MiB. O cliente agora usa a sequência de preparação, upload, processamento e download do Toolvito com JADX e ZIP. A central mostra o método local indisponível porque o pacote não inclui um runtime compatível do JADX. A opção remota requer a escolha e a confirmação do arquivo com tamanho e hash. O fechamento da tela não autoriza envio.

O teste HTTP externo e o teste do cliente Kotlin têm coberturas diferentes, descritas em CHAT_VALIDATION.md. O ensaio com transporte controlado cobre autorização, recusa, progresso, extração e confinamento ao projeto. Ainda falta executar a cadeia completa da interface Android até o serviço em um aparelho real. A operação é identificada por UUID e projeto. Não há garantia de retomada automática da conversa de origem após encerramento do processo.

## Navegador e tarefas

BrowserInstrumentedTest usou WebView no Android 13, controle manual e autorização por arquivo. A central observa tarefas e transferências sem colocar o navegador dentro da sessão ADB. Falta validar em conjunto a continuidade de tarefas longas com telas fechadas e o retorno do PSS em ARM64. Os limites de execução em segundo plano do Android permanecem aplicáveis.

## Catálogo e agentes

CHAT_MODELS.md registra a diferença entre seleção de modelo e inferência. A lista de modelos depende da conta e do provedor. Não houve teste de cobrança nem remoção de limites externos. Validar ainda arraste, persistência após reinício e remoção de um modo selecionado pela interface.

## Pesquisa externa

A pesquisa pública via Brave Search é opcional, exige uma chave da API e envia apenas a consulta informada à ferramenta. A chave fica no armazenamento de credenciais do aplicativo. A validação local verifica numeração, deduplicação, protocolo e filtragem de URLs. Não houve consulta faturável. Os trechos retornados são conteúdo externo não confiável. O modo da Wikipédia continua disponível separadamente.

## Comparação e isolamento

No Android 13 x86_64, WorkspaceInstrumentedTest recebeu os caminhos dos dois pacotes instalados pelo ambiente de teste, copiou ambos para uma pasta temporária do projeto, leu pacote, assinatura, ABI e tamanho com o comparador, rejeitou o arquivo inválido e removeu as cópias. Um segundo teste verificou que apagar as referências de uma sessão preserva as marcas de outra com o mesmo ID de mensagem. A execução durou 38,12 segundos e passou nos dois testes. Não houve upload de nenhum APK nesse ensaio.

## Plugins, GitHub e fluxos personalizados

A seção Plugins e MCP grava servidores remotos no campo mcp.servers e pacotes no campo plugins do arquivo real de configuração, preservando os demais campos. Exige HTTPS para servidores, protege o nome reservado android_device e recusa substituir um servidor existente. Se há opencode.jsonc, a edição deve usar o arquivo existente para respeitar sua precedência e preservar comentários. O preset GitHub usa https://api.githubcopilot.com/mcp/x/all e autenticação PAT. O token fica no arquivo privado de configuração e a tela desabilita capturas do Android. OAuth do GitHub não foi integrado, pois exige registro próprio do cliente. Nenhuma conta GitHub foi conectada neste teste e nenhum pacote externo foi instalado.

Fluxos personalizados são persistidos por projeto, com edição, duplicação, exclusão e ordenação. Executam comandos de shell normal após revisão explícita, param na primeira falha e podem ser cancelados pela tela ou pela central de tarefas. A saída exibida é limitada e filtrada. O cancelamento não desfaz efeitos de comandos anteriores. A execução requer manter a tela e depende das ferramentas existentes no dispositivo. Os testes cobrem persistência, isolamento, diretório de execução, parada na falha e liberação de vaga após cancelamento pela central.


Os fluxos salvos podem ser agendados com WorkManager. A autorização inclui o hash dos comandos, conferido antes de cada execução. Comandos alterados ou fluxo removido impedem a execução e cancelam o agendamento anterior. A exclusão pela interface cancela o trabalho associado. O Worker não inicia motor nem navegador e não repete imediatamente uma sequência com falha. Há histórico de até vinte resultados por fluxo. O teste Android verificou execução real e recusa após alterar os comandos. Reboot físico e restrições específicas de fabricantes ainda não foram ensaiados.

O teste real de ADB da 0.7.2 descobriu um defeito de codificação em AdbProtocol.generateOpen. A alocação agora usa o tamanho do UTF-8, preservando o terminador NUL. Após corrigir, o aplicativo pareou com o adbd TLS do emulador, executou id -u por adb_root_shell com retorno 0 e root_shell desativado, manteve a conexão após fechar as configurações e completou três chamadas concorrentes de 33 s. Revogar a autorização bloqueou a chamada seguinte. Isso comprova essa rota no emulador, sem comprovar root Wi-Fi em todos os aparelhos físicos.
