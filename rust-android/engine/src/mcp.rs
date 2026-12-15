use crate::{clipped, provider};
use serde_json::{json, Value};
use std::{
    collections::BTreeMap,
    io::{BufRead, BufReader, Read},
    sync::atomic::{AtomicBool, Ordering},
    time::Duration,
};
use zeroize::Zeroizing;

const PROTOCOL: &str = "2025-06-18";
const BODY_LIMIT: usize = 256 * 1024;
const CATALOG_LIMIT: usize = 48;

pub struct McpClient {
    endpoint: String,
    token: Zeroizing<String>,
    agent: ureq::Agent,
    session: Option<String>,
    protocol: Option<String>,
    request_id: u64,
    tools: BTreeMap<String, Value>,
}

impl McpClient {
    pub fn new(endpoint: &str, token: &str) -> Result<Self, String> {
        let endpoint = provider::endpoint(endpoint)?.to_string();
        Ok(Self {
            endpoint,
            token: Zeroizing::new(token.into()),
            agent: provider::client(),
            session: None,
            protocol: None,
            request_id: 0,
            tools: BTreeMap::new(),
        })
    }

    pub fn endpoint(&self) -> &str {
        &self.endpoint
    }

    fn initialize(&mut self, cancel: &AtomicBool) -> Result<(), String> {
        if self.protocol.is_some() {
            return Ok(());
        }
        self.session = None;
        self.tools.clear();
        let capabilities = self.rpc(
            "initialize",
            json!({
                "protocolVersion":PROTOCOL,
                "clientInfo":{"name":"OpenCode Local Rust","version":"0.1"},
                "capabilities":{}
            }),
            cancel,
        )?;
        let protocol = capabilities["protocolVersion"]
            .as_str()
            .ok_or("O servidor MCP não negociou o protocolo.")?;
        if !matches!(protocol, "2025-03-26" | "2025-06-18" | "2025-11-25") {
            return Err("Versão Streamable HTTP do MCP incompatível.".into());
        }
        if capabilities["capabilities"]
            .get("tools")
            .is_none_or(Value::is_null)
        {
            return Err("O servidor MCP não anunciou ferramentas.".into());
        }
        self.protocol = Some(protocol.into());
        let notification = json!({"jsonrpc":"2.0","method":"notifications/initialized"});
        let response = self.post(notification, cancel);
        match response {
            Ok(response) if matches!(response.status(), 200 | 202 | 204) => Ok(()),
            result => {
                self.protocol = None;
                self.session = None;
                result.and(Err("O servidor MCP recusou a inicialização.".into()))
            }
        }
    }

    fn post(&self, body: Value, cancel: &AtomicBool) -> Result<ureq::Response, String> {
        if cancel.load(Ordering::Relaxed) {
            return Err("Operação MCP interrompida.".into());
        }
        let mut request = self
            .agent
            .post(&self.endpoint)
            .timeout(Duration::from_secs(60))
            .set("Accept", "application/json, text/event-stream")
            .set("Content-Type", "application/json");
        if !self.token.is_empty() {
            request = request.set("Authorization", &format!("Bearer {}", self.token.as_str()));
        }
        if let Some(protocol) = &self.protocol {
            request = request.set("MCP-Protocol-Version", protocol);
        }
        if let Some(session) = &self.session {
            request = request.set("Mcp-Session-Id", session);
        }
        request.send_json(body).map_err(|error| match error {
            ureq::Error::Status(code, _) => format!("O servidor MCP retornou HTTP {code}."),
            ureq::Error::Transport(_) => {
                "Falha de transporte MCP; confira o resultado antes de tentar novamente.".into()
            }
        })
    }

