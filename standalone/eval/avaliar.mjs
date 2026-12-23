// Execute in an isolated copy after reviewing the candidate. No API calls.
import {saldo} from "./projeto/saldo.mjs"
const c=(id,centavos=10,tipo="credito")=>Object.freeze({id,centavos,tipo})
const d=(id,valor)=>c(id,valor,"estorno")
const MAX=Number.MAX_SAFE_INTEGER
const tests=[
  ["entrada",null,0],
  ["duplicidade",[c("x"),c("x",40)],10],
  ["espaços e caixa",[c(" x "),c("x"),c("X")],20],
  ["evento inválido",[null,false,{},c("  "),c(0),c("x",0),c("x")],10],
  ["tipo",[c("x",100,"CREDITO"),c("x",50,"pix"),c("x")],10],
  ["valor",[c("x","1"),c("y",0.1),c("z",-10),c("X",NaN),c("d",Infinity),c("ok")],10],
  ["saldo insuficiente",[d("a",5),c("b"),d("a",5)],5],
  ["estorno total",[c("s"),d("r",10),c("r",50)],0],
  ["limite",[c("m",MAX),c("n",1),d("e",12),c("n",2)],MAX-10],
  ["IDs especiais",[c("__proto__"),c("constructor")],20],
  ["sequência",[c("x",100),d("y",25),c("x",99),d("z",80),d("z",70)],5],
  ["independência",[c("x",2)],2],
]
let ok=0
for(const [name,list,expected] of tests){
  let pass=false
  try {pass=saldo(Object.freeze(list))===expected}catch{}
  if(pass)ok++
  console.log(pass?"OK":"FALHA",name)
}
console.log(ok+"/"+tests.length)
if(ok!==tests.length)process.exitCode=1
