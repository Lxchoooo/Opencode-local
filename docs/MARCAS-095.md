# Marcas no seletor da edição 0.9.5

O seletor usa as marcas da família ou da organização que publica o modelo. Cada arquivo fica em `feature/composer/src/main/res/drawable-nodpi`. O carregamento dos ícones independe de acesso à rede. A identificação visual não altera o provedor, as credenciais ou a rota de execução.

## Fontes

- O símbolo colorido de SubQ Savant vem do [ícone do site da SubQ](https://subq.ai/favicon.svg), convertido para PNG de 96 pixels.
- O símbolo do Flint é o [ícone da Recursive](https://framerusercontent.com/images/bYF8NqVlBBdIoQc0PwLZFokYcmc.png) usado em [recursive.com](https://recursive.com/). Tem 99 pixels.
- Os demais arquivos foram empacotados em 96 pixels a partir da variante clara de [@lobehub/icons-static-png 2.13.0](https://registry.npmjs.org/@lobehub/icons-static-png/-/icons-static-png-2.13.0.tgz). A [licença MIT](../core/src/main/assets/licenses/lobehub-icons.txt) acompanha o aplicativo. As marcas pertencem aos respectivos titulares.
- Para modelos publicados com identidade oculta, como Big Pickle e Iceman, o ícone identifica o OpenCode. A família Muse usa a marca da Meta, Hy4 usa Hunyuan e Nemotron usa NVIDIA. Para modelos desconhecidos, a interface procura a marca do provedor ou mostra a inicial.

## Origem dos arquivos do LobeHub

| Recurso do Android | Arquivo de origem |
| --- | --- |
| model_deepseek.png | deepseek-color.png |
| model_ember.png | meta-color.png |
| model_hy4.png | hunyuan-color.png |
| model_mimo.png | xiaomimimo.png |
| model_nemotron.png | nvidia-color.png |
| model_openai.png | openai.png |
| model_claude.png | claude-color.png |
| model_gemini.png | gemini-color.png |
| model_qwen.png | qwen-color.png |
| model_glm.png | zai.png |
| model_zen.png | opencode.png |
| model_grok.png | grok.png |
| model_kimi.png | kimi-color.png |
| model_minimax.png | minimax-color.png |
| model_mistral.png | mistral-color.png |
| model_aws.png | aws-color.png |
| model_cohere.png | cohere-color.png |
| model_codex.png | codex-color.png |
| model_bytedance.png | bytedance-color.png |
| model_perplexity.png | perplexity-color.png |
| model_gemma.png | gemma-color.png |
| model_ollama.png | ollama.png |
| model_openrouter.png | openrouter-color.png |
| model_stepfun.png | stepfun-color.png |

## Catálogo

O snapshot de 20/12/2026 em `standalone/engine/models.json.gz` mantém os demais provedores do pacote anterior e atualiza a entrada `opencode` a partir do [catálogo de modelos](https://models.opencode.ai/experimental/v2.0/api.json?type=chat,decision,image,video,realtime,embedding,transcription&include=openai-codex,openai-chatgpt). A consulta de conferência usou a [lista pública do Zen](https://opencode.ai/zen/v1/models). Só entraram na verificação gratuita modelos de chat com preço de entrada e saída de texto igual a zero. No aplicativo, o filtro também exige que todos os níveis de preço informados, inclusive de cache quando presentes, sejam zero. Um catálogo pode mudar durante a vida útil do APK. Preço zero não garante cota, acesso regional ou disponibilidade.
