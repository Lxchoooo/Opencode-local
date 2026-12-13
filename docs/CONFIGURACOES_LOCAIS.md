# Configurações locais — versão 0.2.0

Abra ☰ → Configurações → **Motor local, arquivos e permissões**. Também há um botão **Configurações locais** no atalho Ferramentas locais. A atualização usa o mesmo applicationId e a mesma chave debug da entrega anterior, com versionCode 2; não é necessário desinstalar ou apagar os chats.

## Armazenamento do aparelho

Em Armazenamento, toque **Abrir permissão de armazenamento no Android** e autorize **Acesso a todos os arquivos**. Volte ao app, confira **Concedido**, execute o diagnóstico e use **Aplicar e reiniciar motor local** quando puder interromper as ferramentas atuais. O diagnóstico mantém stderr e mostra o UID: listar nomes de pastas não comprova leitura dos arquivos.

MANAGE_EXTERNAL_STORAGE é um acesso especial: não aparece como o antigo diálogo READ_EXTERNAL_STORAGE no Android 13+. A tela abre a autorização oficial do Android; não tenta concedê-la silenciosamente. Android/data de outros apps e outras áreas protegidas continuam sujeitos às regras do sistema. As instruções de ambiente enviadas ao motor explicam que falhas/supressão de erros não provam ausência de arquivos. O modelo ainda pode errar; confira o resultado do diagnóstico.

O botão SAF solicita uma pasta pelo seletor Android e conserva o grant permitido pelo provedor. Os grants são listados e podem ser revogados. Uma URI SAF não vira caminho de shell; **Importar uma cópia** transfere o projeto para a raiz privada, respeitando os limites de cópia existentes. Selecionar uma pasta não autoriza todo o armazenamento.

## Arquivos e conversas

O navegador mostra a raiz privada noBackupFilesDir/standalone e suas pastas, com caminho completo, até 1.000 entradas por listagem. Pode criar pastas e arquivos de texto em projetos e editar configuração/AGENTS. O editor limita 1 MiB, exige UTF-8, rejeita binários, impede escape por caminhos/symlinks e recusa sobrescrita se o arquivo mudou desde a abertura. Salva por rename atômico e retém uma versão anterior em editor-backups. A edição usa FLAG_SECURE e avisa antes de descartar alterações; rascunhos não sobrevivem ao encerramento do processo.

Projetos e configuração também são disponibilizados ao seletor **Arquivos** do Android por um DocumentsProvider protegido por MANAGE_DOCUMENTS e grants de URI. Os roots são somente `projects` e `home/.config/opencode`; nenhum root para o banco, Keystore ou dados de outras aplicações. Outro editor recebe acesso quando você seleciona/compartilha o documento pela interface do sistema. O backup do editor embutido não se aplica a alterações feitas por editores externos.

Conversas continuam no banco do motor, dentro de home/.local/share/opencode. Não são diretórios de arquivos Markdown editáveis. O navegador mantém bancos e arquivos internos somente para consulta. **Carregar últimas 50 conversas** consulta a API autenticada; **Exportar conversa em JSON** usa a exportação oficial de transcript para um destino escolhido pelo usuário. Há limite de 32 MiB por exportação. Pode conter mensagens e dados privados de ferramentas. Não é backup integral do banco ou migração automática; não altere SQLite/WAL manualmente.

## AGENTS.md, configuração, projetos e MCP

Edite o AGENTS.md global ou o do projeto selecionado. `AGENTS.md` é o nome canônico, não `agent.md`. O motor oficial descobre as regras globais e o AGENTS.md correspondente ao diretório de cada sessão, além das instruções de acesso Android geradas pelo app. A descoberta de instruções é independente da opção de carregar configuração/plugins do projeto; não se injeta o AGENTS.md de um projeto em todas as conversas. O painel mostra/cria projetos e escolhe o cwd do próximo início do motor.

O editor global abre o arquivo existente opencode.jsonc ou opencode.json. Para modelos, agentes, MCP, ferramentas e instruções adicionais, use o schema/semântica oficiais do OpenCode v2.4.4. JSON é validado antes de salvar; JSONC é validado pelo motor ao reiniciar. Projetos e seus plugins continuam desabilitados por padrão; ativação pede confirmação porque pode executar código. Alterações devem ser aplicadas com reinício explícito, que interrompe trabalhos em curso e preserva o banco. A identidade persistida do motor local agora é estável entre mudanças de porta/senha; endpoints de rede continuam usando sua identidade original.

## ADB Wi-Fi e root/Magisk

ADB não é uma permissão de storage do app. Ative **Depuração sem fio** no Android; em Android 17+ use também **Solicitar acesso à rede local**. Abra o diálogo de pareamento por código e informe **porta de pareamento** e código; depois informe a **porta de conexão**, que é diferente. A descoberta preenche portas locais quando NSD está disponível. O estado conectado só é marcado após conexão real; o painel mostra `id`. Fechar o painel desconecta, mas preserva a chave cifrada. Comandos são enviados por um botão explícito, com saída limitada e deadline de 30 segundos. Isso não cancela necessariamente trabalhos que o próprio comando destacou no aparelho.

Root exige `su` já instalado e autorização no Magisk/gerenciador equivalente. O botão **Solicitar root e verificar UID** executa somente `id` via su e só mostra verificado para exit=0/uid=0. O botão manual root depende dessa verificação; não se instala Magisk, não se explora nem habilita root clandestinamente. O gerenciador pode estar oculto; nesse caso abra-o manualmente. A autorização do Magisk vale para o UID do aplicativo inteiro: separar os botões não cria isolamento de segurança contra código no mesmo UID que invoque su. O motor inicia com seu UID normal; não é reiniciado como root. Revogue a autorização no gerenciador quando não precisar.

## Limites

O isolamento entre projetos continua sendo lógico, com UID compartilhado. Root, depuração sem fio real e a versão Android 17 do aparelho do usuário exigem teste no telefone; nenhum deles foi apresentado como validado somente com emulador Android 13. O relatório registra os testes efetivamente executados. O parser de terminal continua textual, sem VT completo; Git de rede, toolchains opcionais e migração transacional integral continuam pendentes.
