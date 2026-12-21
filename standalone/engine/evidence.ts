import fs from "node:fs"
import path from "node:path"
import {createHash} from "node:crypto"

export type Assertion = {
  kind: "regularFile" | "sha256" | "testSummary"
  path: string
  minBytes?: number
  sha256?: string
}
export type Evidence = {
  assertions?: readonly Assertion[]
  artifacts?: string[]
  delivery?: "failed" | "verified" | "stale" | "unverified"
  reason?: string
}

export function validateAssertions(items: readonly Assertion[], inputs?: readonly string[]) {
  if (!items.length || items.length>4 || !inputs?.length) throw Error("Declare inputs de origem e 1 a 4 saídas distintas")
  const paths = new Set(inputs)
  for (const item of items) {
    if (!["regularFile","sha256","testSummary"].includes(item.kind) || paths.has(item.path) ||
        !item.path || item.path.length>160 || path.isAbsolute(item.path) ||
        /[\x00-\x1f*?\[\]\\]/.test(item.path) || item.path.split("/").some(p=>!p || p==="." || p==="..")) {
      throw Error("Saída inválida, repetida ou igual à entrada")
    }
    paths.add(item.path)
    if (item.minBytes !== undefined && (!Number.isSafeInteger(item.minBytes) || item.minBytes<1)) throw Error("Tamanho mínimo inválido")
    if (item.kind==="sha256" ? !/^[a-f0-9]{64}$/.test(item.sha256??"") : item.sha256!==undefined) throw Error("SHA-256 inválido")
  }
}

const key = (s:fs.BigIntStats) => [s.dev,s.ino,s.size,s.mtimeNs,s.ctimeNs].join(":")
const digest = (s:string) => createHash("sha256").update(s).digest("hex")
function inspect(root:string, a:Assertion, validate:boolean) {
  const file = path.join(root,a.path)
  // Reject missing or redirected parents even when the leaf does not exist yet.
  let parent = root
  if(fs.realpathSync(root)!==root) throw Error()
  for(const part of a.path.split("/").slice(0,-1)){
    parent = path.join(parent,part)
    if(!fs.lstatSync(parent).isDirectory()) throw Error()
  }
  const before = fs.lstatSync(file,{bigint:true})
  if (!before.isFile() || before.nlink!==1n || fs.realpathSync(file)!==file) throw Error()
  const signature = digest(key(before))
  // ctime alone also changes on chmod. A same-inode file of the same
  // length is ambiguous without a content check. For existence-only
  // assertions require a fresh destination, replacement or length change.
  const freshness = digest([before.dev,before.ino,before.size].join(":"))
  if (!validate) return {signature,freshness}
  if (before.size < BigInt(a.minBytes??1)) return {signature,error:"arquivo vazio ou pequeno"}
  if(a.kind==="regularFile") return {signature,freshness}
  if(before.size>BigInt(a.kind==="testSummary"?65536:16*1024*1024)) return {signature,unknown:true,error:"leitura excede o limite"}
  const fd=fs.openSync(file,fs.constants.O_RDONLY|fs.constants.O_NOFOLLOW|fs.constants.O_NONBLOCK)
  try {
    if(key(fs.fstatSync(fd,{bigint:true}))!==key(before)) throw Error()
    const hash=createHash("sha256")
    const buf=Buffer.alloc(Math.min(65536,Number(before.size)))
    for(let left=Number(before.size);left>0;){
      const count=fs.readSync(fd,buf,0,Math.min(buf.length,left),null)
      if(count===0) throw Error()
      hash.update(buf.subarray(0,count))
      if(a.kind==="testSummary" && count!==left) throw Error()
      left-=count
    }
    if (key(fs.lstatSync(file,{bigint:true}))!==key(before) || key(fs.fstatSync(fd,{bigint:true}))!==key(before)) throw Error()
    if (a.kind==="testSummary") {
      const r=JSON.parse(buf.toString("utf8"))
      if(!Number.isSafeInteger(r.tests) || r.tests<=0 || r.failed!==0 ||
         !Number.isSafeInteger(r.skipped) || r.skipped<0 || r.skipped>=r.tests ||
         (r.errors!==undefined && r.errors!==0)) return {signature,error:"relatório sem testes executados ou com falhas"}
    } else if(hash.digest("hex")!==a.sha256) return {signature,error:"conteúdo divergente"}
    return {signature}
  } finally { fs.closeSync(fd) }
}

export function outputs(root:string, step:Evidence, validate=false) {
  return (step.assertions??[]).map(item=>{
    try {return inspect(root,item,validate)}
    catch(e:any){
      return e.code==="ENOENT" ? {signature:"absent",error:"saída ausente"} :
        {signature:"unknown",unknown:true,error:"caminho, conteúdo ou revisão indisponível"}
    }
  })
}
export function evaluate(root:string, step:Evidence, before:ReturnType<typeof outputs>) {
  if(!step.assertions) return
  const after=outputs(root,step,true)
  const problem=after.find((item,i)=>item.error || before[i]?.signature==="unknown" || before[i]?.signature===item.signature ||
    (item.freshness!==undefined && before[i]?.freshness===item.freshness))
  if(problem) {
    step.delivery=problem.unknown || before.some(item=>item.signature==="unknown") ? "unverified" : "failed"
    step.reason=problem.error??"saída preexistente sem atualização comprovada"
    return
  }
  step.artifacts=after.map(item=>item.signature)
  step.delivery="verified"
}
export function recheck(root:string,step:Evidence) {
  if(step.delivery==="verified" && outputs(root,step).some((item,i)=>item.signature!==step.artifacts?.[i])) {
    step.delivery="stale"
    step.reason="saída alterada ou indisponível após o comando"
  }
}
