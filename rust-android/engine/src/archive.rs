use crate::{relative, storage, Workspace};
use cap_std::fs::Dir;
use std::{
    fs::{self, OpenOptions},
    io::{self, Read, Write},
    os::unix::fs::PermissionsExt,
    path::{Component, Path, PathBuf},
};
use tar::{Archive, Builder, EntryType, Header};

const MAX_BYTES: u64 = 64 * 1024 * 1024;
const MAX_ENTRIES: usize = 2048;
const MAX_DEPTH: usize = 24;

pub struct ImportedTree {
    pub(crate) root: PathBuf,
    pub(crate) id: String,
    pub stats: ArchiveStats,
    keep: bool,
}

#[derive(Default)]
pub struct ArchiveStats {
    pub files: usize,
    pub bytes: u64,
}

impl ImportedTree {
    pub(crate) fn keep(&mut self) {
        self.keep = true;
    }
}

impl Drop for ImportedTree {
    fn drop(&mut self) {
        if !self.keep {
            let _ = fs::remove_dir_all(&self.root);
        }
    }
}

pub fn import(root: &Path, input: impl Read) -> Result<ImportedTree, String> {
    let id = storage::id()?;
    let directory = root.join("projects").join(&id);
    fs::create_dir(&directory).map_err(io_error)?;
    let mut tree = ImportedTree {
        root: directory,
        id,
        stats: ArchiveStats::default(),
        keep: false,
    };
    tree.stats = unpack(&tree.root, input)?;
    Ok(tree)
}

fn unpack(root: &Path, input: impl Read) -> Result<ArchiveStats, String> {
    let mut archive = Archive::new(input.take(MAX_BYTES + (MAX_ENTRIES as u64 + 2) * 1024));
    let mut stats = ArchiveStats::default();
    let entries = archive.entries().map_err(io_error)?.raw(true);
    for (index, entry) in entries.enumerate() {
        if index >= MAX_ENTRIES {
            return Err("O arquivo excede 2.048 entradas.".into());
        }
        let mut entry = entry.map_err(io_error)?;
        let kind = entry.header().entry_type();
        if !kind.is_dir() && !kind.is_file() {
            return Err("Use um TAR com arquivos comuns e diretórios. Links e extensões de arquivo não são aceitos.".into());
        }
        let entry_path = entry.path().map_err(io_error)?;
        let path = project_path(&entry_path)?;
        if path.as_os_str().is_empty() {
            if kind.is_dir() {
                continue;
            }
            return Err("Entrada TAR sem nome de arquivo.".into());
        }
        let target = root.join(path);
        if kind.is_dir() {
            if entry.size() != 0 {
                return Err("Diretório TAR com conteúdo inesperado.".into());
            }
            fs::create_dir_all(target).map_err(io_error)?;
            continue;
        }

        let size = entry.size();
        add_file(&mut stats, size)?;
        let mode = entry.header().mode().map_err(io_error)?;
        let parent = target.parent().ok_or("Destino sem diretório.")?;
        fs::create_dir_all(parent).map_err(io_error)?;
        let mut output = OpenOptions::new()
            .create_new(true)
            .write(true)
            .open(target)
            .map_err(io_error)?;
        if io::copy(&mut entry, &mut output).map_err(io_error)? != size {
            return Err("Arquivo TAR incompleto.".into());
        }
        output
            .set_permissions(fs::Permissions::from_mode(0o600 | (mode & 0o100)))
            .map_err(io_error)?;
        output.sync_all().map_err(io_error)?;
    }
    if stats.files == 0 {
        return Err("O arquivo não contém arquivos de projeto.".into());
    }
    Ok(stats)
}

impl Workspace {
    pub fn export_archive(&self, output: impl Write) -> Result<ArchiveStats, String> {
        let mut archive = Builder::new(output);
        let mut stats = ArchiveStats::default();
        let mut entries = 0;
        write_directory(
            &self.dir,
            Path::new(""),
            &mut archive,
            &mut stats,
            &mut entries,
        )?;
        archive.finish().map_err(io_error)?;
        Ok(stats)
    }
}

