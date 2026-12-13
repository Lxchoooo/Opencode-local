# Motor local em validação

Esta revisão de desenvolvimento ainda não tem release. Mantém o OpenCode 2.5.1 e o aplicativo Android nativo. Para a arquitetura e as proteções anteriores, consulte [a prévia 0.8.0](AGENT_080.md).

## Inteligência de código

A ferramenta `code_intel` usa o serviço de linguagem TypeScript 6.0.3 por demanda no processo já existente. O build verifica o SHA-256 do compilador. Licença e avisos de terceiros estão em `app/src/main/assets/licenses/typescript`.

- Informe de 1 a 100 arquivos JS, TS, JSX ou TSX, com até 4 MiB no conjunto. Cada leitura passa pelo FileAccess. A primeira fonte define as posições de consulta.
- `symbols`, `map` e `diagnostics` listam símbolos, imports e diagnósticos. A página tem até 100 entradas. Passe o valor de `next` em `skip` para continuar.
- `definition` e `references` usam linha e coluna UTF-16 a partir de 1. A ferramenta enxerga apenas as fontes explicitamente autorizadas. Dependências ausentes, bibliotecas padrão e configurações de projeto não carregadas podem gerar diagnósticos incompletos.
- `rename_local` exige a revisão SHA-256, posição e novo identificador. O escopo é uma variável local ou um parâmetro de função dentro da primeira fonte. Conflitos de nome, avaliação dinâmica, referências externas, sintaxe inválida e propriedades abreviadas impedem a gravação. O caminho passa pela aprovação de edição, releitura e verificação após escrita. Arquivos com BOM ficam fora desta edição.
- Conjuntos pequenos reutilizam um único serviço por até 15 segundos sem atividade. Cada consulta relê as fontes e atualiza suas versões. Trocar o conjunto, renomear ou exceder 256 mil unidades de texto descarta o índice. O módulo do compilador pode continuar na memória do Bun.

## Evidência de execução

`task_checks` registra até 32 comandos em ordem de dependência. Os IDs devem ser únicos e cada dependência deve referenciar uma etapa anterior. Exemplo de entrada para um projeto que tenha os dois scripts indicados e um npm disponível no Shell:

```json
{"steps":[{"id":"unit","command":"npm test"},{"id":"integration","command":"npm run integration","after":["unit"]}]}
```

O agente executa os comandos pelo Shell normal, no diretório padrão e sem alterar a linha registrada. A consulta com `{}` mostra saídas, dependências e interrupções. A substituição do plano exige o identificador atual em `replace`. O diário privado em `XDG_STATE_HOME/oc-checks` armazena hashes dos comandos, identificadores e resultados. Use IDs sem segredos.

O motor recusa uma etapa dependente antes de seus pré-requisitos. Uma saída zero em primeiro plano confirma apenas aquele comando. Comandos em segundo plano precisam de uma nova verificação em primeiro plano. Uma reexecução invalida os dependentes. Write, Edit, Patch, renomeação e delegação observados pelo gancho invalidam as evidências da sessão. Mudanças externas ou realizadas por comandos arbitrários, ADB e MCP exigem revisão independente. Essa ferramenta ainda não supervisiona integralmente subagentes ou valida a cobertura dos testes.

## Acompanhamento de Actions

Expanda uma atividade com URL canônica e ID real e toque em **Acompanhar execução**. A leitura começa por ação do usuário. A cada 15 segundos, enquanto a atividade estiver aberta e o app em primeiro plano, são consultados o estado e os dez primeiros jobs. O cartão resume até oito e mantém o link para a execução completa. A consulta para na conclusão, erro, saída do componente ou por solicitação. O resultado original permanece no histórico.

A leitura usa a API REST fixa do GitHub e recusa redirecionamentos. Para projetos privados, a credencial Bearer do servidor MCP `github` nos endereços oficiais aceitos precisa ter acesso de leitura a Actions. Sem ela, a consulta usa acesso público. O aplicativo confere a identidade do repositório e da execução antes de apresentar o resultado. Um disparo sem ID não inicia acompanhamento.

## Descompilação e consentimento

