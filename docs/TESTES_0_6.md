# Validação da versão 0.6

Build ARM64 otimizado: `assembleOptimized lintOptimized testDebugUnitTest :server:testDebugUnitTest :feature:composer:testDebugUnitTest`, CI=true, versão 6 / 0.6.0-agents-browser. BUILD SUCCESSFUL. Lint: zero erros; avisos de localização/estilo e verificações preexistentes permanecem documentados no relatório.

## JVM

- app: 214 casos, zero falhas.
- server: 369 casos, zero falhas; dois contratos externos ignorados, sem servidor/credenciais opt-in.
- composer: 215 casos, zero falhas.

Inclui salvamento e restauração real, edição concorrente, conteúdo/ordem/duplicação/exclusão dos agentes, configuração nativa gerada a partir do Markdown, validação de URL, extração Java real e proteção de caminhos ZIP. O fluxo APKLint com transporte controlado verifica zero requisições antes do consentimento, engine jadx, output download, bytes enviados, ZIP extraído no projeto e recusa sem upload.

## Android real em emulador x86_64 (TCG, sem KVM)

- Motor nativo autenticado e criação de sessão, descoberta MCP, ponte SPAKE2, wgcf e wireproxy sob UID normal. Proxy exige autenticação (HTTP 407 sem credenciais).
- Queda forçada do filho nativo: serviço reiniciou, sessão e arquivo permaneceram acessíveis.
- Agente personalizado aparece no catálogo real após ativação do plugin nativo. Instruções acima de 128 KiB e exemplos literais `{env:HOME}` / `{file:...}` chegam sem expansão indevida. Nenhuma sessão artificial de bootstrap é criada.
- Pareamento Wi-Fi real, confirmação/pinagem do certificado, comandos como UID 2000, três comandos `sleep 2; printf ...` em paralelo em menos de 5,5 s, fechamento das configurações sem desconectar, comando chamado pelo MCP e reconexão com pinagem. Probe foi executado com opt-in; não se contou a execução padrão ignorada como PASS.
- Navegador com System WebView: abrir página de fixture local, inspecionar DOM/paginar por seletor, preencher, clicar, screenshot real, JavaScript negado antes e executado depois da autorização na UI, controle manual bloqueando ações/screenshot/fechamento, retorno à IA, arquivo escolhido apenas após consentimento nativo, abas, histórico, scroll, download para o projeto e fechamento após término/limpeza da transferência.
- Sonda Java sem dependências AndroidX/Kotlin abriu as telas do APK minificado e executou as ferramentas WARP. A fixture x86 troca somente bibliotecas nativas/manifesto de hashes e conserva bytes de todos os DEX e recursos do APK ARM64.

O System WebView 101 antigo da imagem TCG falhou no renderizador, inclusive no shell de teste do sistema. O ambiente foi atualizado para um build oficial Chromium/WebView 161 x86_64, com assinatura pública de teste AOSP para compatibilidade com a imagem. Multiprocessamento foi reativado. Esse provedor não é distribuído no APK; o app usa a WebView do próprio Android. O app recupera renderizadores e preserva abas; falhas repetidas apresentam erro real, sem derrubar o processo do chat. A demora do TCG não foi apresentada como benchmark do telefone.

## APKLint externo

Somente o APK mínimo de teste autorizado (12.691 bytes; SHA-256 fb66c0b5505f976ad7645d1219bbe2c97223ab468af753294c0624b7569ef94c) foi enviado. Upload, início, progresso 45/65/100, Download ZIP e extração terminaram: oito entradas, três arquivos Java. Nenhum APK do usuário, conversa, projeto ou credencial foi enviado. Não se executou fallback JADX local. Um GET posterior com o User-Agent do app alcançou a API; o job antigo já havia expirado (404), conforme a retenção do serviço. URLs assinadas não foram incluídas na entrega.

## Artefato e limites

13 ELF exclusivamente ARM64, sete digests do runtime conferidos e todos os segmentos PT_LOAD alinhados em pelo menos 16 KiB. Zipalign, assinatura e pacote/versão foram verificados. Certificado de atualização preservado; minSdk 33. Evidências em `standalone-evidence/device-0.6/`.

Não houve telefone ARM64 físico conectado. Não se mediu redução percentual de RAM no aparelho, não se esgotou uma cota real Zen e não se registrou uma conta/túnel Cloudflare real durante estes testes. A meta de menos de 300 MB PSS em conversas normais depende do contexto, aparelho e ferramentas; navegador/compilação podem excedê-la. Não há cap de heap ou encerramento de comandos para aparentar atingir a meta. A medição do emulador, quando disponível na evidência, identifica separadamente ABI, processos e cenário; não equivale ao telefone.
