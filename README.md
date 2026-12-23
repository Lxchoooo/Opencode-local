# OpenCode Local

**Programe no Android com um terminal, um editor e um agente de IA no mesmo aplicativo.** Abra uma pasta, escolha o modelo e acompanhe as alterações no chat.

## Qual APK baixar?

| Android do celular | Download para ARM64 |
| --- | --- |
| **10, 11 ou 12** | [**Baixar Android 10+** · Compatibilidade](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Android10plus-ARM64.apk) |
| **13 ou superior** | [**Baixar Android 13+** · Original](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-arm64.apk) |

As duas edições são da versão **1.3.0 Pastas**. Confira a versão em **Configurações → Sobre o telefone → Versão do Android**. Ambas exigem um sistema ARM64. A edição 10+ é experimental e ainda precisa de validação em aparelho físico.

**Antes de instalar a edição 10+** · Este APK experimental usa uma chave de assinatura de uso único. Se a próxima versão usar outra chave, exporte seus dados antes de desinstalar a edição 10+ para atualizar.

[Todos os arquivos e versões](https://github.com/taldoshawn/Opencode-local/releases) · [Guia de compatibilidade](docs/ANDROID-10.md) · [English](README.en.md)

## Instalação

1. Confira se o celular usa Android 10 ou superior e sistema ARM64. Baixe o **.apk** da linha correspondente acima.
2. Abra o APK pelo gerenciador de arquivos. Se o Android pedir, autorize a instalação por esse aplicativo. Você pode revogar a permissão depois.
3. Abra **Projetos → Novo projeto** e escolha uma pasta de teste. Configure o provedor e o modelo. Comece com **Plan** para planejar ou **Build** para editar.

**Atualização** · A edição 13+ usa `ai.opencode.standalone.shared`. A edição 10+ usa `ai.opencode.standalone.compat10`. Elas aparecem separadamente no celular e não compartilham dados automaticamente. Faça backup dos projetos antes de trocar de edição. Para atualizar por cima, a assinatura deve ser compatível.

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
| [APK Android 10+](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Android10plus-ARM64.apk) · [SHA-256](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Android10plus-ARM64.apk.sha256) | Edição de compatibilidade, API 29 |
| [APK Android 13+](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-arm64.apk) | Edição original, API 33 |
| [Fontes com runtime ARM64](https://github.com/taldoshawn/Opencode-local/releases/download/v1.3.0-pastas/OpenCode-1.3.0-Pastas-source.zip) | Pacote original 13+ com as oito bibliotecas. Para 10+, veja o [guia](docs/ANDROID-10.md) |
| [SHA256SUMS](docs/releases/SHA256SUMS) | Conferir o APK original e o ZIP com `sha256sum -c SHA256SUMS` |

O ZIP automático do GitHub contém o código do Git. Para repor os componentes nativos em um clone, siga o [guia de compilação](docs/BUILD.md).

## Documentação

- [Uso, configuração e testes](GUIA.md) · [Integração Codex](docs/CODEX-130.md) · [Limitações conhecidas](PENDENCIAS.md)
- [Histórico](CHANGELOG.md) · [Próximas etapas](ROADMAP.md) · [Arquitetura](ARCHITECTURE.md)
- [Publicar](docs/RELEASING.md) · [Contribuir](CONTRIBUTING.md) · [Comunicar um problema](https://github.com/taldoshawn/Opencode-local/issues/new/choose) · [Segurança](SECURITY.md)

Projeto independente baseado no [OpenCode](https://github.com/anomalyco/opencode). Consulte a [licença MIT](LICENSE) e os [avisos dos componentes distribuídos](app/src/main/assets/licenses/STANDALONE-NOTICE.txt).
