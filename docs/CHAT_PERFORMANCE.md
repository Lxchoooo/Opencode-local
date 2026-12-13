# Medidas privadas da reconstrução

## Motor em Linux x86_64

O teste de controle iniciou o servidor 2.5.1 isolado, registrou o MCP de teste, carregou um agente de exemplo e consultou o catálogo. Com o JIT do JavaScriptCore habilitado o PSS do processo foi 268814 KiB. Desabilitando o JIT, foi 196023 KiB. Diferença observada de 72791 KiB, cerca de 27%. Uma segunda comparação registrou 253452 e 185247 KiB. Esses valores não incluem a interface Android nem permitem inferir uso em ARM64. A troca pode aumentar a latência.

## Emulador Android 13 x86_64

Ambiente sem KVM, 2 GiB, build debug instrumentado. Leitura com run-as do próprio aplicativo e /proc por PID em smaps_rollup. Uma amostra durante a segunda inicialização mediu 124681 KiB no app e 141350 KiB no motor. A maior soma observada na sequência de inicialização do teste de agente personalizado foi de 127570 + 164763 KiB, ou 285,48 MiB. Esse teste inicialmente expirou no endpoint de plugins. Após corrigir a espera, o agente real carregou com instruções longas e literais preservados.

Não há linha de base Android comparável da versão 0.6 neste ambiente. Essa medição não é o pico de uma conversa real. Não havia WebView nem outros processos auxiliares do produto nessa amostra. Falta medir em ARM64 com o mesmo histórico em repouso, streaming, rolagem, vinte cartões e ferramentas. Medir processos isolados, GPU atribuível e filhos uma vez cada. Não somar RSS como se fosse PSS. A meta agregada de 300 MB segue sem comprovação.

## Comandos

Os três processos locais de teste em paralelo completaram em 32,023 s no host com os códigos de saída 1, 2 e 3. Um processo de espera longa foi cancelado separadamente. No Android, um comando do shell normal terminou após 33 s com saída e código 7 esperados. O teste de acordo de chaves SPAKE2 no Android passou. Falta uma sessão de ADB Wi-Fi com concessão real de UID 0 para testar a duração nessa rota.

## Monitor em primeiro plano

O monitor opcional coleta uma leitura a cada 10 segundos enquanto o aplicativo está visível. Mantém as 60 últimas amostras na memória do processo e pausa em segundo plano. O pico considera somente leituras com PSS do motor e de todos os processos observados. Processos invisíveis ao Android por restrições de acesso ainda podem ficar fora da soma. O monitor não inicializa o motor nem impõe limites de memória.


Na 0.7.2 debug instrumentada em Android 13 x86_64, após selecionar os 11 modelos sem enviar prompts, três leituras completas de app e motor registraram 291815, 292659 e 291523 KiB de PSS agregado. O maior valor foi 285,80 MiB. Na maior amostra, UI teve 126754 KiB e motor 165905 KiB. Não havia conversa em streaming nem navegador ativo. Inclui instrumentação e não estabelece um teto de consumo em conversas, compilação ou ARM64. Não existe baseline comparável da 0.6 para calcular redução percentual.

O cancelamento do shell normal usa uma sessão separada quando setsid está disponível. Um teste no Android verificou o encerramento de um sleep filho pelo cancelamento da central. Um comando de 33 s continuou funcionando. Comandos concluídos normalmente não têm seus processos de fundo redirecionados encerrados por esse mecanismo. As rotas su/ADB mantêm suas regras próprias.
