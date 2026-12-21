import { Database } from "bun:sqlite"
import fs from "node:fs"
import path from "node:path"
import { createHash } from "node:crypto"

const sha=(text:string)=>createHash("sha256").update(text).digest("hex")
export function projectBrief(root:string) {
  const expected=process.env.OC_PROJECT_ROOT, file=process.env.OC_PROJECT_BRIEF
  if(!expected || !file || root!==expected || !path.isAbsolute(root)) return
  try {
    if(fs.realpathSync(root)!==root || fs.realpathSync(file)!==file) return
    const fd=fs.openSync(file,fs.constants.O_RDONLY|fs.constants.O_NOFOLLOW|fs.constants.O_NONBLOCK)
    try {
      const stat=fs.fstatSync(fd)
      if(!stat.isFile() || stat.nlink!==1 || !stat.size || stat.size>8192) return
      const buf=Buffer.alloc(stat.size)
      if(fs.readSync(fd,buf,0,buf.length,0)!==buf.length) return
      const notes=new TextDecoder("utf-8",{fatal:true}).decode(buf).trim()
      if(notes) return {notes, revision:sha(notes), updated:stat.mtimeMs}
    } finally {fs.closeSync(fd)}
  } catch { return }
}

type Source={file:string,text:string}
type Row={line:number,kind:string,name:string}
function outline(text:string) {
  const rows:Row[]=[]
  let line=0
  for(const m of text.matchAll(/^.*$/gm)) {
    line++
    const decl=/^\s*(?:(?:pub|static|open|internal|suspend|private|data|sealed|protected|public|final|async|export|default|abstract|override|inline|actual|external|const)\s+)*(class|fun|object|interface|struct|def|fn|enum|trait|type|typealias|function|impl)\s+([\p{L}_$][\p{L}_$\p{N}]*)/u.exec(m[0].slice(0,768))
    if(decl) rows.push({line,kind:decl[1],name:decl[2].slice(0,128)})
    if(rows.length>=256) break
  }
  return rows
}

// Only after FileAccess has authorized AND re-read every source. No lookup of
// symbols from a file outside the current request. Never store source or absolute paths.
export function symbolIndex(root:string,sources:Source[],symbol?:string,skip=0) {
  const dir=process.env.XDG_CACHE_HOME
  const rows:(Row&{file:string})[]=[]
  let count=0,hits=0,limited=false
  let db:Database|undefined
  try {
    if(dir && path.isAbsolute(dir)) {
      try {
        fs.mkdirSync(dir,{recursive:true,mode:0o700})
        const cache=path.join(dir,"oc-outline-v1.sqlite")
        if(!fs.existsSync(cache) || fs.realpathSync(cache)===cache) {
          db=new Database(cache)
          db.exec("PRAGMA cache_size=-256; PRAGMA max_page_count=1024; PRAGMA busy_timeout=30; CREATE TABLE IF NOT EXISTS entries(k TEXT PRIMARY KEY, hash TEXT, data TEXT, touched INTEGER)")
        }
      } catch {db?.close();db=undefined}
    }
    for(const src of sources) {
      const key=sha(JSON.stringify([root,src.file]))
      const revision=sha(src.text)
      let list:Row[]|undefined
      if(db) try {
        const cached=db.query("SELECT data FROM entries WHERE k=? AND hash=? AND length(data)<65536").get(key,revision) as {data:string}|null
        if(cached) {
          const found=JSON.parse(cached.data)
          if(Array.isArray(found) && found.length<=256 && found.every(r=>Number.isSafeInteger(r.line) && typeof r.name==="string" && typeof r.kind==="string")) {
            list=found; hits++
          }
        }
      } catch {}
      if(!list) {
        list=outline(src.text)
        const data=JSON.stringify(list)
        if(db && Buffer.byteLength(data)<65536) try {
          db.query("DELETE FROM entries WHERE k IN (SELECT k FROM entries ORDER BY touched DESC LIMIT -1 OFFSET 511)").run()
          db.query("INSERT OR REPLACE INTO entries VALUES (?,?,?,?)").run(key,revision,data,Date.now())
        } catch { /* cache pressure must never invalidate a fresh analysis */ }
      }
      if(list.length===256) limited=true
      for(const item of list) {
        if(symbol && item.name!==symbol) continue
        if(count++>=skip && rows.length<50) rows.push({file:src.file,line:item.line,name:item.name,kind:item.kind})
      }
    }
  } finally {db?.close()}
  return JSON.stringify({analysis:"lexical",semantic:false,count,hits,limited,rows,
    next:count>skip+rows.length?skip+rows.length:undefined,
    scope:"Esboço lexical de declarações nos arquivos autorizados. Não resolve tipos, escopos ou referências."})
}
