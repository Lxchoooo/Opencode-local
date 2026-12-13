// Fail the build on upstream drift instead of silently omitting a guard.
export function patch(file: string, source: string) {
  function replace(anchor: string, next: string) {
    if (source.split(anchor).length !== 2) throw Error("Android port: unexpected "+file+" near "+anchor)
    source = source.replace(anchor, () => next)
  }
  if (file.endsWith("/environment/local.ts")) {
    source = 'import { safeWrite } from '+JSON.stringify(import.meta.dir+"/guard.ts")+'\n'+source
    replace("await fs.writeFile(value, bytes)", "await safeWrite(value, bytes)")
  } else if (file.endsWith("/tool/plugin/edit.ts")) {
    source = 'import { checks } from '+JSON.stringify(import.meta.dir+"/checks.ts")+'\nimport { FileAccess } from "../../file-access.js"\nimport { analyze } from '+JSON.stringify(import.meta.dir+"/intelligence.ts")+'\n'+source
    replace("    yield* ctx.tool",`
    const access = yield* FileAccess.Service
    yield* ctx.tool.transform(editor=>editor.add({
      name:"task_checks",options:{codemode:false},
      description:"For multi-step tasks register ordered verification steps before running Shell. Each id is unique, after lists earlier ids, command is the exact foreground shell command in the default workdir. Executes nothing. Use Shell normally, then call with {} to inspect evidence before claiming completion. Changes invalidate checks. To replace a plan supply its current plan id in replace.",
      input:Schema.Struct({replace:Schema.optionalKey(Schema.String),steps:Schema.optionalKey(Schema.Array(
        Schema.Struct({id:Schema.String,command:Schema.String,after:Schema.optionalKey(Schema.Array(Schema.String))}))) }),
      output:Schema.String,
      execute:(input,context)=>Effect.try({try:()=>({output:checks(context.sessionID,input)}),
        catch:e=>new ToolFailure({message:String(e)})})
    })).pipe(Effect.orDie)
    yield* ctx.tool.transform(editor => editor.add({
      name:"code_intel",
      options:{codemode:false},
      description:"TypeScript language service for JS, TS, JSX, TSX. List authorized files explicitly, primary first. Actions: symbols, map (import graph), diagnostics, definition, references, rename_local. Positions are one-based UTF-16 line/column. For rename_local pass newName and revision from a prior query. No external libraries loaded. Use skip for pages.",
      input:Schema.Struct({
        files:Schema.Array(Schema.String), action:Schema.String,
        line:Schema.optionalKey(Schema.Int), column:Schema.optionalKey(Schema.Int),
        newName:Schema.optionalKey(Schema.String), revision:Schema.optionalKey(Schema.String),
        skip:Schema.optionalKey(Schema.Int)
      }),
      output:Schema.String,
      execute:(input,context)=>Effect.gen(function*(){
        if(input.files.length<1 || input.files.length>100 || (input.skip??0)<0)
          return yield* new ToolFailure({message:"Escolha entre 1 e 100 fontes e um deslocamento não negativo"})
        const sources=[]
        const targets=[]
        let remaining=4*1024*1024
        for(const file of input.files){
          const target=yield* access.authorizeRead(file,context)
          if(!/\\.[cm]?[jt]sx?$/i.test(target.absolute) || !target.environment.local || targets.some(t=>t.absolute===target.absolute))
            return yield* new ToolFailure({message:"Selecione fontes JS/TS locais sem repetição"})
          const data=yield* target.environment.files.read(target.absolute,{offset:0,length:remaining+1})
          if(data.bytes.length>remaining || data.info.size!==data.bytes.length)
            return yield* new ToolFailure({message:"Reduza o conjunto de análise para 4 MiB ou menos."})
          remaining-=data.bytes.length
          const text=yield* Effect.try({try:()=>new TextDecoder("utf-8",{fatal:true}).decode(data.bytes),
            catch:()=>new ToolFailure({message:"Arquivo não é UTF-8"})})
          targets.push(target)
          sources.push({file:target.absolute,text})
        }
        const report=yield* Effect.tryPromise({try:async()=>analyze(sources,input,(await import("oc-pinned-typescript")).default),catch:e=>new ToolFailure({message:String(e)})})
        if(report.replacement===undefined) return {output:report.output}
        const target=yield* fileWrite.target(input.files[0],context)
        if(target.absolute!==targets[0].absolute) return yield* new ToolFailure({message:"Destino alterado"})
        const before=sources[0].text
        const diff=fileDiff(target.resource,before,report.replacement)
        yield* fileWrite.authorize(target,context,diff)
        const read=()=>FileMutation.readEditableText(target.environment.files,target.absolute)
        const current=yield* read()
        if(current.bom || current.text!==before) return yield* new ToolFailure({message:"Conflito de revisão após autorização"})
        const result=yield* fileWrite.commit(target,report.replacement)
        const actual=(yield* read()).text
        if(actual!==(result.formatted??report.replacement))
          return yield* new ToolFailure({message:"Arquivo divergente após gravação. Releia antes de prosseguir."})
        return {output:report.output,metadata:{files:[fileDiff(target.resource,before,actual)]}}
      }).pipe(fileMutation.withLock(input.files),Effect.mapError(toolFailure("Falha ao analisar código")))
    })).pipe(Effect.orDie)
    yield* ctx.tool`)
    replace("If there is no exact match, the edit retries while ignoring typographic quote, dash, and space variants, then trailing whitespace on each line.", "Only exact matches are accepted, with line ending normalization.")
    replace("const found = exact.length > 0 ? exact : unicode.length > 0 ? unicode : trailing","const found = exact")
    replace("const result = yield* fileWrite.commit(target, replaced)",`
      const reread = yield* FileMutation.readEditableText(target.environment.files, target.absolute)
      if (reread.text !== source || reread.bom !== original.bom)
        return yield* new ToolFailure({message:"Conflito após a autorização. Releia o arquivo antes de editar."})
      const result = yield* fileWrite.commit(target, replaced)`)
  } else if (file.endsWith("/tool/runtime.ts")) {
    source = 'import { begin } from '+JSON.stringify(import.meta.dir+"/checks.ts")+'\nimport { attempt } from '+JSON.stringify(import.meta.dir+"/analysis.ts")+'\n'+source
    replace("const result = yield* tool.execute(decoded, context).pipe(Effect.mapError(settleError))",`
      const retry = attempt(context.sessionID,effectiveName(tool),decoded)
      if (retry.blocked) return yield* new Tool.Error({message:"Falhas repetidas na mesma operação. Inspecione a causa ou altere a entrada antes de tentar novamente."})
      const record=yield* Effect.try({try:()=>begin(context.sessionID,effectiveName(tool),decoded),catch:settleError})
      const result = yield* tool.execute(decoded,context).pipe(
        Effect.onExit(exit=>Effect.sync(()=>{try{record?.(exit._tag==="Success"?exit.value.output:undefined)}catch{console.error("Falha ao atualizar verificações")}})),
        Effect.mapError(settleError),
        Effect.tapError(() => Effect.sync(() => retry.fail())))
      if(effectiveName(tool)==="shell" && result.output?.exitCode!=null && result.output.exitCode!==0) retry.fail()
      else retry.pass()`)
  } else if (file.endsWith("/tool/plugin/read.ts")) {
    source = 'import { inspect } from '+JSON.stringify(import.meta.dir+"/analysis.ts")+'\n'+source
    replace("const LocationInput = Schema.Struct({",`const LocationInput = Schema.Struct({
      inspect: Schema.optionalKey(Schema.String).annotate({description:"Optional lexical analysis of this page only: outline, imports, duplicates, or references Name. Keep offset for pagination. Omit for raw content."}),`)
    replace("return Effect.succeed({\n                  output: toOutput(result.output),",`
      if (input.inspect && !page) return Effect.fail(new ToolFailure({message:"A análise requer um arquivo de texto."}))
      let analysis
      if (input.inspect && page) {
        try { analysis=inspect(page,input.inspect) }
        catch(error) { return Effect.fail(new ToolFailure({message:String(error)})) }
      }
      return Effect.succeed({
        output: toOutput(analysis ? {...page,content:analysis} : result.output),`)
    replace("content: toModelContent(result.path,", "content: analysis ?? toModelContent(result.path,")
  } else if (file.endsWith("/tool/plugin/grep.ts") || file.endsWith("/tool/plugin/glob.ts")) {
    replace("export const Input = Schema.Struct({",`export const Input = Schema.Struct({
      skip: Schema.optionalKey(Schema.Int.check(Schema.isBetween({minimum:0,maximum:2000}))).annotate({description:"Skip this many results for pagination, 0 to 2000. Narrow the directory or pattern for deeper searches."}),`)
    replace("ToolSearch.bounded(input.limit ?? FileSystem.DEFAULT_SEARCH_LIMIT,", "ToolSearch.bounded((input.skip ?? 0)+(input.limit ?? FileSystem.DEFAULT_SEARCH_LIMIT),")
    replace("result.items.map(", "result.items.slice(input.skip ?? 0).map(")
  } else if (file.endsWith("/tool/plugin/patch.ts")) {
    replace("const patchFiles = prepared.map",`
      const previous = new Map()
      const snapshot = (target:any) => FileMutation.readOptionalText(target.environment.files,target.absolute).pipe(
        Effect.map(value => value ? Bom.join(value.text,value.bom) : null),
        Effect.mapError(error => fail("Falha ao conferir "+target.resource,error)))
      for (const change of prepared) {
        const key = FileAccess.key(change.target)
        if (!previous.has(key)) {
          const content = yield* snapshot(change.target)
          if (change.type==="add" ? content!==null : content===null || Bom.split(content).text!==change.before)
            return yield* new ToolFailure({message:"Conflito no patch: "+change.target.resource})
          previous.set(key,{target:change.target,content})
        }
        if (change.moveTarget) {
          const dest = change.moveTarget
          if (yield* snapshot(dest).pipe(Effect.map(v=>v!==null))) return yield* new ToolFailure({message:"Destino já existe: "+dest.resource})
          previous.set(FileAccess.key(dest),{target:dest,content:null})
        }
      }
      const patchFiles = prepared.map`)
    replace("yield* Effect.forEach(\n                prepared,",`
      for (const {target,content} of previous.values()) {
        if ((yield* snapshot(target))!==content) return yield* new ToolFailure({message:"Arquivo alterado após confirmação: "+target.resource})
      }
      const touched = new Map()
      yield* Effect.forEach(
                prepared,`)
    replace("completed.push(target.resource)",`
      touched.set(FileAccess.key(target),change.type==="delete" ? null : change.content)
      if (moveTarget) touched.set(FileAccess.key(change.target),null)
      completed.push(target.resource)`)
    replace("              )\n              const formatted = new Map<string, string>()",`
      ).pipe(Effect.catch(error => Effect.gen(function* () {
        const unresolved = []
        for (const [key, expected] of [...touched].reverse()) {
          const {target,content}=previous.get(key)
          const restored = yield* Effect.gen(function* () {
            if ((yield* snapshot(target))!==expected) return false
            if (content===null) yield* target.environment.files.remove(target.absolute)
            else yield* target.environment.files.write(target.absolute,new TextEncoder().encode(content))
            return (yield* snapshot(target))===content
          }).pipe(Effect.orElseSucceed(()=>false))
          if (!restored) unresolved.push(target.resource)
        }
        return yield* new ToolFailure({message:error.message+" · Reversão de operações concluídas: "+(unresolved.length ? "verifique "+unresolved.join(", ") : touched.size+" restauradas")})
      })))
      const formatted = new Map<string, string>()`)
  } else if (file.endsWith("/file-write.ts")) {
    replace("return yield* commit(resolved, input.content)",`
      const again = yield* FileMutation.readOptionalText(resolved.environment.files, resolved.absolute)
      if (current?.text !== again?.text || current?.bom !== again?.bom)
        return yield* new Environment.Failed({path: resolved.absolute, cause: new Error("Conflito após a autorização. Releia o arquivo.")})
      return yield* commit(resolved, input.content)`)
  }
  return source
}
