import fs from "node:fs"
import {isIP} from "node:net"

export function traceIP(body:string) {
  const lines=new Map(body.split(/\r?\n/).map(line=>[line.slice(0,line.indexOf("=")),line.slice(line.indexOf("=")+1)] as const))
  const ip=lines.get("ip")??""
  if(!isIP(ip) || !["on","plus"].includes(lines.get("warp")??"")) throw Error("WARP not verified")
  return ip
}

// Probe from the same fetch implementation used by the engine. Only while explicitly enabled.
export function watchWarp() {
  const file=process.env.OC_WARP_PROOF
  if(!file || !process.env.HTTPS_PROXY) return ()=>{}
  let alive=true, running=false, last=0, previous=""
  const check=()=>{
    try { return fs.readFileSync(file+".request","utf8").trim() } catch { return "" }
  }
  async function verify(){
    if(running || !alive) return
    const id=check()
    if(!/^[0-9a-f-]{36}$/.test(id) || (id===previous && Date.now()-last>=0 && Date.now()-last<60000)) return
    running=true
    let status="failed"
    try {
      const response=await fetch("https://www.cloudflare.com/cdn-cgi/trace",{
        redirect:"error",signal:AbortSignal.timeout(9000),headers:{"Cache-Control":"no-cache","Connection":"close"}
      })
      if(!response.ok) throw Error()
      const body=await response.text()
      if(body.length>8192) throw Error()
      status=traceIP(body)
    } catch {}
    // Drop a late response from a previous relay or a terminated process.
    try {
      if (alive && id===check()) {
        fs.writeFileSync(file+".new",id+" "+status,{mode:0o600})
        fs.renameSync(file+".new",file)
        previous=id
        last=Date.now()
      }
    } catch {} finally {running=false}
  }
  void verify()
  const timer=setInterval(verify,2500)
  timer.unref()
  return ()=>{alive=false;clearInterval(timer)}
}

// Some clients override Bun's proxy discovery. Keep loopback MCP, preview and the engine API direct.
export function warpOptions(input:string|URL|Request, init:RequestInit|undefined, relay:string) {
  const u=new URL(typeof input==="string"?input:input instanceof URL?input.href:input.url)
  const host=u.hostname.toLowerCase()
  if(!["http:","https:"].includes(u.protocol) || host==="localhost" || host.endsWith(".localhost") ||
     host.startsWith("127.") && isIP(host)===4 || host==="[::1]") return init
  return {...init,proxy:relay}
}

export function routeEngineFetch() {
  const relay=process.env.HTTPS_PROXY
  if(!process.env.OC_WARP_PROOF || !relay) return
  const proxy=new URL(relay)
  if(proxy.hostname!=="127.0.0.1" || proxy.protocol!=="http:" || !proxy.port) throw Error("Invalid local relay")
  globalThis.fetch=new Proxy(globalThis.fetch,{
    apply(fetch,receiver,args){
      return Reflect.apply(fetch,receiver,[args[0],warpOptions(args[0],args[1],relay)])
    }
  })
}
