use crate::{
    clipped, digest, github::WorkflowRun, storage, Config, Session, MAX_CONTEXT, MAX_TEXT,
};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    fs, io,
    path::{Path, PathBuf},
    sync::atomic::AtomicBool,
    time::{SystemTime, UNIX_EPOCH},
};

const LIMIT: usize = MAX_CONTEXT + 4096;

#[derive(Serialize, Deserialize)]
struct SavedTurn {
    session_revision: String,
    endpoint: String,
    model: String,
    tools: bool,
    #[serde(default)]
    mcp_endpoint: Option<String>,
    messages: Vec<Value>,
    #[serde(default)]
    approved_watch: Option<ApprovedWatch>,
}

#[derive(Deserialize, Serialize)]
pub(crate) struct ApprovedWatch {
    pub call_id: String,
    owner: String,
    repo: String,
    run_id: u64,
    deadline_unix_s: u64,
    token_required: bool,
}

impl ApprovedWatch {
    pub fn from_call(call_id: &str, args: &Value, token_required: bool) -> Result<Self, String> {
        let owner = crate::field(args, "owner")?;
        let repo = crate::field(args, "repo")?;
        let run_id = args["run_id"]
            .as_u64()
            .ok_or("ID numérico da execução ausente.")?;
        WorkflowRun::new(owner, repo, run_id)?;
        let timeout = args["timeout_seconds"]
            .as_u64()
            .unwrap_or(600)
            .clamp(1, 1200);
        Ok(Self {
            call_id: call_id.into(),
            owner: owner.into(),
            repo: repo.into(),
            run_id,
            deadline_unix_s: now()?.saturating_add(timeout),
            token_required,
        })
    }

    fn verify_binding(&self, messages: &[Value]) -> Result<(), String> {
        let Some(batch) = messages
            .iter()
            .rposition(|message| message["role"] == "assistant")
        else {
            return Err(
                "A espera persistida não está vinculada a uma chamada de ferramenta.".into(),
            );
        };
        let linked = messages[batch]["tool_calls"]
            .as_array()
            .is_some_and(|calls| {
                calls.iter().any(|call| {
                    if call["id"] != self.call_id || call["function"]["name"] != "github_wait_run" {
                        return false;
                    }
                    let Some(args) = call["function"]["arguments"].as_str() else {
                        return false;
                    };
                    let Ok(args) = serde_json::from_str::<Value>(args) else {
                        return false;
                    };
                    args["owner"] == self.owner
                        && args["repo"] == self.repo
                        && args["run_id"] == self.run_id
                })
            });
        let already_finished = messages[batch + 1..]
            .iter()
            .any(|message| message["role"] == "tool" && message["tool_call_id"] == self.call_id);
        if !linked || already_finished {
            return Err("A espera persistida não corresponde a uma operação pendente.".into());
        }
        Ok(())
    }

    pub fn wait(
        &self,
        token: &str,
        cancel: &AtomicBool,
        emit: &dyn Fn(crate::Event),
    ) -> Result<Value, String> {
        let remaining = self.deadline_unix_s.saturating_sub(now()?);
        if remaining == 0 {
            return Err(
                "O prazo da espera original expirou. A execução remota pode continuar.".into(),
            );
        }
        WorkflowRun::new(&self.owner, &self.repo, self.run_id)?.wait(token, remaining, cancel, emit)
    }
}

fn now() -> Result<u64, String> {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|time| time.as_secs())
        .map_err(|error| error.to_string())
}

pub struct TurnJournal {
    path: PathBuf,
    endpoint: String,
    model: String,
    tools: bool,
    mcp_endpoint: Option<String>,
    session_revision: String,
}

impl TurnJournal {
    fn path(session: &Path) -> PathBuf {
        session.with_extension("turn.json")
    }

    pub fn pending(session: &Path) -> bool {
        Self::path(session).is_file()
    }

    pub fn dismiss(session: &Path) -> Result<(), String> {
        let path = Self::path(session);
        match fs::remove_file(&path) {
            Ok(()) => Ok(()),
            Err(error) if error.kind() == io::ErrorKind::NotFound => Ok(()),
            Err(error) => Err(error.to_string()),
        }
    }

