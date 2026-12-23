import {test,expect,afterAll} from "bun:test"
import {Evidence,packContext,batchOK,brokenEnvelope,addUsage} from "../engine/strategy"
import {codexStep,stopCodex} from "../engine/codex"
import fs from "node:fs"
import path from "node:path"
import os from "node:os"

const dir=fs.mkdtempSync(path.join(os.tmpdir(),"oc-strategy-"))
const prev=process.env.TMPDIR
process.env.TMPDIR=dir
afterAll(()=>{if(prev)process.env.TMPDIR=prev;else delete process.env.TMPDIR;fs.rmSync(dir,{recursive:true,force:true})})
const cli=process.env.OC_CODEX_BIN?test:test.skip
const prompt={role:"user",content:[{type:"text",text:"Corrija o componente checkout"}]}
const base={system:[{type:"text",text:"fixture only"}],messages:[prompt],model:{id:"deepseek-fixture",limits:{context:8192}},
  tools:["read","write","edit","grep","shell"].map(name=>({name}))}
const tc=(name:string,input:any)=>({type:"tool-call",id:"fixture"+name+JSON.stringify(input),name,input})
const r1=tc("read",{path:"checkout.ts"}),r2=tc("read",{path:"forms.ts"})
const w=tc("write",{path:"checkout.ts",content:"ok"})
const fail=tc("shell",{command:"npm test"})
const res=(call:any,value:string,error=false)=>({type:"tool-result",name:call.name,id:call.id,result:{type:error?"error":"text",value}})
const end=(reason:string)=>({type:"finish",reason,usage:{input:10,output:3}})
const final=(text:string)=>[{type:"text-start",id:"s"},{type:"text-delta",id:"s",text},{type:"text-end",id:"s"},end("stop")]
const calls=(...args:any[])=>[...args,end("tool-calls")]
const say=(parts:any[])=>parts.find(p=>p.type==="text-delta")?.text
function run(id:string){
 const messages:any[]=[prompt]
 let last:any
 return async(model:any,result?:string,bad=false,tools=base.tools)=>{
  if(last)messages.push({role:"assistant",content:[last]},{role:"tool",content:[res(last,result!,bad)]})
  const events=await codexStep(id,dir,{req:{...base,tools,messages:[...messages]},model,signal:new AbortController().signal})
  last=events.find(e=>e.type==="tool-call")
  return events
 }
}
test("Context keeps a diagnostic buried in 100k characters, recent results and role pairing",()=>{
 const text="x ".repeat(25000)+"\nAssertionError checkout total mismatched\n"+"y ".repeat(25000)
 const response=res(r1,text),other=res(r2,"most recent")
 const input={...base,messages:[prompt,{role:"assistant",content:[r1,r2]},{role:"tool",content:[response,other]}]}
 const out=packContext(input),value=out.messages.at(-1).content[0].result.value
 expect(value.length).toBeLessThan(10500)
 expect(value).toContain("AssertionError checkout")
 expect(response.result.value).toBe(text)
 expect(out.messages.at(-1).content[1]).toBe(other)
 expect(out.messages[0].content[0]).toBe(prompt.content[0])
 expect(out.messages[1].content[0].id).toBe(out.messages[2].content[0].id)
})
test("No write in read bundles, no inaccessible or duplicate operation",()=>{
 expect(batchOK(base,[r1,r2])).toBe(true)
 for(const pair of [[w,r1],[r1,r1],[r2,fail],[r2,tc("unknown",{})]])expect(batchOK(base,pair)).toBe(false)
 const e=new Evidence()
 e.observe(w,res(w,"OK"))
 expect(e.block(tc("write",{content:"ok",path:"checkout.ts"}))).toBe("duplicate write")
 e.observe(fail,res(fail,"exit code 2",true))
 expect(e.needsReview()).toBe(true)
 expect(e.block(fail)).toBe("identical failed operation")
 e.observe(tc("edit",{path:"checkout.ts"}),res(w,"OK"))
 expect(e.block(fail)).toBe("")
 e.observe(fail,res(fail,"12 passed"))
 expect(e.needsReview()).toBe(false)
})
test("Do not reinterpret quoted text as a tool",()=>{
 expect(brokenEnvelope(base,final("Exemplo <｜tool▁calls▁begin｜>"))).toBe(false)
 expect(addUsage({input:{cached:50},raw:{id:1}},{input:{cached:2},raw:{id:3}})).toEqual({input:{cached:52},raw:{id:3}})
})
cli("Two named MCP reads, one proposal and one final inference",async()=>{
 const step=run("pair")
 let n=0
 const model=async()=>++n===1?calls(r1,r2):final("ok")
 const a=await step(model),b=await step(model,"first")
 expect(a[0].input).toEqual(r1.input)
 expect(b[0].input).toEqual(r2.input)
 expect(a[0].id).not.toBe(b[0].id)
 expect(say(await step(model,"second"))).toBe("ok")
 expect(n).toBe(2)
},60000)
cli("Permission refusal drops queued reads and repeat attempt",async()=>{
 const step=run("denied")
 await step(async()=>calls(r1,r2))
 const e=await step(async()=>calls(r1),"permission denied",true)
 expect(e.some(x=>x.type==="tool-call")).toBe(false)
 expect(say(e)).toContain("recusado")
},60000)
cli("DeepSeek malformed text goes back to provider without dispatch and usage is counted",async()=>{
 const step=run("typed")
 let n=0
 const e=await step(async()=>++n===1?final("<｜tool▁calls▁begin｜>shell blah"):final("recovered"))
 expect(say(e)).toBe("recovered")
 expect(e.at(-1).usage.input).toBe(20)
 expect(e.some(x=>x.type==="tool-call")).toBe(false)
},60000)
cli("Unverified write enters read-only review, then returns to normal",async()=>{
 const step=run("review"),first=await step(async()=>calls(w))
 expect(first[0].name).toBe("write")
 const second=await step(async(r:any)=>r.system.at(-1).text.includes("Independent final review")?
  (r.tools.some((t:any)=>t.name==="shell"||t.name==="write")?final("wrong"):calls(r1)):final("finished"),"created")
 expect(second[0].name).toBe("read")
 expect(say(await step(async()=>final("verified"),"ok"))).toBe("verified")
},60000)
cli("Failed test can be corrected then rerun after a change",async()=>{
 const step=run("fix")
 await step(async()=>calls(fail))
 const edit=await step(async(r:any)=>r.system.at(-1).text.includes("discarded")?calls(w):calls(fail),"exit code 1",true)
 expect(edit[0].name).toBe("write")
 expect((await step(async()=>calls(fail),"ok"))[0].name).toBe("shell")
 expect(say(await step(async()=>final("tested"),"12 passed"))).toBe("tested")
},60000)
cli("Policy stop does not cause a second request",async()=>{
 const step=run("filter")
 let n=0
 const out=await step(async()=>{n++;return [end("content-filter")]})
 expect(n).toBe(1)
 expect(say(out)).toContain("bloqueou")
 stopCodex("filter")
},60000)
cli("A different passing test cannot hide a known failure",async()=>{
 const step=run("fail")
 await step(async()=>calls(fail))
 await step(async()=>calls(tc("shell",{command:"npm run lint"})),"exit code 1",true)
 const last=await step(async()=>final("ok"),"exit code 0")
 expect(last.filter(x=>x.type==="text-delta").map(x=>x.text).join("")).toContain("falha de teste")
},60000)
