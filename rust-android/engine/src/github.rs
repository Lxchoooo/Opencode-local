use crate::{clipped, provider, Event};
use serde_json::{json, Value};
use std::{
    io::Read,
    sync::atomic::{AtomicBool, Ordering},
    time::{Duration, Instant, SystemTime, UNIX_EPOCH},
};

const BODY_LIMIT: usize = 1024 * 1024;
const JOBS_PER_PAGE: usize = 20;
const JOB_PAGES: usize = 3;

enum Poll {
    Run(Value),
    Retry(Duration),
}

pub(crate) struct Dispatch {
    owner: String,
    repo: String,
    workflow: String,
    revision: String,
    inputs: Value,
}

impl Dispatch {
    pub fn from_args(args: &Value) -> Result<Self, String> {
        let owner = crate::field(args, "owner")?;
        let repo = crate::field(args, "repo")?;
        let workflow = crate::field(args, "workflow")?;
        let revision = crate::field(args, "ref")?;
        WorkflowRun::new(owner, repo, 1)?;
        let workflow_valid = !workflow.is_empty()
            && workflow.len() <= 100
            && workflow
                .bytes()
                .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'_' | b'-' | b'.'))
            && (workflow.ends_with(".yml")
                || workflow.ends_with(".yaml")
                || workflow.parse::<u64>().is_ok_and(|id| id > 0));
        if !workflow_valid
            || revision.is_empty()
            || revision.len() > 256
            || revision.chars().any(char::is_whitespace)
        {
            return Err(
                "Informe o ID ou nome do arquivo YAML do workflow e a referência exata.".into(),
            );
        }
        let inputs = args.get("inputs").cloned().unwrap_or_else(|| json!({}));
        let fields = inputs
            .as_object()
            .ok_or("Os parâmetros do workflow devem ser um objeto JSON.")?;
        if fields.len() > 25
            || inputs.to_string().len() > 8192
            || fields
                .values()
                .any(|value| !(value.is_string() || value.is_boolean() || value.is_number()))
        {
            return Err("Use até 25 parâmetros escalares, com limite total de 8 KiB.".into());
        }
        Ok(Self {
            owner: owner.into(),
            repo: repo.into(),
            workflow: workflow.into(),
            revision: revision.into(),
            inputs,
        })
    }

    pub fn execute(&self, token: &str) -> Result<Value, String> {
        if token.is_empty() {
            return Err(
                "Configure um token GitHub com acesso de escrita a Actions em Ajustes.".into(),
            );
        }
        let endpoint = format!(
            "https://api.github.com/repos/{}/{}/actions/workflows/{}/dispatches",
            self.owner, self.repo, self.workflow
        );
        let response = provider::client()
            .post(&endpoint)
            .timeout(Duration::from_secs(25))
            .set("Accept", "application/vnd.github+json")
            .set("X-GitHub-Api-Version", "2022-11-28")
            .set("User-Agent", "OpenCode-Local-Rust")
            .set("Authorization", &format!("Bearer {token}"))
            .send_json(json!({"ref":self.revision,"inputs":self.inputs,"return_run_details":true}))
            .map_err(|error| match error {
                ureq::Error::Status(code, response) if code < 500 && code != 408 => {
                    let retry = response
                        .header("Retry-After")
                        .map(|value| clipped(value, 64));
                    if let Some(retry) = retry {
                        format!("O GitHub recusou o disparo com HTTP {code}. Retry-After: {retry}.")
                    } else {
                        format!("O GitHub recusou o disparo com HTTP {code}.")
                    }
                }
                _ => {
                    "Resultado do disparo desconhecido. Confira o GitHub antes de tentar novamente."
                        .into()
                }
            })?;
        if response.status() != 200 {
            return Err("O GitHub não devolveu um ID verificável. Confira as execuções antes de disparar novamente.".into());
        }
        let mut body = Vec::new();
        response
            .into_reader()
            .take(16385)
            .read_to_end(&mut body)
            .map_err(|_| {
                "O GitHub não confirmou o ID. Confira as execuções antes de disparar novamente."
            })?;
        self.decode(&body)
    }

    fn decode(&self, body: &[u8]) -> Result<Value, String> {
        let unknown =
            "O GitHub não confirmou o ID. Confira as execuções antes de disparar novamente.";
        if body.len() > 16384 {
            return Err(unknown.into());
        }
        let response: Value = serde_json::from_slice(body).map_err(|_| unknown)?;
        let id = response["workflow_run_id"]
            .as_u64()
            .filter(|id| *id > 0)
            .ok_or(unknown)?;
        let run = WorkflowRun::new(&self.owner, &self.repo, id)?;
        if !response["html_url"]
            .as_str()
            .is_some_and(|url| url.eq_ignore_ascii_case(&run.url()))
        {
            return Err(unknown.into());
        }
        Ok(json!({
            "owner":self.owner,"repo":self.repo,"workflow":self.workflow,"ref":self.revision,
            "run_id":id,"url":run.url(),"status":"accepted"
        }))
    }
}