    pub(crate) fn open(
        path: &Path,
        session: &Session,
        config: &Config,
        prompt: Option<&str>,
    ) -> Result<(Self, Vec<Value>, Option<ApprovedWatch>), String> {
        let journal = Self {
            path: Self::path(path),
            endpoint: config.endpoint.clone(),
            model: config.model.clone(),
            tools: config.tools,
            mcp_endpoint: config.mcp_endpoint.clone(),
            session_revision: digest(
                &serde_json::to_vec(session).map_err(|error| error.to_string())?,
            ),
        };
        let Some(prompt) = prompt else {
            let saved: SavedTurn = serde_json::from_slice(&storage::bounded(&journal.path, LIMIT)?)
                .map_err(|error| error.to_string())?;
            if saved.session_revision != journal.session_revision {
                return Err(
                    "O histórico já mudou. Encerre a pendência para evitar duplicar a tarefa."
                        .into(),
                );
            }
            if saved.endpoint != journal.endpoint
                || saved.model != journal.model
                || saved.tools != journal.tools
                || saved.mcp_endpoint != journal.mcp_endpoint
            {
                return Err(
                    "Para retomar, selecione o mesmo provedor, modelo e modo usados na tarefa."
                        .into(),
                );
            }
            let mut messages = saved.messages;
            if let Some(watch) = saved.approved_watch {
                watch.verify_binding(&messages)?;
                if watch.token_required && config.github_token.is_empty() {
                    return Err(
                        "Reinsira o token GitHub em Ajustes para retomar esta espera privada."
                            .into(),
                    );
                }
                return Ok((journal, messages, Some(watch)));
            }
            seal_interrupted_batch(&mut messages)?;
            journal.save(&messages)?;
            return Ok((journal, messages, None));
        };
        if journal.path.exists() {
            return Err("Retome ou encerre a tarefa pendente antes de enviar uma nova mensagem nesta conversa.".into());
        }
        let messages = vec![json!({"role":"user","content":clipped(prompt, MAX_TEXT)})];
        journal.save(&messages)?;
        Ok((journal, messages, None))
    }

    pub(crate) fn save(&self, messages: &[Value]) -> Result<(), String> {
        self.write(messages, None)
    }

    pub(crate) fn save_watch(
        &self,
        messages: &[Value],
        watch: &ApprovedWatch,
    ) -> Result<(), String> {
        watch.verify_binding(messages)?;
        self.write(messages, Some(watch))
    }

    fn write(&self, messages: &[Value], watch: Option<&ApprovedWatch>) -> Result<(), String> {
        #[derive(Serialize)]
        struct Record<'a> {
            session_revision: &'a str,
            endpoint: &'a str,
            model: &'a str,
            tools: bool,
            mcp_endpoint: Option<&'a str>,
            messages: &'a [Value],
            approved_watch: Option<&'a ApprovedWatch>,
        }
        let bytes = serde_json::to_vec(&Record {
            session_revision: &self.session_revision,
            endpoint: &self.endpoint,
            model: &self.model,
            tools: self.tools,
            mcp_endpoint: self.mcp_endpoint.as_deref(),
            messages,
            approved_watch: watch,
        })
        .map_err(|error| error.to_string())?;
        if bytes.len() > LIMIT {
            return Err("A tarefa ultrapassou o limite do diário. Revise a atividade registrada antes de iniciar outro turno.".into());
        }
        storage::atomic_write(&self.path, &bytes)
    }
}

