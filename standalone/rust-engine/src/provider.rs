use crate::event;
use rusqlite::{Connection, TransactionBehavior, params};
use serde_json::{Value, json};
use std::{
    io::{self, BufRead, BufReader, Read, Write},
    net::{Ipv4Addr, TcpStream},
    path::PathBuf,
    sync::{Arc, Mutex},
    time::{Duration, Instant},
};

struct Usage {
    prompt: i64,
    completion: i64,
    total: i64,
}

impl Usage {
    fn parse(value: &Value) -> Result<Self, &'static str> {
        let count = |name: &str| {
            value[name]
                .as_i64()
                .filter(|n| *n >= 0)
                .ok_or("invalid_usage")
        };
        let prompt = count("prompt_tokens")?;
        let completion = count("completion_tokens")?;
        let total = count("total_tokens")?;
        if prompt.checked_add(completion) != Some(total) {
            return Err("invalid_usage");
        }
        Ok(Self {
            prompt,
            completion,
            total,
        })
    }
}

#[derive(Default)]
pub struct Active {
    id: String,
    socket: Option<TcpStream>,
}

#[derive(Clone)]
pub struct Local {
    pub port: u16,
    pub model: String,
    pub db: PathBuf,
    pub active: Arc<Mutex<Active>>,
}

pub fn model(config: Option<&Local>) -> Value {
    match config {
        Some(c) => json!({"providerID":"loopback","id":c.model}),
        None => json!({"providerID":"fixture","id":"echo"}),
    }
}

fn line(r: &mut impl BufRead) -> io::Result<String> {
    let mut text = String::new();
    Read::take(r, 16385).read_line(&mut text)?;
    if text.len() > 16384 || !text.ends_with('\n') {
        return Err(io::ErrorKind::InvalidData.into());
    }
    Ok(text.trim_end_matches(['\r', '\n']).to_string())
}

impl Local {
    pub fn reserve(&self, id: &str) {
        self.active.lock().unwrap().id = id.to_owned();
    }

    pub fn disconnect(&self, id: &str) {
        let mut active = self.active.lock().unwrap();
        if active.id == id {
            active.id.clear();
            if let Some(socket) = active.socket.take() {
                let _ = socket.shutdown(std::net::Shutdown::Both);
            }
        }
    }

    fn read(
        &self,
        id: &str,
        prompt: &str,
        mut history: Vec<Value>,
        retry_at: &mut Option<i64>,
        mut emit: impl FnMut(&str) -> bool,
    ) -> Result<Option<Usage>, &'static str> {
        let timeout = Duration::from_secs(5);
        let deadline = Instant::now() + Duration::from_secs(30);
        let mut socket =
            TcpStream::connect_timeout(&(Ipv4Addr::LOCALHOST, self.port).into(), timeout)
                .map_err(|_| "unavailable")?;
        socket
            .set_read_timeout(Some(timeout))
            .map_err(|_| "transport")?;
        socket
            .set_write_timeout(Some(timeout))
            .map_err(|_| "transport")?;
        {
            let mut active = self.active.lock().unwrap();
            if active.id != id {
                return Err("cancelled");
            }
            active.socket = Some(socket.try_clone().map_err(|_| "transport")?);
        }
        history.push(json!({"role":"user","content":prompt}));
        let body = json!({"model":self.model,"messages":history,"stream":true}).to_string();
        write!(
            socket,
            concat!(
                "POST /v1/chat/completions HTTP/1.1\r\n",
                "Host: 127.0.0.1:{}\r\nContent-Type: application/json\r\n",
                "Accept: text/event-stream\r\nConnection: close\r\n",
                "Content-Length: {}\r\n\r\n{}"
            ),
            self.port,
            body.len(),
            body
        )
        .map_err(|_| "transport")?;
        let mut reader = BufReader::new(socket.take(1024 * 1024));
        let status = line(&mut reader).map_err(|_| "transport")?;
        match status.split_whitespace().nth(1) {
            Some("200") => (),
            Some("403") => return Err("client_forbidden"),
            Some("429") => {
                for _ in 0..64 {
                    let Ok(h) = line(&mut reader) else { break };
                    if h.is_empty() {
                        break;
                    }
                    if let Some((name, value)) = h.split_once(':')
                        && name.eq_ignore_ascii_case("retry-after")
                    {
                        *retry_at = deadline_seconds(value.trim());
                    }
                }
                return Err("rate_limited");
            }
            _ => return Err("provider_http"),
        }
        let mut sse = false;
        let mut chunked = false;
        let mut size = None;
        for i in 0..64 {
            let h = line(&mut reader).map_err(|_| "headers")?;
            if h.is_empty() {
                break;
            }
            if i == 63 {
                return Err("headers");
            }
            let (key, value) = h.split_once(':').ok_or("headers")?;
            let value = value.trim();
            match key.to_ascii_lowercase().as_str() {
                "content-type" => {
                    sse = value
                        .split(';')
                        .next()
                        .is_some_and(|x| x.trim().eq_ignore_ascii_case("text/event-stream"))
                }
                "transfer-encoding" if value.eq_ignore_ascii_case("chunked") => chunked = true,
                "content-length" if size.is_none() => {
                    size = Some(value.parse::<u64>().map_err(|_| "headers")?)
                }
                "transfer-encoding" | "content-length" | "content-encoding" => {
                    return Err("headers");
                }
                _ => (),
            }
        }
        if !sse || (chunked && size.is_some()) {
            return Err("headers");
        }
        let input: Box<dyn Read> = if chunked {
            Box::new(chunked_transfer::Decoder::new(reader))
        } else {
            Box::new(reader.take(size.unwrap_or(1024 * 1024)))
        };
        let mut stream = BufReader::new(input);
        let mut data = String::new();
        let mut stopped = false;
        let mut usage = None;
        let mut bytes = 0;
        for _ in 0..4096 {
            if Instant::now() > deadline {
                return Err("timeout");
            }
            let field = line(&mut stream).map_err(|_| "interrupted")?;
            if let Some(part) = field.strip_prefix("data:") {
                data.push_str(part.trim_start());
                data.push('\n');
                if data.len() > 16384 {
                    return Err("frame_limit");
                }
            }
            if !field.is_empty() || data.is_empty() {
                continue;
            }
            if data.trim() == "[DONE]" {
                return if stopped {
                    Ok(usage)
                } else {
                    Err("incomplete")
                };
            }
            let frame: Value = serde_json::from_str(&data).map_err(|_| "invalid_frame")?;
            data.clear();
            if !frame["error"].is_null() {
                return Err("provider_error");
            }
            let choices = frame["choices"].as_array().ok_or("invalid_frame")?;
            if stopped {
                if usage.is_some() || !choices.is_empty() {
                    return Err("invalid_trailer");
                }
                usage = Some(Usage::parse(&frame["usage"])?);
                continue;
            }
            let [choice] = choices.as_slice() else {
                return Err("invalid_frame");
            };
            if !frame["usage"].is_null() {
                if choice["finish_reason"] != "stop" {
                    return Err("invalid_usage");
                }
                usage = Some(Usage::parse(&frame["usage"])?);
            }
            let delta = &choice["delta"];
            if !delta.is_object()
                || !delta["tool_calls"].is_null()
                || !delta["function_call"].is_null()
            {
                return Err("unsupported_delta");
            }
            if !delta["content"].is_null() {
                let text = delta["content"].as_str().ok_or("invalid_frame")?;
                bytes += text.len();
                if bytes > 65536 {
                    return Err("response_limit");
                }
                if !text.is_empty() && !emit(text) {
                    return Err("cancelled");
                }
            }
            if !choice["finish_reason"].is_null() {
                if choice["finish_reason"] != "stop" {
                    return Err("incomplete");
                }
                stopped = true;
            }
        }
        Err("frame_limit")
    }
    pub fn run(self, id: String, prompt: String, history: Vec<Value>, mut db: Connection) {
        let mut retry_at = None;
        let result = self.read(&id, &prompt, history, &mut retry_at, |chunk| {
            update(&mut db, &id, Some(chunk), None, None, None).unwrap_or(false)
        });
        self.disconnect(&id);
        let (failure, usage) = match result {
            Ok(usage) => (None, usage),
            Err(code) => (Some(code), None),
        };
        let _ = update(&mut db, &id, None, failure, retry_at, usage);
    }
}

