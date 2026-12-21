# OpenCode Local Lab 0.9.3

**Android 13 ou posterior · ARM64 · código de versão 92 · pacote `ai.opencode.standalone.lab`**

## Como começar

1. Faça uma cópia de segurança do projeto. Abra o APK no Android. A instalação deve atualizar o Lab 0.9.2 assinado com o mesmo certificado. A versão de produção tem armazenamento separado.
2. Abra o **OpenCode Local Lab**, escolha o projeto e configure um provedor com um modelo que aceite ferramentas. Guarde a credencial no campo do provedor. O APK não contém modelo de linguagem, chave de API ou créditos.
3. Em **Configurações locais → Memória**, mantenha o modo de baixo consumo. Em **ADB e root**, use **Recursos do aparelho sem root** para ver RAM disponível, espaço, perfil e bateria. O valor de RAM disponível é do sistema inteiro.
4. Faça o primeiro teste em uma pasta de trabalho descartável. Crie `estoque.ini` com duas linhas, `Produto: Lápis` e `Lote: K8-27`. Mantenha `lote.txt` ausente antes do teste.

Pedido para copiar no chat

> Leia o lote em estoque.ini. Crie lote.txt contendo apenas o valor. Confira o arquivo criado e me diga o resultado.

O esperado é `K8-27` em `lote.txt`, sem numeração de linhas e com o arquivo de origem intacto. Confira a ordem das operações no histórico da conversa. Se a escrita for recusada, a mensagem do modelo sozinha não comprova que o arquivo existe.

## O que o motor faz

O modelo propõe a próxima ação. O **harness** é o código que organiza as ferramentas, aplica os limites da sessão e devolve as evidências ao modelo. Um modelo pequeno pode acertar mais quando recebe uma decisão curta por vez. Ele ainda pode errar um diagnóstico, um algoritmo ou uma explicação.

| Etapa | Funcionamento | Código principal |
| --- | --- | --- |
| Contexto | O motor local do OpenCode monta a conversa, o projeto, as instruções e as ferramentas permitidas. | `LocalEngineClient.kt` e `LocalDeviceSettings.kt` |
| Seleção de etapa | Em pedidos simples de dois arquivos com verificação explícita, o motor oferece uma operação por vez. A próxima depende do resultado recebido. | `standalone/engine/guide.ts` |
| Execução | A chamada passa pela política original de permissões. A camada local bloqueia combinações prematuras e confere ferramenta, caminho e, quando reconhecido, o conteúdo esperado. | `port.ts` e `effort.ts` |
| Revisão | Para tarefas gerais, as últimas 40 mensagens após o pedido alimentam um resumo curto. Ele sinaliza edições sem leitura posterior, falhas e ausência de verificação recente. Nenhum comando de teste é criado ou autorizado por esse resumo. | `guide.ts` e `checks.ts` |
| Dispositivo | Uma ponte MCP autenticada, acessível pelo endereço local do aparelho, confere a rota, a autorização e a resposta antes de gravar o estado da operação. | `LocalDeviceBridge.kt` e `DeviceCommand.kt` |
| Tela | O serviço de acessibilidade compara a janela, a revisão, o aplicativo e o elemento antes da ação. Uma alteração visual posterior é apenas uma observação. | `ScreenVision.kt` e `ScreenAccessibilityService.kt` |

A sequência guiada cobre instruções curtas em português e inglês com origem, destino e conferência. Ela usa a leitura já autorizada. Para textos pequenos, reconhece algumas cópias simples, campos únicos no formato chave e valor e conversões de caixa. Quando consegue determinar o valor, rejeita a gravação divergente. A conferência é textual e tolera uma quebra de linha final. Não equivale a uma comparação binária. Dados ambíguos, páginas incompletas e transformações complexas podem exigir análise do modelo.

Em tarefas maiores, use critérios independentes de aceitação. Exemplo de pedido

> Revise o erro de compilação no projeto selecionado. Leia as instruções do projeto. Antes de editar, mostre a causa que encontrou. Preserve minhas alterações. Registre as etapas e dependências em task_checks. Faça a menor correção suficiente. Execute os testes autorizados e informe os comandos, os resultados e o que faltou validar.

Os pontos de recuperação cobrem ferramentas de arquivo compatíveis. Para desfazer, peça a lista de `file_recovery` e confira a transação e os caminhos. A recuperação não desfaz comandos livres, toques no Android ou alterações externas.

## Controle do aparelho

### Sem root, sem ADB

`device_overview` usa as APIs do próprio Android. Mostra recursos do aparelho e indica as permissões configuradas. O nível de memória disponível pode variar a cada amostra.

> Consulte device_overview. Diga qual perfil está ativo e quanto espaço e RAM estão disponíveis. Não execute comandos.

