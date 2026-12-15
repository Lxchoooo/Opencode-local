use crate::{relative, run_command, storage, Workspace};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use std::{
    collections::{BTreeMap, BTreeSet},
    path::PathBuf,
    sync::atomic::AtomicBool,
};

const MAX_STEPS: usize = 12;
const MAX_PLAN_BYTES: usize = 128 * 1024;

#[derive(Clone, Debug, Deserialize, PartialEq, Serialize)]
pub struct Check {
    pub id: String,
    label: String,
    pub command: String,
    #[serde(default)]
    dependencies: Vec<String>,
    files: Vec<String>,
}

#[derive(Clone, Default, Deserialize, Serialize)]
struct Plan {
    checks: Vec<Check>,
    evidence: BTreeMap<String, Evidence>,
}

#[derive(Clone, Deserialize, Serialize)]
enum Evidence {
    Running,
    Failed(Option<i64>),
    Changed,
    Passed {
        generation: String,
        files: BTreeMap<String, String>,
        dependencies: BTreeMap<String, String>,
    },
}

pub struct Verification<'a> {
    workspace: &'a Workspace,
    path: PathBuf,
}

impl Workspace {
    pub fn verification(&self) -> Result<Verification<'_>, String> {
        let history = self
            .history
            .as_ref()
            .ok_or("Verificações indisponíveis neste projeto.")?;
        Ok(Verification {
            workspace: self,
            path: history.join("verification.plan"),
        })
    }
}

impl Verification<'_> {
    fn load(&self) -> Result<Plan, String> {
        if !self.path.exists() {
            return Ok(Plan::default());
        }
        let plan: Plan = serde_json::from_slice(&storage::bounded(&self.path, MAX_PLAN_BYTES)?)
            .map_err(|error| error.to_string())?;
        validate(&plan.checks)?;
        Ok(plan)
    }

    fn save(&self, plan: &Plan) -> Result<(), String> {
        let bytes = serde_json::to_vec(plan).map_err(|error| error.to_string())?;
        if bytes.len() > MAX_PLAN_BYTES {
            return Err("Plano de verificações acima do limite local.".into());
        }
        storage::atomic_write(&self.path, &bytes)
    }

    pub fn replace(&self, checks: Vec<Check>) -> Result<Value, String> {
        validate(&checks)?;
        let old = self.load()?;
        let mut evidence = old.evidence;
        evidence.retain(|id, _| {
            old.checks
                .iter()
                .find(|check| &check.id == id)
                .is_some_and(|old_check| checks.contains(old_check))
        });
        self.save(&Plan { checks, evidence })?;
        self.status()
    }

    pub fn status(&self) -> Result<Value, String> {
        let plan = self.load()?;
        let mut observed = BTreeMap::new();
        let mut rows = Vec::new();
        for check in &plan.checks {
            let (status, exit) = match plan.evidence.get(&check.id) {
                Some(Evidence::Running) => ("sem resultado", None),
                Some(Evidence::Failed(exit)) => ("falhou", *exit),
                Some(Evidence::Changed) => ("desatualizada", Some(0)),
                Some(Evidence::Passed {
                    files,
                    dependencies,
                    ..
                }) => {
                    let consistent = dependencies == &proofs(&plan, check)
                        && files.iter().all(|(path, expected)| {
                            observed
                                .entry(path.clone())
                                .or_insert_with(|| self.revision(path))
                                .as_ref()
                                .is_ok_and(|revision| revision == expected)
                        });
                    if consistent {
                        ("verificada", Some(0))
                    } else {
                        ("desatualizada", Some(0))
                    }
                }
                None => ("pendente", None),
            };
            rows.push(json!({"id":check.id,"label":check.label,"status":status,"exit_code":exit,"dependencies":check.dependencies,"files":check.files}));
        }
        // The graph is bounded and acyclic. Propagate invalidation before exposing evidence.
        for _ in 0..plan.checks.len() {
            let ready: BTreeSet<String> = rows
                .iter()
                .filter(|row| row["status"] == "verificada")
                .filter_map(|row| row["id"].as_str().map(str::to_owned))
                .collect();
            let mut changed = false;
            for (check, row) in plan.checks.iter().zip(&mut rows) {
                if matches!(
                    row["status"].as_str(),
                    Some("verificada" | "pendente" | "desatualizada")
                ) && check.dependencies.iter().any(|id| !ready.contains(id))
                {
                    row["status"] = json!("bloqueada");
                    changed = true;
                }
            }
            if !changed {
                break;
            }
        }
        let passed = rows
            .iter()
            .filter(|row| row["status"] == "verificada")
            .count();
        Ok(json!({"checks":rows,"verified":passed,"total":rows.len(),"scope":"declared_files"}))
    }

    fn revision(&self, file: &str) -> Result<String, String> {
        self.workspace.revision(relative(file)?)
    }

    fn snapshot(&self, check: &Check) -> Result<BTreeMap<String, String>, String> {
        check
            .files
            .iter()
            .map(|path| self.revision(path).map(|revision| (path.clone(), revision)))
            .collect()
    }

    pub fn check(&self, id: &str) -> Result<Check, String> {
        let plan = self.load()?;
        let check = plan
            .checks
            .into_iter()
            .find(|check| check.id == id)
            .ok_or("Verificação indisponível.")?;
        let state = self.status()?;
        let passes = |id: &str| {
            state["checks"].as_array().is_some_and(|rows| {
                rows.iter()
                    .any(|row| row["id"] == id && row["status"] == "verificada")
            })
        };
        if check
            .dependencies
            .iter()
            .any(|dependency| !passes(dependency))
        {
            return Err("Execute e confira as dependências antes desta verificação.".into());
        }
        Ok(check)
    }

    /// The caller must obtain approval for the exact command from `check`.
    pub(crate) fn execute(&self, approved: &Check, cancel: &AtomicBool) -> Result<Value, String> {
        let check = self.check(&approved.id)?;
        if check != *approved {
            return Err("O plano mudou após a autorização.".into());
        }
        let before = self.snapshot(&check)?;
        let mut plan = self.load()?;
        let dependencies = proofs(&plan, &check);
        let generation = storage::id()?;
        plan.evidence.insert(check.id.clone(), Evidence::Running);
        self.save(&plan)?;
        let result = run_command(self.workspace, &check.command, 120, cancel);
        let evidence = match &result {
            Ok(value) if value["exit_code"] == 0 => {
                if self.snapshot(&check).is_ok_and(|after| before == after) {
                    Evidence::Passed {
                        generation,
                        files: before,
                        dependencies,
                    }
                } else {
                    Evidence::Changed
                }
            }
            Ok(value) => Evidence::Failed(value["exit_code"].as_i64()),
            Err(_) => Evidence::Failed(None),
        };
        plan.evidence.insert(check.id, evidence);
        self.save(&plan)?;
        Ok(json!({"command_result":result?,"verification":self.status()?}))
    }
}

