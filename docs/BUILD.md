# Build e instalação

A entrega 0.8.0-preview usa o identificador ai.opencode.standalone.recovery e inclui os binários ARM64 verificados em app/src/main/jniLibs/arm64-v8a. Para recompilar a interface com esses binários, configure JDK e SDK conforme abaixo, gere sua chave local se ela ainda não existir e execute o build otimizado.

```sh
mkdir -p .local
if [ ! -f .local/debug.keystore ]; then
  keytool -genkeypair -keystore .local/debug.keystore -storepass android -keypass android -alias androiddebugkey -dname 'CN=OpenCode Local' -keyalg RSA -keysize 2048 -validity 10000
fi
OC_VERSION_CODE=10 OC_VERSION_NAME=0.8.0-preview CI=true ./gradlew :app:assembleOptimized
```

O resultado fica em app/build/outputs/apk/optimized/app-optimized.apk. Sua chave gerada será diferente da assinatura do APK entregue. Para atualizar uma instalação, as assinaturas precisam coincidir. A chave privada da entrega não faz parte do arquivo de fontes. As instruções seguintes também cobrem a reconstrução dos componentes nativos.

Ferramentas usadas: Linux x86_64; JDK Temurin 17; Gradle wrapper original 9.8.2; AGP 9.4.1; Kotlin 2.4.21; SDK platform android-37.1, build-tools 36.0.0; NDK r27c 27.2.12479018; Bun 1.4.4; Rust 1.91.1; CMake 3.31.6, Ninja 1.11.1 e Go 1.23.12 para a biblioteca de pareamento. As versões da interface não foram substituídas. Digests e commits: standalone/SOURCES.lock.json, manifesto runtime e SHA256SUMS da entrega.

## Compilar

1. Instale JDK/SDK/NDK e aceite as licenças em sua máquina. Defina JAVA_HOME, ANDROID_HOME e ANDROID_NDK_HOME. O build cross documentado usa Linux x86_64.
2. Obtenha o engine oficial v2.5.1, Git v2.52.0, ripgrep 15.1.0, AOSP external/boringssl tag android-13.0.0_r1 e googletest tag release-1.11.0; os scripts verificam o commit, não aceitam apenas o nome da tag. O pacote de fontes inclui snapshots desses componentes para inspeção. Para executar os scripts de verificação git, use checkouts com metadados git.
3. Execute:

```sh
bash standalone/scripts/download-bun.sh "$PWD/work/bun"
export OC_VERSION_CODE=2 OC_VERSION_NAME=0.2.0-local-settings
export PATH="$PWD/work/bun/bun-linux-x64:$PATH"
export OPENCODE_SOURCE=/caminho/opencode
export GIT_SOURCE=/caminho/git
export RIPGREP_SOURCE=/caminho/ripgrep
export ANDROID_BUN="$PWD/work/bun/bun-linux-aarch64-android/bun"
rustup toolchain install 1.91.1 --profile minimal
rustup target add aarch64-linux-android --toolchain 1.91.1
bash standalone/scripts/build-engine.sh
bash standalone/scripts/build-pty.sh
bash standalone/scripts/build-tools.sh
export BORINGSSL_SOURCE=/caminho/boringssl-android-13
export GOOGLETEST_SOURCE=/caminho/googletest-1.11
export GO_EXECUTABLE=/caminho/go-1.23.12/bin/go
bash standalone/scripts/build-spake.sh
python3 standalone/scripts/stage-manifest.py
mkdir -p .local
keytool -genkeypair -keystore .local/debug.keystore -storepass android -keypass android -alias androiddebugkey -dname 'CN=Android Debug,O=Standalone,C=BR' -keyalg RSA -keysize 2048 -validity 10000
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

O caminho esperado é app/build/outputs/apk/debug/app-debug.apk. A chave local de debug não é incluída na entrega. Para testes nativos no host: `cc -shared -fPIC -O2 standalone/native/pty.c -o work/pty.so` e `python3 standalone/tests/test_pty.py "$PWD/work/pty.so"`.

A CI `.github/workflows/standalone.yml` é manual, faz cross-build ARM64 e armazena artefatos da execução. Não foi disparada externamente. Não usa assinatura Anomaly, Play Store, publicação de release ou segredos. Os workflows originais da UI foram preservados como fornecidos. Para distribuir sua variante por eles, configure no seu fork as contas e a assinatura necessárias. O build local tem logs em docs/standalone-evidence.

Versões e hashes estão fixados/documentados. Ainda não se alega reprodução bit a bit do APK: assinatura de debug depende da chave, e a comparação em duas máquinas/paths não foi feita. Os checksums publicados identificam exatamente os artefatos entregues.

## Instalar no ARM64

`adb install -r OpenCode-Standalone-arm64-debug.apk` ou abra o APK no gerenciador de arquivos do telefone e autorize a instalação desta fonte. applicationId é `ai.opencode.standalone.debug`; não substitui o aplicativo oficial. Requer Android 13+, ARM64. Não se deve desinstalar o app antigo para este teste. O APK é experimental; os testes de hardware pendentes estão no relatório.

Há dois atalhos no mesmo APK: aplicativo principal e Ferramentas locais. O motor é iniciado pelo app, sem Termux/servidor externo. Autorize notificações para acessar os controles do serviço na bandeja. Abra o app principal novamente após reiniciar o motor pelo painel.

## Release privado

`./gradlew :app:assembleRelease` produz release sem assinatura. Use uma chave própria fora do repositório; não reutilize chaves oficiais. Faça zipalign antes de `apksigner sign --ks /caminho/privado.keystore --out standalone-release.apk app-release-unsigned.apk`, permitindo ao apksigner solicitar a senha. Depois execute `apksigner verify --verbose --print-certs standalone-release.apk` e `sha256sum standalone-release.apk`. Não coloque a chave/senha no CI, ZIP ou Git. Instalações debug e release têm IDs distintos; migração de dados precisa ser explícita.

## Medição no aparelho autorizado

O coletor `standalone/scripts/benchmark.py` registra três amostras de RSS e dumpsys/PSS de todos os processos com os UIDs dos pacotes informados, incluindo filhos. Exemplo: `python3 standalone/scripts/benchmark.py --package ai.opencode.standalone.debug --scenario idle --output work/novo-idle.json`. Para o baseline antigo, informe ambos os pacotes reais (Termux e cliente oficial), usando `--package` repetidamente, e a mesma carga de trabalho no mesmo aparelho. Inclua proxies/VPNs externos quando fizerem parte do cenário. Startup/CPU/ANRs e processos de outros UIDs precisam ser registrados separadamente. O script não altera as configurações do aparelho nem interpreta o tamanho do APK como RAM.

## Instrumentação

Em um dispositivo ADB autorizado com a ABI do build, execute `./gradlew :app:connectedDebugAndroidTest`, depois `python3 standalone/scripts/check-instrumentation.py app/build/outputs/androidTest-results/connected/debug`. O segundo comando exige pelo menos um caso realmente executado; uma execução Gradle com zero testes não conta como PASS. Os testes criam uma sessão local de fixture e verificam a ponte SPAKE2 sem serviço de IA real. No emulador x86_64, compile o engine com ANDROID_ABI=x86_64, compile o PTY com x86_64-linux-android33-clang, gere o manifesto x86_64 e use `-PstandaloneTestAbi=x86_64`; não entregue essa variante como se fosse ARM64.

O APK debug não usa R8 e seu tamanho/desempenho não representa um release otimizado. A execução TCG do emulador apresentou lentidão e ANR do sistema durante uma tentativa de revisão visual; isso não é benchmark do telefone nem prova de estabilidade do app.

## Bun / JavaScriptCore e relink

A entrega inclui o snapshot do Bun 1.4.4. O Bun upstream fixa WebKit `d6375c72affe0f70222cdcb45012b10f0bf3a9d5` em `scripts/build/deps/webkit.ts`; obtenha esse código em https://github.com/oven-sh/WebKit. O fluxo upstream para alterar/relinkar a biblioteca é `git clone https://github.com/oven-sh/WebKit vendor/WebKit`, `bun sync-webkit-source` e `bun run build:local`, dentro do fonte Bun. Consulte seu LICENSE.md e CONTRIBUTING.md. A compilação completa do Bun/JavaScriptCore e esse relink não foram executados neste ambiente; o APK usa o executável Android da release oficial com digest verificado, acrescido do bundle oficial do engine.

## Fixture de conversa ARM64 no host

`python3 standalone/tests/mock-provider-chat.py --qemu /caminho/qemu-aarch64-static --bionic-root /caminho/bionic-root` executa o binário ARM64 de jniLibs com o linker/libc Android. O root de teste Bionic deve ser extraído de uma imagem Android oficial; ele não é incluído nem necessário no APK. O harness usa shell do host, modelo local determinístico e diretório novo dentro de work/. Não recebe chave de provedor real e não comprova a UI de conversa no telefone.

## Configurações e testes de storage 0.2

