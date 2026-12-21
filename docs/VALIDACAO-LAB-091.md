# OpenCode Local 0.9.1 Lab

**Resultado de 20/12/2026 · Candidato de desenvolvimento, com motor ARM64 compilado e sem APK instalável.** A versão entregue amplia o escopo da verificação e cria limites para componentes que consomem memória. A adequação a aparelhos de 2–3 GB ainda precisa de prova física. A tarefa com o modelo real falhou. Não há base para declarar equivalência ao Codex ou Claude Code.

## O que mudou

| Módulo | Comportamento e limite |
|---|---|
| Motor e verificação | `task_checks` mantém comandos, dependências e evidências. Se uma entrada mudar, invalida as etapas afetadas. Se faltar o produto esperado, um comando bem-sucedido continua com entrega reprovada. `autoContinue` solicita até dois lembretes no plano para trabalho autônomo. Os lembretes preservam as permissões normais. |
| Projetos grandes | Revisão de metadados em blocos de 128 entradas, até 65.536 no Fast e Deep e 131.072 no Max, com limite de profundidade. Percurso síncrono, sem cursor persistente. Mudança de ordem pode invalidar conservadoramente. Para entradas explícitas, SHA-256 com limite conjunto de 16 MiB por revisão. |
| Memória Android | `MemoryBudget.kt` usa RAM total, folga acima do limiar do sistema, economia, temperatura e amostras comparáveis de PSS. Reduz o perfil imediatamente e espera 30 s de folga observada antes de subir um nível. Integra o motor, prévias de comandos, cache de imagens e descarte do navegador. Sem limite garantido para a soma dos processos. |
| Edição e recuperação | O diário de patches recusa operações acima do limite de recuperação de 64 arquivos ou 8 MiB. Restauração seletiva checa alterações externas. Não desfaz efeitos de shell, operações remotas ou bancos arbitrários. |
| Contexto | Notas opcionais por projeto de até 8 KiB. O modelo pode ler as notas do projeto ativo. Índice SQLite descartável para declarações, com até 512 entradas de cache, 256 declarações por arquivo e páginas de 50 resultados. Cada arquivo é autorizado e relido antes da consulta. A análise lexical não determina qual símbolo homônimo é o correto. |
| GitHub | Monitor por URL exata, até 200 jobs e aviso de cobertura parcial. `github_artifacts` lista arquivos elegíveis. A exportação manual confere repositório, execução, revisão, tentativa, validade, tamanho e SHA-256. ZIP de até 500 MiB, sem extração automática. Reexecuções sem metadados suficientes podem ficar sem candidatos. O provedor de documentos pode manter um arquivo incompleto se interromper a cópia final. |
| Distribuição | Canal Lab separado, fluxo manual e checagens de assinatura, runtime, R8 e ABI previstas no script. CI de testes separa a suíte de espera que precisa de diretório preparado. O fluxo histórico de produção exige senhas externas e referência de certificado, rejeita as duas identidades proibidas e mantém restrições da 0.9.0. Sem certificado legítimo confirmado, não usar para distribuição. |

A entrada preservada é `Opencode-local-codex-production-090-dist.zip`, SHA-256 `45f1770a2c58c36c4b514ea8cff1dc960d14e7ca370cedabe11077a047f4472d`. O arquivo `docs/alteracoes-091.patch` mostra o diff de código, recursos, scripts, testes, README e manifesto. Exclui este relatório, os comprovantes gerados e os binários. O projeto completo já contém as alterações.

### Como interpretar uma entrega

`checksPassed` indica sucesso dos comandos registrados. `delivery` avalia as condições declaradas. Uma descrição em texto não comprova entrega. Registre de uma a oito entradas e de uma a quatro saídas distintas. Use um novo caminho por execução. Exemplo de entrada para `task_checks` em um projeto que já tenha esse comando e esse formato de relatório.

```json
{
  "autoContinue": true,
  "steps": [{
    "id": "testes",
    "command": "npm run test:report",
    "inputs": ["src/soma.ts", "test/soma.test.ts"],
    "assertions": [{"kind": "testSummary", "path": "reports/tests.json"}]
  }]
}
```

O comando deve gerar JSON de até 64 KiB com contagens inteiras, por exemplo `{"tests":6,"failed":0,"skipped":1}`. Zero testes efetivamente executados reprova a etapa. Para arquivo comum, `regularFile` verifica criação ou alteração observável e tamanho mínimo. Alterações na mesma posição de arquivo com tamanho idêntico são recusadas por precaução. Para conteúdo conhecido, `sha256` aceita saídas de até 16 MiB. Uma evidência só vale para o escopo declarado. É possível criar outro arquivo antigo com nome novo ou fornecer um relatório incorreto. Nenhum desses controles autentica o processo que criou um APK. Se uma etapa protegida falhar, não é possível retirar sua asserção por simples troca de plano. Para abandonar o objetivo, use uma nova sessão.

