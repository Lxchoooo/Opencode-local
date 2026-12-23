// Offline compatibility runner for the existing pure TS suites when Bun isn't installed.
// Copy to a temporary directory. Only adapt module imports and test-runner APIs.
import fs from 'node:fs'
import path from 'node:path'
import os from 'node:os'
import {spawnSync} from 'node:child_process'
const tmp=fs.mkdtempSync(path.join(os.tmpdir(),'oc-tests-'))
try {
  const suites=['guard','checks','screen-scope','patch-journal','openrouter-catalog']
  fs.writeFileSync(path.join(tmp,'package.json'),'{"type":"module"}')
  for (const folder of ['engine','tests']){
    fs.mkdirSync(path.join(tmp,folder))
    for(const name of fs.readdirSync('standalone/'+folder)){
      if(!name.endsWith('.ts'))continue
      const source=fs.readFileSync('standalone/'+folder+'/'+name,'utf8')
        .replace(/from "(\.{1,2}\/[^"]+?)(?<!\.ts)"/g,'from "$1.ts"')
        .replaceAll('"bun:test"','"../compat.mjs"')
        .replaceAll('"bun:sqlite"','"../sqlite.mjs"')
        .replaceAll('import.meta.dir,','import.meta.dirname,')
      fs.writeFileSync(path.join(tmp,folder,name),source)
    }
  }
  fs.writeFileSync(path.join(tmp,'sqlite.mjs'),`
    import {DatabaseSync} from 'node:sqlite'
    export class Database extends DatabaseSync {query(sql){return this.prepare(sql)}}
  `)
  fs.writeFileSync(path.join(tmp,'compat.mjs'),`
    export {test,afterEach} from 'node:test'
    import assert from 'node:assert/strict'
    import {spawn} from 'node:child_process'
    import {Readable} from 'node:stream'
    globalThis.Bun={spawn:([cmd,...args],opts)=>{
      const p=spawn(cmd,args,{env:opts.env,stdio:['ignore','ignore','pipe']})
      return {stderr:Readable.toWeb(p.stderr),exited:new Promise(r=>p.once('exit',(c,s)=>r(s==='SIGKILL'?137:c)))}
    }}
    const check=(text)=>e=>text==null || (text instanceof RegExp?text.test(e.message):e.message.includes(text))
    export function expect(v,m){
      return {
        toBe:x=>assert.equal(v,x,m), toEqual:x=>assert.deepEqual(v,x,m),
        toMatchObject:x=>assert.partialDeepStrictEqual(v,x,m), toContain:x=>assert(v.includes(x),m),
        toBeTrue:()=>assert.equal(v,true,m), toBeTruthy:()=>assert(v,m),toBeFalse:()=>assert.equal(v,false,m),
        toBeUndefined:()=>assert.equal(v,undefined,m), toBeGreaterThan:x=>assert(v>x,m),
        toHaveLength:x=>assert.equal(v.length,x,m), toBeCloseTo:(x,d=2)=>assert(Math.abs(v-x)<0.5*10**(-d),m),
        toThrow:x=>assert.throws(v,check(x),m), rejects:{toThrow:x=>assert.rejects(v,check(x),m)},
        not:{toContain:x=>assert(!v.includes(x),m),toBe:x=>assert.notEqual(v,x,m)}
      }
    }
  `)
  const result=spawnSync(process.execPath,['--experimental-strip-types','--test',...suites.map(s=>'tests/'+s+'.test.ts')],{cwd:tmp,stdio:'inherit'})
  process.exitCode=result.status??1
}finally{fs.rmSync(tmp,{recursive:true,force:true})}
