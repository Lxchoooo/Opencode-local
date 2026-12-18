#![forbid(unsafe_code)]
mod archive;
mod provider;
use rusqlite::{Connection, OptionalExtension, params};
use serde_json::{Value, json};
use std::{
    env,
    io::{self, Read, Write},
    process,
    sync::{
        Arc,
        atomic::{AtomicUsize, Ordering},
    },
    time::{Duration, Instant},
};
use tiny_http::Header;
use tiny_http::{Request, Response, Server};

fn header(req: &Request, name: &'static str) -> Option<String> {
    req.headers()
        .iter()
        .find(|h| h.field.equiv(name))
        .map(|h| h.value.to_string())
}
fn send(req: Request, status: u16, v: Value) {
    let _ = req.respond(
        Response::from_string(v.to_string())
            .with_status_code(status)
            .with_header(Header::from_bytes("Content-Type", "application/json").unwrap()),
    );
}
fn error(req: Request, status: u16, code: &str) {
    send(req, status, json!({"error":{"code":code}}))
}
fn event(db: &Connection, id: &str, kind: &str, data: Value) -> rusqlite::Result<()> {
    let session: String =
        db.query_row("SELECT chat FROM turns WHERE id=?", [id], |row| row.get(0))?;
    let v = json!({"requestID":id,"messageID":format!("msg_{id}"),"sessionID":session,"type":kind,"data":data});
    db.execute("INSERT INTO events(payload) VALUES(?)", [v.to_string()])?;
    Ok(())
}
fn permissions(db: &Connection, session: &str) -> rusqlite::Result<Vec<Value>> {
    db.prepare(
        "SELECT id,prompt FROM turns WHERE chat=? AND state='waiting' ORDER BY seq LIMIT 32",
    )?
    .query_map([session], |row| {
        let id: String = row.get(0)?;
        Ok(
            json!({"id":format!("ask_{id}"),"requestID":id,"toolID":format!("tool_{id}"),
               "text":row.get::<_,String>(1)?,"state":"waiting"}),
        )
    })?
    .collect()
}
enum Plan<'a> {
    Echo(&'a str),
    Counter,
    ValidateJson(&'a str),
}

struct FixtureProvider;
impl FixtureProvider {
    fn plan(prompt: &str) -> Plan<'_> {
        if prompt == "/counter" {
            Plan::Counter
        } else if let Some(input) = prompt.strip_prefix("/validate-json ") {
            Plan::ValidateJson(input)
        } else {
            Plan::Echo(prompt)
        }
    }
}

fn conversation_context(
    db: &Connection,
    local: &provider::Local,
    session: &str,
    replay: Option<&str>,
) -> rusqlite::Result<Value> {
    // Rebuild a replay from the turns that existed before its original submission.
    let mut stmt = db.prepare(
        "SELECT t.id,t.prompt,t.response FROM turns t JOIN provider_turns p ON p.turn=t.id
         WHERE t.chat=? AND p.model=? AND p.port=? AND t.state='completed'
         AND t.seq < coalesce((SELECT seq FROM turns WHERE id=?),9223372036854775807)
         ORDER BY t.seq DESC LIMIT 3",
    )?;
    let mut rows = stmt.query(params![session, local.model, local.port, replay])?;
    let mut entries = Vec::new();
    let mut bytes = 0;
    while let Some(row) = rows.next()? {
        let id: String = row.get(0)?;
        let prompt: String = row.get(1)?;
        let answer: String = row.get(2)?;
        let size = prompt.len() + answer.len();
        if answer.trim().is_empty() || bytes + size > 4096 {
            break;
        }
        entries.push(json!({"id":format!("assistant_{id}"),"role":"assistant","content":answer}));
        entries.push(json!({"id":format!("user_{id}"),"role":"user","content":prompt}));
        if json!(entries).to_string().len() > 6144 {
            entries.truncate(entries.len() - 2);
            break;
        }
        bytes += size;
    }
    if entries.is_empty() {
        return Ok(Value::Null);
    }
    entries.reverse();
    Ok(json!({"source":session,"scope":"conversation","entries":entries,"bytes":bytes}))
}

// Native receipts bind ordered message IDs to the session instead of an archive hash.
fn receipt_origin(preview: &Value) -> Option<&str> {
    if preview["scope"] == "conversation" {
        Some("conversation-v1")
    } else {
        preview["digest"].as_str()
    }
}

