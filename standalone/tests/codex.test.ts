import {test,expect,afterAll} from "bun:test"
import {codexStep,stopCodex} from "../engine/codex"
import fs from "node:fs"
import path from "node:path"
import os from "node:os"
const temp=fs.mkdtempSync(path.join(os.tmpdir(),"cx-tests-"))
const bin=process.env.OC_CODEX_BIN
const tmp=process.env.TMPDIR
process.env.TMPDIR=temp
const available=bin?test:test.skip
const base={model:{id:"fixture"},tools:[{name:"read"}],system:[{type:"text",text:"local-scope"}]}
const req=(x:string)=>({...base,messages:[{role:"user",content:[{type:"text",text:x}]}]})
const done=(text:string)=>[{type:"text-start",id:"s"},{type:"text-delta",id:"s",text},{type:"text-end",id:"s"},{type:"finish",reason:"stop"}]
const result=(e:any[])=>e.find(x=>x.type==="text-delta")?.text
const call={type:"tool-call",id:"fixture",name:"read",input:{path:"f.txt"}}
const end={type:"finish",reason:"tool-calls"}
const invoke=(id:string,model:any,ac=new AbortController())=>codexStep(id,temp,{req:req(id),model,signal:ac.signal})
afterAll(()=>{
 if(tmp)process.env.TMPDIR=tmp;else delete process.env.TMPDIR
 fs.rmSync(temp,{recursive:true,force:true})
})
test("No installed component never falls back to paid inference",async()=>{
 let sent=false
 try {
   delete process.env.OC_CODEX_BIN
   const events=await invoke("no-bin",async()=>{sent=true;return done("oops")})
   expect(result(events)).toContain("não está disponível")
   expect(sent).toBe(false)
 } finally{if(bin)process.env.OC_CODEX_BIN=bin}
})
available("Concurrent chats receive separate tickets and results",async()=>{
 await Promise.all(["alpha","beta"].map(async id=>{
   const r=req(id)
   const events=await invoke(id,async (s:any)=>{
     expect(s.messages[0].content[0].text).toBe(id)
     expect(s.system.at(-1).text).toBe("local-scope")
     expect(s.system[0].text).toContain("Codex CLI")
     return [call,end]
   })
   const link=events[0]
   expect(link.type).toBe("tool-call")
   expect(link.id.startsWith("cx_")).toBe(true)
   const resultPart={id:link.id,name:link.name,type:"tool-result",result:{type:"text",value:id}}
   const answer=await codexStep(id,temp,{req:{...r,messages:[...r.messages,{role:"tool",content:[resultPart]}]},signal:new AbortController().signal,
     model:async(s:any)=>done(s.messages.at(-1).content[0].result.value)})
   expect(result(answer)).toBe(id)
 }))
},60000)
available("No parallel dispatch or unadvertised tool",async()=>{
 const multi=await invoke("batch",async()=>[call,call,end])
 expect(result(multi)).toContain("lote")
 const hidden=await invoke("disallowed",async()=>[{...call,name:"unavailable"},end])
 expect(hidden.some(x=>x.type==="tool-call")).toBe(false)
},60000)
available("Cancellation aborts inference and releases the turn",async()=>{
 const ac=new AbortController()
 let aborted=false
 const events=await invoke("pause",async (_s:any,signal:AbortSignal)=>new Promise(resolve=>{
   signal.addEventListener("abort",()=>{aborted=true;resolve(done("late"))})
   setTimeout(()=>ac.abort(),25)
 }),ac)
 expect(aborted).toBe(true)
 expect(result(events)).not.toBe("late")
 const next=await invoke("pause",async()=>done("new request"))
 expect(result(next)).toBe("new request")
 stopCodex("pause")
},60000)