## Medições

No Linux x86_64, executei cinco processos novos de Bun 1.4.4 por linha e versão com os mesmos arquivos vazios, perfil Fast, registro de uma etapa, simulação de saída zero e consulta do estado. As colunas mostram a mediana do tempo dessa sequência e a mediana do pico de RSS de cada processo. Este ensaio mede o verificador isolado, sem Android, UI, servidor completo, modelo ou WebView.

| Arquivos | 0.9.0 | Tempo | Pico RSS | 0.9.1 Lab | Tempo | Pico RSS |
|---:|---|---:|---:|---|---:|---:|
| 4.096 | Validou | 57,6 ms | 54,0 MiB | Validou | 51,6 ms | 54,6 MiB |
| 5.211 | Sem verificação | 36,8 ms | 50,9 MiB | Validou | 69,5 ms | 55,8 MiB |
| 50.000 | Sem verificação | 64,0 ms | 60,5 MiB | Validou | 619,0 ms | 72,9 MiB |

A versão de origem interrompeu cedo os dois maiores casos. O ganho demonstrado é conseguir verificar mais arquivos. Não há redução comprovada do consumo total. As condições do host e a execução concorrente de outros testes afetam os tempos.

| Perfil | Cache de imagens | Prévia do log | Análise por lote |
|---|---:|---:|---|
| Crítico | 0 MiB | 8 KiB | Novas análises suspensas |
| Econômico | 4 MiB | 32 KiB | 32 arquivos, 1 MiB |
| Equilibrado | 8 MiB | 48 KiB | 64 arquivos, 2 MiB |
| Amplo | 16 MiB | 64 KiB | 100 arquivos, 4 MiB |

O modo econômico começa habilitado. Com até 3.072 MiB de RAM total, a política restringe o perfil a econômico ou crítico. O perfil controla apenas os componentes integrados. O código de captura processou 100 MiB de log com heap da JVM de 64 MiB e arquivo temporário. Esse ensaio não mede PSS do aparelho.

**Pendente nas duas versões** — PSS agregado e cobertura de processos, p95 em repouso e streaming, quadros lentos, cancelamento, bateria, temperatura, custo por tarefa em serviço real, ANRs e estabilidade em 30 minutos. Não houve aparelho ou emulador Android utilizável para este build. Nenhuma captura histórica serve como evidência da nova interface. Os testes usaram respostas locais e modelo em loopback, sem API paga.

**Protocolo para o aparelho** — Usar o mesmo aparelho ARM64 de 2 ou 3 GB, Android 13+, mesma carga e projeto sintético. Executar a base e o Lab separadamente. Registrar PSS dos processos observados a cada 10 s, identificando os ausentes. Repetir o repouso de 60 s e o chat com 20 cartões, análise, 20 ciclos de mídia e navegador e sessão de 30 min com rotação e retomada. Exportar as leituras por janela antes de estourar o histórico de 60 amostras. Comparar p95 e picos, não substituir falta de amostra por zero. Metas provisórias de 300 MB decimais no repouso, 360 MiB no chat e 400 MiB na análise. Verificar crescimento de até 20 MiB após aquecimento, menos de 5% de quadros lentos, reconhecimento de cancelamento em até 250 ms no p95 e nenhuma perda de edição.

## Evidências

- O conjunto de origem passou em 18 testes existentes. Quatro novos casos falharam na base antes das correções. Na rodada final passaram 29 testes Bun com 185 asserções e outros dois de espera com 31 asserções.
- Passaram 23 cenários com motor Linux compilado e provedor simulado, quatro testes de PTY, dois de launcher e a consulta de catálogo OpenRouter com servidor simulado. Consulte `docs/ensaios-091.txt`.
- Passaram 10 testes Kotlin isolados em JVM, com objetos Android substituídos ou removidos e rede simulada. Quatro cobriram o monitor de jobs com relógio virtual ou dados sintéticos. Não foi executada a suíte Gradle completa.
- O motor ARM64 foi recompilado a partir do OpenCode 2.5.1 na revisão fixada em `standalone/SOURCES.lock.json`, Bun 1.4.4, catálogo embarcado e gramáticas conferidas. A preparação local usou o arquivo da revisão e instalação filtrada do pacote CLI com lockfile congelado. As seis bibliotecas auxiliares vieram da prévia 0.8.8 cujo SHA-256 está fixado no script. Sete ELF AArch64 tiveram segmentos de carga e hashes conferidos. Não houve execução desses binários em Android.
- Qwen3-0.6B Q8_0 via llama.cpp, CPU local, projeto sintético. O processo inicial com contexto 16.384 foi encerrado pelo ambiente. Com 8.192, o modelo preservou a origem, mas gravou texto genérico e tentou ler em paralelo. Uma tentativa com orientação errou a pasta. Após esclarecer o diretório, gravou `<result>Code from source.txt</result>` em vez de `d7ac42` e não releu o resultado. A prova falhou. Este modelo não acompanha o app.

