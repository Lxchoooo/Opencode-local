// Run alongside the staged Android adapter using the engine's Bun dependencies.
import { afterAll, expect, test } from "bun:test"
import { Effect } from "effect"

const calls: string[] = []
let returned: string | undefined
import { androidWait, startManagedDevice, waitOnDevice } from "./managed-device"
process.env.XDG_DATA_HOME = process.cwd() + "/fixture"
process.env.OC_ANDROID_MANAGED = "1"
process.env.OPENCODE_CONFIG_CONTENT = JSON.stringify({mcp:{servers:{android_device:{
  url:"http://127.0.0.1:9999/mcp", headers:{Authorization:"Bearer " + "x".repeat(43)}
}}}})
const close = startManagedDevice()!
const original = globalThis.fetch
afterAll(() => { globalThis.fetch = original; close() })
globalThis.fetch = (async (_url, init) => {
  const rpc = JSON.parse(String(init?.body))
  expect(rpc.method).toBe("tools/call")
  calls.push(rpc.params.name)
  const args = rpc.params.arguments
  const text = JSON.stringify({html_url:returned ?? args.url, id:args.id})
  return Response.json({id:rpc.id, result:{content:[{type:"text",text}]}})
}) as typeof fetch
const { configureAndroidWaits, startAndroidWait, track } = await import("./android-wait-job")

test("one active observer and delivery per session, agent, tool and target", async () => {
  const rows: any[] = []
  const live = new Set<string>()
  let listeners = 0
  const services: any = { jobs: {
    pendingBackground: Effect.sync(() => rows.slice()),
    get: (id: string) => Effect.sync(() => live.has(id) ? rows.find(row => row.id === id) : undefined),
    start: (job: any) => Effect.gen(function* () {
      yield* Effect.yieldNow
      if (!rows.some(r => r.id === job.id)) rows.push({...job, status:"running"})
      live.add(job.id)
      yield* job.run
    }),
    wait: () => Effect.sync(() => { listeners++; return {} }),
  }}
  configureAndroidWaits(services)
  let n = 0
  const url = "https://github.com/owner/repo/actions/runs/42"
  function request(target = url, sessionID = "one", agent = "build", tool = "github_action_wait") {
    const id = String(++n)
    return Effect.runPromise(startAndroidWait(androidWait(tool, {url:target,id:target})!, {id, messageID:id, sessionID, agent} as any)!)
  }
  expect(androidWait("github_action_wait", {url:url+"/attempts/2"})).toBeUndefined()
  const results = await Promise.all(Array.from({length:16}, () => request()))
  expect(new Set(results.map(r => r.output.jobID)).size).toBe(1)
  const first = rows[0]
  expect([rows.length,calls.length,listeners]).toEqual([1,1,1])
  expect((await request(url.replace("repo","Repo"))).output.jobID).toBe(first.id)
  expect([rows.length,calls.length,listeners]).toEqual([1,1,1])
  live.clear() // durable row before restart authorization
  expect((await request()).output.state).toBe("unconfirmed")
  let checks = 0
  const resume = () => Effect.runPromise(track(services,first.recovery,first,Effect.sync(() => { checks++ })))
  await Promise.all([resume(),resume()])
  expect([checks,calls.length,listeners]).toEqual([1,2,2])
  const snapshot = {...first}
  const delayed = () => Effect.runPromise(track(services, snapshot.recovery, snapshot, Effect.sync(() => { checks++ })))
  first.status = "completed"
  await delayed() // resident terminal generation
  live.delete(first.id)
  for (const status of ["completed","cancelled","error"]) {
    first.status = status
    await delayed()
  }
  rows.shift()
  await delayed() // delivered
  rows.unshift({...snapshot, notificationID:"replacement"})
  await delayed()
  rows[0] = {...snapshot, recovery:{...snapshot.recovery, sessionID:"different"}}
  await delayed()
  rows[0] = {...snapshot, status:"completed"}
  expect([checks,calls.length,listeners]).toEqual([1,2,2])
  await request(url+"1")
  await request(url.replace("repo","other"))
  await request(url,"two")
  await request(url,"one","review")
  await request("00000000-0000-0000-0000-000000000000","one","build","apklint_wait")
  expect(rows.length).toBe(6)
  for (const status of ["cancelled","completed","error"]) {
    const current = rows.at(-1)!
    current.status = status
    live.delete(current.id)
    expect((await request(current.recovery.target,"one","build","apklint_wait")).output.jobID).not.toBe(current.id)
  }
  expect(calls).toEqual([...Array(6).fill("github_action_wait"),...Array(4).fill("apklint_wait")])
})

test("bridge result identity preserves repo and run", async () => {
  const url = "https://github.com/owner/repo/actions/runs/42"
  const observe = () => Effect.runPromise(Effect.exit(waitOnDevice(androidWait("github_action_wait", {url})!, Date.now()+30000)))
  try {
    returned = url.replace("owner/repo","Owner/Repo")
    expect((await observe())._tag).toBe("Success")
    for (returned of [url+"1", url.replace("repo","other"), url+"/attempts/1"]) {
      expect((await observe())._tag).toBe("Failure")
    }
  } finally {
    returned = undefined
  }
})