fn update(
    db: &mut Connection,
    id: &str,
    chunk: Option<&str>,
    failure: Option<&str>,
    retry_at: Option<i64>,
    usage: Option<Usage>,
) -> rusqlite::Result<bool> {
    let tx = db.transaction_with_behavior(TransactionBehavior::Immediate)?;
    let state = if chunk.is_some() {
        "streaming"
    } else if failure.is_some() {
        "interrupted"
    } else {
        "completed"
    };
    if tx.execute(
        "UPDATE turns SET response=response||?,state=? WHERE id=? AND state='streaming'",
        params![chunk.unwrap_or(""), state, id],
    )? == 0
    {
        return Ok(false);
    }
    if let Some(text) = chunk {
        event(&tx, id, "message.delta", json!(text))?
    } else if let Some(code) = failure {
        tx.execute(
            "INSERT INTO failures(id,code,retry_at) VALUES(?,?,?)",
            params![id, code, retry_at],
        )?;
        event(
            &tx,
            id,
            "message.interrupted",
            json!({"code":code,"retry":false,"retryAt":retry_at}),
        )?
    } else {
        // Commit usage only with a completed, still-active turn. Cancellation wins the same state guard.
        if let Some(usage) = usage {
            tx.execute("INSERT INTO token_usage(turn,input_tokens,output_tokens,total_tokens) VALUES(?,?,?,?)",
                params![id, usage.prompt, usage.completion, usage.total])?;
        }
        let answer: String =
            tx.query_row("SELECT response FROM turns WHERE id=?", [id], |r| r.get(0))?;
        event(&tx, id, "message.completed", json!(answer))?;
    }
    tx.commit()?;
    Ok(true)
}

pub fn recover(db: &mut Connection) -> rusqlite::Result<()> {
    let ids = db
        .prepare("SELECT id FROM turns WHERE state='streaming'")?
        .query_map([], |r| r.get::<_, String>(0))?
        .collect::<Result<Vec<_>, _>>()?;
    for id in ids {
        update(db, &id, None, Some("restart"), None, None)?;
    }
    Ok(())
}

fn deadline_seconds(value: &str) -> Option<i64> {
    use std::time::{SystemTime, UNIX_EPOCH};
    let deadline = if !value.is_empty() && value.bytes().all(|b| b.is_ascii_digit()) {
        let now = SystemTime::now().duration_since(UNIX_EPOCH).ok()?.as_secs();
        now.saturating_add(value.parse::<u64>().unwrap_or(u64::MAX))
            .saturating_add(1)
    } else {
        httpdate::parse_http_date(value)
            .ok()?
            .duration_since(UNIX_EPOCH)
            .ok()?
            .as_secs()
    };
    Some(deadline.min(i64::MAX as u64) as i64)
}

#[test]
fn handles_retry_after_dates_and_rejects_invalid_input() {
    assert_eq!(
        deadline_seconds("Sun, 06 Nov 1994 08:49:37 GMT"),
        Some(784111777)
    );
    assert_eq!(deadline_seconds("next week"), None);
}
