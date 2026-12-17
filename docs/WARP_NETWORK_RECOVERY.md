# Recuperação WARP e HTTP 429

Base: branch `codex/warp-network-recovery` sobre `4ceb7c8d8c5077092af14fdaeb1f464911f1ec58`. Referência de comportamento: opencode-infinite `v2.66.1`, commit `72a64d31f094a60e2a35cc4c3bf2c1cb19df26f4`. Implementação Android independente; nenhum código GPL do Infinite foi incorporado ao APK.

## Comportamento atual

- **`LocalQuotaWatcher`** observa somente eventos estruturados do SSE `/api/event`: `session.step.started`, `session.step.failed`, `session.execution.failed`, `session.error` (aceita `data` ou `properties`) e `session.retry.scheduled`. Nunca lê texto de chat/ferramenta nem reenvia requisição de inferência que falhou.
- **Classificação** (`InstallerWarpPolicy.classify`): `Quota` (`provider.free-limit`, limites de uso gratuito/cota), `RateLimit` (HTTP 429, rate limit, too many requests), `Ignore` (contexto, compactação, modelo inválido, filtro de conteúdo) e `Other`. `Quota` e `RateLimit` são recuperáveis; `Ignore` e `Other` não. A recuperação exige provedor `opencode` e modelo DeepSeek gratuito; provedor pago ou não gratuito nunca gira a rota.
- **Janela e espera**: eventos com `created` mais antigo que `LIMIT_FRESH_MS` (60 s) ou anterior à última retomada da sessão são ignorados. Eventos `session.retry.scheduled` respeitam cooldown de 3 s (`COOLDOWN_MS`). Falhas de execução aguardam `max(retryAfterMs, 20 s desde o último flip)` antes de agir. Eventos com o mesmo `id` são processados uma vez (conjunto limitado a 256); o canal de falhas tem 32 posições com descarte dos mais antigos; reconexão SSE usa backoff de 1 s a 30 s.
- **Probe da nova rota** (alinhado a `engine/probe.rs`): depois de rotacionar, o watcher cria uma sessão descartável (`title="IP probe"`, modelo `opencode/deepseek-v4.1-flash-free`), envia `Reply with exactly the word: pong`, consulta `/api/session/{id}/message` até 80 vezes a cada 500 ms, procura `pong`/limite/transporte/erro, repete uma vez após 700 ms se houver erro de transporte, aguarda 800 ms, exclui a sessão até três vezes (aceita 2xx ou 404) e registra o ID em `probe_done` por 5 minutos junto ao conjunto `probing`. Eventos da própria sessão de sonda são bloqueados.
- **Retomada**: somente após o probe retornar `ok` o chat afetado é novamente verificado (`idle`/`busy` inalterados) e recebe `Continue.` com ID determinístico (`msg_warp_` + 16 bytes SHA-256 do ID do evento) e metadados `standalone-warp-recovery`. Resposta incerta não gera segunda postagem automática. Em `session.retry.scheduled` a rota é girada e sondada sem postar `Continue.` — a retentativa pendente do motor flui pela nova rota.
- **Falha de rotação ou probe**: relata `recoveryFailed`, mantém o chat pendente e repete após `LIMIT_RETRY_MS` (3 min), até `LIMIT_RETRIES` (3) tentativas, sempre revalidando o mesmo turno falho e a permissão. O orçamento automático permite até 5 rotações em 30 minutos (`auto-attempts`).
- **`LocalWarpManager`**: rotaciona exigindo IP público diferente do atual e fora de `used64` (IPs queimados por cota nas últimas 24 h, até 256 entradas). Em rotação por cota, o IP antigo é gravado em `used64`. Usa os 12 endpoints da v2.66.1 (`WARP_ENDPOINTS`), até 8 tentativas de endpoint por conexão (3 verificações de trace por endpoint), `MTU = 1280` e `PersistentKeepalive = 15` em todo perfil aplicado ao wireproxy. Mantém porta estável do `WarpSwitchboard`, aposenta a rota antiga em 15 s, invalida operações antigas por geração, cancela tudo em `stop()` e mantém o monitor de saúde (120 s; backoff 5 s → 300 s; duas falhas para processo vivo).
- **RAM e threads**: o trace de saúde/rotação reutiliza um único `OkHttpClient` compartilhado (sem criar cliente/executor por sondagem), com `Dispatcher` limitado a 2 requisições e 1 por host; pool limpo a cada troca de porta. O watcher usa um único cliente OkHttp e para thread pool/pool de conexões em `stop()`. Subprocessos Go continuam com `GOMAXPROCS=2`, `GOMEMLIMIT=48MiB` e `GOGC=75`.
- **Motor e UI**: `LocalEngineClient` inicia o watcher ao subir o motor quando WARP está ativo e o encerra em `stop()`. A página WARP ganhou o interruptor `local_warp_auto` (chave `standalone-warp-auto-v1`, padrão ligado); o botão manual rotaciona o IP e testa a rota. Textos EN e pt-BR atualizados.
- **Fora do escopo**: o fluxo desktop de caça a IPs/proxies externos e `egress-identity` não foi portado; com um único perfil WARP, a rotação alterna endpoints/perfil e para em limite/falha com retry de 3 min.

