# Estado da implementação

## Base auditada

- Base: [`354411b`](https://github.com/taldoshawn/Opencode-local/commit/354411b8a31b0571a2dad47222e871e8b091bd1e), em `codex/warp-network-recovery`. Contém 42 commits além da tag `v0.8.8-harness-preview` e seis além de `codex/local-harness-infinite-sync`. O `main` tem história divergente e não contém o mesmo trabalho.
- A release `v0.8.2-warp-preview` foi construída nesse commit apesar do número menor. [Job prévio](https://github.com/taldoshawn/Opencode-local/actions/runs/50069350350/job/154360451166): ARM64, pacote `ai.opencode.standalone.recovery`, versão interna 12; SHA-256 do APK publicado `abf4502ae1e34c3589914af3a7fe538ccfce1b6461f39972bb7b3d3f2d383186`.
- As variantes `.recovery`, `.harness` e APKs de assinatura apenas de teste são linhas distintas. Sem confirmação do APK instalado e seu certificado, não há promessa de upgrade. Não desinstalar para tentar corrigir incompatibilidade.
- O maior risco legado de integração de rede é associar eventos de cota/429 à recuperação WARP. O desenho futuro separa falha de transporte de limitação do provedor; esta etapa não certifica conformidade do legado.
- `codex/next-generation` tem verificação de harness e build ARM64 de revisão acionados por push, sem release automática. A proteção do workflow manual de distribuição existe na branch de desenvolvimento; nenhum workflow de publicação foi disparado.

## Fora desta etapa

Substituição do motor, integração Rust/JNI do Codex, migração de sessões, redesign completo, novo registro de provedores, pesquisa independente, benchmarks físicos e release final continuam pendentes. A implementação deve avançar em fatias verificadas, sem confundir protótipo ou compilação com entrega no aparelho.

## Primeiras fatias funcionais

- Harness: histórico opcional em `task_checks {history: true}`, versionado, persistido, com os 24 eventos reais mais recentes; correlaciona começo, final, invalidação e interrupção. Não muda aprovação, replay nem conclusão do `/goal`. O transcript mostra esse histórico; a linha do tempo completa do mockup ainda não foi implementada.
- Navegador: metadados de URL entregues à IA são limitados à origem; mensagens de erro seguem uma lista de mensagens seguras. Histórico e navegação do usuário permanecem. Conteúdo solicitado em DOM/JavaScript/captura continua não confiável e pode conter dados sensíveis; a marcação não constitui proteção geral contra injeção.
- Seletor: exibe contexto, saída e capacidades rotulados como catálogos quando presentes. Não promete que o catálogo verificou o modelo ao vivo; as variantes de raciocínio mantêm a lógica anterior. Os marks de modelos da base não foram substituídos.
- Design: [Grafite/Papel](docs/next-generation/DESIGN.md) é uma proposta gerada, não uma captura. O WebP é documentação e não integra o APK.

## Histórico nativo de verificações

O resultado real de `task_checks` agora traz o snapshot no metadado `verificationHistory`. A carga padrão enviada ao provedor fica igual; não há nova chamada para abrir o painel. O histórico aparece sob a atividade de verificações no transcript (até 24 transições, com rótulos e horários localizados, ordenadas da mais recente), não como monitor ao vivo. A interface descarta metadados fora do formato e mantém o resumo de conversas ou motores antigos. Os eventos são evidências, não uma declaração de que a tarefa terminou. O painel não substitui o redesign de chat nem o centro de tarefas.


## Proteção de publicação ARM64

Veja [distribuição e migração](docs/next-generation/RELEASE_AND_MIGRATION.md): o workflow de release manual exige chave persistente e confere certificado, pacote e versões; a publicação exige opção explícita e recibos monotônicos. Não iniciamos publicação nem teste físico nesta etapa.

## Próxima etapa: recuperação, busca, seletor e armazenamento

- Harness: foram gravadas somente falhas já observadas e seus fingerprints no armazenamento privado do motor gerenciado, por até 60 segundos e com até 512 registros. O controle pode sobreviver a reinício, sem reexecutar operações interrompidas. Uma escrita verificada ou sucesso continua liberando a próxima tentativa quando apropriado. Falha do SQLite mantém a proteção em memória. Sem mudança no banco de sessões ou código do Codex incorporado.
- Contexto: a ferramenta existente de busca no código reconhece termos com acentos e partes de identificadores, localiza resultados em linhas extensas, retorna coluna UTF-16 e mantém o trecho do acerto dentro do orçamento JSON. Os cursores antigos precisam reiniciar a paginação; os IDs de revisão dos arquivos não mudaram. Não é busca semântica, compactação nova ou aumento real da janela do modelo.
- Seletor: filtros de favoritos, entrada de imagens e uso de ferramentas; a busca por teclado usa a mesma lista e preserva variantes. Os filtros usam apenas dados declarados no catálogo. Não é um catálogo de marcas novo nem redesign integral.
- Navegador: informações de diagnóstico que chegam ao modelo têm padrões reconhecíveis de credenciais mascarados; permissões de mídia e envio de arquivos precisam corresponder ao pedido e à origem principal em uso. Resultados atrasados do seletor Android não são aplicados a outro pedido; a WebView não informa a origem do iframe que solicita o seletor. Não é uma proteção geral contra injeção: capturas, texto livre, formatos não reconhecidos e saídas de JavaScript exigem atenção.
- Workspaces: o importador SAF usado em Configurações/Ferramentas só expõe a pasta após copiar e validar integralmente. As operações não escrevem nem persistem privilégios adicionais na pasta original. A próxima importação remove estágios abandonados sob bloqueio de importação. Cancelamento é cooperativo entre chamadas do provedor, não interrompe necessariamente uma leitura bloqueada. Não é sincronização da cópia com a pasta externa.
- Android: há coleta da primeira exibição e do PSS inicial na variante isolada de benchmark. O Moto G34 não foi medido nesta etapa; FPS, bateria, upgrade e restauração não foram validados.

## Interface existente e APK de teste

A orientação atual é manter a interface que já está no OpenCode Local. Os layouts dos mockups e a proposta experimental de agrupamento visual não entram neste candidato. O trabalho restante prioriza motor, navegador, ferramentas, arquivos e testes na interface existente.

O build de revisão na branch de desenvolvimento passa a usar a variante ARM64 `.benchmark`, identificada como “OpenCode Local (Teste)” em português, com dados privados separados. A assinatura de CI é descartável; não é atualização da instalação diária nem de um APK de teste anterior. Abra pelo ícone de teste e use uma pasta descartável. Não atribua a essa cópia preferência para abrir links do OpenCode e não use a pasta ou credenciais do app diário para a primeira verificação. Sem release nova ou mudança no main.

## Primeiro módulo do núcleo Rust

O checkpoint Rust independente já existe em [standalone/rust-harness](standalone/rust-harness). Nove testes no Linux passaram, incluindo matar um subprocesso depois da gravação da intenção, impedir reexecução e exigir conciliação; o tipo ARM64 Android passou em `cargo check`. O APK ainda usa TypeScript/Bun, a interface fica como está, e nenhum fluxo WARP foi alterado. Cargo check não gera um executável Android nem mede RAM.

## Prévia ARM64 com checkpoint Rust experimental

A prévia isolada [`2c91e7c`](https://github.com/taldoshawn/Opencode-local/commit/2c91e7c204c9613ce37ea6f90c4617823748c743) corrige a quebra de linha de Contexto/Saída, agrupa comandos Shell bem-sucedidos em blocos expansíveis sem esconder falhas nem aprovações, e limita a transferência de sessão por JSON a 8 MiB. O adaptador opt-in executou sua verificação de checkpoint dentro do app no emulador Android 15 x86_64. O APK de teste próprio ARM64 foi construído e verificado em CI, sem teste físico. O motor padrão não foi substituído; continuam pendentes a migração do banco e sessões e as medições de desempenho no Moto G34. Consulte [resultados](TEST_RESULTS.md#prévia-rust-com-teste-dentro-do-app--2c91e7c).

## Candidato seguinte: migração em lote e paridade do núcleo Rust

- A migração manual copia até 32 JSONs de sessões escolhidos pelo seletor do Android, com limite de 8 MiB por arquivo. Não lê o banco do outro app, não sobrescreve duplicatas e para se a confirmação de uma importação ficar incerta.
- Em Rust, a proteção contra repetição de falhas agora tem um núcleo em memória com o mesmo roteiro determinístico executado pelo TypeScript. O journal libera a trava explicitamente sem relaxar exclusão mútua. A escolha do backend padrão, persistência de sessões e protocolo Android REST/SSE não mudaram.
- O seletor não troca de modelo ao confirmar pesquisa vazia ou só com pontuação. A variante de benchmark abre o seletor real com catálogo sintético para medir PSS e tempos de frame sem rede.
- A prévia Rust ARM64 tem pacote distinto por execução para coexistir com prévias que usam chave descartável. API 35 é a validação padrão; API 37 é opcional. Instalação, testes de campo e medições físicas no Moto G34 não foram feitos neste candidato.

Antes de tornar Rust o padrão, o mesmo cliente Android precisa passar com os dois backends: inicialização autenticada em loopback, provider fixture local, admissão única de prompts, streaming e reconexão, aprovações, cancelamento, isolamento e recuperação sem repetir ações. Um checkpoint válido não substitui esses testes.