    fn rpc(&mut self, method: &str, params: Value, cancel: &AtomicBool) -> Result<Value, String> {
        self.request_id += 1;
        let id = self.request_id;
        let response = self.post(
            json!({"jsonrpc":"2.0","id":id,"method":method,"params":params}),
            cancel,
        )?;
        if method == "initialize" {
            self.session = response
                .header("Mcp-Session-Id")
                .map(|value| {
                    if value.len() > 256 || !value.bytes().all(|byte| (0x21..=0x7e).contains(&byte))
                    {
                        return Err("Identificador MCP de sessão inválido.".to_owned());
                    }
                    Ok(value.to_owned())
                })
                .transpose()?;
        }
        let is_sse = response
            .header("Content-Type")
            .is_some_and(|value| value.starts_with("text/event-stream"));
        let value = read_response(
            BufReader::with_capacity(8192, response.into_reader()),
            is_sse,
            id,
            cancel,
        )?;
        if value.get("error").is_some() {
            let code = value["error"]["code"]
                .as_i64()
                .ok_or("Erro MCP sem código JSON-RPC.")?;
            return Err(format!("O servidor MCP informou erro JSON-RPC {code}."));
        }
        value
            .get("result")
            .cloned()
            .ok_or("Resposta MCP sem resultado.".into())
    }

    pub fn schema(&self, name: &str) -> Result<Value, String> {
        let schema = self
            .tools
            .get(name)
            .ok_or("Ferramenta MCP fora do catálogo desta tarefa.")?;
        Ok(json!({"name":name,"inputSchema":schema}))
    }

    pub fn list(&mut self, cursor: Option<&str>, cancel: &AtomicBool) -> Result<Value, String> {
        self.initialize(cancel)?;
        if cursor.is_some_and(|value| value.len() > 1024) {
            return Err("Cursor MCP acima do limite.".into());
        }
        let params = cursor.map_or_else(|| json!({}), |value| json!({"cursor":value}));
        let result = self.rpc("tools/list", params, cancel)?;
        let tools = result["tools"]
            .as_array()
            .ok_or("O servidor MCP não retornou uma lista de ferramentas.")?;
        let mut exposed = Vec::new();
        for tool in tools.iter().take(CATALOG_LIMIT) {
            let Some(name) = tool["name"]
                .as_str()
                .filter(|name| !name.is_empty() && name.len() <= 100)
            else {
                continue;
            };
            let schema = &tool["inputSchema"];
            if schema["type"] != "object"
                || serde_json::to_vec(schema).map_or(true, |bytes| bytes.len() > 8192)
            {
                continue;
            }
            if self.tools.len() >= CATALOG_LIMIT && !self.tools.contains_key(name) {
                if let Some((key, _)) = self.tools.pop_first() {
                    exposed.retain(|entry: &Value| entry["name"] != key);
                }
            }
            self.tools.insert(name.into(), schema.clone());
            exposed.push(json!({
                "name":name,
                "description":clipped(tool["description"].as_str().unwrap_or_default(),64),
            }));
        }
        Ok(
            json!({"tools":exposed,"next_cursor":result["nextCursor"].as_str().filter(|cursor| cursor.len()<=1024),"truncated":exposed.len()<tools.len()}),
        )
    }

    pub fn call(
        &mut self,
        name: &str,
        arguments: &Value,
        cancel: &AtomicBool,
    ) -> Result<Value, String> {
        let schema = self.tools.get(name).ok_or(
            "Consulte a lista de ferramentas MCP nesta tarefa antes de chamar a ferramenta.",
        )?;
        validate_value(schema, arguments, "$", 0)?;
        let result = self.rpc(
            "tools/call",
            json!({"name":name,"arguments":arguments}),
            cancel,
        )?;
        let mut text = Vec::new();
        let mut omitted = 0;
        let mut truncated_text = false;
        for part in result["content"].as_array().into_iter().flatten().take(24) {
            if part["type"] == "text" {
                if let Some(value) = part["text"].as_str() {
                    truncated_text |= value.len() > 4096;
                    text.push(clipped(value, 4096));
                }
            } else {
                omitted += 1;
            }
        }
        if let Some(parts) = result["content"].as_array() {
            omitted += parts.len().saturating_sub(24);
        }
        let structured = result
            .get("structuredContent")
            .filter(|value| serde_json::to_vec(value).is_ok_and(|text| text.len() <= 8192));
        Ok(
            json!({"content":text,"structured_content":structured,"is_error":result["isError"]==true,"omitted_content":omitted,"truncated_text":truncated_text,"structured_omitted":result.get("structuredContent").is_some() && structured.is_none(),"source":"external_mcp"}),
        )
    }
}

