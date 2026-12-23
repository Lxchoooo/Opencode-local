# Motor local da versão 1.3.0

A pasta de bibliotecas do app inclui o executável ARM64 completo. Para compilar o APK com esse motor pronto, basta usar `standalone/scripts/build-local.sh` na raiz do projeto com o Gradle já instalado.

## Origem

O arquivo `base-2.5.1.zip` contém o JavaScript distribuído, dois workers e os recursos embutidos no motor da versão 0.9.8 fornecida com o projeto. O SHA-256 do executável de origem é `844e5646bd43b0d4f1a858fe91b85e13fdf8768034b44bc8604a31a4e4cdc5c7`. A base distribuída já incorpora dependências e adaptações anteriores. O código TypeScript original de todas as dependências externas não está incluído.

O script `relink.py` confere o SHA-256 desse ZIP, exige que os pontos de integração ocorram na quantidade prevista e conecta os adaptadores de escopo de chat, projetos, busca, WARP e controle de ferramentas. O script também integra a opção de esforço no catálogo OpenRouter. O Bun recompila o JavaScript com os recursos e o executável Bionic. Seis bibliotecas auxiliares ARM64 vieram da versão anterior. O oitavo componente é o [Codex](../../docs/CODEX-130.md). O manifesto em `app/src/main/assets/standalone/runtime-arm64-v8a.properties` registra os oito hashes.

## Reconstrução opcional do motor

Em Linux x86-64, extraia o arquivo `package/bin/bun` de cada pacote npm abaixo e salve os dois executáveis com os nomes indicados na mesma pasta. Marque os arquivos como executáveis. O script valida ambos antes de usá-los.

| Pacote npm | Nome local |
| --- | --- |
| @oven/bun-linux-x64@1.4.4 | bun-x64 |
| @oven/bun-linux-aarch64-android@1.4.4 | bun-arm |

Na raiz do projeto, execute o comando com o caminho da pasta dos executáveis.

```bash
bash standalone/local-engine/rebuild.sh /caminho/dos/binarios
```

O script substitui o motor local e atualiza o manifesto. Para conferir uma segunda compilação sem substituir o motor incluído, defina `OC_ENGINE_OUTPUT` como o caminho absoluto de um arquivo de saída em uma pasta separada. Compare os dois com `sha256sum`.

Para testar o motor em Linux, use uma pasta temporária com os binários em `downloads110/`. Execute `python3 /caminho/do/projeto/standalone/local-engine/relink.py` nessa pasta. Copie `build.ts` deste diretório para `engine110/`, entre em `engine110/` e rode o exemplo abaixo.

```bash
../downloads110/bun-x64 build.ts --host
mkdir -p host
ln -sf ../oc-host host/libopencode.so
gcc -shared -fPIC -O2 "$PROJECT/standalone/native/pty.c" -o host/libocpty.so -lutil
python3 "$PROJECT/standalone/tests/host-tools.py" --native-dir "$PWD/host" project_managed
```

Defina `PROJECT` com o caminho absoluto da raiz do projeto. O teste usa um servidor de modelo simulado na interface de loopback.
