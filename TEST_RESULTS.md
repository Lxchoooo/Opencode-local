# Validação Next Generation

## Executado no host Linux x86_64

| Verificação | Resultado | Limite |
| --- | --- | --- |
| Base `354411b`: `bun test standalone/tests` com upstream e Bun fixados | 49 aprovados, zero falhas | Não é teste Android. |
| Candidato `2e31d1f`: mesma suíte Bun | 53 aprovados, zero falhas | Inclui regressões do diário (replanejamento, reinício, duplicatas e retenção). |
| `host-tools.py checks`, `background`, `goal_review` | Aprovados no motor candidato compilado | Agente e ferramentas no servidor local, com provedor determinístico; não é teste de modelo real. |
| `openrouter-refresh.py` | Aprovado | Catálogo simulado; sem cobrar ou autenticar em provedor real. |
| Testes dos benchmarks / PTY | 8 / 4 aprovados | Python, PTY nativo do host. |
| Sanitizador de diagnóstico do navegador | 3 aprovados (Kotlin 2.4.21/JUnit 4.13.2) | Teste JVM do componente; não substitui teste WebView real. |
| Recursos de seletor / diff | XML en e pt-BR válido, chaves sem duplicatas; `git diff --check` limpo | Não substitui build nem acessibilidade instrumentada. |

## Ainda não demonstrado

- Gradle local não obteve a distribuição fixada e não havia SDK Android configurado. Os testes JVM Android, lint do app e build ARM64 passaram no GitHub Actions (ver abaixo); não houve teste em dispositivo.
- Assertivas novas no teste instrumentado de WebView não foram executadas neste ambiente.
- Moto G34, FPS, uso de RAM/bateria, streaming em produção, atualização sobre APK assinado, dispositivos com fontes grandes e migração de dados: sem medição/teste nesta etapa.
- O [build ARM64 assinado](https://github.com/taldoshawn/Opencode-local/actions/runs/50069350350) citado no inventário é da base, não do candidato. O workflow não publicador usa assinatura de revisão; não instalar por cima do APK de uso diário nem desinstalar o original para contornar divergência.

GitHub Actions para o código desta etapa: [harness](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445218) e [ARM64 revisão](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445178). Ambos concluíram com sucesso no commit `3c906f4`. O comparativo host completo está em [BENCHMARKS.md](BENCHMARKS.md).

## APK ARM64 de revisão de `3c906f4`

- [Artefato do Actions](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445178/artifacts/17141013726): `standalone-arm64-review.zip`, SHA-256 `64aba0537b3d559d23eb510f80a47a871740232824945ed363738c0c4bb5e383`. Conferido localmente.
- `app-debug.apk`: SHA-256 `13cb89a78587334554418553c5be1cb9e045a63392c044cab706d43faded7771`, confere com `SHA256SUMS` do artefato. Manifesto lido do APK: `ai.opencode.standalone.recovery`, versionCode 1, versionName 0.1.0.
- CI verificou assinatura v2, alinhamento e execução empacotada: 14 bibliotecas ARM64 alinhadas, 7 checksums de runtime. Não foi executado no Moto G34. Assinatura apenas de revisão: **não é atualização** da release assinada versão interna 12.
- [Relatório JVM Android](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445218/artifacts/17141664875): módulos server, transcript, composer, session, drawer e app; `lintDebug` aprovado.

## Histórico nativo de verificações (etapa 2)

- Motor: 54 testes Bun aprovados. Fixture de integração com servidor Linux e provedor determinístico confirmou as transições reais pela REST, preservação de snapshots e ausência do metadado no tráfego ao modelo.
- Transcript: 25 testes JUnit no host (8 novos), com Kotlin 2.4.21, usando classes reais de parsing, processamento de atividades e modelos; a execução isolada usa substitutos mínimos de infraestrutura de recursos/Compose. Não é um teste Android ou de TalkBack.
- Recursos localizados: 25 pares de chaves/argumentos en e pt-BR verificados. Testes Android/CI e APK desta etapa devem ser ligados ao respectivo commit, não ao APK da etapa 1.
- Verificação independente do APK da etapa 1 com ferramentas SDK oficiais: `aapt2` confirmou ARM64 e package/versionCode; `apksigner` confirmou o certificado de revisão SHA-256 `61698f6302aa7d6e495d996ddec010e3e97d9c248e0001ba39e38b43e02ae227`; `zipalign -c -P 16 4` passou.
