# Changelog

## Next Generation — desenvolvimento

- Fixada uma base que contém a evolução 0.8.8 e tem proveniência de build ARM64 rastreável.
- Acionamento de testes e build ARM64 de revisão na branch Next Generation, sem publicação automática.
- Registrados caminhos de migração, critérios de aceite e limitações de entrega. Não é uma versão final.
- `task_checks` ganhou uma consulta opcional ao histórico real de verificação e invalidação.
- O navegador preserva a navegação nativa e restringe metadados de URL e detalhes de erros entregues ao agente.
- OnePicker exibe dados de contexto, saída, imagens e ferramentas quando o catálogo fornece esses campos.
- Comparadas duas direções visuais; nenhuma é apresentada como tela concluída.
- O transcript tem um painel expansível para as transições reais de `task_checks`, sem chamadas extras ao modelo. Resumos existentes mantêm a compatibilidade.
- A distribuição ARM64 falha com chave ausente ou incompatível e valida recibos de versões publicadas; compilar não publica por padrão.
- Coleta de inicialização e PSS para o APK Android isolado de benchmark, sem tocar na instalação diária.
- O harness gerenciado mantém proteção de repetição temporária mesmo após reinício do processo.
- A busca no contexto retorna trechos úteis junto ao termo localizado, inclusive em linhas longas, mantendo o limite de bytes.
- Filtros nativos de favoritos, imagens e ferramentas no seletor de modelos.
- Diagnósticos do navegador mascaram padrões de credenciais; aprovações ficam ligadas ao pedido ativo.
- A importação de pastas SAF publica apenas projetos completos, sem modificar a origem.
