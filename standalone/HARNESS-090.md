# Atualização Harness 0.9.0

Aplicar sobre fbb5e15406165d5e5d59b39c80a6b13f9af14244. Usar checkout isolado,
SDK licenciado com plataforma 37.1, NDK 27.2.12479018, build-tools 36.0.0
ou compatível no PATH e JDK 17. Reconstruir o runtime ARM64 com as fontes
fixadas em SOURCES.lock.json e os scripts da tag, incluindo build-engine.sh
desta árvore. Não reaproveitar libopencode.so da 0.8.8. Conferir os hashes
dos binários no manifesto do runtime. Não usar o workflow da Recovery.

    export OC_VERSION_NAME=0.9.0 OC_VERSION_CODE=89
    ./gradlew --no-daemon -PstandaloneLocalPreview=true :app:assembleOptimized :app:lintOptimized
    out=app/build/outputs/apk/optimized
    test -s app/build/outputs/mapping/optimized/mapping.txt
    zipalign -P 16 4 "$out/app-optimized-unsigned.apk" aligned.apk

No ambiente privado do mantenedor, usar o assinador original Harness.
Se o mantenedor já usa keystore local, o exemplo abaixo referencia o caminho
e o alias já configurados. Digitar senhas somente no prompt local protegido.
Não gerar chave, transferir credenciais, registrar segredos ou publicar.

    apksigner sign --ks "${OC_PREVIEW_KEYSTORE:?}" --ks-key-alias "${OC_PREVIEW_KEY_ALIAS:?}" --v2-signing-enabled true --out harness-090.apk aligned.apk
    bash standalone/scripts/check-harness-update.sh "$ORIGINAL_088" harness-090.apk

A chamada só com ORIGINAL_088 confere a origem. Exigir o par para aprovar.
Em Android ARM64 de laboratório autorizado, limpo e sem perfil pessoal, instalar
0.8.8 verificada, abrir ai.opencode.app.MainActivity e criar conversa sintética
com provedor local. Registrar ID, ordem, texto Unicode, modelo e preferências.
Fechar, instalar com adb -s "$SERIAL" install -r harness-090.apk e confirmar
pacote, código 89, mesmo UID e firstInstallTime. Abrir pelo launcher, conferir
histórico, continuar na mesma conversa e repetir após reinício. Com a ponte
simulada, repetir a espera e conferir um único acompanhamento e um anúncio.
Não desinstalar, limpar dados ou tentar downgrade em caso de erro. Não testar
com conversa real. O teste de host não substitui a atualização instalada.

    bash standalone/tests/wait-reuse.sh "$OPENCODE_SOURCE"
    python3 standalone/tests/host-tools.py --native-dir "$HOST_NATIVE" wait_reuse

HOST_NATIVE deve conter o executável Linux compilado com este adaptador Bun.
