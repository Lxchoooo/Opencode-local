import fs from "node:fs"
import path from "node:path"
import { createHash, randomUUID } from "node:crypto"
import { currentEffort } from "./effort"

type Step = {
  id: string, command: string, after?: readonly string[],
  inputs?: readonly string[], criterion?: string, priority?: number,
}
type State = "pending" | "running" | "passed" | "failed" | "interrupted" | "stale" | "unverified"
type Entry = {
  id: string, key: string, after: string[], state: State, exit?: number, at?: number,
  token?: string, owner?: string, revision?: string, inputs?: string[], criterion?: string, priority?: number,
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

function revisions(root: string) {
  const files = new Map<string, string | undefined>()
  let project: { value?: string } | undefined
  let remaining = 16 * 1024 * 1024
  let buffer: Buffer | undefined
  function fileRevision(relative: string) {
    if (files.has(relative)) return files.get(relative)
    let revision: string | undefined
    try {
      const absolute = path.join(root, relative)
      if (fs.realpathSync(absolute) !== absolute) throw Error("Caminho de verificação mudou")
      const fd = fs.openSync(absolute, fs.constants.O_RDONLY | fs.constants.O_NOFOLLOW | fs.constants.O_NONBLOCK)
      try {
        const statKey = (stat: fs.BigIntStats) => [stat.dev, stat.ino, stat.size, stat.mtimeNs, stat.ctimeNs].join(":")
        const start = fs.fstatSync(fd, { bigint: true })
        if (!start.isFile() || start.size > BigInt(remaining)) throw Error("Entrada fora do limite de verificação")
        const digest = createHash("sha256")
        let length = Number(start.size)
        buffer ??= Buffer.alloc(64 * 1024)
        while (length > 0) {
          const count = fs.readSync(fd, buffer, 0, Math.min(buffer.length, length), null)
          if (count === 0) throw Error("Entrada mudou durante a verificação")
          digest.update(buffer.subarray(0, count))
          length -= count
          remaining -= count
        }
        const current = fs.lstatSync(absolute, { bigint: true })
        if (statKey(start) !== statKey(current) || statKey(start) !== statKey(fs.fstatSync(fd, { bigint: true }))) {
          throw Error("Entrada mudou durante a verificação")
        }
        revision = hash(JSON.stringify([relative, start.mode.toString(), digest.digest("hex")]))
      } finally { fs.closeSync(fd) }
    } catch {
      revision = undefined
    }
    files.set(relative, revision)
    return revision
  }
  return (step: Entry) => {
    if (step.inputs === undefined) {
      project ??= { value: fingerprint(root) }
      return project.value
    }
    const values = step.inputs.map(fileRevision)
    return values.some(value => value === undefined) ? undefined : hash(JSON.stringify(values))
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
      try {
        const serialized = JSON.stringify(data)
        if (Buffer.byteLength(serialized) > 65536) throw Error("Plano excede o limite de armazenamento")
        fs.writeFileSync(fd, serialized)
        fs.fsyncSync(fd)
      }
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

function refresh(plan: Journal, revision: (step: Entry) => string | undefined) {
  for (const step of plan.steps) {
    if (step.state !== "passed") continue
    if (!ready(plan, step)) {
      reset(step, "stale")
      continue
    }
    const value = revision(step)
    if (!value || !step.revision) reset(step, "unverified")
    else if (value !== step.revision) reset(step, "stale")
  }
}

function linkedSteps(input: readonly Step[]) {
  if (input.length < 1 || input.length > 32) throw Error("Escolha de uma a 32 verificações")
  const keys = new Set<string>()
  const byID = new Map<string, Entry>()
  for (const { id, command, after = [], inputs, criterion, priority } of input) {
    const key = hash(command)
    if (!/^[a-zA-Z0-9_-]{1,48}$/.test(id) || byID.has(id) || keys.has(key) ||
        !command.trim() || command.length > 8192 || after.length > 32 ||
        (criterion !== undefined && (criterion.length > 160 || /[\x00-\x1f]/.test(criterion))) ||
        (priority !== undefined && (!Number.isInteger(priority) || priority < 0 || priority > 100))) {
      throw Error("Etapa inválida ou duplicada")
    }
    if (inputs && (inputs.length < 1 || inputs.length > 8 || inputs.some(file =>
      file.length > 160 || path.isAbsolute(file) || file.split("/").some(part =>
        part === "" || part === "." || part === "..") || /[\x00-\x1f*?\[\]\\]/.test(file)))) {
      throw Error("Use de um a oito caminhos relativos exatos em inputs")
    }
    keys.add(key)
    byID.set(id, {
      id, key, after: [...new Set(after)].sort(), state: "pending",
      ...(inputs && { inputs: [...new Set(inputs)].sort() }),
      ...(criterion !== undefined && { criterion }),
      ...(priority !== undefined && { priority }),
    })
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

export function checkInputPaths(root: string, steps: readonly Step[]) {
  const inputs = linkedSteps(steps).flatMap(step => step.inputs ?? [])
  return [...new Set(inputs)].map(input => path.join(root, input))
}

function replan(previous: Journal, plan: Journal) {
  const earlier = new Map(previous.steps.map(step => [step.id, step]))
  for (const step of plan.steps) {
    const old = earlier.get(step.id)
    if (!old || previous.root !== plan.root || old.key !== step.key || old.criterion !== step.criterion ||
        JSON.stringify([...old.after].sort()) !== JSON.stringify(step.after) ||
        JSON.stringify(old.inputs) !== JSON.stringify(step.inputs) || !ready(plan, step)) continue
    const { state, revision, at, exit, owner, token } = old
    Object.assign(step, { state, revision, at, exit, owner, token })
  }
  const retained = new Set(plan.steps.map(step => step.token))
  if (previous.steps.some(step => step.state === "running" && !retained.has(step.token))) {
    throw Error("O novo plano altera uma etapa em execução. Aguarde ou interrompa o comando primeiro.")
  }
}

export function checks(session: string, root: string, input: { steps?: readonly Step[], replace?: string }) {
  const stateHome = process.env.XDG_STATE_HOME
  if (!stateHome) throw Error("Diretório de estado indisponível")
  const store = journal(session, stateHome)
  let plan = store.load()
  const revision = revisions(root)
  if (input.steps) {
    if (plan && input.replace !== plan.id) throw Error("Plano já existente. Consulte sem steps e use replace com o ID atual.")
    const replacement = { id: randomUUID(), root, steps: linkedSteps(input.steps) }
    if (plan) {
      refresh(plan, plan.root === root ? revision : () => undefined)
      replan(plan, replacement)
    }
    plan = replacement
  }
  if (plan) {
    refresh(plan, plan.root === root ? revision : () => undefined)
    store.save(plan)
  }
  return JSON.stringify({
    plan: plan?.id,
    checksPassed: !!plan && plan.steps.every(step => step.state === "passed"),
    scope: "SHA-256 das entradas declaradas. Sem entradas, usa metadados do projeto e exclui .git, .gradle, node_modules, build e target. Links não são seguidos. O código de saída só verifica o comando registrado.",
    next: plan?.steps.filter(step => !["passed", "running"].includes(step.state) && ready(plan, step))
      .sort((left, right) => (right.priority ?? 0) - (left.priority ?? 0)).map(step => step.id) ?? [],
    steps: plan?.steps.map(step => ({
      id: step.id, after: step.after, state: step.state, ready: ready(plan!, step), exit: step.exit, at: step.at,
      inputs: step.inputs, criterion: step.criterion, priority: step.priority,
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
  const atStart = revisions(root)
  refresh(plan, atStart)
  const before = atStart(step)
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
    const atExit = revisions(root)
    refresh(current, atExit)
    const revision = atExit(active)
    const success = output?.exit === 0 && !output.signal && !output.killed && !output.timeout
    reset(active, !output ? "interrupted" : !success ? "failed"
      : !ready(current, active) ? "stale"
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
