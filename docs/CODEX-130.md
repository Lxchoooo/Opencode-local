# OpenCode Local 1.3.0 · Codex

## Distribuição

O executável original de OpenAI Codex CLI 0.179.0, obtido do pacote npm `@openai/codex@0.179.0-linux-arm64`, está em `app/src/main/jniLibs/arm64-v8a/libcodex.so`. O sufixo é para empacotamento do Android. Trata-se de um programa ELF estático executado diretamente, sem JNI. A licença Apache 2.0 está em `app/src/main/assets/licenses/Codex-Apache-2.0.txt`.

A source inclui o aplicativo, o adaptador TypeScript e os binários. Para obter uma cópia idêntica do executável independente do APK, use o registro oficial do npm em uma pasta vazia.

```sh
npm pack --ignore-scripts @openai/codex@0.179.0-linux-arm64
tar -xzf openai-codex-0.179.0-linux-arm64.tgz package/vendor/aarch64-unknown-linux-musl/bin/codex
sha256sum package/vendor/aarch64-unknown-linux-musl/bin/codex
```

SHA-256 esperado `ee3d5dc0b4aa3dd3ad758d580b91dac0e88a464d24e49c4e506d965969bbf6ac`.

## Fluxo de uma mensagem

1. O Android registra o agente principal codex em LocalAgentFiles e confere o binário em LocalEngineClient. O menu de três pontos não é necessário.
2. O adaptador em `standalone/engine/codex.ts` inicia `codex exec --ephemeral --json` no cache privado. Usa um diretório temporário exclusivo, sem o ambiente do provedor, e um servidor de loopback em porta aleatória com credencial de uso local.
3. O Codex conduz o turno por Responses. A ponte usa as instruções de desenvolvedor do Codex, o histórico, as regras do projeto e a função de inferência do OpenCode. Os dados do chat seguem ao provedor que o usuário escolheu. O executável não recebe a chave da conta.
4. Uma chamada de ferramenta do modelo recebe um identificador descartável. O Codex solicita a operação por MCP. A ponte devolve a solicitação ao executor do OpenCode. A operação real passa pelo controle de escopo, permissões, confirmação e registro já existentes. O CLI trabalha em modo somente leitura com seu próprio Shell desligado. O Shell do OpenCode continua sujeito às autorizações dele.
5. O resultado associado ao identificador retorna ao processo. O texto é conferido com a saída do CLI ao finalizar. O usuário pode ter visto os primeiros trechos antes da confirmação. O histórico permanece no OpenCode. Não são exportadas sessões do Codex nem usada uma conta do Codex Cloud.

## O que muda na execução

O CLI conduz o protocolo Responses e as chamadas MCP. O OpenCode continua responsável por modelos, conta, histórico, projetos, permissões, edição e terminal. O registro MCP publica até 64 nomes aceitos e usa um despachante para os adicionais. Cada devolução é conferida pelo identificador descartável e pelos argumentos originais. O adaptador preserva os eventos do passo aceito e agrega os contadores de uso informados nas chamadas internas bem-sucedidas. As ferramentas só chegam ao executor após a conferência da chamada MCP.

O módulo `standalone/engine/strategy.ts` mantém um registro por turno. A cada resultado, ele atualiza arquivos alterados, verificações pendentes e operações que já falharam. Impede repetir a mesma escrita bem-sucedida e limita leituras idênticas sem alteração. Uma correção pode liberar nova tentativa de um teste com falha. A identificação de testes pelo comando e pelo texto da saída é heurística. Um teste diferente não elimina o alerta do teste que falhou.

Uma proposta de duas a quatro consultas independentes usa uma única decisão do modelo. Cada operação é entregue separadamente e revalidada. Erro, troca de modelo ou perda de acesso descarta a fila. Lotes com escrita ou Shell são devolvidos para correção antes da execução. Uma resposta DeepSeek que começa com delimitadores de ferramenta é tratada como texto e devolvida ao modelo para correção estruturada.

