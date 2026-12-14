# Evolução do harness do OpenCode Local

A implementação parte de `37a10e0b4a610e4dac9cae148e7f5e3d96e120bb` de OpenCode Local e mantém o motor oficial OpenCode 2.5.1, fixado em `d98c6c183c72d0f9aa66108721b2a27c04936df2`. O Bun é empacotado para Android/Bionic. Linux foi usado para construir e executar as fixtures de integração. [OpenCode 2.5.1](https://github.com/anomalyco/opencode/tree/d98c6c183c72d0f9aa66108721b2a27c04936df2)

## Arquitetura

- O runner do OpenCode mantém o ciclo de inferência, a fila de sessões, as permissões, o registro de ferramentas e os jobs. A adaptação observa a saída real do Shell na etapa em que o runtime fecha o job, antes de entregar a notificação de retomada à sessão. A extensão continua verificando âncoras contra a revisão upstream fixada.
- `task_checks` impõe dependências e registra estados no armazenamento privado. O plano aceita até 32 etapas e rejeita ciclos, referências ausentes e comandos duplicados. Uma verificação em segundo plano passa somente com confirmação do Shell. Revisões por metadados tornam evidências desatualizadas quando uma mudança é detectada. Limites do escopo e estados sem evidência aparecem no resultado.
- O MCP local oferece `github_action_wait` e `apklint_wait`. As esperas ocupam, juntas, até duas chamadas. O monitor do GitHub consulta o ID confirmado com paginação, respeita o intervalo do serviço e mantém até três execuções ativas. Os IDs dos acompanhamentos são restaurados ao abrir o monitor após reiniciar o app. O APKLint espera por eventos de autorização e processamento. Uma espera pode encerrar sem introduzir uma nova transferência, e o processamento remoto retomável continua associado ao job existente.
- O seletor elimina a configuração separada Fast/Deep/Max. A preferência antiga migra para leve, padrão ou completo. Modelos com variantes reais continuam enviando apenas os valores do catálogo. A seleção vincula variantes conhecidas ao esforço operacional. Para modelos sem variantes, o mesmo menu por linha exibe escolhas marcadas como locais. O ajuste atual vale para o motor local em execução e é compartilhado pelas sessões locais. Ele altera a tolerância a repetições, o orçamento de inspeção para verificações e a validação adicional de JSON. Hashes de arquivo e guardas de conflito continuam ativos em todos os níveis.
- O bloqueio de falhas usa histórico por sessão, ferramenta e argumentos normalizados. Sucessos em outras operações preservam o histórico correspondente. A troca automática de rede em resposta à cota e o POST automático de retomada foram removidos. O WARP permanece sob controle manual.
- `code_intel` mantém o serviço de linguagem de JavaScript e TypeScript. Java, Kotlin, Python e Rust usam gramáticas Tree-sitter verificadas no build e carregadas sob demanda. A ferramenta distingue símbolos, imports e ocorrências sintáticas de referências semânticas resolvidas. Os resultados do parser incluem erros de sintaxe e escopo, com paginação e limites de arquivos e nós.
- Os agentes gerenciados aceitam modo principal, subagente ou ambos. `android-review` é um subagente de revisão somente leitura, executado em uma sessão filha pelo OpenCode. O agente principal pode usá-lo para avaliar alterações reais e evidências. O executor também aplica bloqueios e exigências de aprovação das sessões ancestrais. A seleção automática de tarefas que exigem revisão e o limite de ciclos de correção continuam sem supervisão específica.
- Os cartões distinguem espera, falha, interrupção, conclusão e estado desconhecido. O seletor usa 16 PNGs transparentes de 64 px por família de modelo ou provedor. As marcas alternativas para modelos sem logotipo específico usam desenhos próprios. As marcas dos provedores reaproveitam os vetores distribuídos pelo aplicativo.
- O serviço do motor consulta a saúde do endpoint local autenticado. Três falhas consecutivas permitem recuperar um processo vivo que deixou de responder. O histórico mantém até 24 eventos com tipos, códigos e contagens, sem preservar conteúdo bruto de stderr. Uma recuperação reinicia o processo e não reexecuta comandos ou solicitações externas.

## Referência do Codex

O estudo usou o commit `9596d6e4c133bab37753d10b1595fc7c8d772d38` do Codex. A implementação adotou o desenho de espera fora da inferência e de saída entregue pela sessão, o tratamento de estados intermediários distintos da conclusão, o vínculo entre a política do executor e o esforço nativo, e a revisão em contexto separado. O código Rust do Codex não foi incorporado. [Loop do turno](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/core/src/session/turn.rs) · [Observador de processos](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/core/src/unified_exec/async_watcher.rs) · [App Server](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/app-server/README.md) · [Esforço](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/core/src/session/reasoning_effort.rs)

O registro e a concorrência das ferramentas, a fila de entradas, a compactação com retenção seletiva, o rollout e a recuperação, os hooks, skills e o controle de agentes serviram para identificar os pontos de integração. O motor móvel continua com SSE e projeções existentes, com permissões do OpenCode e proteções do UID do Android. [Registro](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/core/src/tools/registry.rs) · [Concorrência](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/core/src/tools/parallel.rs) · [Compactação](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/core/src/compact.rs) · [Suspensão](https://github.com/openai/codex/blob/9596d6e4c133bab37753d10b1595fc7c8d772d38/codex-rs/core/src/session/turn_suspension.rs)

## Evidências

| Alvo | Resultado observado |
| --- | --- |
| Bun 1.4.4 | 9 testes passaram, incluindo dependências, invalidação, concorrência e atualização do esforço |
| Motor em Linux | 10 cenários com um provedor determinístico passaram, incluindo espera sem novas chamadas ao provedor, retorno do Shell, sessão filha de revisão, bloqueio de privilégio herdado, edição, patch com reversão e análise das quatro linguagens |
| JVM Android | App, servidor, seletor, transcrição e variações de esforço com feedback tátil passaram. Uma tentativa da suíte completa de sessão ficou presa em um teste do Robolectric |
| PTY nativo em Linux | 4 testes passaram, cobrindo terminal, código de saída, redimensionamento e sinais |
| Artefato do motor | Compilação ARM64 gerou ELF AArch64 para Android com `/system/bin/linker64`. Foram verificadas a arquitetura ELF e a vinculação ao carregador Bionic |
| GitHub público | API retornou execução concluída e job associado ao mesmo ID. A fixture JVM cobre recuperação de aviso e paginação de 26 jobs [Execução](https://github.com/openai/codex/actions/runs/49165087363) |
| Toolvito | Três APKs sintéticos assinados foram enviados ao serviço. O servidor processou os arquivos e os ZIPs verificados por tamanho e SHA-256 continham `Fixture.java` |
| OpenCode Zen | `deepseek-v4.1-flash-free` retornou HTTP 429 com `Retry-After: 9544`. A bateria foi interrompida. Nenhum modelo real foi aprovado nesta etapa |

Na prova do Toolvito, os tamanhos de entrada foram 8.647, 16.785.863 e 492.839.367 bytes. A maior transferência usou oito partes e o ZIP retornado tinha 482.206 bytes. O teste usou o protocolo público em Linux com APKs produzidos para esta tarefa. O teste JVM com respostas determinísticas cobre consentimento e entrega do resultado ao consumidor. A matriz local de preparação também alcançou 499 MiB sem iniciar upload. O limite de entrada do app permanece em 500 MiB. A página pública do serviço anuncia 500 MB por arquivo. [Toolvito](https://toolvito.com/developer-tools/android-and-apk/apk-decompiler/)

As leituras de PSS do processo Linux durante os cenários variaram conforme a ferramenta, de 132.533 kB a 252.390 kB entre os picos amostrados. Essa série não mede o consumo agregado do Android nem demonstra redução antes/depois. Os limites de paginação e concorrência são observáveis no código e nos testes determinísticos.

## Arquivos principais

| Área | Arquivos |
| --- | --- |
| Motor, verificação e ferramentas | `standalone/engine/checks.ts`, `analysis.ts`, `effort.ts`, `guard.ts`, `port.ts`, `syntax.ts` |
| Bundling e dependências | `standalone/engine/build.ts`, `standalone/SOURCES.lock.json`, `standalone/scripts/build-engine.sh`, `build-spake.sh`, `core/src/main/assets/licenses/standalone-syntax.txt` |
| Integrações Android | `LocalApkLint.kt`, `LocalDeviceBridge.kt`, `GithubRunReader.kt`, `LocalEngineClient.kt`, `LocalEngineService.kt` |
| Configuração, agentes e rede | `LocalDeviceSettings.kt`, `LocalAgentFiles.kt`, `LocalAgentsActivity.kt`, `LocalSettingsActivity.kt`, `LocalNetworkSettings.kt`, `LocalWarpManager.kt`, `InstallerWarpPolicy.kt`, remoção de `LocalQuotaWatcher.kt` |
| Interface | `feature/composer` para o seletor e PNGs, `feature/session` para o vínculo ao runtime local, `feature/transcript` para os cartões e monitor, `OpenCodeToolCall.kt` e `Models.kt` para estados e esforço |
| Automação | `.github/workflows/harness-checks.yml`, `standalone/tests/host-tools.py`, `checks.test.ts`, `guard.test.ts` e fixtures Kotlin dos módulos alterados |

## Lacunas de aceitação

A recuperação do Shell tem a durabilidade que o OpenCode e o daemon local oferecem. GitHub e Toolvito têm esperas delimitadas e recuperação própria. Falta um registro global com dependências entre integrações, pausa universal, notificações opcionais e retomada automática do mesmo turno após a morte do app. A execução das rotas depende de o Android manter ou reabrir o processo.

A verificação detecta mudanças por metadados dentro do escopo local. Ainda faltam transações duráveis multifarquivo, rollback geral de Shell e Git, detecção completa de mutações externas e desfazer de efeitos remotos. O tratamento atual do GitHub não cobre download de artefatos e logs paginados pelo monitor, nem deduz um ID ausente a partir do horário.

A análise de Java, Kotlin, Python e Rust é sintática. Faltam LSP, referência semântica entre módulos, diagnósticos do compilador, renomeação multifarquivo e indexação persistente nessas linguagens. JS/TS oferece a semântica parcial do conjunto explicitamente autorizado. Faltam isolamento de processos por agente, resolução de conflitos entre escritas de subagentes e verificação de concorrência em dispositivos reais.

A compactação, a seleção de contexto, o navegador, pesquisa web e MCP genérico conservam o comportamento atual, com as integrações locais descritas acima. Os textos do provedor permanecem preservados. Faltam tradução dedicada de resumos de raciocínio e validação por conversas longas. Não houve verificação do APK completo instalado em Android ARM64, PSS agregado do dispositivo, uso prolongado, consumo de bateria ou bateria de capacidades dos modelos reais.
