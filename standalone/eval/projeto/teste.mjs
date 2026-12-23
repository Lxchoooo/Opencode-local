import {saldo} from "./saldo.mjs"
const compra = {id:"X",tipo:"credito",centavos:175}
const devolucao = {id:"Y",tipo:"estorno",centavos:25}
if (saldo([compra,compra,devolucao]) !== 150) throw Error("O saldo após a duplicata e o estorno deve ser 150")
if (saldo([]) !== 0) throw Error("Lista vazia")
console.log("2/2 exemplos públicos")
