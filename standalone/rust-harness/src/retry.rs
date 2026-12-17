//! A bounded, in-memory retry decision core. The caller owns fingerprints, I/O and execution.

use std::collections::{HashMap, VecDeque};

const TTL_MS: i64 = 60_000;
const CAPACITY: usize = 512;

#[derive(Clone, Copy, Debug, Eq, Hash, PartialEq)]
pub struct AttemptKey {
    pub session: [u8; 32],
    pub operation: [u8; 32],
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Effort {
    Light,
    Standard,
    Thorough,
}

impl Effort {
    const fn threshold(self) -> u8 {
        match self {
            Self::Light => 4,
            Self::Standard => 3,
            Self::Thorough => 2,
        }
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum FailureKind {
    Tool,
    Shell,
    Integration,
}

#[derive(Clone, Copy, Debug, Default, Eq, PartialEq)]
pub struct Decision {
    pub blocked: bool,
    pub kind: Option<FailureKind>,
    pub count: u8,
    pub retry_after_ms: u32,
}

#[derive(Debug)]
#[must_use]
pub struct Admission {
    key: AttemptKey,
    decision: Decision,
}

impl Admission {
    pub const fn decision(&self) -> Decision {
        self.decision
    }
}

#[derive(Clone, Copy, Debug)]
struct Failure {
    kind: FailureKind,
    count: u8,
    until: i64,
}

impl Failure {
    fn remaining(self, now: i64) -> Option<u32> {
        match self.until.checked_sub(now)? {
            remaining @ 1..=TTL_MS => Some(remaining as u32),
            _ => None,
        }
    }
}

#[derive(Default, Debug)]
pub struct RetryGuard {
    failures: HashMap<AttemptKey, Failure>,
    oldest_first: VecDeque<AttemptKey>,
}

impl RetryGuard {
    pub fn admit(&self, key: AttemptKey, effort: Effort, now: i64) -> Admission {
        let decision =
            self.active(&key, now)
                .map_or_else(Decision::default, |(failure, remaining)| Decision {
                    blocked: failure.count >= effort.threshold(),
                    kind: Some(failure.kind),
                    count: failure.count,
                    retry_after_ms: remaining,
                });

        Admission { key, decision }
    }

    pub fn record_failure(&mut self, admission: Admission, kind: FailureKind, now: i64) {
        if admission.decision.blocked {
            return;
        }
        let Some(until) = now.checked_add(TTL_MS) else {
            return;
        };
        let key = admission.key;
        let count = self
            .active(&key, now)
            .map_or(1, |(failure, _)| failure.count.saturating_add(1));
        self.failures.remove(&key);
        self.failures
            .retain(|_, failure| failure.remaining(now).is_some());
        self.oldest_first
            .retain(|queued| self.failures.contains_key(queued));

        if self.failures.len() == CAPACITY
            && let Some(evicted) = self.oldest_first.pop_front()
        {
            self.failures.remove(&evicted);
        }
        self.failures.insert(key, Failure { kind, count, until });
        self.oldest_first.push_back(key);
    }

    pub fn record_success(&mut self, admission: Admission) {
        if self.failures.remove(&admission.key).is_some() {
            self.oldest_first.retain(|key| *key != admission.key);
        }
    }

    pub fn record_progress(&mut self, session: [u8; 32]) {
        self.failures.retain(|key, _| key.session != session);
        self.oldest_first.retain(|key| key.session != session);
    }

    fn active(&self, key: &AttemptKey, now: i64) -> Option<(Failure, u32)> {
        let failure = *self.failures.get(key)?;
        let remaining = failure.remaining(now)?;
        Some((failure, remaining))
    }
}
