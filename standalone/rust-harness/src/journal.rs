//! Bounded checkpoint journal for an application-private directory.
//! Opening never runs an operation. Confirmation and recovery are explicit.
use crate::{Event, State, TransitionError};
use std::{
    ffi::OsString,
    fmt,
    fs::{self, File, OpenOptions, TryLockError},
    io::{self, Read, Write},
    path::{Path, PathBuf},
    sync::atomic::{AtomicU64, Ordering},
};

const MAGIC: &[u8; 8] = b"OCLJRNL1";
const BOUND_MAGIC: &[u8; 8] = b"OCLJRNL2";
const ID_BYTES: usize = 16;
const HEADER: usize = MAGIC.len() + 8;
const BOUND_HEADER: usize = HEADER + 2 * ID_BYTES;
const RECORD: usize = 9;
const FOOTER: usize = 8;
pub const MAX_EVENTS: usize = 4096;
const MAX_BYTES: usize = BOUND_HEADER + MAX_EVENTS * RECORD + FOOTER;
static TEMP_COUNTER: AtomicU64 = AtomicU64::new(0);

#[derive(Debug)]
pub enum JournalError {
    Io(io::Error),
    InvalidPath,
    Busy,
    TooLarge,
    InvalidRecord,
    IdentityMismatch,
    InvalidTransition(TransitionError),
    /// Rename succeeded but parent synchronization failed; inspect on reopening.
    CommitUncertain(io::Error),
    ReopenRequired,
}

impl fmt::Display for JournalError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Io(e) => write!(f, "falha de armazenamento do checkpoint: {e}"),
            Self::InvalidPath => {
                f.write_str("o checkpoint precisa ser um arquivo comum em pasta privada")
            }
            Self::Busy => f.write_str("checkpoint já está em uso por outro processo"),
            Self::TooLarge => f.write_str("checkpoint atingiu o limite de eventos"),
            Self::InvalidRecord => f.write_str("formato de checkpoint inválido ou desconhecido"),
            Self::IdentityMismatch => {
                f.write_str("checkpoint pertence a outra tarefa ou workspace")
            }
            Self::InvalidTransition(e) => write!(f, "transição recusada: {e}"),
            Self::CommitUncertain(e) => write!(
                f,
                "gravação incerta, reabra o checkpoint antes de continuar: {e}"
            ),
            Self::ReopenRequired => f.write_str("feche e reabra o checkpoint antes de continuar"),
        }
    }
}
impl std::error::Error for JournalError {}
impl From<io::Error> for JournalError {
    fn from(error: io::Error) -> Self {
        Self::Io(error)
    }
}

/// Stable opaque IDs assigned by the caller; never use a display name or raw path.
#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct CheckpointIdentity {
    pub workspace: [u8; ID_BYTES],
    pub task: [u8; ID_BYTES],
}

#[derive(Debug)]
pub(crate) struct WriterLock(File);

impl Drop for WriterLock {
    fn drop(&mut self) {
        // On Unix a forked child may briefly share this open description
        // before exec closes it. Closing our fd alone need not drop its lock.
        let _ = self.0.unlock();
    }
}

#[derive(Debug)]
pub struct Journal {
    path: PathBuf,
    _writer_lock: WriterLock,
    identity: Option<CheckpointIdentity>,
    events: Vec<Event>,
    state: State,
    reopen_required: bool,
}

impl Journal {
    /// All writers must cooperate and preserve the sidecar lock. Use an existing
    /// app-private directory and a filesystem supporting atomic rename and sync.
    pub fn open(path: impl AsRef<Path>) -> Result<Self, JournalError> {
        Self::open_with_identity(path.as_ref(), None, false)
    }

    /// Open an opt-in identity-bound journal. This never claims or migrates legacy files.
    pub fn open_bound(
        path: impl AsRef<Path>,
        identity: CheckpointIdentity,
    ) -> Result<Self, JournalError> {
        Self::open_with_identity(path.as_ref(), Some(identity), false)
    }

