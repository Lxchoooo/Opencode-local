use jni::{JNIEnv, objects::{GlobalRef, JObject, JString, JValue}, sys::{jboolean, jint}};
use opencode_rust_engine::{clipped, Config, Decision, Event, Session, Workspace};
use serde_json::json;
use std::{io::Read, path::PathBuf, sync::{atomic::{AtomicBool,Ordering}, mpsc::{self,Receiver,SyncSender}, Arc, Mutex, OnceLock}};

struct Ui { activity: GlobalRef, inputs: Vec<GlobalRef>, output: GlobalRef, status: GlobalRef }
struct Runtime {
    ui: Option<Ui>, directory: PathBuf, events: Receiver<Event>, sender: SyncSender<Event>,
    decision: Option<SyncSender<Decision>>, cancel: Arc<AtomicBool>, busy: Arc<AtomicBool>,
    transcript: String, current: String, approving: bool,
}
static RUNTIME: OnceLock<Mutex<Runtime>> = OnceLock::new();
fn tail(text: &str, max: usize) -> String {
    let mut start=text.len().saturating_sub(max);
    while !text.is_char_boundary(start) {start+=1;}
    text[start..].to_owned()
}
fn call_text(env: &mut JNIEnv, object: &JObject, method: &str, text: &str) -> jni::errors::Result<()> {
    let text = JObject::from(env.new_string(text)?);
    env.call_method(object,method,"(Ljava/lang/CharSequence;)V",&[JValue::Object(&text)])?;
    Ok(())
}
fn widget<'a>(env: &mut JNIEnv<'a>, activity: &JObject, class: &str) -> jni::errors::Result<JObject<'a>> {
    env.new_object(class,"(Landroid/content/Context;)V",&[JValue::Object(activity)])
}
fn add(env: &mut JNIEnv, parent: &JObject, child: &JObject) -> jni::errors::Result<()> {
    env.call_method(parent,"addView","(Landroid/view/View;)V",&[JValue::Object(child)])?; Ok(())
}
fn read_text(env: &mut JNIEnv, object: &JObject) -> jni::errors::Result<String> {
    let editable = env.call_method(object,"getText","()Landroid/text/Editable;",&[])?.l()?;
    let string = env.call_method(editable,"toString","()Ljava/lang/String;",&[])?.l()?;
    let text = env.get_string(&JString::from(string))?.into(); Ok(text)
}
fn status(env: &mut JNIEnv, runtime: &Runtime, text: &str) {
    if let Some(ui) = &runtime.ui { let _ = call_text(env,ui.status.as_obj(),"setText",text); }
}
fn setup(env: &mut JNIEnv, activity: JObject, path: String) -> jni::errors::Result<()> {
    let runtime = RUNTIME.get_or_init(|| {
        let (sender, events) = mpsc::sync_channel(64);
        Mutex::new(Runtime { ui:None,directory:PathBuf::from(&path),events,sender,decision:None,
            cancel:Arc::new(AtomicBool::new(false)),busy:Arc::new(AtomicBool::new(false)),
            transcript:String::new(),current:String::new(),approving:false })
    });
    let mut runtime = runtime.lock().unwrap_or_else(|e| e.into_inner());
    let scroll = widget(env,&activity,"android/widget/ScrollView")?;
    let column = widget(env,&activity,"android/widget/LinearLayout")?;
    env.call_method(&column,"setOrientation","(I)V",&[JValue::Int(1)])?;
    env.call_method(&column,"setPadding","(IIII)V",&[JValue::Int(24),JValue::Int(16),JValue::Int(24),JValue::Int(24)])?;
    add(env,&scroll,&column)?;
    let title = widget(env,&activity,"android/widget/TextView")?;
    call_text(env,&title,"setText","OpenCode Local Rust")?;
    env.call_method(&title,"setTextSize","(F)V",&[JValue::Float(22.0)])?;
    add(env,&column,&title)?;
    let settings: serde_json::Value = std::fs::File::open(runtime.directory.join("provider.json")).ok().and_then(|f| { let mut b=Vec::new(); f.take(16385).read_to_end(&mut b).ok()?; if b.len()>16384 {None} else {serde_json::from_slice(&b).ok()} }).unwrap_or(json!({}));
    let default_endpoint = settings["endpoint"].as_str().unwrap_or("https://openrouter.ai/api/v1");
    let default_model = settings["model"].as_str().unwrap_or("");
    let mut inputs = Vec::new();
    for (index,hint,value) in [(0,"Endpoint HTTPS compatível com Chat Completions",default_endpoint),(1,"ID do modelo (inclua :free quando aplicável)",default_model),(2,"Chave da API — somente em memória",""),(3,"Descreva a tarefa no projeto privado","")] {
        let input = widget(env,&activity,"android/widget/EditText")?;
        call_text(env,&input,"setHint",hint)?; call_text(env,&input,"setText",value)?;
        let kind = if index==2 { 129 } else if index==3 { 131073 } else { 1 };
        env.call_method(&input,"setInputType","(I)V",&[JValue::Int(kind)])?;
        let filters = env.new_object_array(1,"android/text/InputFilter",JObject::null())?;
        let filter = env.new_object("android/text/InputFilter$LengthFilter","(I)V",&[JValue::Int(if index==3 {16384} else if index==2 {8192} else {2048})])?;
        env.set_object_array_element(&filters,0,filter)?;
        let filters = JObject::from(filters);
        env.call_method(&input,"setFilters","([Landroid/text/InputFilter;)V",&[JValue::Object(&filters)])?;
        if index==2 { env.call_method(&input,"setImportantForAutofill","(I)V",&[JValue::Int(2)])?; }
        add(env,&column,&input)?; inputs.push(env.new_global_ref(input)?);
    }
    for (id,label) in [(0,"Enviar"),(1,"Interromper"),(2,"Autorizar esta operação"),(3,"Negar operação"),(4,"Nova conversa"),(5,"Medir memória deste processo")] {
        let button = widget(env,&activity,"android/widget/Button")?;
        call_text(env,&button,"setText",label)?;
        env.call_method(&activity,"listen","(Landroid/view/View;I)V",&[JValue::Object(&button),JValue::Int(id)])?;
        add(env,&column,&button)?;
    }
    let state = widget(env,&activity,"android/widget/TextView")?;
    call_text(env,&state,"setText","Projeto privado em files/project. Sem permissões de armazenamento externo. Histórico no dispositivo; mensagens e trechos de arquivos usados na conversa são enviados ao provedor escolhido. Escritas e comandos exigem autorização individual. Comandos podem acessar todos os dados permitidos ao UID do aplicativo.")?;
    add(env,&column,&state)?;
    let output = widget(env,&activity,"android/widget/TextView")?;
    env.call_method(&output,"setTextIsSelectable","(Z)V",&[JValue::Bool(1)])?;
    env.call_method(&output,"setTextSize","(F)V",&[JValue::Float(14.0)])?;
    if runtime.transcript.is_empty() {
        if let Ok(session) = Session::load(&runtime.directory.join("session.json")) {
            for message in session.messages {
                if let Some(content) = message["content"].as_str() {
                    if message["role"]=="assistant" || message["role"]=="user" {
                        runtime.transcript.push_str(&format!("\n{}\n{content}\n",if message["role"]=="user" {"Você"} else {"OpenCode"}));
                    }
                }
            }
            runtime.transcript = tail(&runtime.transcript,32*1024);
        }
    }
    call_text(env,&output,"setText",&runtime.transcript)?;
    add(env,&column,&output)?;
    env.call_method(&activity,"setContentView","(Landroid/view/View;)V",&[JValue::Object(&scroll)])?;
    runtime.ui=Some(Ui { activity:env.new_global_ref(activity)?,inputs,output:env.new_global_ref(output)?,status:env.new_global_ref(state)? });
    Ok(())
}
#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeCreate(mut env: JNIEnv, activity: JObject, path: JString) {
    let result = (|| { let path: String = env.get_string(&path)?.into(); setup(&mut env,activity,path) })();
    if result.is_err() { let _=env.exception_describe(); let _=env.exception_clear(); }
}
#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeAction(mut env: JNIEnv, _: JObject, action: jint) {
    let Some(lock)=RUNTIME.get() else{return};
    let mut runtime=lock.lock().unwrap_or_else(|e| e.into_inner());
    match action {
        1 => { runtime.cancel.store(true,Ordering::Relaxed); if let Some(tx)=&runtime.decision { let _=tx.try_send(Decision::Deny); } status(&mut env,&runtime,"Interrupção solicitada. A rede pode levar até 30 s para liberar a leitura."); },
        2 | 3 => {
            if runtime.approving {
                if let Some(tx)=&runtime.decision { let _=tx.try_send(if action==2 {Decision::Approve} else {Decision::Deny}); }
                runtime.approving=false;
            }
        },
        4 => {
            if runtime.busy.load(Ordering::Relaxed) { status(&mut env,&runtime,"Interrompa a tarefa antes de limpar a conversa."); return; }
            match std::fs::remove_file(runtime.directory.join("session.json")) {
                Ok(()) => {}, Err(e) if e.kind()==std::io::ErrorKind::NotFound=>{}, Err(_)=>{status(&mut env,&runtime,"Não foi possível limpar o histórico.");return;}
            }
            runtime.transcript.clear();runtime.current.clear();
            if let Some(ui)=&runtime.ui { let _=call_text(&mut env,ui.output.as_obj(),"setText",""); }
        },
        5 => {
            if let Some(ui)=&runtime.ui {
                let _=env.call_method(ui.activity.as_obj(),"memory","()V",&[]);
            }
        },
        0 => {
            if runtime.busy.load(Ordering::Relaxed) { status(&mut env,&runtime,"Uma tarefa já está ativa."); return; }
            let Some(ui)=&runtime.ui else{return};
            let values:Result<Vec<_>,_>=ui.inputs.iter().map(|input|read_text(&mut env,input.as_obj())).collect();
            let Ok(values)=values else{return};
            if values[3].trim().is_empty() {return}
            let config=Config{endpoint:values[0].trim().into(),model:values[1].trim().into(),key:values[2].trim().into()};
            let _=std::fs::write(runtime.directory.join("provider.json"),json!({"endpoint":config.endpoint,"model":config.model}).to_string());
            let directory=runtime.directory.clone(); let prompt=clipped(&values[3],16*1024);
            runtime.current=format!("\nVocê\n{prompt}\n\nOpenCode\n");
            runtime.cancel.store(false,Ordering::Relaxed);runtime.busy.store(true,Ordering::Relaxed);
            let cancel=runtime.cancel.clone();let sender=runtime.sender.clone();
            let (decision,decisions)=mpsc::sync_channel(1); runtime.decision=Some(decision);
            let _=std::thread::Builder::new().name("oc-agent".into()).stack_size(512*1024).spawn(move||{
                let result=(||{
                    let mut session=Session::load(&directory.join("session.json"))?;
                    let workspace=Workspace::open(&directory.join("project"))?;
                    let result=opencode_rust_engine::run(config,&mut session,&workspace,prompt,&sender,&decisions,cancel);
                    if result.is_ok() { session.save(&directory.join("session.json"))?; }
                    result
                })();
                let _=sender.send(match result {Ok(())=>Event::Finished("Etapas do modelo concluídas. Confira as evidências e códigos de saída das ferramentas.".into()),Err(e)=>Event::Error(e)});

            }).map_err(|_|{runtime.busy.store(false,Ordering::Relaxed);status(&mut env,&runtime,"Não foi possível iniciar o worker.");});
        },
        _=>{}
    }
}
#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativePoll(mut env: JNIEnv, _: JObject) -> jboolean {
    let Some(lock)=RUNTIME.get() else{return 0};
    let mut runtime=lock.lock().unwrap_or_else(|e|e.into_inner());
    let mut changed=false;
    for _ in 0..64 {
        let Ok(event)=runtime.events.try_recv() else {break};
        match event {
            Event::Delta(text)=>{runtime.current.push_str(&text);runtime.current=tail(&runtime.current,32*1024);changed=true;},
            Event::State(text)=>status(&mut env,&runtime,&text),
            Event::Result(text)=>{
                runtime.current.push_str(&format!("\n\nResultado real da ferramenta\n{text}\n"));
                runtime.current=tail(&runtime.current,32*1024);changed=true;
            },
            Event::Approval(text)=>{
                runtime.approving=true;
                runtime.current.push_str(&format!("\n\nOperação aguardando autorização individual\n{text}\n"));
                runtime.current=clipped(&runtime.current,32*1024);
                status(&mut env,&runtime,"Leia a operação e seus argumentos abaixo antes de autorizar.");changed=true;
            },
            Event::Finished(text)|Event::Error(text)=>{
                runtime.busy.store(false,Ordering::Release);
                status(&mut env,&runtime,&text);
                runtime.current.push_str(&format!("\n\n{text}\n"));
                let current=std::mem::take(&mut runtime.current);
                runtime.transcript.push_str(&current);
                runtime.transcript=tail(&runtime.transcript,32*1024);
                runtime.approving=false;runtime.decision=None;changed=true;
            }
        }
    }
    if changed {
        if let Some(ui)=&runtime.ui { let _=call_text(&mut env,ui.output.as_obj(),"setText",&format!("{}{}",runtime.transcript,runtime.current)); }
    }
    u8::from(runtime.busy.load(Ordering::Acquire) && !runtime.approving)
}
#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeDestroy(_: JNIEnv, _: JObject) {
    if let Some(lock)=RUNTIME.get() {
        let mut runtime=lock.lock().unwrap_or_else(|e|e.into_inner());
        runtime.cancel.store(true,Ordering::Relaxed);
        if let Some(tx)=&runtime.decision {let _=tx.try_send(Decision::Deny);}
        while runtime.events.try_recv().is_ok() {}
        runtime.ui=None;
    }
}
