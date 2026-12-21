# OpenCode Local Lab · Guia da 0.9.2

**Android 13 ou mais recente · ARM64 · código 91 · pacote ai.opencode.standalone.lab**

Este canal de teste usa a chave de laboratório. O app mantém seu próprio armazenamento privado. Não desinstale a versão original para fazer o teste. Não conte com transferência automática das conversas, configurações ou tokens. Use uma cópia do seu projeto e faça backup antes de liberar edição. O shell do agente tem o mesmo acesso aos dados privados que o próprio app.

## Primeiro teste

1. Abra **OpenCode Local Lab**. Selecione um provedor e um modelo compatível com chamadas de ferramentas. Use o campo do provedor para a credencial, sem colá-la na conversa. O modelo de teste do computador não é distribuído no APK.
2. Em **Configurações locais**, escolha o projeto. Em **Agente e configuração**, use **Editar memória do projeto** para guardar restrições curtas sem dados sensíveis. Reinicie o motor após mudar o projeto inicial. O modelo pode receber as notas.
3. No projeto de teste, crie um arquivo pequeno chamado `origem.txt` com um valor qualquer. Use o pedido abaixo no chat.

> Leia origem.txt. Aguarde o resultado. Crie copia.txt somente com o valor lido. Preserve o original. Releia a cópia em outra chamada e me diga se os conteúdos conferem. Se houver erro, explique o que aconteceu e mantenha os dois arquivos disponíveis.

Confira os arquivos e o registro das operações. Para desfazer uma alteração feita por ferramenta com checkpoint, solicite a lista de `file_recovery`, confira o ID e escolha os arquivos. Se o documento mudou depois da intervenção, revise o conflito. A restauração não cobre comandos de shell ou efeitos externos.

## O que foi ajustado nesta rodada

- O motor pede aos provedores compatíveis que usem uma chamada por vez nos perfis econômico e crítico. Quando o provedor envia um lote mesmo assim, a proteção local recusa uma escrita após uma leitura no mesmo lote. A próxima resposta precisa usar o resultado real. A regra inclui gravação, edição, patch, shell, restauração, análise e registro de verificações. Um comando de shell pode conter várias operações internas, fora desse controle.
- Para operações independentes, o limite por resposta é 1 nos perfis crítico e econômico, 2 no equilibrado e 4 no amplo. Esperas idênticas de GitHub ou APKLint podem reutilizar o observador. Esses limites não controlam o total de processos no celular.
- Há exclusão de escritas simultâneas pelo mesmo motor nos caminhos atendidos por `safeWrite`. Uma colisão pede nova leitura em vez de publicar a segunda alteração na sequência. Outros aplicativos e terminais não participam desse bloqueio.
- O cache de imagens continua vazio quando a interface vai ao fundo, mesmo que o monitor de saúde recalcule o orçamento. O modo de baixo consumo começa ligado.
- O histórico em **Configurações locais → Memória** guarda até 181 amostras durante a vida do processo e exibe as últimas 60 no gráfico. A opção de exportar CSV inclui apenas instante, memória em KiB, contagens de processos e indicador de comparabilidade. Não inclui conteúdo da conversa, comandos nem credenciais.

## Como medir em um aparelho de 2 ou 3 GB

Ative o monitor na aba Memória com o motor ligado. Mantenha o app visível e faça uma rodada de chat, leitura, edição e consulta de log. Exporte o CSV antes de fechar o aplicativo. O intervalo é de pelo menos 10 segundos, sem coleta contínua em segundo plano. O histórico só calcula o P95 a partir de 20 amostras completas. O P95 é o valor abaixo do qual ficam pelo menos 95% das leituras válidas.

A coluna `visible_pss_kib` já inclui o motor quando medido. Não some `engine_pss_kib` de novo. Divida KiB por 1.024 para obter MiB. Filtre `comparable=true` e registre também a quantidade de linhas excluídas. O Android pode ocultar processos. Leituras ausentes não equivalem a consumo zero.

O valor de 2–3 GB se refere à memória física do aparelho. O perfil econômico define orçamentos de 4 MiB para o cache de imagens, 32 KiB para a prévia de logs e até 1 MiB por lote de análise. Somar esses números não fornece o consumo do aplicativo. O conjunto ainda precisa de medição física, incluindo motor, interface e processos auxiliares.

## Reprodução

Use Linux x86_64, JDK 17, Python 3.11+ e um SDK autorizado com plataforma 37.1 e Build Tools 36.0.0. Defina `ANDROID_HOME`. A pasta extraída contém as bibliotecas nativas. A compilação exige acesso às dependências do Gradle. O comando na raiz é `bash standalone/scripts/build-lab.sh`. A opção `--rebuild-runtime` reconstrói também o motor, usando as referências fixadas pelo projeto. O script gera uma chave de teste se a pasta `.local` não contiver uma. Essa chave fica de fora do ZIP. Um APK criado com outra chave não atualiza diretamente este Lab.

