# Estado da implementação

## Base auditada

- Base: [`354411b`](https://github.com/taldoshawn/Opencode-local/commit/354411b8a31b0571a2dad47222e871e8b091bd1e), em `codex/warp-network-recovery`. Contém 42 commits além da tag `v0.8.8-harness-preview` e seis além de `codex/local-harness-infinite-sync`. O `main` tem história divergente e não contém o mesmo trabalho.
- A release `v0.8.2-warp-preview` foi construída nesse commit apesar do número menor. [Job prévio](https://github.com/taldoshawn/Opencode-local/actions/runs/50069350350/job/154360451166): ARM64, pacote `ai.opencode.standalone.recovery`, versão interna 12; SHA-256 do APK publicado `abf4502ae1e34c3589914af3a7fe538ccfce1b6461f39972bb7b3d3f2d383186`.
- As variantes `.recovery`, `.harness` e APKs de assinatura apenas de teste são linhas distintas. Sem confirmação do APK instalado e seu certificado, não há promessa de upgrade. Não desinstalar para tentar corrigir incompatibilidade.
- O maior risco legado de integração de rede é associar eventos de cota/429 à recuperação WARP. O desenho futuro separa falha de transporte de limitação do provedor; esta etapa não certifica conformidade do legado.
- `codex/next-generation` tem verificação de harness e build ARM64 de revisão acionados por push, sem release automática. Os workflows de distribuição não foram modificados.

## Fora desta etapa

Substituição do motor, integração Rust/JNI do Codex, migração de sessões, redesign completo, novo registro de provedores, pesquisa independente, benchmarks físicos e release final continuam pendentes. A implementação deve avançar em fatias verificadas, sem confundir protótipo ou compilação com entrega no aparelho.

## Primeiras fatias funcionais

- Harness: histórico opcional em `task_checks {history: true}`, versionado, persistido, com os 24 eventos reais mais recentes; correlaciona começo, final, invalidação e interrupção. Não muda aprovação, replay nem conclusão do `/goal`. A linha do tempo visual do mockup ainda não está conectada a esse histórico.
- Navegador: metadados de URL entregues à IA são limitados à origem; mensagens de erro seguem uma lista de mensagens seguras. Histórico e navegação do usuário permanecem. Conteúdo solicitado em DOM/JavaScript/captura continua não confiável e pode conter dados sensíveis; a marcação não constitui proteção geral contra injeção.
- Seletor: exibe contexto, saída e capacidades rotulados como catálogos quando presentes. Não promete que o catálogo verificou o modelo ao vivo; as variantes de raciocínio mantêm a lógica anterior. Os marks de modelos da base não foram substituídos.
- Design: [Grafite/Papel](docs/next-generation/DESIGN.md) é uma proposta gerada, não uma captura. O WebP é documentação e não integra o APK.

## Histórico nativo de verificações

O resultado real de `task_checks` agora traz o snapshot no metadado `verificationHistory`. A carga padrão enviada ao provedor fica igual; não há nova chamada para abrir o painel. O histórico aparece sob a atividade de verificações no transcript (até 24 transições, com rótulos e horários localizados, ordenadas da mais recente), não como monitor ao vivo. A interface descarta metadados fora do formato e mantém o resumo de conversas ou motores antigos. Os eventos são evidências, não uma declaração de que a tarefa terminou. O painel não substitui o redesign de chat nem o centro de tarefas.


## Proteção de publicação ARM64

Veja [distribuição e migração](docs/next-generation/RELEASE_AND_MIGRATION.md): o workflow de release manual exige chave persistente e confere certificado, pacote e versões; a publicação exige opção explícita e recibos monotônicos. Não iniciamos publicação nem teste físico nesta etapa.
