#![forbid(unsafe_code)]
use opencode_rust_harness::{Event, Phase, journal::Journal};
use std::{
    env,
    ffi::{OsStr, OsString},
    path::PathBuf,
    process::ExitCode,
};

const USAGE: &str = "Uso: opencode-rust-harness checkpoint <CAMINHO> <status|start ID|recover|confirm-applied ID|confirm-not-applied ID|complete|cancel>";

#[derive(Debug, PartialEq, Eq)]
enum Command {
    Status,
    Event(Event),
}

fn operation_id(value: &OsStr) -> Result<u64, &'static str> {
    let value = value.to_str().ok_or("ID de operação inválido")?;
    if value.is_empty() || !value.bytes().all(|byte| byte.is_ascii_digit()) {
        return Err("ID de operação inválido");
    }
    value
        .parse()
        .ok()
        .filter(|id| *id > 0)
        .ok_or("ID de operação inválido")
}

fn parse(args: &[OsString]) -> Result<(PathBuf, Command), &'static str> {
    let [verb, path, command, tail @ ..] = args else {
        return Err(USAGE);
    };
    if verb.to_str() != Some("checkpoint") || path.is_empty() {
        return Err(USAGE);
    }
    let event = match (command.to_str(), tail) {
        (Some("status"), []) => Command::Status,
        (Some("start"), [id]) => Command::Event(Event::Start {
            id: operation_id(id)?,
        }),
        (Some("recover"), []) => Command::Event(Event::Recover),
        (Some("confirm-applied"), [id]) => Command::Event(Event::ConfirmApplied {
            id: operation_id(id)?,
        }),
        (Some("confirm-not-applied"), [id]) => Command::Event(Event::ConfirmNotApplied {
            id: operation_id(id)?,
        }),
        (Some("complete"), []) => Command::Event(Event::Complete),
        (Some("cancel"), []) => Command::Event(Event::Cancel),
        _ => return Err(USAGE),
    };
    Ok((PathBuf::from(path.as_os_str()), event))
}

fn main() -> ExitCode {
    let args: Vec<_> = env::args_os().skip(1).collect();
    let (path, command) = match parse(&args) {
        Ok(parsed) => parsed,
        Err(error) => {
            eprintln!("{error}");
            return ExitCode::from(2);
        }
    };
    let mut journal = match Journal::open(&path) {
        Ok(journal) => journal,
        Err(error) => {
            eprintln!("Não foi possível abrir o checkpoint: {error}");
            return ExitCode::FAILURE;
        }
    };
    if let Command::Event(event) = command {
        if (!matches!(event, Event::Recover)
            || matches!(journal.state().phase(), Phase::InFlight { .. }))
            && let Err(error) = journal.append(event)
        {
            eprintln!("Operação recusada no checkpoint: {error}");
            return ExitCode::FAILURE;
        }
    }
    let state = *journal.state();
    let phase = if command == Command::Status {
        state.resumed().phase()
    } else {
        state.phase()
    };
    println!("phase={phase:?}");
    println!("last_operation={}", state.last_operation());
    ExitCode::SUCCESS
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn parser_accepts_exact_commands_and_positive_ids() {
        let args = ["checkpoint", "local/state", "confirm-not-applied", "7"].map(OsString::from);
        assert_eq!(
            parse(&args),
            Ok((
                PathBuf::from("local/state"),
                Command::Event(Event::ConfirmNotApplied { id: 7 })
            ))
        );
    }

    #[test]
    fn parser_refuses_bad_ids_and_extra_arguments() {
        for id in ["", "-1", "+1", "0", "no", "18446744073709551616"] {
            assert!(
                parse(&["checkpoint", "local/state", "start", id].map(OsString::from)).is_err()
            );
        }
        assert!(
            parse(&["checkpoint", "local/state", "status", "extra"].map(OsString::from)).is_err()
        );
    }
}