O contexto preserva instruções, mensagens e associações das ferramentas. Quando as saídas textuais pesam demais, procura termos do pedido e diagnósticos entre o começo e o fim de cada resultado. O orçamento de texto é aproximado e não equivale a uma contagem exata de tokens.

Se faltarem evidências após edição ou falha, há uma rodada de revisão pelo mesmo modelo com ferramentas de consulta. Se o modelo pedir para ler, o turno volta ao fluxo normal após a consulta. O revisor não é um modelo externo. Pode errar, e uma releitura não demonstra que os testes passaram.

## Transmissão, memória e tentativas

O adaptador `standalone/engine/codex-stream.ts` envia apenas eventos de texto ao chat por antecipação. Uma resposta que ainda depende de revisão e um texto iniciado por delimitador de marcação aguardam validação. O adaptador evita duplicar o texto na entrega final. Se uma etapa em andamento já mostrou texto, uma desconexão encerra essa etapa sem repetição automática. A versão usada em cada telefone ainda depende do suporte do provedor a streaming.

O modo Codex preserva os logs até a fase de compactação orientada pela janela do modelo. A cópia enviada para inferência recebe uma estimativa do espaço já reservado por instruções, histórico, imagens e esquemas de ferramentas. As primeiras e últimas partes do log e o trecho mais relevante têm prioridade no espaço restante. Para janelas de até 12.288 tokens, o adaptador pode usar um resumo fixo das instruções adicionais do CLI. As regras do projeto e da conversa são preservadas.

Uma recusa explícita por excesso de contexto pode acionar uma tentativa adicional com menos texto e um teto de resposta menor se ainda não houve publicação parcial. Respostas com chamadas de ferramentas não são reenviadas por esse caminho. O orçamento é aproximado. O fornecedor pode cobrar pelas solicitações.

O diretório temporário do CLI é privado. A limpeza de emergência considera apenas diretórios antigos com a estrutura esperada e evita seguir links simbólicos. Um agente do usuário chamado codex mantém seu nome, e a integração recebe um nome livre, como codex-cli.

## Limites

Dois turnos simultâneos, até 32 etapas de inferência por processo e uma chamada de ferramenta de cada vez. São até duas correções de proposta e uma revisão adicional por turno. Elas podem aumentar o tempo de resposta e o consumo no provedor. Não há nova tentativa automática após bloqueio do provedor. Cada etapa, incluindo suas eventuais correções, tem limite de 180 segundos. O processo aguarda uma resposta de ferramenta por até 270 segundos. Se um turno terminar por erro ou expirar, confira os arquivos antes de pedir uma nova tentativa. Uma operação entregue ao executor pode ter ocorrido. O cancelamento interrompe a inferência em curso. O Android ainda precisa ser testado sob pressão de memória.

## Repetir os testes

Reconstrua o executável Linux do OpenCode segundo `standalone/local-engine/README.md`. Defina `HOST` como o diretório com libopencode.so e libocpty.so do Linux. Defina `OC_CODEX_BIN` como o caminho absoluto do CLI apropriado para a máquina ou de um script que invoque `qemu-aarch64` com o binário ARM64 e encaminhe os argumentos.

```sh
export OC_CODEX_BIN
bash standalone/scripts/test130.sh
for task in project_managed shell_environment edit syntax checks
do
  python3 standalone/tests/host-tools.py --native-dir "$HOST" --codex-bin "$OC_CODEX_BIN" "$task" || exit 1
done
```

Para o APK, utilize `bash standalone/scripts/build-local.sh`. O script reutiliza os oito componentes verificados. O fluxo histórico de produção 1.1.0 não recompila esta versão.

### Verificação da entrega progressiva

A opção abaixo segura a parte final da resposta até o servidor local disponibilizar o trecho inicial no chat. O teste confere também que cada trecho aparece uma única vez.

```sh
python3 standalone/tests/host-tools.py --native-dir "$HOST" --codex-bin "$OC_CODEX_BIN" --verify-stream shell_environment
```

Se usar QEMU, o script indicado em OC_CODEX_BIN deve utilizar caminhos absolutos do emulador e do CLI, inclusive para utilitários auxiliares. O teste Java simula o PATH reduzido do Android.