    /// Resume a task that was already bound; a missing journal must not reset it.
    pub fn resume_bound(
        path: impl AsRef<Path>,
        identity: CheckpointIdentity,
    ) -> Result<Self, JournalError> {
        Self::open_with_identity(path.as_ref(), Some(identity), true)
    }

    fn open_with_identity(
        path: &Path,
        identity: Option<CheckpointIdentity>,
        require_existing: bool,
    ) -> Result<Self, JournalError> {
        let (path, lock) = lock_private_path(path)?;
        let events = if regular_or_missing(&path)? {
            let mut bytes = Vec::new();
            File::open(&path)?
                .take((MAX_BYTES + 1) as u64)
                .read_to_end(&mut bytes)?;
            decode(&bytes, identity)?
        } else if require_existing {
            return Err(io::Error::from(io::ErrorKind::NotFound).into());
        } else {
            Vec::new()
        };
        let mut state = State::new();
        for &event in &events {
            state
                .apply(event)
                .map_err(JournalError::InvalidTransition)?;
        }
        Ok(Self {
            path,
            _writer_lock: lock,
            identity,
            events,
            state,
            reopen_required: false,
        })
    }

    /// Persist an empty identity-bound journal. An existing file is never replaced.
    /// The writer lock obtained by open_bound remains held through the commit.
    pub fn initialize_bound(&mut self) -> Result<(), JournalError> {
        if self.reopen_required {
            return Err(JournalError::ReopenRequired);
        }
        let identity = self.identity.ok_or(JournalError::IdentityMismatch)?;
        if regular_or_missing(&self.path)? {
            return Err(io::Error::from(io::ErrorKind::AlreadyExists).into());
        }
        let bytes = encode(std::iter::empty(), 0, Some(identity));
        if let Err(error) = replace_durably(&self.path, &bytes) {
            self.reopen_required = matches!(error, JournalError::CommitUncertain(_));
            return Err(error);
        }
        Ok(())
    }

    pub fn state(&self) -> &State {
        &self.state
    }
    pub fn len(&self) -> usize {
        self.events.len()
    }
    pub fn is_empty(&self) -> bool {
        self.events.is_empty()
    }

    pub fn append(&mut self, event: Event) -> Result<(), JournalError> {
        if self.reopen_required {
            return Err(JournalError::ReopenRequired);
        }
        let mut next = self.state;
        next.apply(event).map_err(JournalError::InvalidTransition)?;
        if event == Event::Recover && next == self.state {
            return Ok(());
        }
        let reserve = if matches!(event, Event::Start { .. }) {
            4
        } else {
            1
        };
        // Starting an operation must leave room for its recovery, confirmation and terminal event.
        if MAX_EVENTS - self.events.len() < reserve {
            return Err(JournalError::TooLarge);
        }
        let bytes = encode(
            self.events.iter().chain(std::iter::once(&event)),
            self.events.len() + 1,
            self.identity,
        );
        if let Err(error) = replace_durably(&self.path, &bytes) {
            self.reopen_required = matches!(error, JournalError::CommitUncertain(_));
            return Err(error);
        }
        self.events.push(event);
        self.state = next;
        Ok(())
    }
}

pub(crate) fn lock_private_path(path: &Path) -> Result<(PathBuf, WriterLock), JournalError> {
    let name = path.file_name().ok_or(JournalError::InvalidPath)?;
    if name.to_str().is_none_or(|name| name.starts_with('.')) {
        return Err(JournalError::InvalidPath);
    }
    let parent = path
        .parent()
        .filter(|p| !p.as_os_str().is_empty())
        .unwrap_or_else(|| Path::new("."));
    let path = parent.canonicalize()?.join(name);
    let lock_path = sidecar(&path, ".lock");
    regular_or_missing(&lock_path)?;
    let lock = private_options()
        .read(true)
        .write(true)
        .create(true)
        .truncate(false)
        .open(lock_path)?;
    match lock.try_lock() {
        Ok(()) => {}
        Err(TryLockError::WouldBlock) => return Err(JournalError::Busy),
        Err(TryLockError::Error(e)) => return Err(e.into()),
    }
    Ok((path, WriterLock(lock)))
}

