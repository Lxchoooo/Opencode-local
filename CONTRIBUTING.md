# Como contribuir

Abra uma branch curta a partir de main, como `fix/busca` ou `feature/editor`. Informe no pull request o problema, a mudança e os testes executados. Inclua uma captura sem dados pessoais se mudar a interface.

Rode `bash standalone/scripts/test140.sh` com Node 24, Java 21, Bun e Python 3.11+ (ou rode `test130.sh` se Bun não estiver disponível). Para mudanças Android, siga o [guia de compilação](docs/BUILD.md), inclusive os testes Kotlin e o fluxo `production140.yml`. Registre o que ainda exige aparelho físico.

Use dados fictícios nos testes. Mantenha chaves, tokens, APKs e diretórios de compilação fora do Git. Confira [segurança](SECURITY.md) antes de abrir uma issue.
