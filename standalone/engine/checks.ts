import fs from "node:fs"
import path from "node:path"
import { createHash, randomUUID } from "node:crypto"
import { currentEffort } from "./effort"

type Step = { id: string, command: string, after?: readonly string[] }
type State = "pending" | "running" | "passed" | "failed" | "interrupted" | "stale" | "unverified"
type Entry = {
  id: string, key: string, after: string[], state: State, exit?: number, at?: number,
  token?: string, owner?: string, revision?: string,
}
type Journal = { id: string, root?: string, steps: Entry[] }
type ShellResult = { exit?: number, signal?: string, killed?: string, timeout?: boolean }
const epoch = randomUUID()
const hash = (s: string) => createHash("sha256").update(s).digest("hex")
const ignored = new Set([".git", ".gradle", "node_modules", "build", "target"])
const maxEntries = 4096

function fingerprint(root: string) {
  const entries: string[] = []
  const thorough = currentEffort() === "thorough"
  const maxEntriesForEffort = thorough ? maxEntries * 2 : maxEntries
  let scanned = 0
  function scan(dir: string, depth = 0) {
    if (depth > 64 || fs.realpathSync(dir) !== dir) throw Error("Diretório de revisão mudou")
    const cursor = fs.opendirSync(dir)
    try {
      for (let child = cursor.readSync(); child; child = cursor.readSync()) {
        const file = path.join(dir, child.name)
        const stat = fs.lstatSync(file, { bigint: true })
        if (++scanned > maxEntriesForEffort) throw Error("Escopo excede o limite de revisão")
        if ((stat.isDirectory() || child.name === ".git") && ignored.has(child.name)) continue
        const relative = path.relative(root, file)
        entries.push(JSON.stringify([relative, stat.mode.toString(), stat.ino.toString(),
          ...(stat.isDirectory() ? [] : [stat.size, stat.mtimeNs, stat.ctimeNs].map(String))]))
        if (stat.isDirectory()) scan(file, depth + 1)
      }
    } finally { cursor.closeSync() }
  }
  try {
    if (root === path.parse(root).root || fs.realpathSync(root) !== root) return
    scan(root)
    return hash(entries.sort().join("\n"))
  } catch {
    return undefined
  }
}

function journal(session: string, stateHome: string) {
  const dir = path.join(stateHome, "oc-checks")
  const file = path.join(dir, hash(session) + ".json")
  function load(): Journal | undefined {
    try {
      if (fs.lstatSync(file).size > 65536) throw Error("Diário de verificações inválido")
      const data: Journal = JSON.parse(fs.readFileSync(file, "utf8"))
      for (const step of data.steps) {
        if ((step.state === "running" && step.owner !== epoch) || (step.state as string) === "background") {
          reset(step, "interrupted")
        }
      }
      return data
    } catch (error: any) {
      if (error.code !== "ENOENT") throw error
    }
  }
  function save(data: Journal) {
    fs.mkdirSync(dir, { recursive: true, mode: 0o700 })
    const tmp = file + "." + randomUUID()
    const fd = fs.openSync(tmp, "wx", 0o600)
    try {
      try { fs.writeFileSync(fd, JSON.stringify(data)); fs.fsyncSync(fd) }
      finally { fs.closeSync(fd) }
      fs.renameSync(tmp, file)
    } finally { fs.rmSync(tmp, { force: true }) }
  }
  return { load, save }
}

function reset(step: Entry, state: State = "pending") {
  step.state = state
  delete step.token
  delete step.owner
  delete step.revision
}

function ready(plan: Journal, entry: Entry) {
  return entry.after.every(id => plan.steps.some(step => step.id === id && step.state === "passed"))
}

function refresh(plan: Journal, revision?: string) {
  for (const step of plan.steps) {
    if (step.state === "passed" && (!revision || !step.revision)) reset(step, "unverified")
    else if (step.state === "passed" && revision !== step.revision) reset(step, "stale")
  }
}