Leia CONFIGURACOES_LOCAIS.md. Os probes que mudam o AppOps são fixtures de desenvolvimento, nunca código de autorização do APK. Em emulador dedicado com o arquivo Download/standalone-access-fixture.txt contendo fixture-storage-visible, habilite a instrumentação com `-e standaloneStorageProbe true` e `-e expectedSharedStorageAccess granted` (ou denied). Ajuste o AppOps somente nesse emulador autorizado antes de cada cenário. O runner deve executar os casos e produzir OK; sucesso do processo ADB sozinho não prova PASS. Os logs e a conversão dos eventos para XML estão na evidência. A suíte padrão ignora esse probe se o opt-in não for informado.

## Variante otimizada 0.3

A distribuição local agora usa `:app:assembleOptimized`: R8 e redução de recursos habilitados, sem debuggable, profileable para medição. O applicationId continua `ai.opencode.standalone.debug`; o APK fornecido é assinado pela mesma chave local da 0.2 para permitir atualização sem desinstalar. Não é uma assinatura de produção/Play Store. A chave privada não acompanha o código-fonte; quem reconstruir deve usar sua própria chave.

```bash
OC_VERSION_CODE=3 OC_VERSION_NAME=0.3.0-local-optimized ./gradlew --max-workers=2 :app:assembleOptimized :app:lintOptimized
OC_VERSION_CODE=3 OC_VERSION_NAME=0.3.0-local-optimized ./gradlew --max-workers=2 :app:testDebugUnitTest
OC_VERSION_CODE=3 OC_VERSION_NAME=0.3.0-local-optimized ./gradlew --max-workers=2 -PstandaloneTestBuildType=optimized :app:assembleOptimizedAndroidTest :app:testOptimizedUnitTest --tests 'ai.opencode.app.local.*'
```

O argumento `standaloneTestBuildType` seleciona a variante usada nos testes; não seleciona uma arquitetura diferente. A entrega é somente ARM64. Fixtures x86_64 do laboratório não são APKs de distribuição. Consulte `VERSAO_0_3.md` para resultados, método de comparação e limitações de ADB/WARP.

## WARP nativo — 0.4

Os binários ARM64 de wgcf/wireproxy já acompanham o projeto completo. Para reconstruí-los em Linux x86_64 com Go instalado e NDK 27.2.12479018:

```bash
standalone/scripts/build-warp.sh arm64-v8a
OC_VERSION_CODE=4 OC_VERSION_NAME=0.4.0-native-warp ./gradlew --max-workers=2 :app:assembleOptimized :app:lintOptimized
OC_VERSION_CODE=4 OC_VERSION_NAME=0.4.0-native-warp ./gradlew --max-workers=2 :app:testDebugUnitTest
```

O script fixa fontes e patches, usa Go 1.26.4 com linking Android/Bionic e alinhamento de 16 KiB e atualiza os hashes do runtime. Não executa instalar-termux. A conta/perfil WARP é criada apenas pelo usuário no aparelho ou importada pelo seletor Android. `WARP_INSTALADOR.md` descreve uso, limites e testes.


## Versão 0.6

```bash
OC_VERSION_CODE=6 OC_VERSION_NAME=0.6.0-agents-browser CI=true ./gradlew --max-workers=2 :app:assembleOptimized :app:lintOptimized
OC_VERSION_CODE=6 OC_VERSION_NAME=0.6.0-agents-browser CI=true ./gradlew --max-workers=2 :app:testDebugUnitTest :server:testDebugUnitTest :feature:composer:testDebugUnitTest
```

`TESTES_0_6.md` registra os testes e limitações; `VERSAO_0_6.md` descreve as ferramentas reais. Não inclua chaves de assinatura nem dados do diretório privado no código-fonte. O APK fornecido usa a chave local anterior, que permanece privada, para atualização sem desinstalar.

## Release assinado ARM64 (GitHub Actions)

O workflow manual `.github/workflows/release-arm64.yml` compila o runtime nativo e gera o APK `optimized` assinado, sem depuração (`isDebuggable=false`, R8 e redução de recursos), verifica assinatura, alinhamento de 16 KiB, manifesto de runtime, pacote, `versionCode` e `versionName`, e publica uma GitHub Release com o APK, `SHA256SUMS`, `.sha256`, `runtime-verification.txt` e `apksigner.txt`.

A chave persistente fica no segredo `OC_SIGNING_KEYSTORE_BASE64` (PKCS12/base64 com alias `androiddebugkey`, senhas `android`). Sem o segredo o workflow gera uma chave temporária e avisa, mas releases publicadas devem usar a chave persistente para permitir atualização por cima. Dispare com:

```sh
gh workflow run release-arm64.yml --ref codex/warp-network-recovery \
  -f version=0.8.2-warp-preview -f version_code=12 -f prerelease=true
```

O arquivo gerado é `app/build/outputs/apk/optimized/app-optimized.apk`; o workflow o renomeia para `OpenCode-<version>-arm64.apk` no asset da release.
