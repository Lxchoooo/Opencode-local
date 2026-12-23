import fs from "node:fs"

export type Effort = "light" | "standard" | "thorough"

export function currentEffort(legacy = process.env.OC_STRATEGY): Effort {
  const file = process.env.OC_HARNESS_EFFORT_FILE
  if (file) {
    try {
      const stats = fs.lstatSync(file)
      if (stats.isFile() && stats.size <= 16) {
        const value = fs.readFileSync(file, "utf8").trim()
        if (value === "light" || value === "standard" || value === "thorough") return value
      }
    } catch {
      // A missing setting uses the migrated default.
    }
  }
  return legacy === "Fast" ? "light" : legacy === "Max" ? "thorough" : "standard"
}

// Separate from provider reasoning effort. Missing managed settings fail low.
export function resourceBudget() {
  const file=process.env.OC_RESOURCE_LEVEL_FILE
  let id=process.env.OC_ANDROID_MANAGED==="1" || file ? "economy" : "wide"
  if(file) {
    try {
      const stat=fs.lstatSync(file)
      if(stat.isFile() && stat.size<=16) {
        const level=fs.readFileSync(file,"utf8").trim()
        if(["critical","economy","balanced","wide"].includes(level)) id=level
      }
    } catch { /* A restart may be replacing the file. */ }
  }
  const profile=id==="critical" ? [0,0,0,0] : id==="economy" ? [1024,32,64,3500] :
    id==="balanced" ? [2048,64,128,8000] : [4096,100,256,15000]
  return {id, sourceBytes:profile[0]*1024, files:profile[1], cacheChars:profile[2]*1024, ttl:profile[3]}
}

// One response may contain several calls. Keep observations reusable, but
// never guess an edit, the shell's output or the verification of a write.
// Inspired by the shared/exclusive dispatcher in openai/codex, tools/parallel.rs.
// Only explicitly independent observations can share a response. Unknown MCP
// calls are exclusive. Their side effects cannot be inferred from a tool name.
const shared=new Set(["search_text","read","glob","grep","list","project_brief","android_device_adb_status",
  "android_device_device_overview","android_device_research_web","android_device_research_wikipedia"])
export function allowBatchCall(earlier: readonly string[], next: string) {
  if (!earlier.length) return true
  if (earlier.every(name => name === next) && /^android_device_(github_action_wait|apklint_wait)$/.test(next)) return true
  if(!shared.has(next) || !earlier.every(name=>shared.has(name))) return false
  const level = resourceBudget().id
  return earlier.length < (level === "wide" ? 4 : level === "balanced" ? 2 : 1)
}

// One instance per provider step. Preserve call identity and the offered tool
// set, even if the device configuration changes while the provider streams.
export class ToolGate {
  private readonly offered:Set<string>
  private readonly calls=new Set<string>()
  private readonly issued:string[]=[]
  constructor(tools:readonly {name:string}[]) { this.offered=new Set(tools.map(t=>t.name)) }
  admit(id:string,name:string) {
    if(!id || this.calls.has(id)) return "Duplicate or missing call ID. Nothing executed."
    this.calls.add(id)
    if(!this.offered.has(name)) return "This tool was not offered for this step. Do not substitute a privileged operation."
    const permitted=allowBatchCall(this.issued,name)
    if(!permitted) return "Deferred without execution. Read the previous tool result first. If still needed, request this action alone in the next response. Verify writes in a later response."
    this.issued.push(name)
  }
}
