use crate::{clipped, digest, storage, Config, Session, MAX_CONTEXT, MAX_TEXT};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    fs, io,
    path::{Path, PathBuf},
};

const LIMIT: usize = MAX_CONTEXT + 4096;

#[derive(Serialize, Deserialize)]
struct SavedTurn {
    session_revision: String,
    endpoint: String,
    model: String,
    tools: bool,
    messages: Vec<Value>,
}

pub struct TurnJournal {
    path: PathBuf,
    endpoint: String,
    model: String,
    tools: bool,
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
    ) -> Result<(Self, Vec<Value>), String> {
        let journal = Self {
            path: Self::path(path),
            endpoint: config.endpoint.clone(),
            model: config.model.clone(),
            tools: config.tools,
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
            {
                return Err(
                    "Para retomar, selecione o mesmo provedor, modelo e modo usados na tarefa."
                        .into(),
                );
            }
            let mut messages = saved.messages;
            seal_interrupted_batch(&mut messages)?;
            journal.save(&messages)?;
            return Ok((journal, messages));
        };
        if journal.path.exists() {
            return Err("Retome ou encerre a tarefa pendente antes de enviar uma nova mensagem nesta conversa.".into());
        }
        let messages = vec![json!({"role":"user","content":clipped(prompt, MAX_TEXT)})];
        journal.save(&messages)?;
        Ok((journal, messages))
    }

    pub(crate) fn save(&self, messages: &[Value]) -> Result<(), String> {
        #[derive(Serialize)]
        struct Record<'a> {
            session_revision: &'a str,
            endpoint: &'a str,
            model: &'a str,
            tools: bool,
            messages: &'a [Value],
        }
        let bytes = serde_json::to_vec(&Record {
            session_revision: &self.session_revision,
            endpoint: &self.endpoint,
            model: &self.model,
            tools: self.tools,
            messages,
        })
        .map_err(|error| error.to_string())?;
        if bytes.len() > LIMIT {
            return Err("A tarefa ultrapassou o limite do diário. Revise a atividade registrada antes de iniciar outro turno.".into());
        }
        storage::atomic_write(&self.path, &bytes)
    }
}

fn seal_interrupted_batch(messages: &mut Vec<Value>) -> Result<(), String> {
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
            tools: true,
        };
        let (journal, mut messages) =
            TurnJournal::open(&path, &session, &config, Some("Tarefa")).unwrap();
        messages.push(json!({"role":"assistant","tool_calls":[{"id":"saved"},{"id":"unknown"}]}));
        messages.push(json!({"role":"tool","tool_call_id":"saved","content":"durable output"}));
        journal.save(&messages).unwrap();
        assert!(!fs::read_to_string(&journal.path)
            .unwrap()
            .contains("canary-secret"));
        let (_, resumed) = TurnJournal::open(&path, &session, &config, None).unwrap();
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
