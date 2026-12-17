use opencode_rust_harness::{
    journal::JournalError,
    wait::{Attach, Attachment, Conclusion, Outcome, Permission, WaitError, WaitJournal, WaitKey},
};
use std::{
    env,
    fs::{self, File, OpenOptions},
    io::{self, Write},
    path::{Path, PathBuf},
    process::{Command, Stdio},
    sync::atomic::{AtomicU32, Ordering},
    thread,
    time::{Duration, Instant},
};

const KEY: WaitKey = WaitKey {
    session: [1; 16],
    job: [2; 16],
    target: [3; 32],
    receipt: [4; 16],
};
const REMOTE_PROOF: [u8; 32] = [5; 32];
const LOCAL_DEADLINE: u64 = 100;
static NONCE: AtomicU32 = AtomicU32::new(0);

struct Fixture(PathBuf);

impl Fixture {
    fn new() -> Self {
        let path = env::temp_dir().join(format!(
            "ocl-wait-{}-{}",
            std::process::id(),
            NONCE.fetch_add(1, Ordering::Relaxed),
        ));
        fs::create_dir(&path).unwrap();
        Self(path)
    }

    fn file(&self) -> PathBuf {
        self.0.join("observation")
    }
}

impl Drop for Fixture {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}

fn attach(wait: &mut WaitJournal, time: u64) -> Attachment {
    let Attach::Observe(attachment) = wait.attach(time, Permission::Allow).unwrap() else {
        panic!("expected attachment");
    };
    attachment
}

fn accept_once(directory: &Path, name: &str, payload: &[u8]) -> bool {
    let path = directory.join(name);
    match OpenOptions::new().write(true).create_new(true).open(&path) {
        Ok(mut handle) => {
            handle.write_all(payload).unwrap();
            handle.sync_all().unwrap();
            File::open(directory).unwrap().sync_all().unwrap();
            true
        }
        Err(error) if error.kind() == io::ErrorKind::AlreadyExists => {
            assert_eq!(fs::read(path).unwrap(), payload);
            false
        }
        Err(error) => panic!("failed to accept fixture receipt: {error}"),
    }
}

