# Distribuição ARM64 e teste sem tocar nos dados existentes

## Linha de distribuição `.recovery`

O APK de referência é [v0.8.2-warp-preview](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.8.2-warp-preview): `ai.opencode.standalone.recovery`, `versionCode=12`, certificado SHA-256 `0bb1419dbb8fe3fdffe41c20edcb7c6f191abac7b14bcc744e63ab090ce5600b`. As linhas `.harness`, `.benchmark`, debug e Rust não contam para esse piso e não são atualizações cruzadas. Chaves e repositório não foram alterados.

O workflow manual `release-arm64.yml` compila sem chave, assina apenas se houver chave persistente e bloqueia o artefato se o certificado, pacote ou versão não baterem. Por padrão, o resultado é só um artefato; marcar pré-release por si só não publica. Com `publish=true`, um job separado e serializado confere o hash vindo do build, impede colisão de tags e exige um código maior que 12 e que os recibos de releases posteriores. A lista inclui pré-releases publicadas. Recibos ausentes ou inconsistentes em novos APKs da linha esperada e erros de acesso bloqueiam a publicação. Os releases históricos foram inventariados por tag/data; o código 12 não se torna 0 se um registro histórico sumir. O controle não coordena publicações manuais, o importador legado ou edições externas de tags/ativos. A visibilidade do projeto não muda. Se a reserva de tag for concluída e a publicação cair, o workflow preserva a tag para diagnóstico; não exclui nem retargeta automaticamente. O operador deve verificar pela API se houve release ou rascunho antes de autorizar recuperação.

Não usar chave de teste como fallback. Não marcar uma build CI como atualização validada sem verificar o certificado e código do APK que realmente está no aparelho. O sistema não tem backup Android habilitado; não desinstalar para resolver incompatibilidade ou rodar `pm clear` na instalação diária.

## Teste de campo isolado (planejado, não executado)

1. Em worktrees por commit, preparar o runtime ARM64 próprio de cada revisão conforme `.github/workflows/standalone.yml` (SDK 37.1, NDK 27.2.12479018, JDK 17 e manifesto de runtime). Gerar uma chave de teste fora do Git e reutilizá-la **só** nesses builds do pacote `.benchmark`.

   ```sh
   CI=true OC_VERSION_CODE=1001 OC_VERSION_NAME=ng-bench-base ./gradlew \
     -PstandaloneTestAbi=arm64-v8a -PstandaloneTestBuildType=benchmark \
     :app:assembleBenchmark :app:assembleBenchmarkAndroidTest
   ```

   Usar código 1002/nome `ng-bench-candidate` para o candidato. O build `.benchmark` é otimizado e profileable, não uma suíte Macrobenchmark. Antes de instalar, conferir com `aapt2`, `apksigner`, `zipalign -c -P 16 4`, `verify-apk-runtime.py` e `sha256sum`: pacote exato `ai.opencode.standalone.benchmark`, ABI ARM64, mesma chave de teste nas duas builds e target da instrumentação também `.benchmark`. Suspender a instalação se o package já existir e sua origem não for conhecida.

2. Usar apenas aparelho autorizado e serial explícito. Instalar o APK `.benchmark` e a instrumentação test-only (`adb -s "$SERIAL" install -t <test.apk>`) depois de verificar o manifesto. No teste de atualização, `install -r` do candidato só sobre essa fixture e mesma assinatura; nunca usar downgrade, desinstalar o app diário ou autorizar permissões que não sejam necessárias. Criar uma conversa sintética, uma preferência, um workspace descartável e um arquivo sentinela na base. Comparar conteúdo/IDs/hash depois da atualização e cold restart. O teste de migração de preferência `strategy=Fast` para esforço `light` precisa provar que a preferência legada não sobrepõe a escolha nova. O teste de fixture ainda precisa ser executado; não demonstra atualização de instalações assinadas em produção.

3. Repetir os cenários com condições equivalentes de aparelho e versões. Medir memória com `standalone/scripts/benchmark.py --serial "$SERIAL" --package ai.opencode.standalone.benchmark --scenario ... --output ...`, cinco cold starts e ao menos três rodadas dos cenários; coletar frames com Perfetto FrameTimeline ou `gfxinfo ... framestats`. Parar apenas o pacote de teste entre repetições; manter a instalação diária intacta e inativa durante cada tomada, conforme autorização do dono. Relatar p50/p95 e jank em vez de assumir FPS pela frequência da tela. Não há medições físicas do Moto G34 nesta revisão.

## Transferência manual e offline entre instalações

1. No app diário, abra **Configurações → Arquivos**, liste as conversas e use **Exportar conversa em JSON**. No seletor do Android, escolha uma pasta local, por exemplo **Downloads**, e não um provedor em nuvem. Para conversas que não aparecem na lista, há também Exportar no menu da própria conversa. O importador aceita até 8 MiB por arquivo.
2. Para copiar arquivos de um projeto, no app de teste importe a pasta pelo seletor de pastas. Isso cria uma cópia no perfil privado desse app, sem sincronizar retroativamente o original. Selecione a cópia como projeto antes de importar uma conversa.
3. No app de teste, abra **Configurações → Arquivos → Importar conversa em JSON** para uma conversa, ou **Importar várias conversas em JSON** para selecionar até 32 arquivos pelo seletor do Android. O limite de 8 MiB é por arquivo, não pelo conjunto. Cada conversa passa a apontar para o projeto selecionado na cópia, não para o diretório privado da instalação de origem. IDs já existentes são ignorados em lotes, sem sobrescrever o destino.

Se o Android recriar a tela enquanto o seletor de exportação estiver aberto, o app volta a associar a cópia temporária ao resultado. Se o cache tiver sido limpo ou estiver expirado, reabra a conversa e exporte novamente. Se falhar ao gravar, escolha um novo arquivo; o destino anterior pode ter ficado incompleto.

O lote importa uma conversa por vez, não é atômico e mantém as cópias já confirmadas se for interrompido. Não transfere o banco SQLite, preferências, contas, chaves de API ou permissões. O arquivo de histórico pode conter texto privado e dados de ferramentas, inclusive segredos que já estavam na conversa; não o compartilhe nem importe um arquivo que você não reconheça. A transferência não foi validada fisicamente no Moto G34.

### Prévia Rust com chave descartável

O CI monta o APK ARM64 experimental com o sufixo de pacote `rustcheckpoint.p<RUN_ID>a<TENTATIVA>`. AAPT2 precisa confirmar esse pacote exatamente antes do upload. Uma prévia nova pode coexistir com a anterior sem desinstalá-la; é uma instalação separada, não uma atualização, e não herda dados. O teste x86_64 conserva seu pacote fixo. Os pacotes do app diário, de revisão comum e de distribuição não mudam. Para uma futura linha de atualização in-place, é preciso manter uma assinatura persistente controlada e validar upgrade com dados de teste.
