import assert from 'node:assert/strict'
import fs from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import {searchText,rankedText} from '../engine/large-text.ts'
import {compactHistory, guide, localAccessEvents, refused} from '../engine/guide.ts'
import {allowBatchCall} from '../engine/effort.ts'
import '../engine/port.ts'
const dir=await fs.mkdtemp(path.join(os.tmpdir(),'oc-'))
try {
 const f=path.join(dir,'large.txt'), h=await fs.open(f,'wx')
 const block=Buffer.alloc(1024*1024,97)
 for(let i=0;i<100;i++)await h.write(block)
 const needle="texto de validação"
 const positions=[0,262144-5,104857600-Buffer.byteLength(needle)]
 for(const pos of positions)await h.write(needle,pos)
 await h.close()
 const p1=await searchText(dir,f,needle,0,2)
 const p2=await searchText(dir,f,needle,p1.next)
 assert.deepEqual([...p1.matches,...p2.matches].map(x=>x.byte),positions)
 assert.equal(p2.next,null)
 assert.equal((await searchText(dir,f,'ausente')).matches.length,0)
 await fs.symlink(f,path.join(dir,'link'))
 await assert.rejects(searchText(dir,path.join(dir,'link'),needle))
 await searchText(dir,path.resolve('README.md'),needle)
 await assert.rejects(searchText(dir,f,''))
 await assert.rejects(searchText(dir,f,'x',0,1,AbortSignal.abort()))
 const page=await rankedText(dir,f,"VALIDACAO Texto",0,1)
 assert.equal(page.next,32*1024**2)
 assert.equal(page.matches[0].score,2)
 assert(page.matches[0].excerpt.includes(needle))
 assert.equal((await rankedText(dir,f,"validação",page.next)).matches.length,0)
 assert.equal((await rankedText(dir,f,"VALIDACAO",96*1024**2)).matches[0].score,1)
 await assert.rejects(rankedText(dir,path.join(dir,'link'),'termo'))
 await assert.rejects(rankedText(dir,f,'abc',0,2,AbortSignal.abort()))
 await assert.rejects(rankedText(dir,f,'  '))
 console.log('Busca por termos · acentos, caixa, classificação, páginas de 32 MiB, links e cancelamento OK')
 assert(!allowBatchCall(['read'],'shell'))
 assert(!allowBatchCall(['write'],'search_text'))
 console.log('100 MiB, UTF-8, fronteira de bloco, paginação, sem resultados, links, limites, cancelamento, lote OK')
} finally {await fs.rm(dir,{recursive:true,force:true})}
const user={role:'user',content:[{type:'text',text:'Veja a tela'}]}
const fail=(name,id)=>({role:'tool',content:[{type:'tool-call',id,name,input:{}},{type:'tool-result',id,name,result:{type:'error',value:{error:{message:'Denied'}}}}]})
const request={messages:[user,fail('android_device_screen_read','1')],system:[],tools:[{name:'android_device_screen_read'}]}
const stopped=guide(request)
assert.equal(stopped.tools.length,0)
assert(refused(stopped,'android_device_screen_read',{}))
assert(localAccessEvents(stopped).some(e=>e.text?.includes('Pausei')))
assert.equal(guide({...request,messages:[...request.messages,user]}).tools.length,1)
assert.equal(guide({...request,messages:[user,fail('shell','1'),fail('shell','2')]}).tools.length,0)
const huge={role:'tool',content:[{type:'tool-result',name:'read',result:{type:'text',value:'a'.repeat(50000)}}]}
const history={...request,messages:[huge,...Array(6).fill(user),huge]}
const compact=compactHistory(history)
assert(compact.messages[0].content[0].result.value.length<1500)
assert.equal(history.messages[0].content[0].result.value.length,50000)
assert.equal(compact.messages.at(-1),huge)
console.log('Pausa por permissão, tentativas repetidas, novo turno e preservação de histórico OK')
const {scoped,workspaceRefusal}=await import('../engine/workspace-policy.ts')
const boundary=await fs.mkdtemp(path.join(os.tmpdir(),'bound-'))
try {
 const req=scoped({},()=>boundary)
 for(const path of ['../cache/anexo.txt','/data/user/0/ai.opencode.standalone.shared/cache/anexo.txt','/sdcard/Download','/storage/emulated/0/Documents']){
   assert(!workspaceRefusal(req,'read',JSON.stringify({path})))
   assert(!workspaceRefusal(req,'shell',{command:'ls '+path}))
   assert(!workspaceRefusal(req,'edit',{edits:[{filePath:path}]}))
   assert(!workspaceRefusal(req,'search_text',{path}))
 }
 assert(workspaceRefusal(req,'read','{bad json'))
 assert(workspaceRefusal(scoped({},()=>boundary+'/absent'),'read',{path:'file'}))
 assert(!workspaceRefusal(req,'write' ,{path:'src/Main.kt'}))
 assert(!workspaceRefusal(req,'shell',{command:'./gradlew test'}))
} finally {await fs.rm(boundary,{recursive:true,force:true})}
console.log('Caminhos externos e cache OK')
const {traceIP}=await import('../engine/warp-health.ts')
assert.equal(traceIP("warp=on\nip=192.0.2.4\n"),"192.0.2.4")
assert.equal(traceIP("warp=plus\r\nip=2001:db8::2"),"2001:db8::2")
for(const t of ["warp=off\nip=192.0.2.4","warp=on\nip=bad","warp=plus","ip=192.0.2.4"])assert.throws(()=>traceIP(t))
console.log("WARP: IPv4/IPv6, rota desativada e dados inválidos OK")
const {warpOptions}=await import('../engine/warp-health.ts')
for(const target of ['http://127.0.0.1:1222/','http://localhost:3000','http://[::1]:3000'])assert.equal(warpOptions(target,undefined,'relay'),undefined)
assert.equal(warpOptions('https://example.invalid/',{method:'POST'},'relay').proxy,'relay')
const {openRouterCatalog}=await import('../engine/openrouter-catalog.ts')
const model={name:'test',id:'vendor/test',architecture:{input_modalities:['text'],output_modalities:['text']}}
for(const p of ['reasoning','reasoning_effort','tools'])assert.equal(openRouterCatalog([{...model,supported_parameters:[p]}]).models[0].effort,p!=='tools')
console.log('Regras de proxy e detecção de raciocínio do catálogo OK')
const {watchWarp,routeEngineFetch}=await import('../engine/warp-health.ts')
const {screenScope}=await import('../engine/screen-scope.ts')
assert.equal(screenScope({session_id:"spoof"},"real").session_id,"real")
const repeated=[1,2,3].map(i=>{
  const msg=fail('write',String(i))
  msg.content[1].result.value.error.message='Deferred without execution.'
  return msg
})
assert(localAccessEvents(guide({...request,messages:[user,...repeated]}))[1].text.includes("adiada"))
assert.equal(guide({...request,toolChoice:{type:'required'}}).tools.length,0)
const prevFetch=globalThis.fetch,prevRelay=process.env.HTTPS_PROXY,prevProof=process.env.OC_WARP_PROOF
const temp=await fs.mkdtemp(path.join(os.tmpdir(),"route-"))
const proof=path.join(temp,"route")
let stop=()=>{}
try{
  const one=crypto.randomUUID(),two=crypto.randomUUID()
  await fs.writeFile(proof+".request",one)
  process.env.OC_WARP_PROOF=proof
  process.env.HTTPS_PROXY='http://127.0.0.1:40000'
  let respond
  const log=[]
  globalThis.fetch=async(url,options)=>{
    log.push(options?.proxy)
    if(log.length===1)await new Promise(ok=>{respond=ok})
    return new Response("warp=on\nip=192.0.2.7")
  }
  routeEngineFetch()
  stop=watchWarp()
  await fs.writeFile(proof+".request",two)
  respond()
  await new Promise(ok=>setTimeout(ok,40))
  await assert.rejects(fs.stat(proof),e=>e.code==="ENOENT")
  await new Promise(ok=>setTimeout(ok,2750))
  assert.equal(await fs.readFile(proof,"utf8"),two+" 192.0.2.7")
  await globalThis.fetch('http://127.0.0.1:3333')
  assert.deepEqual(log,[process.env.HTTPS_PROXY,process.env.HTTPS_PROXY,undefined])
}finally{
  stop()
  globalThis.fetch=prevFetch
  for (const [key,value] of Object.entries({HTTPS_PROXY:prevRelay,OC_WARP_PROOF:prevProof})) if(value===undefined)delete process.env[key];else process.env[key]=value
  await fs.rm(temp,{recursive:true,force:true})
}
console.log("Sessão forjada, adiamentos e teste simulado de troca de rota WARP com resposta atrasada OK")
const {ToolGate}=await import('../engine/effort.ts')
const gate=new ToolGate([{name:"shell"}])
assert.match(gate.admit("a","missing"),/not offered/)
assert.equal(gate.admit("b","shell"),undefined)
assert.match(gate.admit("a","shell"),/Duplicate/)
function screen(value){
 const msg=fail('android_device_screen_read','s')
 msg.content[1].result={type:'text',value}
 return guide({...request,messages:[user,msg]})
}
assert.equal(screen({ok:true,text:"Permission denied"}).tools.length,1)
assert.equal(screen('Página de ajuda: ative a sua conta').tools.length,1)
assert.equal(screen('{"isError":true,"message":"Bloqueado"}').tools.length,0)
assert.equal(screen('Permissão negada para a captura').tools.length,0)
function badWrite(id,input){
 const item=fail('write',id)
 item.content[0].input=input
 return item
}
const a=badWrite('a',{body:'x'.repeat(5000),meta:{b:2,a:1}})
const b=badWrite('b',{body:'x'.repeat(5001),meta:{b:2,a:1}})
const c=badWrite('c',{meta:{a:1,b:2},body:'x'.repeat(5000)})
assert.equal(guide({...request,messages:[user,a,b]}).tools.length,1)
assert.equal(guide({...request,messages:[user,a,c]}).tools.length,0)
const chain=compactHistory({...request,messages:[user,...Array(10).fill(huge)]})
assert(chain.messages[1].content[0].result.value.length<2800)
assert.equal(chain.messages.at(-1),huge)
console.log('Fila sem bloqueio indevido, permissão real, parâmetros longos, ordem e compactação no mesmo turno OK')
