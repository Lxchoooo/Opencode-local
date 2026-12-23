# Publicar uma versão

## Antes de assinar

1. Confirme na branch `main` o `versionName`, o `versionCode` e os identificadores: produção 13+ usa `ai.opencode.standalone.shared`; compatibilidade Android 10 a 12 usa `ai.opencode.standalone.compat10`. A versão atual é 1.4.0, código 104.
2. Rode os testes independentes com `bash standalone/scripts/test140.sh` e os testes Kotlin indicados em [BUILD.md](BUILD.md). Registre o que realmente rodou e o que depende de aparelho físico em [PENDENCIAS.md](../PENDENCIAS.md).
3. Atualize README, README.en, GUIA, CHANGELOG, links de download e as notas em `docs/releases/<versão>.md`. Nunca grave chaves privadas, keystores, senhas ou APKs no Git.

## Assinatura de produção

O fluxo `.github/workflows/production140.yml` roda em `workflow_dispatch` na `main`, usando o environment `production-090-signing`. Ele exige as variáveis `OC_PRODUCTION_ALIAS` e `OC_PRODUCTION_CERT_SHA256` e os segredos `OC_SIGNING_KEYSTORE_BASE64`, `OC_STORE_PASSWORD` e `OC_KEY_PASSWORD` configurados no environment. O certificado esperado da chave de produção começa em `313e9a6a`; certificados antigos `0bb1419d...`, `3ceaf4d0...` e o descartável `0a7b48fd...` são recusados pelo fluxo e por `standalone/scripts/check-140.sh`.

Antes de qualquer assinatura, o fluxo restaura as oito bibliotecas ARM64 de `OpenCode-1.3.0-Pastas-source.zip` conferindo o SHA-256, compila `:app:assembleOptimized` nas duas edições e verifica pacotes, SDKs mínimos (29 e 33), ABI, atividade inicial, ausência de depuração, manifesto e runtime. Só então monta o keystore temporário a partir do segredo, confere o certificado com `keytool`, assina os dois APKs com v2 e valida cada um com `check-140.sh`. A chave temporária é removida ao final.

## Publicação

O mesmo fluxo gera `.sha256` e `SHA256SUMS`, reúne as notas, GUIA, guia Android 10, configurações locais e pendências, publica a versão `v1.4.0` com `gh release create --latest` e envia o conteúdo também como artefato temporário do Actions. Se a versão já existir, usa `gh release upload --clobber` e `gh release edit`.

Depois do fluxo, confira na página da versão:

- os dois APKs e seus `.sha256` baixados de novo;
- `SHA256SUMS` e os documentos anexados;
- pacote, versão, código, `minSdk`, ABI, atividade inicial, alinhamento e certificado v2 relatados no log;
- o aviso de atualização: 13+ 1.3.0 atualiza por cima; 10+ 1.3.0 usa chave descartável perdida e exige exportar, desinstalar e instalar limpo.

Não mova tags antigas. Registre hashes e o link da execução em `docs/BUILD-140.txt` e os testes em `docs/TESTES-140.txt` depois de conferir a execução real.
