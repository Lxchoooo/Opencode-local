# Evidência 0.5

Os XML resumidos em `jvm-summary.json` são dos quatro módulos afetados. `v5-final-build.log` contém a compilação ARM64, lint e as quatro suítes; `v5-final-refinement.log` repete build/lint/app após corrigir seleção de aliases e a corrida de desconexão.

`v5-mcp-android.log` e `v5-adb-android.log` são testes instrumentados do motor nativo e do adbd real no Android 13 x86_64, em variante debug de teste. A preparação dexopt consta em `v5-dexopt-test-device.log`; o teste de tela/ADB usou prazo de Activity de 180 s devido ao TCG. A origem das credenciais de pareamento foi o diálogo do próprio emulador. Não são credenciais do usuário.

`apk-validation.json`, `apk-badging.txt` e `apksigner.txt` verificam o APK de entrega ARM64. A sonda otimizada usa conversão de ABI que preserva DEX e recursos, substitui os binários e o manifesto de hashes para x86_64, e assina novamente com a chave da entrega. Ela não testa Git/rg ARM64, Magisk físico nem inferência de provedor. Não foi medido ganho de RAM no aparelho do usuário.

`optimized-platform-probe.log` passou: wgcf, wireproxy sem root/autenticação, quatro páginas e capturas `phone-*-pt-BR.png`. `abi-fixture.log` registra dois DEX preservados. Onze bibliotecas x86_64 substituem treze ARM64 porque Git/rg ARM64 não são executados por esta sonda.
