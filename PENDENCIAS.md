# OpenCode Local 1.3.0 · estado da entrega

Consulte o [registro de compilação](docs/BUILD-130.txt) para a identificação dos artefatos. Ainda falta validar a instalação e os fluxos de uso em um telefone ARM64.

## Codex no Android

- A integração usa o CLI Linux ARM64 estático, executado como processo filho. Os testes com QEMU usaram o executável ARM64 real, o OpenCode para Linux e um modelo simulado. Eles não reproduzem SELinux, o filtro de chamadas de sistema, o gerenciador de processos ou o armazenamento de um telefone.
- Testar o primeiro carregamento em instalação nova e sobre a versão 1.2.0. Abrir a lista de agentes em um projeto recém-criado. Conferir Build, Plan e Codex. Verificar o comportamento com um agente antigo também chamado codex.
- Medir a memória de pico e a latência no Moto G34. Verificar pausa, retomada, tela apagada, encerramento pelo sistema, revogação de autorização e limpeza do cache após encerramento abrupto.
- Validar provedores reais com mensagens longas, imagens, uso de tokens e cancelamento. Conferir a apresentação de custos intermediários. O texto já chega progressivamente nos testes locais. Falta confirmar a cadência no app, medir o custo de falhas intermediárias e testar provedores que enviam as respostas em um bloco.
- Se o Android impedir a execução do binário estático, será preciso portar o CLI para Bionic. O teste de versão local em Motor e rede permite detectar falha de início. Não há troca automática para outro agente. Selecione Build para continuar.
- O código Rust das dependências externas não foi incorporado a este ZIP. Veja a versão, o pacote original e a verificação em [CODEX-130.md](docs/CODEX-130.md).

## Alterações da versão 1.3.0

- A transmissão foi verificada com um provedor que retém a parte final até que a API local do chat devolva a primeira parte. Testar a renderização no telefone com redes instáveis.
- O teste do CLI e a limpeza de diretórios antigos passaram em Linux. O teste de nome alternativo de um agente personalizado no Robolectric e a atualização instalada ainda precisam ser confirmados.
- A restauração do editor passou nos testes Java de conflito, corrupção, concorrência e isolamento. Avaliar o comportamento de salvamento em segundo plano no aparelho.
- A simulação de leituras em série agora conclui o caso de quatro arquivos com Build e Codex. Medir desempenho em tarefas reais com cada provedor.
- Ainda há casos em que instruções do projeto e esquemas de ferramentas podem exceder o contexto por si sós. O aplicativo mantém as instruções e pode exibir erro de contexto nesses casos.

## Comparação de qualidade

A [avaliação local](standalone/eval/README.md) traz doze critérios para uma correção de código. Ainda falta executar os modelos reais com orçamentos equivalentes. Medir também tempo de abertura, pressão de memória, consumo, falsos alertas nos testes e entradas fora dos formatos previstos. Uma vitória em um caso não prova superioridade geral.

## O que foi verificado

| Área | Evidência obtida | Limite da evidência |
| --- | --- | --- |
| Projetos | Dois projetos e três chats testados em Java. O motor Linux recebeu instruções e skill do projeto e recusou o caminho de outro chat. | Validar a interface e o ciclo de vida no Android. |
| Instruções e skills | A próxima chamada de teste recebeu a nova regra e deixou de receber a skill desligada. Os links simbólicos de teste foram recusados. | O teste não chamou um provedor de IA. |
| Arquivos | Uma alteração local sobreviveu à sincronização. A cópia de outro chat permaneceu intacta. | É preciso repetir no armazenamento compartilhado do Android. |
| Harness | 37 testes em Bun e em Node, mais dois testes de inteligência de código no Bun e 15 cenários com o servidor local. | Modelo simulado. Repetir no Android com um provedor real. |
| Busca | Um arquivo real de 100 MiB foi pesquisado por posição, termo e página. O modo ranked considera caixa e acentos equivalentes. | O modo por relevância usa palavras inteiras e frases. Não reconhece sinônimos por significado. |
| DevTools | Teste em Chromium desktop 360 × 800 e DOM simulado. Quatro alertas, limites, privacidade e preservação do formulário passaram. | Falta o teste em System WebView. |
| Privacidade e rede | Filtro Java com 15 casos sintéticos. As verificações de WARP usaram respostas simuladas. | Exportação completa no app e túnel real ainda sem comprovação. |