fn write_directory(
    directory: &Dir,
    prefix: &Path,
    archive: &mut Builder<impl Write>,
    stats: &mut ArchiveStats,
    entries: &mut usize,
) -> Result<(), String> {
    for entry in directory.entries().map_err(io_error)? {
        let entry = entry.map_err(io_error)?;
        let name = entry.file_name();
        if name == ".git" {
            continue;
        }
        *entries += 1;
        if *entries > MAX_ENTRIES {
            return Err("O projeto excede 2.048 entradas para exportação.".into());
        }
        let path = project_path(&prefix.join(&name))?;
        let kind = entry.file_type().map_err(io_error)?;
        let mut header = Header::new_ustar();
        header.set_path(&path).map_err(io_error)?;
        header.set_uid(0);
        header.set_gid(0);
        header.set_mtime(0);

        if kind.is_dir() {
            header.set_entry_type(EntryType::Directory);
            header.set_mode(0o700);
            header.set_size(0);
            header.set_cksum();
            archive.append(&header, io::empty()).map_err(io_error)?;
            let child = directory.open_dir(&name).map_err(io_error)?;
            write_directory(&child, &path, archive, stats, entries)?;
        } else if kind.is_file() {
            use cap_std::fs::PermissionsExt;
            let mut file = directory.open(&name).map_err(io_error)?;
            let metadata = file.metadata().map_err(io_error)?;
            if !metadata.is_file() {
                return Err("O tipo do arquivo mudou durante a exportação.".into());
            }
            add_file(stats, metadata.len())?;
            header.set_entry_type(EntryType::Regular);
            header.set_mode(0o600 | (metadata.permissions().mode() & 0o100));
            header.set_size(metadata.len());
            header.set_cksum();
            let mut limited = (&mut file).take(metadata.len());
            archive.append(&header, &mut limited).map_err(io_error)?;
            if limited.limit() != 0 || file.metadata().map_err(io_error)?.len() != metadata.len() {
                return Err("Um arquivo mudou de tamanho durante a exportação.".into());
            }
        } else {
            return Err("A exportação não aceita links simbólicos ou arquivos especiais.".into());
        }
    }
    Ok(())
}

fn add_file(stats: &mut ArchiveStats, size: u64) -> Result<(), String> {
    if size > MAX_BYTES.saturating_sub(stats.bytes) {
        return Err("O projeto excede 64 MiB de conteúdo.".into());
    }
    stats.files += 1;
    stats.bytes += size;
    Ok(())
}

fn project_path(path: &Path) -> Result<PathBuf, String> {
    let text = path.to_str().ok_or("Caminho no arquivo não é UTF-8.")?;
    if text.contains(['\\', ':']) {
        return Err("Caminho inválido no arquivo de projeto.".into());
    }
    let mut clean = PathBuf::new();
    let mut depth = 0;
    for part in path.components() {
        match part {
            Component::CurDir => {}
            Component::Normal(name) if name != ".git" => {
                clean.push(name);
                depth += 1;
            }
            _ => return Err("Caminho fora do projeto ou diretório .git não permitido.".into()),
        }
    }
    if depth > MAX_DEPTH || clean.to_string_lossy().len() > 240 {
        return Err("Caminho acima do limite do arquivo de projeto.".into());
    }
    if !clean.as_os_str().is_empty() {
        relative(clean.to_str().ok_or("Caminho inválido.")?)?;
    }
    Ok(clean)
}

fn io_error(error: io::Error) -> String {
    error.to_string()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::storage::Library;

    #[test]
    fn transfers_nested_binary_files_without_project_metadata() {
        let root = std::env::temp_dir().join(storage::id().unwrap());
        let mut library = Library::open(&root).unwrap();
        let source = library.workspace_path();
        fs::create_dir_all(source.join(".git")).unwrap();
        fs::write(source.join(".git/config"), "git metadata").unwrap();
        fs::create_dir_all(source.join("src/sub")).unwrap();
        fs::write(source.join("src/sub/main.rs"), "fn main() {}").unwrap();
        fs::write(source.join("assets.bin"), [0, 255, 12]).unwrap();
        let workspace = Workspace::open(&source).unwrap();

        let mut tar = Vec::new();
        assert_eq!(workspace.export_archive(&mut tar).unwrap().files, 2);
        let tree = import(&root, tar.as_slice()).unwrap();
        assert_ne!(tree.root, source);
        assert_eq!(
            fs::read(tree.root.join("assets.bin")).unwrap(),
            [0, 255, 12]
        );
        assert!(!tree.root.join(".git").exists());
        library.register_archive("Cópia", tree).unwrap();
        assert_eq!(
            fs::read_to_string(library.workspace_path().join("src/sub/main.rs")).unwrap(),
            "fn main() {}"
        );
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn refuses_traversal_and_does_not_publish_a_partial_import() {
        let root = std::env::temp_dir().join(storage::id().unwrap());
        let library = Library::open(&root).unwrap();
        let mut tar = Vec::new();
        let mut builder = Builder::new(&mut tar);
        let mut header = Header::new_ustar();
        header.set_size(4);
        header.as_mut_bytes()[..9].copy_from_slice(b"../escape");
        header.set_cksum();
        builder.append(&header, &b"test"[..]).unwrap();
        builder.finish().unwrap();
        drop(builder);
        assert!(import(&root, tar.as_slice()).is_err());
        assert!(!root.join("escape").exists());
        assert_eq!(fs::read_dir(root.join("projects")).unwrap().count(), 0);
        assert_eq!(library.projects().len(), 1);
        fs::remove_dir_all(root).unwrap();
    }
}