fn proofs(plan: &Plan, check: &Check) -> BTreeMap<String, String> {
    check
        .dependencies
        .iter()
        .filter_map(|id| match plan.evidence.get(id) {
            Some(Evidence::Passed { generation, .. }) => Some((id.clone(), generation.clone())),
            _ => None,
        })
        .collect()
}

fn validate(checks: &[Check]) -> Result<(), String> {
    if checks.len() > MAX_STEPS {
        return Err("O plano aceita até 12 verificações.".into());
    }
    let mut ids = BTreeSet::new();
    let mut paths = BTreeSet::new();
    for check in checks {
        if check.id.is_empty()
            || check.id.len() > 32
            || !check
                .id
                .bytes()
                .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'_' | b'-'))
            || !ids.insert(&check.id)
        {
            return Err("Identificador inválido ou duplicado no plano.".into());
        }
        if check.label.trim().is_empty()
            || check.label.len() > 160
            || check.command.trim().is_empty()
            || check.command.len() > 1024
            || check.dependencies.len() > MAX_STEPS
            || check.files.is_empty()
            || check.files.len() > 8
        {
            return Err("Verificação inválida. Informe um comando e entre um e oito arquivos de referência.".into());
        }
        for file in &check.files {
            if file.len() > 512 {
                return Err("Caminho acima do limite.".into());
            }
            relative(file)?;
            paths.insert(file);
        }
    }
    if paths.len() > 32 {
        return Err("O plano aceita até 32 arquivos de referência.".into());
    }
    let mut resolved = BTreeSet::new();
    for _ in 0..checks.len() {
        for check in checks {
            if check.dependencies.iter().all(|id| resolved.contains(id)) {
                resolved.insert(&check.id);
            }
        }
    }
    if resolved.len() != checks.len() {
        return Err("O plano contém dependência inexistente ou ciclo.".into());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn file_changes_invalidate_passed_checks_and_dependents() {
        let root = std::env::temp_dir().join(storage::id().unwrap());
        let workspace =
            Workspace::with_checkpoints(&root.join("project"), &root.join("state")).unwrap();
        workspace.write("base", "v1\n", "absent").unwrap();
        workspace.write("dependent", "ok\n", "absent").unwrap();
        let verify = workspace.verification().unwrap();
        let checks: Vec<Check> = serde_json::from_value(json!([
            {"id":"base","label":"Base","command":"test -s base","files":["base"]},
            {"id":"next","label":"Next","command":"test -s dependent","dependencies":["base"],"files":["dependent"]}
        ])).unwrap();
        verify.replace(checks).unwrap();
        assert!(verify.check("next").is_err());
        for id in ["base", "next"] {
            verify
                .execute(&verify.check(id).unwrap(), &AtomicBool::new(false))
                .unwrap();
        }
        assert_eq!(verify.status().unwrap()["verified"], 2);
        std::fs::write(root.join("project/base"), "external edit").unwrap();
        let state = verify.status().unwrap();
        assert_eq!(state["verified"], 0);
        assert_eq!(state["checks"][0]["status"], "desatualizada");
        assert_eq!(state["checks"][1]["status"], "bloqueada");
        verify
            .execute(&verify.check("base").unwrap(), &AtomicBool::new(false))
            .unwrap();
        let state = verify.status().unwrap();
        assert_eq!(state["verified"], 1);
        assert_eq!(state["checks"][1]["status"], "desatualizada");
        std::fs::remove_dir_all(root).unwrap();
    }
}
