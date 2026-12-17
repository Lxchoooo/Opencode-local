//! Durable bookkeeping for observing an already-created operation. No provider or model is called here.

use crate::journal::{
    JournalError, WriterLock, checksum, lock_private_path, regular_or_missing, replace_durably,
};
use std::{
    fmt,
    fs::File,
    io::{self, Read},
    path::{Path, PathBuf},
};

const MAGIC: &[u8; 8] = b"OCLWAIT1";
const BODY_BYTES: usize = 8 + 16 + 16 + 32 + 16 + 8 + 8 + 1 + 1 + 32;
const FILE_BYTES: usize = BODY_BYTES + 8;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct WaitKey {
    pub session: [u8; 16],
    pub job: [u8; 16],
    /// Opaque binding to the pre-existing provider operation; resolved by the caller.
    pub target: [u8; 32],
    pub receipt: [u8; 16],
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Permission {
    Allow,
    Ask,
    Deny,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
#[repr(u8)]
pub enum Conclusion {
    Success = 1,
    Failure = 2,
    Cancelled = 3,
    TimedOut = 4,
    ActionRequired = 5,
    Skipped = 6,
    Neutral = 7,
    Stale = 8,
    StartupFailure = 9,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Outcome {
    Remote {
        conclusion: Conclusion,
        evidence_digest: [u8; 32],
    },
    ObservationStopped,
    PermissionRevoked,
    DeadlineReached,
}

impl Outcome {
    const fn wakes_session(self) -> bool {
        !matches!(self, Self::ObservationStopped)
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Attachment {
    key: WaitKey,
    generation: u64,
    deadline: u64,
}

impl Attachment {
    pub const fn key(self) -> WaitKey {
        self.key
    }

    pub const fn deadline(self) -> u64 {
        self.deadline
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Attach {
    NeedsApproval,
    Observe(Attachment),
    NoticeReady,
    Closed,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Notice {
    pub key: WaitKey,
    pub outcome: Outcome,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct Wake {
    pub session: [u8; 16],
    pub receipt: [u8; 16],
}

#[derive(Debug)]
pub enum WaitError {
    Storage(JournalError),
    AlreadyAttached,
    StaleAttachment,
    ReceiptMismatch,
    GenerationExhausted,
}

impl From<JournalError> for WaitError {
    fn from(error: JournalError) -> Self {
        Self::Storage(error)
    }
}

impl From<io::Error> for WaitError {
    fn from(error: io::Error) -> Self {
        JournalError::from(error).into()
    }
}

impl fmt::Display for WaitError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::Storage(error) => write!(f, "{error}"),
            Self::AlreadyAttached => f.write_str("observation already attached"),
            Self::StaleAttachment => f.write_str("observation attachment or target is not current"),
            Self::ReceiptMismatch => f.write_str("no matching pending receipt"),
            Self::GenerationExhausted => f.write_str("no observation generations remain"),
        }
    }
}

impl std::error::Error for WaitError {}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
enum Phase {
    Waiting,
    Notice(Outcome),
    Wake(Outcome),
    Done(Outcome),
}

/// The caller must use an app-private directory and a durable, deduplicating inbox.
#[derive(Debug)]
pub struct WaitJournal {
    path: PathBuf,
    _lock: WriterLock,
    key: WaitKey,
    deadline: u64,
    generation: u64,
    phase: Phase,
    active: bool,
    reopen_required: bool,
}

impl WaitJournal {
    pub fn create(path: impl AsRef<Path>, key: WaitKey, deadline: u64) -> Result<Self, WaitError> {
        let (path, lock) = lock_private_path(path.as_ref())?;
        if regular_or_missing(&path)? {
            return Err(io::Error::from(io::ErrorKind::AlreadyExists).into());
        }
        let mut state = Self::opened(path, lock, key, deadline, 0, Phase::Waiting);
        state.commit(Phase::Waiting, 0)?;
        Ok(state)
    }

    pub fn open(path: impl AsRef<Path>, key: WaitKey) -> Result<Self, WaitError> {
        let (path, lock) = lock_private_path(path.as_ref())?;
        if !regular_or_missing(&path)? {
            return Err(io::Error::from(io::ErrorKind::NotFound).into());
        }
        let mut bytes = Vec::new();
        File::open(&path)?
            .take((FILE_BYTES + 1) as u64)
            .read_to_end(&mut bytes)?;
        let (deadline, generation, phase) = decode(&bytes, key)?;
        Ok(Self::opened(path, lock, key, deadline, generation, phase))
    }

    fn opened(
        path: PathBuf,
        lock: WriterLock,
        key: WaitKey,
        deadline: u64,
        generation: u64,
        phase: Phase,
    ) -> Self {
        Self {
            path,
            _lock: lock,
            key,
            deadline,
            generation,
            phase,
            active: false,
            reopen_required: false,
        }
    }

    /// No permission decision is carried across process restart.
    pub fn attach(&mut self, now: u64, permission: Permission) -> Result<Attach, WaitError> {
        self.ready()?;
        match self.phase {
            Phase::Waiting => {}
            Phase::Notice(_) => return Ok(Attach::NoticeReady),
            _ => return Ok(Attach::Closed),
        }
        if self.active {
            return Err(WaitError::AlreadyAttached);
        }
        if now >= self.deadline {
            self.end(Outcome::DeadlineReached)?;
            return Ok(Attach::NoticeReady);
        }
        match permission {
            Permission::Ask => Ok(Attach::NeedsApproval),
            Permission::Deny => {
                self.end(Outcome::PermissionRevoked)?;
                Ok(Attach::NoticeReady)
            }
            Permission::Allow => {
                let next = self
                    .generation
                    .checked_add(1)
                    .ok_or(WaitError::GenerationExhausted)?;
                self.commit(Phase::Waiting, next)?;
                self.active = true;
                Ok(Attach::Observe(self.attachment()))
            }
        }
    }

    /// Forget a failed read-only attachment; the caller must reauthorize before another.
    pub fn detach(&mut self, attachment: Attachment) -> Result<(), WaitError> {
        self.require_current(attachment)?;
        self.active = false;
        Ok(())
    }

    pub fn observe_terminal(
        &mut self,
        attachment: Attachment,
        observed_target: [u8; 32],
        now: u64,
        conclusion: Conclusion,
        evidence_digest: [u8; 32],
    ) -> Result<(), WaitError> {
        self.require_current(attachment)?;
        if observed_target != self.key.target {
            return Err(WaitError::StaleAttachment);
        }
        self.end(if now >= self.deadline {
            Outcome::DeadlineReached
        } else {
            Outcome::Remote {
                conclusion,
                evidence_digest,
            }
        })
    }

    /// Return only the local read attachment to interrupt. No remote job is cancelled.
    pub fn stop_observing(&mut self) -> Result<Option<Attachment>, WaitError> {
        self.stop(Outcome::ObservationStopped)
    }

    /// Enforce the original deadline without changing or inferring the remote result.
    pub fn expire(&mut self, now: u64) -> Result<Option<Attachment>, WaitError> {
        self.ready()?;
        if now < self.deadline {
            return Ok(None);
        }
        self.stop(Outcome::DeadlineReached)
    }

    fn stop(&mut self, outcome: Outcome) -> Result<Option<Attachment>, WaitError> {
        self.ready()?;
        if self.phase != Phase::Waiting {
            return Ok(None);
        }
        let previous = self.active.then(|| self.attachment());
        self.end(outcome)?;
        Ok(previous)
    }

    pub fn pending_notice(&self) -> Result<Option<Notice>, WaitError> {
        self.ready()?;
        Ok(match self.phase {
            Phase::Notice(outcome) => Some(Notice {
                key: self.key,
                outcome,
            }),
            _ => None,
        })
    }

    /// Call only after the inbox has durably accepted this exact notice, keyed by receipt.
    pub fn acknowledge_notice(&mut self, accepted: Notice) -> Result<(), WaitError> {
        if self.pending_notice()? != Some(accepted) {
            return Err(WaitError::ReceiptMismatch);
        }
        let next = if accepted.outcome.wakes_session() {
            Phase::Wake(accepted.outcome)
        } else {
            Phase::Done(accepted.outcome)
        };
        self.commit(next, self.generation)
    }

    pub fn pending_wake(&self) -> Result<Option<Wake>, WaitError> {
        self.ready()?;
        Ok(matches!(self.phase, Phase::Wake(_)).then_some(Wake {
            session: self.key.session,
            receipt: self.key.receipt,
        }))
    }

    /// Call only after the session scheduler has durably admitted this exact wake.
    pub fn acknowledge_wake(&mut self, admitted: Wake) -> Result<(), WaitError> {
        if self.pending_wake()? != Some(admitted) {
            return Err(WaitError::ReceiptMismatch);
        }
        let Phase::Wake(outcome) = self.phase else {
            return Err(WaitError::ReceiptMismatch);
        };
        self.commit(Phase::Done(outcome), self.generation)
    }

    fn end(&mut self, outcome: Outcome) -> Result<(), WaitError> {
        self.commit(Phase::Notice(outcome), self.generation)?;
        self.active = false;
        Ok(())
    }

    fn ready(&self) -> Result<(), WaitError> {
        if self.reopen_required {
            return Err(JournalError::ReopenRequired.into());
        }
        Ok(())
    }

    fn attachment(&self) -> Attachment {
        Attachment {
            key: self.key,
            generation: self.generation,
            deadline: self.deadline,
        }
    }

    fn require_current(&self, attachment: Attachment) -> Result<(), WaitError> {
        self.ready()?;
        if !self.active || self.attachment() != attachment || self.phase != Phase::Waiting {
            return Err(WaitError::StaleAttachment);
        }
        Ok(())
    }

    fn commit(&mut self, phase: Phase, generation: u64) -> Result<(), WaitError> {
        self.ready()?;
        let bytes = encode(self.key, self.deadline, generation, phase);
        if let Err(error) = replace_durably(&self.path, &bytes) {
            self.reopen_required = matches!(error, JournalError::CommitUncertain(_));
            return Err(error.into());
        }
        self.phase = phase;
        self.generation = generation;
        Ok(())
    }
}

fn encode(key: WaitKey, deadline: u64, generation: u64, phase: Phase) -> Vec<u8> {
    let (phase, outcome) = match phase {
        Phase::Waiting => (0, None),
        Phase::Notice(value) => (1, Some(value)),
        Phase::Wake(value) => (2, Some(value)),
        Phase::Done(value) => (3, Some(value)),
    };
    let (outcome, evidence) = match outcome {
        None => (0, [0; 32]),
        Some(Outcome::Remote {
            conclusion,
            evidence_digest,
        }) => (conclusion as u8, evidence_digest),
        Some(Outcome::ObservationStopped) => (10, [0; 32]),
        Some(Outcome::PermissionRevoked) => (11, [0; 32]),
        Some(Outcome::DeadlineReached) => (12, [0; 32]),
    };
    let mut bytes = Vec::with_capacity(FILE_BYTES);
    bytes.extend_from_slice(MAGIC);
    for value in [&key.session[..], &key.job, &key.target, &key.receipt] {
        bytes.extend_from_slice(value);
    }
    bytes.extend_from_slice(&deadline.to_le_bytes());
    bytes.extend_from_slice(&generation.to_le_bytes());
    bytes.extend_from_slice(&[phase, outcome]);
    bytes.extend_from_slice(&evidence);
    bytes.extend_from_slice(&checksum(&bytes).to_le_bytes());
    bytes
}

fn take<const N: usize>(bytes: &mut &[u8]) -> Result<[u8; N], JournalError> {
    let (value, remaining) = bytes
        .split_first_chunk::<N>()
        .ok_or(JournalError::InvalidRecord)?;
    *bytes = remaining;
    Ok(*value)
}

fn decode(bytes: &[u8], expected: WaitKey) -> Result<(u64, u64, Phase), JournalError> {
    if bytes.len() != FILE_BYTES {
        return Err(JournalError::InvalidRecord);
    }
    let (mut bytes, mut footer) = bytes.split_at(BODY_BYTES);
    if u64::from_le_bytes(take(&mut footer)?) != checksum(bytes) || take::<8>(&mut bytes)? != *MAGIC
    {
        return Err(JournalError::InvalidRecord);
    }
    let key = WaitKey {
        session: take(&mut bytes)?,
        job: take(&mut bytes)?,
        target: take(&mut bytes)?,
        receipt: take(&mut bytes)?,
    };
    if key != expected {
        return Err(JournalError::IdentityMismatch);
    }
    let deadline = u64::from_le_bytes(take(&mut bytes)?);
    let generation = u64::from_le_bytes(take(&mut bytes)?);
    let [phase, status] = take(&mut bytes)?;
    let evidence_digest = take(&mut bytes)?;
    let outcome = match status {
        0 if phase == 0 && evidence_digest == [0; 32] => {
            return Ok((deadline, generation, Phase::Waiting));
        }
        10 if evidence_digest == [0; 32] => Outcome::ObservationStopped,
        11 if evidence_digest == [0; 32] => Outcome::PermissionRevoked,
        12 if evidence_digest == [0; 32] => Outcome::DeadlineReached,
        code if generation > 0 => Outcome::Remote {
            conclusion: match code {
                1 => Conclusion::Success,
                2 => Conclusion::Failure,
                3 => Conclusion::Cancelled,
                4 => Conclusion::TimedOut,
                5 => Conclusion::ActionRequired,
                6 => Conclusion::Skipped,
                7 => Conclusion::Neutral,
                8 => Conclusion::Stale,
                9 => Conclusion::StartupFailure,
                _ => return Err(JournalError::InvalidRecord),
            },
            evidence_digest,
        },
        _ => return Err(JournalError::InvalidRecord),
    };
    let phase = match phase {
        1 => Phase::Notice(outcome),
        2 if outcome.wakes_session() => Phase::Wake(outcome),
        3 => Phase::Done(outcome),
        _ => return Err(JournalError::InvalidRecord),
    };
    Ok((deadline, generation, phase))
}
