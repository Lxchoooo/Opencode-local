import {test,expect} from "bun:test"
import {resolve} from "node:path"
import {analyze as query, versionOf} from "../engine/intelligence"
const ts=(await import(resolve(process.env.OPENCODE_SOURCE!,"node_modules/.bun/typescript@6.0.3/node_modules/typescript/lib/typescript.js"))).default
const analyze=(sources:Parameters<typeof query>[0],input:Parameters<typeof query>[1])=>query(sources,input,ts)
const source=(text:string)=>[{file:"/virtual/a.ts",text}]
test("incremental versions, no stale symbols, diagnostics and pages",async()=>{
  const run=async(text:string,action="symbols",skip=0)=>JSON.parse((await analyze(source(text),{action,skip})).output)
  expect((await run("function old(){}")).rows[0].name).toBe("old")
  expect((await run("function fresh(){}")).rows[0].name).toBe("fresh")
  expect((await run("const a:string=2","diagnostics")).count).toBeGreaterThan(0)
  const text=Array.from({length:101},(_,i)=>"const s"+i+"="+i).join("\n")
  expect((await run(text)).next).toBe(100)
  expect((await run(text,"symbols",100)).rows[0].name).toBe("s100")
})
test("refuse collisions, stale revisions, local shorthand and property changes",async()=>{
  for(const body of ["const y=2;return x","return {x}","return eval('x')","return x"]){
    const text="function f(x:number){"+body+"}"
    await expect(analyze(source(text),{line:1,column:12,action:"rename_local",newName:"y",
      revision:body==="return x"?"stale":versionOf(text)})).rejects.toThrow()
  }
})
