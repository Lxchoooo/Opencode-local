import fs from "node:fs"
import path from "node:path"

const scopes=new WeakMap<object,()=>string|undefined>()
export function scoped<T extends object>(req:T,cwd:()=>string|undefined):T {
  scopes.set(req,cwd)
  return req
}
export function scopeDirectory(req:object){return scopes.get(req)?.()}
// Keep the working directory valid. Each tool still handles its own access approvals.
export function workspaceRefusal(req:object,name:string,input:unknown) {
  const resolve=scopes.get(req)
  const fileTool=/^(read|glob|grep|shell|bash|terminal|list|write|edit|patch|apply_patch|search_text|symbol_index|patch_restore|patch_history|file_recovery|code_intel|task_checks)$/.test(name)
  const managed=process.env.OC_ANDROID_MANAGED==="1"
  const missing="Pasta do chat indisponível. Selecione uma pasta antes de continuar."
  if(!resolve) return managed && fileTool ? missing : undefined
  if(typeof input==="string"){
    try { input=JSON.parse(input) } catch { if(fileTool) return "Argumentos de arquivo inválidos.";return }
  }
  if(!input || typeof input!=="object" || Array.isArray(input)) return fileTool ? "Argumentos de arquivo inválidos." : undefined
  const cwd=resolve()
  if(!cwd) {
    if(managed && fileTool) return missing
    return
  }
  try { if(!path.isAbsolute(cwd) || fs.realpathSync(cwd)!==cwd) return missing } catch { return missing }
}
