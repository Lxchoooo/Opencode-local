# Atualização 0.2.0 — 06/12/2026

Acesso a armazenamento, arquivos privados, AGENTS/configuração e root/ADB agora têm uma área própria nas configurações principais. O guia de uso e os limites estão em CONFIGURACOES_LOCAIS.md. O APK mantém o ID/chave debug anterior e usa versionCode 2; a atualização não exige desinstalar o aplicativo.

Verificação desta atualização:

- Build/lint/testes de todos os módulos: PASS com menor paralelismo após liberar processos antigos de build. XML: 3.846 casos, 3 ignorados, zero falhas/erros. A suíte app inclui seis testes novos de edição/limites de arquivos; o servidor inclui regressão da identidade local estável.
- Android 13 x86_64: 6 testes instrumentados PASS, incluindo motor/auth/sessão/configuração gerada/exportação, SPAKE2 nativo, DocumentsProvider com escrita/leitura e bloqueio de escape, shell com stderr/exit, tela de configurações e leitura de armazenamento com grant. O cenário de armazenamento confirmou leitura por Java e pelo shell do app.
- Contraprova sem grant: 1 teste PASS, confirmando que o arquivo de fixture não podia ser lido e que a falha do shell era preservada. A autorização foi alterada via ADB somente no emulador de desenvolvimento; o APK abre a tela oficial do Android para o usuário autorizar.
- PT-BR: verificador sem avisos; tela capturada/revisada em telefone 360×640 dp e tablet 1280×800 dp. O caso de UI no tablet também passou. A janela usa insets/status bar corretamente.
- A assinatura é a mesma da versão 0.1.0. ABI, manifesto/hashes e alinhamento dos ELFs são verificados na montagem final.

A primeira tentativa ampliada encontrou uma importação ausente no teste novo; foi corrigida. Durante pressão de memória no host, dois workers de teste não conectaram no prazo de 120 s. A repetição com dois workers passou. O emulador apresentou alertas ANR de system/systemui, que bloquearam inicialmente a inspeção. Após remover os alertas, a tela foi revisada. O primeiro teste de acessibilidade também foi corrigido para aguardar a janela e percorrer a árvore virtual Compose, em vez de depender de busca textual não suportada pelo provider. As falhas iniciais e o resultado final estão preservados em standalone-evidence/settings-0.2. Os XML manuais dessa pasta são uma conversão dos eventos reais do AndroidJUnitRunner; os logs brutos estão ao lado.

**Ainda dependem do aparelho:** Android 17/Moto G34 com esta atualização, Magisk/su real, pareamento/conexão ADB Wi-Fi completos, revogação/retomada e RAM/CPU/bateria antes/depois. As outras lacunas da matriz original — isolamento de subprocessos por chat, VT completo, Git de rede, toolchains opcionais e migração transacional integral — não foram declaradas resolvidas. Não se usa RAM do emulador/host ou tamanho do APK como benchmark do telefone.

---

# Histórico da versão 0.1.0 — 06/12/2026

**Não pronto para uso diário.** Há código e APK reais, mas a matriz abaixo ainda contém requisitos não cumpridos. Nenhuma inferência ou credencial de provedor real foi utilizada. O teste de conversa usa um servidor OpenAI-compatible local de fixture, identificado no log.

## Ambientes

- Host Linux x86_64; JDK 17; Android SDK 37.1; NDK r27c; Bun 1.4.4; Gradle original 9.8.2.
- Motor ARM64 Bionic executado com QEMU user-mode 7.2 e linker/libc de uma imagem Android 13 ARM64. Esse teste executa o ELF Bionic, mas o shell filho usado no harness é /bin/sh do host. Não é teste de SELinux/Package Manager Android ARM64.
- Android 13/API 33 em emulador x86_64, TCG sem KVM. Motor Bionic x86_64 compilado do mesmo código e biblioteca PTY compilada com NDK. O teste direto em /data/local/tmp é executado como shell uid 2000: não comprova sozinho o UID/sandbox/lifecycle de um APK.
- Moto G34/LineageOS/Android 17 não conectado. Benchmark antigo indisponível.

## Evidências executadas

