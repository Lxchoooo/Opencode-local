# OpenCode Local 10+ para ARM64

Para Android 10, 11 e 12, escolha [OpenCode-1.3.0-Android10plus-ARM64.apk](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Android10plus-ARM64.apk). A edição 10+ aceita sistemas mais novos. No Android 13 ou superior, prefira o [APK original](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-arm64.apk) para continuar usando os projetos existentes.

| Propriedade | Compatibilidade | Original |
| --- | --- | --- |
| Nome no celular | OpenCode Local 10+ | OpenCode Local |
| Mínimo | Android 10 (API 29) | Android 13 (API 33) |
| Identificador | `ai.opencode.standalone.compat10` | `ai.opencode.standalone.shared` |
| CPU | arm64-v8a | arm64-v8a |

Os dados ficam separados. Exporte seus projetos antes de trocar de aplicativo. O caminho mais simples para começar é criar um projeto de teste e importar uma cópia de um arquivo.

**Antes de instalar a edição 10+** · Este APK experimental usa uma chave de assinatura de uso único. Se a próxima versão usar outra chave, exporte seus dados antes de desinstalar a edição 10+ para atualizar.

## Diferenças nos sistemas antigos

- Android 10 usa a pasta privada e importação pelo seletor de documentos. A permissão de acesso a todos os arquivos só aparece no Android 11 ou superior.
- Antes do Android 13, o aplicativo segue o idioma do sistema. Use as configurações do Android para controlar as notificações.
- Teclado, botão Voltar, captura de tela e vibração usam alternativas disponíveis em cada versão. No Android 10 e 11, o sistema escolhe a saída de áudio das chamadas e a entrada no modo de vídeo flutuante é manual.

O nível mínimo do APK permite a instalação em sistemas compatíveis. A execução em aparelho Android 10 físico ainda precisa ser validada, inclusive o motor ARM64, o modo Codex e a captura de tela.

## Compilar a partir do código do Git

No GitHub Actions, o fluxo **Android 10+ ARM64 · Compilar sem assinatura** gera um artefato sem assinatura para quem mantém o projeto. Para instalar no celular, use o APK assinado na seção Releases.

Siga o [guia de preparação](BUILD.md) usando o código desta edição e o ZIP original para restaurar as oito bibliotecas. Na raiz do repositório com o SDK configurado, execute os comandos abaixo.

```bash
bash standalone/scripts/test130.sh
OC_VERSION_NAME=1.3.0 OC_VERSION_CODE=103 bash gradlew --no-configuration-cache \
  -PstandaloneProduction=true -Pandroid10Compat=true :app:assembleOptimized
```

A saída em `app/build/outputs/apk/optimized/app-optimized-unsigned.apk` exige assinatura. Guarde sua chave privada fora do repositório. A variante de compatibilidade é selecionada com a opção `-Pandroid10Compat=true`.

## Verificar o APK publicado

- SHA-256 do APK 10+ — `90aa3e2f6ff7860467b8d83b5a518221bacf9d39f80efd57ef79c0c72c38f5f7`
- SHA-256 do certificado de assinatura — `0a7b48fd4a3992594d25a4ba1e62e39d24a0d2f3ce4775f0464f400fcb5c3d2a`
- [Código usado na compilação](https://github.com/taldoshawn/Opencode-local/tree/549246c6dd86c08b49afcd3edd2a25f5789c414a) · [Validação e publicação](https://github.com/taldoshawn/Opencode-local/actions/runs/51245326737)
