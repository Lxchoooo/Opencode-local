# Ferramentas locais da Beta 4

O fluxo beta3.yml preserva os dois identificadores de pacote e a assinatura da Beta 3. Para montar o conteúdo antes do Gradle no Linux com Python 3.11+, dpkg-deb, curl e ANDROID_NDK_HOME, execute `python3 standalone/toolbox/pack.py arm64-v8a app/src/main`. Os binários gerados não entram no Git. O cache em TOOL_CACHE pode ser reutilizado. Se o espelho remover um pacote, restaure o .deb correspondente pelo hash ou atualize e teste as duas listas.

Os pacotes vêm do [Termux](https://packages.termux.dev/apt/termux-main/). Os arquivos .lock registram caminhos, versões e hashes SHA-256. Consulte as [receitas de compilação e referências aos projetos de origem](https://github.com/termux/termux-packages/tree/master/packages). Avisos de licença disponíveis nos pacotes acompanham os arquivos em share/doc e no diretório legal do JDK. A instalação do Termux no celular é dispensável.

O Android instala os executáveis a partir do APK. Na primeira abertura, o serviço extrai e verifica as bibliotecas em armazenamento privado, em segundo plano. Reserve cerca de 400 MB livres além da instalação do app. A tela Ferramentas locais mostra o estado e permite tentar novamente. O ambiente do terminal local inclui os comandos no PATH. As sessões externas de Shizuku e root usam seu próprio ambiente.

O teste tools-test.yml executa os comandos como aplicativo comum em Android 10 x86_64. O teste startup.yml usa o lançador sem o motor ARM64 no Android 10, 11 e 12. Nenhum desses testes substitui a validação da distribuição em hardware ARM64.
