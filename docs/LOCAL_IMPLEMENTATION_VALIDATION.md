# Implementação e validação do OpenCode Local

Esta revisão usa a source anexada `9bfb444a033b0e8f2e55192b867757d8ddd5fdfc` (`perf/engine-memory`), preservada na branch dedicada `codex/local-harness-infinite-sync`. A main estava em `37a10e0`; portanto o PR também inclui as mudanças anteriores dessa linha, sem atribuí-las a esta revisão. O ZIP anexado e a ponta remota coincidiram no commit. O motor permanece OpenCode 2.5.1 `d98c6c183c72d0f9aa66108721b2a27c04936df2`, Bun 1.4.4. Não foi fornecido o log da sessão problemática; suas contagens não foram usadas como medições reproduzidas.

## Auditoria ponta a ponta

- Android nativo: `feature/session` e `feature/composer` enviam por `OpenCodeClient`/`LiveSessions`; `LocalEngineClient.start` prepara `LocalDeviceSettings.prepareInstructions`, configuração nativa e MCP autenticado, verifica hashes e inicia a engine Bionic.
- O contexto e o runner pertencem ao OpenCode oficial (`session/model-request.ts`, `session/runner/llm.ts`, `tool/runtime.ts`). `standalone/engine/port.ts` adapta âncoras únicas; drift interrompe o build. Não há uma segunda engine de agentes.
- Eventos de texto, ferramentas e erros chegam por SSE a `server/live/LiveTranscript.kt`; projeções e lotes existentes alimentam o transcript Compose. Não encontramos evidência de que todo texto intermediário fosse descartado. O teste novo intercala texto real e ferramenta, fragmentando os bytes UTF-8 do provedor; o texto aparece uma única vez no histórico.
- Contexto: compactação, inbox persistente, jobs e recuperação são nativos; `task_checks` conserva objetivo, requisitos, hashes e evidências, enquanto `patch-journal` protege mutações. Idioma e evidências agora também são exigidos explicitamente nas regras de compactação.
- Ferramentas: permissões herdadas, paginação, recuperação, revisão semântica/sintática e breaker por sessão já existem na source anexada. Os testes legados são repetidos sobre o motor novo. O breaker não é um detector universal de falta de progresso; ainda há limites na detecção de loops de operações bem-sucedidas.
- Android com pouca memória: a base já limita histórico/projeções, caches, tamanho de saídas, concorrência e heap JSC. A nova política de comunicação percorre no máximo 64 mensagens, sem guardar outro histórico. Nenhum modelo local, serviço de tradução ou processo adicional foi adicionado.

## Mudanças desta revisão

1. Perguntas conceituais recebem orientação para resposta direta. Inspeção de código não autoriza edição, mesmo em Build. Pedidos explícitos de idioma prevalecem, com preservação na compactação.
2. Sete chamadas sem texto visível acrescentam um lembrete à próxima requisição primária já necessária. Mensagens de raciocínio não contam como comunicação. Texto real e novo pedido do usuário reiniciam a contagem; subagentes não recebem esse lembrete. Não são fabricadas falas, progresso ou cadeia de pensamento.
3. QuotaExceeded não é repetido. Retry-After acima de 15 minutos pausa e conserva o prazo, sem encurtá-lo para 15 minutos. Hooks não podem reduzir a espera mínima de um rate limit. Falhas transitórias mantêm o backoff nativo.
4. O transcript conserva prazos de `provider.quota` e `provider.rate-limit`, com mensagem em português e original nos detalhes. A troca explícita de modelo já existe. Fallback automático entre provedores continua pendente da validação de custo, ferramentas, contexto e consentimento.
5. WARP reaproveita conta e perfil, aceita uma rota saudável com o mesmo IP, limita novo registro e invalida operações antigas. Falha de processo bloqueia o backend e fecha conexões, preservando a porta local que a engine usa; informa falha sem mudar a escolha para direto. Cota não aciona rotação nem prompt automático. Perfis e credenciais existentes não são apagados; a chave antiga de recuperação deixa de ser lida.
6. Actions executa os novos cenários e produz checksum e relatório de runtime junto ao APK. Não há publicação automática de release.

## Conectividade e sincronização

A [matriz funcional](infinite-sync/README.md) e seu JSON registram os commits, caminhos de origem, estados, adaptações e exclusões do Infinite até `v2.66.1`. A referência auditada é separada da referência histórica incorporada em `SOURCES.lock.json`. Os binários WARP não foram trocados: as tags verificadas continuam WGCF 2.3.1 e WireProxy 1.1.3; o build usa Go 1.26.4 e NDK 27.2.12479018. Licenças e hashes existentes permanecem.

| Modo | Estado Android e requisitos | Recursos/limitação |
| --- | --- | --- |
| WARP | Integrado, perfil privado e proxy autenticado | Um processo WireProxy ativo; dois por até 15 s durante reconexão. Sem VpnService/root. Teste real de túnel pendente. |
| Direto | Proxy vazio, WARP desligado | Engine usa rede do sistema operacional, incluindo VPN já configurada pelo usuário. Isso não prova que haja túnel. |
| Proxy HTTP/HTTPS | URL explícita com porta e credencial opcional no Keystore | TLS preservado; NO_PROXY cobre loopback. Aplicação exige reinício da engine. Proxy Android de sistema não é descoberto automaticamente. |
| SOCKS5 | Não integrado | Bun 1.4.4 retornou UnsupportedProxyProtocol em teste local; falta uma ponte autenticada, limitada e testada. Nenhum botão de suporte fictício. |
| Tor | Configuração manual via proxy HTTP de cliente autorizado, quando disponível | Orbot/VpnService pode atuar no sistema; não foi incorporado um daemon nem validada sua API nesta revisão. |
| Psiphon / Lantern | Aplicativos externos, sem controle programático integrado | Uso depende de instalação e consentimento explícito no cliente oficial. Sem duplicar motores no APK. |
| Mullvad / Windscribe | VPN externa do usuário | Sem capturar credenciais, trocar localizações ou encerrar serviços alheios. Validação física pendente. |
| URnetwork | Não integrado | Exige análise da API Android, licença, conta e consentimento. Nenhum cadastro silencioso. |
| Route64 | Ausente no inventário MODES do infinite-core auditado | Não ressuscitado. |
| Automático / cadeia de proxies | Pendente | Não existe fallback automático para direto no WARP explícito. Não expor seleção automática sem política e testes completos. |

