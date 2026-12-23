import path from 'node:path'
const host=process.argv.includes('--host')
const base=path.resolve(import.meta.dir,'../downloads110')
const output=await Bun.build({
  entrypoints:['./main.js','./src/photon-worker.js','./src/claude-folder-worker.js'],
  target:"bun", packages:"external",minify:{whitespace:true,syntax:true,identifiers:false},bytecode:false,
  naming:{asset:"[name].[ext]"},
  compile:{target:host?"bun-linux-x64":"bun-linux-arm64",executablePath:path.join(base,host?'bun-x64':'bun-arm'),
    outfile:host?'./oc-host':'./libopencode.so',autoloadDotenv:false,autoloadBunfig:false,autoloadTsconfig:false,autoloadPackageJson:false,
    execArgv:["--smol","--use-system-ca","--no-warnings"]},
  external:['node-gyp']
})
console.log(output.success,output.logs.map(l=>l.message).slice(0,10))
