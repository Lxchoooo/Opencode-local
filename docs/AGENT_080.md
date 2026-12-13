# OpenCode Local 0.8.0 · prévia

Esta versão mantém o motor 2.5.1 e a base Android 0.9.4. As alterações se concentram na proteção de arquivos, nas atividades do chat e na descompilação. A lista abaixo delimita a cobertura da prévia.

## Uso

Em **Configurações locais → Agente e configuração**, toque em **Execução** ou **Idioma das respostas** para alternar os valores. Aplique e reinicie o motor nesse mesmo menu. O padrão é Deep e português brasileiro.

| Estratégia | Operações no sistema de arquivos local | Após falhas consecutivas idênticas |
|---|---|---|
| Fast | Preparação em arquivo temporário, sincronização e conferência da revisão | Bloqueio após 4 |
| Deep | Adiciona releitura e SHA-256 antes da publicação | Bloqueio após 3 |
| Max | Adiciona SHA-256 depois da publicação, cópia anterior de arquivo existente no projeto e validação de JSON estrito até 4 MiB, exceto tsconfig.json | Bloqueio após 2 |

O bloqueio dura no máximo um minuto, é separado por sessão e é limpo por uma operação bem-sucedida. Ele observa falhas tipadas de execução. Uma resposta textual de erro que o provedor marcou como sucesso pode escapar dessa proteção. O planejamento e a revisão sugeridos em cada modo ainda dependem do modelo. Em Max, abra um arquivo de projeto de até 1 MiB no editor local e use **Restaurar** para trazer a cópia anterior. Cópias maiores ocupam espaço em editor-backups. As cópias não cobrem exclusão, comandos de terminal ou mutações remotas.

No Read, use o parâmetro opcional `inspect` com `outline`, `imports`, `duplicates` ou `references Nome`. A análise usa apenas a página autorizada e mantém os números das linhas. Continue em `offset` quando indicado. A busca é lexical, encontra também comentários, não resolve sobrecargas e identifica repetições de linhas com pelo menos 24 caracteres. Grep e Glob aceitam `skip` de 0 a 2000 para avançar no resultado de uma consulta. O custo aumenta com o deslocamento e o projeto pode mudar entre páginas.

O chat mantém o agrupamento cronológico e as leituras consecutivas. Abra a linha para consultar os campos, o resultado, o erro ou o diff. O conteúdo é apresentado em páginas de até aproximadamente 4096 caracteres. Quando há IDs de sessão, mensagem e chamada, **Consultar entrada e saída no motor** faz uma consulta autenticada sob demanda. A consulta usa o registro que o motor reteve e não recupera bytes que o próprio provedor descartou. Dados do servidor continuam sujeitos aos limites do transporte. O arquivo remoto no GitHub abre pelo endereço do repositório. Apenas uma leitura anterior no mesmo grupo, com caminho, repositório e SHA do blob conferidos, gera comparação local da proposta. A contagem por substituição de bloco pode incluir linhas comuns entre dois trechos alterados. O título “Empty message” passa a usar a prévia da primeira solicitação.

O cartão de Actions usa apenas o resultado recebido. Um disparo sem conclusão verificável permanece solicitado. A consulta posterior do modelo é uma nova atividade. O cartão aproveita identificador, status, conclusão, jobs e etapas quando presentes em JSON reconhecido. Faltam o acompanhamento contínuo de uma execução em um único cartão e suporte a todos os formatos de resposta do MCP. A tela pode mostrar apenas os dados brutos sob demanda para formatos desconhecidos. Uma duração indicada como chamada é do MCP, não da compilação.

## Arquitetura verificada

