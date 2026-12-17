# Recuperação WARP e HTTP 429

Base preservada: 7d279131783fbd50ef950ec672503918fa66caa2. main remota: 37a10e0. A branch desta revisão parte da implementação anterior completa, sem substituir as melhorias do harness.

## Histórico e referência

A source original 9bfb444 tinha LocalQuotaWatcher, QuotaWarpRecovery, configuração warpAuto, rotação por cota, lista de redes IPv6 usadas e reenvio de sessão. A revisão 6bb8ad0 retirou esse acoplamento, a exigência de IP diferente e registros repetidos. Permaneceram importação, perfil privado, conta salva, conexão manual, proxy autenticado e escolha explícita de rede. 32206c4 preservou a porta do relay durante a indisponibilidade. Nenhum perfil ou histórico foi apagado.

Infinite original auditado: c01508dc (v2.63.1); versão mais recente conferida por fetch: 72a64d31f094a60e2a35cc4c3bf2c1cb19df26f4, v2.66.1. Em crates/infinite-core/src/watch.rs, start_background_watch instala SSE e watchdog de 15 s, com duas falhas para recuperação. engine/warp.rs gerencia perfis e caminhos distintos de registro/reconexão. Esta revisão implementa comportamento Android independente; não copia o daemon desktop nem o observador de cotas.

## Alterações

- LocalWarpManager: monitor único por geração, sinal imediato de morte do processo e verificação de saúde espaçada em 120 s. Processo vivo exige duas falhas; após a primeira a confirmação ocorre após 5 s. Reconexão reutiliza o perfil e os endpoints existentes, aceitando o mesmo IP. Sem perfil a recuperação automática termina, sem cadastro silencioso.
- Backoff de falha: 5, 10, 20, 40, 80, 160, até 300 segundos. Só uma conexão é preparada por vez sob mutex. stop/disable cancela o monitor; a geração invalida operações antigas. Falha na reconexão manual mantém o monitor quando a porta já existe.
- Relay/engine: mantém porta e autenticação. Não reinicia engine, não gera prompt, não modifica contexto, arquivos de sessão, histórico, tarefas ou configurações. A recuperação de stream e requisições continua a cargo das políticas existentes, sem duplicar ações de ferramenta.
- RetryPolicy.send: aceita Retry-After até 300 s, dentro da janela existente de cinco minutos. Leituras de janela curta continuam limitadas; prazos maiores são devolvidos ao chamador sem repetição antecipada. A engine já trata falhas transitórias com backoff e preserva pausas longas e quotas. Nenhuma resposta 429 aciona WARP.
- Logs via AppLog.network em português, somente eventos, contadores e espera; sem endereços, credenciais ou conteúdo de sessão.

## Recursos e dados

Não adiciona processo residente nem biblioteca. Mantém GOMEMLIMIT=48MiB, GOMAXPROCS=2, um WireProxy estável e sobreposição de até 15 s na troca. Não instala wake lock, alarme ou foreground service adicional. Com rede saudável faz até uma sondagem a cada dois minutos enquanto WARP está ativo, em vez dos 15 s do watchdog desktop. Isso é uma escolha de orçamento, não uma medição comprovada de economia. Mutex e geração protegem cancelamento e desativação. Perfis e contas usam os mesmos caminhos privados e gravação atômica. Não há migração destrutiva.

## Testes e limites

Novos testes: progressão/limite do backoff; HTTP 429 com Retry-After de 180 s e sucesso na segunda tentativa, usando relógio controlado. Regressões existentes cobrem relay fechado sem backend, troca preservando sockets antigos, autenticação/perfis, pausa de quota, Retry-After longo, falha transitória, compactação e retomada persistente.

Os workflows desta branch executam suíte JVM/lint, engine e build ARM64. Resultados e links finais constarão no PR após conclusão real. Testes do controlador com processos WireProxy reais, handshake WARP, alternância Wi-Fi/dados, Doze e PSS/bateria no aparelho ainda exigem validação física. A porta estável evita reconfigurar a engine, mas não garante que todo provedor retomará uma resposta interrompida. Nenhuma função de rotação por cota foi restaurada e nenhuma outra funcionalidade foi removida nesta revisão.

## Arquivos modificados

| Arquivo | Alteração |
| --- | --- |
| app/src/main/kotlin/ai/opencode/app/local/LocalWarpManager.kt | Monitor, sinal de morte do processo, recuperação, cancelamento, logs e retorno ao estado conectado quando a rota existente se recupera. |
| app/src/main/kotlin/ai/opencode/app/local/InstallerWarpPolicy.kt | Backoff limitado de recuperação. |
| app/src/test/kotlin/ai/opencode/app/local/InstallerWarpTests.kt | Teste da progressão e limite da espera. |
| server/src/main/kotlin/ai/opencode/server/retry/NetworkRetry.kt | Retry-After de até cinco minutos para envio idempotente. |
| server/src/test/kotlin/ai/opencode/server/retry/NetworkRetryTests.kt | Teste 429 com espera de 180 segundos em relógio controlado. |
| docs/WARP_NETWORK_RECOVERY.md | Auditoria, diferenças, resultados e limitações. |

