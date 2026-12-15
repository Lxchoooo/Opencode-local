use crate::{digest, relative, storage, Workspace, MAX_FILE};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{collections::HashSet, fs, path::Path};

const MAX_CHANGES: usize = 8;
const MAX_RECORDS: usize = 12;
const MAX_RECORD_BYTES: usize = 6 * MAX_FILE + 32768;

#[derive(Deserialize)]
pub struct Change {
    pub path: String,
    pub content: String,
    pub expected_sha256: String,
}

#[derive(Serialize, Deserialize)]
struct Before {
    path: String,
    original: Option<String>,
    revision: String,
    published: String,
}

#[derive(Serialize, Deserialize)]
struct Record {
    id: String,
    completed: bool,
    files: Vec<Before>,
}

pub struct Checkpoint {
    pub id: String,
    pub paths: Vec<String>,
    pub completed: bool,
}

impl Workspace {
    pub fn with_checkpoints(path: &Path, history: &Path) -> Result<Self, String> {
        let mut workspace = Self::open(path)?;
        fs::create_dir_all(history).map_err(|error| error.to_string())?;
        workspace.history = Some(history.to_path_buf());
        Ok(workspace)
    }

    pub fn apply_changes(&self, changes: Vec<Change>) -> Result<Value, String> {
        let history = self
            .history
            .as_ref()
            .ok_or("Checkpoints indisponíveis neste projeto.")?;
        if changes.is_empty() || changes.len() > MAX_CHANGES {
            return Err("Envie de um a oito arquivos por alteração.".into());
        }
        let id = storage::id()?;
        let mut record = Record {
            id: id.clone(),
            completed: false,
            files: Vec::new(),
        };
        let mut paths = HashSet::new();
        let mut total = 0;
        for change in &changes {
            let path = relative(&change.path)?;
            let path = self.normalized_target(path)?;
            if !paths.insert(path.clone()) || change.content.len() > MAX_FILE {
                return Err("Arquivo duplicado ou acima de 1 MiB.".into());
            }
            if self.revision(relative(&path)?)? != change.expected_sha256 {
                return Err(format!("Conflito de revisão em {path}."));
            }
            let original = if change.expected_sha256 == "absent" {
                None
            } else {
                let bytes = self.bytes(relative(&path)?)?;
                if digest(&bytes) != change.expected_sha256 {
                    return Err(format!("O arquivo {path} mudou durante o snapshot."));
                }
                total += bytes.len();
                if total > MAX_FILE {
                    return Err("Os snapshots da operação excedem 1 MiB.".into());
                }
                Some(String::from_utf8(bytes).map_err(|_| {
                    "Arquivos binários não podem ser substituídos por esta ferramenta."
                })?)
            };
            record.files.push(Before {
                path,
                original,
                revision: change.expected_sha256.clone(),
                published: digest(change.content.as_bytes()),
            });
        }
        self.reserve_checkpoint(history)?;
        let file = history.join(format!("{id}.json"));
        save_record(&record, &file)?;
        let mut results = Vec::new();
        for (change, previous) in changes.iter().zip(&record.files) {
            match self.write_raw(&previous.path, &change.content, &previous.revision) {
                Ok(result) => results.push(result),
                Err(error) => {
                    return Err(format!(
                        "{error} Checkpoint pendente {id}. Confira e restaure em Arquivos."
                    ))
                }
            }
        }
        record.completed = true;
        save_record(&record, &file)?;
        Ok(json!({"checkpoint":id,"files":results}))
    }

    pub fn checkpoints(&self) -> Result<Vec<Checkpoint>, String> {
        let history = self
            .history
            .as_ref()
            .ok_or("Checkpoints indisponíveis neste projeto.")?;
        let mut checkpoints = Vec::new();
        for id in checkpoint_ids(history)? {
            let record = read_record(history, &id)?;
            checkpoints.push(Checkpoint {
                id,
                completed: record.completed,
                paths: record.files.into_iter().map(|file| file.path).collect(),
            });
        }
        Ok(checkpoints)
    }

    pub fn restore_checkpoint(&self, id: &str) -> Result<usize, String> {
        let history = self
            .history
            .as_ref()
            .ok_or("Checkpoints indisponíveis neste projeto.")?;
        let record = read_record(history, id)?;
        let mut pending = Vec::new();
        for file in &record.files {
            let path = relative(&file.path)?;
            if self.normalized_target(path)? != file.path {
                return Err(format!("Destino do arquivo mudou: {}.", file.path));
            }
            let revision = self.revision(path)?;
            if revision == file.revision {
                continue;
            }
            if revision != file.published {
                return Err(format!(
                    "Alteração posterior em {}. A restauração não foi iniciada.",
                    file.path
                ));
            }
            pending.push(file);
        }
        let count = pending.len();
        for file in pending.into_iter().rev() {
            let path = relative(&file.path)?;
            if self.revision(path)? != file.published {
                return Err(format!(
                    "O arquivo {} mudou durante a restauração. O checkpoint foi mantido.",
                    file.path
                ));
            }
            if let Some(original) = &file.original {
                self.write_raw(&file.path, original, &file.published)?;
            } else {
                self.dir
                    .remove_file(path)
                    .map_err(|error| error.to_string())?;
                self.sync_directory(path)?;
            }
        }
        fs::remove_file(history.join(format!("{id}.json"))).map_err(|error| error.to_string())?;
        Ok(count)
    }

