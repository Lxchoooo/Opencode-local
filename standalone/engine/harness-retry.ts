import { Database } from "bun:sqlite"
import { createHash } from "node:crypto"
import { currentEffort } from "./effort"

const limit = 512
const ttl = 60_000
const kinds = ["tool", "shell", "integration"] as const
export type FailureKind = (typeof kinds)[number]
type Failure = { session: string, count: number, until: number, kind: FailureKind }
type Stored = Failure & { key: string }

function normalize(_key: string, value: unknown) {
  if (value === null || typeof value !== "object" || Array.isArray(value)) return value
  return Object.fromEntries(Object.entries(value).sort(([left], [right]) => left < right ? -1 : left > right ? 1 : 0))
}
const hash = (text: string) => createHash("sha256").update(text).digest("hex")
// A backward wall-clock jump must not prolong a temporary block.
const live = (until: number, time: number) => until > time && until <= time + ttl
const expire = "DELETE FROM failure_v1 WHERE until <= ? OR until > ?"

export class HarnessRetry {
  private readonly failures = new Map<string, Failure>()
  private db?: Database

  constructor(file?: string, clock = Date.now) {
    if (file === undefined) return
    try {
      const db = this.db = new Database(file)
      db.exec("CREATE TABLE IF NOT EXISTS failure_v1 (key TEXT PRIMARY KEY, session TEXT NOT NULL, count INTEGER NOT NULL, until INTEGER NOT NULL, kind TEXT NOT NULL) STRICT")
      const time = clock()
      db.query(expire).run(time, time + ttl)
      db.query("DELETE FROM failure_v1 WHERE key IN (SELECT key FROM failure_v1 ORDER BY until DESC, key DESC LIMIT -1 OFFSET " + limit + ")").run()
      const rows = db.query("SELECT key, session, count, until, kind FROM failure_v1 ORDER BY until, key").all() as Stored[]
      for (const { key, ...failure } of rows) {
        if (/^[0-9a-f]{64}$/.test(key) && /^[0-9a-f]{64}$/.test(failure.session) &&
            Number.isInteger(failure.count) && failure.count > 0 && failure.count <= 255 &&
            Number.isSafeInteger(failure.until) && kinds.includes(failure.kind)) {
          this.failures.set(key, failure)
        }
      }
    } catch {
      this.degraded()
    }
  }

  close() {
    const db = this.db
    this.db = undefined
    try { db?.close() } catch { /* Execution can continue without disk state. */ }
  }

  private degraded() {
    this.close()
    // No paths, database contents, identifiers or integration arguments in logs.
    console.warn("Proteção de repetição: estado persistente indisponível; usando memória.")
  }

  private write(operation: (db: Database) => void) {
    if (!this.db) return
    try { operation(this.db) } catch { this.degraded() }
  }

  attempt(session: string, name: string, args: unknown, mode = process.env.OC_STRATEGY, now = Date.now) {
    const operation = name === "shell" && args !== null && typeof args === "object" && !Array.isArray(args)
      ? Object.fromEntries(Object.entries(args).filter(([key]) => key !== "description"))
      : args
    const key = hash(JSON.stringify([session, name, operation], normalize))
    const sessionKey = hash(session)
    const effort = currentEffort(mode, session)
    const threshold = effort === "thorough" ? 2 : effort === "light" ? 4 : 3
    const active = (time: number) => {
      const failure = this.failures.get(key)
      if (failure && live(failure.until, time)) return failure
      // Leave expired records until the next failure sweep, so memory and disk
      // retain the same keys for bounded eviction even after read-only traffic.
    }
    const checkedAt = now()
    const previous = active(checkedAt)
    const retryAfterMs = previous ? previous.until - checkedAt : 0
    const blocked = (previous?.count ?? 0) >= threshold
    const metadata = blocked && previous
      ? { version: 1, outcome: "blocked", kind: previous.kind, attempts: previous.count, retryAfterMs } as const
      : undefined
    return {
      blocked,
      kind: previous?.kind,
      count: previous?.count ?? 0,
      retryAfterMs,
      metadata,
      fail: (kind: FailureKind = "tool") => {
        // Admission never raises the counter: only an actual tool execution may fail.
        if (blocked) return
        const time = now()
        const count = Math.min(255, (active(time)?.count ?? 0) + 1)
        this.failures.delete(key)
        for (const [expired, failure] of this.failures) {
          if (!live(failure.until, time)) this.failures.delete(expired)
        }
        const until = time + ttl
        this.failures.set(key, { session: sessionKey, count, until, kind })
        const evicted = this.failures.size > limit ? this.failures.keys().next().value : undefined
        if (evicted !== undefined) this.failures.delete(evicted)
        this.write(db => db.transaction(() => {
          db.query(expire).run(time, until)
          if (evicted !== undefined) db.query("DELETE FROM failure_v1 WHERE key = ?").run(evicted)
          db.query("INSERT OR REPLACE INTO failure_v1 (key, session, count, until, kind) VALUES (?, ?, ?, ?, ?)")
            .run(key, sessionKey, count, until, kind)
        })())
      },
      pass: () => {
        if (!this.failures.delete(key)) return
        this.write(db => { db.query("DELETE FROM failure_v1 WHERE key = ?").run(key) })
      },
    }
  }

  progress(session: string) {
    const sessionKey = hash(session)
    let removed = false
    for (const [key, failure] of this.failures) {
      if (failure.session !== sessionKey) continue
      this.failures.delete(key)
      removed = true
    }
    if (removed) this.write(db => { db.query("DELETE FROM failure_v1 WHERE session = ?").run(sessionKey) })
  }
}

let guard = new HarnessRetry()
export function startHarnessRetry(file: string) {
  const previous = guard
  const active = new HarnessRetry(file)
  guard = active
  return () => {
    if (guard === active) guard = previous
    active.close()
  }
}

export function attempt(...args: Parameters<HarnessRetry["attempt"]>) {
  return guard.attempt(...args)
}
export function progress(session: string) {
  guard.progress(session)
}
