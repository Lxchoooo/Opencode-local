#![forbid(unsafe_code)]
use opencode_rust_harness::{
    Event, Phase,
    journal::{CheckpointIdentity, Journal},
};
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
    Initialize,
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
    Ok((
        PathBuf::from(path.as_os_str()),
        parse_action(command, tail)?,
    ))
}

fn parse_action(command: &OsStr, tail: &[OsString]) -> Result<Command, &'static str> {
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
    Ok(event)
}

const BOUND_USAGE: &str = "Uso: opencode-rust-harness checkpoint-bound <CAMINHO> <WORKSPACE_HEX> <TAREFA_HEX> <init|status|start ID|recover|confirm-applied ID|confirm-not-applied ID|complete|cancel>";

fn identity_id(value: &OsStr) -> Result<[u8; 16], &'static str> {
    let value = value.to_str().ok_or(BOUND_USAGE)?.as_bytes();
    if value.len() != 32 || !value.iter().all(u8::is_ascii_hexdigit) {
        return Err(BOUND_USAGE);
    }
    let mut id = [0; 16];
    for (out, pair) in id.iter_mut().zip(value.chunks_exact(2)) {
        let high = (pair[0] as char).to_digit(16).ok_or(BOUND_USAGE)?;
        let low = (pair[1] as char).to_digit(16).ok_or(BOUND_USAGE)?;
        *out = ((high << 4) | low) as u8;
    }
    Ok(id)
}

fn parse_bound(args: &[OsString]) -> Result<(PathBuf, CheckpointIdentity, Command), &'static str> {
    let [verb, path, workspace, task, command, tail @ ..] = args else {
        return Err(BOUND_USAGE);
    };
    if verb.to_str() != Some("checkpoint-bound") || path.is_empty() {
        return Err(BOUND_USAGE);
    }
    let identity = CheckpointIdentity {
        workspace: identity_id(workspace)?,
        task: identity_id(task)?,
    };
    let action = if command == "init" && tail.is_empty() {
        Command::Initialize
    } else {
        parse_action(command, tail).map_err(|_| BOUND_USAGE)?
    };
    Ok((PathBuf::from(path.as_os_str()), identity, action))
}

fn main() -> ExitCode {
    let args: Vec<_> = env::args_os().skip(1).collect();
    let parsed = if args.first().is_some_and(|verb| verb == "checkpoint-bound") {
        parse_bound(&args).map(|(path, id, command)| (path, Some(id), command))
    } else {
        parse(&args).map(|(path, command)| (path, None, command))
    };
    let (path, identity, command) = match parsed {
        Ok(parsed) => parsed,
        Err(error) => {
            eprintln!("{error}");
            return ExitCode::from(2);
        }
    };
    let opened = match (identity, &command) {
        (Some(id), Command::Initialize) => Journal::open_bound(&path, id),
        (Some(id), _) => Journal::resume_bound(&path, id),
        (None, _) => Journal::open(&path),
    };
    let mut journal = match opened {
        Ok(journal) => journal,
        Err(error) => {
            eprintln!("Não foi possível abrir o checkpoint: {error}");
            return ExitCode::FAILURE;
        }
    };
    if command == Command::Initialize
        && let Err(error) = journal.initialize_bound()
    {
        eprintln!("Não foi possível inicializar o checkpoint: {error}");
        return ExitCode::FAILURE;
    }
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