fn read_response<R: BufRead>(
    reader: R,
    sse: bool,
    id: u64,
    cancel: &AtomicBool,
) -> Result<Value, String> {
    let mut reader = reader.take((BODY_LIMIT + 1) as u64);
    if !sse {
        let mut bytes = Vec::new();
        reader
            .read_to_end(&mut bytes)
            .map_err(|error| error.to_string())?;
        if cancel.load(Ordering::Relaxed) || bytes.len() > BODY_LIMIT {
            return Err("Resposta MCP interrompida ou acima do limite.".into());
        }
        let value: Value = serde_json::from_slice(&bytes).map_err(|_| "JSON-RPC inválido.")?;
        return validate_reply(value, id).ok_or("Resposta MCP de outra requisição.".into());
    }
    let mut event = String::new();
    let mut line = String::new();
    while !cancel.load(Ordering::Relaxed) {
        line.clear();
        let count = reader
            .read_line(&mut line)
            .map_err(|error| error.to_string())?;
        if reader.limit() == 0 {
            return Err("Stream MCP acima do limite.".into());
        }
        if count == 0 {
            break;
        }
        let line = line.trim_end_matches(['\r', '\n']);
        if line.is_empty() && !event.is_empty() {
            let value: Value =
                serde_json::from_str(&event).map_err(|_| "Evento JSON-RPC inválido.")?;
            event.clear();
            if let Some(reply) = validate_reply(value, id) {
                return Ok(reply);
            }
        } else if let Some(data) = line.strip_prefix("data:") {
            event.push_str(data.strip_prefix(' ').unwrap_or(data));
            event.push('\n');
        }
    }
    Err("O stream MCP terminou sem a resposta da requisição.".into())
}

fn validate_reply(value: Value, id: u64) -> Option<Value> {
    (value["jsonrpc"] == "2.0" && value["id"].as_u64() == Some(id)).then_some(value)
}

