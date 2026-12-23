# Publicar uma versão

1. Confirme o pacote, a versão visível, o código interno, a arquitetura e o certificado de assinatura. Teste uma instalação nova e uma atualização com dados descartáveis. Registre as verificações pendentes.
2. Execute os [testes e a compilação](BUILD.md). Mantenha as chaves privadas fora dos arquivos distribuídos. Compare as bibliotecas com o manifesto.
3. Atualize README, CHANGELOG e os links da versão. Gere o SHA256SUMS com os nomes finais do APK e do ZIP. Crie a tag no commit revisado da main.
4. Em GitHub Releases, anexe APK, ZIP com bibliotecas e SHA256SUMS. Separe Lab de produção. Confira os nomes, tamanhos e hashes publicados. Preserve tags anteriores.
5. Confira a instalação no Android e documente limitações. O ZIP automático da tag omite as bibliotecas nativas.
