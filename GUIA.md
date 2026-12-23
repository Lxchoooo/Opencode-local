# OpenCode Local para Android · 1.4.0 ARM64

[Para Android 10, 11 ou 12, veja a edição de compatibilidade](docs/ANDROID-10.md).

Versão **1.4.0**, código interno **104**, para Android 13 ou superior em ARM64. O identificador é `ai.opencode.standalone.shared`. A edição 10+ usa `ai.opencode.standalone.compat10` e API mínima 29. O projeto contém o aplicativo Kotlin, as adaptações TypeScript, o JavaScript base distribuído, oito componentes ARM64 e os scripts de compilação e verificação.

- [O que funciona nos testes e o que falta](PENDENCIAS.md)
- [Configurações locais, armazenamento, ADB e root](docs/CONFIGURACOES_LOCAIS.md)
- [Compilação e verificação do APK](docs/BUILD.md)
- [Notas da versão 1.4.0](docs/releases/1.4.0.md)
- [Validação de privacidade, rede e outros recursos da base 1.0](docs/VALIDACAO-100.md)

## Primeira execução

1. Ao abrir, leia o aviso de **acesso a todos os arquivos** (Android 11+). Ele explica que o acesso é amplo, que comandos podem alterar ou apagar dados e que o Android ainda protege dados de outros aplicativos e `Android/data`. Use **Abrir configurações do Android** somente se quiser conceder; **Depois** permite continuar. No Android 10, use a pasta privada e a importação pelo seletor de documentos.
2. Se um gerenciador de root conhecido for detectado, o app mostra um aviso uma vez por versão com o botão para abrir o gerenciador. Ele também está em **Configurações locais → Motor e rede → Abrir configurações do gerenciador de root**. O app não instala nem ativa root por conta própria.
3. Abra **Configurações → Motor e rede → Testar Codex neste aparelho** se quiser usar Codex. O teste confere o binário e executa a consulta de versão local. A confirmação não garante uma inferência completa.
4. Em **Projetos → Novo projeto**, crie um projeto de teste, escolha o provedor e o modelo. No seletor de agente do chat ficam **Build**, **Plan**, **Codex** e o novo **Jailbreak**.
5. Escolha **Jailbreak** para usar o agente integrado. Ele recebe automaticamente as instruções anexadas desta versão como prompt de sistema; não é preciso criar arquivo em `.config/opencode`. Se existir um agente personalizado antigo chamado Jailbreak, ele continua válido na configuração.
6. Para ADB ou root, autorize explicitamente em **Configurações locais → Motor e rede**. O fluxo de pareamento Wi-Fi e o teste de UID 0 continuam separados; depois de autorizada, a rota executa comandos sem o antigo limite de diagnósticos.

## Nesta versão

- **Agente Jailbreak integrado**, ao lado de Build, Plan e Codex, com o prompt anexado aplicado automaticamente.
- **Aviso inicial de armazenamento**: riscos claros, caminho em Configurações do Android e botão para abrir a permissão; o Android 10 não mostra esse aviso porque a permissão especial não se aplica do mesmo modo.
- **Root visível**: aviso no início quando um gerenciador conhecido está presente e atalho nas configurações locais. A detecção é apenas um aviso; a autorização real continua no gerenciador de root.
- **Sem limite de diagnóstico**: a opção que restringia ADB e root a diagnósticos foi removida do app. As rotas autorizadas executam comandos arbitrários; as permissões e os botões explícitos continuam obrigatórios.
- **Assinatura nova**: as duas edições 1.4.0 usam uma chave gerada exclusivamente nesta versão. Nenhum dos APKs 1.4.0 atualiza por cima dos APKs 1.3.0, inclusive no Android 13+; exporte os projetos, desinstale a versão antiga e instale a 1.4.0. O certificado público e o SHA-256 estão anexados à versão.

## Como usar os projetos

