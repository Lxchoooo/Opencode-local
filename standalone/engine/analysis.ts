import {createHash} from "node:crypto"

// Lexical inspection of an already authorized page. Never reads a second path.
export function inspect(page: {content:string,offset:number,next?:number}, query:string) {
  const match = /^(outline|imports|duplicates|references)(?: ([$\p{L}_][$\p{L}\p{N}_]*))?$/u.exec(query.trim())
  if (!match || (match[1]==="references") !== !!match[2]) throw Error("Use outline, imports, duplicates ou references Nome")
  const seen = new Map<string,number>()
  const result:string[] = []
  const lines = page.content.split("\n")
  for (const [i,line] of lines.entries()) {
    const n = page.offset+i
    const text = line.trim()
    if (match[1]==="duplicates") {
      if (text.length < 24) continue
      const previous = seen.get(text)
      seen.set(text,n)
      if (previous) result.push(n+" = "+previous)
      continue
    }
    if (match[1]==="outline" && !/\b(?:fun|def|class|interface|enum|record|struct|trait|function|object|fn|type|protocol)\s+[$\p{L}_]|^(?:public|private|protected)\s+[\w<>\[\] ]+\s+\w+\s*\(/u.test(text)) continue
    if (match[1]==="imports" && !/^(?:import\b|from\b|use\b|#include|require\(|export .* from )/.test(text)) continue
    if (match[1]==="references" && !text.match(/[$\p{L}_][$\p{L}\p{N}_]*/gu)?.includes(match[2]!)) continue
    result.push(n+" "+text.slice(0,320))
  }
  return ["Análise lexical da página "+page.offset+" · "+result.length+" ocorrência(s)",...result,
    ...(page.next ? ["Continue com offset="+page.next] : [])].join("\n")
}

const attempts = new Map<string,{key:string,count:number,until:number}>()
export function attempt(session:string, name:string, args:unknown, mode = process.env.OC_STRATEGY) {
  const key = createHash("sha256").update(name).update(JSON.stringify(args) ?? "").digest("hex")
  const previous = attempts.get(session)
  const now = Date.now()
  const count = previous?.key===key && previous.until>now ? previous.count : 0
  return {
    blocked: count >= (mode==="Max" ? 2 : mode==="Fast" ? 4 : 3),
    fail() {
      if (attempts.size>=256) attempts.delete(attempts.keys().next().value!)
      attempts.set(session,{key,count:count+1,until:Date.now()+60000})
    },
    pass() { attempts.delete(session) }
  }
}