## Matriz de aceitação

“Passou” se refere ao ambiente e ao caso descritos. “Não executado” também identifica casos em que apenas parte do cenário foi exercitada. “Bloqueado” indica dependência concreta indisponível.

| ID | Estado | Ambiente e evidência |
|---|---|---|
| A01 | Não executado | Linux. Houve leitura de contexto, sem prova de pergunta livre sem escrita com modelo real. |
| A02 | Passou | Bun. Saída zero sem arquivo foi reprovada pela asserção. |
| A03 | Passou | Bun. Arquivo antigo inalterado ou com data e permissões alteradas foi recusado. A prova de origem assinada continua fora do escopo. |
| A04 | Passou | Bun. Relatório de zero testes reprovado. |
| A05 | Passou | Bun. 4.095, 4.096, 4.097, 5.211, 8.193 e 50 mil entradas em Fast, Deep e Max, incluindo invalidação posterior. |
| A06 | Passou | Bun. Mudança durante comando, dependências e preservação de entrada independente. |
| A07 | Passou | Bun. Ciclo, ID duplicado e substituição de etapa ativa rejeitados. |
| A08 | Passou | Linux. Comando em segundo plano devolveu 7 e o resultado ficou reprovado na sessão. |
| A09 | Passou | Linux. Provedor simulado tentou concluir cedo. O executor pediu continuação e a saída foi produzida e verificada. |
| A10 | Não executado | Linux. Repetições equivalentes e teto de lembretes testados. Não foi comprovada mudança de estratégia com modelo real. |
| A11 | Passou | Bun. Morte do processo e publicação sem confirmação. Restauração insegura recusada. |
| A12 | Passou | Bun e Linux. Conflito pós-patch preservou mudança externa. |
| A13 | Não executado | Bun e JVM. Testados limite de checkpoint e falha do destino do log. Faltam disco cheio durante patch e arquivo binário. |
| A14 | Não executado | Linux. Há proteção contra criação concorrente. Faltam duas sessões reais editando o mesmo alvo. |
| A15 | Não executado | Linux. Permissões básicas testadas, sem prova completa de filho retomado. |
| A16 | Não executado | Linux. Espera preservada em compactação simulada. Faltam 200 mensagens, duas compactações e troca de modelo. |
| A17 | Não executado | Bun. Testada separação de notas por raiz. Falta a bateria conjunta de identidade, regras e permissões. |
| A18 | Não executado | Android. O esforço continua compartilhado. |
| A19 | Passou | Linux. Reinício durante espera de GitHub e APKLint com serviços simulados, observação reutilizada e entrega conferida. |
| A20 | Não executado | Linux. Cancelamento e revogação de esperas passaram. Parada manual do serviço Android ainda sem prova. |
| A21 | Passou | JVM e Linux. URL exata, tentativa ambígua, jobs homônimos por ID e reexecução sem vínculo recusada na seleção. |
| A22 | Passou | JVM. 126 jobs completos, 201 com aviso, atraso por limite de consultas e falha temporária seguidos por recuperação simulada. |
| A23 | Não executado | JVM. Hash adulterado, caminho inseguro e redirecionamento inválido rejeitados. Falta download integral expirado e gigante. |
| A24 | Bloqueado | Android. A lista de ZIPs é independente de sucesso do workflow. Sem APK assinado de referência para prova de atualização. |
| A25 | Passou | Linux. Quatro testes de PTY cobriram redimensionamento, sinais, Ctrl+C, saída e erros. Android pendente. |
| A26 | Não executado | Linux. Índice lexical identificado como tal. Sem prova Kotlin semântica entre módulos. |
| A27 | Passou | Bun. Renomeação local JS/TS recusou colisão e revisão divergente. |
| A28 | Não executado | JVM. Log de 100 MiB passou. Faltam 10 mil mensagens, busca e cancelamento no Android. |
| A29 | Não executado | JVM. Cópia em blocos e falha de destino testadas parcialmente. Falta transferência grande com esgotamento real de espaço. |
| A30 | Bloqueado | Android. Faltam 20 ciclos e medição de retenção. |
| A31 | Bloqueado | JVM. Transições de pressão passaram. Falta streaming com escrita em aparelho. |
| A32 | Bloqueado | Android. Sem sessão física de 30 min nem dados de bateria. |
| A33 | Bloqueado | Android. Sem prova de 320 dp, fonte 200%, TalkBack ou teclado. |
| A34 | Não executado | Linux. Foram testados escopo de tela e ambiente do shell. Falta cenário completo de instrução maliciosa em documento. |
| A35 | Bloqueado | Android. Sem certificado confirmado, APK legítimo de produção e migração no mesmo canal. |
| A36 | Falhou | Linux. Qwen3-0.6B Q8_0 não reproduziu o conteúdo pedido nem conferiu a última escrita. |

