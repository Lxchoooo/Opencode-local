OpenCode Local 0.8.6 para Android 13 ou superior, ARM64.

- Importação de conversas em JSON e Markdown em Configurações locais → Arquivos, no projeto selecionado. Aceita arquivos UTF-8 de até 8 MiB.
- O JSON aceita as exportações de conversa do OpenCode. O Markdown recupera o histórico de texto, incluindo as saídas de ferramentas como texto. Importações repetidas são recusadas.
- Mantém o pacote ai.opencode.standalone.harness e o certificado da prévia 0.8.5, permitindo atualizar essa instalação. Para trazer conversas da instalação 0.8.1, exporte os arquivos nela e importe na 0.8.6.
- Inclui a atualização do catálogo OpenRouter com GLM 5.3 Free e GLM Latest Free, conforme o acesso da conta.

Validação concluída com quatro testes Kotlin e importação seguida de exportação em Linux e no motor Bionic ARM64 sob QEMU. Assinatura v2, alinhamento de 16 KiB e hashes do runtime verificados. A instalação em aparelho físico segue pendente.

O código-fonte completo desta versão está na tag v0.8.6-harness-preview e na branch codex/harness-reliability.
