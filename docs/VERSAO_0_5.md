# OpenCode Standalone 0.5 — ferramentas Android no chat

Atualização sobre a versão 0.4, mantendo pacote, assinatura e dados. ARM64, Android 13 ou superior. Os três arquivos originais permanecem intactos.

## Alterações

- ADB pertence agora à dependência do processo, compartilhada pelas configurações, terminal e ponte MCP. Destruir uma tela não fecha mais a conexão.
- Um serviço em primeiro plano mantém a conexão, com notificação e opção explícita de desconectar. A cada 15 segundos verifica a conexão e tenta reconectar à porta conhecida ou descoberta por mDNS, com a chave do servidor já aprovada. Uma identidade nova ou alterada exige confirmação na tela; não há aprovação automática de certificados.
- O motor recebe o servidor MCP autenticado `android_device`, somente em 127.0.0.1, com `adb_status`, `adb_shell` e `root_shell`. O shell normal permanece no UID do aplicativo. O chat usa a conexão ADB já pareada; root precisa ser verificado e habilitado separadamente nas configurações.
- A ponte exige token aleatório por processo, rejeita pedidos de navegador com Origin, limita cabeçalhos/corpos/concorrência e não registra comandos nem credenciais. Comandos têm limite de 30 segundos e saída de 64 KiB; não são repetidos automaticamente após falha. O serviço ADB não ativa a opção de depuração do Android.
- Configurações locais e terminal utilizam tema, barras, cartões, linhas e divisórias do app original. As ações WARP aparecem antes das explicações extensas.
- Nova página Modelos e configuração do motor: modelo e agente padrão, catálogo completo e acesso aos editores AGENTS.md e JSON. `android-settings.json` contém opções avançadas do schema oficial e sobrepõe o arquivo global sem reescrevê-lo. Apagar os campos de padrão remove essas sobreposições. Sessões que já têm um modelo escolhido preservam sua seleção.
- O catálogo deixa de descartar modelos que não sejam active/enabled: alpha, beta, deprecated e off recebidos do motor aparecem com seu estado nas configurações e seletor. O filtro pessoal de modelos continua disponível. A existência no catálogo não concede acesso nem reativa um modelo removido pelo provedor.
- A saída do terminal é agrupada a cada 80 ms enquanto há texto pendente, limitada a 64 KiB/500 linhas exibidas; as linhas são calculadas uma vez por atualização. Não há consulta periódica de RAM nem wakelock permanente.

## Uso

Em Configurações locais > ADB e root, ative a depuração sem fio no Android, pareie pelo código e porta de pareamento e conecte pela porta de conexão. Confirme a identidade da conexão. Mantenha “Permitir ADB nas ferramentas do chat” habilitado. Volte ao chat e peça ao modelo para consultar `adb_status` e usar `adb_shell`. Para root, solicite/verifique o acesso e ative a opção própria; a autorização do Magisk continua necessária.

O Android pode encerrar processos/serviços, desligar a rede ou revogar o pareamento. O app oferece gerenciamento da bateria e reconexão; não é possível garantir uma conexão que nunca caia. Não foi demonstrada redução dos aproximadamente 450 MB observados pelo usuário no aparelho ARM64. O agrupamento de texto reduz trabalho de interface, mas o consumo efetivo depende do motor, modelo, histórico e WARP.

## Verificação

Resultados finais e limitações ficam em `docs/standalone-evidence/device-0.5/`. As verificações de emulador não substituem testes físicos ARM64/Magisk nem inferência real com um provedor.

### Resultados desta compilação

- `assembleOptimized` e `lintOptimized`: concluídos, sem erros de lint (há avisos de estilo existentes e sugestões KTX).
- JVM: app 208/208; servidor 369 casos, 2 opcionais ignorados; configurações 122/122; compositor/seletor 215/215. Nenhuma falha.
- Integração Android 13 x86_64, APK debug de teste: motor real carregou a configuração e apresentou o MCP Android conectado. O teste real TLS/SPAKE2 pareou com o adbd do emulador, confirmou uid=2000, leu comandos até EOF, encerrou a Activity de configurações, executou outro comando pela ponte MCP e reconectou com o pin salvo.
- O primeiro teste real encontrou um EOF tratado como erro na biblioteca ADB; corrigido, com regressões para fechamento remoto, dados pendentes e perda de transporte. A abertura de stream também protege contra notificações perdidas e limita a espera a 15 segundos.
- O emulador usa TCG, sem aceleração. A inicialização da tela debug excedeu 45 s durante a compilação concorrente; a repetição usou dexopt no pacote de teste e prazo de Activity de 180 s. Não usamos esses tempos como benchmark de celular.
- Assinatura igual às versões anteriores; APK apenas ARM64, 13 ELF alinhados a 16 KiB e sete hashes de runtime conferidos.
- O cancelamento de comandos Android já iniciados pode depender do processo remoto; o executor limita a espera e a saída. Fechar o chat não revoga a autorização Magisk do UID. Não há garantia de disponibilidade de um modelo off pelo provedor.

Para reproduzir a versão Android, use `OC_VERSION_CODE=5 OC_VERSION_NAME=0.5.0-device-tools` com o procedimento de `BUILD.md`. A chave privada da entrega não é distribuída; fontes recompiladas com outra assinatura não substituem diretamente esta instalação.
- A sonda do APK otimizado passou no UID normal 10128: executou wgcf, validou wireproxy sem root e autenticação 407, abriu as quatro páginas e salvou capturas reais. A conversão de ABI preservou os dois DEX e todos os recursos do APK de entrega.