fn preview_context(
    db: &Connection,
    store: Option<&Connection>,
    local: Option<&provider::Local>,
    session: &str,
    replay: Option<&str>,
) -> rusqlite::Result<Value> {
    let Some(local) = local else {
        return Ok(Value::Null);
    };
    let parent = db
        .query_row(
            "SELECT source,digest FROM chats WHERE id=? AND source IS NOT NULL",
            [session],
            |r| Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?)),
        )
        .optional()?;
    let mut value = match (parent, store) {
        (Some((source, digest)), Some(store)) => archive::context(store, &source, &digest)?,
        (Some(_), None) => return Ok(Value::Null),
        (None, _) => conversation_context(db, local, session, replay)?,
    };
    if !value.is_null() {
        value["model"] = json!(local.model);
        value["port"] = json!(local.port);
        value["chat"] = json!(session);
    }
    Ok(value)
}

fn route(
    archive: Option<&Connection>,
    local: Option<&provider::Local>,
    db: &mut Connection,
    method: &str,
    path: &str,
    v: Value,
) -> rusqlite::Result<(u16, Value)> {
    let ok = (200, json!({"data":true}));
    let conflict = (409, json!({"error":{"code":"state_conflict"}}));
    let invalid = (400, json!({"error":{"code":"invalid_request"}}));
    match (method, path) {
        ("GET", "/api/info") => {
            return Ok((
                200,
                json!({"version":"rust-mock-v1","pid":process::id(),"model":provider::model(local)}),
            ));
        }
        ("GET", "/api/session") => {
            let rows=db.prepare("SELECT id,source,digest FROM chats ORDER BY rowid DESC LIMIT 100")?
                .query_map([],|r|Ok(json!({"id":r.get::<_,String>(0)?,"source":r.get::<_,Option<String>>(1)?,"digest":r.get::<_,Option<String>>(2)?})))?
                .collect::<Result<Vec<_>,_>>()?;
            return Ok((200, json!({"data":rows})));
        }
        ("POST", "/api/session") => {
            if v == json!({}) {
                return Ok((200, json!({"data":{"id":"ses_mock"}})));
            }
            let Some(id) = v["id"].as_str().filter(|s| {
                s.starts_with("ses_")
                    && s.len() <= 64
                    && s.len() > 4
                    && s.bytes().all(|c| c.is_ascii_alphanumeric() || c == b'_')
            }) else {
                return Ok(invalid);
            };
            let origin = if let Some(source) = v.get("source") {
                let (Some(source), Some(store)) = (source.as_str(), archive) else {
                    return Ok(invalid);
                };
                if !store
                    .prepare("SELECT 1 FROM sessions WHERE id=?")?
                    .exists([source])?
                {
                    return Ok(invalid);
                }
                Some((
                    source,
                    store.query_row("SELECT sha256 FROM origin", [], |r| r.get::<_, String>(0))?,
                ))
            } else {
                None
            };
            let source = origin.as_ref().map(|p| p.0);
            let digest = origin.as_ref().map(|p| p.1.as_str());
            db.execute(
                "INSERT INTO chats(id,source,digest) VALUES(?,?,?) ON CONFLICT(id) DO NOTHING",
                params![id, source, digest],
            )?;
            if !db
                .prepare("SELECT 1 FROM chats WHERE id=? AND source IS ? AND digest IS ?")?
                .exists(params![id, source, digest])?
            {
                return Ok(conflict);
            }
            return Ok((
                200,
                json!({"data":{"id":id,"source":source,"digest":digest}}),
            ));
        }
        _ => {}
    }
    let Some((session, action)) = path
        .strip_prefix("/api/session/")
        .and_then(|s| s.split_once('/'))
    else {
        return Ok((404, json!({"error":{"code":"unsupported"}})));
    };
    if !db
        .prepare("SELECT 1 FROM chats WHERE id=?")?
        .exists([session])?
    {
        return Ok((404, json!({"error":{"code":"session_missing"}})));
    }
    if method == "GET" {
        return Ok(match action {
            "context" => (
                200,
                json!({"data":preview_context(db,archive,local,session,None)?}),
            ),
            "permission" => (200, json!({"data":permissions(db,session)?})),
            "message" => {
                let snapshot = db.unchecked_transaction()?;
                let cursor: i64 =
                    snapshot
                        .query_row("SELECT coalesce(max(seq),0) FROM events", [], |r| r.get(0))?;
                let data=snapshot.prepare("SELECT t.id,prompt,response,state,code,retry_at,c.ids,u.input_tokens,u.output_tokens,u.total_tokens
                    FROM (SELECT * FROM turns WHERE chat=? ORDER BY seq DESC LIMIT 32) t
                    LEFT JOIN failures f ON f.id=t.id LEFT JOIN context_receipts c ON c.turn=t.id
                    LEFT JOIN token_usage u ON u.turn=t.id ORDER BY t.seq")?
                    .query_map([session],|r|{
                        let id:String=r.get(0)?;
                        let usage = match r.get::<_,Option<i64>>(7)? {
                            Some(input) => json!({"prompt_tokens":input,"completion_tokens":r.get::<_,i64>(8)?,"total_tokens":r.get::<_,i64>(9)?}),
                            None => Value::Null,
                        };
                        Ok(json!({"id":format!("msg_{id}"),"requestID":id,"usage":usage,"prompt":r.get::<_,String>(1)?,
                            "text":r.get::<_,String>(2)?,"state":r.get::<_,String>(3)?,
                            "error":r.get::<_,Option<String>>(4)?,"retryAt":r.get::<_,Option<i64>>(5)?,"contextIDs":r.get::<_,Option<String>>(6)?}))
                    })?.collect::<Result<Vec<_>,_>>()?;
                let parent: Option<String> =
                    snapshot.query_row("SELECT source FROM chats WHERE id=?", [session], |r| {
                        r.get(0)
                    })?;
                let can_preview = match (parent.as_ref(), local) {
                    (Some(_), Some(_)) => archive.is_some(),
                    (None, Some(config)) => {
                        !conversation_context(&snapshot, config, session, None)?.is_null()
                    }
                    _ => false,
                };
                let pending = permissions(&snapshot, session)?;
                snapshot.commit()?;
                (
                    200,
                    json!({"data":data,"cursor":cursor,"source":parent,"pending":pending,
                    "canPreview":can_preview}),
                )
            }
            _ => invalid,
        });
    }
    if method != "POST" {
        return Ok(invalid);
    }
    if action == "model" {
        return Ok(if v["model"] == provider::model(local) {
            ok
        } else {
            invalid
        });
    }
    let id = match action {
        "prompt" => v["id"].as_str(),
        "abort" => v["requestID"].as_str(),
        _ => action
            .strip_prefix("permission/ask_")
            .and_then(|s| s.strip_suffix("/reply")),
    }
    .unwrap_or("");
    if id.is_empty()
        || id.len() > 64
        || !id
            .bytes()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, b'-' | b'_'))
    {
        return Ok(invalid);
    }
    let tx = db.transaction_with_behavior(rusqlite::TransactionBehavior::Immediate)?;
    if tx
        .prepare("SELECT 1 FROM turns WHERE id=? AND chat!=?")?
        .exists([id, session])?
    {
        return Ok(conflict);
    }
    let previous = tx
        .query_row("SELECT prompt,state FROM turns WHERE id=?", [id], |r| {
            Ok((r.get::<_, String>(0)?, r.get::<_, String>(1)?))
        })
        .optional()?;
    let ask = format!("ask_{id}");
    let tool = format!("tool_{id}");
    if action == "prompt" {
        let Some(prompt) = v["text"]
            .as_str()
            .filter(|s| !s.trim().is_empty() && s.len() <= 4096)
        else {
            return Ok(invalid);
        };
        if let Some((old, _)) = previous {
            if old != prompt {
                return Ok(conflict);
            }
            // A replay must describe the same one-turn grant, including its destination.
            let granted = tx
                .prepare("SELECT 1 FROM context_receipts WHERE turn=?")?
                .exists([id])?;
            if !granted {
                return Ok(
                    if v.get("context").is_none() && v.get("confirmed").is_none() {
                        ok
                    } else {
                        conflict
                    },
                );
            }
            let preview = preview_context(&tx, archive, local, session, Some(id))?;
            if preview.is_null() || v["confirmed"] != true || v["context"] != preview {
                return Ok(conflict);
            }
            let ids: Vec<_> = preview["entries"]
                .as_array()
                .unwrap()
                .iter()
                .map(|item| &item["id"])
                .collect();
            let same = tx
                .prepare(
                    "SELECT 1 FROM context_receipts
                WHERE turn=? AND source=? AND digest=? AND ids=? AND model=? AND port=?",
                )?
                .exists(params![
                    id,
                    preview["source"].as_str(),
                    receipt_origin(&preview),
                    json!(ids).to_string(),
                    preview["model"].as_str(),
                    preview["port"].as_i64()
                ])?;
            return Ok(if same { ok } else { conflict });
        }
        if tx
            .prepare("SELECT 1 FROM turns WHERE state='streaming' AND chat=?")?
            .exists([session])?
        {
            return Ok(conflict);
        }
        let mut history = Vec::new();
        if v.get("context").is_some() || v.get("confirmed").is_some() {
            if v["confirmed"] != true || !matches!(FixtureProvider::plan(prompt), Plan::Echo(_)) {
                return Ok(invalid);
            }
            let preview = preview_context(&tx, archive, local, session, None)?;
            if preview.is_null() || v["context"] != preview {
                return Ok(conflict);
            }
            let entries = preview["entries"].as_array().unwrap();
            if entries.is_empty() {
                return Ok(invalid);
            }
            let mut ids = Vec::new();
            for item in entries {
                ids.push(item["id"].clone());
                history.push(json!({"role":item["role"],"content":item["content"]}));
            }
            tx.execute("INSERT INTO context_receipts(turn,source,digest,ids,model,port) VALUES(?,?,?,?,?,?)",
                params![id,preview["source"].as_str(),receipt_origin(&preview),json!(ids).to_string(),
                    preview["model"].as_str(),preview["port"].as_i64()])?;
        }
        tx.execute(
            "INSERT INTO turns(id,prompt,state,response,chat) VALUES(?,?,'waiting','',?)",
            params![id, prompt, session],
        )?;
        event(&tx, id, "message.created", json!({"text":prompt}))?;
        let plan = FixtureProvider::plan(prompt);
        match plan {
            Plan::Counter | Plan::ValidateJson(_) => {
                let name = if matches!(plan, Plan::Counter) {
                    "fixture.increment"
                } else {
                    "json.validate"
                };
                event(
                    &tx,
                    id,
                    "permission.asked",
                    json!({"id":ask,"toolID":tool,"name":name}),
                )?;
            }
            Plan::Echo(prompt) if local.is_some() => {
                let config = local.unwrap().clone();
                let limit = tx.query_row(
                    "SELECT max(retry_at) FROM failures WHERE retry_at>unixepoch()",
                    [],
                    |row| row.get::<_, Option<i64>>(0),
                )?;
                if let Some(until) = limit {
                    return Ok((
                        429,
                        json!({"error":{"code":"rate_limited","retryAt":until}}),
                    ));
                }
                if tx.query_row(
                    "SELECT EXISTS(SELECT 1 FROM turns WHERE state='streaming')",
                    [],
                    |r| r.get::<_, bool>(0),
                )? {
                    return Ok(conflict);
                }
                tx.execute(
                    "INSERT INTO provider_turns(turn,model,port) VALUES(?,?,?)",
                    params![id, config.model, config.port],
                )?;
                let writer = Connection::open(&config.db)?;
                tx.execute("UPDATE turns SET state='streaming' WHERE id=?", [id])?;
                tx.commit()?;
                config.reserve(id);
                let key = id.to_owned();
                let prompt = prompt.to_owned();
                std::thread::spawn(move || config.run(key, prompt, history, writer));
                return Ok(ok);
            }
            Plan::Echo(prompt) => {
                let answer = format!("Echo: {prompt}");
                for chunk in ["Echo: ", prompt] {
                    event(&tx, id, "message.delta", json!(chunk))?
                }
                tx.execute(
                    "UPDATE turns SET response=?,state='completed' WHERE id=?",
                    params![answer, id],
                )?;
                event(&tx, id, "message.completed", json!(answer))?;
            }
        }
    } else {
        let Some((prompt, state)) = previous else {
            return Ok(conflict);
        };
        let next = if action == "abort" {
            "cancelled"
        } else if action == format!("permission/{ask}/reply") {
            match v["decision"].as_str() {
                Some("once") => "completed",
                Some("reject") => "denied",
                _ => return Ok(invalid),
            }
        } else {
            return Ok(invalid);
        };
        if state != "waiting" && !(state == "streaming" && action == "abort") {
            return Ok(
                if state == next
                    && (next != "completed"
                        || tx.query_row(
                            "SELECT EXISTS(SELECT 1 FROM receipts WHERE id=?)",
                            [id],
                            |r| r.get::<_, bool>(0),
                        )?)
                {
                    ok
                } else {
                    conflict
                },
            );
        }
        if state == "streaming" {
            tx.execute("UPDATE turns SET state='cancelled' WHERE id=?", [id])?;
            event(&tx, id, "message.cancelled", json!({"partial":true}))?;
            tx.commit()?;
            if let Some(provider) = local {
                provider.disconnect(id)
            }
            return Ok(ok);
        }
        let mut answer = String::new();
        if next == "completed" {
            // The only effect is the receipt itself. Never dispatch external commands here.
            tx.execute("INSERT INTO receipts(id) VALUES(?)", [id])?;
            let details = match FixtureProvider::plan(&prompt) {
                Plan::Counter => {
                    let count: i64 = tx.query_row("SELECT count(*) FROM receipts JOIN turns USING(id) WHERE prompt='/counter' AND chat=?", [session], |r| r.get(0))?;
                    answer = format!("Counter: {count}");
                    json!({"id":tool,"approvalID":ask,"count":count})
                }
                Plan::ValidateJson(input) => {
                    answer = match serde_json::from_str::<Value>(input) {
                        Ok(_) => "Valid JSON".into(),
                        Err(e) => format!("Invalid JSON at {}:{}", e.line(), e.column()),
                    };
                    json!({"id":tool,"approvalID":ask,"result":answer})
                }
                Plan::Echo(_) => return Ok(conflict),
            };
            event(&tx, id, "tool.completed", details)?;
            event(&tx, id, "message.delta", json!(answer))?;
        }
        tx.execute(
            "UPDATE turns SET state=?,response=? WHERE id=?",
            params![next, answer, id],
        )?;
        event(&tx, id, &format!("message.{next}"), json!(answer))?;
    }
    tx.commit()?;
    Ok(ok)
}
fn replay(db: &Connection, session: &str, after: i64) -> rusqlite::Result<(String, i64)> {
    let mut stmt =
        db.prepare("SELECT seq,payload FROM events WHERE seq>? AND json_extract(payload,'$.sessionID')=? ORDER BY seq LIMIT 64")?;
    let mut out = String::new();
    let mut last = after;
    for row in stmt.query_map(params![after, session], |r| {
        Ok((r.get::<_, i64>(0)?, r.get::<_, String>(1)?))
    })? {
        let (n, data) = row?;
        last = n;
        out.push_str(&format!("id: {n}\ndata: {data}\n\n"));
    }
    Ok((out, last))
}

