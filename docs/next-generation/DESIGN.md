# Direções visuais

![Proposta de interface: Grafite à esquerda e Papel à direita](direcoes-visuais.webp)

Mockup conceitual gerado, não captura nem interface entregue. **Grafite** é a referência escura para sessões longas: agrupar atividades em linhas que o leitor consegue escanear sem abrir cartões. **Papel** é a referência clara: contraste sem branco contínuo e a mesma hierarquia. Preservar suporte ao modo do sistema e não forçar uma paleta nova na atualização.

- Base Grafite: superfície `#111317`, destaque `#54D3BB`; base Papel: `#F7F5F0`, destaque `#08796D`. Valores são direção visual, não substituem verificação de estados de contraste.
- Estados têm ícone e rótulo além de cor. Progresso percentual somente para tarefas com denominador observável. O mockup usa exemplos ilustrativos; nunca renderizar os rótulos, caminhos e números como dados do aplicativo.
- Os detalhes completos ficam sob uma expansão; visão compacta conserva tempo e resultado. O compositor, botão de parar, TalkBack e áreas de toque continuam nativos.
- Validar antes de adotar: 360 dp, escala de fonte de até 200%, teclado aberto, foco do TalkBack, redução de movimento; medir frames e memória no Moto G34.
- Símbolos de marca do mockup são conceituais e não são fontes para a identidade dos modelos. Usar recursos licenciados e as marcas/fallbacks do seletor.

**Geração**: ferramenta nativa de imagem, board comparativo com duas telas Android de chat e timeline em português, Grafite e Papel, composição ortográfica, sem blur nem gradientes, acento teal e elementos nativos acessíveis. WebP apenas em documentação, sem custo no APK.
