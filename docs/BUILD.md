# Compilar a edição de produção

## Preparar a árvore

Com o pacote **OpenCode-1.3.0-Pastas-source.zip** extraído, as bibliotecas já estão no lugar. Em um clone da tag `v1.3.0-pastas`, execute na raiz com Python 3.11 ou posterior. A restauração substitui as oito bibliotecas locais após conferir cada SHA-256 contra o manifesto do aplicativo.

```bash
curl -fL -o OpenCode-1.3.0-Pastas-source.zip https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-source.zip
grep 'source.zip$' docs/releases/SHA256SUMS | sha256sum -c -
python3 scripts/restore-runtime.py OpenCode-1.3.0-Pastas-source.zip
```

## Gerar o APK

Use Linux x86-64, Gradle 9.8.2 no PATH, JDK 21, toolchain Java 17, Android SDK 37.1 e Build Tools 36.0.0. Configure ANDROID_HOME e execute `bash standalone/scripts/build-local.sh`. A saída é `app/build/outputs/apk/optimized/app-optimized-unsigned.apk`.

O Android exige assinatura. Guarde sua chave fora do Git e use a mesma nas atualizações. Consulte [validação do APK](../GUIA.md#compilação-android-local) e [reconstrução do motor](../standalone/local-engine/README.md).

Para testar com Node 24, Java 21 e Python 3.11+, rode `bash standalone/scripts/test130.sh`. Testes adicionais de integração usam BUN e OC_CODEX_BIN. O ZIP original preserva uma expectativa de bloqueio antiga em ranked-search.mjs. A versão do teste no Git já confere o comportamento de Pastas.
