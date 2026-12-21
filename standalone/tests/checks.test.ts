import { test, expect, afterEach } from "bun:test"
import { chmodSync, utimesSync, mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from "node:fs"
import { join } from "node:path"
import { tmpdir } from "node:os"
import { completionReminder, disarm, checks, checkInputPaths, beginShell, trackShell, finishShell } from "../engine/checks"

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

// Delivery evidence is separate from a shell's exit status.
test("exit zero cannot certify a missing, reused or replaced artifact", () => {
  const {root,run,state} = fixture()
  const file = join(root,"artifact.bin")
  checks("one",root,{steps:[{...steps[0],inputs:["source.ts"],criterion:"produce artifact",
    assertions:[{kind:"regularFile",path:"artifact.bin",minBytes:3}]}]})
  run(0)({exit:0})
  expect(state().checksPassed).toBeTrue()
  expect(state().delivery).toBe("failed")
  writeFileSync(file,"old")
  run(0)({exit:0})
  expect(state().delivery).toBe("failed")
  const done=run(0)
  writeFileSync(file,"new content")
  done({exit:0})
  expect(state().delivery).toBe("verified")
  writeFileSync(file,"other")
  expect(state().delivery).toBe("stale")
})
test("plain criteria and incomplete tests are not proof", () => {
  const {root,run,state} = fixture()
  checks("one",root,{steps:[{...steps[0],criterion:"APK exists"}]})
  run(0)({exit:0})
  expect(state().delivery).toBe("unverified")
  checks("one",root,{replace:state().plan,steps:[{...steps[0],inputs:["source.ts"],
    assertions:[{kind:"testSummary",path:"report.json"}]}]})
  for(const [tests,status] of [[0,"failed"],[3,"verified"]] as const) {
    const done=run(0)
    writeFileSync(join(root,"report.json"),JSON.stringify({tests,failed:0,skipped:0}))
    done({exit:0})
    expect(state().delivery).toBe(status)
    if(status==="failed") expect(()=>checks("one",root,{replace:state().plan,steps:[steps[0]]})).toThrow()
  }
})
test("output constraints reject ambiguous paths and invalid hashes", () => {
  const {root} = fixture()
  for(const path of ["../outside","/tmp/file","a//b","a\\b","./x","x*",""]) {
    expect(()=>checkInputPaths(root,[{...steps[0],assertions:[{kind:"regularFile",path}]}])).toThrow()
  }
  expect(()=>checkInputPaths(root,[{...steps[0],assertions:[{kind:"sha256",path:"x",sha256:"abc"}]}])).toThrow()
})
test("trees beyond the old low memory limit are checked and invalidate on edits", () => {
  const {root,run,state,source} = fixture()
  for(let i=0;i<5210;i++) writeFileSync(join(root,String(i)),"")
  checks("one",root,{steps:[steps[0]]})
  run(0)({exit:0})
  expect(state().checksPassed).toBeTrue()
  writeFileSync(source,"changed")
  expect(state().steps[0].state).toBe("stale")
})


test("failures block dependent commands and stale output cannot be reused",()=>{
  const {root,run,state} = fixture()
  checks("one",root,{steps:[{...steps[0],inputs:["source.ts"],assertions:[
    {kind:"sha256",path:"result.txt",sha256:"ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"}]},steps[1]]})
  const first=run(0)
  writeFileSync(join(root,"result.txt"),"xyz")
  first({exit:0})
  expect(()=>run(1)).toThrow("Dependências")
  const retry=run(0)
  writeFileSync(join(root,"result.txt"),"abc")
  retry({exit:0})
  run(1)({exit:0})
  expect(state().delivery).toBe("verified")
  writeFileSync(join(root,"result.txt"),"abcde")
  expect(state().steps[1].state).toBe("stale")
})

test("all three efforts handle boundary sizes in bounded pages",()=>{
  if(process.env.OC_LARGE_TREE!=="1") return
  const {root,run,state,source} = fixture()
  const previous=process.env.OC_STRATEGY
  checks("one",root,{steps:[steps[0]]})
  let files=1
  try {
    for (const total of [4095,4096,4097,5211,8193,50000]) {
      while(files<total) writeFileSync(join(root,"f"+files++),"")
      for (const mode of ["Fast","Deep","Max"]) {
        process.env.OC_STRATEGY=mode
        const started=performance.now()
        run(0)({exit:0})
        expect(state().checksPassed).toBeTrue()
        console.log("tree",total,mode,Math.ceil(performance.now()-started),"ms")
        writeFileSync(source,mode+"-"+total)
        expect(state().steps[0].state).toBe("stale")
      }
    }
  } finally {
    if(previous===undefined) delete process.env.OC_STRATEGY
    else process.env.OC_STRATEGY=previous
  }
},120000)

test("metadata alone does not prove delivery",()=>{
  const {root,run,state}=fixture()
  const file=join(root,"package.apk")
  writeFileSync(file,"stale")
  checks("one",root,{steps:[{...steps[0],inputs:["source.ts"],assertions:[{kind:"regularFile",path:"package.apk"}]}]})
  const finish=run(0)
  chmodSync(file,0o600)
  utimesSync(file,1,1)
  finish({exit:0})
  expect(state().delivery).toBe("failed")
})

test("continuation honors the session, directory, cancellation and two-reminder ceiling",()=>{
  const {root,run,state}=fixture()
  checks("one",root,{steps,autoContinue:true})
  expect(completionReminder("other",root)).toBeUndefined()
  expect(completionReminder("one",root+"-other")).toBeUndefined()
  const stop=run(0)
  expect(completionReminder("one",root)).toBeUndefined()
  stop()
  expect(completionReminder("one",root)).toBeUndefined()
  run(0)({exit:7})
  disarm("one")
  expect(completionReminder("one",root)).toBeUndefined()
  for (let i=0;i<3;i++) {
    run(0)({exit:7})
    expect(Boolean(completionReminder("one",root))).toBe(i<2)
  }
  expect(state().remindersUsed).toBe(2)
})

test("rejected replacements preserve an active step and its completion",()=>{
  const {root,run,state}=fixture()
  checks("one",root,{steps})
  const plan=state().plan
  const finish=run(0)
  expect(()=>checks("one",root,{replace:plan,steps:[steps[0],{id:"unit",command:"other"}]})).toThrow()
  expect(()=>checks("one",root,{replace:plan,steps:[{id:"new",command:"other"}]})).toThrow()
  expect(state().plan).toBe(plan)
  finish({exit:0})
  expect(state().next).toEqual(["integration"])
})