1. Abra **Projetos** na lateral e toque em **Novo projeto**.
2. Em **Instruções**, escreva as regras do projeto e registre decisões em **Memória**. Em **Skills**, salve rotinas em Markdown e marque quais ficam ativas. Todo texto ativo pode ser enviado ao provedor escolhido. Mantenha credenciais fora desses campos.
3. Em **Arquivos**, escolha a pasta de trabalho dos próximos chats. Com autorização de armazenamento, uma opção é `/storage/emulated/0/Opencode/`. Cada conversa usa sua própria subpasta. Sem uma seleção, o app usa o armazenamento privado.
4. Adicione os arquivos comuns. Um novo chat recebe cópias em `project-files/`. Para conversas existentes, abra a pasta no chat e toque em **Sincronizar arquivos do projeto**.
5. Na aba **Chats**, crie uma conversa ou filtre a lateral por projeto.

O aplicativo de produção e o Lab têm identificadores diferentes. Mantenha a instalação antiga até conferir seus dados. Uma exportação filtrada omite informações que podem ser necessárias para restaurar a conversa inteira.

## Verificação local

A suíte independente usa Java com o módulo jdk.compiler, Node 24 e Python 3.11 ou superior. Ela roda sem SDK Android. Para os testes Kotlin e a compilação do APK, use o GitHub Actions ou um ambiente com Android SDK 37.1, Build Tools 36.0.0 e JDK 21.

```bash
bash standalone/scripts/test140.sh
```

O fluxo **Testes do OpenCode Local** executa `test140.sh`. Os testes Kotlin específicos de agentes e dispositivos rodam com `./gradlew :app:testDebugUnitTest --tests 'ai.opencode.app.local.LocalV6FilesTests' --tests 'ai.opencode.app.local.LocalDeviceBridgeTests'`.

## Compilação Android local

Use Linux x86-64, Gradle 9.8.2, JDK 21 para o Gradle e toolchain JDK 17, Python 3.11 ou posterior, Android SDK Platform 37.1 e Build Tools 36.0.0. Configure `ANDROID_HOME`. Restaure primeiro as bibliotecas:

```bash
curl -fL -o OpenCode-1.3.0-Pastas-source.zip https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-source.zip
grep 'source.zip$' docs/releases/SHA256SUMS | sha256sum -c -
python3 scripts/restore-runtime.py OpenCode-1.3.0-Pastas-source.zip
bash standalone/scripts/build-local.sh
```

O script valida as oito bibliotecas e gera `app/build/outputs/apk/optimized/app-optimized-unsigned.apk` para Android 13+. Para Android 10 a 12, acrescente `-Pandroid10Compat=true`. No GitHub Actions, o fluxo **OpenCode 1.4.0 ARM64 · Produção assinada** compila as duas edições, gera uma chave nova, assina, confere os manifestos, o runtime, o alinhamento e o certificado, destrói a chave privada e publica a versão `v1.4.0` com APKs, certificado público, checksums e documentação.

O Android exige assinatura para instalar. Para sua chave local, mantenha a mesma em todas as atualizações. Se a assinatura for diferente da versão já instalada com o mesmo identificador, o Android recusará a atualização; preserve os dados antes de qualquer troca. Nem o 13+ nem o 10+ 1.3.0 são atualizáveis para o 1.4.0 pela mudança de chave.

Para verificar um APK 1.4.0 assinado com a chave nova, pegue o SHA-256 do certificado nas notas ou em `OpenCode-1.4.0-certificado.txt`, configure o PATH com Build Tools 36.0.0 e cmdline-tools e informe o valor em minúsculas, sem separadores:

```bash
bash standalone/scripts/check-140.sh "$APK" "$CERT_SHA256"
```

## Escopo

O projeto inclui a integração e o binário compilado do CLI. As fontes Rust externas do Codex não estão incluídas. A versão incluída usa a base JavaScript do motor OpenCode 2.5.1 distribuído com a 0.9.8. Os scripts históricos de compilação a partir dos repositórios originais continuam disponíveis separadamente. Para o código de produção desta versão, use o roteiro acima.
