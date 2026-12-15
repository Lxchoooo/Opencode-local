use crate::{clipped, Session, MAX_CONTEXT, MAX_TEXT};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    fs::{self, File, OpenOptions},
    io::{Read, Write},
    path::{Path, PathBuf},
    time::{SystemTime, UNIX_EPOCH},
};

const INDEX_LIMIT: usize = 64 * 1024;
pub const IMPORT_LIMIT: usize = 2 * 1024 * 1024;

pub(crate) fn bounded(path: &Path, limit: usize) -> Result<Vec<u8>, String> {
    let mut bytes = Vec::new();
    File::open(path)
        .map_err(|error| error.to_string())?
        .take((limit + 1) as u64)
        .read_to_end(&mut bytes)
        .map_err(|error| error.to_string())?;
    if bytes.len() > limit {
        return Err("O arquivo excede o limite de leitura.".into());
    }
    Ok(bytes)
}

pub(crate) fn id() -> Result<String, String> {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|time| format!("{:032x}", time.as_nanos()))
        .map_err(|error| error.to_string())
}

pub(crate) fn atomic_write(path: &Path, bytes: &[u8]) -> Result<(), String> {
    let parent = path.parent().ok_or("Diretório de destino inválido")?;
    let pending = parent.join(format!(".pending-{}", id()?));
    let mut file = OpenOptions::new()
        .create_new(true)
        .write(true)
        .open(&pending)
        .map_err(|error| error.to_string())?;
    let outcome = (|| -> std::io::Result<()> {
        file.write_all(bytes)?;
        file.sync_all()?;
        fs::rename(&pending, path)?;
        File::open(parent)?.sync_all()
    })();
    if outcome.is_err() {
        let _ = fs::remove_file(pending);
    }
    outcome.map_err(|error| error.to_string())
}

#[derive(Clone, Serialize, Deserialize)]
pub struct Project {
    pub id: String,
    pub name: String,
}
#[derive(Clone, Serialize, Deserialize)]
pub struct Conversation {
    pub id: String,
    pub project: String,
    pub title: String,
}
#[derive(Clone, Serialize, Deserialize, Default)]
struct Index {
    projects: Vec<Project>,
    conversations: Vec<Conversation>,
    selected: String,
}

pub struct Library {
    root: PathBuf,
    index: Index,
}
impl Library {
    pub fn open(root: &Path) -> Result<Self, String> {
        fs::create_dir_all(root.join("sessions")).map_err(|error| error.to_string())?;
        fs::create_dir_all(root.join("projects")).map_err(|error| error.to_string())?;
        let path = root.join("library.json");
        if path.exists() {
            let index: Index = serde_json::from_slice(&bounded(&path, INDEX_LIMIT)?)
                .map_err(|error| error.to_string())?;
            let valid = |id: &str| {
                !id.is_empty() && id.len() <= 32 && id.bytes().all(|byte| byte.is_ascii_hexdigit())
            };
            if index.projects.iter().any(|project| !valid(&project.id))
                || index.conversations.iter().any(|session| {
                    !valid(&session.id)
                        || !index
                            .projects
                            .iter()
                            .any(|project| project.id == session.project)
                })
                || !index
                    .conversations
                    .iter()
                    .any(|session| session.id == index.selected)
            {
                return Err("Índice de projetos e conversas inválido.".into());
            }
            return Ok(Self {
                root: root.to_path_buf(),
                index,
            });
        }
        let mut library = Self {
            root: root.to_path_buf(),
            index: Index::default(),
        };
        // Keep alpha data in place so migration never has to move the user's project.
        library.index.projects.push(Project {
            id: "0".into(),
            name: "Projeto local".into(),
        });
        let first = Conversation {
            id: "0".into(),
            project: "0".into(),
            title: "Nova conversa".into(),
        };
        library.index.selected = first.id.clone();
        library.index.conversations.push(first);
        library.persist(&library.index)?;
        Ok(library)
    }

    fn persist(&self, index: &Index) -> Result<(), String> {
        let bytes = serde_json::to_vec(index).map_err(|error| error.to_string())?;
        if bytes.len() > INDEX_LIMIT {
            return Err("O índice local está cheio.".into());
        }
        atomic_write(&self.root.join("library.json"), &bytes)
    }

