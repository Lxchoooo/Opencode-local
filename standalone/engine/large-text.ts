import {createHash} from "node:crypto"
import fs from "node:fs/promises"
import {constants} from "node:fs"

// Literal UTF-8 search. A single enormous line is never buffered in its entirety.
// Cursor is a byte offset, not a UTF-16 index. Keep overlap for cross-block matches.
export async function searchText(root:string, absolute:string, query:string, offset=0, limit=6, signal?:AbortSignal) {
  const term=Buffer.from(query)
  if(!term.length || term.length>1024 || !Number.isSafeInteger(offset) || offset<0 ||
     !Number.isSafeInteger(limit) || limit<1 || limit>12) throw Error("Consulta ou página inválida")
  await fs.realpath(root)
  const file=await fs.realpath(absolute)
  if((await fs.lstat(absolute)).isSymbolicLink()) throw Error("Escolha um arquivo sem links simbólicos")
  const handle=await fs.open(file,constants.O_RDONLY|constants.O_NOFOLLOW|constants.O_NONBLOCK)
  try {
    const start=await handle.stat()
    if(!start.isFile() || start.size>1024**3 || start.size<offset || start.nlink!==1) throw Error("Arquivo inválido ou maior que 1 GiB")
    const window=256*1024
    const buffer=Buffer.alloc(window+term.length+320)
    const matches:{byte:number,excerpt:string}[]=[]
    let cursor=offset
    scan: while(cursor<start.size) {
      signal?.throwIfAborted()
      const from=Math.max(0,cursor-160), end=Math.min(start.size,cursor+window)
      const count=Math.min(start.size-from,buffer.length)
      for(let n=0;n<count;) {
        const read=await handle.read(buffer,n,count-n,from+n)
        if(!read.bytesRead) throw Error("Arquivo alterado durante a leitura")
        n+=read.bytesRead
      }
      const data=buffer.subarray(0,count)
      let at=cursor-from
      while((at=data.indexOf(term,at))>=0 && from+at<end) {
        matches.push({byte:from+at,excerpt:data.subarray(Math.max(0,at-144),at+term.length+144).toString("utf8")})
        at++
        if(matches.length===limit){cursor=from+at;break scan}
      }
      cursor=end
    }
    const final=await handle.stat()
    if(final.size!==start.size || final.mtimeMs!==start.mtimeMs || final.ctimeMs!==start.ctimeMs) throw Error("Arquivo mudou durante a busca")
    return {bytes:start.size,from:offset,next:cursor<start.size?cursor:null,matches}
  } finally {await handle.close()}
}

type Passage={byte:number,score:number,excerpt:string}
type Candidate=Passage & {quality:number}
type Position={byte:number,length:number,score:number,digest:string}
const pages=new Map<string,{expires:number,positions:Position[]}>()
const hash=(value:string)=>createHash("sha256").update(value).digest("hex")
const fold=(value:string)=>/[^\x00-\x7f]/.test(value)?
  value.normalize("NFD").toLowerCase().replace(/\p{M}/gu,""):value.toLowerCase()
const token=/[\p{L}\p{N}_]+/gu
const gap=512

function ranker(query:string){
  const raw=query.trim()
  const strict=/^"[^"]+"$/.test(raw)
  const phrase=fold(raw).match(token)??[]
  const words=[...new Set(phrase)]
  if(words.length<1 || words.length>12 || phrase.length>24 || words.some(w=>Buffer.byteLength(w)>96))
    throw Error("Use de 1 a 12 termos distintos de até 96 bytes")
  const ids=new Map(words.map((w,i)=>[w,i]))
  const wanted=phrase.map(w=>ids.get(w)!)
  const prefix=new Array<number>(wanted.length).fill(0)
  for(let i=1,k=0;i<wanted.length;i++){
    while(k>0&&wanted[k]!==wanted[i])k=prefix[k-1]
    if(wanted[k]===wanted[i])k++
    prefix[i]=k
  }
  const overlap=Math.max(256,Buffer.byteLength(raw)+96)
  function score(excerpt:string,left:boolean,right:boolean,core:number){
    const text=fold(excerpt)
    if(!words.some(w=>text.includes(w)))return
    const found=new Set<number>(),partial=new Set<number>()
    let seq=0,ordered=false,first=Infinity,bestSpan=Infinity,prev=-1
    const previous=new Array<number>(words.length).fill(-1)
    const starts=new Array<number>(wanted.length)
    let index=0
    const startsCore=fold(excerpt.slice(0,core)).length
    for(const m of text.matchAll(token)){
      const id=ids.get(m[0]),pos=m.index!
      if(id===undefined||pos===0&&left||pos+m[0].length===text.length&&right){
        // A long unbroken field can contain a marker attached to padding.
        if(!strict&&m[0].length>96&&pos<startsCore){
          for(let i=0;i<words.length;i++){
            const w=words[i]
            if(w.length>=4&&(m[0].startsWith(w)&&!(pos===0&&left)&&/^(.)\1{63}/u.test(m[0].slice(w.length))||
              m[0].endsWith(w)&&!(pos+m[0].length===text.length&&right)&&/^(.)\1{63}/u.test(m[0])))partial.add(i)
          }
        }
        seq=0
        continue
      }
      first=Math.min(first,pos)
      if(first>=startsCore)return
      if(prev!==id){found.add(id);prev=id}
      previous[id]=pos
      if(found.size===words.length)bestSpan=Math.min(bestSpan,pos-Math.min(...previous))
      if(!ordered){
        starts[index++%wanted.length]=pos
        while(seq>0&&id!==wanted[seq])seq=prefix[seq-1]
        if(id===wanted[seq])seq++
        if(seq===wanted.length){
          if(starts[index%wanted.length]<startsCore)ordered=true
          seq=prefix[seq-1]
        }
      }
      if(ordered)break
    }
    if(strict&&!ordered)return
    const exact=found.size
    if(exact||partial.size){
      for(const id of partial)found.add(id)
      const count=found.size
      return {score:count,quality:exact*10000+count*100+Number(ordered)*50+40/(1+bestSpan)}
    }
  }
  return {score,terms:words.length,overlap}
}

