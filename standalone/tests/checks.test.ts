import { test, expect, afterEach } from "bun:test"
import { mkdirSync, mkdtempSync, readFileSync, readdirSync, rmSync, symlinkSync, writeFileSync } from "node:fs"
import { join } from "node:path"
import { tmpdir } from "node:os"
import { checkReport, checks, checkInputPaths, beginShell, trackShell, finishShell, shellWorkdir } from "../engine/checks"

const previous = process.env.XDG_STATE_HOME
const dirs: string[] = []
afterEach(() => {
  for (const dir of dirs.splice(0)) rmSync(dir, { recursive: true, force: true })
  if (previous === undefined) delete process.env.XDG_STATE_HOME
  else process.env.XDG_STATE_HOME = previous
})

const steps = [{ id: "unit", command: "npm test" }, { id: "integration", command: "npm run integration", after: ["unit"] }]
function fixture() {
  const dir = mkdtempSync(join(tmpdir(), "oc-steps-"))
  dirs.push(dir)
  process.env.XDG_STATE_HOME = join(dir, "state")
  const root = join(dir, "project")
  mkdirSync(root)
  const source = join(root, "source.ts")
  writeFileSync(source, "original")
  const run = (index: number) => beginShell("one", root, steps[index].command)!
  const state = () => JSON.parse(checks("one", root, {}))
  return { root, source, run, state }
}

test("topological ordering, verification dependencies, and background shell completion", () => {
  const { root, run, state } = fixture()
  expect(() => checks("one", root, { steps: [
    { ...steps[0], after: ["integration"] }, steps[1],
  ] })).toThrow("cíclica")
  checks("one", root, { steps: steps.toReversed() })
  expect(() => checks("one", root, { steps })).toThrow()
  expect(() => run(1)).toThrow("Dependências")
  trackShell("shell-1", run(0))
  expect(() => run(0)).toThrow("em execução")
  expect(state().checksPassed).toBeFalse()
  finishShell("shell-1", { exit: 0 })
  run(1)({ exit: 7 })
  expect(state().steps[1].exit).toBe(7)
  expect(state().checksPassed).toBeFalse()
  trackShell("shell-2", run(1))
  finishShell("shell-2")
  expect(state().steps[1].state).toBe("interrupted")
  run(1)({ exit: 0 })
  expect(state().checksPassed).toBeTrue()
  expect(JSON.parse(checks("other", root, {})).steps).toEqual([])
})

test("external changes and changes made during checks invalidate evidence", () => {
  const { root, source, run, state } = fixture()
  checks("one", root, { steps })
  run(0)({ exit: 0 })
  const finish = run(1)
  writeFileSync(source, "editor changed this")
  finish({ exit: 0 })
  expect(state().steps.map((step: { state: string }) => step.state)).toEqual(["stale", "stale"])
  expect(() => run(1)).toThrow("Dependências")
  run(0)({ exit: 0 })
  run(1)({ exit: 0 })
  expect(state().checksPassed).toBeTrue()
  const late = run(0)
  expect(() => checks("one", root, { steps: [{ ...steps[0], command: "npm test --changed" }, steps[1]],
    replace: state().plan })).toThrow("etapa em execução")
  checks("one", root, { steps, replace: state().plan })
  late({ exit: 0 })
  expect(state().steps.map((step: { state: string }) => step.state)).toEqual(["passed", "pending"])
})

test("checks with an inaccessible revision never report verified", () => {
  const { root, run, state } = fixture()
  checks("one", root, { steps })
  const finish = run(0)
  rmSync(root, { recursive: true })
  finish({ exit: 0 })
  expect(state().steps[0].state).toBe("unverified")
  expect(state().checksPassed).toBeFalse()
})

test("declared inputs isolate invalidation, preserve priorities and propagate stale dependencies", () => {
  const { root, source, run, state } = fixture()
  const independent = { id: "lint", command: "npm run lint", inputs: ["lint.json"], priority: 100 }
  writeFileSync(join(root, "lint.json"), "{}")
  checks("one", root, { steps: [
    { ...steps[0], inputs: ["source.ts"], criterion: "Exit 0", priority: 50 },
    { ...steps[1], inputs: ["lint.json"] },
    independent,
  ] })
  expect(state().next).toEqual(["lint", "unit"])
  expect(state().steps[0].criterion).toBe("Exit 0")
  run(0)({ exit: 0 })
  beginShell("one", root, independent.command)!({ exit: 0 })
  const finish = run(1)
  writeFileSync(source, "new data")
  expect(() => run(0)).toThrow("dependente ainda está em execução")
  finish({ exit: 0 })
  expect(state().steps.map((step: { state: string }) => step.state)).toEqual(["stale", "stale", "passed"])
  run(0)({ exit: 0 })
  run(1)({ exit: 0 })
  writeFileSync(source, "external edit")
  expect(state().steps.map((step: { state: string }) => step.state)).toEqual(["stale", "stale", "passed"])
})