O relatório `VALIDACAO-LAB-091.md` é histórico e descreve a rodada anterior. O diff `alteracoes-092.patch` compara o código da 0.9.2 com a entrada 0.9.0. Os fontes do ZIP já incluem essas alterações.

## Resultados desta compilação

- **Compilação Android** — Gradle 9.8.2, JDK 17, plataforma Android 37.1 e Build Tools 36.0.0. A plataforma já estava extraída no ambiente. Foi recomposto o índice local a partir dos metadados oficiais da mesma revisão, preservando o texto da licença. Não foi necessário registrar aceite ou instalar outra plataforma. Duas execuções do daemon foram interrompidas. A compilação Kotlin completa foi retomada com um trabalhador e heap de 1.280 MiB. Esses limites pertencem ao computador de compilação.
- **Testes do motor** — 31 testes Bun, 215 asserções e duas provas isoladas de reutilização de espera com 31 asserções. Os casos cobriram até 50 mil entradas, tentativas de gravação simultânea e limites de chamadas em lote. Os 24 cenários com respostas simuladas passaram no Linux, incluindo a tentativa de gravar antes do retorno da leitura. Também passaram os quatro testes de PTY e dois testes estáticos de entrada do app.
- **Testes Kotlin isolados** — Oito testes de captura, memória, histórico e download em JVM com heap de 64 MiB. Foram exercitadas saídas de 100 MiB, com e sem arquivo temporário disponível, além de metadados de ZIP vencido ou grande demais, caminho inválido, hash divergente, redirecionamento inválido e cancelamento. As integrações Android e de rede foram substituídas para essas provas. A compilação real do aplicativo incluiu o código Android. Não se executou a suíte completa de instrumentação.
- **Modelo real** — Repeti a prova A36 em Linux com Qwen3-0.6B Q8_0, llama.cpp local e perfil econômico. O modelo tentou colocar um texto inventado no mesmo lote da leitura. O motor recusou a gravação e preservou o original. O modelo não repetiu o trabalho com o dado lido e a tarefa falhou. A proteção evitou uma mudança errada, mas não garante respostas corretas de outros modelos. Não foi usada chave de serviço externo nessa prova.
- **Limites da validação** — Sem celular ARM64 conectado, sem comprovação de abertura, sem medição do PSS do app inteiro, sem prova de acessibilidade, consumo de bateria, atualização de produção ou sessão contínua de 30 minutos. A aprovação em memória baixa depende de um teste físico. O guia de 0.9.1 registra a matriz original. Os testes de uso real que estavam pendentes continuam sem comprovação. A entrega do APK de laboratório não implica aprovação desses 36 critérios.

O arquivo `docs/ensaios-092.txt` contém o resumo sanitizado de execução. Não foram incluídas chaves de assinatura, credenciais, caches de compilação nem pesos de modelos.

### Identificação do APK entregue

A montagem otimizada com R8 terminou com sucesso, sem a opção de desativar a redução. Foram verificadas a assinatura v2 de laboratório, a integridade do ZIP, o alinhamento, 14 bibliotecas ARM64, sete hashes do runtime, uma atividade inicial e 11 provedores de conteúdo com autoridades distintas vinculadas ao pacote. O manifesto indica API mínima 33, API alvo 37, extração das bibliotecas habilitada, backup desabilitado e modo depuração desativado.

- Instalador **OpenCode-Local-0.9.2-Lab-arm64.apk** de 113.027.746 bytes, cerca de 107,8 MiB.
- SHA-256 do APK `33740e3e21f86f531eee053c21393221642f482ae2e18abd5d5fd87e12df08d6`.
- SHA-256 do certificado Lab `bff2c672adf31bad1a285d2ec09ba35a2c9d691cbc566b19740fc427849939e5`.
- Motor embarcado `libopencode.so` com SHA-256 `d1479c368cdf5c9f5f9cefbb7987f29aea50d4576a6e8b8c75449b2b643c7930`.

Para instalar, abra o APK pelo gerenciador de arquivos do Android. Se o sistema pedir permissão para instalar por essa origem, confira a procedência do arquivo e autorize somente a origem usada. O ZIP serve para abrir o código no Android Studio. A compilação de laboratório também aceita `OC_LAB_WORKERS=1` para reduzir concorrência no computador. Para máquinas de compilação com dificuldade no R8, `OC_LAB_NO_SHRINK=1` gera outra variante de teste sem redução. O arquivo entregue aqui foi otimizado.
