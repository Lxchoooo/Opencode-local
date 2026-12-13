import {test,expect,afterAll} from "bun:test"
import {mkdtempSync,rmSync} from "node:fs"
import {join} from "node:path"
import {tmpdir} from "node:os"
import {checks,begin} from "../engine/checks"

const previous=process.env.XDG_STATE_HOME
const dir=mkdtempSync(join(tmpdir(),"oc-steps-"))
process.env.XDG_STATE_HOME=dir
afterAll(()=>{
  rmSync(dir,{recursive:true,force:true})
  if(previous)process.env.XDG_STATE_HOME=previous
  else delete process.env.XDG_STATE_HOME
})
const steps=[{id:"unit",command:"npm test"},{id:"integration",command:"npm run integration",after:["unit"]}]
const run=(i:number)=>begin("one","shell",{command:steps[i].command})!
const state=()=>JSON.parse(checks("one",{}))

test("plan guards, dependencies and stale concurrent completion",()=>{
  expect(()=>checks("one",{steps:steps.toReversed()})).toThrow()
  checks("one",{steps})
  expect(()=>checks("one",{steps})).toThrow()
  expect(()=>run(1)).toThrow()
  const first=run(0),second=run(0)
  second({exitCode:7});first({exitCode:0})
  expect(state().steps[0].exit).toBe(7)
  run(0)({exitCode:0})
  run(1)({shellID:"pending",exitCode:0})
  expect(state().checksPassed).toBeFalse()
  run(1)({exitCode:0})
  expect(state().checksPassed).toBeTrue()
  expect(JSON.parse(checks("other",{})).steps).toEqual([])
  run(0)({exitCode:0})
  expect(state().checksPassed).toBeFalse()
  const late=run(1)
  begin("one","edit",{})
  late({exitCode:0})
  expect(state().steps.every((s:any)=>s.state==="pending")).toBeTrue()
})
