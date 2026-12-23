# OpenCode Local para Android · 1.3.0 ARM64

[Para Android 10, 11 ou 12, veja a edição de compatibilidade](docs/ANDROID-10.md).

Código da versão 103 para Android 13 ou superior em ARM64. O identificador é `ai.opencode.standalone.shared`. O ZIP contém o aplicativo Kotlin, as adaptações TypeScript, o JavaScript base distribuído, oito componentes ARM64, os testes e os scripts de compilação local.

- [O que funciona nos testes e o que falta implementar](PENDENCIAS.md)
- [Saída dos testes executados](docs/TESTES-130.txt)
- [Compilação e verificação do APK](docs/BUILD-130.txt)
- [Validação de privacidade, rede e outros recursos da base 1.0](docs/VALIDACAO-100.md)

## Primeira execução

1. Abra **Configurações → Motor e rede → Testar Codex neste aparelho**. O teste confere o binário e executa a consulta de versão local em uma pasta descartável. A confirmação não garante uma inferência completa.
2. No seletor **Build** do chat, escolha **Codex**. Se já existia um agente personalizado com esse nome, use o nome alternativo informado pelo teste, normalmente **Codex-cli**.
3. Se houver erro ao iniciar o CLI, mantenha o Build selecionado. Os arquivos do projeto continuam acessíveis no app. Não há mudança silenciosa de modelo ou agente.

## Nesta versão

- O chat pode mostrar os trechos de texto à medida que o provedor os envia. O processamento de ferramentas e a revisão de respostas provisórias continuam protegidos.
- O modo Build tolera várias leituras adiadas no mesmo lote. O agente ainda para após tentativas repetidas sem progresso.
- A busca por relevância prioriza palavras inteiras e próximas e aceita expressões entre aspas duplas. Uma alteração no arquivo invalida as posições salvas temporariamente.
- O editor recupera até seis abas com alterações locais na mesma conversa. Se o conteúdo original mudou, compare as versões antes de salvar. Reabrir o editor não altera o arquivo.
- Rascunhos são gravados após 300 ms sem edição e ao deixar a tela. Uma interrupção brusca antes da gravação pode perder as últimas teclas. O botão Salvar continua necessário para atualizar o arquivo utilizado pelo agente.

## Modo Codex

No chat local, toque no seletor de agente, normalmente **Build**, e escolha **Codex**. Escolha um modelo com suporte a ferramentas. O seletor de modelo, a conta, os custos e as permissões continuam os do provedor selecionado. Não há créditos ou login do ChatGPT incluídos. Build e Plan seguem disponíveis.

Abra uma conversa de teste com um arquivo de exemplo e peça para ler, alterar uma linha e reler o resultado. Confira as solicitações de permissão no chat. O modo Codex cria um processo local por turno e recebe o histórico pelo OpenCode. Ele acrescenta instruções e pode consumir mais contexto e memória. Consulte [Integração e limites](docs/CODEX-130.md).

A opção Ferramentas da conversa foi retirada dos três pontos. Anexos, pasta de trabalho, navegador, Shell e Visão de tela mantêm os outros acessos.

Para comparar Build e Codex com o mesmo modelo, veja o [exercício local de 12 critérios](standalone/eval/README.md). O mecanismo de recuperação e a rodada de revisão podem gerar chamadas adicionais ao provedor. O chat mantém os custos e limites da sua conta.

## Como usar os projetos

1. Abra **Projetos** na lateral e toque em **Novo projeto**.
2. Em **Instruções**, escreva as regras do projeto e registre decisões em **Memória**. Em **Skills**, salve rotinas em Markdown e marque quais ficam ativas. Todo texto ativo pode ser enviado ao provedor escolhido. Mantenha credenciais fora desses campos.
3. Em **Arquivos**, escolha a pasta de trabalho dos próximos chats. Com autorização de armazenamento, uma opção é `/storage/emulated/0/Opencode/`. Cada conversa usa sua própria subpasta. Sem uma seleção, o app usa o armazenamento privado.
4. Adicione os arquivos comuns. Um novo chat recebe cópias em `project-files/`. Para conversas que já existem, abra a pasta no chat e toque em **Sincronizar arquivos do projeto**. O comando inclui os nomes ausentes e preserva as edições locais.
5. Na aba **Chats**, crie uma conversa ou filtre a lateral por projeto. Use o X ao lado do nome para voltar à lista completa.

O aplicativo de produção e o Lab têm identificadores diferentes. Mantenha a instalação antiga até conferir seus dados. Uma exportação filtrada omite informações que podem ser necessárias para restaurar a conversa inteira.

## Verificação local

A suíte independente usa Java com o módulo jdk.compiler, Node 24 e Python 3.11 ou superior. Ela roda sem SDK Android. O último comando abaixo requer Chromium e Playwright e é opcional.

```bash
bash standalone/scripts/test130.sh
python3 standalone/tests/layout-inspector.py
```

## Compilação Android local

Use Linux x86-64, Gradle 9.8.2 no PATH, JDK 21 para o Gradle e toolchain JDK 17, Python 3.11 ou posterior, Android SDK Platform 37.1 e Build Tools 36.0.0. Configure ANDROID_HOME. Se necessário, indique as pastas dos dois JDKs em org.gradle.java.installations.paths.

```bash
bash standalone/scripts/build-local.sh
```

O script valida as bibliotecas incluídas na source e gera `app/build/outputs/apk/optimized/app-optimized-unsigned.apk`. Ele usa os repositórios Maven configurados no projeto. Com todas as dependências já em cache, acrescente `--offline`. Para recompilar também o motor a partir da base distribuída, consulte [Motor local](standalone/local-engine/README.md).

O Android exige assinatura para instalar. Use a sua própria chave e mantenha a mesma para todas as suas atualizações. A chave privada usada na compilação local não faz parte deste pacote. Se a assinatura for diferente da versão já instalada com o mesmo identificador, o Android recusará a atualização. Preserve os dados antes de qualquer troca de instalação.

Para verificar o APK que você assinou, configure o PATH com os Build Tools e informe o SHA-256 do certificado esperado, em minúsculas, sem separadores.

```bash
bash standalone/scripts/check-130.sh "$APK" "$CERT_SHA256"
```

## Escopo

O ZIP traz a integração e o binário compilado do CLI. As fontes Rust externas do Codex não estão incluídas. A versão incluída usa a base JavaScript do motor OpenCode 2.5.1 distribuído com a 0.9.8. Os scripts históricos de compilação a partir dos repositórios originais continuam disponíveis separadamente. Para reproduzir esta compilação, use o roteiro local acima.