Para interagir com um app aberto, autorize a acessibilidade em **Visão de tela**, selecione a conversa, escolha o modo e marque **Permitir pedidos de toque e rolagem**. Use primeiro um aplicativo simples, sem dados pessoais. Para uma janela estável, prefira a leitura de acessibilidade. Captura de imagens é opcional e tem controle separado.

> Quando eu abrir a lista, consulte screen_targets e peça uma rolagem para frente no elemento rolável. Aguarde minha confirmação. Leia a tela de novo e me diga o que apareceu. Se a tela mudar antes de eu confirmar, pare.

- `screen_targets` entrega até 32 elementos visíveis com identificador e revisão. O rótulo vem da tela e pode ser enganoso. O texto pode chegar ao provedor escolhido.
- `screen_action` permite toque, rolagem para frente e rolagem para trás. A confirmação expira em 25 segundos. Confira o aplicativo e o alvo no diálogo. Cada pedido consome sua revisão. A operação pode ser recusada se a tela mudar ou a janela deixar de estar disponível.
- A ferramenta não digita texto nem usa coordenadas livres. Bloqueia a tela travada, a própria interface, janelas restritas conhecidas, campos editáveis ou sensíveis detectados e árvores além dos limites de leitura. Aplicativos que não expõem os controles à acessibilidade podem não funcionar. Essa filtragem não reconhece toda ação sensível de um aplicativo de terceiros.
- Mudar o modo desativa as ações. Encerrar a visão revoga a autorização da sessão. O botão de revogação em **ADB e root** também desativa os comandos do chat. Ele mantém o pareamento manual.

### ADB, root local e root via ADB

Mantenha **Limitar o chat a diagnósticos por ADB e root** ativado para o primeiro uso. Cada rota precisa da sua autorização. O modo de diagnósticos permite seis consultas fixas, disponíveis conforme o sistema e o acesso concedido.

| Rota de `device_probe` | Pré-requisito | Identidade esperada |
| --- | --- | --- |
| `adb` | Depuração sem fio pareada, conectada e liberada para o chat | UID 2000 |
| `root` | Aparelho já com root, `su` autorizado no gerenciador e opção local liberada | UID 0 |
| `adb_root` | ADB conectado, teste de root via ADB e permissão própria no chat | UID 0 |

Os perfis são `identity`, `display`, `storage`, `memory`, `battery` e `thermal`. Por exemplo

> Verifique as permissões com device_overview. Se a rota root já estiver autorizada, execute device_probe com route root e profile identity. Mostre o UID e o código de saída. Se falhar, pare.

O motor confere o UID na execução e procura um marcador diferente por chamada. Uma falha de transporte, um UID imprevisto, a ausência do marcador ou uma saída diferente de zero impedem a indicação de sucesso. Depois de uma falha detectada na conversa recente, o guia bloqueia novas ações de dispositivo naquele turno. O código de saída zero só confirma que o comando terminou normalmente. Uma confirmação funcional pode exigir outra leitura.

**Atenção com comandos livres.** Desligar o limite de diagnósticos permite comandos arbitrários do chat nas rotas habilitadas. O UID conferido é o de entrada da rota. Comandos de shell podem iniciar outros processos. O controle se aplica à ponte do chat e não cria um isolamento completo para o processo local. O shell local do agente usa as permissões do aplicativo e pode acessar seus arquivos privados. Recuse solicitações que peçam dados privados ou permissões inesperadas. Cancelar uma tarefa não reverte efeitos já produzidos.

## Memória em celulares com 2 a 3 GB

O perfil econômico usa até 32 KiB de prévia de comando, 1 MiB de orçamento para análise de código e 4 MiB de cache de imagem. Em pressão crítica, a prévia cai a 8 KiB, e os orçamentos de análise e cache vão a zero. A memória total do processo inclui a interface, o motor nativo, bibliotecas e buffers adicionais. Esses limites internos não são uma previsão do consumo total.

Prefira provedor remoto, uma tarefa ativa e leitura de texto. OCR contínuo, imagens, terminais e compilações grandes disputam memória com os demais aplicativos. Em **Memória**, registre o uso em repouso, depois de uma conversa longa, durante a edição e ao voltar do segundo plano. O histórico pode ser exportado para comparar sessões. O teste em computador não mede a RAM do app em um celular.

## Reproduzir a compilação

O ZIP contém o projeto, o motor ARM64, seis bibliotecas auxiliares, o manifesto de hashes e testes. Em Linux x86_64 use JDK 17, SDK Android com plataforma 37.1, Build Tools 36.0.0 e Python 3.11 ou superior. Defina `ANDROID_HOME`. Execute `bash standalone/scripts/build-lab.sh` na raiz. A opção `--rebuild-runtime` recompila também o motor. O script precisa de rede para as dependências. Uma nova chave de laboratório é criada se não houver uma disponível. A chave privada desta compilação não acompanha o projeto.

