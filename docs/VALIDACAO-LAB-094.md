# OpenCode Local Lab 0.9.4

**Android 13 ou posterior · ARM64 · código 93 · `ai.opencode.standalone.lab`**

## Teste em um minuto

1. Faça backup dos projetos e instale o APK sobre o Lab 0.9.3. A assinatura de teste é a mesma. O aplicativo de produção usa armazenamento separado.
2. Abra o chat do motor local e envie **Você tem acesso root?** em uma mensagem isolada. Se o chat estiver sem autorização, a resposta esperada é “Root local desativado no chat. Nenhum comando executado. Confira Configurações locais → ADB e root.”
3. Em **Configurações locais → ADB e root**, mantenha **Limitar o chat a diagnósticos por ADB e root** ativo. Se o celular já tiver root e você quiser autorizar esse acesso, confira a solicitação no gerenciador de root e a opção **Permitir root nas ferramentas do chat**. Toque em **Testar root do chat** ou faça a mesma pergunta novamente.
4. Com uma confirmação válida, a resposta no modo restrito será “Root local confirmado agora (UID 0). Apenas diagnósticos.” Isso se refere ao instante do teste e ao caminho usado. Uma negativa ou uma permissão desligada deixam a situação do aparelho em aberto.

### O que cada pergunta prova

| Pergunta curta | Caminho exclusivo | O que o app verifica |
| --- | --- | --- |
| Você tem acesso root? | `root_status` | Autorização local e identidade por meio de `su` |
| Tem root via ADB? | `adb_root_status` | Autorização das duas opções ADB, conexão e identidade privilegiada nessa conexão |
| ADB está ativo? | `adb_status` | Conexão ADB atual e permissão para usá-la no chat. Root fica sem teste |

O agente identifica perguntas curtas, inclusive algumas abreviações e formas em inglês. Pedidos compostos, anexos e conversas explicativas seguem o fluxo geral. O tratamento local depende do motor gerenciado em uma sessão principal, das ferramentas disponíveis e da autorização do app. É possível que funções auxiliares, como a geração do título, ainda tentem usar o provedor. Para as demais tarefas, configure seu próprio modelo com suporte a ferramentas. O APK não inclui modelos, chaves de API ou créditos.

**Permissões.** O teste usa uma consulta fixa `/system/bin/id -u` na rota permitida. Não instala root, não ativa depuração, não altera as permissões do aparelho e não troca de caminho após uma recusa. Um gerenciador de root pode pedir confirmação. A autorização concedida por ele pode valer para todo o UID do app. Revogue-a no gerenciador quando terminar. O modo de diagnóstico restringe os comandos da ponte. Evite executar projetos ou plugins de origem desconhecida com privilégios concedidos.

| Estado interno | Interpretação |
| --- | --- |
| `verified` | Identidade, código de saída, rota e retorno da consulta conferem. A disponibilidade do shell depende do modo do chat. |
| `disabled` | Permissão desativada. Nenhum comando executado pelo teste. |
| `disconnected` | ADB sem conexão. |
| `busy` | Já existe uma verificação em curso. |
| `timeout` | A verificação ultrapassou o prazo configurado de 12 segundos. |
| `unverified` | Resultado inconclusivo, incluindo recusa ou resposta incompatível. |

## Como o motor mudou

No primeiro ensaio com um modelo pequeno, ele chegou a escrever uma imitação de chamada de ferramenta sem executá-la. Para as perguntas acima, o motor agora escolhe uma única consulta e mostra uma resposta padronizada calculada do resultado recebido no mesmo turno. O modelo fica fora dessas duas decisões. Uma frase gerada pela IA, a autorização em uma preferência ou o resultado do turno anterior não confirmam root.

1. **Reconhecimento.** `standalone/engine/guide.ts` examina a última mensagem do usuário. O roteiro só escolhe uma ferramenta oferecida ao agente e não aceita parâmetros de comando.
2. **Execução.** `port.ts` encaminha o evento ao executor normal da sessão. A checagem passa pelas permissões, pelo histórico de ferramentas e pelo cancelamento. A ponte ainda verifica a permissão no momento do uso.
3. **Prova.** `DeviceCommand.kt` associa a execução a um marcador específico. `RootStatus.kt` exige rota correta, conclusão, UID 0, saída textual 0 e código de retorno 0. O resultado resumido inclui o horário. A resposta ao chat distingue diagnóstico de comandos livres.
4. **Apresentação.** O motor confere o identificador do pedido com o do resultado e só usa campos previstos. Em caso de inconsistência, informa que não conseguiu confirmar o acesso. O botão em configurações consulta a mesma ferramenta de root local.

