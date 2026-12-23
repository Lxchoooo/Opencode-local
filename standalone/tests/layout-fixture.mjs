import fs from 'node:fs'
import assert from 'node:assert/strict'
import vm from 'node:vm'
const source=fs.readFileSync('app/src/main/kotlin/ai/opencode/app/local/BrowserWorkbench.kt','utf8')
const body=source.split('"issues" -> """')[1].split('"""')[0]
const script=new vm.Script("(()=>{"+body+"})()")
function element(name,opts={}){
  return {
    localName:name,labels:opts.labels??[],value:"NUNCA REGISTRAR",
    matches:selector=>selector.split(',').some(part=>part.split(':')[0].split('[')[0]===name),
    getBoundingClientRect:()=>({width:64,height:32,left:0,right:64,...opts}),
    hasAttribute:()=>false
  }
}
function inspect(nodes){
  const doc={documentElement:{clientWidth:360,scrollWidth:600},querySelectorAll:()=>nodes}
  return script.runInNewContext({document:doc,getComputedStyle:()=>({display:"block",visibility:"visible"})})
}
const nodes=[element('input',{labels:['nome']}),element('textarea'),element('img'),element('button',{height:15}),element('div',{right:600})]
const result=inspect(nodes)
assert.equal(result.alerts.length,4)
assert.equal(new Set(result.alerts.map(a=>a.reason)).size,4)
assert(!JSON.stringify(result).includes('NUNCA REGISTRAR'))
assert.equal(nodes[0].value,"NUNCA REGISTRAR")
assert.equal(inspect([nodes[0]]).alerts.length,0)
const big=inspect(Array(1600).fill(nodes[0]))
assert(big.partial && big.checked===1500)
assert.equal(inspect(Array(80).fill(nodes[1])).alerts.length,40)
console.log('DevTools · DOM simulado, 4 tipos de alerta, valores privados, limites de nós e de alertas OK')