Arquivos privados continuam em noBackupFilesDir/Keystore, com gravação por rename. Configurações antigas de proxy e WARP mantêm as mesmas chaves. O proxy só cobre o tráfego da engine que respeita HTTP_PROXY/HTTPS_PROXY; conexões locais e serviços Kotlin independentes seguem seus contratos próprios. Isso não é uma VPN de todo o aparelho.

## Evidências e reprodução

A base teve 44 testes Bun aprovados após instalar as dependências fixadas, oito testes Python e fixtures de checks, loop e compactação aprovadas. A primeira tentativa sem dependências teve 39 aprovações e uma falha de importação de TypeScript, resolvida pela preparação do motor. A rodada nova tem 47 testes Bun e oito testes Python aprovados. Os cenários novos de comunicação, quota, falha transitória e espera longa passaram com servidor local determinístico, sem API de IA externa. A fixture ampliada de compactação também verificou a entrega do requisito, idioma português e verificação pendente à requisição de retomada, com uma única observação do job.

```sh
OPENCODE_SOURCE=/caminho/engine bun test standalone/tests
python3 -m unittest discover -s standalone/tests -p 'test_benchmark*.py'
python3 standalone/tests/host-tools.py --native-dir /caminho/native communication
python3 standalone/tests/host-tools.py --native-dir /caminho/native provider_quota
python3 standalone/tests/host-tools.py --native-dir /caminho/native provider_transient
python3 standalone/tests/host-tools.py --native-dir /caminho/native provider_long_wait
python3 standalone/tests/compare-harness.py --baseline /caminho/base --candidate /caminho/nova --baseline-ref SHA_BASE --candidate-ref SHA_NOVA --output work/comparison/metrics.json
```

Os workflows `harness-checks.yml` e `standalone.yml` preparam as fontes fixadas, executam testes e compilam o APK ARM64. O segundo confere assinatura, alinhamento ZIP/ELF de 16 KiB e os sete hashes do runtime. Os resultados concretos e links serão registrados após a execução, sem inferir aprovação a partir do início do build. O job host-engine da base passou no Actions. A rodada JVM de base foi cancelada enquanto compilava os módulos restantes para liberar a validação da branch modificada; os XMLs preservados comprovaram 217 casos do composer, 280 do transcript (dois ignorados) e 389 do server (dois ignorados), sem falhas nesses módulos. Não se declara aprovação da suíte de base completa.

As 20 fixtures legadas e quatro novas passaram localmente no motor modificado. A comparação em Linux executou uma amostra por engine/cenário:

| Cenário | Requisições primárias base/nova | Tempo base/nova (s) | Pico PSS amostrado base/nova (KiB) |
| --- | --- | --- | --- |
| checks | 9 / 9 | 12,677 / 12,299 | 205836 / 204254 |
| loop | 5 / 5 | 12,471 / 10,971 | 200935 / 199510 |
| wait_compaction | 4 / 4 | 13,699 / 13,493 | 204822 / 199575 |

Os tempos incluem inicialização e esperas da fixture. Há apenas uma ou duas amostras PSS por cenário; essa variação não comprova ganho de memória ou latência. O teste de comunicação usa nove requisições primárias para oito leituras e a resposta final, sem inferência adicional para o lembrete. Tokens não foram informados pelo provedor simulado; nenhum total foi inventado.

O verificador `python3 scripts/translations.py pt-rBR` passou sem strings ausentes ou XML inválido (35 avisos heurísticos). O verificador de todos os idiomas falhou: a base tem 29150 traduções ausentes; a revisão tem 29205, com fallback ao inglês para os idiomas fora de português nas novas mensagens. Não houve chamada paga de tradução. Essa cobertura completa permanece pendente e não foi escondida como aprovação.

## Critérios ainda pendentes

- Instalação e teste no Moto G34/ARM64, PSS agregado UI+engine+túnel, suspensão, Wi-Fi/dados móveis, ANRs e estabilidade prolongada. PSS Linux não substitui essas medições.
- Modelo remoto real nos cenários A–N: as fixtures validam contratos, sem demonstrar competência, qualidade textual ou paridade com Claude Code/Codex.
- SOCKS5, Auto e cadeia de proxies, APIs de clientes externos e fallback automático de modelo/provedor.
- Revisão semântica das 1115 diferenças de contrato inventariadas do motor/SDK e paridade integral de funcionalidades não compatíveis diretamente com Android.
- Testes completos de falhas DNS/handshake/registro com processo nativo injetado, concorrência e cancelamento WARP em dispositivo. Os testes de relay e política não comprovam handshake real.
- Não há garantia determinística de idioma, ausência de edições indevidas ou conclusão correta de qualquer LLM apenas pela mudança de instruções. O protocolo e os limites são testados; a aderência do modelo precisa avaliação separada.