## Arquivos alterados

| Arquivo | Alteração |
| --- | --- |
| `app/src/main/kotlin/ai/opencode/app/local/InstallerWarpPolicy.kt` | Classificação Quota/RateLimit/Ignore/Other, constantes da v2.66.1, 12 endpoints, MTU/keepalive, ID de mensagem determinístico e ID de sessão de sonda. |
| `app/src/main/kotlin/ai/opencode/app/local/LocalWarpManager.kt` | `QuotaWarpRecovery`, rotação com IP diferente e `used64`, orçamento 5/30 min, monitor de saúde, cliente OkHttp compartilhado. |
| `app/src/main/kotlin/ai/opencode/app/local/LocalQuotaWatcher.kt` | Observador SSE, classificação, probe descartável, bloqueio de sonda, retomada determinística e retries de 3 min. |
| `app/src/main/kotlin/ai/opencode/app/local/LocalEngineClient.kt` | Ciclo de vida do watcher junto ao motor. |
| `app/src/main/kotlin/ai/opencode/app/local/LocalNetworkSettings.kt` | Preferência `warpAuto` (`standalone-warp-auto-v1`). |
| `app/src/main/kotlin/ai/opencode/app/local/LocalSettingsActivity.kt` | Interruptor de recuperação automática na página WARP. |
| `app/src/main/res/values/strings_local_warp.xml` e `values-pt-rBR/strings_local_warp.xml` | Textos do toggle, recuperação por cota/429, probe e rotação. |
| `app/src/test/kotlin/ai/opencode/app/local/InstallerWarpTests.kt` | Testes de classificação, decisão, endpoints/MTU, IDs, switchboard e fixtures MockWebServer do watcher. |
| `docs/WARP_INSTALADOR.md`, `docs/infinite-sync/README.md`, `docs/parity/app.md` | Comportamento atual e matriz de alinhamento 2.66.1. |

## Testes e limites

- Fixtures JVM (MockWebServer): cota gratuita com eventos duplicados, HTTP 429 genérico, `provider.free-limit` sem status, `session.error` via `properties`, provedor pago, erro de contexto, novo turno do usuário, orçamento esgotado, retomada incerta, probe com limite e `session.retry.scheduled`.
- Validação de compilação, testes JVM e lint ocorre no GitHub Actions; resultados e links ficam registrados no PR e no resumo da entrega. Testes com WireProxy real, handshake WARP, alternância Wi-Fi/dados, Doze e PSS/bateria no aparelho continuam exigindo validação física.
- `Retry-After` continua aceito até 300 s pela política existente de rede; prazos maiores são devolvidos ao chamador sem repetição antecipada. O watcher respeita `retryAfterMs` do erro estruturado antes de rotacionar.

## Histórico preservado

A source original `9bfb444` tinha `LocalQuotaWatcher`, `QuotaWarpRecovery`, `warpAuto`, rotação por cota, histórico de IPv6 usadas e reenvio de sessão. A revisão `6bb8ad0` retirou esse acoplamento; a porta 0.4 preservou importação, perfil privado, conta salva, relay estável e monitor de saúde. A revisão atual reintroduz a recuperação automática alinhada à v2.66.1, sem apagar perfis ou histórico existentes.

Validações anteriores desta branch: workflow `49954273533` concluído com sucesso sobre `4ceb7c8`; APK debug ARM64 de 204559527 bytes, SHA-256 `3ddc285353d5167d49ef6b81bc94d85486e20d7e66ad11045ecdfbaaea8e5e1c`. A suíte JVM anterior registrou 2588 aprovados, 4 ignorados e 0 falhas no run `49948443770`. O bloqueio de cobrança do GitHub ocorrido em `49951509996` foi superado pela recompilação posterior; nenhuma configuração de cobrança foi alterada.