pub(crate) fn regular_or_missing(path: &Path) -> Result<bool, JournalError> {
    match fs::symlink_metadata(path) {
        Ok(data) if data.file_type().is_file() => Ok(true),
        Ok(_) => Err(JournalError::InvalidPath),
        Err(err) if err.kind() == io::ErrorKind::NotFound => Ok(false),
        Err(err) => Err(err.into()),
    }
}

fn private_options() -> OpenOptions {
    let mut options = OpenOptions::new();
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        options.mode(0o600);
    }
    options
}

fn sidecar(path: &Path, suffix: &str) -> PathBuf {
    let mut name = OsString::from(".");
    name.push(path.file_name().expect("checked checkpoint basename"));
    name.push(suffix);
    path.with_file_name(name)
}

pub(crate) fn replace_durably(path: &Path, bytes: &[u8]) -> Result<(), JournalError> {
    let parent = path.parent().ok_or(JournalError::InvalidPath)?;
    let directory = File::open(parent)?;
    for _ in 0..128 {
        let nonce = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
        let tmp = sidecar(path, &format!(".tmp.{}.{nonce}", std::process::id()));
        let mut handle = match private_options().write(true).create_new(true).open(&tmp) {
            Ok(file) => file,
            Err(err) if err.kind() == io::ErrorKind::AlreadyExists => continue,
            Err(err) => return Err(err.into()),
        };
        if let Err(err) = handle.write_all(bytes).and_then(|()| handle.sync_all()) {
            drop(handle);
            let _ = fs::remove_file(&tmp);
            return Err(err.into());
        }
        drop(handle);
        if let Err(err) = fs::rename(&tmp, path) {
            let _ = fs::remove_file(&tmp);
            return Err(err.into());
        }
        return directory.sync_all().map_err(JournalError::CommitUncertain);
    }
    Err(io::Error::new(
        io::ErrorKind::AlreadyExists,
        "checkpoint temp file unavailable",
    )
    .into())
}

// This detects accidental corruption, not a malicious writer.
pub(crate) fn checksum(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf29ce484222325_u64, |result, &byte| {
        (result ^ u64::from(byte)).wrapping_mul(0x100000001b3)
    })
}

fn encode<'a>(
    events: impl Iterator<Item = &'a Event>,
    count: usize,
    identity: Option<CheckpointIdentity>,
) -> Vec<u8> {
    let (header, magic) = if identity.is_some() {
        (BOUND_HEADER, BOUND_MAGIC)
    } else {
        (HEADER, MAGIC)
    };
    let mut bytes = Vec::with_capacity(header + count * RECORD + FOOTER);
    bytes.extend_from_slice(magic);
    bytes.extend_from_slice(&(count as u64).to_le_bytes());
    if let Some(identity) = identity {
        bytes.extend_from_slice(&identity.workspace);
        bytes.extend_from_slice(&identity.task);
    }
    for event in events {
        let (kind, id) = match *event {
            Event::Start { id } => (1, id),
            Event::ConfirmApplied { id } => (2, id),
            Event::ConfirmNotApplied { id } => (3, id),
            Event::Recover => (4, 0),
            Event::Complete => (5, 0),
            Event::Cancel => (6, 0),
        };
        bytes.push(kind);
        bytes.extend_from_slice(&id.to_le_bytes());
    }
    let sum = checksum(&bytes);
    bytes.extend_from_slice(&sum.to_le_bytes());
    bytes
}