// Bound each subscription in time and batch size. The cursor is the committed
// event sequence, so a dropped socket never acknowledges a tool execution.
fn stream(req: Request, db: Connection, session: String, mut cursor: i64) -> io::Result<()> {
    let mut writer = req.into_writer();
    writer.write_all(b"HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\nTransfer-Encoding: chunked\r\n\r\n")?;
    fn chunk(w: &mut dyn Write, body: &str) -> io::Result<()> {
        write!(w, "{:x}\r\n{}\r\n", body.len(), body)?;
        w.flush()
    }
    chunk(&mut writer, "retry: 500\n\n")?;
    let start = Instant::now();
    let mut heartbeat = Instant::now();
    while start.elapsed() < Duration::from_secs(15) {
        let (body, last) = replay(&db, &session, cursor).map_err(io::Error::other)?;
        if last > cursor {
            chunk(&mut writer, &body)?;
            cursor = last;
        } else {
            if heartbeat.elapsed() >= Duration::from_secs(1) {
                chunk(&mut writer, ": keepalive\n\n")?;
                heartbeat = Instant::now();
            }
            std::thread::sleep(Duration::from_millis(100));
        }
    }
    writer.write_all(b"0\r\n\r\n")?;
    writer.flush()
}
fn main() -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
    let mut args: Vec<_> = env::args().collect();
    if args.len() == 3 && args[1] == "--verify-archive" {
        let store =
            archive::open(std::path::Path::new(&args[2])).map_err(|_| "unverified archive")?;
        let (digest,sessions,messages):(String,i64,i64)=store.query_row(
            "SELECT sha256,(SELECT count(*) FROM sessions),(SELECT count(*) FROM messages) FROM origin",
            [],|row|Ok((row.get(0)?,row.get(1)?,row.get(2)?)))?;
        println!(
            "{}",
            json!({"digest":digest,"sessions":sessions,"messages":messages})
        );
        return Ok(());
    }
    let supervised = args.get(1).is_some_and(|arg| arg == "--supervised");
    if supervised {
        args.remove(1);
    }
    let archive_dir = if args.len() >= 5 && args[args.len() - 2] == "--archive" {
        let dir = args.pop();
        args.pop();
        dir
    } else {
        None
    };
    if !matches!(args.len(), 3 | 5) || args[1] != "--experimental-mock" {
        return Err("expected --experimental-mock PRIVATE_DIRECTORY".into());
    }
    let stage = |name: &str| {
        if supervised {
            eprintln!("rust-preview-stage={name}");
        }
    };
    stage("auth");
    let mut auth = String::new();
    if supervised {
        use std::io::BufRead;
        io::stdin().lock().take(256).read_line(&mut auth)?;
        if !auth.ends_with('\n') {
            return Err("missing parent channel".into());
        }
        // Android can reclaim the owner without running Activity.onDestroy.
        // EOF closes the listener and releases the lock. Recovery never resends.
        std::thread::spawn(|| {
            let _ = io::stdin().read(&mut [0u8; 1]);
            process::exit(0);
        });
    } else {
        io::stdin().lock().take(256).read_to_string(&mut auth)?;
    }
    let auth = auth.trim();
    if !auth.starts_with("Basic ") || auth.len() < 42 || auth.len() >= 255 || !auth.is_ascii() {
        return Err("invalid fixture authorization".into());
    }
    let path_db = std::path::Path::new(&args[2]).join("mock-v1.sqlite");
    let local = if args.len() == 5 {
        let port = args[3].parse::<u16>()?;
        if port == 0
            || args[4].is_empty()
            || args[4].len() > 128
            || !args[4]
                .bytes()
                .all(|c| c.is_ascii_alphanumeric() || b"/._-:".contains(&c))
        {
            return Err("invalid local model".into());
        }
        Some(provider::Local {
            port,
            model: args[4].clone(),
            db: path_db.clone(),
            active: Default::default(),
        })
    } else {
        None
    };
    let archive = archive_dir
        .as_deref()
        .map(|dir| archive::open(std::path::Path::new(dir)).map_err(|_| "unverified archive"))
        .transpose()?;
    stage("lock-open");
    let lock = std::fs::OpenOptions::new()
        .create(true)
        .truncate(false)
        .write(true)
        .open(path_db.with_extension("lock"))?;
    stage("lock-owner");
    lock.try_lock()?;
    stage("sqlite-open");
    let mut db = Connection::open(&path_db)?;
    stage("sqlite-schema");
    let active = Arc::new(AtomicUsize::new(0));
    db.execute_batch("PRAGMA synchronous=FULL;
 CREATE TABLE IF NOT EXISTS context_receipts(turn TEXT PRIMARY KEY,source TEXT NOT NULL,digest TEXT NOT NULL,ids TEXT NOT NULL,model TEXT NOT NULL,port INTEGER NOT NULL);
 CREATE TABLE IF NOT EXISTS provider_turns(turn TEXT PRIMARY KEY,model TEXT NOT NULL,port INTEGER NOT NULL);
 CREATE TABLE IF NOT EXISTS token_usage(turn TEXT PRIMARY KEY,input_tokens INTEGER NOT NULL,output_tokens INTEGER NOT NULL,total_tokens INTEGER NOT NULL);
 CREATE TABLE IF NOT EXISTS failures(id TEXT PRIMARY KEY,code TEXT NOT NULL,retry_at INTEGER);
 CREATE TABLE IF NOT EXISTS turns(seq INTEGER PRIMARY KEY,id TEXT UNIQUE,prompt TEXT,state TEXT,response TEXT);
 CREATE TABLE IF NOT EXISTS receipts(id TEXT PRIMARY KEY);
 CREATE TABLE IF NOT EXISTS events(seq INTEGER PRIMARY KEY,payload TEXT);")?;
    {
        let tx = db.transaction()?;
        tx.execute_batch(
            "CREATE TABLE IF NOT EXISTS chats(id TEXT PRIMARY KEY,source TEXT,digest TEXT);
            INSERT OR IGNORE INTO chats(id) VALUES('ses_mock');",
        )?;
        if !tx
            .prepare("SELECT 1 FROM pragma_table_info('turns') WHERE name='chat'")?
            .exists([])?
        {
            tx.execute_batch("ALTER TABLE turns ADD COLUMN chat TEXT NOT NULL DEFAULT 'ses_mock'")?;
        }
        tx.execute_batch("CREATE INDEX IF NOT EXISTS turns_chat ON turns(chat,seq);
            CREATE INDEX IF NOT EXISTS events_chat ON events(json_extract(payload,'$.sessionID'),seq);")?;
        tx.commit()?;
    }
    stage("recovery");
    provider::recover(&mut db)?;
    stage("bind");
    let server = Server::http("127.0.0.1:0")?;
    println!(
        "{}",
        json!({"url":format!("http://{}",server.server_addr())})
    );
    for mut req in server.incoming_requests() {
        if header(&req, "Authorization").as_deref() != Some(auth) {
            error(req, 401, "unauthorized");
            continue;
        }
        let path = req.url().split('?').next().unwrap_or_default().to_owned();
        let method = req.method().as_str().to_owned();
        if let Some(resource) = path.strip_prefix("/api/archive/") {
            if method != "GET" {
                error(req, 405, "read_only");
                continue;
            }
            let Some(db) = archive.as_ref() else {
                error(req, 404, "archive_disabled");
                continue;
            };
            let offset = match req.url().split_once('?') {
                None => Some(0),
                Some((_, query)) => query
                    .strip_prefix("offset=")
                    .and_then(|n| n.parse::<u32>().ok()),
            };
            let Some(offset) = offset else {
                error(req, 400, "offset");
                continue;
            };
            match archive::page(db, resource, offset) {
                Ok(data) => send(req, 200, data),
                Err(_) => error(req, 422, "archive_page"),
            }
            continue;
        }
        if method == "POST" && path == "/shutdown" {
            send(req, 200, json!({"data":true}));
            break;
        }
        if method == "GET" && path == "/api/event" {
            let session = header(&req, "X-Session-ID").unwrap_or_else(|| "ses_mock".into());
            if db
                .query_row("SELECT 1 FROM chats WHERE id=?", [&session], |_| Ok(()))
                .is_err()
            {
                error(req, 404, "session_missing");
                continue;
            }
            let Ok(cursor) = header(&req, "Last-Event-ID")
                .unwrap_or_else(|| "0".into())
                .parse::<i64>()
            else {
                error(req, 400, "cursor");
                continue;
            };
            if cursor < 0 {
                error(req, 400, "cursor");
                continue;
            }
            if active.load(Ordering::Relaxed) >= 4 {
                error(req, 503, "subscriber_limit");
                continue;
            }
            let Ok(reader) =
                Connection::open_with_flags(&path_db, rusqlite::OpenFlags::SQLITE_OPEN_READ_ONLY)
            else {
                error(req, 500, "storage");
                continue;
            };
            let active = active.clone();
            active.fetch_add(1, Ordering::Relaxed);
            std::thread::spawn(move || {
                let _ = stream(req, reader, session, cursor);
                active.fetch_sub(1, Ordering::Relaxed);
            });
            continue;
        }
        let mut bytes = vec![];
        if req.as_reader().take(16385).read_to_end(&mut bytes).is_err() || bytes.len() > 16384 {
            error(req, 413, "body");
            continue;
        }
        let Ok(v) = serde_json::from_slice(if bytes.is_empty() { b"{}" } else { &bytes }) else {
            error(req, 400, "json");
            continue;
        };
        match route(archive.as_ref(), local.as_ref(), &mut db, &method, &path, v) {
            Ok((status, value)) => send(req, status, value),
            Err(_) => error(req, 500, "storage"),
        }
    }
    Ok(())
}
