# Versão 0.3 — configurações, ADB e memória

## Referências preservadas

O anexo `instalar-termux` enviado novamente em 06/12/2026 tem 4.101.460 bytes e SHA-256 `6fdd58aa1a868f8ff574d1ac5d6b081582d25625715dbe913002b7f3961978e2`, idêntico ao original no kit. O stub Bash contém dois ELF Go (ARM64 e x86_64). Foram apenas inspecionados; nenhum instalador foi executado. O motor do APK continua sendo o OpenCode oficial compilado para Android/Bionic, sem dependência do Termux.

A origem indicada https://gitlab.com/jekooo/opencode-infinite foi conferida com `git ls-remote`: HEAD `c01508dc9ae2f5db39d563fe931cdbd7a74f0952`, igual à cópia obtida anteriormente. O launcher fornecido permanece byte a byte intacto. O usuário esclareceu que usa o DeepSeek gratuito do OpenCode/Zen.

## Interface

Configurações locais usam agora o cabeçalho, cores, tipografia Inter e linhas agrupadas do módulo oficial de configurações. O menu abre páginas próprias para armazenamento, arquivos, agentes/configuração, ADB/root, motor/rede e memória. As listas de projetos e arquivos são virtualizadas. Mantidos SAF, acesso especial a arquivos, editor, exportação de conversas, projetos e AGENTS.md.

## Correção ADB

A versão anterior exigia que o certificado TLS do serviço de conexão fosse igual ao usado no pareamento. No AOSP Android 13 esses serviços geram chaves distintas: `pairing_server_new_no_cert` gera a identidade do pareamento; `daemon/auth.cpp` gera a identidade TLS do adbd. Essa comparação rejeitava conexões legítimas.

O pareamento continua protegido por SPAKE2 e TLS. Depois de parear, a primeira conexão local apresenta uma confirmação explícita da chave do serviço de conexão, com porta e SHA-256 de SPKI. A aprovação repete o handshake exigindo exatamente essa chave; a chave é persistida somente após sucesso. Mudanças posteriores de chave exigem nova confirmação. É confiança no primeiro uso, não comprovação criptográfica de que os dois serviços têm a mesma identidade. Um processo local malicioso poderia provocar uma primeira solicitação: confirme somente no aparelho esperado e na porta exibida pelo Android. Não há desativação global de TLS ou aceitação silenciosa de chaves novas.

A conexão também recria o objeto de chave privada após desconectar, pois a biblioteca destrói esse objeto ao fechar. A limpeza de pareamento tolera falhas anteriores à criação dos streams/contexto SPAKE e fecha o socket, com timeout de leitura de 15 segundos.

Referências AOSP fixadas: https://android.googlesource.com/platform/packages/modules/adb/+/android-13.0.0_r1/daemon/auth.cpp e https://android.googlesource.com/platform/packages/modules/adb/+/android-13.0.0_r1/pairing_connection/pairing_server.cpp .

## Memória

A variante `optimized` habilita R8 e redução de recursos, remove depuração e tooling de Compose e mantém o mesmo applicationId e assinatura da 0.2. O motor nativo não mudou. Não se promete uma redução específica dos aproximadamente 450 MB observados com root no telefone.

A página Memória coleta uma fotografia dos processos visíveis do próprio UID, separando interface, motor e outros filhos. Exibe PSS e RSS em KiB. Dados inacessíveis são `null`; totais incompletos são identificados. RSS não é aditivo porque inclui páginas compartilhadas. Não há amostragem contínua nem serviço adicional. Parar o motor libera seu processo e interrompe ferramentas; os chats permanecem no banco.

## WARP — pendente

O script original controla `warp-cli`/`warp-svc` de Linux e apaga/recria registros WARP. Esses componentes não estão disponíveis como API pública de controle do aplicativo WARP para Android. Esta versão apenas abre o aplicativo oficial Cloudflare instalado; não contém reconexão ou rotação automática, nem simula sucesso. O proxy HTTP(S) configurável existente permanece disponível.

O requisito solicitado de rotação automática após esgotar o DeepSeek gratuito/Zen continua pendente. Uma reconexão WARP não garante outro IP público; limites de conta, concorrência ou capacidade do serviço podem permanecer. Nenhum teste consumiu cota real ou criou registros WARP. Fontes: https://developers.cloudflare.com/warp-client/get-started/linux/ e https://developers.cloudflare.com/warp-client/known-issues-and-faq/ .

## Verificação

Build ARM64 optimized, lint sem erros, 193 testes JVM debug e 10 testes locais optimized passaram. A assinatura coincide com a 0.2, os 11 ELF ARM64 têm LOAD >=16 KiB e os cinco hashes de runtime foram conferidos. Testes Android e comparação de RAM foram interrompidos a pedido do usuário para entrega imediata; a tentativa de medição foi recusada por ainda não haver processo do motor durante o cold start do emulador. Não há resultado de economia de RAM nem validação ADB em dispositivo nesta versão. A validação no telefone ARM64 do usuário, Magisk e Android 17 permanece necessária.
