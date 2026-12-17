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

- Gradle local não obteve a distribuição fixada e não havia SDK Android configurado. Teste completo de modelo/seletor, lint Android e build ARM64 do candidato dependem da execução de CI.
- Assertivas novas no teste instrumentado de WebView não foram executadas neste ambiente.
- Moto G34, FPS, uso de RAM/bateria, streaming em produção, atualização sobre APK assinado, dispositivos com fontes grandes e migração de dados: sem medição/teste nesta etapa.
- O [build ARM64 assinado](https://github.com/taldoshawn/Opencode-local/actions/runs/50069350350) citado no inventário é da base, não do candidato. O workflow não publicador usa assinatura de revisão; não instalar por cima do APK de uso diário nem desinstalar o original para contornar divergência.

GitHub Actions para o código desta etapa: [harness](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445218) e [ARM64 revisão](https://github.com/taldoshawn/Opencode-local/actions/runs/50107445178). O estado inicial foi em execução. O comparativo host completo está em [BENCHMARKS.md](BENCHMARKS.md).
