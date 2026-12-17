# WARP do instalar-termux — versão 0.5

## O que foi aproveitado

O anexo `instalar-termux` tem SHA-256 `6fdd58aa1a868f8ff574d1ac5d6b081582d25625715dbe913002b7f3961978e2`. Foi preservado e decodificado estaticamente: o ELF ARM64 guarda 92.620 bytes de shell com XOR 0x5a. O shell decodificado tem SHA-256 `94df65906910fbcb2f9aad93ca9310fe60dddcfadb7c669da4da5f86014a2cfe`. Não foi executado. O `opencode-infinite.sh` reenviado tem SHA-256 `891378b476fb70ebbb37b168feb02f94d5d7bb685210fc5d237a0984978b672d`, idêntico ao original.

O instalador cria um `warp-cli` próprio, substituindo o cliente oficial Linux por **wgcf 2.3.1 + wireproxy 1.1.3**, com switchboard Node, endpoints alternados e histórico de redes /64. Essa adaptação foi a base desta versão. O APK contém os dois utilitários recompilados para Android/Bionic API 33, ARM64, com segmentos LOAD alinhados a 16 KiB. O proxy estável e a supervisão foram portados para Kotlin, evitando o processo Node do switchboard, Bash, Debian e PRoot. O motor oficial OpenCode 2.5.1 continua compilado nativamente para Android.

## Configuração atual

Use a seção **WARP** das configurações locais para conectar ou importar um perfil. A importação aceita dados WireGuard e rejeita comandos e listeners adicionais. A conexão valida a rota por HTTPS em `www.cloudflare.com/cdn-cgi/trace`, usando os 12 endpoints e `MTU = 1280`/`PersistentKeepalive = 15` da referência opencode-infinite v2.66.1.

Com **Detectar cota gratuita ou HTTP 429 e rotacionar WARP** ligado (padrão), erros estruturados de cota gratuita (`provider.free-limit`, limites de uso gratuito) ou de limite de requisições/HTTP 429 em modelo DeepSeek gratuito do provedor `opencode` disparam a recuperação:

1. O observador SSE classifica o evento, respeita `Retry-After`, aplica janela de frescor de 60 s, ignora eventos duplicados/antigos e erros de contexto, compactação, modelo ou conteúdo.
2. A rota é trocada por outra com IP público diferente e ainda não usado nas últimas 24 h (`used64`), com orçamento de 5 rotações a cada 30 min.
3. Uma sessão descartável de sonda (`IP probe`, modelo `opencode/deepseek-v4.1-flash-free`, pergunta `pong`) confirma que a nova rota responde; a sessão é excluída até três vezes e fica bloqueada por 5 min.
4. Somente com a sonda `ok`, o chat afetado recebe `Continue.` com ID determinístico. Falha de rotação/probe mantém o chat pendente e tenta novamente após 3 min, até 3 vezes. `session.retry.scheduled` gira e sonda a rota sem postar mensagem.
5. Provedores pagos ou modelos não gratuitos não acionam rotação. O fluxo desktop de busca de proxies/IPs externos e `egress-identity` não foi portado; com um perfil WARP, a rotação alterna endpoints e para em limite/falha com os retries acima.

O botão **Rotacionar IP WARP e testar rota** exige um IP público diferente e ainda não queimado. A conexão anterior é encerrada em até 15 segundos após a troca. A conta salva é reaproveitada caso seja necessário gerar novamente o perfil; novos cadastros têm intervalo persistido de 15 minutos. O aplicativo não expõe Retry-After estruturado do utilitário; o intervalo permanece conservador.

Operações antigas são invalidadas por geração. Desativar fecha sockets e subprocessos imediatamente, sem esperar a fila de conexão. Se o processo ativo morrer, um observador bloqueia o backend, fecha conexões e informa falha, mantendo a mesma porta local para reconexão; a escolha de WARP permanece e não cai para conexão direta. A recuperação após mudanças Wi-Fi/dados e suspensão ainda precisa ser exercitada em aparelho.

## Privacidade, processos e memória

Perfis, conta, `used64` e `auto-attempts` ficam em `noBackupFilesDir/standalone/warp-wg`, diretório 0700 e arquivos 0600. Não são enviados a este chat nem incluídos no APK/fontes. O UID do próprio aplicativo e ferramentas executadas com ele continuam compartilhando acesso: não há isolamento por chat. Logs de cadastro não são exibidos nem armazenados; a saída do utilitário é descartada. O proxy local exige credencial aleatória do processo; APIs do motor continuam com sua autenticação independente e TLS externo permanece validado.

Os subprocessos são encerrados ao parar o motor. Os utilitários Android também verificam se o processo pai ainda existe, evitando órfãos permanentes após crash. A adaptação Android usa UID/SELinux do aplicativo em vez das regras Landlock de caminhos Linux. Não ganha root e não cria dispositivo TUN do sistema.

GOMAXPROCS é 2 e GOMEMLIMIT é 48 MiB por utilitário, um alvo flexível do runtime Go, não limite rígido de RAM. O trace de saúde/rotação reutiliza um único cliente OkHttp com dispatcher limitado, e o watcher usa outro cliente encerrado junto ao motor; não há criação de cliente/executor a cada sondagem. Um segundo túnel durante a troca aumenta temporariamente o consumo. A variante otimizada continua habilitando R8 e remoção de recursos. Não existe medição que comprove redução dos 450 MB observados no telefone; use a página Memória para separar UI, motor e outros processos do UID.

## Fontes e reconstrução

`standalone/installer-warp/PROVENANCE.json`, `GO-MODULES.json`, patches Android e três trechos de referência registram a origem. O script `standalone/scripts/extract-installer-reference.py` verifica os hashes e extrai dados, sem executar o instalador. `standalone/scripts/build-warp.sh` reconstrói os dois utilitários das revisões fixadas, com Go 1.26.4 e NDK 27.2.12479018. As 44 dependências Go efetivamente ligadas têm avisos/licenças incorporados em `core/src/main/assets/licenses/standalone-warp.txt`. As fontes originais dos dois utilitários acompanham os downloads.

A versão mantém as demais configurações locais de armazenamento, AGENTS.md, arquivos/projetos, exportação de conversas e ADB/root. As lacunas anteriores fora desta integração continuam documentadas; não há afirmação de paridade integral com todos os pacotes, agentes e modos desktop/Tor do ambiente Termux original.

## Validação

A validação desta revisão (testes JVM, lint e build ARM64) é executada no GitHub Actions; resultados e links ficam no PR e no resumo da entrega. Não houve cadastro Cloudflare no ambiente de testes, handshake WARP com perfil real, exaustão de cota Zen/DeepSeek, validação física ARM64/Android 17/Magisk ou comprovação de economia de RAM. Esses pontos precisam de teste no aparelho do usuário.
