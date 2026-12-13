// One writer (the engine) per app. All state transitions are synchronous, with no
// await between compare and rename. Neither commands nor output enter the journal.
import fs from "node:fs"
import path from "node:path"
import { createHash, randomUUID } from "node:crypto"

type Step={id:string,command:string,after?:string[]}
type Entry={id:string,key:string,after:string[],state:string,exit?:number,at?:number,token?:string,owner?:string}
type Journal={id:string,steps:Entry[]}
const epoch=randomUUID()
const hash=(s:string)=>createHash("sha256").update(s).digest("hex")
function journal(session:string){
  const dir=path.join(process.env.XDG_STATE_HOME!,"oc-checks")
  const file=path.join(dir,hash(session)+".json")
  function load():Journal|undefined{
    try{
      if(fs.lstatSync(file).size>65536) throw Error("Diário de verificações inválido")
      const data:Journal=JSON.parse(fs.readFileSync(file,"utf8"))
      for(const step of data.steps) if(step.state==="running" && step.owner!==epoch) step.state="interrupted"
      return data
    }catch(e:any){if(e.code!=="ENOENT") throw e}
  }
  function save(data:Journal){
    fs.mkdirSync(dir,{recursive:true,mode:0o700})
    const tmp=file+"."+randomUUID()
    const fd=fs.openSync(tmp,"wx",0o600)
    try{
      try{fs.writeFileSync(fd,JSON.stringify(data));fs.fsyncSync(fd)}finally{fs.closeSync(fd)}
      fs.renameSync(tmp,file)
    }finally{fs.rmSync(tmp,{force:true})}
  }
  return {load,save}
}
function ready(plan:Journal,entry:Entry){
  return entry.after.every(id=>plan.steps.some(e=>e.id===id && e.state==="passed"))
}
export function checks(session:string,input:{steps?:Step[],replace?:string}){
  const store=journal(session)
  let plan=store.load()
  if(input.steps){
    if(plan && input.replace!==plan.id) throw Error("Plano já existente. Consulte sem steps e use replace com o ID atual.")
    if(input.steps.length<1||input.steps.length>32) throw Error("Escolha de uma a 32 verificações")
    const ids=new Set<string>(),keys=new Set<string>()
    const steps=input.steps.map(({id,command,after=[]})=>{
      const key=hash(command)
      if(!/^[a-zA-Z0-9_-]{1,48}$/.test(id)||ids.has(id)||keys.has(key)||!command.trim()||
        command.length>8192||after.length>32||after.some(ref=>!ids.has(ref))) throw Error("Etapa inválida, duplicada ou dependência fora de ordem")
      ids.add(id);keys.add(key)
      return {id,key,after:[...new Set(after)],state:"pending"}
    })
    plan={id:randomUUID(),steps}
    store.save(plan)
  }
  return JSON.stringify({plan:plan?.id,checksPassed:!!plan && plan.steps.every(s=>s.state==="passed"),
    scope:"Apenas comandos Shell registrados, no diretório padrão desta sessão. Revise a cobertura e mudanças externas.",
    steps:plan?.steps.map(s=>({id:s.id,after:s.after,state:s.state,ready:ready(plan!,s),exit:s.exit,at:s.at}))??[]})
}
export function begin(session:string,name:string,input:any){
  if(!process.env.XDG_STATE_HOME) return
  const mutation=["edit","patch","write","apply_patch","subagent"].includes(name) || name==="code_intel" && input?.action==="rename_local"
  if(!mutation && name!=="shell") return
  const store=journal(session),plan=store.load()
  if(!plan) return
  const reset=(s:Entry)=>{s.token=undefined;s.exit=undefined;s.at=undefined;s.state="pending"}
  if(mutation){
    plan.steps.forEach(reset);store.save(plan)
    return ()=>{
      const latest=store.load()
      if(latest){latest.steps.forEach(reset);store.save(latest)}
    }
  }
  if(typeof input?.command!=="string"||input.workdir!==undefined) return
  const step=plan.steps.find(s=>s.key===hash(input.command))
  if(!step) return
  if(!ready(plan,step)) throw Error("Dependências pendentes. Consulte task_checks antes de executar esta etapa.")
  const affected=new Set([step.id])
  for(const s of plan.steps) if(s.after.some(id=>affected.has(id))){reset(s);affected.add(s.id)}
  reset(step)
  const token=randomUUID()
  step.state="running";step.token=token;step.owner=epoch
  store.save(plan)
  return (output?:any)=>{
    const current=store.load()
    const s=current?.steps.find(s=>s.token===token)
    if(!current||!s) return
    s.token=undefined;s.at=Date.now()
    s.exit=Number.isInteger(output?.exitCode)?output.exitCode:undefined
    s.state=output?.shellID?"background":s.exit===0&&!output?.signal&&!output?.killed?"passed":"failed"
    store.save(current)
  }
}