## Compilação e uso

1. Extraia o ZIP em Linux x86_64. Abra a raiz que contém `settings.gradle.kts` no Android Studio. Para reproduzir a compilação, use JDK 17, Python 3.11+, Bash, SDK licenciado com plataforma 37.1 e Build Tools 36.0.0. Configure `ANDROID_HOME` e acesso às dependências.
2. Rode `bash standalone/scripts/build-lab.sh`. Para reconstruir o motor usando Git, curl, jq, tar e unzip, acrescente `--rebuild-runtime`. Em checkout Git sem as bibliotecas, o fluxo manual `.github/workflows/opencode-lab.yml` usa essa segunda opção. Não foi executado remotamente.
3. O Gradle reconheceu `:app:assembleLab`, mas a resolução de `:app:compileDebugKotlin` parou por falta de licença aceita para `platforms;android-37.1`. Não houve aceite em nome do proprietário. O APK esperado após um build bem-sucedido é `app/build/outputs/apk/lab/app-lab.apk`, ID `ai.opencode.standalone.lab`, versão 0.9.1-lab, código 90, ARM64. Antes de instalar, confira o retorno completo do script, o certificado de teste, o hash e a identificação. O ZIP deste projeto não é instalável.
4. Com um Lab validado, mantenha a instalação original. Abra uma cópia do projeto em Configurações locais, escolha o provedor e deixe ligado o baixo consumo. Em **Editar memória do projeto**, registre restrições sem segredos. Apague as notas e salve para removê-las do contexto futuro. Conteúdo já enviado ou salvo em versões anteriores não é recolhido automaticamente.
5. Peça, por exemplo, “Corrija o erro de soma, preserve alterações locais, rode os testes e mostre o diff”. Acompanhe as etapas e consulte `task_checks({})`. Para interromper, pare a execução e confira separadamente operações externas já enviadas. Ao reabrir a sessão, peça revisão do plano, dos arquivos e do ID do job antes de repetir qualquer envio.
6. Em **Arquivos**, cole a URL exata da execução do GitHub Actions e toque em **Buscar arquivos com hash**. Escolha o ZIP e o destino. O hash do ZIP e a assinatura do APK interno são verificações distintas. Nunca reinstale sobre outra versão sem conferir pacote e certificado.
7. Para desfazer, peça a listagem `file_recovery({})` e selecione o ID e os caminhos relativos desejados. Revise o diff se houver conflito. Para voltar à base, reabra a pasta original preservada ou o app original. O Lab tem armazenamento próprio. Nenhuma migração foi aplicada à instalação anterior. Não exclua dados do Lab sem exportar o que quiser manter. Uma chave de teste nova em outro runner pode impedir a atualização direta do Lab.

Para repetir os testes do motor em Linux, siga o job `host-engine` em `.github/workflows/harness-checks.yml`. Para o modelo real, use `standalone/tests/real-model.py` com diretório nativo Linux, modelo e endpoint local, opcionalmente com `--android-guidance`. A opção injeta apenas a orientação de sequência e diretório. O teste exige leitura da origem, escrita, releitura posterior e conferência em disco. Não use dados privados. O shell local continua com acesso compatível com o usuário do app.

## Pendências por impacto

1. Resolver a instalação autorizada da plataforma, compilar Kotlin e R8, executar testes Android e conferir o APK. Não distribuí-lo enquanto essas provas faltarem.
2. Testar em ARM64 de 2–3 GB e ajustar pelo PSS agregado. Faltam paginação integral para conversas longas, retomada de varreduras, carga de mídia, acessibilidade e recuperação durante pressão.
3. Testar outros modelos autorizados e serialização de ações dependentes no executor. A orientação textual isolada foi insuficiente. Faltam também isolamento de esforço por sessão, recuperação universal de tarefas e limites globais de agentes concorrentes.
4. Validar GitHub e transferência reais, assinatura do APK e atualização em cópia sintética. A correção automática de builds até uma entrega instalada, análise semântica entre módulos e revisão visual ampla continuam pendentes.
