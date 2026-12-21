import fs from "node:fs/promises"
import path from "node:path"
import { createHash, randomUUID } from "node:crypto"
import { createReadStream } from "node:fs"
import { currentEffort } from "./effort"

export async function digest(file: string) {
  const hash = createHash("sha256")
  for await (const chunk of createReadStream(file)) hash.update(chunk)
  return hash.digest("hex")
}
async function revision(file: string) {
  const s = await fs.lstat(file, { bigint: true }).catch(e => {
    if (e.code !== "ENOENT") throw e
  })
  if (!s) return
  if (!s.isFile() || s.nlink !== 1n) throw Error("Destino não é arquivo regular independente")
  return { key: [s.dev,s.ino,s.size,s.mtimeNs,s.ctimeNs].join(":"), mode: Number(s.mode & 0o777n) }
}

// Per-process exclusion spans revision reads, staging, publication and the
// final checksum. A queued retry could overwrite a user's newer edit.
const publishing = new Set<string>()
type WriteMode = string | { expectedRevision: string | null, restoreMode?: number }
export async function safeWrite(file: string, bytes: Uint8Array,
  mode: WriteMode = process.env.OC_STRATEGY ?? "Deep") {
  const parent = await fs.realpath(path.dirname(file))
  const target = path.join(parent, path.basename(file))
  if (publishing.has(target)) throw Error("Gravação simultânea recusada. Releia o arquivo antes de tentar novamente.")
  publishing.add(target)
  try {
    await publish(target, bytes, mode)
  } finally {
    publishing.delete(target)
  }
}

// Same-volume staging. A new file is installed without overwriting a racing creator.
async function publish(file: string, bytes: Uint8Array, mode: WriteMode) {
  const recovery = typeof mode === "object" ? mode : undefined
  const effort = currentEffort(typeof mode === "string" ? mode : undefined)
  const before = await revision(file)
  if (recovery && recovery.expectedRevision !== (before?.key ?? null)) throw Error("Conflito de revisão durante o restauro")
  const staged = path.join(path.dirname(file), ".oc-"+randomUUID())
  const hash = createHash("sha256").update(bytes).digest("hex")
  const handle = await fs.open(staged, "wx", 0o600)
  try {
    try {
      await handle.writeFile(bytes)
      const permissions = recovery?.restoreMode ?? before?.mode
      if (permissions !== undefined) await handle.chmod(permissions)
      await handle.sync()
    } finally { await handle.close() }
    if (await digest(staged) !== hash) throw Error("Falha de integridade antes da gravação")
    if (!recovery && effort === "thorough" && file.endsWith(".json") && bytes.length <= 4*1024*1024 && !file.endsWith("tsconfig.json")) {
      JSON.parse(new TextDecoder().decode(bytes))
    }
    if (before && process.env.OC_RECOVERY && file.startsWith(path.dirname(process.env.OC_RECOVERY)+"/projects/")) {
      const dir = process.env.OC_RECOVERY
      await fs.mkdir(dir,{recursive:true,mode:0o700})
      const id = createHash("sha256").update(path.relative(path.dirname(dir),file)).digest("hex")+".previous"
      const backup = path.join(dir,id)
      const copy = backup+"."+randomUUID()
      try {
        await fs.copyFile(file,copy,1)
        if (await digest(copy) !== await digest(file)) throw Error("Backup divergente")
        await fs.rename(copy,backup)
      } finally { await fs.unlink(copy).catch(()=>{}) }
    }
    if ((await revision(file))?.key !== before?.key) throw Error("Conflito durante a gravação. Releia o arquivo.")
    if (before) await fs.rename(staged,file)
    else {
      try { await fs.link(staged,file) }
      catch (e:any) {
        if (!["EPERM","ENOSYS","EOPNOTSUPP","EXDEV","EACCES"].includes(e.code)) throw e
        // Android shared storage may disallow hard links.
        await fs.copyFile(staged,file,1)
      }
    }
    if (await digest(file) !== hash) throw Error("O destino mudou após a gravação")
  } finally { await fs.unlink(staged).catch(()=>{}) }
}