pub(crate) fn seal_interrupted_batch(messages: &mut Vec<Value>) -> Result<(), String> {
    if messages
        .first()
        .is_none_or(|message| message["role"] != "user")
    {
        return Err("Diário da tarefa inválido.".into());
    }
    let Some(batch) = messages
        .iter()
        .rposition(|message| message["role"] == "assistant")
    else {
        return Ok(());
    };
    let Some(calls) = messages[batch]["tool_calls"].as_array() else {
        return Ok(());
    };
    let mut missing = Vec::new();
    for call in calls {
        let id = call["id"]
            .as_str()
            .ok_or("Diário sem identificador da operação.")?;
        if !messages[batch + 1..]
            .iter()
            .any(|message| message["role"] == "tool" && message["tool_call_id"] == id)
        {
            missing.push(json!({
                "role": "tool",
                "tool_call_id": id,
                "content": "{\"ok\":false,\"status\":\"interrupted_unknown\",\"error\":\"Interrupted before a durable result was saved. Inspect the workspace before requesting any new operation; do not replay this operation automatically.\"}"
            }));
        }
    }
    messages.extend(missing);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn recovery_retains_only_an_approved_watch_bound_to_its_exact_run() {
        let root = std::env::temp_dir().join(storage::id().unwrap());
        fs::create_dir(&root).unwrap();
        let path = root.join("session.json");
        let session = Session::default();
        let mut config = Config {
            endpoint: "https://example.test/v1".into(),
            model: "coding".into(),
            key: String::new(),
            github_token: "test-github-secret".into(),
            mcp_endpoint: None,
            mcp_token: String::new(),
            tools: true,
            effort: Default::default(),
        };
        let (journal, mut messages, _) =
            TurnJournal::open(&path, &session, &config, Some("Espere a CI")).unwrap();
        let args = json!({"owner":"org","repo":"project","run_id":41});
        messages.push(json!({"role":"assistant","tool_calls":[{"id":"call1","function":{"name":"github_wait_run","arguments":args.to_string()}}]}));
        let watch = ApprovedWatch::from_call("call1", &args, true).unwrap();
        let other = ApprovedWatch::from_call(
            "call1",
            &json!({"owner":"org","repo":"project","run_id":42}),
            true,
        )
        .unwrap();
        assert!(journal.save_watch(&messages, &other).is_err());
        journal.save_watch(&messages, &watch).unwrap();
        assert!(!fs::read_to_string(&journal.path)
            .unwrap()
            .contains("test-github-secret"));
        config.github_token.clear();
        assert!(TurnJournal::open(&path, &session, &config, None).is_err());
        config.github_token = "reauthorized-token".into();
        let (_, resumed, restored) = TurnJournal::open(&path, &session, &config, None).unwrap();
        assert_eq!(resumed.len(), 2);
        assert_eq!(restored.unwrap().run_id, 41);
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn resumed_turn_preserves_results_and_marks_missing_operations_without_replaying() {
        let root = std::env::temp_dir().join(storage::id().unwrap());
        fs::create_dir(&root).unwrap();
        let path = root.join("session.json");
        let session = Session::default();
        let config = Config {
            endpoint: "https://example.test/v1".into(),
            model: "coding".into(),
            key: "canary-secret".into(),
            github_token: String::new(),
            mcp_endpoint: None,
            mcp_token: String::new(),
            tools: true,
            effort: Default::default(),
        };
        let (journal, mut messages, _) =
            TurnJournal::open(&path, &session, &config, Some("Tarefa")).unwrap();
        messages.push(json!({"role":"assistant","tool_calls":[{"id":"saved"},{"id":"unknown"}]}));
        messages.push(json!({"role":"tool","tool_call_id":"saved","content":"durable output"}));
        journal.save(&messages).unwrap();
        assert!(!fs::read_to_string(&journal.path)
            .unwrap()
            .contains("canary-secret"));
        let (_, resumed, _) = TurnJournal::open(&path, &session, &config, None).unwrap();
        assert_eq!(resumed[2]["content"], "durable output");
        assert_eq!(resumed[3]["tool_call_id"], "unknown");
        assert!(resumed[3]["content"]
            .as_str()
            .unwrap()
            .contains("interrupted_unknown"));
        let changed = Session {
            messages: vec![json!({"role":"user","content":"outro turno"})],
        };
        assert!(TurnJournal::open(&path, &changed, &config, None).is_err());
        TurnJournal::dismiss(&path).unwrap();
        assert!(!TurnJournal::pending(&path));
        fs::remove_dir_all(root).unwrap();
    }
}
