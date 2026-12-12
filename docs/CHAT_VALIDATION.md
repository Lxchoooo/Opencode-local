# Registro de validação de desenvolvimento

O APK ARM64 privado da revisão 2391657 tem SHA-256 e05936f99f3b3a97ef9f28d091941ec48e69a553f0390323f358e3fee25909ed. O identificador ai.opencode.standalone.recovery permite instalação paralela. A assinatura de desenvolvimento não substitui a 0.6 nem migra conversas. Assinatura v2, alinhamento de 16 KiB e sete hashes do manifesto standalone foram verificados. O arquivo de fontes inclui os binários ARM64 e exclui chaves privadas e artefatos de teste x86.

Foram aprovados 136 testes JVM selecionados, sendo 40 em app, 67 em session, 8 em transcript, 11 em composer, 1 em drawer e 9 em server. Não corresponde à suíte completa do upstream.

No emulador x86_64 com Android 13, os ensaios instrumentados passaram em rodadas distintas para autenticação e criação de sessão, registro MCP, SPAKE2, execução por 33 segundos, agente Markdown real e seleção dos 11 modelos de conversa disponíveis sem chave. Os testes instrumentados não comprovam o desempenho de um dispositivo ARM64.

O motor Linux 2.5.1 com provedor de teste local recebeu uma solicitação pelo endpoint de prompt, executou um comando de 33 segundos, gravou agent-output.txt e concluiu a mensagem. O teste verificou uma chamada de shell com saída de processo 0. A memória observada aqui se refere apenas ao processo Linux.

## Descompilação

Em 12/12/2026 a página pública do APKLint informou a mudança para [Toolvito](https://toolvito.com/developer-tools/android-and-apk/apk-decompiler/). O modo apk-decompiler de T3015 aceita até 524288000 bytes. O cliente usa JADX e aceita o ZIP após verificar tamanho e SHA-256. O nome MCP apklint_decompile foi mantido por compatibilidade. Não há execução automática de JADX local.

O teste externo usou exclusivamente o APK sintético autorizado de 8617 bytes. O serviço criou a tarefa, recebeu o arquivo e devolveu um ZIP de 2982 bytes que continha sources/defpackage/Fixture.java. O hash SHA-256 conferido foi 6f54ec576e825a2105eb469c79378df919fd74c4607a709add55c8d5c47756b7.
O teste externo utilizou o protocolo HTTP diretamente. O teste do cliente Kotlin usou um transporte de teste controlado. Não houve envio do aplicativo reconstruído nem teste real de 500 MB.

## Navegador integrado

Na revisão f693ca5, BrowserInstrumentedTest passou em 75,102 s no Android 13 x86_64 emulado sem KVM com WebView do sistema 161.0.8217.0 de teste instalado somente no emulador. O app não empacota esse provedor. A página de teste e o servidor de arquivos eram locais. O teste usou o dispatcher MCP, conferiu o resultado do preenchimento e clique, a inspeção do DOM, a recusa de JavaScript antes da autorização e o título após autorização, a captura de tela, a transferência do controle, o bloqueio de ações da IA durante controle manual, a seleção autorizada de um arquivo sintético, abas, histórico e conteúdo baixado. A seleção foi conferida pelo tamanho no DOM, sem enviar o arquivo a terceiros. O teste não mede fluidez em aparelho real.