## Código novo que precisa rodar no aparelho

- **Projetos.** Abrir pela lateral, criar, renomear, conferir busca, fixados, rascunhos e seleção. Verificar sessões com paginação e após reiniciar. A lista usa as sessões carregadas. As notas têm limite de 8 KiB, as instruções de 16 KiB e o conjunto de skills ativas de 16 KiB. São até 32 skills de 8 KiB, 128 arquivos, 100 MiB por arquivo e 256 MiB no conjunto compartilhado. Cada cópia ocupa espaço na pasta do chat.
- **Pastas.** Testar criação em `/storage/emulated/0/Opencode/`, revogação de acesso, importação de pasta e troca de projeto. Alterar a pasta padrão afeta chats novos. A remoção de um arquivo comum não revoga cópias anteriores. Mover a sessão pode preservar o texto do histórico e não transfere arquivos privados automaticamente.
- **Editor.** Conferir a busca literal, substituição no rascunho, seleção de trechos, conflito com escrita simultânea do agente e recuperação no histórico. O editor abre até seis abas de 256 KiB. Uma comparação muito grande pode gerar um único trecho. A saída Git tem limite de 64 KiB. A seleção salva arquivos e não executa git add ou commit.
- **Agentes.** Em agentes locais, testar os seis modelos opcionais de subagente e o revisor existente. Cada modelo abre um rascunho para revisão. Validar permissões, troca de modelo, esforço nativo quando disponível e recarga de MCP, plugin e AGENTS.md. Elegibilidade e custo dependem do provedor.
- **Navegador.** Testar a prévia, conceder acesso por site e chamar browser_devtools com panel issues. Conferir se o formulário e a aba permanecem abertos enquanto o agente pergunta, roda comandos e aguarda. A análise aponta possíveis problemas de layout e rótulos. Há limite de 1.500 elementos e 40 alertas. Abas podem compartilhar cookies do WebView. Os scripts por site não oferecem toda a infraestrutura de extensões do Chrome.
- **Exportação.** Gerar Markdown e JSON com tokens fictícios no plugin, em comandos e no histórico. Inspecionar cada arquivo. Uma credencial divulgada antes da correção continua exposta nas cópias antigas. Revogue a credencial no provedor e substitua-a no app.
- **Rede.** Validar o WARP em Wi-Fi e dados móveis, com perda e troca de rede. Conferir a saída de cada cliente separadamente. O teste do motor não prova o tráfego do Shell, de plugins ou do WebView.

## O que ainda falta implementar ou concluir

1. Testar a instalação fria e a atualização com a mesma assinatura em aparelho ARM64. Medir a inicialização, o consumo de memória, a estabilidade e o retorno após suspensão. Definir e custodiar a chave permanente antes de distribuir atualizações públicas.
2. Reforçar o isolamento com processos e permissões de sistema. Hoje há separação de diretórios, validação de caminhos e filtros de sessão. Um programa arbitrário com o mesmo UID do app ainda pode acessar outros dados autorizados ao processo.
3. Completar delegação coordenada com resolução de conflitos, orçamento de execução, retomada persistente e validação independente dos resultados. Os perfis disponíveis são configuráveis manualmente.
4. Implementar busca semântica com índice por projeto e controle de invalidação, além de compactação orientada por custo real do provedor. A busca por termos usa páginas de 32 MiB e cache de posições por até 15 segundos. O orçamento do Codex estima a contagem por texto, ferramentas e mídia. Os números do provedor podem divergir.
5. Ampliar o editor com LSP para outras linguagens, gestão completa de branches, stage por trecho e restauração de vários arquivos em uma transação. Testar a recuperação de rascunhos em aparelhos de pouca memória e durante encerramento forçado. Checar armazenamento indisponível e abas com arquivos removidos.
6. Implementar comparação visual automatizada de capturas, perfis web com dados isolados e testes de longa duração. Completar a integração para iniciar e acompanhar builds de APK pelo app com autorização explícita, além de consultar execuções já existentes.

Os detalhes de privacidade, rede e migração da versão anterior continuam em [VALIDACAO-100.md](docs/VALIDACAO-100.md).