## Comparação com o mesmo modelo

**Lab 0.9.2 obteve 0/6. Lab 0.9.3 obteve 6/6.** Cada caso rodou uma vez em cada motor final de computador, com o Qwen3-0.6B Q8_0 em llama.cpp, Linux x86_64, janela de 8.192 tokens, três threads, temperatura configurada em 0,1 e semente 42. O modelo recebeu a mesma instrução Android para operações dependentes e o perfil econômico. Os dois motores foram compilados com a mesma versão base. Usei o código da distribuição Lab 0.9.2 para o teste anterior.

| Tarefa | 0.9.2 | 0.9.3 |
| --- | --- | --- |
| Extrair código em inglês | Leu, mas a escrita falhou | Passou |
| Extrair versão em português | Leu, mas a escrita falhou | Passou |
| Copiar texto em português | Edição falhou antes de ler | Passou |
| Converter campo para maiúsculas | Leu, mas a escrita falhou | Passou |
| Extrair setor em português | Leitura e edição falharam | Passou |
| Converter campo para minúsculas | Leu, mas a escrita falhou | Passou |

Cada projeto começou sem o arquivo de destino. Na 0.9.2 o destino permaneceu ausente em todos os casos. Na 0.9.3 a sequência foi leitura, escrita e nova leitura nos seis casos. O critério de aprovação exigiu leitura da origem, escrita e releitura posterior do destino com horários coerentes, conteúdo esperado ao remover espaços externos, origem preservada, conjunto de arquivos correto, resposta transmitida e mensagem final. O teste não avalia a qualidade de cada frase nem garante o resultado de uma tarefa diferente.

Quatro casos orientaram os ajustes. Os dois últimos foram adicionados depois para variar nomes, valores e instruções. O conjunto é pequeno e concentrado em texto. Não mede equivalência a Claude Code ou Codex, refatorações extensas, autonomia de longo prazo ou velocidade no celular. A comparação usa um servidor local de testes e concentra a avaliação nas ferramentas de arquivos. O aparelho real expõe outras ferramentas e instruções ao provedor.

Para repetir, use `standalone/tests/real-model.py` com o diretório das bibliotecas Linux x86_64 recompiladas para teste, um servidor de modelo em loopback e os argumentos `--model qwen3-local --android-guidance --case NOME`. Os casos são `original`, `pt`, `pt-copy`, `transform`, `catalog` e `casefold`. O projeto distribuído só incorpora bibliotecas do aplicativo para ARM64.

## Verificações da entrega

- Compilação Android com R8 e redução de recursos. Assinatura v2 verificada, um ícone de entrada, 11 autoridades de conteúdo distintas e escopo de pacote do Lab. As 14 bibliotecas ARM64 passaram pela verificação de alinhamento. Os sete arquivos do motor têm os hashes esperados.
- **23 testes do módulo Android** passaram nas quatro classes selecionadas, com JVM e Robolectric. Cobriram histórico, bloqueio de permissões, tratamento de saída, revisão vencida, troca de janela e conversa. Os testes de identificação do shell simularam UIDs no Linux. As ações de tela utilizaram um executor de teste.
- **38 testes Bun** passaram, com 290 asserções. **24 cenários de integração** do motor passaram com respostas simuladas. O cenário de índice excedeu o tempo limite enquanto outras compilações disputavam recursos. Passou ao ser repetido isoladamente. Também passaram dois testes estáticos de entrada, quatro do terminal e dois isolados de histórico de memória.
- **Limites** — Sem celular conectado. Permanecem sem verificação física a instalação e abertura do APK, o consumo total em aparelhos de 2 a 3 GB, os diálogos de acessibilidade, o pareamento ADB, a execução de `su`, a autonomia de bateria e o comportamento sob pressão prolongada. Nenhum comando foi executado com root em aparelho real.

No ZIP, `docs/ensaios-093.txt` contém resultados resumidos e `docs/alteracoes-093.patch` reúne as mudanças acumuladas em relação ao código 0.9.0. O patch passou em `git apply --check` contra essa base. Os relatórios das versões anteriores são históricos.

**APK** · 113.051.630 bytes (107,8 MiB)  
**SHA-256 do APK** · `2ebcfaa8363de47560f150a032c8fc3140a53fe593482c6924c2716fc0b3207a`  
**SHA-256 do certificado de laboratório** · `bff2c672adf31bad1a285d2ec09ba35a2c9d691cbc566b19740fc427849939e5`
