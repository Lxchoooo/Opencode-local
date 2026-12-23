# OpenCode Local 1.0.0 · validação da versão Android

O arquivo TESTES-100.txt registra os testes executados no computador. A busca foi executada com um arquivo de 100 MiB. A verificação do WARP usou respostas simuladas. A validação do filtro de texto usa Java. A exportação completa em Kotlin e a navegação em WebView precisam da compilação Android. Os itens abaixo precisam de validação adicional no Android.

## Privacidade

- Revogue a credencial exposta no provedor, crie uma nova e substitua a configuração. Verifique acessos recentes. Exportações antigas permanecem como estavam.
- Em um chat de teste, use apenas valores fictícios em cabeçalhos, argumentos, Shell e respostas de plugin. Exporte em Markdown e JSON e verifique título, campos aninhados e texto compartilhado. A exportação remove conteúdo interno de ferramentas e filtra padrões conhecidos e valores registrados. Um segredo arbitrário colado em texto livre pode escapar. A exportação pelas configurações tem limite de 8 MiB.
- Crie dois chats no mesmo projeto, grave um arquivo em um e tente lê-lo no outro, inclusive por caminho relativo, caminho absoluto e link simbólico. Confira também que a busca em lote segue o mesmo escopo. As pastas são separadas para chats novos. Não há migração automática dos chats antigos.
- Para criar arquivos visíveis no gerenciador, conceda o acesso aos arquivos do aparelho e selecione uma pasta do armazenamento interno, por exemplo `/storage/emulated/0/Opencode/`. Cada chat recebe uma subpasta `oc-chat-…` para código, testes e saídas relativas. Downloads gerenciados pelo sistema, cache interno e programas com diretórios próprios podem usar outros caminhos. Arquivos na área compartilhada podem ser visíveis a outros aplicativos autorizados. O Shell e os plugins ainda usam o mesmo usuário do Android. As verificações de caminho são uma proteção parcial.

## Agente e interface

- Confirme que a tela inicial identifica o motor local como “Neste dispositivo”. O endereço de loopback e a porta ainda são necessários para a comunicação interna. Teste a restauração depois de fechar o processo.
- Salve instruções, plugin local e MCP. Confira o efeito no próximo turno e o PID do motor. Valide o erro de configuração inválida e o comportamento de um plugin em execução. Alterações nas variáveis de ambiente do processo e no proxy podem exigir reinício.
- Negue uma captura de tela. O agente deve pausar e aguardar nova instrução. Confira também a interrupção de erros repetidos e a retomada no próximo turno. O bloqueio de ações adiadas continua em vigor.
- Se o provedor insistir em enviar ações dependentes no mesmo lote, verifique a pausa após três adiamentos da mesma ferramenta. Não deve haver reexecução automática de uma gravação.
- Em um arquivo UTF-8 grande, peça uma busca literal e confira a página seguinte. A busca trabalha por blocos e retorna trechos. Não carrega o arquivo inteiro na janela do modelo. A compactação reduz saídas antigas enviadas ao modelo e preserva o histórico original.
- Teste um modelo com níveis declarados, um do OpenRouter com suporte a raciocínio e um sem suporte. Os perfis locais não devem aparecer como níveis de raciocínio.
- Confira o ícone do OpenCode, o símbolo do GitHub nos comandos reconhecidos, o estado de trabalho, os terminais, o editor e as abas do navegador. Teste rotação e retorno do chat. O histórico do editor cobre dez versões de salvamento local por arquivo, até seis abas e 256 KiB de texto por arquivo. Não desfaz comandos arbitrários. A consulta Git inclui estado e resumo das mudanças. O modo de computador do navegador não oferece compatibilidade geral com extensões do Chrome.

## Arquivos e navegador

- Abra duas conversas novas. Faça um download em cada uma e confira em qual subpasta downloads/ os arquivos aparecem. Teste o botão de arquivar em dois arquivos com o mesmo nome. Cada referência deve exportar seu próprio arquivo. Arquivar mantém uma referência, sem copiar os dados.
- Abra uma aba em cada conversa. Teste histórico, listagem de abas, DevTools, fechamento e acompanhamento das transferências. A separação para o agente usa a pasta de trabalho de cada chat. Os cookies e o armazenamento de sites do WebView continuam compartilhados. A interface manual do usuário mantém acesso às abas. Chats antigos que ainda dividem a mesma pasta também podem compartilhar o mesmo escopo.
- Tente selecionar um arquivo da outra conversa por meio do navegador. O teste de instrumentação BrowserInstrumentedTest cobre o navegador, a confirmação de upload e a recusa de outra pasta. Para transferir um arquivo em um chat diferente, anexe uma cópia explicitamente.

## WARP

- Toque em “Verificar rota do motor agora”. O estado deve aguardar uma resposta nova sem reiniciar o processo. Na troca de rota, uma resposta atrasada do teste anterior deve ser descartada.
- Compare a indicação de saída verificada com o resultado real do motor. Desligue a rede, troque de Wi-Fi para dados móveis, interrompa o túnel e aguarde a próxima verificação. Confira a expiração de uma confirmação antiga e a retomada.
- O indicador depende da confirmação do túnel e da consulta do próprio motor ao serviço de diagnóstico da Cloudflare. A consulta ocorre com o proxy ativo e pode falhar caso o serviço esteja indisponível. Ela não comprova que toda biblioteca, Shell, WebView ou outro app usa o túnel. Não use o indicador como garantia de VPN do aparelho.

## Antes de distribuir

Execute a compilação Android e o teste Kotlin de exportação. Verifique a assinatura, a integridade do motor, o alinhamento, o identificador, a instalação limpa e a atualização com a mesma chave. Faça os testes acima em ARM64. A fonte não inclui credenciais de produção nem resultados de instalação.
