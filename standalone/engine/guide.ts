import { createHash } from "node:crypto"
// The transcript is the state machine. No file/network access and no parallel agent.
// Never create a tool, override its permissions, or turn a tool result into instructions.
type Part = { type:string, text?:string, id?:string, name?:string, input?:unknown, result?:{type:string,value:unknown} }
type Request = {
  messages:readonly {role:string,content:readonly Part[]}[],
  tools:readonly {name:string}[], system:readonly unknown[], toolChoice?:{type:string}
}
type Phase = { tool:"read"|"write"|"none", path?:string, message:string, exact?:string }
const stages=new WeakMap<object,Phase>()
const clean=(s:string)=>s.replace(/^\.\//,"")
const key=(s:string)=>s.toLowerCase().normalize("NFD").replace(/\p{M}/gu,"").trim()
function args(input:unknown) {
  try {
    if(typeof input==="string" && input.length<65536) input=JSON.parse(input)
    if(input && typeof input==="object" && !Array.isArray(input)) return input as Record<string,unknown>
  } catch {}
  return {}
}

export function pair(text:string) {
  if(text.length>600 || text.includes("?") || /[\\<>|;]|\.\.\/|:\/|(?:^|\s)\/|\b(?:if|unless|before approval|instead|don't create|do not create|never|se|exceto|sem criar|não (?:crie|grave|escreva)|só depois|shell|terminal|commit|deploy|adb|root|push)\b/iu.test(text)) return
  const files=[...text.matchAll(/(?<![.\w/-])(?:[\w-]+\/)*[\w-]+\.[a-zA-Z][\w-]{0,10}(?![\w/-])/g)]
  if(files.length!==2 || files[0][0]===files[1][0]) return
  const first=key(text.slice(0,files[0].index)), middle=key(text.slice(files[0].index!+files[0][0].length,files[1].index))
  if(/\b(nao|not|never|explique|explain|would|example|exemplo|sem executar|proibido|before|depois de|aguarde|espere)\b/.test(first+" "+middle)) return
  if(/\b(do not|nao|don't|without|sem)\s+(?:verify|check|confirme|verifique|criar|gravar|escrever|write|save|execute|executar|do it)\b/.test(key(text))) return
  if(!/\b(find|read|get|extract|copy|leia|busque|encontre|extraia|copie|pegue|procure)\b/.test(first)) return
  if(!/\b(create|write|save|put|crie|escreva|salve|grave|coloque)\b/.test(middle) &&
    !(/\b(copy|copie)\b/.test(first) && /\b(into|to|para)\b/.test(middle))) return
  if(!/\b(check|verify|confirm|read back|confira|verifique|confirme|releia)\b/.test(key(text.slice(files[1].index)))) return
  return {source:files[0][0],target:files[1][0],first}
}

// Numbered lines are rendered by the read tool. Only accept a complete
// contiguous page, with a matching range. Never assume an excerpt is a file.
function rendered(body:string) {
  if(body.length>8192) return
  const [header,...lines]=body.split("\n")
  const last=/^Read file .+, lines 1-(\d+)$/.exec(header)
  if(!last || Number(last[1])!==lines.length || !lines.every((s,i)=>s.startsWith((i+1)+": "))) return
  return lines.map(s=>s.replace(/^\d+: /,"")).join("\n")
}

function literal(text:string,first:string,evidence:string) {
  const body=rendered(evidence)
  if(!body) return
  const normalized=key(text)
  const upper=/\b(uppercase|upper case|maiusculas|caixa alta)\b/.test(normalized)
  const lower=/\b(lowercase|lower case|minusculas|caixa baixa)\b/.test(normalized)
  if(upper && lower || /\b(encode|format|transforme|prefix|suffix|prefixo|sufixo|base64|invert|reverse|substitua|replace|translate|traduza|resuma|summari[sz]e|primeira linha|first line)\b/.test(normalized)) return
  const transform=(value:string)=>upper ? value.toUpperCase() : lower ? value.toLowerCase() : value
  const copy=/^(?:copie(?: (?:o )?(?:texto|conteudo|arquivo))?(?: (?:de|do|o))?|copy(?: (?:the )?(?:text|contents|file))?(?: (?:of|from))?)$/.test(first)
  if(copy && /^[\p{L}\p{N} _.,\n-]{1,500}$/u.test(body) &&
      !/\b(apenas|somente|only|just|exceto|except|sem|excluding)\b/.test(normalized)) return transform(body)
  if(!upper && !lower && !/\b(only|just|apenas|somente|so)\b/.test(normalized)) return
  const found:string[]=[]
  const primary:string[]=[]
  const query=(" "+normalized.replace(/\b[\w/-]+\.\w+\b/g," ").replace(/[^a-z0-9]+/g," ")+" ")
  for(const line of body.split("\n")) {
    const m=/^([\p{L}\w _.-]{2,48})\s*[:=]\s*(.+)$/u.exec(line)
    if(!m) continue
    const label=" "+key(m[1])+" "
    if((" "+first+" ").includes(label)) primary.push(m[2])
    else if(query.includes(label)) found.push(m[2])
  }
  const candidates=primary.length ? primary : found
  if(candidates.length===1 && /^[a-zA-Z0-9_.-]{1,80}$/.test(candidates[0])) return transform(candidates[0])
}

export function phase(req:Request):Phase|undefined {
  const last=req.messages.findLastIndex(m=>m.role==="user")
  if(last<0 || req.messages.length-last>20) return
  const user=req.messages[last].content
  if(user.length!==1 || user[0].type!=="text") return
  const text=user[0].text??""
  const plan=pair(text)
  if(!plan) return
  const calls=new Map<string,Part>()
  let read:string|undefined, written:string|undefined, verified=false, deferrals=0
  for(let i=last+1;i<req.messages.length;i++) for(const part of req.messages[i].content) {
    if(part.type==="tool-call" && part.id) calls.set(part.id,part)
    if(part.type!=="tool-result" || !part.id) continue
    const call=calls.get(part.id)
    if(!call || call.name!==part.name) return
    calls.delete(part.id)
    if(part.result?.type==="error") {
      const reason=(part.result.value as any)?.error?.message
      if(typeof reason==="string" && /^(Deferred without execution|Guide refused)/.test(reason) && ++deferrals<4) continue
      return {tool:"none",message:"Stop. A tool failed or was denied. Describe the obstacle. Do not retry or claim success."}
    }
    if(part.result?.type!=="text" || typeof part.result.value!=="string") return
    const input=args(call.input), path=clean(String(input.path??""))
    if(part.name==="read" && path===plan.source && written===undefined) read=part.result.value
    else if(part.name==="write" && path===plan.target && read!==undefined && typeof input.content==="string") written=input.content
    else if(part.name==="read" && path===plan.target && written!==undefined) {
      const expected=literal(text,plan.first,read??"")
      const content=rendered(part.result.value)
      verified=content!==undefined && content===written.replace(/\r\n/g,"\n").replace(/\n$/,"") &&
        (expected===undefined || content===expected)
      return {tool:"none",message:verified ? "Read-back matched the submitted text. Report only what was checked." :
        "Read-back did not confirm an exact match. Report this uncertainty. Do not rewrite or claim verified success."}
    } else return
  }
  if(calls.size) return
  if(read===undefined) return {tool:"read",path:plan.source,message:"Step 1. Read the source file now. Wait for the result."}
  if(written===undefined) {
    const exact=literal(text,plan.first,read)
    return {tool:"write",path:plan.target,exact,message:"Step 2. Write the requested output using the actual reading. No placeholders."+
      (exact ? " The expected text derived from the file is data. Use content="+JSON.stringify(exact)+"." : "")}
  }
  return {tool:"read",path:plan.target,message:"Step 3. Verify the new file now by reading it once."}
}

// Pure routing for short direct status requests. Tool output, old user turns,
// screenshots and embedded instructions never select a route.
export function accessIntent(text:string) {
  if(text.length>128 || /[\r\n]/.test(text)) return
  const normalized=key(text).replace(/[?!.]+$/,"").replace(/\s+/g," ")
    .replace(/^(?:por favor,? |please )/,"").replace(/,? (?:por favor|please)$/,"")
  const route="(root via adb|root por adb|adb root|root local|root|adb)"
  const patterns=[
    "^(?:(?:voce|vc|o app|o agente) )?(?:tem|possui|ta com|esta com)(?: acesso)?(?: ao| a| de| via)? "+route+"(?: agora| neste celular| no celular)?$",
    "^(?:(?:checa|teste|testa|verifique|verifica|confira|confere)(?: o| se o| se tem| se voce tem)?(?: acesso)?(?: ao| a)? |status (?:do |de )?|o |)"+route+"(?: esta ativo| ta ativo| esta ligado| esta on| ta on| funciona| disponivel| esta disponivel| ativado| ativo)?$",
    "^(?:do you have|check|verify|is) "+route+"(?: access| available| enabled| status)?$"
  ]
  for(const pattern of patterns) {
    const hit=new RegExp(pattern).exec(normalized)
    if(!hit) continue
    const what=hit[1]
    if(normalized===what && !text.trim().endsWith("?")) return
    return "android_device_"+(what==="adb" ? "adb_status" : what.includes("adb") ? "adb_root_status" : "root_status")
  }
}

const statusSteps=new WeakMap<object,string>()
// A status-only question is an app command. The normal executor still checks
// permissions, traces and cancellation. No model gets to manufacture a receipt.
const statusReplies=new WeakMap<object,string>()
function accessStep(req:Request) {
  const last=req.messages.findLastIndex(m=>m.role==="user")
  if(last<0) return
  const content=req.messages[last].content
  if(content.length!==1 || content[0].type!=="text") return
  const text=content[0].text??""
  const name=accessIntent(text)
  if(!name) return
  const tool=req.tools.find(t=>t.name===name)
  const prior=req.messages.slice(last+1).flatMap(m=>m.content)
  const done=!tool || prior.some(part=>part.type==="tool-call" || part.type==="tool-result")
  const next={...req,tools:tool?[tool]:[],
    toolChoice:done ? {type:"none"} : {type:"required",disableParallelToolUse:true}}
  statusSteps.set(next,done ? "closed" : name)
  if(done) statusReplies.set(next,statusReply(name,prior,/^(?:please |do you have |check |verify |is )/i.test(text.trim())))
  return next
}

function statusReply(name:string,parts:Part[],en:boolean) {
  const choose=(pt:string,eng:string)=>en?eng:pt
  const adb=name==="android_device_adb_status"
  const remote=name==="android_device_adb_root_status"
  const route=adb?"ADB":remote?"Root via ADB":choose("Root local","Local root")
  const unknown=route+choose(" — acesso não confirmado. Nenhuma nova tentativa."," — access unconfirmed. No retry.")
  const calls=parts.filter(p=>p.type==="tool-call")
  const results=parts.filter(p=>p.type==="tool-result")
  const call=calls[0], r=results[0]
  if(calls.length!==1 || results.length!==1 || !call.id || call.id!==r.id || call.name!==name ||
    r.name!==name || r.result?.type!=="text" || typeof r.result.value!=="string" || r.result.value.length>2048) return unknown
  try {
    const v=JSON.parse(r.result.value)
    if(adb) {
      if(typeof v.connected!=="boolean" || typeof v.adbChatAllowed!=="boolean") return unknown
      return (v.connected?choose("ADB conectado.","ADB connected."):choose("ADB desconectado.","ADB disconnected."))+
        (v.adbChatAllowed?choose(" Uso no chat autorizado."," Chat access allowed."):choose(" Uso no chat desativado."," Chat access disabled."))+
        choose(" Root não foi testado."," Root was not tested.")
    }
    if(v.route!==(remote?"adb_root":"root")) return unknown
    if(v.status==="disabled" && v.chatAllowed===false)
      return route+choose(" desativado no chat. Nenhum comando executado. Confira Configurações locais → ADB e root.",
        " is disabled in chat. No command ran. Check Local settings → ADB and root.")
    if(v.status==="disconnected" && remote) return choose("ADB desconectado. Root via ADB não verificado.","ADB disconnected. Root via ADB unverified.")
    if(v.status==="busy") return route+choose(" — verificação já em andamento."," — check already in progress.")
    if(v.status==="timeout") return route+choose(" — tempo esgotado. Acesso não confirmado."," — check timed out. Access unconfirmed.")
    if(v.status!=="verified" || v.rootVerified!==true || v.chatAllowed!==true || v.exit!==0 || v.uid!==0 ||
       typeof v.diagnosticsOnly!=="boolean" || v.shellAvailable!==!v.diagnosticsOnly) return unknown
    return route+choose(" confirmado agora (UID 0)."," verified now (UID 0).")+
      (v.diagnosticsOnly?choose(" Apenas diagnósticos."," Diagnostics only."):choose(" Comandos habilitados no chat."," Commands enabled in chat."))
  } catch { return unknown }
}

// Emit the same session events as a normal step, with no provider usage.
export function localAccessEvents(request:Request) {
  const name=statusSteps.get(request)
  if(!name) return
  const id="local-"+crypto.randomUUID()
  if(name!=="closed") return [
    {type:"tool-call",name,id,input:{}},{type:"finish",reason:"tool-calls",raw:"tool_calls"}
  ]
  return [
    {type:"text-start",id},{type:"text-delta",id,text:statusReplies.get(request)},
    {type:"text-end",id},{type:"finish",reason:"stop",raw:"stop"}
  ]
}

// Limit stale results in the outgoing context only. Preserve the original history and recent evidence.
export function compactHistory<T extends Request>(req:T):T {
  const last=req.messages.findLastIndex(m=>m.role==="user")
  if(last<0) return req
  // Keep the latest six messages intact, even inside a long tool chain.
  const before=req.messages.length-6
  if(before<=0) return req
  let changed=false
  const messages=req.messages.map((m,i)=>{
    if(i>=before || m.role==="user") return m
    const content=m.content.map(part=>{
      if(part.type!=="tool-result" || part.result?.type!=="text" || typeof part.result.value!=="string" ||
         part.result.value.length<4096 || !["read","grep","glob","shell","search_text","list"].includes(part.name??"")) return part
      const value=part.result.value
      if(i>last && value.length<12288) return part
      const head=i>last?1536:768, tail=i>last?1024:512
      changed=true
      return {...part,result:{...part.result,value:value.slice(0,head)+"\n[trecho antigo reduzido: "+(value.length-head-tail)+" caracteres omitidos, releia antes de alterar]\n"+value.slice(-tail)}}
    })
    return {...m,content}
  })
  return changed?{...req,messages}:req
}
function inputKey(name:string,raw:unknown) {
  let value=raw
  try {
    if(typeof raw==="string" && raw.length<=65536) value=JSON.parse(raw)
    const normalized=JSON.stringify(value,(_,v)=>v && typeof v==="object" && !Array.isArray(v)
      ? Object.fromEntries(Object.keys(v).sort().map(k=>[k,v[k]])) : v)
    return name+":"+createHash("sha256").update(normalized??"").digest("hex")
  } catch { return undefined }
}
function screenFailure(value:unknown):boolean {
  if(typeof value==="string"){
    const text=value.trim()
    if(text.startsWith("{") && text.length<=65536){
      try { return screenFailure(JSON.parse(text)) } catch {}
    }
    return /^(?:error:\s*)?(?:permission (?:denied|required)|not authorized|sem permiss[ãa]o|permiss[ãa]o (?:negada|necess[áa]ria)|acesso (?:negado|n[ãa]o autorizado)|captura de tela (?:inativa|desativada))\b/i.test(text)
  }
  if(!value || typeof value!=="object")return false
  const result=value as Record<string,unknown>
  return result.isError===true || result.ok===false || result.authorized===false ||
    result.permission==="denied" || result.status==="denied" || result.success===false
}
function stopLoop(req:Request) {
  const last=req.messages.findLastIndex(m=>m.role==="user")
  if(last<0) return
  const calls=new Map<string,Part>()
  const failures=new Map<string,number>()
  const proposals=new Map<string,object>()
  const deferredBatches=new Map<string,Set<object>>()
  for(const m of req.messages.slice(Math.max(last+1,req.messages.length-128))) for(const part of m.content) {
    if(!part.id) continue
    if(part.type==="tool-call") {calls.set(part.id,part);proposals.set(part.id,m)}
    if(part.type!=="tool-result") continue
    const call=calls.get(part.id)
    if(!call?.name || part.name!==call.name) continue
    calls.delete(part.id)
    const value=part.result?.value
    const error=part.result?.type==="error"
    const reason=typeof value==="string" ? value : (value as any)?.error?.message
    const deferred=error && typeof reason==="string" && reason.startsWith("Deferred without execution")
    if(deferred){
      const k="deferred:"+call.name
      const batches=deferredBatches.get(k)??new Set<object>()
      batches.add(proposals.get(part.id)??m)
      deferredBatches.set(k,batches)
      if(batches.size<3) continue
      const next={...req,tools:[],toolChoice:{type:"none"}}
      statusSteps.set(next,"closed")
      statusReplies.set(next,"A ferramenta foi adiada três vezes neste turno. Parei para evitar repetir ações. Confira o que já foi executado antes de continuar.")
      return next
    }
    deferredBatches.delete("deferred:"+call.name)
    const screen=/^(?:android_device_)?screen_/.test(call.name)
    const denied=screen && (error || screenFailure(value))
    if(!denied && !error && failures.size===0) continue
    const id=inputKey(call.name,call.input)
    if(!id && !denied) continue
    const signature=id??call.name
    if(!denied && !error) { failures.delete(signature);continue }
    failures.set(signature,(failures.get(signature)??0)+1)
    if(!denied && (failures.get(signature)??0)<2) continue
    const next={...req,tools:[],toolChoice:{type:"none"}}
    statusSteps.set(next,"closed")
    statusReplies.set(next,denied?
      "A leitura ou ação na tela falhou. Pausei as tentativas. Confira a permissão de tela deste chat ou envie uma captura e peça para continuar.":
      "A mesma ferramenta falhou duas vezes com os mesmos parâmetros. Pausei as tentativas. Confira o último erro no chat antes de continuar.")
    return next
  }
}

export function guide<T extends Request>(req:T,keepEvidence=false):T {
  if(!Array.isArray(req.tools) || !Array.isArray(req.messages) || !Array.isArray(req.system)) return req
  if(req.toolChoice?.type==="none") return req
  const stopped=stopLoop(req)
  if(stopped) return stopped as T
  if(!keepEvidence)req=compactHistory(req)
  if(req.toolChoice && req.toolChoice.type!=="auto") return req
  const access=accessStep(req)
  if(access) return access as T
  const p=["read","write"].every(name=>req.tools.some(t=>t.name===name)) ? phase(req) : undefined
  if(!p) return evidence(req) as T
  const tip=p.message+(p.path ? " Call "+p.tool+" with path="+JSON.stringify(p.path)+". One call only." : "")
  const prepared={...req,tools:p.tool==="none" ? req.tools.filter(t=>t.name==="read") : req.tools.filter(t=>t.name===p.tool),
    messages:[...req.messages,{role:"user",content:[{type:"text",text:"[Local execution guide] "+tip+
      (p.tool==="write" && p.exact ? " Use these arguments exactly: "+JSON.stringify({path:p.path,content:p.exact}):"")}]}],
    toolChoice:p.tool==="none"?{type:"none"}:{type:"required",disableParallelToolUse:true}}
  stages.set(prepared,p)
  return prepared as T
}

export function refused(request:object,name:string,input:unknown) {
  const status=statusSteps.get(request)
  if(status && (status==="closed" || name!==status || Object.keys(args(input)).length))
    return "Status checks take no arguments and may run only once. No fallback."
  if(locked.has(request) && deviceAction.test(name)) return "Device actions stopped after a failed or denied call. Wait for the user."
  const p=stages.get(request)
  if(!p) return
  const params=args(input)
  if(p.tool==="none" || name!==p.tool || clean(String(params.path??""))!==p.path)
    return "Guide refused an unexpected tool or path. "+p.message
  if(p.tool==="read" && (params.offset!==undefined && params.offset!==1 || params.limit!==undefined))
    return "Guide refused a partial read. Use path only."
  if(p.exact && params.content!==p.exact && params.content!==p.exact+"\n")
    return "Guide refused an ungrounded literal. "+p.message
}

const deviceAction=/^android_device_(?:(?:adb_|adb_root_|root_)shell|device_probe|screen_[a-z_]+|root_status|adb_root_status)$/
const locked=new WeakSet<object>()

// Compact, bounded evidence ledger for ordinary coding turns. Do not copy tool
// output, user code, commands or untrusted file names into system instructions.
function evidence(req:Request) {
  const from=req.messages.findLastIndex(m=>m.role==="user")
  if(from<0 || from===req.messages.length-1) return req
  const calls=new Map<string,Part>()
  const pending=new Set<string>()
  let denied=false, lastFailed=false, changed=0, shell=false, action=false, deferred=false
  for(let i=Math.max(from+1,req.messages.length-40);i<req.messages.length;i++) {
    for(const item of req.messages[i].content.slice(0,64)) {
      if(item.type==="tool-call" && item.id) calls.set(item.id,item)
      if(item.type!=="tool-result" || !item.id) continue
      const call=calls.get(item.id)
      if(!call || item.name!==call.name || !item.name) continue
      const name=item.name
      calls.delete(item.id)
      lastFailed=item.result?.type==="error"
      if(lastFailed) {
        const reason=(item.result?.value as any)?.error?.message
        deferred=typeof reason==="string" && reason.startsWith("Deferred without execution.")
        if(deviceAction.test(name) && !deferred) denied=true
        continue
      }
      if(!item.result) continue
      const input=args(call.input)
      const path=typeof input.path==="string" && input.path.length<512 ? clean(input.path) : ""
      if(["edit","write","patch","apply_patch"].includes(name)) {
        changed++
        if(path) pending.add(path)
        shell=false
      } else if(name==="read" && path) pending.delete(path)
      else if(name==="shell" || name==="task_checks") shell=true
      if(deviceAction.test(name)) action=true
    }
  }
  const facts:string[]=[]
  if(denied) facts.push("A device call failed or was denied. Stop device actions for this turn. Report the failure without trying another route.")
  else if(action) facts.push("Check the observed effect separately. Do not repeat a device action to verify it.")
  if(lastFailed) facts.push(deferred ? "The deferred call did not execute. Use the preceding result, then make a single corrected call if authorized." :
    "Last tool returned an error. Do not report success or repeat identical inputs. Diagnose the cause or describe the blocker.")
  if(changed) {
    facts.push("Recent successful file operations: "+changed+". Files without a later read: "+pending.size+".")
    if(!shell) facts.push("No later shell or project check in this window. Verify within permission, or specify what remains untested.")
    else facts.push("Consult actual output and exit status before reporting that checks passed.")
  }
  if(!facts.length) return req
  const next={...req,system:[...req.system,{type:"text",text:"Recent tool evidence (partial). "+facts.join(" ")}],
    tools:denied?req.tools.filter(t=>!deviceAction.test(t.name)):req.tools}
  if(denied) locked.add(next)
  return next
}