function linkedSteps(input: readonly Step[]) {
  if (input.length < 1 || input.length > 32) throw Error("Escolha de uma a 32 verificações")
  const keys = new Set<string>()
  const byID = new Map<string, Entry>()
  for (const { id, command, after = [] } of input) {
    const key = hash(command)
    if (!/^[a-zA-Z0-9_-]{1,48}$/.test(id) || byID.has(id) || keys.has(key) ||
        !command.trim() || command.length > 8192 || after.length > 32) {
      throw Error("Etapa inválida ou duplicada")
    }
    keys.add(key)
    byID.set(id, { id, key, after: [...new Set(after)], state: "pending" })
  }
  const sorted: Entry[] = []
  const visited = new Set<string>()
  const visiting = new Set<string>()
  function visit(id: string) {
    if (visited.has(id)) return
    const step = byID.get(id)
    if (!step || visiting.has(id)) throw Error("Dependência inexistente ou cíclica")
    visiting.add(id)
    for (const dependency of step.after) visit(dependency)
    visiting.delete(id)
    visited.add(id)
    sorted.push(step)
  }
  for (const id of byID.keys()) visit(id)
  return sorted
}

export function checks(session: string, root: string, input: { steps?: readonly Step[], replace?: string }) {
  const stateHome = process.env.XDG_STATE_HOME
  if (!stateHome) throw Error("Diretório de estado indisponível")
  const store = journal(session, stateHome)
  let plan = store.load()
  if (input.steps) {
    if (plan && input.replace !== plan.id) throw Error("Plano já existente. Consulte sem steps e use replace com o ID atual.")
    plan = { id: randomUUID(), root, steps: linkedSteps(input.steps) }
  }
  if (plan) {
    refresh(plan, plan.root === root && plan.steps.some(step => step.state === "passed") ? fingerprint(root) : undefined)
    store.save(plan)
  }
  return JSON.stringify({
    plan: plan?.id,
    checksPassed: !!plan && plan.steps.every(step => step.state === "passed"),
    scope: "Revisão por metadados do diretório local desta sessão. Exclui .git, .gradle, node_modules, build e target; links não são seguidos. Mudanças além do escopo exigem validação própria.",
    steps: plan?.steps.map(step => ({
      id: step.id, after: step.after, state: step.state, ready: ready(plan!, step), exit: step.exit, at: step.at,
    })) ?? [],
  })
}

export function beginShell(session: string, root: string, command: string) {
  const stateHome = process.env.XDG_STATE_HOME
  if (!stateHome) return
  const store = journal(session, stateHome)
  const plan = store.load()
  if (!plan) return
  const step = plan.steps.find(step => step.key === hash(command))
  if (!step) return
  if (plan.root && plan.root !== root) throw Error("Plano pertence a outro diretório. Substitua o plano antes de executar.")
  plan.root ??= root
  const before = fingerprint(root)
  refresh(plan, before)
  if (!ready(plan, step)) {
    store.save(plan)
    throw Error("Dependências pendentes. Consulte task_checks antes de executar esta etapa.")
  }
  if (step.state === "running") throw Error("Esta verificação já está em execução.")
  const affected = new Set([step.id])
  for (const other of plan.steps) {
    if (!other.after.some(id => affected.has(id))) continue
    if (other.state === "running") throw Error("Uma verificação dependente ainda está em execução.")
    reset(other)
    affected.add(other.id)
  }
  reset(step, "running")
  delete step.at
  delete step.exit
  const token = randomUUID()
  step.token = token
  step.owner = epoch
  store.save(plan)
  return (output?: ShellResult) => {
    const current = store.load()
    const active = current?.steps.find(step => step.token === token)
    if (!current || !active) return
    const revision = fingerprint(root)
    refresh(current, revision)
    const success = output?.exit === 0 && !output.signal && !output.killed && !output.timeout
    reset(active, !output ? "interrupted" : !success ? "failed"
      : !before || !revision ? "unverified" : before !== revision ? "stale" : "passed")
    active.revision = active.state === "passed" ? revision : undefined
    active.exit = output?.exit
    active.at = Date.now()
    store.save(current)
  }
}

const runningChecks = new Map<string, NonNullable<ReturnType<typeof beginShell>>>()

export function trackShell(id: string, finish: ReturnType<typeof beginShell>) {
  if (finish) runningChecks.set(id, finish)
}

export function finishShell(id: string, output?: ShellResult) {
  const finish = runningChecks.get(id)
  runningChecks.delete(id)
  try { finish?.(output) } catch { console.error("Falha ao atualizar verificações") }
}