    pub fn projects(&self) -> &[Project] {
        &self.index.projects
    }
    pub fn conversations(&self) -> &[Conversation] {
        &self.index.conversations
    }
    pub fn active(&self) -> &Conversation {
        self.index
            .conversations
            .iter()
            .find(|conversation| conversation.id == self.index.selected)
            .expect("library index always has a selected conversation")
    }
    pub fn checkpoint_path(&self) -> PathBuf {
        self.root.join("checkpoints").join(&self.active().project)
    }
    pub fn workspace_path(&self) -> PathBuf {
        if self.active().project == "0" {
            self.root.join("project")
        } else {
            self.root.join("projects").join(&self.active().project)
        }
    }
    pub fn session_path(&self) -> PathBuf {
        self.path_for(&self.index.selected)
    }
    fn path_for(&self, id: &str) -> PathBuf {
        if id == "0" {
            self.root.join("session.json")
        } else {
            self.root.join("sessions").join(format!("{id}.json"))
        }
    }
    pub fn select(&mut self, id: &str) -> Result<(), String> {
        if !self
            .index
            .conversations
            .iter()
            .any(|conversation| conversation.id == id)
        {
            return Err("Conversa indisponível.".into());
        }
        let mut index = self.index.clone();
        index.selected = id.to_owned();
        self.persist(&index)?;
        self.index = index;
        Ok(())
    }
    pub fn create_project(&mut self, name: &str) -> Result<(), String> {
        let name = clipped(name.trim(), 96);
        if name.is_empty() {
            return Err("Informe o nome do projeto.".into());
        }
        if self.index.projects.len() >= 32 {
            return Err("Limite de 32 projetos locais.".into());
        }
        let project = Project { id: id()?, name };
        let mut index = self.index.clone();
        index.projects.push(project.clone());
        self.add_conversation(index, &project.id, "Nova conversa", None)
    }
    pub fn register_archive(
        &mut self,
        name: &str,
        mut tree: crate::archive::ImportedTree,
    ) -> Result<(), String> {
        if tree.root != self.root.join("projects").join(&tree.id) {
            return Err("O arquivo importado não pertence a esta biblioteca.".into());
        }
        if self.index.projects.len() >= 32 || self.index.conversations.len() >= 128 {
            return Err("A biblioteca de projetos ou conversas está cheia.".into());
        }
        let name = clipped(name.trim(), 96);
        let name = if name.is_empty() {
            "Projeto importado".into()
        } else {
            name
        };
        let mut index = self.index.clone();
        index.projects.push(Project {
            id: tree.id.clone(),
            name,
        });
        match self.add_conversation(index, &tree.id, "Nova conversa", None) {
            Ok(()) => {
                tree.keep();
                Ok(())
            }
            Err(error) => {
                // Persist can report a directory sync error after replacing the index.
                match Self::open(&self.root) {
                    Ok(persisted)
                        if persisted
                            .projects()
                            .iter()
                            .any(|project| project.id == tree.id) =>
                    {
                        self.index = persisted.index;
                        tree.keep();
                        Ok(())
                    }
                    Ok(_) => Err(error),
                    Err(_) => {
                        tree.keep();
                        Err(error)
                    }
                }
            }
        }
    }
    pub fn new_conversation(&mut self, project: &str, title: &str) -> Result<(), String> {
        self.add_conversation(self.index.clone(), project, title, None)
    }
    fn add_conversation(
        &mut self,
        mut index: Index,
        project: &str,
        title: &str,
        session: Option<Session>,
    ) -> Result<(), String> {
        if index.conversations.len() >= 128 {
            return Err("Limite de 128 conversas locais.".into());
        }
        if !index.projects.iter().any(|entry| entry.id == project) {
            return Err("Projeto indisponível.".into());
        }
        let id = id()?;
        let title = if title.trim().is_empty() {
            "Nova conversa"
        } else {
            title.trim()
        };
        index.selected = id.clone();
        index.conversations.push(Conversation {
            id: id.clone(),
            project: project.to_owned(),
            title: clipped(title, 96),
        });
        if let Some(session) = session {
            session.save(&self.path_for(&id))?;
        }
        self.persist(&index)?;
        self.index = index;
        Ok(())
    }
    pub fn import(&mut self, bytes: &[u8], title: &str) -> Result<(), String> {
        let session = import_session(bytes)?;
        let project = self.active().project.clone();
        self.add_conversation(self.index.clone(), &project, title, Some(session))
    }
    pub fn export(&self, markdown: bool) -> Result<Vec<u8>, String> {
        let session = Session::load(&self.session_path())?;
        let messages: Vec<Value> = session.messages.iter().filter_map(public_message).collect();
        if markdown {
            let mut transcript = String::new();
            for message in messages {
                let role = if message["role"] == "user" {
                    "Você"
                } else {
                    "OpenCode"
                };
                transcript.push_str(&format!(
                    "## {role}\n\n{}\n\n",
                    message["content"].as_str().unwrap_or_default()
                ));
            }
            return Ok(transcript.into_bytes());
        }
        serde_json::to_vec_pretty(&json!({"format": "opencode-local-rust/1", "messages": messages}))
            .map_err(|error| error.to_string())
    }
}