## Resultados observados e bloqueio do Actions

Runtime principal: 9d906a53239cfd6a57caac610bc315d412f5f26c. Correção posterior de estado: 3ca80f79b40c38fe0e6aa84aaf1227a539b93599. A correção posterior tem seis linhas para mostrar Connected quando uma rota existente se recupera, protegida pela geração e identidade do slot. Na tentativa inicial não foi compilada/testada pelo runner; a compilação posterior está registrada abaixo.

- [Engine 49948443770](https://github.com/taldoshawn/Opencode-local/actions/runs/49948443770): job host-engine aprovado; 49 Bun, oito Python, quatro PTY e 26 fixtures de integração. O workflow completo foi cancelado para priorizar a correção posterior, não foi aprovado integralmente.
- O job Android já tinha terminado os testes antes do cancelamento. [XMLs preservados](https://github.com/taldoshawn/Opencode-local/actions/runs/49948443770/artifacts/17069183091) foram baixados e conferidos: 2592 casos, 2588 aprovados, quatro ignorados, zero falhas/erros. App 255, composer 217, drawer 553, session 896, transcript 280 (dois ignorados), server 391 (dois ignorados). Os dois novos testes constam nos XMLs, aprovados. O lint não foi concluído; não se declara sua aprovação.
- [Build 49948447918](https://github.com/taldoshawn/Opencode-local/actions/runs/49948447918): aprovado sobre 9d906a5; [APK ARM64 de teste](https://github.com/taldoshawn/Opencode-local/actions/runs/49948447918/artifacts/17068394035). APK 204558495 bytes, SHA-256 a483ca34229b051c7da03bb19937b867b2162017d8d1d312dfe23d21f5ebaa37. ZIP SHA-256 8ed755eff32850148555e5bde44d1e45d3907bdc0f60998470eac44d062d26e6. Assinatura v2, alinhamento de 16 KiB, 14 ELF ARM64 e sete hashes validados no runner; ZIP/APK/runtime conferidos novamente após download. Marcador do monitor confirmado nos DEX.
- [Novo build 49951509996](https://github.com/taldoshawn/Opencode-local/actions/runs/49951509996), sobre 3ca80f7: rejeitado antes de executar qualquer step. A anotação do GitHub diz: “The job was not started because recent account payments have failed or your spending limit needs to be increased. Please check the 'Billing & plans' section in your settings”. Não foi uma falha de compilação. A validação 49951516024, ainda pendente, foi cancelada após esse bloqueio, sem execução. Não há runs desta revisão deixadas na fila.

O APK disponível corresponde a 9d906a5, não inclui a correção posterior de estado 3ca80f7. É debug, pacote ai.opencode.standalone.recovery, com chave temporária do runner; não é uma atualização assinada para instalações com outra chave. Não foi instalado/desinstalado nenhum aplicativo do usuário. Não há SDK Android nem compilador Kotlin configurados neste executor para substituir a validação bloqueada. Naquela tentativa, a compilação e o lint ficaram bloqueados pelo Billing & plans do GitHub; veja a atualização posterior abaixo. Não se declara esta revisão integralmente validada ou paridade total com Infinite.


## Recompilação posterior aprovada

A pedido do usuário, o [workflow 49954273533](https://github.com/taldoshawn/Opencode-local/actions/runs/49954273533) foi disparado novamente e terminou com sucesso sobre 4ceb7c8d8c5077092af14fdaeb1f464911f1ec58. Nenhum código de execução foi alterado nesse disparo. Esse APK inclui a correção de estado 3ca80f7 que faltava no artefato anterior.

[APK debug ARM64 atualizado](https://github.com/taldoshawn/Opencode-local/actions/runs/49954273533/artifacts/17071114430): 204559527 bytes; SHA-256 3ddc285353d5167d49ef6b81bc94d85486e20d7e66ad11045ecdfbaaea8e5e1c. ZIP SHA-256 1a956fd2ad6b87980cf1aa62eed0e282e67c8f2279364e21cf7b6b4ac3b2d4c5. Assinatura v2, alinhamento de 16 KiB, 14 ELF ARM64 e sete hashes aprovados no runner. ZIP/APK/runtime conferidos novamente após download; a mensagem da correção de estado foi encontrada nos DEX.

Esta nova execução compilou e verificou o APK; não executou novamente a suíte JVM nem o lint. Os resultados de testes anteriores e as limitações físicas permanecem descritos acima. O bloqueio anterior de compilação não impediu esta nova execução; não foi feita alteração nas configurações de cobrança da conta.
