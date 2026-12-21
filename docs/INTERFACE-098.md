# OpenCode Local 0.9.8 Lab

A atualização ARM64 usa o pacote `ai.opencode.standalone.lab` com código 97. A chave de assinatura não está incluída.

## Teste rápido

1. Em uma conversa nova, toque em **+** e depois em **Pasta de trabalho**. Escolha um projeto existente ou importe uma pasta. Se preferir, mantenha a pasta atual. A importação cria uma cópia privada com um sufixo único. Ela aceita até 10 mil entradas e 256 MiB. As alterações na cópia não substituem os arquivos do celular. Em uma sessão existente, aguarde a tarefa terminar antes de trocar de pasta. O agente passa a usar o diretório selecionado sem transferir os arquivos da pasta anterior.
2. Peça uma calculadora autocontida em um bloco HTML. Quando terminar, toque no triângulo entre ampliar e copiar. Faça uma conta, volte ao chat com a seta para baixo e abra **+ → Navegador do agente**. O resultado deve permanecer na página.
3. No navegador integrado, toque no ícone do terminal para ver o Console em DevTools. Para a IA consultar erros, autorize o JavaScript do agente para a origem atual e devolva o controle à IA se tiver assumido o controle manual. Autorize apenas páginas de confiança. Registros de console podem conter dados privados. O agente usa `browser_devtools` com `panel: "console"` para consultar até 30 mensagens recentes.
4. Em **⋯ → Abrir no navegador do celular**, o navegador externo recebe o endereço da prévia. Essa janela tem estado próprio. O agente e o DevTools integrado inspecionam a página interna. O endereço só funciona no próprio aparelho enquanto o servidor local da prévia estiver ativo.
5. Peça ao agente que use a ferramenta de perguntas para escolher as cores da calculadora. Troque entre os modos Build e Plan pelo seletor do compositor. A disponibilidade das perguntas estruturadas também depende do agente e do modelo.
6. Abra a lateral para buscar, filtrar e criar conversas. Abra o título de uma sessão para ver as ações agrupadas e o consumo de contexto. Toque na linha da pasta para conferir o caminho completo.

## Prévia e memória

O botão aparece para blocos web concluídos. HTML abre como página. JavaScript roda como módulo e exibe saídas de console. CSS usa uma página de exemplo. O atalho Shell insere um bloco no campo de mensagem. Nenhum comando de sistema é executado ao inserir o bloco.

A prévia local usa um endereço de loopback com caminho aleatório, sem listar pastas. Cada trecho tem limite de 2 MiB. No HTML, referências relativas simples a JS e CSS do projeto podem incluir até 32 recursos e 3 MiB no total. A prévia restringe recursos externos, formulários, acesso à rede e incorporação em outros sites. Projetos com backend, dependências externas ou compilação precisam do seu próprio servidor de desenvolvimento. Uma prévia com outro conteúdo substitui a anterior.

Voltar ao chat preserva a página e o console. Reabrir o mesmo trecho ou selecionar a aba ativa não envia F5. A opção de encerrar fica no menu do navegador. O agente pode fechar quando estiver no controle. Após 30 minutos ociosos em segundo plano o navegador pode liberar memória. Há proteção para operações, transferências, seletores e perguntas da sessão ativa. O modo econômico mantém a aba atual e uma anterior na memória. O modo normal mantém até três anteriores. O Android pode encerrar processos por falta de memória e uma página pode iniciar sua própria navegação. As abas descartadas podem precisar de novo carregamento.

## Verificação e reprodução

O teste Compose com dados de demonstração usa o Robolectric no Android 15 simulado. O teste de navegação simula a saída da tela por 125 segundos, retorna à WebView original, alterna abas e verifica as permissões para leitura do console. O teste de rede local confere a lista de recursos do HTML e rejeita caminhos fora da prévia. O teste adicional em Chromium com o servidor compilado verificou a multiplicação 12 × 8, saída e erro em JavaScript e uma regra CSS. Esses testes não cobrem o aparelho físico nem o provedor de IA real.

![Renderização de teste do bloco de código](media/chat-098.png)

SHA-256 do APK de teste `02b935d65d81791f961823ebae040f9305f5ea40325964bebb04a48da8518013`
