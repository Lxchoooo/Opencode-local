// Local deterministic provider. This fixture can only read its four synthetic files.
import fs from "node:fs"
import os from "node:os"
import path from "node:path"
import {pathToFileURL} from "node:url"
import assert from "node:assert/strict"
const home=process.argv[2]?path.resolve(process.argv[2]):path.resolve(import.meta.dir,"../engine")
const moduleAt=(name:string)=>import(pathToFileURL(path.join(home,name+".ts")).href)
const {guide,localAccessEvents,refused}=await moduleAt("guide")
const {ToolGate}=await moduleAt("effort")
const {codexStep}=await moduleAt("codex")
const dir=fs.mkdtempSync(path.join(os.tmpdir(),"oc-reads-"))
const files=["um","dois","tres","quatro"]
const simulate=async(n:number,cx:boolean)=>{
 let count=0,postponed=0
 const messages:any[]=[{role:"user",content:[{type:"text",text:"Some as quantidades dos arquivos de exemplo."}]}]
 for(let step=0;step<12;step++){
   const req=guide({messages:messages.slice(),model:{id:"deepseek-fixture",limits:{context:8192}},system:[],tools:[{name:"read"}]},cx)
   const model=async(r:any)=>{
     count++
     const parts=r.messages.flatMap((m:any)=>m.content)
     const receipts=parts.filter((v:any)=>v.type==="tool-result"&&v.result.type==="text")
     const names=receipts.map((v:any)=>parts.find((p:any)=>p.type==="tool-call"&&p.id===v.id).input.path)
     const pending=files.slice(0,n).filter(f=>!names.includes(f))
     if(pending.length)return [...pending.map(f=>({type:"tool-call",name:"read",id:f+count,input:{path:f}})),{type:"finish",reason:"tool-calls"}]
     const total=receipts.reduce((s:number,v:any)=>s+Number(v.result.value),0)
     return [{type:"text-start",id:"t"},{type:"text-delta",id:"t",text:String(total)},{type:"text-end",id:"t"},{type:"finish",reason:"stop"}]
   }
   const events=localAccessEvents(req)??(cx?await codexStep("run"+n,dir,{req,model,signal:new AbortController().signal}):await model(req))
   const calls=events.filter((e:any)=>e.type==="tool-call"),gate=new ToolGate(req.tools)
   if(!calls.length){
     const text=events.filter((e:any)=>e.type==="text-delta").map((e:any)=>e.text).join("")
     return {files:n,agent:cx?"Codex":"Build",requests:count,postponed,correct:text===String(n*(n+1)/2)}
   }
   const results=calls.map((c:any)=>{
     assert.equal(c.name,"read")
     assert(files.includes(c.input.path))
     const err=refused(req,c.name,c.input)??gate.admit(c.id,c.name)
     if(err)postponed++
     const result=err?{type:"error",value:{error:{message:err}}}:{type:"text",value:fs.readFileSync(path.join(dir,c.input.path),"utf8")}
     return {type:"tool-result",name:c.name,id:c.id,result}
   })
   messages.push({role:"assistant",content:calls},{role:"tool",content:results})
 }
 throw Error("Unexpected loop")
}
try{
 process.env.OC_ANDROID_MANAGED="1"
 process.env.OC_RESOURCE_LEVEL_FILE=path.join(dir,"resources")
 process.env.TMPDIR=dir
 fs.writeFileSync(process.env.OC_RESOURCE_LEVEL_FILE,"economy")
 files.forEach((f,i)=>fs.writeFileSync(path.join(dir,f),String(i+1)))
 for(const n of [1,2,3,4]){
   console.log(JSON.stringify(await simulate(n,false)))
   if(process.env.OC_CODEX_BIN)console.log(JSON.stringify(await simulate(n,true)))
 }
}finally{fs.rmSync(dir,{recursive:true,force:true})}
