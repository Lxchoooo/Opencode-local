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