    fn normalized_target(&self, path: &Path) -> Result<String, String> {
        let leaf = path.file_name().ok_or("Informe o nome do arquivo.")?;
        let parent = path
            .parent()
            .filter(|parent| !parent.as_os_str().is_empty())
            .unwrap_or(Path::new("."));
        let parent = self
            .dir
            .canonicalize(parent)
            .map_err(|error| error.to_string())?;
        let resolved = parent.join(leaf);
        if self
            .dir
            .symlink_metadata(&resolved)
            .is_ok_and(|metadata| metadata.file_type().is_symlink())
        {
            return Err("Edição por link simbólico indisponível.".into());
        }
        resolved
            .to_str()
            .map(str::to_owned)
            .ok_or("Caminho não é UTF-8.".into())
    }

    fn reserve_checkpoint(&self, history: &Path) -> Result<(), String> {
        let ids = checkpoint_ids(history)?;
        if ids.len() < MAX_RECORDS {
            return Ok(());
        }
        for id in ids.iter().rev() {
            if read_record(history, id)?.completed {
                return fs::remove_file(history.join(format!("{id}.json")))
                    .map_err(|error| error.to_string());
            }
        }
        Err("Restaure um checkpoint pendente antes de iniciar outra alteração.".into())
    }
}

fn checkpoint_ids(history: &Path) -> Result<Vec<String>, String> {
    let mut ids = Vec::new();
    for entry in fs::read_dir(history).map_err(|error| error.to_string())? {
        let entry = entry.map_err(|error| error.to_string())?;
        let name = entry.file_name();
        if let Some(id) = name
            .to_str()
            .and_then(|name| name.strip_suffix(".json"))
            .filter(|id| valid_id(id))
        {
            ids.push(id.to_owned());
        }
        if ids.len() > MAX_RECORDS {
            return Err("Histórico de checkpoints inválido.".into());
        }
    }
    ids.sort_unstable_by(|left, right| right.cmp(left));
    Ok(ids)
}

fn valid_id(id: &str) -> bool {
    id.len() == 32 && id.bytes().all(|byte| byte.is_ascii_hexdigit())
}
fn read_record(history: &Path, id: &str) -> Result<Record, String> {
    if !valid_id(id) {
        return Err("Identificador de checkpoint inválido.".into());
    }
    let path = history.join(format!("{id}.json"));
    let record: Record = serde_json::from_slice(&storage::bounded(&path, MAX_RECORD_BYTES)?)
        .map_err(|error| error.to_string())?;
    if record.id != id || record.files.is_empty() || record.files.len() > MAX_CHANGES {
        return Err("Checkpoint inválido.".into());
    }
    Ok(record)
}
fn save_record(record: &Record, path: &Path) -> Result<(), String> {
    let bytes = serde_json::to_vec(record).map_err(|error| error.to_string())?;
    if bytes.len() > MAX_RECORD_BYTES {
        return Err("Checkpoint acima do limite local.".into());
    }
    storage::atomic_write(path, &bytes)
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn restore_checks_all_revisions_before_modifying_any_file() {
        let base = std::env::temp_dir().join(storage::id().unwrap());
        let workspace =
            Workspace::with_checkpoints(&base.join("project"), &base.join("undo")).unwrap();
        let old = workspace.write_raw("a.rs", "old", "absent").unwrap();
        let changes = vec![
            Change {
                path: "a.rs".into(),
                content: "updated".into(),
                expected_sha256: old["sha256"].as_str().unwrap().into(),
            },
            Change {
                path: "b.rs".into(),
                content: "added".into(),
                expected_sha256: "absent".into(),
            },
        ];
        let result = workspace.apply_changes(changes).unwrap();
        let id = result["checkpoint"].as_str().unwrap();
        fs::write(base.join("project/a.rs"), "user edit").unwrap();
        assert!(workspace.restore_checkpoint(id).is_err());
        assert_eq!(workspace.editor_text("b.rs").unwrap().0, "added");
        fs::write(base.join("project/a.rs"), "updated").unwrap();
        assert_eq!(workspace.restore_checkpoint(id).unwrap(), 2);
        assert_eq!(workspace.editor_text("a.rs").unwrap().0, "old");
        assert!(!base.join("project/b.rs").exists());
        fs::remove_dir_all(base).unwrap();
    }
}
