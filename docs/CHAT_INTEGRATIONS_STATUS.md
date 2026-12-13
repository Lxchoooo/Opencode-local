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
