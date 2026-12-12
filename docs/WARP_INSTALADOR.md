# WARP do instalar-termux — versão 0.4

## O que foi aproveitado

O anexo `instalar-termux` tem SHA-256 `6fdd58aa1a868f8ff574d1ac5d6b081582d25625715dbe913002b7f3961978e2`. Foi preservado e decodificado estaticamente: o ELF ARM64 guarda 92.620 bytes de shell com XOR 0x5a. O shell decodificado tem SHA-256 `94df65906910fbcb2f9aad93ca9310fe60dddcfadb7c669da4da5f86014a2cfe`. Não foi executado. O `opencode-infinite.sh` reenviado tem SHA-256 `891378b476fb70ebbb37b168feb02f94d5d7bb685210fc5d237a0984978b672d`, idêntico ao original.

O instalador cria um `warp-cli` próprio, substituindo o cliente oficial Linux por **wgcf 2.3.1 + wireproxy 1.1.3**, com switchboard Node, endpoints alternados e histórico de redes /64. Essa adaptação foi a base desta versão. A explicação anterior baseada apenas em `warp-cli`/`warp-svc` estava incompleta: o instalador já tinha seu substituto em espaço de usuário.

O APK contém os dois utilitários recompilados para Android/Bionic API 33, ARM64, com segmentos LOAD alinhados a 16 KiB. O proxy estável e a supervisão foram portados para Kotlin, evitando o processo Node do switchboard, Bash, Debian e PRoot. O motor oficial OpenCode 2.4.4 continua compilado nativamente para Android. Não é execução literal do instalador inteiro, nem instalação de seu ambiente Linux. Os agentes/prompts embutidos no instalador, senhas padrão e configurações privadas não foram aplicados ao usuário.

## Como ativar

1. Instale o APK 0.4 por cima da 0.3/0.2, mantendo dados e assinatura.
2. Abra **Configurações → Motor local, arquivos e permissões → WARP e recuperação automática**.
3. Use **Conectar WARP e reiniciar motor**. Na primeira configuração, leia e aceite os termos Cloudflare para criar um perfil pelo cliente não oficial wgcf. Alternativamente importe seu `wgcf-profile.conf`/perfil WireGuard WARP existente pelo seletor Android. A importação aceita apenas dados WireGuard; rejeita comandos e listeners adicionais.
4. Aguarde **WARP conectado — rota verificada**. Esse estado exige uma consulta HTTPS pelo túnel a `www.cloudflare.com/cdn-cgi/trace`, com `warp=on/plus` e IP válido. Falhas de cadastro/rede não são apresentadas como sucesso.
5. Mantenha **Detectar cota gratuita Zen/DeepSeek e recuperar** ativado para recuperação automática. Há também **Tentar outro IP público agora** e **Desativar WARP e reiniciar motor**.

Conectar, importar um perfil ativo ou desativar com reinício interrompe as ferramentas atuais. As conversas permanecem no banco privado. Não é necessário instalar o aplicativo WARP oficial, Termux, Magisk ou conceder VpnService: o proxy é aplicado à saída do motor, não altera a conexão de todos os aplicativos do telefone. Com WARP ativo, ele tem prioridade sobre o proxy manual.

## Detecção e retomada

Um consumidor SSE local autenticado acompanha `session.step.started` e `session.execution.failed`. Ele analisa somente erros estruturados, nunca busca frases no conteúdo de mensagens/arquivos/saídas de ferramentas. Usa os padrões de cota ampliados pelo instalador e restringe a recuperação automática ao DeepSeek do provedor OpenCode/Zen com identificação de modelo/erro gratuito.

Um erro explícito de cota pode chegar como HTTP 429 e continua sendo cota; HTTP 429 genérico é tratado separadamente, sem rotação. Erros de contexto, modelo e filtro não causam rotação. Retry-After do servidor é respeitado. O registro usa o mesmo perfil durante trocas de endpoint, sem apagar/recriar contas a cada erro.

Antes de promover uma rota, verifica o túnel e exige IP/rede /64 diferente da anterior, evitando redes marcadas como esgotadas nas últimas 24 horas. São até oito tentativas por operação; o automático permite até cinco rodadas em 30 minutos, com histórico persistente e intervalo mínimo. Se falhar, mantém a rota anterior e pausa a retomada automática; não muda silenciosamente para conexão direta nem afirma que a cota foi renovada.

O proxy frontal mantém a porta e troca o backend de novas conexões. A porta preferida é 40000; se estiver ocupada, o app usa outra porta privada. As conexões antigas são encerradas após 15 segundos para impedir que o pool HTTP continue usando o IP anterior. A retomada automática aguarda essa transição. Outros chats usando conexões antigas podem ser afetados. Há no máximo dois wireproxy durante a troca, conexões do relay limitadas a 16 e perfis/filas limitados.