O serviço continua sendo Toolvito, com autorização explícita em Transferências. O modelo pode passar `wait_stage` e `id` a `apklint_status` para aguardar uma mudança por até 15 segundos. A espera não bloqueia o envio nem altera o limite de execução do Shell. Recusa, interrupção e falha são erros MCP acompanhados do estado real. A retomada é bloqueada enquanto outra transferência estiver ativa ou aguardando autorização.

## Reproduzir a validação

Com as dependências do motor instaladas e OPENCODE_SOURCE apontando para o checkout fixado em standalone/scripts/build-engine.sh, execute:

```sh
bun test standalone/tests/*.test.ts
for scenario in intel checks edit loop patch rollback; do
  python3 standalone/tests/host-tools.py --native-dir "$HOST_NATIVE_DIR" "$scenario" || exit 1
done
```

HOST_NATIVE_DIR deve conter a compilação Linux de teste do motor. O provedor local em loopback reproduz chamadas predefinidas. Esses testes não avaliam a escolha de ferramentas por um modelo.

O teste opcional capturedGitHubExecution lê run.json e jobs.json de OC_CAPTURE_RUN, obtidos pelos endpoints da execução 49155011449 e de seus jobs. Não envie tokens ao teste.

LiveDecompileTest exige instalação Android de teste isolada, motor parado, privilégios de ADB e su desativados no chat e projeto ativo toolvito-test contendo apenas tiny.apk. O padrão verifica o hash da amostra de 8.617 bytes. Para reproduzir com outra amostra própria de Fixture.java, use standalone/tests/signed-fixture.sh e forneça o SHA-256 correspondente em fixtureSha256. O serviço externo e o modelo precisam estar disponíveis. Use os argumentos de instrumentação liveToolvito=true, liveProvider e liveModel. O teste abre a tela de consentimento, aguarda a decisão humana e verifica a chamada do agente, o retorno do status, a extração, o uso de Read e a explicação do método add. Sem a opção explícita, o teste é ignorado.

## Evidências e pendências

- Gradle compilou o aplicativo debug ARM64 e a suíte Android. O apksigner verificou a assinatura v2 e os hashes de sete bibliotecas no pacote conferiram com o manifesto.
- A validação JVM incluiu respostas reais armazenadas da execução 49155011449, concluída com sucesso no job publish. O teste não usou o token do telefone nem disparou workflow.
- Seis testes Bun e seis cenários com provedor programado passaram. As amostras de PSS coletadas no processo Linux não representam o consumo do aplicativo no Android.
- O teste direto anterior do Toolvito produziu Fixture.java e R.java. Não houve nova transferência nesta revisão. O Zen respondeu HTTP 429 para DeepSeek e Big Pickle. Não foi possível comprovar o fluxo completo via modelo, os envios grandes ou a meta de memória em ARM64.
- Continuam pendentes a validação visual em aparelho, supervisão abrangente de subagentes, edição semântica entre arquivos e em outras linguagens, cobertura completa dos modos de planejamento e revisão, tradução dos resumos visíveis e verificação de todos os modelos.

### Resultados desta revisão

| Verificação | Resultado |
|---|---|
| JVM local | 52 testes do aplicativo, 29 de transcrição e 13 de títulos. Nenhuma falha ou teste ignorado nesses grupos |
| Bun | 6 testes, 34 asserções |
| Motor Linux com provedor programado | 6 cenários, incluindo renomeação local, dependências, rejeição de repetição e reversão |
| Preparação local pelo MCP Android em teste JVM | APKs assinados de 8.647, 16.785.863, 104.866.247, 262.152.647, 419.439.047 e 523.248.071 bytes. Os seis chegaram à autorização e foram recusados sem envio |
| Instrumentação Android | Pacote de testes compilado. Nenhuma execução desta revisão em aparelho |
| Aplicativo | Compilação debug ARM64 verificada internamente. Sem publicação |

Para repetir a matriz grande, exporte OC_SIGNED_FIXTURE com o caminho absoluto de standalone/tests/signed-fixture.sh e use a opção --rerun no teste Gradle. A variável de ambiente não invalida automaticamente o cache de testes.