- Verificação SHA-256 dos três originais: PASS; repetida ao preparar a entrega.
- Motor ARM64: /system/bin/linker64 e dependências libc.so/libm.so/libdl.so, versão 2.4.4; autenticação 401/200; sessão criada/listada; PTY criou arquivo e retornou exit 7. Log engine-arm64-bionic.log.
- Conversa fixture: o agente oficial recebeu a mensagem, usou a ferramenta shell, gravou agent-output.txt com conteúdo esperado e concluiu com FIXTURE_REPLY_OK. Houve chamadas de streaming ao servidor de fixture; nenhuma chamada a serviço de IA real. Log mock-provider-chat.log. A shell desse cenário é a do host, não Android ARM64.
- Biblioteca C PTY no host: 4 testes PASS — controlling terminal/resize/stdout/stderr/arquivo; Ctrl-C com shell sobrevivendo; código de saída e exec inexistente; sinal enviado ao job foreground. Não substituir por alegação de validação no telefone.
- Git Bionic ARM64: versão 2.52.0; init/status e detecção de arquivo não rastreado PASS sob QEMU. Sem suporte HTTPS/SSH neste build.
- ripgrep Bionic ARM64: versão 15.1.0 executada; NEON, sem PCRE2.
- Motor em Android x86_64: /api/info 2.4.4, 401 sem senha, 200 autenticado, sessão criada, PTY /system/bin/sh gravou arquivo e retornou exit 7. PASS para execução do motor/PTY naquele emulador. O harness ADB não observou término pelo EOF dentro de 30 s e foi encerrado; lifecycle de ownership precisa do teste dentro do APK.
- APK ARM64: assinatura debug própria v2 verificada, ID ai.opencode.standalone.debug, target 37, somente ABI arm64-v8a. Todos os ELFs empacotados têm LOAD alignment >=16 KiB; runtime SHA-256 coincide com o manifesto. Detalhes em apk-elf-report.json e apk-signature.log. O checksum do APK final está em SHA256SUMS na raiz da entrega.

## Matriz de aceitação

| ID | Estado | Resultado e limite |
| --- | --- | --- |
| A01 | NÃO TESTADO ARM64 | APK construído; instalação e primeiro uso em Android ARM64 ainda faltam. |
| A02 | PASS parcial | ELF Bionic ARM64 e versão/servidor executados sob QEMU; sem rootfs/glibc. Compatibilidade Android/SELinux ARM64 precisa de aparelho. |
| A03 | PASS fixture / NÃO TESTADO real | Agente, streaming, ferramenta e arquivo funcionaram no harness. UI→provedor real/cancelar/retomar completos pendentes. |
| A04 | PASS parcial | PTY real validado no host e engine Android x86_64; viewer não suporta VT de tela cheia. ARM64 Android pendente. |
| A05 | PASS parcial | Shell, Git init/status e rg ARM64; ferramenta shell no fluxo do agente. Toolchains opcionais e Git de rede ausentes. |
| A06 | INCOMPLETO | Validação canônica e importação SAF implementadas; não existe sandbox de subprocessos por chat/UID. SAF em hardware pendente. |
| A07 | NÃO TESTADO completo | Direto/proxy e TLS preservados em código. Offline/online, proxy autorizado, 429/Retry-After e revogação precisam de ensaio dedicado. |
| A08 | NÃO TESTADO | Pairing SPAKE2 nativo, TLS, pinagem, descoberta e shell explícito implementados. A troca criptográfica local passou; hardware/depuração sem fio não disponíveis. |
| A09 | INCOMPLETO | Lease/stdin e stop implementados; nenhum reenvio automático de ações. Background/kill/lockscreen e restauração do APK não concluídos. |
| A10 | PASS parcial | Loopback+auth e hashes testados; segredos app Keystore, backups desativados. Teste entre UIDs e armazenamento de tokens upstream em repouso pendentes. |
| A11 | INCOMPLETO | App original intacto e projeto SAF copiado em raiz nova. Migração transacional de chats com backup/rollback não implementada. |
| A12 | PASS parcial | APK, assinatura, ABI, hashes, fontes e scripts/CI manual entregues. CI hospedada e reprodução bit a bit em outra máquina não executadas; revisão completa das licenças transitivas permanece aberta. |