test("exact input paths reject traversal and do not follow links", () => {
  const { root, source, run, state } = fixture()
  expect(() => checkInputPaths(root, [{ ...steps[0], inputs: ["../private"] }])).toThrow("relativos exatos")
  symlinkSync(source, join(root, "source-link"))
  checks("one", root, { steps: [{ ...steps[0], inputs: ["source-link"] }] })
  run(0)({ exit: 0 })
  expect(state().steps[0].state).toBe("unverified")
})

test("replanning carries forward evidence only for unchanged steps and prerequisites", () => {
  const { root, run, state } = fixture()
  const lint = { id: "lint", command: "npm run lint" }
  checks("one", root, { steps: [...steps, lint] })
  run(0)({ exit: 0 })
  run(1)({ exit: 0 })
  beginShell("one", root, lint.command)!({ exit: 0 })
  checks("one", root, { replace: state().plan, steps: [
    { ...steps[0], command: "npm test --changed" }, steps[1], { ...lint, priority: 90 },
  ] })
  expect(state().steps.map((step: { state: string }) => step.state)).toEqual(["pending", "pending", "passed"])
  expect(state().next).toEqual(["unit"])
})


test("requirements track coverage without certifying the user's goal", () => {
  const { root, run, state } = fixture()
  const requirements = [{ id: "build", description: "Compile the project" }, { id: "test", description: "Run the test suite" }]
  const first = { ...steps[0], covers: ["test"] }
  expect(() => checks("one", root, { steps: [{ ...first, covers: ["missing"] }], requirements })).toThrow("requisito inexistente")
  checks("one", root, { steps: [first], requirements })
  run(0)({ exit: 0 })
  expect(state().checksPassed).toBeTrue()
  expect(state().requirementsCovered).toBeFalse()
  expect(state().goalVerified).toBeFalse()
  expect(state().verificationStatus).toBe("coverage-incomplete")
  expect(state().requirements.map((req: { state: string }) => req.state)).toEqual(["uncovered", "commands-passed"])
  const second = { ...steps[1], covers: ["build"] }
  checks("one", root, { steps: [first, second], replace: state().plan })
  expect(state().steps[0].state).toBe("passed")
  run(1)({ exit: 0 })
  expect(state().requirementsCovered).toBeTrue()
  expect(state().goalVerified).toBeFalse()
  expect(state().verificationStatus).toBe("commands-passed")
  checks("one", root, { steps: [first, second], replace: state().plan, requirements: [requirements[0], { ...requirements[1], description: "Run all integration tests" }] })
  expect(state().steps.map((step: { state: string }) => step.state)).toEqual(["pending", "pending"])
  expect(state().requirementsCovered).toBeFalse()
})


test("native goal owns supervision and evidence does not carry to a new objective", () => {
  const { root, run, state } = fixture()
  const requirements = [{ id: "test", description: "Unit tests" }]
  const input = { steps: [{ ...steps[0], covers: ["test"] }], requirements, goal: "First objective" }
  expect(() => checks("one", root, { ...input, supervise: true })).toThrow("/goal")
  checks("one", root, input)
  run(0)({ exit: 0 })
  expect(state().requirementsCovered).toBeTrue()
  checks("one", root, { ...input, goal: "Different objective", replace: state().plan })
  expect(state().steps[0].state).toBe("pending")
  expect(state().requirementsCovered).toBeFalse()
})

test("a different working directory cannot invalidate or disclose the original plan", () => {
  const { root, run, state } = fixture()
  const other = join(root, "other")
  mkdirSync(other)
  checks("one", root, { goal: "Original goal", steps })
  run(0)({ exit: 0 })
  const prior = state()
  const foreign = JSON.parse(checks("one", other, {}))
  expect(foreign.verificationStatus).toBe("wrong-project")
  expect(foreign.steps).toEqual([])
  expect(foreign.goal).toBe(undefined)
  expect(state()).toEqual(prior)
})

