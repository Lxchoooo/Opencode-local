# OpenCode Local 0.9.6 Lab para Android ARM64

## Conversa

Na primeira instalação, o tema OpenCode abre em modo escuro com fundo preto puro. Se uma instalação anterior manteve outro tema, selecione **OpenCode** e **Escuro** nas opções de aparência. As preferências explícitas de tema e o tamanho do texto continuam disponíveis. Os sites externos conservam o próprio esquema de cores.

- Toque no cabeçalho de um bloco de código para recolher ou expandir. O botão de cópia permanece acessível. Uma linha longa desliza na horizontal. A cópia preserva o original.
- O resumo da atividade destaca até três tipos de ferramenta. Toque para abrir. Os níveis de detalhe da sessão continuam controlando a expansão inicial.
- O nome e o tipo dos arquivos ficam no cartão. Toque para visualizar. A disponibilidade depende de o arquivo ainda existir e estar acessível ao aplicativo.

## Navegador do agente

No chat, toque em **+ → Navegador do agente**. Também há uma entrada nas configurações locais. Digite um endereço HTTPS ou uma pesquisa. Para desenvolvimento local, use um endereço como `http://127.0.0.1:8080`. O campo de endereço aceita a tecla Ir. Ao tocar na página, você assume o controle. O botão **Manual** devolve o controle à IA. Toque em **IA** para reassumir.

O ícone de terminal e o menu de três pontos abrem **DevTools**. As abas deslizam horizontalmente.

| Aba | Uso |
| --- | --- |
| Console | Digite `document.title` e toque em **Executar**. O console mostra o último resultado e até 60 mensagens recentes da página visível. As mensagens são descartadas ao trocar de página ou sair da tela. |
| Elementos | Insira um seletor como `main` e toque em **Inspecionar**. Veja a contagem e os atributos visuais do primeiro elemento correspondente. **DOM** mostra um resumo da página. |
| Rede | Consulte os últimos 60 recursos expostos pela API de desempenho do navegador. Tempos em milissegundos. Tamanhos indisponíveis ou iguais a zero aparecem como `null`. A lista omite URLs completas, cabeçalhos e corpos das requisições. |
| Extensões | Cole JavaScript, ou importe um arquivo compatível, revise o conteúdo e salve com um nome. A execução é manual. É possível excluir um script e liberar seu uso pelo agente na página atual. |
| Conectar | Configure o uso de JavaScript pela IA por origem. O ícone de dispositivos no cabeçalho também leva a essa aba. A depuração por USB é independente e opcional. |

### Teste de extensão

Extraia [resumo-da-pagina.js](exemplos/resumo-da-pagina.js) do projeto e importe na aba **Extensões** com uma página aberta. Revise o código e toque em **Executar**. O resultado inclui título, idioma, números de links e imagens e dimensões da área visível. O script não envia dados.

Cada origem é definida por protocolo, domínio e porta. São até 12 scripts por origem, com até 24 mil caracteres por script. A seleção aceita arquivos de até 96 mil bytes, com texto UTF-8 ou ZIP com um `manifest.json` na raiz. O ZIP deve ser Manifest V3 simples, com um grupo de `content_scripts` e de 1 a 12 arquivos JS. O limite é de 48 entradas e 256 mil bytes descompactados. O padrão de correspondência precisa incluir o site atual por origem exata com `/*`, por protocolo com qualquer host, por `*://*/*` ou por `<all_urls>`. A importação reúne o código no editor para revisão, sem executar ou instalar automaticamente. 

Apenas o código de conteúdo é aproveitado, no contexto da página. A implementação não oferece isolamento de extensão, APIs chrome.*, permissões especiais, CSS de manifesto, popup, serviço em segundo plano, agendamento por run_at, loja ou pacotes CRX. Scripts podem acessar e alterar o que a página expõe. Use somente código que você conhece e revisou. A política do site pode bloquear avaliação dinâmica. O retorno direto do console é síncrono. Para resultados de Promises, use `.then(console.log)` e consulte as mensagens.

### IA e PC

Em **Conectar**, conceda permissão de JavaScript apenas para uma origem confiável. Ela permite à IA executar código arbitrário na página e persiste até revogação. Para executar um script salvo pelo identificador, marque também **Liberar para a IA nesta página** em Extensões. Esta liberação é desfeita ao carregar outra página. Desative a permissão de JavaScript para revogar a execução geral. Apagar cookies e sessões também remove as permissões de JavaScript. Os scripts salvos são removidos individualmente.

O agente usa `browser_status` para consultar o modo e a permissão. As ferramentas `browser_javascript`, `browser_devtools` (page, dom ou network) e `browser_extension` (list ou run) exigem a permissão de JavaScript e respeitam o controle manual. Os registros do console da página ficam na interface local. O navegador integrado é uma WebView separada do Chrome e do Lemur.

Para usar o DevTools do Chrome no PC, ative a depuração USB do Android, conecte um computador de confiança, aceite a autorização no celular e ligue **Inspecionar por USB** em **Conectar**. Abra `chrome://inspect/#devices` no Chrome e selecione a WebView do aplicativo. Um computador autorizado pode inspecionar e alterar o conteúdo. Encerre pelo botão na barra. A opção também é desligada quando a atividade deixa de estar visível. A IA não dispõe de uma ferramenta para ligar a depuração USB.

Consulte a [documentação do Chrome sobre WebViews](https://developer.chrome.com/docs/devtools/remote-debugging/webviews) e a [referência do Android](https://developer.android.com/reference/android/webkit/WebView#setWebContentsDebuggingEnabled(boolean)).

## Escopo da validação

Os testes de componentes Compose usam Robolectric, API 35, larguras de 320, 360 e 1.280 dp, com fonte a 140% na menor largura. O teste do navegador usa uma página de demonstração em Chromium e os scripts produzidos pelo Kotlin. A execução do APK em aparelho ARM64, a conexão física por USB e o fluxo com um provedor de IA ao vivo não foram verificados.