fn validate_value(schema: &Value, value: &Value, path: &str, depth: usize) -> Result<(), String> {
    if depth > 16 {
        return Err("Parâmetros MCP aninhados demais.".into());
    }
    let has_type = |kind: &str| match kind {
        "object" => value.is_object(),
        "array" => value.is_array(),
        "string" => value.is_string(),
        "integer" => value.is_i64() || value.is_u64(),
        "number" => value.is_number(),
        "boolean" => value.is_boolean(),
        "null" => value.is_null(),
        _ => false,
    };
    let valid = match &schema["type"] {
        Value::String(kind) => has_type(kind),
        Value::Array(types) => types.iter().any(|kind| kind.as_str().is_some_and(has_type)),
        _ => true,
    };
    if !valid
        || schema["enum"]
            .as_array()
            .is_some_and(|options| !options.contains(value))
    {
        return Err(format!("Parâmetro MCP inválido em {path}."));
    }
    if let Some(object) = value.as_object() {
        for required in schema["required"]
            .as_array()
            .into_iter()
            .flatten()
            .filter_map(Value::as_str)
        {
            if !object.contains_key(required) {
                return Err(format!("Falta o parâmetro MCP {path}.{required}."));
            }
        }
        for (key, item) in object {
            let property = schema["properties"].get(key);
            if let Some(property) = property {
                validate_value(property, item, &format!("{path}.{key}"), depth + 1)?;
            } else if schema["additionalProperties"] == false {
                return Err(format!("Parâmetro MCP não permitido em {path}.{key}."));
            }
        }
    }
    if let (Some(items), Some(item_schema)) = (value.as_array(), schema.get("items")) {
        for (index, item) in items.iter().enumerate() {
            validate_value(item_schema, item, &format!("{path}[{index}]"), depth + 1)?;
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    #[ignore = "connects to a public MCP server without private data"]
    fn discovers_tools_from_a_real_public_mcp_server() {
        assert_eq!(
            std::env::var("OC_MCP_PUBLIC_TEST").as_deref(),
            Ok("enabled")
        );
        let mut client = McpClient::new("https://mcp.deepwiki.com/mcp", "").unwrap();
        let tools = client.list(None, &AtomicBool::new(false)).unwrap();
        assert!(tools["tools"].as_array().is_some_and(|tools| {
            tools
                .iter()
                .any(|tool| tool["name"] == "read_wiki_structure")
        }));
        assert_eq!(
            client.schema("read_wiki_structure").unwrap()["inputSchema"]["type"],
            "object"
        );
    }

    #[test]
    fn initializes_and_invokes_a_tool_over_the_same_http_session() {
        use std::{io::Write, net::TcpListener};
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            for expected in [
                "initialize",
                "notifications/initialized",
                "tools/list",
                "tools/call",
            ] {
                let (mut connection, _) = listener.accept().unwrap();
                let mut reader = BufReader::new(&mut connection);
                let mut headers = String::new();
                loop {
                    let mut line = String::new();
                    reader.read_line(&mut line).unwrap();
                    if line == "\r\n" || line.is_empty() {
                        break;
                    }
                    headers.push_str(&line);
                }
                let lower = headers.to_ascii_lowercase();
                assert!(lower.contains("authorization: bearer mcp-fixture-secret"));
                if expected != "initialize" {
                    assert!(lower.contains("mcp-session-id: test-session"));
                    assert!(lower.contains("mcp-protocol-version: 2025-06-18"));
                }
                let length: usize = lower
                    .lines()
                    .find_map(|line| line.strip_prefix("content-length: "))
                    .unwrap()
                    .trim()
                    .parse()
                    .unwrap();
                let mut body = vec![0; length];
                reader.read_exact(&mut body).unwrap();
                let call: Value = serde_json::from_slice(&body).unwrap();
                assert_eq!(call["method"], expected);
                let result = match expected {
                    "initialize" => json!({"protocolVersion":PROTOCOL,"capabilities":{"tools":{}}}),
                    "notifications/initialized" => {
                        write!(connection, "HTTP/1.1 202 Accepted\r\nConnection: close\r\nContent-Length: 0\r\n\r\n").unwrap();
                        continue;
                    }
                    "tools/list" => json!({"tools":[{
                        "name":"inspect","inputSchema":{"type":"object","required":["path"],"properties":{"path":{"type":"string"}}}
                    }]}),
                    "tools/call" => {
                        assert_eq!(
                            call["params"],
                            json!({"name":"inspect","arguments":{"path":"src"}})
                        );
                        json!({"content":[{"type":"text","text":"fixture-result"}],"structuredContent":{"id":42}})
                    }
                    _ => unreachable!(),
                };
                let body = json!({"jsonrpc":"2.0","id":call["id"],"result":result}).to_string();
                write!(connection, "HTTP/1.1 200 OK\r\nConnection: close\r\nContent-Type: application/json\r\nMcp-Session-Id: test-session\r\nContent-Length: {}\r\n\r\n{}",body.len(),body).unwrap();
            }
        });
        let mut client =
            McpClient::new("https://fixture.example/mcp", "mcp-fixture-secret").unwrap();
        client.endpoint = format!("http://{address}/mcp");
        let cancel = AtomicBool::new(false);
        let tools = client.list(None, &cancel).unwrap();
        assert_eq!(tools["tools"][0]["name"], "inspect");
        assert_eq!(
            client.schema("inspect").unwrap()["inputSchema"]["required"][0],
            "path"
        );
        assert!(client.call("inspect", &json!({"path":2}), &cancel).is_err());
        let result = client
            .call("inspect", &json!({"path":"src"}), &cancel)
            .unwrap();
        assert_eq!(result["content"][0], "fixture-result");
        assert_eq!(result["structured_content"]["id"], 42);
        server.join().unwrap();
    }

    #[test]
    fn correlated_sse_reply_ignores_notifications_and_other_ids() {
        let stream = b"data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\"}\n\ndata: {\"jsonrpc\":\"2.0\",\"id\":18,\"result\":{}}\n\ndata: {\"jsonrpc\":\"2.0\",\"id\":19,\"result\":{\"ok\":true}}\n\n";
        assert_eq!(
            read_response(&stream[..], true, 19, &AtomicBool::new(false)).unwrap()["result"]["ok"],
            true
        );
        assert!(read_response(&stream[..], true, 20, &AtomicBool::new(false)).is_err());
    }

    #[test]
    fn schema_rejects_unlisted_and_wrongly_typed_arguments() {
        let schema = json!({"type":"object","required":["count"],"additionalProperties":false,"properties":{"count":{"type":"integer"}}});
        assert!(validate_value(&schema, &json!({"count":"10"}), "$", 0).is_err());
        assert!(validate_value(&schema, &json!({"count":10,"extra":true}), "$", 0).is_err());
        assert!(validate_value(&schema, &json!({"count":10}), "$", 0).is_ok());
    }
}
