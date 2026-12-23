# OpenCode para Android

A versão 1.2.0 usa o [roteiro local](../README.md) e os [arquivos do motor](local-engine/README.md). O material abaixo descreve uma versão anterior.

## Registro histórico da 0.6

Versão 0.6: interface nativa Compose, motor oficial 2.5.1 ARM64/Bionic, WARP nativo, agentes Markdown, configurações reais, navegador System WebView controlado pelo MCP e APKLint com consentimento e streaming. Sem Termux, rootfs ou Chromium adicional.

Leia `docs/VERSAO_0_6.md`, `docs/TESTES_0_6.md`, `docs/BUILD.md` e `docs/IMPLEMENTACAO.md`. O APK foi compilado e testado em Android emulado; a validação física ARM64 e a medição comparativa de RAM no aparelho continuam identificadas como pendentes.

As fontes e os scripts fixam os commits registrados; ferramentas de aquisição/build são para o desenvolvedor e não são necessárias no aparelho.