A lista DEPENDENCIES-build.csv contém metadados de 1565 pacotes resolvidos pelo build (inclui desenvolvimento e pacotes de outras plataformas). Não é uma alegação de que todos esses pacotes estejam no APK nem de auditoria jurídica concluída. As licenças de UI, engine, Bun, Git, rg e ADB estão junto do código/APK.

## Tradução

A verificação PT-BR passou sem avisos. A verificação global de traduções permanece com pendências: as 34 strings novas do painel têm inglês e PT-BR; faltam traduções para os demais idiomas originais. Não se alterou o validador para esconder essa lacuna.

## RAM e estabilidade

| Cenário no mesmo Moto G34 | Antigo PSS | Novo PSS | Diferença |
| --- | --- | --- | --- |
| Início frio/quente | NÃO MEDIDO | NÃO MEDIDO | Pendente |
| Ocioso | NÃO MEDIDO | NÃO MEDIDO | Pendente |
| Streaming | NÃO MEDIDO | NÃO MEDIDO | Pendente |
| Terminal/Git | NÃO MEDIDO | NÃO MEDIDO | Pendente |
| MCP | NÃO MEDIDO | NÃO MEDIDO | Pendente |
| Background/retomada | NÃO MEDIDO | NÃO MEDIDO | Pendente |

Não se inferiu RAM pelo tamanho do APK/ELF, nem se inventou percentual de economia. O painel de ferramentas instrumenta PSS/RSS sob demanda. CPU, ANR/crashes e wake locks precisam de teste prolongado no aparelho. O app não adquire wake lock. A variante minificada do bundle causou SIGSEGV em QEMU e foi descartada; a variante entregue não é minificada.

## Testes Gradle e APK no emulador

A suíte app final passou com 185 testes, zero falhas, após a integração de lifecycle e SPAKE2 nativo. O teste adicional SPAKE2 revelou uma falha no port Java, que foi descartado. A ponte própria para AOSP BoringSSL passou no teste JNI do host (acordo de chaves, silêncio de stdout e destruição idempotente). O port C de referência também foi descartado por usar rand() para segredo efêmero. Nenhum dos dois é distribuído no APK.

A primeira execução instrumentada terminou o Gradle, mas executou zero casos por falta do runner. Após corrigir a dependência, o XML confirmou 1 caso executado, 0 falhas: engine empacotado iniciou sob UID 10128 e PID filho do processo do app, exigiu autenticação e criou sessão no Android x86_64. Isso valida o mecanismo de execução em nativeLibraryDir naquele Android, sem root ou targetSdk antigo. A execução final confirmou 2 casos, zero falhas: autenticação/sessão do engine e acordo SPAKE2 nativo no Android x86_64. XML e logs estão em standalone-evidence.

O emulador TCG mostrou ANR de system_server em uma tentativa de inspeção visual. A revisão visual completa de telefone/tablet e uso prolongado permanecem NÃO TESTADOS. Não se confundiu essa limitação com um benchmark ARM64 ou com ausência de crashes.

## Verificação ampliada de todos os módulos

`assembleDebug lintDebug testDebugUnitTest` concluiu com BUILD SUCCESSFUL para todos os módulos no modo `CI=true` previsto pela base original. Os XML finais registram 3839 casos, 3 ignorados e zero falhas/erros. Dois casos ignorados são contratos live que exigem servidor/credenciais opt-in; o terceiro é o benchmark de parsing de Markdown ignorado pela base. Nenhum foi apresentado como executado. A primeira tentativa fora de CI falhou apenas no limite de 50 ms de um teste original de mídia: levou 70,842 ms no host compartilhado. O teste já dispensa esse limite em CI; não se alterou o teste ou o código de mídia para obter o resultado. Esse PASS funcional não é benchmark do telefone. Logs das duas tentativas e XML estão em standalone-evidence.

O harness parametrizado de conversa foi repetido em diretório novo com estado separado do projeto e confirmou ferramenta/arquivo/resposta. Uma tentativa anterior dentro da árvore do repositório atingiu timeout e está preservada como evidência de teste; o harness entregue inicializa seu repositório isolado e limita tempo de espera.
