use opencode_rust_harness::retry::{AttemptKey, Decision, Effort, FailureKind, RetryGuard};

const PARITY_TRACE: &str = include_str!("fixtures/harness-retry-parity.tsv");

fn operation(session: u8, index: u16) -> AttemptKey {
    let mut operation = [0; 32];
    operation[..2].copy_from_slice(&index.to_be_bytes());
    AttemptKey {
        session: [session; 32],
        operation,
    }
}

fn kind(label: &str) -> FailureKind {
    match label {
        "tool" => FailureKind::Tool,
        "shell" => FailureKind::Shell,
        "integration" => FailureKind::Integration,
        _ => panic!("invalid failure kind {label}"),
    }
}

#[test]
fn matches_engine_contract_trace() {
    let mut guard = RetryGuard::default();
    for (index, line) in PARITY_TRACE.lines().enumerate() {
        if line.starts_with('#') || line.is_empty() {
            continue;
        }
        let fields: Vec<_> = line.split('\t').collect();
        let [action, now, session, name, effort, argument] = fields.as_slice() else {
            panic!("bad fixture line {}", index + 1);
        };
        let now = now.parse().unwrap();
        let session = match *session {
            "a" => b'a',
            "b" => b'b',
            _ => panic!("invalid session"),
        };
        let key = operation(
            session,
            match *name {
                "shell0" | "shell1" => 0,
                "shell_other" => 1,
                "query" => 2,
                _ => panic!("invalid operation"),
            },
        );
        let effort = match *effort {
            "light" => Effort::Light,
            "standard" => Effort::Standard,
            "thorough" => Effort::Thorough,
            _ => panic!("invalid effort"),
        };
        let admission = guard.admit(key, effort, now);
        match *action {
            "check" => {
                let parts: Vec<_> = argument.split(',').collect();
                let [label, count, delay, blocked] = parts.as_slice() else {
                    panic!("bad fixture decision");
                };
                let expected = Decision {
                    blocked: blocked.parse().unwrap(),
                    kind: (*label != "-").then(|| kind(label)),
                    count: count.parse().unwrap(),
                    retry_after_ms: delay.parse().unwrap(),
                };
                assert_eq!(admission.decision(), expected, "line {}: {line}", index + 1);
            }
            "fail" => guard.record_failure(admission, kind(argument), now),
            "pass" => guard.record_success(admission),
            "progress" => guard.record_progress(key.session),
            _ => panic!("invalid action"),
        }
    }
}

#[test]
fn refresh_protects_a_recent_key_from_bounded_eviction() {
    let mut guard = RetryGuard::default();
    for index in 0..512 {
        let admission = guard.admit(operation(1, index), Effort::Standard, 0);
        guard.record_failure(admission, FailureKind::Tool, 0);
    }
    let renewed = guard.admit(operation(1, 0), Effort::Standard, 10);
    guard.record_failure(renewed, FailureKind::Tool, 10);
    let newest = guard.admit(operation(1, 512), Effort::Standard, 11);
    guard.record_failure(newest, FailureKind::Shell, 11);
    let count = |index, time| {
        guard
            .admit(operation(1, index), Effort::Standard, time)
            .decision()
            .count
    };
    assert_eq!(count(0, 11), 2);
    assert_eq!(count(1, 11), 0);
    assert_eq!(count(2, 11), 1);
    assert_eq!(count(512, 11), 1);
    assert_eq!(count(2, 60_000), 0);
    assert_eq!(count(0, 60_000), 2);
}

#[test]
fn delayed_concurrent_observations_saturate_without_a_spurious_retry() {
    let mut guard = RetryGuard::default();
    let key = operation(1, 1);
    let admissions: Vec<_> = (0..300)
        .map(|_| guard.admit(key, Effort::Light, 10))
        .collect();
    assert!(admissions.iter().all(|a| !a.decision().blocked));
    for admission in admissions {
        guard.record_failure(admission, FailureKind::Shell, 20);
    }
    let blocked = guard.admit(key, Effort::Light, 50);
    assert_eq!(
        blocked.decision(),
        Decision {
            blocked: true,
            kind: Some(FailureKind::Shell),
            count: u8::MAX,
            retry_after_ms: 59_970,
        },
    );
    guard.record_failure(blocked, FailureKind::Integration, 61_000);
    assert_eq!(
        guard.admit(key, Effort::Light, 61_000).decision(),
        Decision::default()
    );
}

#[test]
fn invalid_timestamp_arithmetic_does_not_create_a_block() {
    let mut guard = RetryGuard::default();
    let key = operation(1, 1);
    let admitted = guard.admit(key, Effort::Standard, i64::MAX);
    guard.record_failure(admitted, FailureKind::Tool, i64::MAX);
    assert_eq!(
        guard.admit(key, Effort::Standard, i64::MAX).decision(),
        Decision::default()
    );
    let admitted = guard.admit(key, Effort::Standard, 0);
    guard.record_failure(admitted, FailureKind::Tool, 0);
    assert_eq!(
        guard.admit(key, Effort::Standard, i64::MIN).decision(),
        Decision::default()
    );
}
