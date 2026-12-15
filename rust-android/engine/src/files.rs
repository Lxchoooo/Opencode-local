use crate::{clipped, digest, relative, Workspace, MAX_FILE, MAX_TEXT};
use serde_json::{json, Value};
use std::path::{Path, PathBuf};

impl Workspace {
    pub fn edit(
        &self,
        path: &str,
        before: &str,
        after: &str,
        expected: &str,
    ) -> Result<Value, String> {
        if before.is_empty() {
            return Err("Informe o trecho original.".into());
        }
        let bytes = self.bytes(relative(path)?)?;
        if digest(&bytes) != expected {
            return Err("Conflito de revisão. Leia o arquivo novamente.".into());
        }
        let text = std::str::from_utf8(&bytes).map_err(|_| "Arquivo não é UTF-8.")?;
        if text.match_indices(before).count() != 1 {
            return Err("O trecho original deve aparecer exatamente uma vez.".into());
        }
        self.write(path, &text.replacen(before, after, 1), expected)
    }

    pub fn search(&self, path: &str, query: &str) -> Result<Value, String> {
        if query.trim().is_empty() || query.len() > 1024 {
            return Err("Use um texto de busca entre 1 e 1024 bytes.".into());
        }
        let start = relative(path)?;
        let mut pending = vec![start.to_path_buf()];
        let mut matches = Vec::new();
        let mut visited = 0;
        let mut scanned_bytes = 0;
        let mut skipped = 0;
        let mut truncated = false;
        'search: while let Some(directory) = pending.pop() {
            for entry in self
                .dir
                .read_dir(&directory)
                .map_err(|error| error.to_string())?
            {
                let entry = entry.map_err(|error| error.to_string())?;
                let kind = entry.file_type().map_err(|error| error.to_string())?;
                let name = entry.file_name();
                let path = directory.join(&name);
                visited += 1;
                if visited > 2000 || scanned_bytes > 16 * MAX_FILE {
                    truncated = true;
                    break 'search;
                }
                if kind.is_dir() && !is_generated(&name.to_string_lossy()) {
                    pending.push(path);
                } else if kind.is_file() {
                    let Ok(bytes) = self.bytes(&path) else {
                        skipped += 1;
                        continue;
                    };
                    scanned_bytes += bytes.len();
                    let Ok(text) = std::str::from_utf8(&bytes) else {
                        skipped += 1;
                        continue;
                    };
                    for (line, value) in text.lines().enumerate() {
                        if value.contains(query) {
                            matches
                                .push(json!({"path":path,"line":line+1,"text":clipped(value,280)}));
                            if matches.len() >= 30 {
                                truncated = true;
                                break 'search;
                            }
                        }
                    }
                }
            }
        }
        Ok(
            json!({"matches":matches,"visited":visited,"skipped_files":skipped,"truncated":truncated}),
        )
    }

    pub fn editor_text(&self, path: &str) -> Result<(String, String), String> {
        let bytes = self.bytes(relative(path)?)?;
        if bytes.len() > MAX_TEXT {
            return Err("Use a leitura paginada para arquivos maiores que 16 KiB.".into());
        }
        let revision = digest(&bytes);
        let text = String::from_utf8(bytes).map_err(|_| "Arquivo não é UTF-8.")?;
        Ok((text, revision))
    }

    pub fn import_file(&self, path: &str, bytes: &[u8]) -> Result<(), String> {
        let text =
            std::str::from_utf8(bytes).map_err(|_| "Selecione um arquivo de texto UTF-8.")?;
        self.write(path, text, "absent").map(|_| ())
    }

    pub fn file_paths(&self, directory: &str) -> Result<Vec<(PathBuf, bool)>, String> {
        let listing = self.list(directory)?;
        let mut result = Vec::new();
        for entry in listing["entries"].as_array().into_iter().flatten() {
            if entry["symlink"] == true {
                continue;
            }
            let Some(name) = entry["name"].as_str() else {
                continue;
            };
            result.push((Path::new(directory).join(name), entry["directory"] == true));
        }
        Ok(result)
    }
}

fn is_generated(name: &str) -> bool {
    matches!(
        name,
        ".git" | ".gradle" | "node_modules" | "target" | "build"
    )
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn search_and_edit_preserve_ambiguous_files_and_skip_generated_trees() {
        let path = std::env::temp_dir().join(crate::storage::id().unwrap());
        let workspace = Workspace::open(&path).unwrap();
        workspace.create_directory("target").unwrap();
        workspace
            .write("target/build.rs", "needle", "absent")
            .unwrap();
        let result = workspace
            .write("main.rs", "needle\nneedle\n", "absent")
            .unwrap();
        let revision = result["sha256"].as_str().unwrap();
        assert_eq!(
            workspace.search(".", "needle").unwrap()["matches"]
                .as_array()
                .unwrap()
                .len(),
            2
        );
        assert!(workspace
            .edit("main.rs", "needle", "found", revision)
            .is_err());
        workspace
            .edit("main.rs", "needle\nneedle", "found", revision)
            .unwrap();
        assert_eq!(workspace.editor_text("main.rs").unwrap().0, "found\n");
        std::fs::remove_dir_all(path).unwrap();
    }
}