pub struct WorkflowRun {
    owner: String,
    repo: String,
    id: u64,
}

impl WorkflowRun {
    pub fn new(owner: &str, repo: &str, id: u64) -> Result<Self, String> {
        let valid = |value: &str| {
            !value.is_empty()
                && value.len() <= 100
                && !matches!(value, "." | "..")
                && value
                    .bytes()
                    .all(|byte| byte.is_ascii_alphanumeric() || matches!(byte, b'_' | b'-' | b'.'))
        };
        if !valid(owner) || !valid(repo) || id == 0 {
            return Err("Informe proprietário, repositório e ID real da execução.".into());
        }
        Ok(Self {
            owner: owner.into(),
            repo: repo.into(),
            id,
        })
    }

    fn api(&self) -> String {
        format!(
            "https://api.github.com/repos/{}/{}/actions/runs/{}",
            self.owner, self.repo, self.id
        )
    }

    fn url(&self) -> String {
        format!(
            "https://github.com/{}/{}/actions/runs/{}",
            self.owner, self.repo, self.id
        )
    }

    pub fn wait(
        &self,
        token: &str,
        seconds: u64,
        cancel: &AtomicBool,
        emit: &dyn Fn(Event),
    ) -> Result<Value, String> {
        let client = provider::client();
        let api = self.api();
        let deadline = Instant::now() + Duration::from_secs(seconds.clamp(1, 1200));
        let run = wait_run(
            self.id,
            cancel,
            emit,
            || request(&client, &api, token),
            |delay| wait_without_inference(delay, deadline, cancel),
        )?;
        let jobs = self.jobs(&client, token, cancel);
        let mut summary = json!({
            "id": self.id,
            "url": self.url(),
            "status": "completed",
            "conclusion": run["conclusion"],
            "run_started_at": run["run_started_at"],
            "updated_at": run["updated_at"],
        });
        match jobs {
            Ok(jobs) => summary["jobs"] = jobs,
            Err(error) => summary["jobs_error"] = json!(error),
        }
        if !cancel.load(Ordering::Relaxed) {
            let artifacts = self.artifacts(&client, token);
            match artifacts {
                Ok(artifacts) => summary["artifacts"] = artifacts,
                Err(error) => summary["artifacts_error"] = json!(error),
            }
        }
        Ok(summary)
    }

    fn artifacts(&self, client: &ureq::Agent, token: &str) -> Result<Value, String> {
        let url = format!("{}/artifacts?per_page=20", self.api());
        let response = match request(client, &url, token)? {
            Poll::Run(value) => value,
            Poll::Retry(delay) => {
                return Err(format!(
                    "Consulta de artefatos temporariamente indisponível. Aguarde {} s.",
                    delay.as_secs()
                ))
            }
        };
        let artifacts = response["artifacts"]
            .as_array()
            .ok_or("Resposta de artefatos inválida.")?;
        let items: Vec<Value> = artifacts.iter().take(20).filter_map(|artifact| {
            let id = artifact["id"].as_u64()?;
            Some(json!({
                "id":id,"name":clipped(artifact["name"].as_str().unwrap_or_default(),160),
                "size_in_bytes":artifact["size_in_bytes"],"expired":artifact["expired"],
                "expires_at":artifact["expires_at"],"url":format!("{}/artifacts/{id}",self.url())
            }))
        }).collect();
        let total = response["total_count"].as_u64();
        Ok(
            json!({"items":items,"total":total,"truncated":total.is_some_and(|total| total as usize > items.len())}),
        )
    }