fn decode(bytes: &[u8], identity: Option<CheckpointIdentity>) -> Result<Vec<Event>, JournalError> {
    if bytes.len() > MAX_BYTES {
        return Err(JournalError::TooLarge);
    }
    let header = if bytes.starts_with(MAGIC) {
        HEADER
    } else if bytes.starts_with(BOUND_MAGIC) {
        BOUND_HEADER
    } else {
        return Err(JournalError::InvalidRecord);
    };
    if bytes.len() < header + FOOTER {
        return Err(JournalError::InvalidRecord);
    }
    let count = u64::from_le_bytes(bytes[8..HEADER].try_into().expect("fixed header"));
    if count > MAX_EVENTS as u64 {
        return Err(JournalError::TooLarge);
    }
    let end = bytes.len() - FOOTER;
    if end != header + count as usize * RECORD
        || checksum(&bytes[..end])
            != u64::from_le_bytes(bytes[end..].try_into().expect("fixed footer"))
    {
        return Err(JournalError::InvalidRecord);
    }
    let matches_identity = match identity {
        None => header == HEADER,
        Some(expected) => {
            header == BOUND_HEADER
                && bytes[HEADER..HEADER + ID_BYTES] == expected.workspace
                && bytes[HEADER + ID_BYTES..BOUND_HEADER] == expected.task
        }
    };
    if !matches_identity {
        return Err(JournalError::IdentityMismatch);
    }
    bytes[header..end]
        .chunks_exact(RECORD)
        .map(|record| {
            let id = u64::from_le_bytes(record[1..].try_into().expect("fixed record"));
            match (record[0], id) {
                (1, 1..) => Ok(Event::Start { id }),
                (2, 1..) => Ok(Event::ConfirmApplied { id }),
                (3, 1..) => Ok(Event::ConfirmNotApplied { id }),
                (4, 0) => Ok(Event::Recover),
                (5, 0) => Ok(Event::Complete),
                (6, 0) => Ok(Event::Cancel),
                _ => Err(JournalError::InvalidRecord),
            }
        })
        .collect()
}

#[cfg(all(test, unix))]
mod tests {
    use super::*;

    struct TestDir(PathBuf);
    impl TestDir {
        fn new() -> Self {
            let root = std::env::temp_dir();
            loop {
                let nonce = TEMP_COUNTER.fetch_add(1, Ordering::Relaxed);
                let path = root.join(format!("oc-journal-test-{}-{nonce}", std::process::id()));
                match fs::create_dir(&path) {
                    Ok(()) => return Self(path),
                    Err(e) if e.kind() == io::ErrorKind::AlreadyExists => continue,
                    Err(e) => panic!("could not create test dir: {e}"),
                }
            }
        }
    }
    impl Drop for TestDir {
        fn drop(&mut self) {
            let _ = fs::remove_dir_all(&self.0);
        }
    }

    #[cfg(unix)]
    #[test]
    fn drop_releases_writer_lock_even_with_an_inherited_description() {
        let dir = TestDir::new();
        let path = dir.0.join("task.bin");
        let journal = Journal::open(&path).unwrap();
        let inherited = journal._writer_lock.0.try_clone().unwrap();
        assert!(matches!(Journal::open(&path), Err(JournalError::Busy)));
        drop(journal);
        let next = Journal::open(&path).unwrap();
        drop(inherited);
        assert!(matches!(Journal::open(&path), Err(JournalError::Busy)));
        drop(next);
    }

    #[test]
    fn writer_lock_serializes_handles_and_is_reacquirable_after_drop() {
        let dir = TestDir::new();
        let path = dir.0.join("task.bin");
        let mut first = Journal::open(&path).unwrap();
        assert!(matches!(Journal::open(&path), Err(JournalError::Busy)));
        first.append(Event::Start { id: 1 }).unwrap();
        drop(first);
        let second = Journal::open(&path).unwrap();
        assert_eq!(second.len(), 1);
        assert_eq!(second.state().phase(), crate::Phase::InFlight { id: 1 });
    }

