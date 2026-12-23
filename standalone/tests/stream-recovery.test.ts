import {afterAll,test,expect} from "bun:test"
import {mkdtempSync,rmSync} from "node:fs"
import {tmpdir} from "node:os"
import {join} from "node:path"
import {codexStep} from "../engine/codex"
import {LiveText} from "../engine/codex-stream"
import {guide,localAccessEvents} from "../engine/guide"
const dir=mkdtempSync(join(tmpdir(),"stream-cases-"))
const tmp=process.env.TMPDIR
process.env.TMPDIR=dir
afterAll(()=>{if(tmp)process.env.TMPDIR=tmp;else delete process.env.TMPDIR;rmSync(dir,{recursive:true,force:true})})
const user={role:"user",content:[{type:"text",text:"Inspecione os arquivos de exemplo"}]}
const req={messages:[user],system:[],tools:[{name:"read"}],model:{id:"deepseek-fixture",limits:{context:8192}},maxTokens:2048}
const cli=process.env.OC_CODEX_BIN?test:test.skip
const fin={type:"finish",reason:"stop",usage:{output:8,input:23}}
const text=(value:string)=>[{type:"text-start",id:"a"},{type:"text-delta",text:value,id:"a"},{type:"text-end",id:"a"},fin]
const read=(e:any[])=>e.filter(x=>x.type==="text-delta").map(x=>x.text).join("")
const run=(id:string,model:any)=>codexStep(id,dir,{req,model,signal:new AbortController().signal})
test("Do not count 3 deferred tools from a single assistant proposal as 3 retries",()=>{
 const calls=[1,2,3,4].map(i=>({type:"tool-call",name:"read",id:"a"+i,input:{path:i+".txt"}}))
 const receipts=calls.map((c,i)=>({type:"tool-result",name:c.name,id:c.id,result:i?{type:"error",value:{error:{message:"Deferred without execution. Wait."}}}:{type:"text",value:"ok"}}))
 const batch=guide({...req,messages:[user,{role:"assistant",content:calls},{role:"tool",content:receipts}]})
 expect(localAccessEvents(batch)).toBeUndefined()
 const repeated=guide({...req,messages:[user,...calls.slice(1).flatMap((c,i)=>[{role:"assistant",content:[c]},{role:"tool",content:[receipts[i+1]]}])]})
 expect(read(localAccessEvents(repeated)!)).toContain("adiada")
})
test("Tool and private reasoning deltas never enter the live text channel",()=>{
 const h=new LiveText(true),out:any[]=[]
 for(const t of ["reasoning-start","reasoning-delta","tool-input-start","tool-input-delta","tool-call"]){
   expect(h.collect({type:t,id:"s",text:"example"},out)).toHaveLength(0)
 }
 expect(out.some(e=>e.type==="tool-input-delta")).toBe(false)
})
cli("Output reaches the consumer before provider finish, with no duplication",async()=>{
 const result:any[]=[]
 let before=""
 const e=await run("chunks",async(_r:any,_s:any,collect:any)=>{
   const events:any[]=[]
   for(const part of [{type:"text-start",id:"s"},{type:"text-delta",text:"de",id:"s"},{type:"text-delta",text:"pois",id:"s"},{type:"text-end",id:"s"},fin]){
     if(part.type==="finish")before=read(result)
     result.push(...collect(part,events))
   }
   return events
 })
 expect(before).toBe("depois")
 expect(read([...result,...e])).toBe("depois")
 expect(e.at(-1).usage.input).toBe(23)
},60000)
cli("Provider context failure triggers exactly one smaller proposal",async()=>{
 const calls:number[]=[]
 const parts=await run("budget",async(r:any)=>{
   calls.push(r.maxTokens)
   if(calls.length===1)throw Object.assign(new Error("maximum context length exceeded"),{code:"context_length_exceeded"})
   return text("recuperado")
 })
 expect(calls).toHaveLength(2)
 expect(calls[1]).toBeLessThan(calls[0])
 expect(read(parts)).toBe("recuperado")
},60000)
cli("No renewed dispatch after partial output on disconnect",async()=>{
 const emitted:any[]=[]
 let calls=0
 const parts=await run("failed-once",async(_r:any,_s:any,collect:any)=>{
   calls++
   const events:any[]=[]
   for(const part of text("parte").slice(0,2))emitted.push(...collect(part,events))
   throw new Error("context_length_exceeded")
 })
 expect(calls).toBe(1)
 expect(read(emitted)).toBe("parte")
 expect(parts[0].type).toBe("text-end")
 expect(parts.some(e=>e.type==="tool-call")).toBe(false)
},60000)
cli("Malformed DeepSeek envelope is never sent as a visible answer",async()=>{
 let calls=0
 const emitted:any[]=[]
 const parts=await run("envelope",async(_r:any,_s:any,collect:any)=>{
   const events:any[]=[]
   const proposal=++calls===1?"<｜tool▁calls▁begin｜>shell":"ok"
   for(const part of text(proposal))emitted.push(...collect(part,events))
   return events
 })
 expect(calls).toBe(2)
 expect(read([...emitted,...parts])).toBe("ok")
 expect(parts.at(-1).usage.input).toBe(46)
},60000)
cli("A second request for the same chat cannot cancel the first one",async()=>{
 let release:any,entered:any
 const start=new Promise(resolve=>{entered=resolve}),pause=new Promise(resolve=>{release=resolve})
 const first=run("shared",async()=>{entered(true);await pause;return text("original")})
 await start
 const second=await run("shared",async()=>text("overlap"))
 release(true)
 expect(read(second)).toContain("andamento")
 expect(read(await first)).toBe("original")
},60000)