    fn jobs(
        &self,
        client: &ureq::Agent,
        token: &str,
        cancel: &AtomicBool,
    ) -> Result<Value, String> {
        let mut jobs = Vec::new();
        let mut total = None;
        let mut partial_error = None;
        for page in 1..=JOB_PAGES {
            if cancel.load(Ordering::Relaxed) {
                return Err("Consulta dos jobs interrompida.".into());
            }
            let url = format!("{}/jobs?per_page={JOBS_PER_PAGE}&page={page}", self.api());
            let value = match request(client, &url, token) {
                Ok(Poll::Run(value)) => value,
                response => {
                    let error = match response {
                        Ok(Poll::Retry(delay)) => format!(
                            "Consulta de jobs temporariamente indisponível. Aguarde {} s.",
                            delay.as_secs()
                        ),
                        Err(error) => error,
                        Ok(Poll::Run(_)) => unreachable!(),
                    };
                    if jobs.is_empty() {
                        return Err(error);
                    }
                    partial_error = Some(error);
                    break;
                }
            };
            let entries = value["jobs"]
                .as_array()
                .ok_or("Resposta de jobs inválida.")?;
            total = value["total_count"].as_u64();
            jobs.extend(entries.iter().take(JOBS_PER_PAGE).map(job_summary));
            if entries.len() < JOBS_PER_PAGE
                || total.is_some_and(|count| count as usize <= jobs.len())
            {
                break;
            }
        }
        let truncated = total.map_or(jobs.len() >= JOB_PAGES * JOBS_PER_PAGE, |count| {
            count as usize > jobs.len()
        });
        Ok(json!({"items":jobs,"total":total,"truncated":truncated,"partial_error":partial_error}))
    }
}

fn request(client: &ureq::Agent, url: &str, token: &str) -> Result<Poll, String> {
    let mut request = client
        .get(url)
        .timeout(Duration::from_secs(20))
        .set("Accept", "application/vnd.github+json")
        .set("X-GitHub-Api-Version", "2022-11-28")
        .set("User-Agent", "OpenCode-Local-Rust");
    if !token.is_empty() {
        request = request.set("Authorization", &format!("Bearer {token}"));
    }
    let response = match request.call() {
        Ok(response) => response,
        Err(ureq::Error::Status(code, response)) => {
            let limited = code == 429
                || (code == 403
                    && (response.header("Retry-After").is_some()
                        || response.header("X-RateLimit-Remaining") == Some("0")));
            if limited || matches!(code, 408 | 429 | 500 | 502 | 503 | 504) {
                let retry_after = response.header("Retry-After").map(str::parse::<u64>);
                if retry_after.as_ref().is_some_and(Result::is_err) {
                    return Err(
                        "O GitHub pediu uma pausa com um formato Retry-After não processável."
                            .into(),
                    );
                }
                let reset = if limited && response.header("X-RateLimit-Remaining") == Some("0") {
                    response
                        .header("X-RateLimit-Reset")
                        .and_then(|value| value.parse::<u64>().ok())
                        .zip(SystemTime::now().duration_since(UNIX_EPOCH).ok())
                        .map(|(at, now)| at.saturating_sub(now.as_secs()).saturating_add(1))
                } else {
                    None
                };
                let retry = retry_after
                    .and_then(Result::ok)
                    .unwrap_or(0)
                    .max(reset.unwrap_or(0));
                return Ok(Poll::Retry(Duration::from_secs(retry.max(if limited {
                    60
                } else {
                    10
                }))));
            }
            return Err(format!(
                "O GitHub retornou HTTP {code}. Confira o ID e as permissões do token."
            ));
        }
        Err(ureq::Error::Transport(_)) => return Ok(Poll::Retry(Duration::from_secs(10))),
    };
    let mut body = Vec::new();
    response
        .into_reader()
        .take((BODY_LIMIT + 1) as u64)
        .read_to_end(&mut body)
        .map_err(|error| error.to_string())?;
    if body.len() > BODY_LIMIT {
        return Err("A resposta do GitHub excedeu 1 MiB.".into());
    }
    serde_json::from_slice(&body)
        .map(Poll::Run)
        .map_err(|_| "Resposta JSON inválida do GitHub.".into())
}

