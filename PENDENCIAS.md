# OpenCode Local 1.4.0 · estado da entrega

Esta versão entrega o APK original para Android 13+ (`ai.opencode.standalone.shared`) e o APK de compatibilidade para Android 10 a 12 (`ai.opencode.standalone.compat10`), ambos ARM64, `versionCode 104` e assinados com uma chave nova gerada exclusivamente nesta execução do GitHub Actions. O fluxo `.github/workflows/production140.yml` gera a chave, só assina e publica depois de compilar as duas edições e conferir pacote, SDK, ABI, atividade inicial, manifesto, as oito bibliotecas de runtime, o alinhamento e o certificado, e destrói a chave privada ao final.

## Verificado no repositório e no GitHub Actions

- Compilação TypeScript/Node e testes independentes executados por `standalone/scripts/test140.sh`.
- Testes Kotlin de agentes e dispositivos documentados em `docs/TESTES-140.txt`, incluindo o agente Jailbreak integrado e a compatibilidade com agente personalizado antigo de mesmo nome.
- Compilação das duas edições com R8, assinatura v2 com a chave nova e verificação do pacote, SDK, runtime e certificado registradas em `docs/BUILD-140.txt`.
- Atualização de README, GUIA, CHANGELOG, configurações locais, guia Android 10 e notas da versão.

## Ainda exige aparelho físico

1. Exportar os projetos de instalações 1.3.0 (13+ e 10+), desinstalar e instalar o 1.4.0 limpo. Confirmar no aparelho que a atualização por cima de 1.3.0 é recusada pela assinatura nova, como esperado, e que o aviso e o certificado público permitem conferir o APK.
2. Abrir a lista de agentes de um projeto novo e confirmar a presença de Build, Plan, Codex e Jailbreak. Escolher Jailbreak e conferir nas instruções do sistema que o prompt anexado foi aplicado sem arquivo manual. Testar também um projeto que já tenha agente personalizado chamado Jailbreak.
3. Em Android 11, 12 e 13+, verificar o aviso de acesso a todos os arquivos na abertura, o texto de riscos, o botão **Abrir configurações do Android** e a opção **Depois**. Conferir que o Android 10 não mostra esse aviso e continua usando a pasta privada e o seletor de documentos.
4. Com Magisk, KernelSU ou APatch instalado, conferir o aviso de root uma vez por versão, o botão para abrir o gerenciador e o botão **Abrir configurações do gerenciador de root** em Configurações locais → Motor e rede. Testar também a ausência do aviso em aparelho sem gerenciador conhecido.
5. Autorizar ADB e root explicitamente e executar comandos arbitrários pelas três rotas. Confirmar que a opção de limitar a diagnósticos não existe em nenhuma tela e que revogar as autorizações volta a bloquear as rotas.
6. Validar em telefone o motor ARM64, o modo Codex, a captura de tela e os avisos em Android 10 físico. O emulador usado no desenvolvimento não substitui essa etapa.

## Pendências funcionais anteriores

- Implementar busca semântica com índice por projeto e controle de invalidação, além de compactação orientada por custo real do provedor. A busca por termos usa páginas de 32 MiB e cache de posições por até 15 segundos.
- Ampliar o editor com LSP para outras linguagens, gestão completa de branches, stage por trecho e restauração de vários arquivos em uma transação. Testar a recuperação de rascunhos em aparelhos de pouca memória e durante encerramento forçado. Checar armazenamento indisponível e abas com arquivos removidos.
- Implementar comparação visual automatizada de capturas, perfis web com dados isolados e testes de longa duração. Completar a integração para iniciar e acompanhar builds de APK pelo app com autorização explícita, além de consultar execuções já existentes.

Os detalhes de privacidade, rede e migração da versão anterior continuam em [VALIDACAO-100.md](docs/VALIDACAO-100.md).
