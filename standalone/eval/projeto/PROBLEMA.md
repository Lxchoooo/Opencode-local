# Conciliação de cobranças

Corrija apenas `saldo.mjs`. Execute `node teste.mjs` antes e depois, se houver Node disponível, e informe quais testes conseguiu executar. Não altere os testes. Não use pacotes externos nem rede.

A função saldo recebe uma lista de eventos de um único pedido, na ordem recebida. Retorne um número inteiro de centavos. O tipo credito soma e estorno subtrai. Os tipos diferenciam maiúsculas de minúsculas.

- Um evento válido contém um id em string não vazia após trim, um tipo conhecido e centavos positivos em número inteiro seguro. O identificador não distingue espaços nas pontas, mas distingue maiúsculas.
- Só o primeiro evento válido de cada id é contabilizado. Ignore eventos inválidos, inclusive null. Eles não reservam o id.
- Um estorno maior que o saldo disponível é inválido. Um estorno igual ao saldo é permitido.
- Ignore uma operação que deixe o saldo fora dos inteiros seguros. A função não deve alterar os eventos e deve poder ser chamada várias vezes sem compartilhar estado. Retorne zero para entrada que não seja lista.
