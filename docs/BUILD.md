# Compilar a edição de produção

## Preparar a árvore

Use o código da versão 1.4.0 na branch `main`. O pacote **OpenCode-1.3.0-Pastas-source.zip** contém as oito bibliotecas ARM64 usadas na compilação; a restauração confere cada SHA-256 contra o manifesto do aplicativo antes de copiá-las para `app/src/main/jniLibs/arm64-v8a`.

```bash
curl -fL -o OpenCode-1.3.0-Pastas-source.zip https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-source.zip
grep 'source.zip$' docs/releases/SHA256SUMS | sha256sum -c -
python3 scripts/restore-runtime.py OpenCode-1.3.0-Pastas-source.zip
```

## Gerar o APK

Use Linux x86-64, Gradle 9.8.2, JDK 21 para o Gradle e toolchain Java 17, Android SDK Platform 37.1 e Build Tools 36.0.0. Configure `ANDROID_HOME` e execute:

```bash
OC_VERSION_NAME=1.4.0 OC_VERSION_CODE=104 bash standalone/scripts/build-local.sh
```

A saída é `app/build/outputs/apk/optimized/app-optimized-unsigned.apk`, com pacote `ai.opencode.standalone.shared`, `versionName 1.4.0` e API mínima 33. Para a edição de compatibilidade Android 10 a 12:

```bash
OC_VERSION_NAME=1.4.0 OC_VERSION_CODE=104 bash standalone/scripts/build-local.sh -Pandroid10Compat=true
```

Ela gera `ai.opencode.standalone.compat10`, `versionName 1.4.0-android10` e API mínima 29. As duas exigem assinatura. Guarde sua chave fora do Git e use a mesma nas atualizações.

## Fluxo de produção no GitHub Actions

O fluxo `.github/workflows/production140.yml` não depende de environment protegido nem de keystore externo. Ele restaura as bibliotecas, compila as duas edições com `assembleOptimized`, confere pacotes, SDKs, ABI, atividade inicial, manifesto e runtime antes de assinar, gera uma chave RSA 4096 nova no próprio runner, assina os dois APKs usando somente v2, executa `standalone/scripts/check-140.sh` contra o certificado novo, publica o certificado público e destrói a chave privada ao final. A versão `v1.4.0` é publicada com APKs, `.sha256`, `SHA256SUMS`, certificado e documentação. O artefato do workflow fica disponível por três dias; a versão publicada é permanente.

## Testes

Para o ambiente sem SDK, rode `bash standalone/scripts/test140.sh` com Node 24, Java 21 e Python 3.11+. Para os testes Kotlin de agentes e dispositivos, com as bibliotecas restauradas e o SDK configurado:

```bash
./gradlew --no-configuration-cache --max-workers=3 \
  :app:testDebugUnitTest \
  --tests 'ai.opencode.app.local.LocalV6FilesTests' \
  --tests 'ai.opencode.app.local.LocalDeviceBridgeTests'
```

O teste de build de produção é o próprio fluxo `production140.yml`, que não assina nada antes de as verificações sem assinatura passarem.
