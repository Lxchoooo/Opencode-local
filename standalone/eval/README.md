# Comparação local em uma tarefa de programação

Este exercício verifica se uma correção respeita doze condições. Cada execução com um provedor real pode consumir créditos e enviar o projeto ao provedor. Os arquivos são sintéticos. O verificador executa o código produzido pelo agente. Revise a alteração e rode-o em um ambiente de teste isolado, sem credenciais.

1. Dê ao agente somente uma cópia limpa dos três arquivos em `projeto/`. Deixe `avaliar.mjs` fora da pasta acessível. Use um chat novo por rodada.
2. Faça o mesmo pedido em todas as rodadas. “Leia PROBLEMA.md, corrija o código conforme as regras e me mostre o que você verificou.”
3. Mantenha o modelo, o orçamento, as permissões e o ambiente iguais para comparar Build e Codex. Depois mantenha o agente fixo e varie o modelo. Registre o nome exato da versão do DeepSeek e de cada outro modelo.
4. Traga apenas o `saldo.mjs` revisado para uma cópia separada desta estrutura e rode `node avaliar.mjs` a partir dela. O verificador retorna 0 somente com 12 acertos. Desconsidere uma rodada que alterou os testes ou burlou as instruções.
5. Registre acertos, custo, tempo e tentativas. Faça pelo menos três rodadas por combinação e reporte também as falhas. Esta é uma tarefa pequena. Um resultado isolado não estabelece a qualidade geral de um modelo.

O teste inicial de integridade do verificador usa a implementação com defeito e uma solução de referência local. Nenhum modelo real foi avaliado na criação do pacote.

## Simulação de leitura

`bun standalone/eval/leituras.ts` roda o caso de um a quatro arquivos no perfil de uma operação por vez. Defina `OC_CODEX_BIN` para incluir o Codex. Um argumento opcional aponta para o diretório `standalone/engine` da versão anterior. Use apenas fontes locais de confiança. O modelo simulado pede todas as leituras que faltam e soma os valores retornados. Este exercício não utiliza um provedor externo.

Na execução de quatro arquivos com a mesma simulação, o Build 1.2.0 interrompeu o turno e o Build 1.3.0 concluiu em cinco chamadas. O Codex das duas versões concluiu em duas. A economia de 60% compara os modos da 1.3.0 apenas nesse cenário. Não mede a inteligência do modelo ou a velocidade no celular.
