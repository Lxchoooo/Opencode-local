import { expect, test } from "bun:test"
import { Database } from "bun:sqlite"
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs"
import { tmpdir } from "node:os"
import { join } from "node:path"
import { HarnessRetry } from "../engine/harness-retry"

function withDatabase(run: (file: string) => void) {
  const dir = mkdtempSync(join(tmpdir(), "android-retry-test-"))
  try { run(join(dir, "retry.sqlite")) } finally { rmSync(dir, { recursive: true, force: true }) }
}

test("persists a typed block across process-equivalent close/reopen without writing arguments or session IDs", () => withDatabase(file => {
  const now = () => 5_000
  const session = "private session ID"
  const input = { command: "echo DUMMY_PRIVATE_VALUE; exit 1", description: "first" }
  let guard = new HarnessRetry(file, now)
  const attempt = (forSession = session) => guard.attempt(forSession, "shell", input, "Max", now)
  attempt().fail("shell")
  attempt().fail("shell")
  guard.close()
  guard = new HarnessRetry(file, now)
  try {
    const blocked = guard.attempt(session, "shell", { ...input, description: "changed description" }, "Max", now)
    expect(blocked.metadata).toEqual({ version: 1, outcome: "blocked", kind: "shell", attempts: 2, retryAfterMs: 60_000 })
    blocked.fail("tool")
    expect(attempt().metadata?.attempts).toBe(2)
    expect(attempt("another session").blocked).toBeFalse()
  } finally { guard.close() }
  const bytes = readFileSync(file).toString("latin1")
  expect(bytes).not.toContain("DUMMY_PRIVATE_VALUE")
  expect(bytes).not.toContain(session)
}))

test("persisted progress clears only its session and expiry or clock reversal does not lock out tools", () => withDatabase(file => {
  let time = 5_000
  const now = () => time
  let guard = new HarnessRetry(file, now)
  const attempt = (s: string) => guard.attempt(s, "edit", { path: "test" }, "Max", now)
  for (const s of ["repaired", "other"]) {
    attempt(s).fail()
    attempt(s).fail()
  }
  guard.progress("repaired")
  guard.close()
  guard = new HarnessRetry(file, now)
  try {
    expect(attempt("repaired").blocked).toBeFalse()
    expect(attempt("other").blocked).toBeTrue()
    time--
    expect(attempt("other").blocked).toBeFalse()
    time += 60_001
    expect(attempt("other").blocked).toBeFalse()
  } finally { guard.close() }
}))

// This stress test performs 530 real commits; hosted-runner disks can be slower.
test("SQLite state is bounded across sessions and while changing input repeatedly", () => withDatabase(file => {
  const now = () => 5_000
  let guard = new HarnessRetry(file, now)
  const attempt = (n: number) => guard.attempt("many-inputs", "read", { path: String(n) }, "Max", now)
  for (let n = 0; n < 530; n++) attempt(n).fail()
  guard.close()
  const db = new Database(file, { readonly: true })
  try {
    expect(db.query("SELECT count(*) AS count FROM failure_v1").get()).toEqual({ count: 512 })
  } finally { db.close() }
  guard = new HarnessRetry(file, now)
  try {
    expect(attempt(0).count).toBe(0)
    expect(attempt(529).count).toBe(1)
  } finally { guard.close() }
}), 45_000)

test("an invalid store degrades to the in-memory breaker rather than blocking engine startup", () => withDatabase(file => {
  writeFileSync(file, "not a database")
  const guard = new HarnessRetry(file)
  try {
    const operation = () => guard.attempt("fallback", "edit", {}, "Max")
    operation().fail()
    operation().fail()
    expect(operation().blocked).toBeTrue()
  } finally { guard.close() }
  expect(readFileSync(file, "utf8")).toBe("not a database")
}))
