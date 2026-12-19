# OpenCode Local 0.9.0 — instalação independente

Base 57109cbcfa2656a2581dce903de0b38b2071b1b6. Aplicar o patch em ambiente
privado licenciado. O workflow harness89.yml existente verifica outra árvore
e outro pacote. Não usá-lo para assinar ou distribuir esta versão.

Usar o preparo nativo da base com o Bun ARM64 recompilado e os seis auxiliares
verificados, depois stage-manifest.py arm64-v8a. Em JDK 17 com plataforma
37.1 e build-tools 36.0.0, sem standaloneLocalPreview, executar:

    export OC_VERSION_NAME=0.9.0 OC_VERSION_CODE=89
    bash gradlew --no-daemon --max-workers=2 -PstandaloneProduction=true :app:assembleOptimized
    test -s app/build/outputs/mapping/optimized/mapping.txt
    zipalign -P 16 4 app/build/outputs/apk/optimized/app-optimized-unsigned.apk aligned.apk

Antes da primeira assinatura, o mantenedor deve criar e preservar a identidade
de produção no assinador privado durável, com recuperação protegida testada.
Registrar a impressão digital pública SHA-256 do certificado independentemente
do APK. Assinar aligned.apk nesse ambiente com v2 habilitado e verificar:

    bash standalone/scripts/check-production.sh production.apk "$PUBLIC_CERT_SHA256"

Manter a mesma identidade nas próximas versões e aumentar versionCode.
Testar em laboratório ao lado da Harness e conferir um launcher por pacote.
Transferir por JSON apenas conversas escolhidas, tratando arquivos como privados.
