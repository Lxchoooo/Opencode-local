# Arquitetura: OpenCode Local Next Generation

## Base e compatibilidade

O app Android continua responsável por interface, ciclo de vida, armazenamento e permissões. Durante a migração, o OpenCode 2.5.1 empacotado permanece como backend padrão. O projeto já usa Kotlin/Compose com módulos de apresentação e transporte separados. Não movemos o banco de sessões, as credenciais nem as configurações existentes. Não alteramos pacote, assinatura ou formato persistido para introduzir um novo backend. Sessões de um backend não são reinterpretadas por outro sem um importador explícito e testado.

| Componente | Direção |
| --- | --- |
| Interface Compose, integração com Android e SAF | Manter a base nativa; evoluir fluxos e tokens em fatias e preservar atalhos. |
| OpenCode/porta Bun empacotada, Git, PTY, MCP | Manter enquanto servirem; isolar dependências em contratos explícitos antes de trocar o backend. |
| Harness e eventos | Evoluir a verificação já existente. Contrato alvo: conversa → turno → item, IDs estáveis, interrupção, redirecionamento e evidências reais. Resultado incerto de escrita/processo nunca leva a repetição automática. |
| Provedores | Adaptadores por protocolo e registro de capacidades declaradas. Distinguir Responses, Chat Completions e APIs nativas; limites, custos e suporte ausentes ficam desconhecidos. |
| Contexto e persistência | Manter bancos atuais; introduzir registros aditivos por workspace e sessão. Recuperação textual primeiro, semântica só com ganho medido. Artefatos longos ficam por referência; não simular contexto maior. |
| Navegador | Manter WebView isolada em processo leve (mesma identidade do aplicativo, não uma fronteira de segurança). Controle de origens e permissões no host; o conteúdo externo nunca concede autorização. |
| Android ARM64 | Manter integração atual até medir alternativa. Um spike JNI/FFI futuro deve empacotar biblioteca nativa com ABI pequena e aferir portabilidade, segurança, PSS e inicialização. |

## Proveniência do Codex

Referências: [fonte pública em c467837](https://github.com/openai/codex/commit/c467837c262786cc769dc0152470a75457978d87), [release estável rust-v0.178.0](https://github.com/openai/codex/releases/tag/rust-v0.178.0), [App Server](https://developers.openai.com/codex/app-server) e [matriz de builds](https://github.com/openai/codex/blob/c467837c262786cc769dc0152470a75457978d87/.github/workflows/rust-release.yml). Codex é Apache-2.0. Nesta etapa **nenhum trecho de código, binário ou dependência do Codex foi incorporado**. Ciclo de turno/item e persistência de eventos são referências de arquitetura, não implementações compatíveis do App Server.

O App Server expõe ciclo de sessão e streaming por JSON-RPC; o WireApi oficial usa Responses. O core completo traria dependências de processos e sandbox, e o build ARM64 Linux musl não é um build Android/Bionic. O adaptador Android mantém execução, dados e permissões sob seu controle. Eventual reutilização de rotinas Rust puramente textuais deve fixar commit, atribuição, licença, arquivos modificados e testes. Não importar o patcher inteiro antes de validar dependências, semântica de matches e a política local de paths/links simbólicos.

## Liberação

Validar streaming, ferramentas, cancelamento, desconexão, replay, retomada e falhas pela entrada usada no app; verificar isolamento de workspace, proteção de dados e que texto de terceiros não aciona ferramentas. Só substituir um backend por padrão após paridade, medições no mesmo aparelho e plano de retorno. Logs não incluem segredos nem raciocínio privado.
