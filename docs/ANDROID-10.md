# OpenCode Local 10+ para ARM64

Para Android 10, 11 e 12, escolha [OpenCode-1.4.0-Android10plus-ARM64.apk](https://github.com/taldoshawn/Opencode-local/releases/download/v1.4.0/OpenCode-1.4.0-Android10plus-ARM64.apk). A edição 10+ aceita sistemas mais novos. No Android 13 ou superior, prefira o [APK original](https://github.com/taldoshawn/Opencode-local/releases/download/v1.4.0/OpenCode-1.4.0-arm64.apk) para continuar usando os projetos existentes.

| Propriedade | Compatibilidade | Original |
| --- | --- | --- |
| Nome no celular | OpenCode Local 10+ | OpenCode Local |
| Versão | 1.4.0 (código 104) | 1.4.0 (código 104) |
| Mínimo | Android 10 (API 29) | Android 13 (API 33) |
| Identificador | `ai.opencode.standalone.compat10` | `ai.opencode.standalone.shared` |
| Assinatura | Chave nova exclusiva da 1.4.0 (RSA 4096) | Chave nova exclusiva da 1.4.0 (RSA 4096) |
| CPU | arm64-v8a | arm64-v8a |

Os dados ficam separados. Exporte seus projetos antes de trocar de aplicativo. O caminho mais simples para começar é criar um projeto de teste e importar uma cópia de um arquivo.

**Antes de instalar a 1.4.0** · O APK 10+ 1.3.0 usou uma chave descartável de uso único, que não foi preservada (certificado `0a7b48fd4a3992594d25a4ba1e62e39d24a0d2f3ce4775f0464f400fcb5c3d2a`). A 1.4.0 usa uma chave nova gerada exclusivamente para esta versão, então **não atualiza por cima do 10+ 1.3.0**. O APK 13+ 1.4.0 mantém o identificador `ai.opencode.standalone.shared`, mas também usa a chave nova e **não atualiza por cima do 13+ 1.3.0**. Exporte seus projetos, anote a configuração do provedor, desinstale a versão 1.3.0 e instale a 1.4.0. A desinstalação apaga os dados privados do aplicativo antigo. O SHA-256 e o certificado público da chave nova estão nas notas e em `OpenCode-1.4.0-certificado.txt`.

## Diferenças nos sistemas antigos

- Android 10 usa a pasta privada e importação pelo seletor de documentos. O aviso inicial de acesso a todos os arquivos e o botão para a tela de permissão só aparecem no Android 11 ou superior.
- Antes do Android 13, o aplicativo segue o idioma do sistema. Use as configurações do Android para controlar as notificações.
- Teclado, botão Voltar, captura de tela e vibração usam alternativas disponíveis em cada versão. No Android 10 e 11, o sistema escolhe a saída de áudio das chamadas e a entrada no modo de vídeo flutuante é manual.
- O Jailbreak integrado, o aviso de root e o botão para abrir o gerenciador de root funcionam também na edição 10+, mas a execução em aparelho Android 10 físico ainda precisa ser validada.

## Compilar a partir do código do Git

No GitHub Actions, o fluxo **Android 10+ ARM64 · Compilar sem assinatura** gera um artefato sem assinatura. Para instalar no celular, use o APK assinado da versão. O fluxo **OpenCode 1.4.0 ARM64 · Produção assinada** compila as duas edições, gera uma chave nova, assina, confere e publica a versão com o certificado público; a chave privada é destruída ao final.

Siga o [guia de preparação](BUILD.md) usando o código desta versão e o ZIP original para restaurar as oito bibliotecas. Na raiz do repositório com o SDK configurado, execute:

```bash
bash standalone/scripts/test140.sh
OC_VERSION_NAME=1.4.0 OC_VERSION_CODE=104 bash gradlew --no-configuration-cache \
  -PstandaloneProduction=true -Pandroid10Compat=true :app:assembleOptimized
```

A saída em `app/build/outputs/apk/optimized/app-optimized-unsigned.apk` exige assinatura. Guarde sua chave privada fora do repositório. A variante de compatibilidade é selecionada com `-Pandroid10Compat=true`.

## Verificar o APK publicado

- Pacote: `ai.opencode.standalone.compat10` · versão 1.4.0-android10 · código 104 · minSdk 29 · ARM64.
- Certificado novo: o SHA-256 completo e o certificado público estão em `OpenCode-1.4.0-certificado.txt`; os hashes dos APKs estão em `.sha256` e `SHA256SUMS` na [versão 1.4.0](https://github.com/taldoshawn/Opencode-local/releases/tag/v1.4.0).
- Fluxo de compilação e publicação: `.github/workflows/production140.yml`.
