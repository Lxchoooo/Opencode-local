use opencode_rust_harness::{
    Event, Phase,
    journal::{CheckpointIdentity, Journal},
};
use std::{
    fs::{self, File},
    io::Read,
    path::{Path, PathBuf},
    process::{Child, Command, Output, Stdio},
    sync::atomic::{AtomicU64, Ordering},
    thread,
    time::{Duration, Instant},
};

const WORKER_PATH: &str = "OCL_RECOVERY_TEST_WORKER_PATH";
const WORKER_BOUND: &str = "OCL_RECOVERY_TEST_WORKER_BOUND";
const WORKSPACE_HEX: &str = "11111111111111111111111111111111";
const TASK_HEX: &str = "22222222222222222222222222222222";
static NEXT_DIR: AtomicU64 = AtomicU64::new(0);

struct TempDir(PathBuf);
impl TempDir {
    fn new() -> Self {
        loop {
            let id = NEXT_DIR.fetch_add(1, Ordering::Relaxed);
            let path = std::env::temp_dir().join(format!(
                "opencode-rust-recovery-{}-{id}",
                std::process::id()
            ));
            match fs::create_dir(&path) {
                Ok(()) => return Self(path),
                Err(e) if e.kind() == std::io::ErrorKind::AlreadyExists => continue,
                Err(e) => panic!("temporary directory: {e}"),
            }
        }
    }
    fn log(&self) -> PathBuf {
        self.0.join("checkpoint")
    }
}
impl Drop for TempDir {
    fn drop(&mut self) {
        let _ = fs::remove_dir_all(&self.0);
    }
}
fn run(path: &Path, args: &[&str]) -> Output {
    Command::new(env!("CARGO_BIN_EXE_opencode-rust-harness"))
        .arg("checkpoint")
        .arg(path)
        .args(args)
        .output()
        .expect("run checkpoint binary")
}
fn ok(path: &Path, args: &[&str]) -> String {
    let output = run(path, args);
    assert!(
        output.status.success(),
        "{args:?}: {}",
        String::from_utf8_lossy(&output.stderr)
    );
    String::from_utf8(output.stdout).expect("UTF-8 status")
}
struct Worker(Child);
impl Drop for Worker {
    fn drop(&mut self) {
        let _ = self.0.kill();
        let _ = self.0.wait();
    }
}

// Only run in the synthetic child process (explicit --ignored).
#[test]
#[ignore = "launched as a subprocess by abrupt_process_death_needs_review"]
fn record_intent_then_wait() {
    let Some(path) = std::env::var_os(WORKER_PATH) else {
        return;
    };
    let path = PathBuf::from(path);
    let mut journal = if std::env::var_os(WORKER_BOUND).is_some_and(|value| value == "1") {
        Journal::resume_bound(
            &path,
            CheckpointIdentity {
                workspace: [0x11; 16],
                task: [0x22; 16],
            },
        )
        .unwrap()
    } else {
        Journal::open(&path).unwrap()
    };
    journal.append(Event::Start { id: 1 }).unwrap();
    fs::write(path.with_extension("ready"), b"persisted").unwrap();
    loop {
        thread::sleep(Duration::from_secs(1));
        std::hint::black_box(&journal);
    }
}

fn spawn_writer(path: &Path, bound: bool) -> Worker {
    let mut worker = Worker(
        Command::new(std::env::current_exe().unwrap())
            .args([
                "--exact",
                "record_intent_then_wait",
                "--ignored",
                "--nocapture",
            ])
            .env(WORKER_PATH, path)
            .env(WORKER_BOUND, if bound { "1" } else { "0" })
            .stdin(Stdio::null())
            .stdout(Stdio::null())
            .stderr(Stdio::null())
            .spawn()
            .expect("spawn synthetic writer"),
    );
    let deadline = Instant::now() + Duration::from_secs(20);
    while !path.with_extension("ready").exists() {
        assert!(
            worker.0.try_wait().unwrap().is_none(),
            "writer exited before durable intent"
        );
        assert!(
            Instant::now() < deadline,
            "writer did not persist intent in time"
        );
        thread::sleep(Duration::from_millis(10));
    }
    worker
}

#[test]
fn abrupt_process_death_needs_review() {
    let temp = TempDir::new();
    let path = temp.log();
    let mut worker = spawn_writer(&path, false);
    assert!(
        !run(&path, &["status"]).status.success(),
        "live writer holds the lock"
    );
    worker.0.kill().expect("stop writer before confirmation");
    assert!(!worker.0.wait().unwrap().success());
    let inflight = fs::read(&path).unwrap();
    assert!(ok(&path, &["status"]).contains("phase=NeedsReview { id: 1 }"));
    assert_eq!(
        fs::read(&path).unwrap(),
        inflight,
        "status must not modify evidence"
    );
    assert!(ok(&path, &["recover"]).contains("phase=NeedsReview { id: 1 }"));
    let recovered = fs::read(&path).unwrap();
    assert!(ok(&path, &["recover"]).contains("last_operation=1"));
    for args in [
        &["start", "2"][..],
        &["complete"][..],
        &["cancel"][..],
        &["confirm-applied", "2"][..],
    ] {
        assert!(
            !run(&path, args).status.success(),
            "{args:?} should be blocked"
        );
    }
    assert_eq!(
        fs::read(&path).unwrap(),
        recovered,
        "rejected and duplicate events must not change journal"
    );
    assert!(ok(&path, &["confirm-applied", "1"]).contains("phase=Ready"));
    assert!(
        !run(&path, &["start", "1"]).status.success(),
        "old operation ID cannot be reused"
    );
    assert!(ok(&path, &["start", "2"]).contains("phase=InFlight { id: 2 }"));
    assert!(ok(&path, &["confirm-not-applied", "2"]).contains("phase=Ready"));
    assert!(ok(&path, &["complete"]).contains("phase=Completed"));
    assert!(
        !run(&path, &["start", "3"]).status.success(),
        "terminal state cannot start"
    );
}