1. LocalEngineClient confere o manifesto do runtime e inicia libopencode.so com Bun em modo smol, usa uma porta local autenticada, carrega a configuração nativa e registra android_device via API. LocalDeviceBridge usa credencial efêmera e preserva autorizações distintas para ADB, root via ADB, su e navegador. As três vagas de comandos de dispositivo foram mantidas.
2. O motor registra ferramentas por plugin. O modelo define a disponibilidade de Patch ou Edit e Write. O runtime decodifica a entrada e normaliza o resultado. As alterações em standalone/engine/port.ts são aplicadas ao empacotar, por âncoras verificadas na revisão fixada em standalone/scripts/build-engine.sh. O código original do motor fica intacto. A camada respeita permissões, descoberta de AGENTS.md, contexto, bloqueios e cancelamento do motor.
3. O Write nativo usava fs.writeFile diretamente. Edit aceitava aproximação tipográfica e de espaços. A adaptação exige correspondência exata com tratamento de finais de linha e relê o conteúdo após aprovação. Arquivos com links finais ou múltiplos links físicos são recusados. Em armazenamento sem suporte a hard links a criação pode usar cópia exclusiva, sem garantia de atomicidade. A conferência de revisão reduz a janela de corrida com editores externos, sem eliminá-la. Patch revisa os alvos após a autorização e tenta restaurar operações concluídas após falha tipada, desde que o conteúdo ainda corresponda. Falhas durante movimentos, interrupção do processo ou formatação posterior podem exigir revisão manual.
4. O Shell oficial mantém execução em segundo plano e arquivos de saída. ManualShell e WirelessAdb antes descartavam bytes além de 64 KiB. Agora gravam o excedente junto com a prévia em um log no cache privado e avisam se o disco falhar. Arquivos temporários podem conter dados sensíveis e são elegíveis para limpeza após 24 horas. Os fluxos continuam combinados. O transporte ADB legado ainda não informa sempre o código de saída.
5. LiveTranscript usa o limite de 20 mil caracteres para a linha do chat. A apresentação antiga expandia parâmetros inteiros e oferecia ao visualizador local caminhos remotos. ActivityReports separa interpretação, identidade da operação e estado da chamada. O visualizador reutiliza os tokens de tema, SyntaxHighlighter e DiffPreview. A preferência de idioma orienta o modelo. O modo automático depende da detecção pelo modelo. A interface nova usa rótulos em português. Texto original e assinaturas de raciocínio continuam intactos.

## Toolvito

