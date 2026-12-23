# Histórico de versões

## [1.4.0 · Jailbreak, permissões e acesso root](https://github.com/taldoshawn/Opencode-local/releases/tag/v1.4.0)

ARM64, versão interna 104. A edição original exige Android 13. A [edição de compatibilidade](docs/ANDROID-10.md) exige Android 10. As duas são assinadas com a chave de produção do projeto.

- **Agente Jailbreak integrado**: aparece ao lado de Build, Plan e Codex e recebe automaticamente as instruções anexadas como prompt de sistema. Não exige configuração manual; um agente personalizado antigo chamado Jailbreak continua compatível.
- **Aviso de acesso a todos os arquivos**: na abertura em Android 11+, explica os riscos, mostra o caminho em Configurações do Android e oferece o botão para abrir a permissão. No Android 10, o fluxo continua pela pasta privada e pelo seletor de documentos.
- **Root**: quando um gerenciador conhecido está presente, avisa uma vez por versão e oferece abrir o gerenciador; **Configurações locais → Motor e rede** ganhou o botão **Abrir configurações do gerenciador de root**.
- **ADB e root sem limite de diagnóstico**: a restrição que só permitia diagnósticos foi removida. Comandos continuam dependendo de autorização explícita, mas executam comandos arbitrários quando autorizados.
- **Assinatura**: o APK 10+ 1.4.0 usa a chave de produção e não atualiza por cima do 10+ 1.3.0, assinado com chave descartável. Exporte e desinstale o antigo antes de instalar. A edição 13+ atualiza por cima da 1.3.0.

Veja [limitações e testes pendentes](PENDENCIAS.md) e o [guia de uso](GUIA.md).

## [1.3.0 · Pastas](https://github.com/taldoshawn/Opencode-local/releases/tag/v1.3.0-pastas)

ARM64, versão interna 103. A edição original exige Android 13. A [edição de compatibilidade](docs/ANDROID-10.md) exige Android 10 e usa identificador próprio.

- O agente pode trabalhar com anexos e cache fora da pasta da conversa, respeitando as permissões disponíveis. Confira os caminhos antes de aprovar operações.
- O editor recupera rascunhos de até seis abas. A busca prioriza palavras inteiras e expressões entre aspas.
- O chat mostra respostas progressivas quando o provedor oferece suporte.
- Integração experimental do Codex com diagnóstico local e seleção explícita no chat.

Veja [limitações e testes pendentes](PENDENCIAS.md). O APK e o pacote completo mantêm os bytes da distribuição original. O Git inclui documentação, automação e o teste de busca atualizado.

## [0.9.8 · Lab](https://github.com/taldoshawn/Opencode-local/releases/tag/v0.9.8-lab)

Canal separado para testes do seletor de modelos. [Notas de interface](docs/INTERFACE-098.md) · [Arquivo de releases](https://github.com/taldoshawn/Opencode-local/releases)