fn wait_run(
    id: u64,
    cancel: &AtomicBool,
    emit: &dyn Fn(Event),
    mut poll: impl FnMut() -> Result<Poll, String>,
    mut wait: impl FnMut(Duration) -> Result<(), String>,
) -> Result<Value, String> {
    let mut previous = String::new();
    let mut backoff = 10;
    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err("Acompanhamento do GitHub interrompido.".into());
        }
        let delay = match poll()? {
            Poll::Run(value) => {
                if value["id"].as_u64() != Some(id) {
                    return Err("O GitHub devolveu outro identificador de execução.".into());
                }
                let status = value["status"]
                    .as_str()
                    .ok_or("O GitHub não informou o estado da execução.")?;
                if status == "completed" {
                    return Ok(value);
                }
                if status != previous {
                    backoff = 10;
                    previous = clipped(status, 64);
                    emit(Event::State(format!("GitHub Actions #{id} · {previous}")));
                }
                Duration::from_secs(backoff)
            }
            Poll::Retry(delay) => {
                emit(Event::State(format!(
                    "GitHub Actions #{id} · aguardando nova consulta"
                )));
                delay.max(Duration::from_secs(backoff))
            }
        };
        wait(delay)?;
        backoff = (backoff * 2).min(60);
    }
}

fn wait_without_inference(
    delay: Duration,
    deadline: Instant,
    cancel: &AtomicBool,
) -> Result<(), String> {
    let remaining = deadline.saturating_duration_since(Instant::now());
    if delay > remaining {
        return Err("Tempo de acompanhamento esgotado. A execução remota pode continuar.".into());
    }
    let until = Instant::now() + delay;
    loop {
        if cancel.load(Ordering::Relaxed) {
            return Err("Acompanhamento do GitHub interrompido.".into());
        }
        let remaining = until.saturating_duration_since(Instant::now());
        if remaining.is_zero() {
            return Ok(());
        }
        std::thread::sleep(remaining.min(Duration::from_millis(250)));
    }
}

