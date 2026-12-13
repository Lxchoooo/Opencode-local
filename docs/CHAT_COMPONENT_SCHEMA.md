# Cartões declarativos v1

Um bloco de código Markdown com linguagem opencode-ui pode carregar um objeto JSON completo. Exemplo para calcular segundos de transferência ideais com megabytes decimais e megabits por segundo.

```opencode-ui
{"schemaVersion":1,"componentId":"tempo","type":"calculator","title":"Tempo de transferência","fallbackText":"1.000 MB a 20 Mbps levam 400 s sem overhead.","unit":"s","operation":"transferSeconds","fields":[{"id":"mb","type":"select","label":"MB","options":["500","1000","2000"],"default":"1000"},{"id":"mbps","type":"slider","label":"Mbps","min":5,"max":100,"step":5,"default":20}]}
```

Os tipos aceitos são form, quiz, calculator, chart, comparison, suggestions, organizer, diagram, preview e notification. Um diagrama representa uma sequência, com detail opcional por etapa. O quiz requer answer em cada campo. As operações locais são sum, product, ratio e transferSeconds. O divisor zero produz um traço. Não há avaliação de código. As prévias são inertes. O painel Cartões permite validar uma definição colada, fixar, copiar e inserir valores como rascunho. A versão 1 aceita apenas ações declaradas submitValues e não envia dados automaticamente.

Cada bloco aceita até 64 KiB, profundidade 8, limite estrutural conservador de 150 e de 1 a 12 campos com IDs únicos. Cada campo é select, slider, toggle ou text. Texto livre de até 160 caracteres fica restrito a form, notification e preview. Valores numéricos de gráficos e cálculos são inteiros de 0 a 100000. Há até 101 opções por campo. Sugestões permitem no máximo três campos. Versão desconhecida, campos não previstos e JSON incompleto permanecem como texto sem execução.

A identidade local é derivada de servidor, diretório, sessão, mensagem, posição do bloco e definição. O sharedGroup só compartilha campos compatíveis após adesão em cada cartão da mesma sessão e projeto. O limite de estado é de 200 entradas com até 24 chaves e 2048 caracteres de valores por entrada. Até 24 definições podem ser fixadas por instalação. O formato inicial não migra definições de versões futuras.

Para campos text em form, minLength e maxLength são opcionais, com 0 ≤ minLength ≤ maxLength ≤ 160 e máximo positivo. O mínimo ignora espaços externos. Valores incompletos podem ser corrigidos antes da inserção no rascunho.

O gráfico exibe também uma tabela de participações no total. O comparador usa o primeiro campo como referência e mostra a variação relativa para grandezas não negativas com unidade comum informada e referência positiva. Para comparar nomes e versões omita unit. O destaque indica mudança, sem declarar vencedor.

Para um diagrama ramificado, use next com IDs de campos posteriores. Cada ligação aponta para um destino existente, sem ciclos e sem repetições por nó.

```opencode-ui
{"schemaVersion":1,"componentId":"paths","type":"diagram","title":"Rotas","fallbackText":"O editor acessa o projeto e a biblioteca.","fields":[{"id":"home","label":"Editor","type":"select","options":["Local"],"next":["files","library"]},{"id":"files","label":"Projeto","type":"select","options":["Arquivos"]},{"id":"library","label":"Biblioteca","type":"select","options":["Referências"]}]}
```

Em preview e notification, captions aceita até três textos visuais de até 32 caracteres. As legendas são inertes e não invocam uma ferramenta. A prévia de interface usa a primeira legenda ou o valor do primeiro campo para o botão. Em organizer, o usuário pode arrastar ou usar as setas e agrupar por prioridade de 0 a 3. Os metadados de apresentação não entram no JSON de valores inserido no rascunho.
