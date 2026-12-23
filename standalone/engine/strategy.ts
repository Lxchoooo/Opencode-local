// Turn-scoped planning, context selection and recovery. No process, filesystem,
// network or permission APIs here. Only OpenCode can execute a proposed call.
import {createHash} from "node:crypto"

const observations=new Set(["read","glob","grep","search_text","code_intel"])
const changes=new Set(["write","edit","apply_patch","patch","multiedit"])
const denied=/permission denied|access denied|not permitted|not authorized|outside (?:the )?(?:scope|workspace)|fora da pasta|permissão|acesso negado|recusad[oa]|não autorizad[oa]|cancelled by user|user (?:denied|rejected)|rejeitad[oa]/i
const failure=/\b(?:FAIL(?:ED|URE)?|BUILD FAILED|Error:|Traceback \(most recent call last\))\b|(?:exit code|exit status)\s*[=:]?\s*[1-9]\d*\b|\b[1-9]\d* (?:tests? )?failed\b|^error\[/i
const bytes=(text:string)=>Buffer.byteLength(text,"utf8")
function sorted(x:any):any{
 if(Array.isArray(x))return x.map(sorted)
 if(x && typeof x==="object")return Object.fromEntries(Object.keys(x).sort().map(k=>[k,sorted(x[k])]))
 return x
}
export const keyOf=(call:any)=>createHash("sha256").update(JSON.stringify([call.name,sorted(call.input)])).digest("hex")
export const usable=(req:any,c:any)=>!!c&&c.type==="tool-call"&&!c.providerExecuted&&
  req.toolChoice?.type!=="none"&&(req.toolChoice?.type!=="tool"||(req.toolChoice.name??req.toolChoice.toolName)===c.name)&&
  req.tools.some((t:any)=>t.name===c.name)&&c.input&&typeof c.input==="object"&&!Array.isArray(c.input)
export function batchOK(req:any,calls:any[]){
 return calls.length>=2&&calls.length<=4&&req.toolChoice?.type!=="required"&&
  calls.every(c=>usable(req,c)&&observations.has(c.name))&&new Set(calls.map(keyOf)).size===calls.length
}
function queryWords(req:any){
 const last=req.messages.findLast((m:any)=>m.role==="user"&&!m.content.some((p:any)=>p.text?.startsWith("[Local execution guide]")))
 const text=(last?.content.map((p:any)=>p.text??"").join(" ")??"").slice(-8192)
 return new Set<string>(normalize(text).match(/[\p{L}\p{N}_-]{4,64}/gu)?.slice(-32)??[])
}
function normalize(text:string){
 return text.toLowerCase().normalize("NFD").replace(/\p{M}/gu,"")
}

const diagnostic=/\b(?:[\w.]*error|[\w.]*exception|traceback|caused by|failed|failure|panic|erro|falha|fatal|rejeitado|negado)\b|(?:exit code|exit status)\s*[:=]?\s*[1-9]/i
function anchor(text:string,wanted:Set<string>){
 let best=0,at=-1
 for(let i=0;i<text.length;i+=1024){
   const part=text.slice(i,i+1152)
   const hit=diagnostic.exec(part)
   let score=hit?16:0
   let position=hit?.index??-1
   if(wanted.size){
     const plain=normalize(part)
     for(const word of wanted){
       const offset=plain.indexOf(word)
       if(offset<0)continue
       score+=2
       if(position<0)position=offset
     }
   }
   if(score>best){at=Math.min(text.length-1,i+Math.max(0,position));best=score}
 }
 return at
}

// Positions are UTF-16, but budgets are UTF-8. Never cut inside a surrogate pair.
function boundary(text:string,i:number){
 return i>0 && i<text.length && (text.charCodeAt(i)&0xfc00)===0xdc00 ? i-1 : i
}
function take(text:string,from:number,available:number,backward=false){
 if(available<=0)return ""
 let low=0,high=Math.min(available,backward?from:text.length-from)
 const piece=(length:number)=>backward?text.slice(boundary(text,from-length),from):text.slice(from,boundary(text,from+length))
 while(low<high){
   const mid=Math.ceil((low+high)/2)
   if(bytes(piece(mid))<=available)low=mid
   else high=mid-1
 }
 return piece(low)
}
const gap="\n[… saída parcial …]\n"
function excerpt(text:string,wanted:Set<string>,size:number){
 if(bytes(text)<=size)return text
 if(size<48)return size>=3?"…":""
 const at=anchor(text,wanted)
 if(size<192){
   const start=boundary(text,Math.max(0,at-4))
   return (start?"…":"")+take(text,start,size-6)+"…"
 }
 const usable=size-2*bytes(gap)
 const head=take(text,0,Math.floor(usable*.2))
 const tail=take(text,text.length,Math.floor(usable*.2),true)
 if(at<0||at<head.length-64||at>=text.length-tail.length){
   const n=size-bytes(gap)
   return take(text,0,Math.ceil(n*.55))+gap+take(text,text.length,Math.floor(n*.45),true)
 }
 const width=usable-bytes(head)-bytes(tail)
 const before=take(text,boundary(text,at),Math.floor(width*.28),true)
 const start=Math.max(head.length,boundary(text,at)-before.length)
 const middle=take(text,start,width)
 if(start+middle.length>=text.length-tail.length){
   return head+gap+take(text,text.length,size-bytes(gap)-bytes(head),true)
 }
 if(start===head.length)return head+middle+gap+tail
 return head+gap+middle+gap+tail
}

function limit(value:unknown){
 return typeof value==="number"&&Number.isFinite(value)&&value>=1?Math.floor(value):undefined
}
function partTokens(part:any):number{
 if(part.type==="media"||part.type==="image"||part.type==="file")return 1024
 if(part.type==="tool-call")return 8+Math.ceil(bytes(JSON.stringify(part.input)??"")/3)
 if(part.type==="tool-result"&&part.result?.type==="content"&&Array.isArray(part.result.value)){
   return 8+part.result.value.reduce((n:number,v:any)=>n+partTokens(v),0)
 }
 if(part.type==="tool-result"&&typeof part.result?.value!=="string")
   return 8+Math.ceil(bytes(JSON.stringify(part.result?.value)??"")/3)
 return 4+Math.ceil(bytes(typeof part==="string"?part:part.text??"")/3)
}
function schemaTokens(tool:any):number{
 let value=8+Math.ceil((bytes(tool.name??"")+bytes(tool.description??"")+bytes(JSON.stringify(tool.inputSchema)??""))/3)
 for(const child of tool.tools??[])value+=schemaTokens(child)
 return value
}

// Account for instructions added after OpenCode's initial fit. Token estimates
// apply to the provider copy only, never to the stored transcript.
export function packContext(req:any,pressure=false){
 const limits=req.model?.limits??req.model?.limit??{}
 const window=limit(limits.context)??limit(limits.contextWindow)??64000
 const inputLimit=Math.min(window,limit(limits.input)??window)
 const parts:any[]=[]
 let fixed=Math.min(256,Math.ceil(window*.04)),total=0
 for(const system of req.system??[])fixed+=partTokens(system)
 for(const tool of req.tools??[])fixed+=schemaTokens(tool)
 for(const m of req.messages){
   fixed+=6
   for(const p of m.content){
     if(p.type==="tool-result"&&typeof p.result?.value==="string"){
       const size=bytes(p.result.value)
       if(size){parts.push({part:p,size});total+=size}
       fixed+=8
     }else fixed+=partTokens(p)
   }
 }
 const requested=limit(req.maxTokens)
 const reserve=Math.min(requested??Math.ceil(window*.2),limit(limits.output)??window)
 const toolRoom=Math.min(Math.ceil(total/2),Math.floor(window*.18),Math.max(0,inputLimit-fixed))
 const available=Math.max(Math.min(128,Math.ceil(window/8)),window-fixed-toolRoom)
 const output=Math.min(reserve,available)
 const remaining=Math.max(0,Math.min(window-output,inputLimit)-fixed)
 const cap=Math.floor(Math.min(196608,window*1.25,remaining*2)*(pressure ? .48 : 1))
 const result=requested&&requested>output?{...req,maxTokens:output}:req
 if(total<=cap)return result
 const wanted=queryWords(req),cut=new Map()
 let unused=cap
 // Keep small receipts intact and share the rest with older observations.
 const entries=parts.map(({part,size},i)=>{
   const age=parts.length-i-1
   return {part,size,weight:age===0?6:age<4?3:1}
 })
 let weights=entries.reduce((n,e)=>n+e.weight,0)
 entries.sort((a,b)=>a.size/a.weight-b.size/b.weight)
 for(const {part,size,weight} of entries){
   const portion=Math.min(size,Math.floor(unused*weight/weights))
   const small=excerpt(part.result.value,wanted,portion)
   unused-=bytes(small)
   weights-=weight
   if(small!==part.result.value)cut.set(part,{...part,result:{...part.result,value:small}})
 }
 return {...result,messages:req.messages.map((m:any)=>m.content.some((p:any)=>cut.has(p))?
   {...m,content:m.content.map((p:any)=>cut.get(p)??p)}:m)}
}

function location(call:any){
 const p=call.input?.path??call.input?.filePath??call.input?.file_path
 return typeof p==="string"&&p.length<2048?p.replace(/^\.\//,""):""
}
export class Evidence {
 private changed=new Set<string>()
 private errors=new Set<string>()
 private pendingTests=new Set<string>()
 private effects=new Set<string>()
 private rejected=new Set<string>()
 private repeats=new Map<string,number>()
 lastBad=false
 refused=false
 writes=0
 inspected=0
 checked=false
 checksFailed=false
 recoveries=0
 reviewed=false
 observe(c:any,p:any){
   const name=c.name,k=keyOf(c),value=p.result?.value
   const output=typeof value==="string"?value:JSON.stringify(value??"")
   const command=String(c.input?.command??"").trim()
   const testCommand=name==="shell"&&/\b(?:pytest|unittest|test|check|lint|typecheck|build|tsc|cargo test|gradlew|assemble\w*|javac|py_compile)\b/i.test(command)
   const failed=p.result?.type==="error"||p.result?.type==="error-text"||
     (name==="shell"&&/(?:exit code|exit status)\s*[=:]?\s*[1-9]\d*\b/i.test(output))||
     (name==="task_checks"&&/"delivery"\s*:\s*"(failed|stale|unverified)"/.test(output))
   if(testCommand){
     if(failed||failure.test(output))this.pendingTests.add(command)
     else this.pendingTests.delete(command)
     this.checksFailed=this.pendingTests.size>0
   }
   this.lastBad=failed
   this.refused=failed&&denied.test(output)
   if(failed){
     this.errors.add(k)
     if(this.refused)this.rejected.add(k)
     if(name==="task_checks")this.checksFailed=true
     return false
   }
   if(changes.has(name)){
     this.writes++;this.changed.add(location(c)||"#"+this.writes)
     this.effects.add(k);this.repeats.clear();this.errors.clear();this.checked=false
   }else if(observations.has(name)){
     this.repeats.set(k,(this.repeats.get(k)??0)+1)
     if(name==="read"&&location(c)&&!c.input.inspect&&this.changed.delete(location(c)))this.inspected++
   }else if(name==="shell"||name==="task_checks"){
     if(name==="task_checks"&&/"delivery"\s*:\s*"verified"/.test(output)){
       this.checksFailed=this.pendingTests.size>0
       this.checked=!this.checksFailed
     }
     if(testCommand)this.checked=!this.checksFailed
   }
   return true
 }
 block(c:any){
   const key=keyOf(c)
   if(this.rejected.has(key))return "permission"
   if(this.effects.has(key))return "duplicate write"
   if(this.errors.has(key)&&c.name!=="task_checks")return "identical failed operation"
   if((this.repeats.get(key)??0)>=2)return "repeated read without change"
   return ""
 }
 needsReview(){
   return !this.reviewed&&!this.refused&&(this.checksFailed||this.writes>0&&this.changed.size>0&&!this.checked)
 }
 caution(){
   if(this.pendingTests.size)return "O motor registrou uma falha de teste sem confirmação posterior no mesmo comando."
   return ""
 }
 instructions(){
   const phase=this.refused?"respect denial":this.lastBad||this.checksFailed?"diagnose":this.writes&&this.changed.size?"verify":this.writes?"report":"inspect or act"
   return "Turn evidence. Phase: "+phase+". File operations: "+this.writes+". Changed paths awaiting a later read: "+this.changed.size+
    ". Check command observed after latest edit: "+this.checked+". Outstanding failed checks: "+this.checksFailed+
    ". No result proves more than its contents. Never retry a denied action by another route. If a check fails, use the first relevant diagnostic, fix its cause, then rerun the smallest relevant check. A read is not a passing test."
 }
}
export function reviewRequest(req:any){
 const tools=req.toolChoice?.type==="none"?[]:req.tools.filter((t:any)=>observations.has(t.name))
 return {...req,tools,toolChoice:tools.length?{type:"auto",disableParallelToolUse:true}:{type:"none"},
    system:[...req.system,{type:"text",text:"Independent final review. Re-evaluate the user's request against the actual transcript. A check failed or an edit is unverified. Inspect a relevant changed file if permitted and useful. Otherwise give a corrected final answer identifying unverified work or failing tests. Do not claim success without evidence. Never bypass a denied action or violate a user request not to run tools."}]}
}

// A few compatibility endpoints stream tool delimiters as ordinary text.
// Only ask the provider to reissue a structured call. Never evaluate markup.
export function brokenEnvelope(req:any,events:any[]){
 if(!/deepseek/i.test(String(req.model?.id??""))||!req.tools.length||req.toolChoice?.type==="none")return false
 const s=events.filter(x=>x.type==="text-delta").map(x=>x.text).join("").trim()
 return /^(?:<｜tool▁calls▁begin｜>|<｜tool▁call▁begin｜>|<(?:[|｜])?DSML(?:[|｜])?function_calls>)/i.test(s)
}

// Only combine token counters from calls that belong to this one provider step.
// IDs and provider-specific metadata stay attached to the chosen response.
export function addUsage(a:any,b:any):any{
 if(a==null)return b
 if(b==null)return a
 if(typeof a==="number"&&typeof b==="number")return a+b
 if(typeof a!=="object"||typeof b!=="object"||Array.isArray(a)||Array.isArray(b))return b
 return Object.fromEntries([...new Set([...Object.keys(a),...Object.keys(b)])].map(k=>[k,k==="native"||k==="raw"?(b[k]??a[k]):addUsage(a[k],b[k])]))
}
