# Ferramentas locais da Beta 4

O fluxo beta3.yml preserva os dois identificadores de pacote e a assinatura da Beta 3. Para montar o conteúdo antes do Gradle no Linux com Python 3.11+, dpkg-deb, curl e ANDROID_NDK_HOME, execute `python3 standalone/toolbox/pack.py arm64-v8a app/src/main`. Os binários gerados não entram no Git. O cache em TOOL_CACHE pode ser reutilizado. Se o espelho remover um pacote, restaure o .deb correspondente pelo hash ou atualize e teste as duas listas.

Os pacotes vêm do [Termux](https://packages.termux.dev/apt/termux-main/). Os arquivos .lock registram caminhos, versões e hashes SHA-256. Consulte as [receitas de compilação e referências aos projetos de origem](https://github.com/termux/termux-packages/tree/master/packages). Avisos de licença disponíveis nos pacotes acompanham os arquivos em share/doc e no diretório legal do JDK. A instalação do Termux no celular é dispensável.

O Android instala os executáveis a partir do APK. Na primeira abertura, o serviço extrai e verifica as bibliotecas em armazenamento privado, em segundo plano. Reserve cerca de 400 MB livres além da instalação do app. A tela Ferramentas locais mostra o estado e permite tentar novamente. O ambiente do terminal local inclui os comandos no PATH. As sessões externas de Shizuku e root usam seu próprio ambiente.

O teste tools-test.yml executa os comandos como aplicativo comum em Android 10 x86_64. O teste startup.yml usa o lançador sem o motor ARM64 no Android 10, 11 e 12. Nenhum desses testes substitui a validação da distribuição em hardware ARM64.

## Beta 5 · Linux sob demanda

Bash, jq, sqlite3 e zip rodam diretamente no Android. Use `linux` para abrir o Alpine interativo, `linux -c 'pwd && ls'` para scripts e `linux apk add --no-cache tree` para instalar um pacote. O comando `linux apk del tree` remove o pacote. Alguns nomes como tree também existem no BusyBox. Verifique a instalação pelo banco de pacotes com `linux apk info -e tree`.

A imagem [Alpine minirootfs 3.22.2](https://dl-cdn.alpinelinux.org/alpine/v3.22/releases/) é validada pelo SHA-256 durante a montagem. O pacote adicional linux.zip tem hash próprio para reutilizar a instalação da Beta 4. A primeira chamada expande a imagem uma única vez, com trava, pasta temporária e troca atômica. Se faltar o shell, o inicializador guarda a instalação incompleta em alpine-backup-* antes de criar outra. Mantenha os projetos fora do sistema de arquivos da distribuição.

O PRoot só roda durante o comando ou a sessão Linux. /work aponta para a pasta real de onde o comando foi chamado. A instalação e /root são persistentes e comuns a todas as conversas do app. O usuário root é simulado e só possui os acessos do aplicativo Android. O PRoot não isola código não confiável. Instale pacotes apenas de fontes confiáveis. A distribuição usa musl e o gerenciador apk do Alpine. Binários Linux que exijam glibc ou recursos específicos do kernel podem ser incompatíveis.

O DNS acompanha a rede consultada na preparação das ferramentas e ao abrir um terminal. Com DNS privado, o app evita copiar os servidores de DNS em texto claro. Prefira `linux apk add --no-cache nome` no shell local para resolver o endereço oficial diretamente pelo Android. Outros destinos no Alpine podem depender das configurações de rede. Pacotes adicionais precisam de rede ou arquivo local assinado. Não há serviço Linux ocioso nem solicitação de Shizuku ou root.

O fluxo tools-test.yml usa APKs de teste x86_64 sem depuração nos níveis de API 29 e 35. Exercita a primeira abertura, a persistência, o acesso ao projeto, o apk do Alpine e os comandos nativos. Os APKs assinados de distribuição usam ARM64.

## Beta 6 · Alpine com root real

Em **Configurações locais → Shizuku e root**, solicite o root no gerenciador, confirme o UID e habilite o root no chat. **Testar Linux com root** verifica o UID, a versão do Alpine, a leitura de /proc/stat e a disponibilidade do htop. O primeiro uso cria um novo ambiente para o app e configura htop offline. O terminal Linux comum continua usando PRoot sem privilégios.

A IA usa o canal autenticado root_shell com o prefixo `linux-root ` no começo do comando. Exemplo de diagnóstico para essa ferramenta — `linux-root id -u && head -1 /proc/stat`. O prefixo existe apenas na ferramenta do chat. Cada chamada executa um comando independente em /work. Arquivos e pacotes persistem. Variáveis e mudanças de diretório não passam para o próximo comando. Não há terminal interativo no canal privilegiado. O app verifica o UID do shell externo antes de iniciar o executável. O executável confere os dois UIDs, cria um espaço privado para montagens, expõe /proc para leitura e abre o chroot. Se o gerenciador ou a política do aparelho bloquear essas operações, o comando falha sem tentar outro método.

O Alpine com root usa uma imagem própria do APK e fica em /data/local/oc-alpine-<identificador da instalação>. Ele não compartilha os executáveis, pacotes ou a pasta /work do PRoot. Limpar os dados ou desinstalar o app pode deixar esse diretório no aparelho. O aplicativo não remove dados de uma instalação anterior. O arquivo /etc/hosts do chroot é gerenciado para consultar o servidor oficial de pacotes. Outros domínios dependem do DNS e da configuração do ambiente.

O chroot não é uma barreira de segurança. Só use root em tarefas e projetos confiáveis. Desligar o root no chat bloqueia novos comandos privilegiados pelo canal do app. Revogue também a autorização no gerenciador de root para retirar o acesso do UID do aplicativo. Não há garantia de que processos iniciados anteriormente parem imediatamente.