### Regras para as demais tarefas

O código continua usando OpenCode e a ponte Android. Do repositório aberto do Codex, adaptei a separação entre o roteamento, a execução de ações independentes e as permissões. Não há cópia integral do motor Rust. As referências correspondem à revisão `b758c4ec54e544cf0ed758b32181f1650f68b75b`.

| Referência do Codex | Aplicação no Lab |
| --- | --- |
| [Roteamento](https://github.com/openai/codex/blob/b758c4ec54e544cf0ed758b32181f1650f68b75b/codex-rs/core/src/tools/router.rs#L220) | Cada etapa conserva o conjunto de ferramentas oferecido e recusa chamadas sem ID, com ID duplicado ou de ferramenta indisponível. |
| [Execução compartilhada e exclusiva](https://github.com/openai/codex/blob/b758c4ec54e544cf0ed758b32181f1650f68b75b/codex-rs/core/src/tools/parallel.rs#L347-L364) | Somente consultas independentes reconhecidas podem dividir uma resposta, com limites de 1, 2 ou 4 conforme o perfil. Escrita, shell, teste de root e ferramentas externas desconhecidas ficam isolados. Há uma exceção para reaproveitar esperas idênticas de jobs. |
| [Orquestração de aprovações](https://github.com/openai/codex/blob/b758c4ec54e544cf0ed758b32181f1650f68b75b/codex-rs/core/src/tools/orchestrator.rs#L123) | A seleção de uma ação continua separada da autorização para executá-la. Uma recusa de root encerra aquele teste. |

Para observar o fluxo de arquivos, crie `estoque.ini` com uma linha `Lote: K8-27` em uma pasta de teste sem `lote.txt`. Envie o pedido abaixo.

> Leia o lote em estoque.ini. Crie lote.txt contendo apenas o valor. Confira o arquivo criado e me diga o resultado.

Confira no histórico a leitura, a gravação e a nova leitura. O conteúdo esperado é `K8-27`. Esse roteiro cobre uma classe restrita de tarefas e depende da permissão para editar.

## Escolha de modelos e celulares de 2–3 GB

No seletor do chat, deslize a faixa horizontal para ver todos os filtros. A busca combina o texto digitado com o filtro ativo. O contador mostra quantos modelos atendem ao recorte. Favoritos e recentes aparecem como atalhos e podem voltar a aparecer no grupo do provedor.

- Compare o provedor, a janela de contexto e as entradas de imagem ou PDF na segunda linha. O filtro de contexto considera pelo menos 128.000 tokens. Os dados dependem do catálogo informado pelo provedor.
- O nível de raciocínio só aparece para modelos com variantes. O nível do modelo e o orçamento local do motor são controles diferentes.
- Para alterar o padrão, procure pelo nome, identificador ou provedor em **Agente e configuração**. Selecione o modelo e use **Salvar e aplicar ao motor**. As opções avançadas ficam recolhidas.
- Em **Memória**, mantenha o modo econômico. O perfil reduz o trabalho sob pressão do Android. Até 3.072 MiB de memória total, a política limita o perfil a econômico ou crítico. No econômico, a cache de imagens gerenciada tem orçamento de 4 MiB e a análise de código considera até 1 MiB de fontes por orçamento. São limites de componentes, sem teto rígido para o consumo total.

A interface reaproveita a seleção e as variantes ao montar as linhas, usa uma lista sob demanda, aumenta a altura conforme a fonte e evita a animação de reposicionamento em buscas e listas acima de 80 linhas. Os degradês das bordas são reaproveitados. O tempo de quadro ainda depende do aparelho, da carga e da temperatura.

### Medição opcional no aparelho

O ZIP inclui um utilitário para computador com Python 3 e ADB já autorizado. Ele consulta os contadores do processo da interface antes e depois do intervalo. Não exige root, não redefine os contadores e não guarda conteúdo do chat. Com o Lab aberto em primeiro plano, execute na raiz extraída.

```bash
python3 standalone/scripts/measure-picker.py --seconds 20
```

Abra o seletor, role, procure por um nome, alterne filtros e feche. Repita três vezes com o mesmo catálogo e temperatura parecida. Compare a proporção de quadros classificados como lentos pelo Android em `janky_percent` e as duas amostras de memória proporcional em `ui_pss_mib_before` e `ui_pss_mib_after`. Um campo de memória nulo indica que o aparelho não informou o formato reconhecido. O resultado é do processo da interface, sem incluir o consumo de todos os subprocessos ou medir o pico. O script rejeita amostras vazias, contadores reiniciados ou ambíguos. Consulte a [referência Android para dumpsys](https://developer.android.com/tools/dumpsys).

## Evidências desta compilação

| Ensaio | Resultado | Limite do ensaio |
| --- | --- | --- |
| Interface em Compose | 41 testes aprovados no módulo do seletor | Robolectric API 35. Duas renderizações em português com dados fictícios, 360 dp e 320 dp com fonte a 160%. O teste com 2.000 modelos conferiu as linhas, a seleção e a variante. |
| App Android | 25 testes aprovados | Grupos de comandos, ponte, visão de tela e histórico. Incluem erro de UID, retorno diferente de zero, autorização desativada, parâmetros indevidos e tempo limite. |
| Camada do motor | 39 testes em seis arquivos e mais dois de reaproveitamento de espera | Bun no computador. As verificações de árvore grande incluem até 50.000 arquivos. |
| Motor x86_64 | 27 cenários aprovados | Provedor controlado, incluindo as três perguntas de acesso, edição, revisão, permissões, recuperação, cancelamento e reuso de tarefas. |
| Provedor fora do ar | 6 combinações aprovadas | Uma chamada concluída por pergunta. Root local e via ADB em estado desativado ou verificado só para diagnósticos. ADB conectado ou desconectado sem permissão de uso no chat. Ponte Android simulada. |
| Modelo pequeno | 6 de 6 tarefas de arquivos | Qwen3-0.6B Q8_0 em llama.cpp no Linux x86_64. Conferidas a ordem das ações, a preservação do original, a saída e a releitura. |
| Outros | Dois testes do inicializador e quatro do terminal passaram | O leitor de estatísticas também foi testado com entradas sintéticas. |

Os testes de arquivo usaram um servidor local com janela de 8.192 tokens, três threads, temperatura configurada em 0,1 e semente 42. Cada caso foi executado uma vez na série de validação, com perfil econômico e instrução para separar ações dependentes. Os seis exemplos de extração e cópia não medem a qualidade geral do modelo, nem demonstram equivalência com Codex ou Claude Code.

**Ainda sem medição em aparelho físico.** Não foram avaliados instalação real, concessão pelo gerenciador de root, pareamento ADB sem fio, fluidez sob carga, bateria ou consumo máximo em Android de 2–3 GB. Não há garantia de zero quedas de FPS. As capturas do seletor no README são do teste do componente.

## Integridade e reprodução

- APK otimizado com R8, 107,8 MiB. Assinatura v2 verificada e certificado igual ao do Lab 0.9.3. A compilação de laboratório usa uma chave de teste separada da produção.
- Pacote com uma entrada no lançador, depuração e backup desativados, 14 bibliotecas ARM64 com alinhamento conferido e sete arquivos do runtime validados por SHA-256.
- O ZIP inclui as fontes e o runtime ARM64. A chave privada de assinatura fica de fora. Uma compilação local com uma chave nova terá outra assinatura.
- Confira os resultados em `docs/ensaios-094.txt`. O arquivo `docs/alteracoes-094.patch` contém a diferença acumulada sobre a base 0.9.0, sem os relatórios históricos e sem os binários nativos. Use o ZIP diretamente, pois o patch já está aplicado.

| Item | SHA-256 |
| --- | --- |
| APK | `85702ba403322598ac1e333e0cd1ee42c3b589d8781053d76dbddd5e3e6e9553` |
| Certificado | `bff2c672adf31bad1a285d2ec09ba35a2c9d691cbc566b19740fc427849939e5` |

Para compilar em Linux, use JDK 17, Python 3.11 ou mais recente, Android SDK 37.1 e Build Tools 36.0.0. Defina `ANDROID_HOME` e execute na raiz do projeto extraído.

```bash
bash standalone/scripts/build-lab.sh
```

Para repetir os testes da interface e do aplicativo com Gradle, use o comando abaixo após preparar a compilação Lab.

```bash
bash gradlew --max-workers=1 :feature:composer:testDebugUnitTest --tests '*.modelpicker.*' \
  :app:testLabUnitTest -PstandaloneTestBuildType=lab \
  --tests '*.CommandCaptureTests' --tests '*.LocalDeviceBridgeTests' \
  --tests '*.ScreenVisionTests' --tests '*.LocalTaskHistoryTests'
```

Os testes de integração em `standalone/tests/host-tools.py` usam o motor compilado para Linux. Com o diretório nativo indicado por `NATIVE`, execute cada uma das três consultas simuladas.

```bash
for caso in root_status adb_root_status adb_status
do
    python3 standalone/tests/host-tools.py --native-dir "$NATIVE" "$caso"
done
```