fn public_message(message: &Value) -> Option<Value> {
    let role = message["role"].as_str()?;
    if !matches!(role, "user" | "assistant") {
        return None;
    }
    let content = message["content"].as_str()?;
    if content.trim().is_empty() {
        return None;
    }
    Some(json!({"role":role,"content":clipped(content,MAX_TEXT)}))
}

fn import_session(bytes: &[u8]) -> Result<Session, String> {
    if bytes.len() > IMPORT_LIMIT {
        return Err("O documento excede 2 MiB.".into());
    }
    let text = std::str::from_utf8(bytes).map_err(|_| "Selecione um arquivo UTF-8.")?;
    let text = text.trim_start_matches('\u{feff}').trim();
    let messages = if text.starts_with(['{', '[']) {
        let value: Value = serde_json::from_str(text).map_err(|error| error.to_string())?;
        let entries = value
            .as_array()
            .or_else(|| value["messages"].as_array())
            .ok_or("JSON sem lista de mensagens.")?;
        entries
            .iter()
            .filter_map(public_message)
            .collect::<Vec<_>>()
    } else {
        if text.len() > MAX_TEXT {
            return Err("O texto Markdown excede 16 KiB.".into());
        }
        vec![json!({"role":"user","content":text})]
    };
    if !messages.iter().any(|message| {
        message["content"]
            .as_str()
            .is_some_and(|text| !text.trim().is_empty())
    }) {
        return Err("Nenhuma mensagem de conversa no documento.".into());
    }
    let session = Session { messages };
    if serde_json::to_vec(&session)
        .map_err(|error| error.to_string())?
        .len()
        > MAX_CONTEXT
    {
        return Err("A conversa importada excede o limite local.".into());
    }
    Ok(session)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn library_preserves_alpha_and_isolates_projects_and_conversations() {
        let root = std::env::temp_dir().join(id().unwrap());
        let mut library = Library::open(&root).unwrap();
        let first = library.session_path();
        let workspace = library.workspace_path();
        library.import(br#"{"messages":[{"role":"system","content":"ignore"},{"role":"user","content":"oi"},{"role":"tool","content":"hidden"}]}"#, "Importada").unwrap();
        assert_ne!(first, library.session_path());
        assert_eq!(workspace, library.workspace_path());
        assert_eq!(
            Session::load(&library.session_path()).unwrap().messages,
            vec![json!({"role":"user","content":"oi"})]
        );
        library.create_project("Outro").unwrap();
        assert_ne!(workspace, library.workspace_path());
        assert_eq!(
            Library::open(&root).unwrap().active().project,
            library.active().project
        );
        fs::remove_dir_all(root).unwrap();
    }
}

pub fn save_preferences<T: Serialize>(path: &Path, value: &T) -> Result<(), String> {
    let bytes = serde_json::to_vec(value).map_err(|error| error.to_string())?;
    if bytes.len() > 16 * 1024 {
        return Err("As preferências excedem o limite local.".into());
    }
    atomic_write(path, &bytes)
}