#[cfg(unix)]
#[test]
fn checkpoint_replaces_instead_of_editing_inode() {
    let temp = TempDir::new();
    let path = temp.log();
    let mut journal = Journal::open(&path).unwrap();
    journal.append(Event::Start { id: 1 }).unwrap();
    let old_bytes = fs::read(&path).unwrap();
    let mut old_handle = File::open(&path).unwrap();
    journal.append(Event::ConfirmApplied { id: 1 }).unwrap();
    assert_ne!(fs::read(&path).unwrap(), old_bytes);
    let mut pinned = Vec::new();
    old_handle.read_to_end(&mut pinned).unwrap();
    assert_eq!(pinned, old_bytes);
    drop(journal);
    assert_eq!(Journal::open(&path).unwrap().state().phase(), Phase::Ready);
}

#[test]
fn damaged_snapshot_fails_closed_and_is_not_replaced() {
    let temp = TempDir::new();
    let path = temp.log();
    ok(&path, &["start", "1"]);
    let mut damaged = fs::read(&path).unwrap();
    *damaged.last_mut().unwrap() ^= 0x80;
    fs::write(&path, &damaged).unwrap();
    assert!(Journal::open(&path).is_err());
    assert!(!run(&path, &["start", "1"]).status.success());
    assert_eq!(fs::read(&path).unwrap(), damaged);
}

#[test]
fn separate_checkpoints_do_not_share_pending_state() {
    let temp = TempDir::new();
    let first = temp.log();
    let second = temp.0.join("other-checkpoint");
    ok(&first, &["start", "1"]);
    assert!(ok(&second, &["status"]).contains("phase=Ready"));
    assert!(!run(&second, &["confirm-applied", "1"]).status.success());
    assert!(ok(&first, &["recover"]).contains("phase=NeedsReview { id: 1 }"));
}

#[test]
fn bound_protocol_initializes_once_and_refuses_cross_scope_resume() {
    let temp = TempDir::new();
    let path = temp.log();
    let workspace = "12345678123456781234567812345678";
    let task = "abcdabcdabcdabcdabcdabcdabcdabcd";
    let other = "1234abcd1234abcd1234abcd1234abcd";
    let bound = |workspace: &str, task: &str, args: &[&str]| {
        Command::new(env!("CARGO_BIN_EXE_opencode-rust-harness"))
            .arg("checkpoint-bound")
            .arg(&path)
            .args([workspace, task])
            .args(args)
            .output()
            .unwrap()
    };
    assert!(!bound(workspace, task, &["status"]).status.success());
    assert!(!path.exists());
    assert!(bound(workspace, task, &["init"]).status.success());
    assert!(bound(workspace, task, &["start", "1"]).status.success());
    let pending = fs::read(&path).unwrap();

    for output in [
        bound(workspace, task, &["init"]),
        bound(workspace, other, &["status"]),
        bound(other, task, &["status"]),
        bound(workspace, task, &["start", "2"]),
        bound("invalid", task, &["status"]),
        run(&path, &["status"]),
    ] {
        assert!(!output.status.success());
    }
    let status = bound(workspace, task, &["status"]);
    assert!(status.status.success());
    assert_eq!(
        String::from_utf8(status.stdout).unwrap(),
        "phase=NeedsReview { id: 1 }\nlast_operation=1\n"
    );
    assert_eq!(fs::read(&path).unwrap(), pending);
}

#[test]
fn bound_worker_interruption_requires_explicit_recovery_without_replay() {
    let temp = TempDir::new();
    let path = temp.log();
    let bound = |task: &str, args: &[&str]| {
        Command::new(env!("CARGO_BIN_EXE_opencode-rust-harness"))
            .arg("checkpoint-bound")
            .arg(&path)
            .args([WORKSPACE_HEX, task])
            .args(args)
            .output()
            .unwrap()
    };
    assert!(bound(TASK_HEX, &["init"]).status.success());
    let mut worker = spawn_writer(&path, true);
    assert!(!bound(TASK_HEX, &["status"]).status.success());
    worker.0.kill().unwrap();
    assert!(!worker.0.wait().unwrap().success());
    let before = fs::read(&path).unwrap();
    assert!(bound(TASK_HEX, &["status"]).status.success());
    assert!(!bound(WORKSPACE_HEX, &["recover"]).status.success());
    assert!(!bound(TASK_HEX, &["start", "2"]).status.success());
    assert_eq!(fs::read(&path).unwrap(), before);
    assert!(bound(TASK_HEX, &["recover"]).status.success());
    let recovered = fs::read(&path).unwrap();
    assert_eq!(recovered.len(), before.len() + 9);
    assert!(bound(TASK_HEX, &["recover"]).status.success());
    assert!(!bound(TASK_HEX, &["start", "2"]).status.success());
    assert_eq!(fs::read(&path).unwrap(), recovered);
    assert!(bound(TASK_HEX, &["confirm-applied", "1"]).status.success());
    assert!(bound(TASK_HEX, &["start", "2"]).status.success());
}
