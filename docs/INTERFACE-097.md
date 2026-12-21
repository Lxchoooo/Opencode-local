# OpenCode Local Lab 0.9.7

Versão de teste para Android 13 ou superior, ARM64. O pacote é `ai.opencode.standalone.lab`, com código de versão 96. A atualização mantém os dados do pacote quando o Android aceita a assinatura da instalação anterior.

## Como testar o chat

1. Use o tema OpenCode em modo escuro e escolha **Sessões → Detalhamento → Médio**. Esse é o novo padrão. Uma preferência anterior pode manter o grupo fechado.
2. Abra uma conversa em um projeto de teste. Peça para a IA ler um arquivo, alterar uma função, rodar os testes do projeto e mostrar o código em um bloco com a linguagem e o nome do arquivo. Se quiser verificar o download, peça também um link para um arquivo que exista na pasta do projeto.
3. Toque no título das ferramentas para ocultar ou mostrar a lista. Na linha do Shell, a seta recolhe o cartão. O corpo do cartão abre os detalhes, incluindo parâmetros e registros disponíveis. O ícone de cópia copia o comando.
4. O cabeçalho do código recolhe o trecho. Use as setas diagonais para ampliar e o botão de cópia para copiar sem a numeração. Linhas longas deslizam na horizontal. Um bloco iniciado com ```javascript carrinho.js mostra o nome do arquivo. Se o trecho não trouxer um nome, o app procura uma referência única imediatamente acima ou exibe a linguagem.
5. Toque no nome de um anexo para visualizar e na seta para baixo para salvar uma cópia no local escolhido pelo seletor do Android.
6. Os botões de avaliação marcam a resposta apenas na interface local. Toque novamente para desmarcar. A ação não envia dados a um provedor.
7. No topo da conversa, o lápis abre uma nova sessão. O menu de três pontos traz **Visão de tela**. O olho permanece visível enquanto ela está ativa.

A duração representa o intervalo entre o primeiro início e o último término quando todas as ferramentas têm horários. As alterações usam o patch disponível ou a comparação dos trechos antigo e novo. O tamanho vem dos metadados ou da resposta do servidor. Sem dados suficientes, o indicador correspondente pode ser omitido.

## Verificação local

O teste de interface `LocalDeviceBridgeTests.allBlackConversation` renderiza o exemplo com dados de demonstração pelo Compose em Android simulado. Confere a cópia do comando e do código, a abertura dos detalhes e o recolhimento do bloco. O aparelho, o provedor e o arquivo selecionado determinam o resultado de uma sessão real.

![Captura do componente Compose no teste de interface](media/chat-097.png)

## Identificação do APK de teste

O pacote ARM64 foi montado com a opção de laboratório sem redução por R8, como na versão anterior. O certificado de teste é o mesmo da versão 0.9.6 Lab.

- SHA-256 do APK distribuído `08e633c53dbd74f4c36591605fcf9bb463e9efbe0398e10a9a79f71cf553b5d1`
- SHA-256 do certificado `bff2c672adf31bad1a285d2ec09ba35a2c9d691cbc566b19740fc427849939e5`

A chave privada de teste fica fora do ZIP. Uma recompilação com outra chave exige uma instalação separada ou a exportação dos dados antes da troca.