#[test]
fn reopened_wait_reattaches_once_and_resumes_without_user_prompt() {
    let fixture = Fixture::new();
    let mut initial = WaitJournal::create(fixture.file(), KEY, LOCAL_DEADLINE).unwrap();
    let first = attach(&mut initial, 10);
    assert!(matches!(
        initial.attach(11, Permission::Allow),
        Err(WaitError::AlreadyAttached),
    ));
    assert!(matches!(
        WaitJournal::open(fixture.file(), KEY),
        Err(WaitError::Storage(JournalError::Busy)),
    ));
    assert_eq!(initial.pending_wake().unwrap(), None);
    assert_eq!(initial.pending_notice().unwrap(), None);
    drop(initial);

    let mut resumed = WaitJournal::open(fixture.file(), KEY).unwrap();
    assert_eq!(
        resumed.attach(20, Permission::Ask).unwrap(),
        Attach::NeedsApproval,
    );
    assert_eq!(resumed.pending_wake().unwrap(), None);
    assert_eq!(resumed.pending_notice().unwrap(), None);
    let second = attach(&mut resumed, 21);
    assert_eq!(first.key(), second.key());
    assert_eq!(first.deadline(), second.deadline());
    assert_ne!(first, second);
    for (token, target) in [(first, KEY.target), (second, [9; 32])] {
        assert!(matches!(
            resumed.observe_terminal(token, target, 22, Conclusion::Success, REMOTE_PROOF),
            Err(WaitError::StaleAttachment)
        ));
    }
    assert_eq!(resumed.pending_wake().unwrap(), None);
    resumed
        .observe_terminal(second, KEY.target, 23, Conclusion::Success, REMOTE_PROOF)
        .unwrap();
    assert_eq!(resumed.pending_wake().unwrap(), None);

    let notice = resumed.pending_notice().unwrap().unwrap();
    assert_eq!(
        notice.outcome,
        Outcome::Remote {
            conclusion: Conclusion::Success,
            evidence_digest: REMOTE_PROOF,
        },
    );
    let payload = format!("{notice:?}");
    let notice_id = format!("notice-{:02x?}", notice.key.receipt);
    assert!(accept_once(&fixture.0, &notice_id, payload.as_bytes()));
    drop(resumed);

    let mut resumed = WaitJournal::open(fixture.file(), KEY).unwrap();
    assert_eq!(
        resumed.attach(24, Permission::Allow).unwrap(),
        Attach::NoticeReady
    );
    assert_eq!(resumed.pending_notice().unwrap(), Some(notice));
    assert!(!accept_once(&fixture.0, &notice_id, payload.as_bytes()));
    let mut incorrect = notice;
    incorrect.outcome = Outcome::DeadlineReached;
    assert!(matches!(
        resumed.acknowledge_notice(incorrect),
        Err(WaitError::ReceiptMismatch)
    ));
    resumed.acknowledge_notice(notice).unwrap();
    drop(resumed);

    let crashed_between_commit_and_wake = WaitJournal::open(fixture.file(), KEY).unwrap();
    assert_eq!(
        crashed_between_commit_and_wake.pending_notice().unwrap(),
        None
    );
    let wake = crashed_between_commit_and_wake
        .pending_wake()
        .unwrap()
        .unwrap();
    assert_eq!(wake.session, KEY.session);
    assert_eq!(wake.receipt, KEY.receipt);
    let wake_payload = format!("{wake:?}");
    let wake_id = format!("wake-{:02x?}", wake.receipt);
    assert!(accept_once(&fixture.0, &wake_id, wake_payload.as_bytes()));
    drop(crashed_between_commit_and_wake);

    let mut resumed = WaitJournal::open(fixture.file(), KEY).unwrap();
    assert_eq!(resumed.pending_wake().unwrap(), Some(wake));
    assert!(!accept_once(&fixture.0, &wake_id, wake_payload.as_bytes()));
    resumed.acknowledge_wake(wake).unwrap();
    drop(resumed);

    let mut finished = WaitJournal::open(fixture.file(), KEY).unwrap();
    assert_eq!(finished.pending_notice().unwrap(), None);
    assert_eq!(finished.pending_wake().unwrap(), None);
    assert_eq!(
        finished.attach(25, Permission::Allow).unwrap(),
        Attach::Closed
    );
}

#[test]
fn local_stop_is_not_remote_cancellation_or_a_model_wake() {
    let fixture = Fixture::new();
    let mut active = WaitJournal::create(fixture.file(), KEY, LOCAL_DEADLINE).unwrap();
    let reader = attach(&mut active, 10);
    assert_eq!(active.stop_observing().unwrap(), Some(reader));
    assert!(matches!(
        active.observe_terminal(reader, KEY.target, 11, Conclusion::Success, REMOTE_PROOF),
        Err(WaitError::StaleAttachment)
    ));
    drop(active);
    let mut closed = WaitJournal::open(fixture.file(), KEY).unwrap();
    let notice = closed.pending_notice().unwrap().unwrap();
    assert_eq!(notice.outcome, Outcome::ObservationStopped);
    closed.acknowledge_notice(notice).unwrap();
    assert_eq!(closed.pending_wake().unwrap(), None);
    assert_eq!(
        closed.attach(12, Permission::Allow).unwrap(),
        Attach::Closed
    );
}

#[test]
fn denied_resume_and_deadline_publish_only_local_outcomes() {
    for (permission, time, expected) in [
        (Permission::Deny, 20, Outcome::PermissionRevoked),
        (Permission::Allow, LOCAL_DEADLINE, Outcome::DeadlineReached),
    ] {
        let fixture = Fixture::new();
        let mut wait = WaitJournal::create(fixture.file(), KEY, LOCAL_DEADLINE).unwrap();
        attach(&mut wait, 10);
        drop(wait);

        let mut wait = WaitJournal::open(fixture.file(), KEY).unwrap();
        assert_eq!(wait.attach(time, permission).unwrap(), Attach::NoticeReady);
        assert_eq!(wait.pending_notice().unwrap().unwrap().outcome, expected);
        assert_eq!(wait.pending_wake().unwrap(), None);
    }
}

