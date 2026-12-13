# Migração e rollback

Atualização 0.1 → 0.2: instale o APK novo por cima do anterior, sem desinstalar. O ID, certificado e caminho do banco permanecem iguais; o engine continua v2.4.4. As orientações abaixo sobre começar sem contas/chats importados se referem à instalação inicial e à importação do ambiente oficial/Termux, não a apagar dados desta atualização.

A instalação usa ID distinto. Preserve o app oficial, Termux e seus backups até concluir a validação no telefone. O novo app começa sem contas/chats importados.

Projetos: em Ferramentas locais → Terminal → Importar cópia de um projeto, selecione uma árvore SAF. A cópia recebe um nome import-UUID em noBackupFilesDir/standalone/projects. O painel mostra o caminho; selecione-o pelo fluxo de projeto da UI. Arquivos existentes não são sobrescritos. Falha remove somente a nova pasta incompleta. Configuração de projeto executável não é carregada por padrão. Nunca selecione indiscriminadamente uma árvore contendo credenciais para transferi-la.

Chats/banco: importação transacional, backup de versão, validação de schema e rollback de sessões antigas ainda NÃO estão implementados/validados. Não copie auth.json, service*.json, config.env nem o banco do Termux por cima do armazenamento novo. A release não promete migração completa.

Rollback: pare o serviço pela notificação e volte ao app oficial e ao ambiente antigo. Os dados antigos não foram tocados. Remover o app standalone apaga seus dados privados; não faça isso se precisar preservar conversas criadas nele. Uma futura migração deve fornecer exportação/backup explícito antes de remover o app.
