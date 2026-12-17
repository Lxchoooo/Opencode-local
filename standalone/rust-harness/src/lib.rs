#![forbid(unsafe_code)]
//! Local harness primitives. They never execute a tool or make a network request.

use std::{error::Error, fmt};

pub mod journal;
pub mod retry;
pub mod wait;
pub type OperationId = u64;

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Phase {
    Ready,
    InFlight { id: OperationId },
    NeedsReview { id: OperationId },
    Completed,
    Cancelled,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum Event {
    /// Commit this intent before starting the matching operation externally.
    Start {
        id: OperationId,
    },
    /// An authoritative observation confirms that the operation took effect.
    ConfirmApplied {
        id: OperationId,
    },
    /// Positive evidence confirms no effect occurred; a missing receipt is not sufficient.
    ConfirmNotApplied {
        id: OperationId,
    },
    /// Mark interruption as uncertain, without requesting a retry.
    Recover,
    Complete,
    Cancel,
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum TransitionError {
    InvalidPhase {
        phase: Phase,
        event: Event,
    },
    UnexpectedOperation {
        expected: OperationId,
        received: OperationId,
    },
    OperationIdExhausted,
}

impl fmt::Display for TransitionError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::InvalidPhase { phase, event } => {
                write!(f, "event {event:?} is not allowed in {phase:?}")
            }
            Self::UnexpectedOperation { expected, received } => {
                write!(f, "expected operation {expected}, received {received}")
            }
            Self::OperationIdExhausted => f.write_str("no operation IDs remain"),
        }
    }
}

impl Error for TransitionError {}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub struct State {
    phase: Phase,
    last_operation: OperationId,
}

impl Default for State {
    fn default() -> Self {
        Self::new()
    }
}

impl State {
    pub const fn new() -> Self {
        Self {
            phase: Phase::Ready,
            last_operation: 0,
        }
    }
    pub const fn phase(&self) -> Phase {
        self.phase
    }
    pub const fn last_operation(&self) -> OperationId {
        self.last_operation
    }

    /// Change state atomically: a rejected event does not modify it.
    pub fn apply(&mut self, event: Event) -> Result<(), TransitionError> {
        match (self.phase, event) {
            (Phase::InFlight { id }, Event::Recover) => self.phase = Phase::NeedsReview { id },
            (_, Event::Recover) => {}
            (Phase::Ready, Event::Start { id }) => {
                let expected = self
                    .last_operation
                    .checked_add(1)
                    .ok_or(TransitionError::OperationIdExhausted)?;
                if id != expected {
                    return Err(TransitionError::UnexpectedOperation {
                        expected,
                        received: id,
                    });
                }
                self.last_operation = id;
                self.phase = Phase::InFlight { id };
            }
            (
                Phase::InFlight { id: expected } | Phase::NeedsReview { id: expected },
                Event::ConfirmApplied { id } | Event::ConfirmNotApplied { id },
            ) => {
                if id != expected {
                    return Err(TransitionError::UnexpectedOperation {
                        expected,
                        received: id,
                    });
                }
                self.phase = Phase::Ready;
            }
            (Phase::Ready, Event::Complete) => self.phase = Phase::Completed,
            (Phase::Ready, Event::Cancel) => self.phase = Phase::Cancelled,
            (phase, event) => return Err(TransitionError::InvalidPhase { phase, event }),
        }
        Ok(())
    }

    /// Conservative view of a checkpoint reopened in a different execution.
    #[must_use]
    pub const fn resumed(self) -> Self {
        match self.phase {
            Phase::InFlight { id } => Self {
                phase: Phase::NeedsReview { id },
                ..self
            },
            _ => self,
        }
    }
}
