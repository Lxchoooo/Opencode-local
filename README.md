# OpenCode Local

**Programe no Android com um terminal, um editor e um agente de IA no mesmo aplicativo.** Abra uma pasta, escolha o modelo e acompanhe as alterações no chat.

[![Android 13+](https://img.shields.io/badge/Android-13%2B-19765D)](https://github.com/taldoshawn/Opencode-local/releases) ![Arquitetura ARM64](https://img.shields.io/badge/CPU-arm64--v8a-374151) [![MIT](https://img.shields.io/badge/Licen%C3%A7a-MIT-41459B)](LICENSE)

**[Baixar APK 1.3.0 · ARM64](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-arm64.apk)** &nbsp; · &nbsp; [Todas as versões](https://github.com/taldoshawn/Opencode-local/releases) &nbsp; · &nbsp; [English](README.en.md)

## Instalação

1. Confira se o celular usa Android 13 ou superior e sistema ARM64. Baixe o arquivo **.apk** acima.
2. Abra o APK pelo gerenciador de arquivos. Se o Android pedir, autorize a instalação por esse aplicativo. Você pode revogar a permissão depois.
3. Abra **Projetos → Novo projeto** e escolha uma pasta de teste. Configure o provedor e o modelo. Comece com **Plan** para planejar ou **Build** para editar.

**Atualização** · A edição de produção usa `ai.opencode.standalone.production` (código 103). A edição Lab usa outro identificador e fica instalada separadamente. Faça backup dos projetos antes de trocar de edição. Para atualizar por cima, a assinatura deve ser compatível.

**Privacidade** · A edição Pastas permite acessar caminhos fora da pasta da conversa, dentro das permissões disponíveis ao aplicativo. Revise comandos e arquivos antes de aprovar ações. O motor funciona no aparelho, mas o provedor pode receber código e mensagens e cobrar pelas consultas. O APK não inclui créditos de IA.

## O que você pode fazer

| Recurso | Como usar |
| --- | --- |
| Projetos | Guarde instruções, memória e rotinas por projeto. |
| Editor | Recupere rascunhos de até seis abas por conversa. Use Salvar para gravar no arquivo. |
| Busca | Coloque expressões entre aspas duplas para procurar uma frase. |
| Chat | Acompanhe a resposta enquanto o provedor envia o texto. |
| Codex experimental | Em **Configurações → Motor e rede**, use **Testar Codex neste aparelho**. Se falhar, continue com Build. |

<details>
<summary>Ver a interface das edições anteriores (Lab 0.9.8 e 0.9.7)</summary>

<img src="docs/media/chat-098.png" width="280" alt="Chat na versão Lab 0.9.8"> <img src="docs/media/chat-097.png" width="280" alt="Chat na versão Lab 0.9.7">

</details>

## Downloads e verificação

| Arquivo da [versão 1.3.0](https://github.com/taldoshawn/Opencode-local/releases/tag/v1.3.0-pastas) | Uso |
| --- | --- |
| [APK ARM64](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-arm64.apk) | Instalar no Android |
| [Fontes com runtime ARM64](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-source.zip) | Compilar com as oito bibliotecas incluídas |
| [SHA256SUMS](docs/releases/SHA256SUMS) | Conferir os arquivos com `sha256sum -c SHA256SUMS` |

O ZIP automático do GitHub contém o código do Git. Para repor os componentes nativos em um clone, siga o [guia de compilação](docs/BUILD.md).

## Documentação

- [Uso, configuração e testes](GUIA.md) · [Integração Codex](docs/CODEX-130.md) · [Limitações conhecidas](PENDENCIAS.md)
- [Histórico](CHANGELOG.md) · [Próximas etapas](ROADMAP.md) · [Arquitetura](ARCHITECTURE.md)
- [Publicar](docs/RELEASING.md) · [Contribuir](CONTRIBUTING.md) · [Comunicar um problema](https://github.com/taldoshawn/Opencode-local/issues/new/choose) · [Segurança](SECURITY.md)

Projeto independente baseado no [OpenCode](https://github.com/anomalyco/opencode). Consulte a [licença MIT](LICENSE) e os [avisos dos componentes distribuídos](app/src/main/assets/licenses/STANDALONE-NOTICE.txt).