#[test]
fn interrupted_or_expired_reader_cannot_overwrite_a_later_outcome() {
    let fixture = Fixture::new();
    let mut wait = WaitJournal::create(fixture.file(), KEY, LOCAL_DEADLINE).unwrap();
    let first = attach(&mut wait, 10);
    wait.detach(first).unwrap();
    let second = attach(&mut wait, 11);
    assert_eq!(wait.expire(99).unwrap(), None);
    assert_eq!(wait.expire(100).unwrap(), Some(second));
    for reader in [first, second] {
        assert!(matches!(
            wait.observe_terminal(reader, KEY.target, 101, Conclusion::Success, REMOTE_PROOF),
            Err(WaitError::StaleAttachment)
        ));
    }
    assert_eq!(
        wait.pending_notice().unwrap().unwrap().outcome,
        Outcome::DeadlineReached,
    );
}

#[test]
fn wrong_target_missing_or_corrupt_snapshot_fails_closed() {
    let fixture = Fixture::new();
    assert!(matches!(
        WaitJournal::open(fixture.file(), KEY),
        Err(WaitError::Storage(JournalError::Io(error))) if error.kind() == io::ErrorKind::NotFound
    ));
    WaitJournal::create(fixture.file(), KEY, LOCAL_DEADLINE).unwrap();
    let original = fs::read(fixture.file()).unwrap();
    assert!(matches!(
        WaitJournal::create(fixture.file(), KEY, LOCAL_DEADLINE),
        Err(WaitError::Storage(JournalError::Io(error))) if error.kind() == io::ErrorKind::AlreadyExists
    ));
    let mut mismatch = KEY;
    mismatch.target = [0; 32];
    assert!(matches!(
        WaitJournal::open(fixture.file(), mismatch),
        Err(WaitError::Storage(JournalError::IdentityMismatch))
    ));
    assert_eq!(fs::read(fixture.file()).unwrap(), original);
    let corrupt = &original[..original.len() - 1];
    fs::write(fixture.file(), corrupt).unwrap();
    assert!(matches!(
        WaitJournal::open(fixture.file(), KEY),
        Err(WaitError::Storage(JournalError::InvalidRecord))
    ));
    assert_eq!(fs::read(fixture.file()).unwrap(), corrupt);
}

#[test]
#[ignore = "launched as a subprocess by sudden_process_exit_releases_local_observer"]
fn child_attaches_and_waits() {
    let path = PathBuf::from(env::var_os("OCL_FIXTURE_WAIT_PATH").expect("fixture path"));
    let mut wait = WaitJournal::open(&path, KEY).unwrap();
    attach(&mut wait, 10);
    fs::write(path.with_extension("ready"), b"attached").unwrap();
    loop {
        thread::park();
    }
}

#[test]
fn sudden_process_exit_releases_local_observer() {
    let fixture = Fixture::new();
    WaitJournal::create(fixture.file(), KEY, LOCAL_DEADLINE).unwrap();
    let mut child = Command::new(env::current_exe().unwrap())
        .args(["--exact", "child_attaches_and_waits", "--ignored"])
        .env("OCL_FIXTURE_WAIT_PATH", fixture.file())
        .stdout(Stdio::null())
        .spawn()
        .unwrap();
    let deadline = Instant::now() + Duration::from_secs(5);
    let mut observed = false;
    while Instant::now() < deadline {
        if fixture.file().with_extension("ready").is_file() {
            observed = true;
            break;
        }
        if child.try_wait().unwrap().is_some() {
            break;
        }
        thread::sleep(Duration::from_millis(10));
    }
    let _ = child.kill();
    child.wait().unwrap();
    assert!(observed, "child never saved its attachment");

    let mut recovered = WaitJournal::open(fixture.file(), KEY).unwrap();
    assert_eq!(recovered.pending_notice().unwrap(), None);
    assert_eq!(recovered.pending_wake().unwrap(), None);
    assert_eq!(
        recovered.attach(20, Permission::Ask).unwrap(),
        Attach::NeedsApproval
    );
    let recovered = attach(&mut recovered, 21);
    assert_eq!(recovered.key(), KEY);
    assert_eq!(recovered.deadline(), LOCAL_DEADLINE);
}
