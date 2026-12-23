# Como contribuir

Abra uma branch curta a partir de main, como `fix/busca` ou `feature/editor`. Informe no pull request o problema, a mudança e os testes executados. Inclua uma captura sem dados pessoais se mudar a interface.

Rode `bash standalone/scripts/test130.sh` com Node 24, Java 21 e Python 3.11+. Para mudanças Android, siga o [guia de compilação](docs/BUILD.md). Registre o que ainda exige aparelho físico.

Use dados fictícios nos testes. Mantenha chaves, tokens, APKs e diretórios de compilação fora do Git. Confira [segurança](SECURITY.md) antes de abrir uma issue.
