import fs from "node:fs"
import path from "node:path"
import assert from "node:assert/strict"
import {projectRequest} from "../engine/project-hub.ts"

const home=fs.realpathSync(process.argv[2]+"/standalone")
const hub=process.env.OC_PROJECT_HUB=home+"/project-hub"
const [a,b]=fs.readFileSync(home+"/ids","utf8").split("\n")
const room=n=>home+"/projects/oc-chat-"+"0".repeat(31)+n
const req=Object.freeze({system:Object.freeze([{type:"text",text:"base"}]),messages:[],tools:[]})
process.env.OC_ANDROID_MANAGED="0"
assert.equal(projectRequest(req,room(0)),req)
process.env.OC_ANDROID_MANAGED="1"
const load=n=>projectRequest(req,room(n)).system.at(-1).text
for(const i of [0,1]){
  assert.match(load(i),/Regra exclusiva A/)
  assert.match(load(i),/Memória exclusiva A/)
  assert.match(load(i),/Skill autorizada A/)
  assert.doesNotMatch(load(i),/exclusiva B|desligada/)
}
assert.match(load(2),/Regra exclusiva B/)
assert.doesNotMatch(load(2),/exclusiva A|Skill autorizada A/)
assert.equal(projectRequest(req,home),req)
const dir=path.join(hub,"data",a)
const rules=path.join(home,"projects",a,"AGENTS.md")
fs.writeFileSync(rules,"Regra modificada")
assert.match(load(0),/Regra modificada/)
fs.rmSync(dir+"/skills/validar/enabled")
assert.doesNotMatch(load(0),/Skill autorizada A/)
fs.rmSync(rules)
fs.symlinkSync(path.join(home,"projects",b,"AGENTS.md"),rules)
assert.doesNotMatch(load(0),/Regra exclusiva B/)
assert.equal(req.system.length,1)
console.log("Java → motor TS OK · projeto correto, alteração sem reinício, desligamento e links")
