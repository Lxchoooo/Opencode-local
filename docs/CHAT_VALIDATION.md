# Registro de validação de desenvolvimento

O APK ARM64 0.7.2-recovery da revisão 175def3 tem SHA-256 f204f09a3a1c900d93c62a0b663978a080d676bb21a2a82dafd2e87f7b38fd26. O identificador ai.opencode.standalone.recovery e a assinatura de desenvolvimento permitem atualizar as prévias 0.7 e 0.7.1. Não substitui a 0.6 nem migra suas conversas. Assinatura v2, alinhamento de 16 KiB, ABI ARM64 exclusiva e sete hashes do manifesto standalone foram verificados. O arquivo de fontes exclui chaves privadas e binários de teste x86.

Foram aprovados 225 testes JVM selecionados em rodadas de regressão, sendo 50 em app.local, 4 na biblioteca ADB, 110 em session, 15 em transcript, 11 em composer, 9 em drawer, 16 em media e 10 em server. Não corresponde à suíte completa do upstream.

Na rodada de desenvolvimento da 0.7.2 passaram dez testes instrumentados distintos no Android 13 x86_64, em séries separadas. Cinco cobrem a nova interface de MCP, shell real, comando de 33 s, cancelamento de um subprocesso e o Worker com aprovação por hash. Três cobrem WebView e comparador/isolamento. Um verifica seleção dos 11 modelos oferecidos, sem inferência. Um realiza pareamento Wi-Fi real e chamadas MCP com UID 0, com su local desativado, fechamento da Activity, três chamadas concorrentes de 33 s e revogação.

A primeira tentativa de interface foi bloqueada por um ANR de com.android.systemui durante a inicialização emulada. Após recuperar o System UI, a série passou. O teste de ADB revelou BufferOverflowException no pacote OPEN com texto UTF-8. O buffer usava caracteres em vez de bytes, afetando a própria mensagem Root indisponível. O defeito foi corrigido e a regressão verifica ASCII, acentos, caracteres chineses e emoji. O teste real de pareamento/root passou depois da correção. O adbd do emulador foi configurado temporariamente como root sem Magisk e restaurado ao modo não root ao final. Não há certificação de comportamento em aparelhos ARM64 reais.

No emulador x86_64 com Android 13, os ensaios instrumentados passaram em rodadas distintas para autenticação e criação de sessão, registro MCP, SPAKE2, execução por 33 segundos, agente Markdown real e seleção dos 11 modelos de conversa disponíveis sem chave. Os testes instrumentados não comprovam o desempenho de um dispositivo ARM64.

O motor Linux 2.5.1 com provedor de teste local recebeu uma solicitação pelo endpoint de prompt, executou um comando de 33 segundos, gravou agent-output.txt e concluiu a mensagem. O teste verificou uma chamada de shell com saída de processo 0. A memória observada aqui se refere apenas ao processo Linux.

## Descompilação

Em 12/12/2026 a página pública do APKLint informou a mudança para [Toolvito](https://toolvito.com/developer-tools/android-and-apk/apk-decompiler/). O modo apk-decompiler de T3015 aceita até 524288000 bytes. O cliente usa JADX e aceita o ZIP após verificar tamanho e SHA-256. O nome MCP apklint_decompile foi mantido por compatibilidade. Não há execução automática de JADX local.

O teste externo usou exclusivamente o APK sintético autorizado de 8617 bytes. O serviço criou a tarefa, recebeu o arquivo e devolveu um ZIP de 2982 bytes que continha sources/defpackage/Fixture.java. O hash SHA-256 conferido foi 6f54ec576e825a2105eb469c79378df919fd74c4607a709add55c8d5c47756b7.
O teste externo utilizou o protocolo HTTP diretamente. O teste do cliente Kotlin usou um transporte de teste controlado. Não houve envio do aplicativo reconstruído nem teste real de 500 MB.

## Navegador integrado

Na revisão f693ca5, BrowserInstrumentedTest passou em 75,102 s no Android 13 x86_64 emulado sem KVM com WebView do sistema 161.0.8217.0 de teste instalado somente no emulador. O app não empacota esse provedor. A página de teste e o servidor de arquivos eram locais. O teste usou o dispatcher MCP, conferiu o resultado do preenchimento e clique, a inspeção do DOM, a recusa de JavaScript antes da autorização e o título após autorização, a captura de tela, a transferência do controle, o bloqueio de ações da IA durante controle manual, a seleção autorizada de um arquivo sintético, abas, histórico e conteúdo baixado. A seleção foi conferida pelo tamanho no DOM, sem enviar o arquivo a terceiros. O teste não mede fluidez em aparelho real.


## Verificação da revisão fea0a02

A compilação assembleOptimized passou. Assinatura v2, alinhamento de 16 KiB, ABI das 13 bibliotecas e hashes dos sete binários do runtime conferidos. Os testes Android foram executados em compilações de desenvolvimento x86_64 durante a implementação. Não houve instalação do binário ARM64 em aparelho físico.

CardRenderTests e PromptRenderTests usaram Android simulado com Robolectric e Compose em 360 dp. A suíte verificou os dez tipos de cartões, a troca de ordem, o resultado percentual, a correção do quiz, fixação, sincronização após adesão, isolamento por projeto, duplicação e inserção no rascunho. Os testes de desenho verificaram pixels exportados e preservação do original. scripts/check.sh parou na validação de traduções ausentes para 55 localidades, sem falha indicada em pt-BR. O lint global e a bateria completa não foram validados.

Comando Gradle da seleção de testes, após configurar o SDK e a JDK do projeto

```bash
./gradlew :feature:media:testDebugUnitTest --tests '*ImageDrawing*Tests' :feature:session:testDebugUnitTest --tests '*SessionLinkTests' --tests '*SessionSheetTests' --tests '*ChatPersistenceTests' --tests '*ChatWorkspaceTests' --tests '*PromptRenderTests' --tests '*PastedText*' --tests '*SendOutboxTests' --tests '*Autocomplete*' :feature:composer:testDebugUnitTest --tests '*Autocomplete*' :feature:transcript:testDebugUnitTest --tests '*NativeCardTest' --tests '*CardRenderTests' :app:testDebugUnitTest --tests 'ai.opencode.app.local.*' :feature:drawer:testDebugUnitTest --tests '*SessionLinkTests' --tests '*SessionSheetTests' --tests '*HomeFeatureTestsMovedSessions.passageDraftIsIsolated' :server:testDebugUnitTest --tests '*AgentOrderTest' --tests '*ResponseMetadataTest' --tests '*TranscriptCachePersistenceTests' --continue
```
