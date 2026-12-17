# Teste do checkpoint no Android 17.0

O job padrão continua executando no Android 15 (API 35 x86_64). O Android 17.0 (API 37 x86_64) é uma segunda execução, escolhida explicitamente:

- Em um push para `codex/next-generation` com pelo menos um caminho monitorado pelo workflow, inclua `[android17-smoke]` na mensagem do commit no topo do push. A inclusão dessa marca num push que não altera um caminho monitorado não dispara o workflow.
- Quando o workflow estiver disponível para disparo manual no GitHub, selecione essa mesma branch e habilite `android17`. O [GitHub exige o workflow na branch padrão para o disparo manual](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow); não altere a `main` só para executar este teste.

A faixa opcional usa a [imagem estável do catálogo oficial do SDK](https://dl.google.com/android/repository/sys-img/google_apis/sys-img2-3.xml), `system-images;android-37.0;google_apis;x86_64`. Ela falha se a imagem não instalar ou se o dispositivo iniciado reportar outra versão/ABI; não troca silenciosamente de imagem. O resultado fica em `rust-checkpoint-app-smoke-results-api37`, separado de `rust-checkpoint-app-smoke-results` da API 35. Veja `device.txt` e o XML da instrumentação: ambos são necessários para comprovar o teste do checkpoint no Android 17.0.

O job adicional se limita ao x86_64. O job ARM64 experimental permanece separado e não publica release. Passar no emulador x86_64 só confirma o caso instrumentado do checkpoint experimental nessa imagem; não é validação no Moto G34 ARM64, de desempenho, nem do motor Rust completo.
