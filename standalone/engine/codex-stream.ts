type Event={type:string,id?:string,text?:string,[key:string]:any}

// Token events are sent directly to the transcript. Tools still wait for MCP.
export class LiveText {
  private open=new Set<string>()
  private seen=new Set<string>()
  private blocked=false
  private started=false
  private bytes=0
  private enabled:boolean
  constructor(enabled:boolean){this.enabled=enabled}
  get published(){return this.started}
  collect=(event:Event,events:Event[]):Event[]=>{
    if(events.length>=16384)throw Error("Excessive provider events")
    if(typeof event.text==="string"){
      this.bytes+=event.text.length
      if(this.bytes>4*1024*1024)throw Error("Excessive provider output")
    }
    // Partial tool payloads sometimes contain a full copy per token.
    if(event.type==="tool-input-delta")return []
    const tail=events.at(-1)
    if(tail&&event.type==="text-delta"&&tail.type===event.type&&tail.id===event.id&&
       typeof tail.text==="string"&&tail.text.length<8192&&typeof event.text==="string"&&!tail.native&&!event.native){
      events[events.length-1]={...tail,text:tail.text+event.text}
    }else events.push(event)
    if(!this.enabled||!event.id)return []
    const id=event.id
    if(event.type==="text-start")return []
    if(event.type==="text-end"){
      if(this.open.delete(id))return [event]
      return []
    }
    if(event.type!=="text-delta"||typeof event.text!=="string"||!event.text)return []
    if(this.open.has(id))return [event]
    if(this.seen.has(id)||this.blocked)return []
    if(!event.text.trim()||event.text.trimStart().startsWith("<")){
      this.blocked=true
      return []
    }
    const first=events.find(e=>e.type==="text-start"&&e.id===id)
    if(!first){this.blocked=true;return []}
    this.open.add(id)
    this.seen.add(id)
    this.started=true
    return [first,event]
  }
  remainder(events:Event[]){
    if(!this.published)return events
    const closes=[...this.open].map(id=>({type:"text-end",id}))
    this.open.clear()
    return [...closes,...events.filter(e=>!e.type.startsWith("text-")||!e.id||!this.seen.has(e.id))]
  }
}
