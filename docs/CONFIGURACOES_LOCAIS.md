# Configurações locais — OpenCode Local 1.4.0

Abra ☰ → Configurações → **Motor local, arquivos e permissões**. Também há um botão **Configurações locais** no atalho Ferramentas locais.

## Armazenamento do aparelho

Em **Configurações locais → Motor e rede → Armazenamento**, confira o estado de **Acesso a todos os arquivos** e use **Abrir permissão de armazenamento no Android** quando precisar. Em Android 11+, o app também mostra um aviso na abertura explicando os riscos do acesso amplo e oferece **Abrir configurações do Android**; escolha **Depois** para continuar sem conceder naquele momento. O aviso volta a aparecer enquanto a permissão não for concedida.

MANAGE_EXTERNAL_STORAGE é um acesso especial: não aparece como o antigo diálogo READ_EXTERNAL_STORAGE no Android 13+. A tela abre a autorização oficial do Android; o app não tenta concedê-la silenciosamente. O acesso é amplo e cobre arquivos pessoais em Downloads, documentos, imagens e pastas de projetos escolhidas por você. O agente pode ler ou alterar esses arquivos quando você pedir, e comandos podem modificar ou apagar dados. O Android ainda bloqueia dados de outros aplicativos e `Android/data`. Você pode revogar a permissão nas configurações do Android a qualquer momento.

No Android 10, o app usa a pasta privada e a importação pelo seletor de documentos; o aviso de acesso a todos os arquivos não é mostrado. O botão SAF solicita uma pasta pelo seletor Android e conserva o grant permitido pelo provedor. Uma URI SAF não vira caminho de shell; **Importar uma cópia** transfere o projeto para a raiz privada. Selecionar uma pasta não autoriza todo o armazenamento.

## Arquivos e conversas

O navegador mostra a raiz privada e suas pastas, com caminho completo, até 1.000 entradas por listagem. Pode criar pastas e arquivos de texto em projetos e editar configuração/AGENTS. O editor limita 1 MiB, exige UTF-8, rejeita binários, impede escape por caminhos/symlinks e recusa sobrescrita se o arquivo mudou desde a abertura. Salva por rename atômico e retém uma versão anterior em editor-backups. A edição usa FLAG_SECURE e avisa antes de descartar alterações; rascunhos não sobrevivem ao encerramento do processo.

Projetos e configuração também são disponibilizados ao seletor **Arquivos** do Android por um DocumentsProvider protegido por MANAGE_DOCUMENTS e grants de URI. Os roots são somente `projects` e `home/.config/opencode`; nenhum root para o banco, Keystore ou dados de outras aplicações.

Conversas continuam no banco do motor, dentro de `home/.local/share/opencode`. Não são diretórios de arquivos Markdown editáveis. O navegador mantém bancos e arquivos internos somente para consulta. **Carregar últimas 50 conversas** consulta a API autenticada; **Exportar conversa em JSON** usa a exportação oficial de transcript para um destino escolhido pelo usuário. Há limite de 32 MiB por exportação. Pode conter mensagens e dados privados de ferramentas. Não é backup integral do banco ou migração automática; não altere SQLite/WAL manualmente.

## AGENTS.md, agentes, configuração, projetos e MCP

Edite o AGENTS.md global ou o do projeto selecionado. `AGENTS.md` é o nome canônico, não `agent.md`. O motor descobre as regras globais e o AGENTS.md correspondente ao diretório de cada sessão, além das instruções de acesso Android geradas pelo app.

O agente **Jailbreak** é integrado ao app e aparece ao lado de Build, Plan e Codex. Ele recebe automaticamente como prompt de sistema as instruções anexadas na versão 1.4.0; não é necessário criar nem editar arquivo em `.config/opencode`. Um agente personalizado antigo chamado Jailbreak continua preservado e não impede a geração da configuração; o integrado usa o nome reservado do app.

O editor global abre o arquivo existente `opencode.jsonc` ou `opencode.json`. Para modelos, agentes, MCP, ferramentas e instruções adicionais, use o schema/semântica oficiais do OpenCode v2.4.4. JSON é validado antes de salvar; JSONC é validado pelo motor ao reiniciar. Projetos e seus plugins continuam desabilitados por padrão; ativação pede confirmação porque pode executar código. Alterações devem ser aplicadas com reinício explícito, que interrompe trabalhos em curso e preserva o banco.

## ADB Wi-Fi e root/Magisk

ADB não é uma permissão de storage do app. Ative **Depuração sem fio** no Android; em Android 17+ use também **Solicitar acesso à rede local**. Abra o diálogo de pareamento por código e informe **porta de pareamento** e código; depois informe a **porta de conexão**, que é diferente. A descoberta preenche portas locais quando NSD está disponível. O estado conectado só é marcado após conexão real; o painel mostra `id`. Fechar o painel desconecta, mas preserva a chave cifrada. Comandos são enviados por um botão explícito, com saída limitada e deadline de 30 segundos. Isso não cancela necessariamente trabalhos que o próprio comando destacou no aparelho.

Root exige `su` já instalado e autorização no Magisk/gerenciador equivalente. O botão **Solicitar root e verificar UID** executa somente `id` via su e só mostra verificado para exit=0/uid=0. O app não instala Magisk, não explora nem habilita root clandestinamente.

Quando detecta um gerenciador de root conhecido (Magisk, KernelSU, APatch, SuperSU e outros pacotes declarados no manifesto), o app mostra na abertura um aviso uma vez por versão com o botão **Abrir configurações do gerenciador de root**. Em **Configurações locais → Motor e rede** também há **Abrir configurações do gerenciador de root**; se o gerenciador não tiver tela acessível, o botão abre as configurações locais na página de root. A detecção é apenas um aviso: a autorização de root continua sendo dada no gerenciador.

A antiga opção que limitava ADB e root a diagnósticos foi removida. As rotas `adb_shell`, `root_shell` e `adb_root_shell` continuam dependendo das autorizações explícitas de **ADB no chat**, **ADB e root via ADB no chat** e **Root no chat**; quando autorizadas, executam comandos arbitrários. O gerenciador de root pode pedir aprovação a cada pedido ou por um período. A autorização do Magisk vale para o UID do aplicativo inteiro: separar os botões não cria isolamento de segurança contra código no mesmo UID que invoque su. O motor inicia com seu UID normal; não é reiniciado como root. Revogue as autorizações no gerenciador e nas configurações locais quando não precisar.

## Limites

O isolamento entre projetos continua sendo lógico, com UID compartilhado. Root, depuração sem fio real, os avisos de abertura e a versão Android 17 do aparelho do usuário exigem teste no telefone; nenhum deles foi apresentado como validado somente com emulador Android 13. O relatório registra os testes efetivamente executados. O parser de terminal continua textual, sem VT completo; Git de rede, toolchains opcionais e migração transacional integral continuam pendentes.
