# Arquitetura

| Caminho | Responsabilidade |
| --- | --- |
| `app/` | Inicialização Android, integração do motor, diagnóstico e persistência local |
| `core/` | Componentes compartilhados e recursos visuais |
| `feature/` | Telas e fluxos como sessão, editor e configurações |
| `server/` | Serviços locais e armazenamento de projetos |
| `standalone/engine/` | Adaptações TypeScript do motor, ferramentas e provedores |
| `standalone/local-engine/` | Base de distribuição e reconstrução do motor |
| `standalone/tests/` | Testes de projeto, chat, busca e permissões |

A interface envia o turno para o motor local. O modelo escolhido pode depender de um provedor remoto. No modo Codex, um processo adicional trata o turno. Veja os [limites da integração](docs/CODEX-130.md).

As bibliotecas ARM64 ficam no pacote completo da Release. O [manifesto](app/src/main/assets/standalone/runtime-arm64-v8a.properties) fixa os hashes para [restauração e compilação](docs/BUILD.md).
