import {expect,test} from "bun:test"
import {packContext} from "../engine/strategy"
import {guide} from "../engine/guide"

const text=(value:string)=>({type:"text",text:value})
const task={role:"user",content:[text("Encontre a falha na ação de cobrança")]}
const tool={type:"tool",name:"shell",inputSchema:{type:"object",properties:{}}}
function request(logs:string[],context=4096){
 return {
   system:[text("fixture")],tools:[tool],model:{limits:{context}},messages:[task,...logs.flatMap((value,index)=>{
     const id="cmd-"+index
     return [
       {role:"assistant",content:[{type:"tool-call",id,name:"shell",input:{command:"mock"}}]},
       {role:"tool",content:[{type:"tool-result",id,name:"shell",result:{type:"text",value}}]}
     ]
   })]
 }
}
function outputs(req:any):string[]{
 return req.messages.filter((m:any)=>m.role==="tool").map((m:any)=>m.content[0].result.value)
}
const size=(req:any)=>Buffer.byteLength(outputs(req).join(""))
const huge="0123456 ".repeat(2000)

test("Tighter input limits, instructions, schemas and retries reduce the UTF-8 allowance",()=>{
 const req=request([huge],8192)
 const amount=size(packContext(req))
 const input={...req,model:{limits:{context:8192,input:1900}}}
 expect(size(packContext(input))).toBeLessThan(amount)
 const busy={...input,system:[text("a".repeat(1800))],tools:[{...tool,description:"b".repeat(500)}]}
 expect(size(packContext(busy))).toBeLessThan(size(packContext(input)))
 expect(size(packContext(input,true))).toBeLessThan(size(packContext(input)))
 expect(packContext(busy).tools).toBe(busy.tools)
 expect(packContext(busy).system).toBe(busy.system)
})
test("Output stays within declared limits and preserves the provider request",()=>{
 const req={...request([huge]),model:{limits:{input:2048,context:4096,output:768}},maxTokens:4096}
 expect(packContext(req).maxTokens).toBe(768)
 expect(size(packContext(req))).toBeLessThan(4096)
 expect(req.maxTokens).toBe(4096)
 expect(outputs(req)).toEqual([huge])
})
test("Keep tool links and non-text data unchanged",()=>{
 const req:any=request([huge,"ok"])
 const image={type:"media",media:{data:new Uint8Array(100),mediaType:"image/png"}}
 const block={type:"tool-result",id:"cmd-2",name:"shell",result:{type:"content",value:[text("Metadata"),image]}}
 req.messages.push({role:"assistant",content:[{type:"tool-call",id:"cmd-2",name:"shell",input:{}}]},{role:"tool",content:[block]})
 const out=packContext(req)
 expect(out.messages.at(-1)).toBe(req.messages.at(-1))
 expect(out.messages[0]).toBe(task)
 expect(out.messages[2].content[0].id).toBe(out.messages[1].content[0].id)
 expect(out.messages[4].content[0]).toBe(req.messages[4].content[0])
 expect(out.messages.at(-1).content[0].result.value[1]).toBe(image)
})
test("Hundreds of results share one hard byte limit, even with multibyte data",()=>{
 const req=request(Array.from({length:128},()=>"🧑‍💻 漢語 🔍 ".repeat(100)),4096)
 const out=packContext(req)
 expect(size(out)).toBeLessThanOrEqual(5120)
 expect(outputs(out)).toHaveLength(128)
 expect(outputs(out).every(t=>Buffer.from(t).toString("utf8")===t)).toBe(true)
})
test("UTF-8 boundaries and traces close to a scan boundary retain the cause",()=>{
 for(const context of [512,768,1024,2048,4096]){
   const diag="AssertionError: cobrança"
   const data="🌿".repeat(509)+"\n"+diag+"\n"+"🧑‍💻".repeat(3000)
   const out=packContext(request([data],context))
   expect(outputs(out)[0]).toContain(diag)
   expect(Buffer.from(outputs(out)[0]).toString()).toBe(outputs(out)[0])
   expect(size(out)).toBeLessThanOrEqual(Math.floor(context*1.25))
 }
})
test("Short receipts and untouched messages need no reconstruction",()=>{
 const req=request(["ok"])
 expect(packContext(req)).toBe(req)
})
test("Keep a diagnostic in older evidence beyond the last six messages",()=>{
 const marker="Error: cobrança inválida"
 const req:any=request([huge+"\n"+marker+"\n"+huge,"ok","ok","ok","ok"])
 expect(outputs(guide(req))[0]).not.toContain(marker)
 const delivered=packContext(guide(req,true))
 expect(outputs(delivered)[0]).toContain(marker)
 expect(outputs(req)[0]).toBe(huge+"\n"+marker+"\n"+huge)
})
test("A large fixed prompt cannot collapse output to a single token",()=>{
 const req={...request([huge],2048),maxTokens:1536,system:[text(huge)]}
 expect(packContext(req).maxTokens).toBe(128)
 expect(packContext({...req,maxTokens:16}).maxTokens).toBe(16)
})