test("workdir names the exact step directory and rejects escapes", () => {
  const { root, state } = fixture()
  mkdirSync(join(root, "pkg"))
  expect(shellWorkdir(root, root)).toBe(".")
  expect(shellWorkdir(root, join(root, "pkg"))).toBe("pkg")
  expect(shellWorkdir(root, join(root, ".."))).toBeUndefined()
  expect(shellWorkdir(root, "/")).toBeUndefined()
  symlinkSync(join(root, "pkg"), join(root, "link"))
  expect(shellWorkdir(root, join(root, "link"))).toBeUndefined()
  for (const workdir of ["../outside", "/tmp", "pkg/../..", "pkg\\src", "~"]) {
    expect(() => checks("one", root, { steps: [{ id: "unit", command: "npm test", workdir }] })).toThrow("workdir")
  }
  checks("one", root, { steps: [{ id: "unit", command: "npm test", workdir: "pkg" }] })
  expect(state().steps[0].workdir).toBe("pkg")
})

test("workdir separates identical commands and matches an explicit root", () => {
  const { root, state } = fixture()
  mkdirSync(join(root, "a"))
  mkdirSync(join(root, "b"))
  checks("one", root, { steps: [
    { id: "a", command: "test 1 = 1", workdir: "a" },
    { id: "b", command: "test 1 = 1", workdir: "b" },
  ] })
  expect(() => checks("one", root, { replace: state().plan, steps: [
    { id: "a", command: "test 1 = 1", workdir: "a" },
    { id: "b", command: "test 1 = 1", workdir: "a" },
  ] })).toThrow("duplicada")
  expect(beginShell("one", root, "test 1 = 1", ".")).toBeUndefined()
  beginShell("one", root, "test 1 = 1", "a")!({ exit: 0 })
  expect(state().steps.map((step: { state: string }) => step.state)).toEqual(["passed", "pending"])
  beginShell("one", root, "test 1 = 1", "b")!({ exit: 0 })
  expect(state().checksPassed).toBeTrue()
  checks("one", root, { replace: state().plan, steps: [{ id: "root", command: "test 2 = 2" }] })
  beginShell("one", root, "test 2 = 2", ".")!({ exit: 0 })
  expect(state().steps[0].state).toBe("passed")
  expect(state().steps[0].workdir).toBeUndefined()
})

test("changing workdir invalidates carried evidence", () => {
  const { root, state } = fixture()
  mkdirSync(join(root, "pkg"))
  const step = { id: "unit", command: "npm test", workdir: "pkg" }
  checks("one", root, { steps: [step] })
  beginShell("one", root, step.command, "pkg")!({ exit: 0 })
  expect(state().checksPassed).toBeTrue()
  checks("one", root, { replace: state().plan, steps: [{ ...step, workdir: "." }] })
  expect(state().steps[0].state).toBe("pending")
  expect(state().steps[0].workdir).toBeUndefined()
})

test("verification history is opt-in, persisted and ties shell completion to its original attempt", () => {
  const { root, run, state } = fixture()
  const history = () => JSON.parse(checks("one", root, { history: true })).history
  const plan1 = JSON.parse(checks("one", root, { steps })).plan
  const finish = run(0)
  const start = history().events.at(-1)
  const plan2 = JSON.parse(checks("one", root, { steps, replace: plan1 })).plan
  finish({ exit: 0 })
  finish({ exit: 7 })
  expect(state().history).toBeUndefined()
  expect(history()).toMatchObject({
    version: 1,
    latestSequence: 4,
    omitted: 0,
    events: [
      { kind: "plan-created", plan: plan1, sequence: 1 },
      { kind: "step-state", plan: plan1, sequence: 2, step: "unit", from: "pending", to: "running",
        reason: "shell-started", attempt: 2 },
      { kind: "plan-replaced", plan: plan2, sequence: 3, previousPlan: plan1 },
      { kind: "step-state", plan: plan2, sequence: 4, step: "unit", from: "running", to: "passed",
        reason: "shell-exited", attempt: start.sequence },
    ],
  })
  expect(JSON.stringify(history())).not.toContain("npm test")
  expect(JSON.stringify(history())).not.toContain(root)
})