async function readFully(handle:fs.FileHandle,buf:Buffer,from:number,count:number,signal?:AbortSignal){
  for(let n=0;n<count;){
    signal?.throwIfAborted()
    const r=await handle.read(buf,n,count-n,from+n)
    if(!r.bytesRead)throw Error("Arquivo alterado durante a leitura")
    n+=r.bytesRead
  }
}

async function cached(key:string,handle:fs.FileHandle,signal?:AbortSignal){
  const saved=pages.get(key)
  if(!saved)return
  pages.delete(key)
  if(saved.expires<=Date.now())return
  const matches:Passage[]=[]
  for(const p of saved.positions){
    const buf=Buffer.alloc(p.length)
    await readFully(handle,buf,p.byte,p.length,signal)
    const excerpt=buf.toString("utf8")
    if(hash(excerpt)!==p.digest)return
    matches.push({byte:p.byte,score:p.score,excerpt})
  }
  pages.set(key,saved)
  return matches
}

// Cache only offsets, scores and digests. Check file identity before every lookup.
export async function rankedText(root:string, absolute:string, query:string, offset=0, limit=6, signal?:AbortSignal) {
  signal?.throwIfAborted()
  if(Buffer.byteLength(query)>1024 || !Number.isSafeInteger(offset) || offset<0 ||
    !Number.isSafeInteger(limit) || limit<1 || limit>12) throw Error("Consulta ou página inválida")
  const ranking=ranker(query)
  const base=await fs.realpath(root)
  const file=await fs.realpath(absolute)
  if((await fs.lstat(absolute)).isSymbolicLink()) throw Error("Escolha um arquivo sem links simbólicos")
  const handle=await fs.open(file,constants.O_RDONLY|constants.O_NOFOLLOW|constants.O_NONBLOCK)
  try{
    const first=await handle.stat({bigint:true})
    if(!first.isFile() || first.size>1073741824n || offset>first.size || first.nlink!==1n) throw Error("Arquivo inválido ou maior que 1 GiB")
    const size=Number(first.size)
    const end=Math.min(size,offset+32*1024**2)
    const version=[first.dev,first.ino,first.size,first.mtimeNs,first.ctimeNs].join("/")
    const key=hash(JSON.stringify([base,file,version,query,offset,limit]))
    const reuse=first.mtimeNs%1000000n!==0n&&first.ctimeNs%1000000n!==0n
    let matches=reuse?await cached(key,handle,signal):undefined
    if(!matches){
      const block=256*1024
      const buf=Buffer.alloc(block+ranking.overlap+16)
      const best:Candidate[]=[]
      for(let cursor=offset;cursor<end;cursor+=block){
        const from=Math.max(0,cursor-8)
        const count=Math.min(size-from,buf.length)
        await readFully(handle,buf,from,count,signal)
        for(let pos=cursor-from;pos<cursor-from+block && from+pos<end;pos+=gap){
          let left=pos,right=Math.min(count,pos+gap+ranking.overlap)
          while(left<count && left<pos+3 && (buf[left]&192)===128)left++
          while(right<count && right>left && (buf[right]&192)===128)right--
          const excerpt=buf.toString("utf8",left,right)
          const before=left>0&&/[\p{L}\p{N}\p{M}_]$/u.test(buf.toString("utf8",Math.max(0,left-4),left))
          const after=from+right<size&&/^[\p{L}\p{N}\p{M}_]/u.test(buf.toString("utf8",right,Math.min(count,right+4)))
          const core=buf.toString("utf8",left,Math.min(pos+gap,end-from)).length
          const result=ranking.score(excerpt,before,after,core)
          if(!result||best.length===limit&&best[limit-1].quality>=result.quality)continue
          best.push({byte:from+left,excerpt,...result})
          best.sort((a,b)=>b.quality-a.quality||a.byte-b.byte)
          if(best.length>limit)best.pop()
        }
      }
      matches=best.map(({byte,score,excerpt})=>({byte,score,excerpt}))
    }
    signal?.throwIfAborted()
    const final=await handle.stat({bigint:true}),current=await fs.lstat(file,{bigint:true})
    if([final,current].some(s=>!s.isFile()||s.nlink!==1n||[s.dev,s.ino,s.size,s.mtimeNs,s.ctimeNs].join("/")!==version)
      || await fs.realpath(file)!==file)throw Error("Arquivo mudou durante a busca")
    if(reuse&&matches.length&&!pages.has(key)){
      if(pages.size>=24)pages.delete(pages.keys().next().value!)
      pages.set(key,{expires:Date.now()+15000,positions:matches.map(p=>({
        byte:p.byte,length:Buffer.byteLength(p.excerpt),score:p.score,digest:hash(p.excerpt)
      }))})
    }
    return {bytes:size,from:offset,next:end<size?end:null,terms:ranking.terms,matches}
  }finally{await handle.close()}
}
