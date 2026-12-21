# OpenCode Local 0.9.8 Lab · Android ARM64

[Novidades e teste da versão 0.9.8](docs/INTERFACE-098.md) · [Chat e ferramentas da versão 0.9.7](docs/INTERFACE-097.md) · [Navegador e DevTools](docs/INTERFACE-096.md) · [Script de exemplo](docs/exemplos/resumo-da-pagina.js)

Edição de testes com o identificador `ai.opencode.standalone.lab`. Inclui as alterações do seletor de modelos e as marcas da base 0.9.5. A versão de produção permanece separada. O código de versão é 97. A chave de assinatura de laboratório não acompanha os fontes. Compilar em uma máquina nova gera outra chave, que não serve para atualizar o APK distribuído.

Em Linux com JDK 17, Python 3.11+, SDK Android licenciado com plataforma 37.1 e Build Tools 36.0.0, defina `ANDROID_HOME`. O ZIP completo já contém o motor ARM64 e seis bibliotecas auxiliares. Execute na raiz extraída.

```bash
OC_LAB_NO_SHRINK=1 bash standalone/scripts/build-lab.sh
```

Para um checkout sem as bibliotecas, use `bash standalone/scripts/build-lab.sh --rebuild-runtime`. O canal de laboratório tem ID próprio e usa uma chave de teste local. Nunca envie a pasta `.local`. A versão de produção permanece separada.

<p align="center">
  <img src="docs/media/banner.webp" alt="OpenCode Warp Android · Motor local para Android ARM64" width="100%">
</p>

<p align="center">
  <a href="../../releases/tag/v0.8.0"><img alt="Prévia 0.8.0" src="https://img.shields.io/badge/pr%C3%A9via-0.8.0-7357D9?style=for-the-badge"></a>
  <img alt="Android 13 ou superior" src="https://img.shields.io/badge/Android-13%2B-157D64?style=for-the-badge">
  <img alt="Arquitetura ARM64" src="https://img.shields.io/badge/ABI-ARM64-2264AA?style=for-the-badge">
</p>

## Histórico da prévia 0.8.0
[Alterações do motor em validação e limites verificados](docs/ENGINE_VALIDATION.md)

Variante independente do OpenCode para Android. A interface é baseada no Android oficial 0.9.4 e roda com o motor OpenCode 2.5.1 no próprio aparelho. O projeto reúne chat, agentes, arquivos, terminal e integração com ferramentas MCP.

A 0.8.0 é uma prévia para Android 13 ou superior. O chat agora mostra atividades compactas e separa a solicitação de um workflow do resultado da compilação. O novo menu de execução fica em **Configurações locais → Agente e configuração**.

[Conheça os modos Fast, Deep e Max, os testes e os limites](docs/AGENT_080.md) · [Arquivos alterados](https://github.com/taldoshawn/Opencode-local/compare/fa47f56...v0.8.0)

| Área | O que a prévia oferece |
|---|---|
| Chat | Agentes personalizados, busca, conversas derivadas, favoritos, cartões interativos e edição de texto colado |
| Ferramentas | Terminal integrado, navegador com Android System WebView, gerenciador de projetos e snapshots de arquivos |
| Conexões | Provedores de modelos, plugins npm e servidores MCP, com configuração para GitHub por token |
| Android | ADB Wi-Fi com autorizações separadas para shell e root, fluxos reutilizáveis e tarefas agendadas |
| Desempenho | Modo econômico e monitor de memória PSS para os processos visíveis ao app |

## Interface

Seletor da versão Lab 0.9.4 em português. Teste isolado do componente Compose com catálogo fictício e ícones de provedores de exemplo. A barra de filtros desliza horizontalmente. A segunda imagem usa fonte ampliada.

| 360 dp · fonte padrão | 320 dp · fonte a 160% |
| --- | --- |
| <img src="docs/standalone-evidence/lab-094/picker-360.png" width="270" alt="Lista de modelos e atalhos para favoritos e recentes"> | <img src="docs/standalone-evidence/lab-094/picker-320.png" width="240" alt="Lista de modelos em tela estreita com letras ampliadas"> |

As duas capturas de configurações abaixo são históricas.

| Configurações locais | Modelos e motor |
|---|---|
| <img src="docs/standalone-evidence/device-0.5/phone-settings-pt-BR.png" alt="Tela de configurações locais com armazenamento, arquivos, agentes, ADB e memória" width="270"> | <img src="docs/standalone-evidence/device-0.5/phone-models-pt-BR.png" alt="Tela para definir modelo e agente padrão e editar a configuração global" width="270"> |

## GitHub

1. Para conectar o GitHub, abra **Configurações locais → Plugins e MCP**, preencha a integração do GitHub e informe o token no campo do aplicativo.
2. Salve e aplique a configuração em **Motor e rede**. Teste com uma consulta de leitura aos seus repositórios.

As permissões do token determinam quais repositórios e operações ficam disponíveis. Se preferir conferir o arquivo baixado, compare seu SHA-256 com o `SHA256SUMS` da release.

## Referências de versões anteriores

- [Compilar e assinar um APK](docs/BUILD.md)
- [Ver as 49 funcionalidades e suas pendências](docs/CHAT_FEATURES_STATUS.md)
- [Consultar os resultados e limites dos testes](docs/CHAT_VALIDATION.md)
- [Ver a documentação do projeto Android oficial](https://github.com/anomalyco/opencode-mobile/tree/android/v0.9.4/android)

O código Kotlin, a configuração Gradle e os scripts nativos ficam no Git. Para usar os binários ARM64 já compilados, baixe o ZIP de fontes da release. A chave usada para assinar os APKs distribuídos fica fora do repositório.

Consulte a [licença](LICENSE) e os [avisos dos componentes incluídos](app/src/main/assets/licenses/STANDALONE-NOTICE.txt).
