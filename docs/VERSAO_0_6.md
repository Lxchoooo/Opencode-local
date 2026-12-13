# OpenCode Android 0.6 — agentes, navegador e descompilação

Mantém o motor oficial 2.4.4 ARM64/Bionic, Bun Android 1.4.4 com smol, o adaptador WARP do instalar-termux, ADB TLS persistente, root opcional, armazenamento e conversas locais. Não inclui Termux, rootfs Linux nem um segundo Chromium.

## Configurações e agentes

O editor lê o arquivo UTF-8 real; arquivos inexistentes aparecem vazios e identificados como inexistentes. Salvar usa substituição atômica e verificação de edição concorrente. Recarregar descarta alterações somente após confirmação. Restaurar troca com a versão anterior em editor-backups, preservando também a versão substituída. A configuração efetiva consulta `/api/config` e `/api/agent` autenticados; sua visualização é somente leitura e protegida contra screenshots, porque pode conter credenciais.

O botão no seletor Build/Plan abre o gerenciador local: criar, editar, duplicar, excluir (cópia em agent-trash), ordenar e aplicar ao motor. Cada agente tem um Markdown próprio em `home/.config/opencode/android-agents`, com nome, descrição, modelo opcional e regras de permissão reais. O registro Android ordena o seletor sem alterar servidores remotos. O app lê os Markdown reais e gera por streaming uma configuração nativa `runtime-agents.json`, passada por `OPENCODE_CONFIG`; o motor recebe `system`, modelo e permissões reais. Os corpos não são duplicados nas variáveis de ambiente nem dependem da descoberta de pastas para aparecer no catálogo inicial. A lista do gerenciador lê só metadados; o editor abre o conteúdo completo real.

## Navegador do agente

`LocalBrowserActivity` é o próprio navegador que a IA controla. Usa Android System WebView no processo `:browser`, criado sob demanda, com perfil isolado. Não existe uma segunda tela de visualização ao vivo. Há somente uma WebView ativa; trocar de aba recarrega o endereço salvo, mantendo cookies/sessões, sem deixar uma página ativa por aba. Histórico e endereços persistem em disco. Conteúdo de formulários não é persistido pela lista de abas.

O MCP `android_device` recebe automaticamente ferramentas `browser_open/status/tabs/tab/history/inspect/click/fill/scroll/javascript/screenshot/upload/download/close`. Inspeção retorna DOM/texto reais e seletores; clique usa eventos de toque na WebView; preenchimento dispara input/change. JavaScript arbitrário da IA exige autorização por origem no menu do navegador. A execução normal dos scripts de cada site permanece habilitada. A primeira interação de toque manual bloqueia as próximas ações de escrita da IA até devolver o controle na mesma tela. Screenshot usa o conteúdo da WebView e é devolvida como imagem MCP.

Uploads usam uma cópia privada por streaming, SHA-256 e confirmação nativa do arquivo/origem. Nem a ferramenta MCP nem o conteúdo de um site podem conceder essa autorização. O ContentProvider permite somente o identificador opaco aprovado. Downloads usam streaming para uma pasta `downloads` no projeto informado e exibem bytes/progresso/resultado. Cookies de sessão são usados somente para a origem correspondente; redirecionamentos são limitados e validados. Arquivos e configurações não são expostos por URLs file/content. HTTPS inválido é rejeitado; HTTP é permitido apenas em loopback para ferramentas locais.

## APKLint

Ferramentas `apklint_decompile(path, project_directory)` e `apklint_status(id)`. O diretório deve ser o diretório real da sessão atual em projects, não um projeto presumido pelo app. Um APK de até 1 GiB é copiado e validado localmente; a tela mostra nome, tamanho, SHA-256 e projeto. Somente após autorização nativa desse arquivo o app faz chamadas externas. Escolhas fixas: `engine: jadx`, `output: download` (Java source / Download ZIP).

A API real prepara URL assinada, recebe PUT, inicia job e retorna progresso real. O app baixa o ZIP e extrai por blocos de 64 KiB, sem carregar APK/ZIP inteiros na RAM. Extração em pasta nova, sem sobrescrever arquivos existentes; proteção contra Zip Slip, caminhos absolutos, links e expansão excessiva. O diretório final `decompiled-ID` fica dentro do projeto atual, disponível às ferramentas normais do agente.

Há um job por vez para respeitar o serviço; erros de rede/serviço, disco, limites e ZIP inválido são apresentados. Retry-After é respeitado; falhas não iniciam JADX local. Após crash, tarefas são marcadas como interrompidas sem reenviar silenciosamente arquivos. Para tentar novamente, o usuário autoriza uma nova tarefa. Conversas e arquivos originais permanecem locais. APKLint é um serviço externo sujeito aos seus termos, retenção e disponibilidade.

## Memória e recuperação

Modo de baixo consumo: desativa warming do modelo e usa `experimental.location_idle_timeout: "2 minutes"` (aplicados no reinício do motor), liberando serviços de locais inativos sem interromper sessões/tarefas retidas. Também desliga o navegador após 15 s de inatividade em segundo plano, contra 2 min no modo normal, sem interromper download ativo ou pedido de autorização. Ao fechar, o processo exclusivo do navegador é liberado; o motor não é morto para atingir uma meta. Há uma WebView ativa, buffers limitados, temporários em disco, threads MCP que expiram e coleta explícita/monitoramento de PSS real a cada 10 s apenas enquanto a tela de memória está aberta. A amostra soma PSS, nunca RSS, de todos os processos observáveis do app/motor e marca valores indisponíveis. Renderers isolados podem ser ocultados pelo Android; use dumpsys/root para uma medição completa se o sistema não os expuser.

O serviço do motor detecta saída do filho, reinicia com backoff de 3 a 60 s e notifica a UI para reconectar ao novo endpoint autenticado. Espera o processo antigo sair antes de criar o substituto. Não repete automaticamente um comando que poderia ter sido executado antes do crash. Banco e arquivos são preservados. Encerrar explicitamente o serviço respeita a decisão do usuário; Android ainda pode encerrar apps por força de parada, políticas do fabricante ou recursos do sistema.

Até 3 comandos ADB/root independentes podem executar simultaneamente; streams ADB possuem leitura independente. Navegação e alterações do DOM são serializadas para evitar ações conflitantes na mesma página. Não há limite artificial de heap. A meta de menos de 300 MB em conversa normal não é garantia: depende de contexto, renderização, ferramentas, WebView e processos externos.