O [serviço](https://toolvito.com/developer-tools/android-and-apk/apk-decompiler/) divulga até 15 minutos por tarefa. A [especificação](https://toolvito.com/assets/tools/apk-decompiler/spec.mjs) de T3015 define 524288000 bytes por arquivo no modo apk-decompiler. O limite de 1 GiB do cliente para o ZIP de saída é independente. Nenhum APK de 1 GiB foi enviado.

Use um caminho relativo ao projeto ou um caminho absoluto no projeto ou armazenamento compartilhado. Informe em project_directory a pasta real da sessão. A ferramenta apklint_decompile cria uma cópia e calcula o hash. O app solicita aprovação explícita. apklint_status informa progresso e a pasta final. apklint_cancel interrompe o lado local, sem garantia de remoção de dados que o serviço já recebeu. Etapas posteriores ao commit remoto podem ser retomadas enquanto a credencial continuar válida. Preparações interrompidas exigem novo pedido e nova autorização. A extração verifica que há pelo menos um Java não vazio e indica uma amostra para leitura. Isso não garante que o código seja compilável.

## Evidências e limites

- Toolvito real, somente APK sintético autorizado de 8617 bytes, SHA-256 `337c8e92f9b07b277cf9cb870647662e2577a0e10a1e125eeffe343e8b675a04`. Preparação HTTP 201, PUT 200, commit 200, processamento, ready e download HTTP 200. ZIP de 2982 bytes, SHA-256 `5037ddec0338a302b8626eb0883d8aafcee107413f4eebde8f76602b28bb9b5b`. Verificados sources/defpackage/Fixture.java com a declaração da classe e R.java. Este teste direto da API não comprova o ciclo com modelo.
- DeepSeek V4.1 Flash Free e Big Pickle via motor real no host retornaram provider.free-limit, HTTP 429. Nenhum completou a descompilação. Em testes separados, o motor real com provedor determinístico executou Write, Read por estrutura e referências, Edit e Patch em projetos temporários. A política de modelos foi preservada. O primeiro teste tentou chamar Patch em um perfil que o ocultava. A repetição separou os dois perfis e conferiu o conteúdo final em disco.
- Ponte MCP e preparação local de APKs assinados com 8647, 16785863, 104866247, 262152647, 419439047 e 523248071 bytes. Aprovação negada em cada tamanho, sem envio. Arquivo inválido, excesso de tamanho e falha de conexão também exercitados. Para repetir, configure ANDROID_HOME, JDK e OC_SIGNED_FIXTURE com o caminho absoluto de standalone/tests/signed-fixture.sh antes de executar LocalApkLintTests. O teste de transporte injetado cobre o contrato do cliente separadamente.
- Execute `bun test standalone/tests/guard.test.ts` para conferência de criação concorrente, links, integridade, validação de JSON, cópia anterior, análise de páginas e controle de repetição. Os testes JVM selecionados foram Local do app, SessionTitleTests, InlineRowsTests e ActivityReportTests.
- Permanecem pendentes a validação de PSS em conversa ARM64, interrupção durante todas as fases, testes completos de concorrência e armazenamento insuficiente no aparelho, indexação semântica incremental, refatoração de símbolos, LSP, coordenação transacional de subagentes, revisão automática independente, restauração geral de tarefas e tradução de raciocínio visível. As configurações de estratégia não garantem que o modelo tenha testado o trabalho.

Referências consultadas em [OpenCode 2.5.1](https://github.com/anomalyco/opencode/tree/d98c6c183c72d0f9aa66108721b2a27c04936df2/packages/core/src), [registro de ferramentas do Codex](https://github.com/openai/codex/blob/main/codex-rs/core/src/tools/registry.rs), [hooks do Claude Code](https://code.claude.com/docs/en/hooks) e [ChatGPT agent](https://help.openai.com/en/articles/11752874-chatgpt-agent). As duas últimas são referências públicas de produto. Nenhum código desses outros agentes foi incorporado.

## Verificação do pacote distribuído

A execução [49155011449](https://github.com/taldoshawn/Opencode-local/actions/runs/49155011449) publicou os três arquivos da [prévia](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.8.0). Os três digests SHA-256 recebidos da API do GitHub coincidiram com os arquivos locais. O APK tem 104376494 bytes e o ZIP com fontes e runtime tem 84148406 bytes.

- Pacote ai.opencode.standalone.recovery, versionCode 10, minSdk 33. A assinatura v2 foi verificada pelo apksigner e tem o mesmo certificado da 0.7.2. O zipalign passou com páginas de 16 KiB. As 13 bibliotecas são ARM64 e os sete itens do manifesto de runtime tiveram hash conferido.
- 91 testes JVM selecionados passaram, dos quais 52 no app, 13 no servidor e 26 no módulo de transcrição. Três testes em Bun passaram com 16 asserções. O teste de Patch com provedor determinístico falhou intencionalmente na segunda gravação em dois cenários, diretório inválido e JSON inválido em Max. Nos dois casos o primeiro arquivo foi revertido. Em outro teste, a variante com aspas diferentes ficou intacta e a quarta tentativa idêntica foi interrompida em Deep.
- PSS pontual do motor Linux x86_64 em testes com provedor determinístico, sem a interface Android, foi 195335 KiB no fluxo de edição e 184251 KiB no fluxo de Patch. Essas amostras não medem pico nem consumo total do aplicativo.

### Repetir as quatro provas do motor

Em Linux x86_64, prepare uma cópia do checkout oficial na revisão indicada em `standalone/scripts/build-engine.sh`, com as dependências congeladas instaladas e Bun 1.4.4 para o host. O comando a seguir gera um executável de teste em uma pasta separada, sem substituir o motor Android. Execute na raiz do aplicativo com OPENCODE_SOURCE definido.

```bash
set -eu
port="$OPENCODE_SOURCE/packages/cli/.android-port"
mkdir -p "$port" work/host/app/src/main/jniLibs/x86_64
cp standalone/engine/*.ts "$port/"
gzip -dc standalone/engine/models.json.gz > work/host/models.json
export OPENCODE_MODELS_SNAPSHOT=$PWD/work/host/models.json
export ANDROID_APP=$PWD/work/host ANDROID_ABI=x86_64 ANDROID_BUN="$(command -v bun)"
bun "$port/build.ts"
for scenario in edit loop patch rollback
do
  python3 standalone/tests/host-tools.py --native-dir work/host/app/src/main/jniLibs/x86_64 "$scenario"
done
```

O servidor de teste em loopback emite chamadas predeterminadas. Os arquivos de cada cenário permanecem na pasta de teste para auditoria. A prova de rollback usa Max e tenta gravar JSON inválido depois de criar um arquivo. A prova de repetição preserva o arquivo com aspas tipográficas. Essa suíte não avalia a qualidade de inferência de um modelo.

### Emulador Android

No Android 13 x86_64 por emulação de software, a primeira execução registrou 13 testes com três falhas de interface. O sistema também exibiu uma janela de System UI sem resposta. O teste de armazenamento passou em uma repetição, o WARP passou isolado e o par WARP e editor de Plugins e MCP passou em 78,201 s após ajustar a espera da instrumentação. Os 13 casos tiveram aprovação em execuções separadas, inclusive casos condicionais que só realizam operações privilegiadas quando explicitamente habilitados. Não houve validação de root real nesta rodada. O instalador x86_64 de teste precedeu as últimas alterações da comparação de blobs e da consulta de texto no servidor. Essas alterações entraram na compilação ARM64. A renderização final dos cartões em conversa real ainda precisa de teste visual no aparelho.

O ZIP da release contém os fontes do aplicativo compilado. Os ajustes de espera dos testes Android, o roteiro host-tools.py e o relatório final estão na branch main.