test("history is bounded, omits other sessions and is reset when the objective changes", () => {
  const { root, run, state } = fixture()
  checks("one", root, { steps, goal: "Prior goal" })
  for (let i = 0; i < 20; i++) run(0)({ exit: i % 2 })
  const result = JSON.parse(checks("one", root, { history: true })).history
  expect(result.latestSequence).toBe(41)
  expect(result.omitted).toBe(17)
  expect(result.events).toHaveLength(24)
  expect(result.events[0].sequence).toBe(18)
  const other = join(root, "other")
  mkdirSync(other)
  const wrong = JSON.parse(checks("one", other, { history: true }))
  expect(wrong.verificationStatus).toBe("wrong-project")
  expect(wrong.history).toBeUndefined()
  expect(JSON.parse(checks("two", root, { history: true })).history.events).toEqual([])
  checks("one", root, { steps, goal: "New goal", replace: state().plan })
  expect(JSON.parse(checks("one", root, { history: true })).history.events.map((event: { kind: string }) => event.kind))
    .toEqual(["plan-created"])
})

test("history restores interrupted runs only once and records dependency invalidation", () => {
  const { root, source, run } = fixture()
  checks("one", root, { steps })
  run(0)({ exit: 0 })
  run(1)({ exit: 0 })
  writeFileSync(source, "external change")
  const history = () => JSON.parse(checks("one", root, { history: true })).history
  expect(history().events.slice(-2).map((event: { reason: string }) => event.reason))
    .toEqual(["revision-changed", "dependency-no-longer-passed"])

  const finish = run(0)
  const stateDirectory = join(process.env.XDG_STATE_HOME!, "oc-checks")
  const journalFile = join(stateDirectory, readdirSync(stateDirectory)[0])
  const saved = JSON.parse(readFileSync(journalFile, "utf8"))
  expect(saved.history.events.at(-1).to).toBe("running")
  saved.steps[0].owner = "previous-runtime"
  writeFileSync(journalFile, JSON.stringify(saved))
  const resumed = history()
  expect(resumed.events.at(-1)).toMatchObject({
    kind: "step-state", step: "unit", from: "running", to: "interrupted",
    reason: "runtime-restarted", attempt: saved.steps[0].attempt,
  })
  finish({ exit: 0 })
  expect(history()).toEqual(resumed)
})

test("legacy plans without history retain verified evidence and start recording new transitions", () => {
  const { root, run, state } = fixture()
  checks("one", root, { steps })
  run(0)({ exit: 0 })
  const stateDirectory = join(process.env.XDG_STATE_HOME!, "oc-checks")
  const journalFile = join(stateDirectory, readdirSync(stateDirectory)[0])
  const saved = JSON.parse(readFileSync(journalFile, "utf8"))
  delete saved.history
  writeFileSync(journalFile, JSON.stringify(saved))
  const history = () => JSON.parse(checks("one", root, { history: true })).history
  expect(history().events).toEqual([])
  expect(state().steps[0].state).toBe("passed")
  run(1)({ exit: 0 })
  expect(state().checksPassed).toBeTrue()
  expect(history().events.map((event: { step: string, to: string }) => [event.step, event.to]))
    .toEqual([["integration", "running"], ["integration", "passed"]])
})

test("tool metadata contains the saved timeline without expanding ordinary model output", () => {
  const { root, run } = fixture()
  const empty = checkReport("one", root, {})
  expect(empty.metadata).toBeUndefined()
  expect(JSON.parse(empty.output).verificationStatus).toBe("no-plan")
  checks("one", root, { steps })
  run(0)({ exit: 0 })
  const ordinary = checkReport("one", root, {})
  const explicit = checkReport("one", root, { history: true })
  expect(JSON.parse(ordinary.output).history).toBeUndefined()
  expect(explicit.metadata?.verificationHistory).toEqual(JSON.parse(explicit.output).history)
  expect(ordinary.metadata).toEqual(explicit.metadata)
  expect(ordinary.metadata?.verificationHistory?.events.at(-1)?.kind).toBe("step-state")
  const other = join(root, "another")
  mkdirSync(other)
  const foreign = checkReport("one", other, { history: true })
  expect(foreign.metadata).toBeUndefined()
  expect(JSON.parse(foreign.output).history).toBeUndefined()
  expect(JSON.parse(foreign.output).verificationStatus).toBe("wrong-project")
})