Depois de verificar a nova rota, consulta novamente o estado da sessão. Consulta se a mesma execução continua encerrada por falha e se o usuário não iniciou outro turno antes de enviar `Continue.`. A API não oferece compare-and-swap entre essa consulta e o POST: uma ação simultânea exatamente nesse intervalo ainda pode enfileirar a retomada. A mensagem possui ID durável determinístico baseado no evento, evitando duplicação. Resposta incerta do POST não é reenviada automaticamente. Eventos duplicados ou já resolvidos por uma troca anterior não produzem novas rotações.

Trocar o IP não garante que o provedor aceite novas mensagens: limites de conta, capacidade ou outros controles podem permanecer. Nenhum teste esgotou cotas reais do Zen/DeepSeek.

## Privacidade, processos e memória

Perfis e conta ficam em `noBackupFilesDir/standalone/warp-wg`, diretório 0700 e arquivos 0600. Não são enviados a este chat nem incluídos no APK/fontes. O UID do próprio aplicativo e ferramentas executadas com ele continuam compartilhando acesso: não há isolamento por chat. Logs de cadastro não são exibidos nem armazenados; a saída do utilitário é descartada. O proxy local exige credencial aleatória do processo; APIs do motor continuam com sua autenticação independente e TLS externo permanece validado.

Os subprocessos são encerrados ao parar o motor. Os utilitários Android também verificam se o processo pai ainda existe, evitando órfãos permanentes após crash. A adaptação Android usa UID/SELinux do aplicativo em vez das regras Landlock de caminhos Linux. Não ganha root e não cria dispositivo TUN do sistema.

GOMAXPROCS é 2 e GOMEMLIMIT é 48 MiB por utilitário, um alvo flexível do runtime Go, não limite rígido de RAM. Um segundo túnel durante a troca aumenta temporariamente o consumo. A variante otimizada continua habilitando R8 e remoção de recursos. Não existe medição que comprove redução dos 450 MB observados no telefone; use a página Memória para separar UI, motor e outros processos do UID.

## Fontes e reconstrução

`standalone/installer-warp/PROVENANCE.json`, `GO-MODULES.json`, patches Android e três trechos de referência registram a origem. O script `standalone/scripts/extract-installer-reference.py` verifica os hashes e extrai dados, sem executar o instalador. `standalone/scripts/build-warp.sh` reconstrói os dois utilitários das revisões fixadas, com Go 1.26.4 e NDK 27.2.12479018. As 44 dependências Go efetivamente ligadas têm avisos/licenças incorporados em `core/src/main/assets/licenses/standalone-warp.txt`. As fontes originais dos dois utilitários acompanham os downloads.

A versão mantém as demais configurações locais de armazenamento, AGENTS.md, arquivos/projetos, exportação de conversas e ADB/root. As lacunas anteriores fora desta integração continuam documentadas; não há afirmação de paridade integral com todos os pacotes, agentes e modos desktop/Tor do ambiente Termux original.

## Validação

Nove testes novos de JVM passaram: classificação de erros, rejeição de configuração executável/listeners, IPv6 /64 canônico, troca do proxy mantendo conexão existente, recuperação única após eventos repetidos, exclusão de outro provedor, cancelamento por novo turno, orçamento de rotações e ausência de reenvio após resposta incerta. A suíte debug somou 202 testes com zero falhas. A variante optimized passou nos 19 testes locais. O APK final contém 13 ELF ARM64 com LOAD >=16 KiB, sete hashes de runtime conferidos, assinatura idêntica à 0.3 e versionCode 4.

A sonda de APIs Android passou no Android 13 x86_64, UID normal 10128: executou wgcf --help, validou configuração do wireproxy, abriu seu listener sem root, verificou HTTP 407 para cliente não autenticado e abriu/capturou a página WARP do APK otimizado. A fixture preserva os dois DEX e recursos de interface da entrega, substituindo somente a arquitetura dos executáveis e o manifesto de hashes. A captura real acompanha o relatório.

O AndroidJUnitRunner da variante minificada não chegou aos testes porque o R8 removeu fachadas compartilhadas (Trace e LazyKt). A sonda independente de Kotlin/AndroidX evitou esse problema do executor. Os testes JUnit instrumentados anteriores não foram apresentados como aprovados nesta versão.

Não houve cadastro Cloudflare no ambiente de testes, handshake WARP com perfil real, exaustão de cota Zen/DeepSeek, validação física ARM64/Android 17/Magisk ou comprovação de economia de RAM. Esses pontos precisam de teste no aparelho do usuário.