fn job_summary(job: &Value) -> Value {
    let steps = job["steps"].as_array();
    let items: Vec<Value> = steps
        .into_iter()
        .flatten()
        .take(24)
        .map(|step| {
            json!({
                "number":step["number"],
                "name":clipped(step["name"].as_str().unwrap_or_default(), 120),
                "status":step["status"],"conclusion":step["conclusion"]
            })
        })
        .collect();
    json!({
        "id":job["id"],"name":clipped(job["name"].as_str().unwrap_or_default(), 160),
        "status":job["status"],"conclusion":job["conclusion"],
        "started_at":job["started_at"],"completed_at":job["completed_at"],
        "steps":items,"steps_truncated":steps.is_some_and(|steps| steps.len()>items.len())
    })
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn dispatch_requires_exact_run_identity_from_github_response() {
        let dispatch = Dispatch::from_args(&json!({
            "owner":"org","repo":"example","workflow":"build.yml","ref":"feature/build","inputs":{"flavor":"arm64"}
        })).unwrap();
        let result = dispatch.decode(br#"{"workflow_run_id":201,"html_url":"https://github.com/org/example/actions/runs/201"}"#).unwrap();
        assert_eq!(result["run_id"], 201);
        assert_eq!(result["status"], "accepted");
        assert!(dispatch.decode(br#"{"workflow_run_id":201,"html_url":"https://github.com/org/other/actions/runs/201"}"#).is_err());
        assert!(dispatch.decode(b"{}").is_err());
        assert!(Dispatch::from_args(
            &json!({"owner":"org","repo":"example","workflow":"../build.yml","ref":"main"})
        )
        .is_err());
    }

    #[test]
    #[ignore = "dispatches only the dedicated, explicitly enabled Actions fixture"]
    fn dispatches_and_observes_the_isolated_github_fixture() {
        assert_eq!(
            std::env::var("OC_GITHUB_DISPATCH_FIXTURE").as_deref(),
            Ok("enabled")
        );
        let token = zeroize::Zeroizing::new(std::env::var("OC_GITHUB_TEST_TOKEN").unwrap());
        let args = json!({
            "owner":"taldoshawn","repo":"Opencode-local","workflow":"publish-verified-releases.yml",
            "ref":"github-rust-dispatch-fixture","inputs":{"verification":"opencode-rust-fixture"}
        });
        let dispatched = Dispatch::from_args(&args).unwrap().execute(&token).unwrap();
        let id = dispatched["run_id"].as_u64().unwrap();
        let workflow = WorkflowRun::new("taldoshawn", "Opencode-local", id).unwrap();
        let observed = workflow
            .wait(&token, 240, &AtomicBool::new(false), &|_| {})
            .unwrap();
        assert_eq!(observed["id"], id);
        assert_eq!(observed["conclusion"], "success");
        assert!(observed["jobs"]["items"].as_array().is_some_and(|jobs| {
            jobs.iter()
                .any(|job| job["name"] == "fixture" && job["conclusion"] == "success")
        }));
    }

    #[test]
    #[ignore = "requires a real, authorized GitHub Actions run"]
    fn reads_a_completed_github_run_with_real_jobs() {
        let slug = std::env::var("OC_GITHUB_TEST_REPOSITORY").unwrap();
        let id = std::env::var("OC_GITHUB_TEST_RUN_ID")
            .unwrap()
            .parse()
            .unwrap();
        let token = zeroize::Zeroizing::new(std::env::var("OC_GITHUB_TEST_TOKEN").unwrap());
        let (owner, repo) = slug.split_once('/').unwrap();
        let workflow = WorkflowRun::new(owner, repo, id).unwrap();
        let observed = workflow
            .wait(&token, 120, &AtomicBool::new(false), &|_| {})
            .unwrap();
        assert_eq!(observed["id"], id);
        assert_eq!(observed["conclusion"], "success");
        assert!(observed["jobs"]["items"]
            .as_array()
            .is_some_and(|jobs| !jobs.is_empty()));
        assert!(observed["artifacts"]["items"]
            .as_array()
            .is_some_and(|artifacts| !artifacts.is_empty()));
    }

    #[test]
    fn follows_only_the_exact_run_and_honors_retry_delay() {
        let mut answers = [
            Poll::Run(json!({"id":42,"status":"queued"})),
            Poll::Retry(Duration::from_secs(90)),
            Poll::Run(json!({"id":42,"status":"completed","conclusion":"failure"})),
        ]
        .into_iter();
        let mut delays = Vec::new();
        let result = wait_run(
            42,
            &AtomicBool::new(false),
            &|_| {},
            || Ok(answers.next().unwrap()),
            |delay| {
                delays.push(delay.as_secs());
                Ok(())
            },
        )
        .unwrap();
        assert_eq!(result["conclusion"], "failure");
        assert_eq!(delays, [10, 90]);
        assert!(wait_run(
            42,
            &AtomicBool::new(false),
            &|_| {},
            || Ok(Poll::Run(json!({"id":43,"status":"completed"}))),
            |_| panic!("Unexpected wait")
        )
        .is_err());
        assert!(WorkflowRun::new("owner", "../repo", 42).is_err());
    }
}