    #[test]
    fn structurally_valid_but_impossible_history_fails_closed() {
        let dir = TestDir::new();
        let path = dir.0.join("task.bin");
        let impossible = [Event::ConfirmApplied { id: 1 }];
        let bytes = encode(impossible.iter(), 1, None);
        fs::write(&path, &bytes).unwrap();
        assert!(matches!(
            Journal::open(&path),
            Err(JournalError::InvalidTransition(_))
        ));
        assert_eq!(fs::read(&path).unwrap(), bytes);
    }

    #[test]
    fn bound_journal_rejects_wrong_identity_and_legacy_open_without_writes() {
        let dir = TestDir::new();
        let path = dir.0.join("bound.bin");
        let identity = CheckpointIdentity {
            workspace: [1; ID_BYTES],
            task: [2; ID_BYTES],
        };
        assert!(matches!(
            Journal::resume_bound(&path, identity),
            Err(JournalError::Io(error)) if error.kind() == io::ErrorKind::NotFound
        ));
        let mut first = Journal::open_bound(&path, identity).unwrap();
        assert!(!path.exists());
        assert!(matches!(
            Journal::open_bound(&path, identity),
            Err(JournalError::Busy)
        ));
        first.append(Event::Start { id: 1 }).unwrap();
        drop(first);
        let bytes = fs::read(&path).unwrap();
        for wrong in [
            CheckpointIdentity {
                workspace: [3; ID_BYTES],
                ..identity
            },
            CheckpointIdentity {
                task: [3; ID_BYTES],
                ..identity
            },
        ] {
            assert!(matches!(
                Journal::open_bound(&path, wrong),
                Err(JournalError::IdentityMismatch)
            ));
        }
        assert!(matches!(
            Journal::open(&path),
            Err(JournalError::IdentityMismatch)
        ));
        assert_eq!(fs::read(&path).unwrap(), bytes);
        let reopened = Journal::resume_bound(&path, identity).unwrap();
        assert_eq!(
            reopened.state().resumed().phase(),
            crate::Phase::NeedsReview { id: 1 }
        );
    }

    #[test]
    fn legacy_file_is_not_claimed_by_a_bound_open() {
        let dir = TestDir::new();
        let path = dir.0.join("legacy.bin");
        Journal::open(&path)
            .unwrap()
            .append(Event::Complete)
            .unwrap();
        let bytes = fs::read(&path).unwrap();
        let identity = CheckpointIdentity {
            workspace: [1; ID_BYTES],
            task: [2; ID_BYTES],
        };
        assert!(matches!(
            Journal::open_bound(&path, identity),
            Err(JournalError::IdentityMismatch)
        ));
        assert_eq!(fs::read(&path).unwrap(), bytes);
        assert_eq!(
            Journal::open(&path).unwrap().state().phase(),
            crate::Phase::Completed
        );
    }

    #[test]
    fn operation_at_capacity_can_still_recover_confirm_and_finish() {
        let dir = TestDir::new();
        let path = dir.0.join("task.bin");
        let count = ((MAX_EVENTS - 4) / 2) as u64;
        let completed: Vec<_> = (1..=count)
            .flat_map(|id| [Event::Start { id }, Event::ConfirmApplied { id }])
            .collect();
        fs::write(&path, encode(completed.iter(), completed.len(), None)).unwrap();
        let mut log = Journal::open(&path).unwrap();
        let id = count + 1;
        log.append(Event::Start { id }).unwrap();
        log.append(Event::Recover).unwrap();
        log.append(Event::Recover).unwrap(); // no-op, consumes no space
        log.append(Event::ConfirmApplied { id }).unwrap();
        assert!(matches!(
            log.append(Event::Start { id: id + 1 }),
            Err(JournalError::TooLarge)
        ));
        log.append(Event::Complete).unwrap();
        assert_eq!(log.len(), MAX_EVENTS);
        assert_eq!(log.state.phase(), crate::Phase::Completed);
    }
}
