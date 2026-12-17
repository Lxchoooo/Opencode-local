import { expect, test } from "bun:test"
import { readFileSync } from "node:fs"
import { HarnessRetry, type FailureKind } from "../engine/harness-retry"

const trace = readFileSync(new URL("../rust-harness/tests/fixtures/harness-retry-parity.tsv", import.meta.url), "utf8")
const modes = { light: "Fast", standard: "Standard", thorough: "Max" } as const
const commands = {
  shell0: ["shell", { command: "printf fixture", description: "first label" }],
  shell1: ["shell", { description: "another label", command: "printf fixture" }],
  shell_other: ["shell", { command: "printf other" }],
  query: ["fixture_tool", { query: "test" }],
} as const

test("bounded retry decisions match the Rust port's contract trace", () => {
  const original = process.env.OC_HARNESS_EFFORT_FILE
  delete process.env.OC_HARNESS_EFFORT_FILE
  const guard = new HarnessRetry()
  try {
    for (const [index, line] of trace.split("\n").entries()) {
      if (!line || line.startsWith("#")) continue
      const [action, clock, session, operation, effort, argument] = line.split("\t")
      const [name, args] = commands[operation as keyof typeof commands]
      const mode = modes[effort as keyof typeof modes]
      const attempt = guard.attempt(session, name, args, mode, () => Number(clock))
      switch (action) {
        case "check": {
          const actual = [
            attempt.kind ?? "-", attempt.count, attempt.retryAfterMs, attempt.blocked,
          ].join(",")
          expect(actual, `line ${index + 1}: ${line}`).toBe(argument)
          break
        }
        case "fail":
          attempt.fail(argument as FailureKind)
          break
        case "pass":
          attempt.pass()
          break
        case "progress":
          guard.progress(session)
          break
        default:
          throw new Error(`Invalid trace action: ${action}`)
      }
    }
  } finally {
    if (original !== undefined) process.env.OC_HARNESS_EFFORT_FILE = original
    guard.close()
  }
})
