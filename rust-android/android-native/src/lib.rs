mod widgets;

use jni::{
    objects::{GlobalRef, JByteArray, JObject, JString, JValue},
    sys::{jboolean, jint},
    JNIEnv,
};
use opencode_rust_engine::{
    archive::{self, ArchiveStats, ImportedTree},
    effort::{Depth, Effort, Preference as EffortPreference},
    provider::{self, Model},
    recovery::TurnJournal,
    storage::Library,
    Config, Decision, Event, Session, Workspace, MAX_TEXT,
};
use serde::{Deserialize, Serialize};
use std::{
    fs::File,
    io::Read,
    os::fd::FromRawFd,
    path::{Path, PathBuf},
    sync::{
        atomic::{AtomicBool, Ordering},
        mpsc::{self, Receiver, SyncSender},
        Arc, Mutex, OnceLock,
    },
    time::{Duration, Instant},
};
use widgets as ui;

const SEND: i32 = 1;
const STOP: i32 = 2;
const APPROVE: i32 = 3;
const DENY: i32 = 4;
const CHAT: i32 = 5;
const PROJECTS: i32 = 6;
const FILES: i32 = 7;
const SETTINGS: i32 = 8;
const NEW_CHAT: i32 = 9;
const NEW_PROJECT: i32 = 10;
const SAVE_PROVIDER: i32 = 11;
const LOAD_MODELS: i32 = 12;
const TOGGLE_TOOLS: i32 = 13;
const MEMORY: i32 = 14;
const IMPORT_CHAT: i32 = 15;
const EXPORT_JSON: i32 = 16;
const EXPORT_MD: i32 = 17;
const IMPORT_FILE: i32 = 18;
const SAVE_FILE: i32 = 19;
const OPEN_FILE: i32 = 20;
const UP_DIR: i32 = 21;
const FIND_FILES: i32 = 22;
const CREATE_FILE: i32 = 23;
const CREATE_DIR: i32 = 24;
const MODEL_MORE: i32 = 25;
const CHECKPOINTS: i32 = 26;
const RESTORE: i32 = 27;
const RESUME: i32 = 28;
const DISMISS_TURN: i32 = 29;
const CONFIRM_DISMISS: i32 = 30;
const CHECKS: i32 = 31;
const OPEN_OUTLINE: i32 = 32;
const NEXT_OUTLINE: i32 = 33;
const BACK_TO_EDITOR: i32 = 34;
const IMPORT_PROJECT: i32 = 35;
const EXPORT_PROJECT: i32 = 36;
const SEARCH_MODELS: i32 = 37;
const SELECT_EFFORT: i32 = 38;
const BACK_FROM_EFFORT: i32 = 39;
const DYNAMIC: i32 = 1000;

#[derive(Clone, Copy, PartialEq)]
enum Screen {
    Chat,
    Projects,
    Files,
    Editor,
    Checkpoints,
    Checks,
    Outline,
    Settings,
    Effort,
}
#[derive(Clone)]
enum Action {
    Conversation(String),
    Project(String),
    Path(PathBuf, bool),
    Model(usize),
    Provider(&'static str),
    Effort(EffortPreference),
    Checkpoint(String),
}

#[derive(Clone, Serialize, Deserialize)]
struct Preferences {
    endpoint: String,
    model: String,
    #[serde(default)]
    mcp_endpoint: String,
    #[serde(default)]
    effort: EffortPreference,
    #[serde(default = "enabled")]
    tools: bool,
}
fn enabled() -> bool {
    true
}
impl Default for Preferences {
    fn default() -> Self {
        Self {
            endpoint: provider::OPENROUTER.into(),
            model: String::new(),
            mcp_endpoint: String::new(),
            effort: EffortPreference::default(),
            tools: true,
        }
    }
}

enum ArchiveResult {
    Imported(String, ImportedTree),
    Exported(ArchiveStats),
    Cancelled,
}

enum Message {
    Archive(Result<ArchiveResult, String>),
    Engine(Event),
    Catalog(u64, Result<Vec<Model>, String>),
    Checks(String, Result<serde_json::Value, String>),
    Outline {
        project: String,
        path: String,
        result: Result<serde_json::Value, String>,
    },
}
struct Editor {
    path: String,
    text: String,
    revision: String,
}
struct Job {
    cancel: Arc<AtomicBool>,
    decision: SyncSender<Decision>,
}

struct Views {
    activity: GlobalRef,
    inputs: Vec<GlobalRef>,
    notice: GlobalRef,
    transcript: Option<GlobalRef>,
    transcript_scroll: Option<GlobalRef>,
    approval: Option<GlobalRef>,
    approval_buttons: Vec<GlobalRef>,
    recovery_controls: Option<GlobalRef>,
    actions: Vec<Action>,
    catalog_panel: Option<(GlobalRef, usize)>,
}
struct App {
    home: PathBuf,
    library: Library,
    preferences: Preferences,
    credential: zeroize::Zeroizing<String>,
    github_token: zeroize::Zeroizing<String>,
    mcp_token: zeroize::Zeroizing<String>,
    screen: Screen,
    effort_from: Screen,
    views: Option<Views>,
    draft: String,
    notice: String,
    directory: PathBuf,
    archive_selection: Option<i32>,
    editor: Option<Editor>,
    transcript: String,
    current: String,
    approval: Option<String>,
    job: Option<Job>,
    catalog_running: Option<u64>,
    catalog_revision: u64,
    catalog_requested_at: Option<Instant>,
    model_query: String,
    models: Vec<Model>,
    model_page: usize,
    file_query: String,
    file_results: Option<String>,
    restore_id: Option<String>,
    pending_turn: bool,
    confirm_dismiss: bool,
    checks: Option<Result<serde_json::Value, String>>,
    checks_loading: bool,
    outline: Option<Result<serde_json::Value, String>>,
    outline_loading: bool,
    inbox: Receiver<Message>,
    outbox: SyncSender<Message>,
}
static APP: OnceLock<Mutex<Option<App>>> = OnceLock::new();

impl App {
    fn open(home: PathBuf) -> Result<Self, String> {
        let library = Library::open(&home)?;
        let (outbox, inbox) = mpsc::sync_channel(64);
        let mut app = Self {
            preferences: load_preferences(&home),
            home,
            library,
            credential: Default::default(),
            github_token: Default::default(),
            mcp_token: Default::default(),
            screen: Screen::Chat,
            effort_from: Screen::Chat,
            views: None,
            draft: String::new(),
            notice: String::new(),
            directory: ".".into(),
            editor: None,
            archive_selection: None,
            transcript: String::new(),
            current: String::new(),
            approval: None,
            job: None,
            catalog_running: None,
            catalog_revision: 0,
            catalog_requested_at: None,
            model_query: String::new(),
            models: Vec::new(),
            model_page: 0,
            file_query: String::new(),
            file_results: None,
            restore_id: None,
            pending_turn: false,
            confirm_dismiss: false,
            checks: None,
            checks_loading: false,
            outline: None,
            outline_loading: false,
            inbox,
            outbox,
        };
        app.restore()?;
        Ok(app)
    }

    fn restore(&mut self) -> Result<(), String> {
        self.pending_turn = TurnJournal::pending(&self.library.session_path());
        self.confirm_dismiss = false;
        self.checks = None;
        self.checks_loading = false;
        self.outline = None;
        self.outline_loading = false;
        if self.pending_turn && self.job.is_none() {
            self.notice = "Tarefa pendente. Retome a conversa ou encerre a pendência.".into();
        } else if self
            .library
            .session_path()
            .with_extension("running")
            .is_file()
            && self.job.is_none()
        {
            self.notice = "Uma tarefa da versão anterior foi interrompida. Confira os arquivos e checkpoints.".into();
        } else if self.job.is_none() {
            self.notice.clear();
        }

        let session = Session::load(&self.library.session_path())?;
        self.transcript.clear();
        for message in session.messages {
            let role = match message["role"].as_str() {
                Some("user") => "Você",
                Some("assistant") => "OpenCode",
                _ => continue,
            };
            if let Some(text) = message["content"].as_str().filter(|text| !text.is_empty()) {
                append_tail(
                    &mut self.transcript,
                    &format!("{role}\n{text}\n\n"),
                    32 * 1024,
                );
            }
        }
        self.current.clear();
        Ok(())
    }

    fn workspace(&self) -> Result<Workspace, String> {
        Workspace::with_checkpoints(
            &self.library.workspace_path(),
            &self.library.checkpoint_path(),
        )
    }

    fn load_checks(&mut self) -> Result<(), String> {
        if self.checks_loading {
            return Ok(());
        }
        let project = self.library.active().project.clone();
        let path = self.library.workspace_path();
        let history = self.library.checkpoint_path();
        let sender = self.outbox.clone();
        std::thread::Builder::new()
            .name("oc-check-status".into())
            .stack_size(512 * 1024)
            .spawn(move || {
                let result = Workspace::with_checkpoints(&path, &history)
                    .and_then(|workspace| workspace.verification()?.status());
                let _ = sender.send(Message::Checks(project, result));
            })
            .map_err(|error| error.to_string())?;
        self.checks_loading = true;
        Ok(())
    }

    fn load_outline(&mut self, offset: usize) -> Result<(), String> {
        if self.outline_loading {
            return Ok(());
        }
        let path = self
            .editor
            .as_ref()
            .ok_or("Arquivo indisponível.")?
            .path
            .clone();
        let project = self.library.active().project.clone();
        let root = self.library.workspace_path();
        let sender = self.outbox.clone();
        std::thread::Builder::new()
            .name("oc-code-outline".into())
            .stack_size(512 * 1024)
            .spawn(move || {
                let result = Workspace::open(&root).and_then(|workspace| {
                    workspace.outline(&path, offset, &AtomicBool::new(false))
                });
                let _ = sender.send(Message::Outline {
                    project,
                    path,
                    result,
                });
            })
            .map_err(|error| error.to_string())?;
        self.outline_loading = true;
        self.outline = None;
        Ok(())
    }

    fn selected_model(&self) -> Option<&Model> {
        self.models
            .iter()
            .find(|model| model.id == self.preferences.model)
    }

    fn effort(&self) -> Effort {
        Effort::resolve(
            &self.preferences.effort,
            &self.preferences.endpoint,
            &self.preferences.model,
            self.selected_model(),
        )
    }

    fn effort_label(&self) -> String {
        let effort = self.effort();
        match effort.native_level() {
            Some(level) => format!("Esforço · {level} (modelo)"),
            None => format!("Esforço · {} (motor)", effort.depth.label()),
        }
    }

    fn config(&self) -> Config {
        Config {
            endpoint: self.preferences.endpoint.clone(),
            model: self.preferences.model.clone(),
            tools: self.preferences.tools,
            effort: self.effort(),
            key: self.credential.to_string(),
            github_token: self.github_token.to_string(),
            mcp_endpoint: (!self.preferences.mcp_endpoint.is_empty())
                .then(|| self.preferences.mcp_endpoint.clone()),
            mcp_token: self.mcp_token.to_string(),
        }
    }

    fn reset_catalog(&mut self) {
        self.catalog_revision = self.catalog_revision.wrapping_add(1);
        self.catalog_requested_at = None;
        self.models.clear();
        self.model_page = 0;
    }

    fn start_catalog(&mut self, manual: bool) -> Result<(), String> {
        if self.catalog_running.is_some() {
            return Ok(());
        }
        let endpoint = &self.preferences.endpoint;
        let built_in = matches!(endpoint.as_str(), provider::OPENROUTER | provider::ZEN)
            || (endpoint == provider::OPENAI && !self.credential.is_empty());
        if !manual
            && (!built_in
                || self
                    .catalog_requested_at
                    .is_some_and(|at| at.elapsed() < Duration::from_secs(60)))
        {
            return Ok(());
        }
        let endpoint = endpoint.clone();
        let key = self.credential.clone();
        let sender = self.outbox.clone();
        let revision = self.catalog_revision;
        std::thread::Builder::new()
            .name("oc-catalog".into())
            .stack_size(512 * 1024)
            .spawn(move || {
                let _ = sender.send(Message::Catalog(
                    revision,
                    provider::models(&endpoint, &key),
                ));
            })
            .map_err(|error| error.to_string())?;
        self.catalog_running = Some(revision);
        self.catalog_requested_at = Some(Instant::now());
        self.notice = "Consultando catálogo…".into();
        Ok(())
    }

    fn store_preferences(&self) -> Result<(), String> {
        opencode_rust_engine::storage::save_preferences(
            &self.home.join("provider.json"),
            &self.preferences,
        )
    }

    fn read(&self, env: &mut JNIEnv, index: usize) -> Result<String, String> {
        let input = self
            .views
            .as_ref()
            .and_then(|views| views.inputs.get(index))
            .ok_or("Campo indisponível.")?;
        ui::read(env, input.as_obj()).map_err(|error| error.to_string())
    }

    fn save_settings(&mut self, env: &mut JNIEnv) -> Result<(), String> {
        let endpoint = self.read(env, 0)?.trim().to_owned();
        let model = self.read(env, 1)?.trim().to_owned();
        let mut key = zeroize::Zeroizing::new(self.read(env, 2)?);
        let mut github_token = zeroize::Zeroizing::new(self.read(env, 3)?);
        let mcp_endpoint = self.read(env, 4)?.trim().to_owned();
        let mut mcp_token = zeroize::Zeroizing::new(self.read(env, 5)?);
        if !mcp_endpoint.is_empty() {
            provider::validate_endpoint(&mcp_endpoint)?;
        }
        if mcp_endpoint != self.preferences.mcp_endpoint
            && mcp_token.as_str() == self.mcp_token.as_str()
        {
            mcp_token.clear();
        }
        provider::validate_endpoint(&endpoint)?;
        if endpoint != self.preferences.endpoint {
            if key.as_str() == self.credential.as_str() {
                key.clear();
            }
        }
        if endpoint != self.preferences.endpoint || key.as_str() != self.credential.as_str() {
            self.reset_catalog();
        }
        self.preferences.endpoint = endpoint;
        self.preferences.model = model;
        std::mem::swap(&mut self.credential, &mut key);
        std::mem::swap(&mut self.github_token, &mut github_token);
        self.preferences.mcp_endpoint = mcp_endpoint;
        std::mem::swap(&mut self.mcp_token, &mut mcp_token);
        self.store_preferences()
    }

    fn submit(&mut self, env: &mut JNIEnv, resume: bool) -> Result<(), String> {
        self.require_idle()?;
        if self.preferences.model.is_empty() {
            return Err("Selecione ou informe um modelo em Ajustes.".into());
        }
        if self
            .models
            .iter()
            .find(|model| model.id == self.preferences.model)
            .is_some_and(|model| model.chat_compatible == Some(false))
        {
            return Err("Este modelo usa uma API incompatível com Chat Completions.".into());
        }
        if resume != self.pending_turn {
            return Err(
                "Retome ou encerre a tarefa pendente antes de enviar outra mensagem.".into(),
            );
        }
        let prompt = if resume {
            None
        } else {
            Some(self.read(env, 0)?)
        };
        if let Some(text) = &prompt {
            if text.trim().is_empty() {
                return Ok(());
            }
            if text.len() > MAX_TEXT {
                return Err("A mensagem excede 16 KiB.".into());
            }
        }
        let current = match &prompt {
            Some(text) => format!("Você\n{text}\n\nOpenCode\n"),
            None => "Retomando tarefa registrada…\n\nOpenCode\n".into(),
        };
        let config = self.config();
        let path = self.library.session_path();
        let workspace = self.library.workspace_path();
        let checkpoints = self.library.checkpoint_path();
        let outbox = self.outbox.clone();
        let cancel = Arc::new(AtomicBool::new(false));
        let worker_cancel = cancel.clone();
        let (decision, decisions) = mpsc::sync_channel(1);
        std::thread::Builder::new()
            .name("oc-agent".into())
            .stack_size(768 * 1024)
            .spawn(move || {
                let result = (|| {
                    let workspace = Workspace::with_checkpoints(&workspace, &checkpoints)?;
                    let emit = |event| {
                        let _ = outbox.send(Message::Engine(event));
                    };
                    opencode_rust_engine::run_saved(
                        config,
                        &path,
                        &workspace,
                        prompt.as_deref(),
                        emit,
                        &decisions,
                        &worker_cancel,
                    )?;
                    let _ = std::fs::remove_file(path.with_extension("running"));
                    let status = workspace.verification()?.status()?;
                    Ok::<_, String>(if status["total"] == 0 {
                        "Resposta concluída. Nenhuma verificação registrada.".into()
                    } else {
                        format!(
                            "Resposta concluída. Verificações válidas: {} de {}.",
                            status["verified"], status["total"]
                        )
                    })
                })();
                let event = match result {
                    Ok(message) => Event::Finished(message),
                    Err(error) => Event::Error(error),
                };
                let _ = outbox.send(Message::Engine(event));
            })
            .map_err(|error| error.to_string())?;
        self.current = current;
        self.job = Some(Job { cancel, decision });
        self.confirm_dismiss = false;
        if !resume {
            self.draft.clear();
            if let Some(view) = self.views.as_ref().and_then(|views| views.inputs.first()) {
                let _ = ui::text(env, view.as_obj(), "setText", "");
            }
        }
        self.notice = "Preparando tarefa…".into();
        Ok(())
    }

    fn dynamic(&mut self, env: &mut JNIEnv, id: i32) -> Result<(), String> {
        let views = self.views.as_mut().ok_or("Interface indisponível.")?;
        let index = (id - DYNAMIC) as usize;
        if index >= views.actions.len() {
            return Ok(());
        }
        let action = views.actions[index].clone();
        match action {
            Action::Conversation(id) => {
                self.require_idle()?;
                self.library.select(&id)?;
                self.draft.clear();
                self.directory = ".".into();
                self.file_results = None;
                self.restore()?;
                self.screen = Screen::Chat;
            }
            Action::Project(id) => {
                self.require_idle()?;
                self.library.new_conversation(&id, "Nova conversa")?;
                self.draft.clear();
                self.directory = ".".into();
                self.file_results = None;
                self.restore()?;
                self.screen = Screen::Chat;
            }
            Action::Path(path, directory) => {
                if directory {
                    self.directory = path;
                    self.file_results = None;
                } else {
                    self.open_file(&path.to_string_lossy(), false)?;
                }
            }
            Action::Model(index) => {
                let model = self
                    .models
                    .get(index)
                    .ok_or("Modelo indisponível.")?
                    .clone();
                let revision = self.catalog_revision;
                self.save_settings(env)?;
                if self.catalog_revision != revision {
                    self.start_catalog(false)?;
                    self.notice = "Catálogo anterior descartado. Use a lista atualizada para selecionar o modelo.".into();
                    return Ok(());
                }
                self.preferences.model = model.id;
                if model.tools == Some(false) {
                    self.preferences.tools = false;
                }
                self.store_preferences()?;
            }
            Action::Effort(preference) => {
                self.preferences.effort = preference;
                self.store_preferences()?;
                self.screen = self.effort_from;
                self.notice = "Esforço aplicado à próxima solicitação.".into();
            }
            Action::Checkpoint(id) => {
                self.require_idle()?;
                self.restore_id = Some(id);
            }
            Action::Provider(endpoint) => {
                self.preferences.endpoint = endpoint.into();
                self.preferences.model.clear();
                self.credential.clear();
                self.reset_catalog();
                self.store_preferences()?;
                self.start_catalog(false)?;
            }
        }
        Ok(())
    }

    fn require_idle(&self) -> Result<(), String> {
        if self.archive_selection.is_some() {
            Err("Conclua a transferência do projeto primeiro.".into())
        } else if self.job.is_some() {
            Err("Conclua ou interrompa a tarefa atual primeiro.".into())
        } else {
            Ok(())
        }
    }

    fn open_file(&mut self, path: &str, create: bool) -> Result<(), String> {
        let (text, revision) = if create {
            let workspace = self.workspace()?;
            workspace.write(path, "", "absent")?;
            workspace.editor_text(path)?
        } else {
            self.workspace()?.editor_text(path)?
        };
        self.editor = Some(Editor {
            path: path.to_owned(),
            text,
            revision,
        });
        self.screen = Screen::Editor;
        Ok(())
    }

    fn edit_save(&mut self, env: &mut JNIEnv) -> Result<(), String> {
        self.require_idle()?;
        let value = self.read(env, 0)?;
        if value.len() > MAX_TEXT {
            return Err("O editor suporta arquivos de até 16 KiB.".into());
        }
        let workspace = self.workspace()?;
        let editor = self.editor.as_mut().ok_or("Arquivo indisponível.")?;
        let result = workspace.write(&editor.path, &value, &editor.revision)?;
        editor.text = value;
        editor.revision = result["sha256"]
            .as_str()
            .ok_or("Revisão não retornada.")?
            .to_owned();
        self.notice = "Arquivo salvo e conferido.".into();
        Ok(())
    }
}

fn append_tail(target: &mut String, text: &str, capacity: usize) {
    target.push_str(text);
    let mut excess = target.len().saturating_sub(capacity);
    while !target.is_char_boundary(excess) {
        excess += 1;
    }
    target.drain(..excess);
}

fn load_preferences(home: &Path) -> Preferences {
    let mut bytes = Vec::new();
    let Ok(file) = std::fs::File::open(home.join("provider.json")) else {
        return Preferences::default();
    };
    if file.take(16385).read_to_end(&mut bytes).is_err() || bytes.len() > 16384 {
        return Preferences::default();
    }
    serde_json::from_slice(&bytes).unwrap_or_default()
}

fn with_app<T>(call: impl FnOnce(&mut App) -> T) -> Option<T> {
    let mut app = APP.get()?.lock().unwrap_or_else(|error| error.into_inner());
    app.as_mut().map(call)
}

fn show_native_error(env: &mut JNIEnv, activity: &JObject, error: &str) {
    let _ = env.exception_clear();
    if let Ok(error) = env.new_string(error) {
        let error = JObject::from(error);
        let _ = env.call_method(
            activity,
            "showError",
            "(Ljava/lang/String;)V",
            &[JValue::Object(&error)],
        );
    }
}

fn push_label(
    env: &mut JNIEnv,
    activity: &JObject,
    parent: &JObject,
    value: &str,
    size: f32,
) -> jni::errors::Result<()> {
    let label = ui::label(env, activity, value, size)?;
    ui::add(env, parent, &label)
}

fn buttons(
    env: &mut JNIEnv,
    activity: &JObject,
    parent: &JObject,
    entries: &[(&str, i32)],
) -> jni::errors::Result<()> {
    let row = ui::linear(env, activity, false)?;
    for (label, id) in entries {
        let button = ui::button(env, activity, label, *id)?;
        ui::weighted(env, &row, &button, 0, -2)?;
    }
    ui::add(env, parent, &row)
}

fn add_input(
    env: &mut JNIEnv,
    activity: &JObject,
    parent: &JObject,
    views: &mut Views,
    hint: &str,
    value: &str,
    kind: i32,
    limit: i32,
) -> jni::errors::Result<()> {
    let input = ui::input(env, activity, hint, value, kind, limit)?;
    ui::add(env, parent, &input)?;
    views.inputs.push(env.new_global_ref(input)?);
    Ok(())
}

fn choice(
    env: &mut JNIEnv,
    activity: &JObject,
    parent: &JObject,
    views: &mut Views,
    label: &str,
    action: Action,
) -> jni::errors::Result<()> {
    let id = DYNAMIC + views.actions.len() as i32;
    let button = ui::button(env, activity, label, id)?;
    ui::add(env, parent, &button)?;
    views.actions.push(action);
    Ok(())
}

fn matching_models<'a>(models: &'a [Model], query: &str) -> Vec<(usize, &'a Model)> {
    let query = query.to_lowercase();
    models
        .iter()
        .enumerate()
        .filter(|(_, model)| {
            query.is_empty()
                || model.id.to_lowercase().contains(&query)
                || model.name.to_lowercase().contains(&query)
                || model
                    .canonical_id
                    .as_ref()
                    .is_some_and(|id| id.to_lowercase().contains(&query))
        })
        .collect()
}

fn update_catalog(
    env: &mut JNIEnv,
    views: &mut Views,
    models: &[Model],
    query: &str,
    page: usize,
) -> jni::errors::Result<()> {
    let Some((panel, action_start)) = views.catalog_panel.clone() else {
        return Ok(());
    };
    let activity = views.activity.clone();
    views.actions.truncate(action_start);
    env.call_method(panel.as_obj(), "removeAllViews", "()V", &[])?;
    let matches = matching_models(models, query);
    if matches.is_empty() {
        if !query.is_empty() && !models.is_empty() {
            push_label(
                env,
                activity.as_obj(),
                panel.as_obj(),
                "Nenhum modelo encontrado.",
                14.0,
            )?;
        }
        return Ok(());
    }
    let total = matches.len();
    let start = page * 20;
    push_label(
        env,
        activity.as_obj(),
        panel.as_obj(),
        &format!(
            "Modelos {}–{} de {} · dados do provedor",
            start + 1,
            (start + 20).min(total),
            total
        ),
        14.0,
    )?;
    for (index, model) in matches.into_iter().skip(start).take(20) {
        let mut label = format!("{}\n{}", model.name, model.id);
        if let Some(id) = model.canonical_id.as_deref().filter(|id| *id != model.id) {
            label.push_str(&format!("\nID canônico · {id}"));
        }
        let mut details = Vec::new();
        if model.free_text == Some(true) {
            details.push("Texto sem custo no catálogo".to_owned());
        }
        if let Some(tokens) = model.context {
            details.push(format!("{tokens} tokens de contexto"));
        }
        if model.tools == Some(true) {
            details.push("Ferramentas anunciadas".to_owned());
        }
        if model.image_input == Some(true) {
            details.push("Aceita imagens no provedor".to_owned());
        }
        if !model.reasoning_efforts.is_empty() {
            details.push(format!(
                "Esforço anunciado · {}",
                model.reasoning_efforts.join(", ")
            ));
        }
        if !details.is_empty() {
            label.push_str(&format!("\n{}", details.join(" · ")));
        }
        env.with_local_frame(16, |env| {
            if model.chat_compatible == Some(false) {
                let api = model.required_api.as_deref().unwrap_or("outra API");
                label.push_str(&format!("\nRequer {api} · indisponível nesta edição"));
                push_label(env, activity.as_obj(), panel.as_obj(), &label, 14.0)
            } else {
                choice(
                    env,
                    activity.as_obj(),
                    panel.as_obj(),
                    views,
                    &label,
                    Action::Model(index),
                )
            }
        })?;
    }
    if total > 20 {
        buttons(
            env,
            activity.as_obj(),
            panel.as_obj(),
            &[("Próxima página", MODEL_MORE)],
        )?;
    }
    Ok(())
}

fn render(env: &mut JNIEnv, activity: &JObject, app: &mut App) -> jni::errors::Result<()> {
    env.with_local_frame(512, |env| {
        let root = ui::linear(env, activity, true)?;
        ui::pad(env, activity, &root, 10)?;
        let header = ui::label(env, activity, "OpenCode Local Rust", 22.0)?;
        ui::add(env, &root, &header)?;
        buttons(
            env,
            activity,
            &root,
            &[
                ("Chat", CHAT),
                ("Projetos", PROJECTS),
                ("Arquivos", FILES),
                ("Ajustes", SETTINGS),
            ],
        )?;
        let notice = ui::label(env, activity, &app.notice, 13.0)?;
        ui::add(env, &root, &notice)?;
        let mut views = Views {
            activity: env.new_global_ref(activity)?,
            inputs: Vec::new(),
            notice: env.new_global_ref(notice)?,
            transcript: None,
            transcript_scroll: None,
            approval: None,
            approval_buttons: Vec::new(),
            recovery_controls: None,
            actions: Vec::new(),
            catalog_panel: None,
        };
        let scroll = ui::widget(env, activity, "android/widget/ScrollView")?;
        let body = ui::linear(env, activity, true)?;
        ui::add(env, &scroll, &body)?;
        ui::weighted(env, &root, &scroll, -1, 0)?;
        match app.screen {
            Screen::Chat => {
                let session = app.library.active();
                let project = app
                    .library
                    .projects()
                    .iter()
                    .find(|project| project.id == session.project);
                let model = if app.preferences.model.is_empty() {
                    "Selecione um modelo em Ajustes"
                } else {
                    &app.preferences.model
                };
                push_label(
                    env,
                    activity,
                    &body,
                    &format!(
                        "{} · {}\n{model}",
                        project.map_or("Projeto local", |p| &p.name),
                        session.title
                    ),
                    14.0,
                )?;
                buttons(env, activity, &body, &[(&app.effort_label(), SELECT_EFFORT)])?;
                let transcript = ui::label(env, activity, "", 15.0)?;
                ui::flag(env, &transcript, "setTextIsSelectable", true)?;
                ui::add(env, &body, &transcript)?;
                views.transcript = Some(env.new_global_ref(transcript)?);
                views.transcript_scroll = Some(env.new_global_ref(&scroll)?);
                let permission = ui::linear(env, activity, true)?;
                let description = ui::label(env, activity, "", 14.0)?;
                ui::flag(env, &description, "setTextIsSelectable", true)?;
                ui::add(env, &permission, &description)?;
                ui::add(env, &body, &permission)?;
                views.approval = Some(env.new_global_ref(description)?);
                let controls = ui::linear(env, activity, false)?;
                for (label, id) in [("Autorizar", APPROVE), ("Negar", DENY), ("Parar", STOP)] {
                    let button = ui::button(env, activity, label, id)?;
                    ui::weighted(env, &controls, &button, 0, -2)?;
                    views.approval_buttons.push(env.new_global_ref(button)?);
                }
                ui::add(env, &root, &controls)?;
                add_input(
                    env,
                    activity,
                    &root,
                    &mut views,
                    "Mensagem para o agente",
                    &app.draft,
                    131073,
                    16384,
                )?;
                if let Some(input) = views.inputs.last() {
                    env.call_method(input.as_obj(), "setMaxLines", "(I)V", &[JValue::Int(5)])?;
                }
                let recover = ui::linear(env, activity, true)?;
                if app.confirm_dismiss {
                    push_label(
                        env,
                        activity,
                        &recover,
                        "Encerrar o diário desta tarefa? As alterações no projeto permanecem.",
                        14.0,
                    )?;
                    buttons(
                        env,
                        activity,
                        &recover,
                        &[
                            ("Confirmar encerramento", CONFIRM_DISMISS),
                            ("Cancelar", DISMISS_TURN),
                        ],
                    )?;
                } else {
                    buttons(
                        env,
                        activity,
                        &recover,
                        &[("Retomar", RESUME), ("Encerrar pendência", DISMISS_TURN)],
                    )?;
                }
                ui::add(env, &root, &recover)?;
                views.recovery_controls = Some(env.new_global_ref(recover)?);
                buttons(
                    env,
                    activity,
                    &root,
                    &[("Enviar", SEND), ("Verificações", CHECKS)],
                )?;
            }
            Screen::Projects => {
                push_label(env, activity, &body, "Projetos e conversas", 19.0)?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Nome do projeto ou da conversa",
                    "",
                    1,
                    96,
                )?;
                buttons(
                    env,
                    activity,
                    &body,
                    &[("Novo projeto", NEW_PROJECT), ("Nova conversa", NEW_CHAT)],
                )?;
                buttons(
                    env,
                    activity,
                    &body,
                    &[
                        ("Importar", IMPORT_CHAT),
                        ("Exportar JSON", EXPORT_JSON),
                        ("Exportar MD", EXPORT_MD),
                    ],
                )?;
                buttons(
                    env,
                    activity,
                    &body,
                    &[
                        ("Importar projeto TAR", IMPORT_PROJECT),
                        ("Exportar projeto TAR", EXPORT_PROJECT),
                    ],
                )?;
                for project in app.library.projects() {
                    env.with_local_frame(16, |env| {
                        choice(
                            env,
                            activity,
                            &body,
                            &mut views,
                            &format!("{}  ·  Nova conversa", project.name),
                            Action::Project(project.id.clone()),
                        )
                    })?;
                }
                for conversation in app.library.conversations().iter().rev() {
                    let name = app
                        .library
                        .projects()
                        .iter()
                        .find(|project| project.id == conversation.project)
                        .map_or("Projeto", |project| project.name.as_str());
                    let marker = if app.library.active().id == conversation.id {
                        " •"
                    } else {
                        ""
                    };
                    env.with_local_frame(16, |env| {
                        choice(
                            env,
                            activity,
                            &body,
                            &mut views,
                            &format!("{name} / {}{marker}", conversation.title),
                            Action::Conversation(conversation.id.clone()),
                        )
                    })?;
                }
            }
            Screen::Checks => {
                push_label(env, activity, &body, "Verificações do projeto", 19.0)?;
                match &app.checks {
                    Some(Ok(state)) => {
                        if state["total"] == 0 {
                            push_label(
                                env,
                                activity,
                                &body,
                                "Nenhuma verificação registrada.",
                                15.0,
                            )?;
                        } else {
                            push_label(
                                env,
                                activity,
                                &body,
                                &format!(
                                    "{} de {} válidas para os arquivos declarados",
                                    state["verified"], state["total"]
                                ),
                                15.0,
                            )?;
                            if let Some(checks) = state["checks"].as_array() {
                                for check in checks {
                                    let label = check["label"].as_str().unwrap_or_default();
                                    let status = check["status"].as_str().unwrap_or_default();
                                    let dependencies = check["dependencies"]
                                        .as_array()
                                        .into_iter()
                                        .flatten()
                                        .filter_map(|id| id.as_str())
                                        .collect::<Vec<_>>()
                                        .join(", ");
                                    let mut details = format!("{label} · {status}");
                                    if !check["exit_code"].is_null() {
                                        details
                                            .push_str(&format!(" · saída {}", check["exit_code"]));
                                    }
                                    if !dependencies.is_empty() {
                                        details.push_str(&format!("\nDepende de {dependencies}"));
                                    }
                                    push_label(env, activity, &body, &details, 15.0)?;
                                }
                            }
                        }
                    }
                    Some(Err(error)) => push_label(env, activity, &body, error, 14.0)?,
                    None => push_label(env, activity, &body, "Conferindo o plano…", 14.0)?,
                }
            }
            Screen::Checkpoints => {
                push_label(env, activity, &body, "Checkpoints do projeto", 19.0)?;
                match app
                    .workspace()
                    .and_then(|workspace| workspace.checkpoints())
                {
                    Ok(checkpoints) => {
                        if checkpoints.is_empty() {
                            push_label(
                                env,
                                activity,
                                &body,
                                "Nenhuma alteração recuperável neste projeto.",
                                15.0,
                            )?;
                        }
                        for checkpoint in checkpoints {
                            let state = if checkpoint.completed {
                                "Concluído"
                            } else {
                                "Pendente"
                            };
                            let label = format!("{state} · {}", checkpoint.paths.join(", "));
                            if app.restore_id.as_ref() == Some(&checkpoint.id) {
                                push_label(
                                    env,
                                    activity,
                                    &body,
                                    &format!(
                                        "Restaurar versões anteriores?
{}",
                                        checkpoint.paths.join(
                                            "
"
                                        )
                                    ),
                                    14.0,
                                )?;
                                buttons(
                                    env,
                                    activity,
                                    &body,
                                    &[
                                        ("Confirmar restauração", RESTORE),
                                        ("Cancelar", CHECKPOINTS),
                                    ],
                                )?;
                            } else {
                                env.with_local_frame(16, |env| {
                                    choice(
                                        env,
                                        activity,
                                        &body,
                                        &mut views,
                                        &label,
                                        Action::Checkpoint(checkpoint.id),
                                    )
                                })?;
                            }
                        }
                    }
                    Err(error) => push_label(env, activity, &body, &error, 14.0)?,
                }
            }
            Screen::Files => {
                let directory = app.directory.to_string_lossy();
                push_label(
                    env,
                    activity,
                    &body,
                    &format!("Arquivos  /  {directory}"),
                    19.0,
                )?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Caminho relativo ou texto da busca",
                    &app.file_query,
                    1,
                    1024,
                )?;
                buttons(
                    env,
                    activity,
                    &body,
                    &[
                        ("Abrir", OPEN_FILE),
                        ("Buscar", FIND_FILES),
                        ("Subir", UP_DIR),
                    ],
                )?;
                buttons(
                    env,
                    activity,
                    &body,
                    &[
                        ("Novo arquivo", CREATE_FILE),
                        ("Nova pasta", CREATE_DIR),
                        ("Importar texto", IMPORT_FILE),
                    ],
                )?;
                buttons(env, activity, &body, &[("Checkpoints", CHECKPOINTS)])?;
                if let Some(results) = &app.file_results {
                    let result = ui::label(env, activity, results, 14.0)?;
                    ui::flag(env, &result, "setTextIsSelectable", true)?;
                    ui::add(env, &body, &result)?;
                }
                match app
                    .workspace()
                    .and_then(|workspace| workspace.file_paths(&directory))
                {
                    Ok(entries) => {
                        for (path, directory) in entries {
                            let name = path.file_name().unwrap_or_default().to_string_lossy();
                            let label = if directory {
                                format!("{name}/")
                            } else {
                                name.into_owned()
                            };
                            env.with_local_frame(16, |env| {
                                choice(
                                    env,
                                    activity,
                                    &body,
                                    &mut views,
                                    &label,
                                    Action::Path(path, directory),
                                )
                            })?;
                        }
                    }
                    Err(error) => push_label(env, activity, &body, &error, 14.0)?,
                }
            }
            Screen::Editor => {
                if let Some(editor) = &app.editor {
                    push_label(env, activity, &body, &editor.path, 18.0)?;
                    add_input(
                        env,
                        activity,
                        &body,
                        &mut views,
                        "Conteúdo UTF-8",
                        &editor.text,
                        131073,
                        16384,
                    )?;
                    if let Some(input) = views.inputs.last() {
                        let monospace = env
                            .get_static_field(
                                "android/graphics/Typeface",
                                "MONOSPACE",
                                "Landroid/graphics/Typeface;",
                            )?
                            .l()?;
                        env.call_method(
                            input.as_obj(),
                            "setTypeface",
                            "(Landroid/graphics/Typeface;)V",
                            &[JValue::Object(&monospace)],
                        )?;
                    }
                    buttons(
                        env,
                        activity,
                        &root,
                        &[
                            ("Salvar arquivo", SAVE_FILE),
                            ("Símbolos do arquivo", OPEN_OUTLINE),
                        ],
                    )?;
                }
            }
            Screen::Outline => {
                push_label(
                    env,
                    activity,
                    &body,
                    "Análise sintática do arquivo salvo",
                    19.0,
                )?;
                match &app.outline {
                    Some(Ok(outline)) => {
                        let path = outline["path"].as_str().unwrap_or_default();
                        let language = outline["language"].as_str().unwrap_or_default();
                        push_label(env, activity, &body, &format!("{path} · {language}"), 15.0)?;
                        if outline["has_parse_errors"] == true {
                            push_label(
                                env,
                                activity,
                                &body,
                                "O parser encontrou erros de sintaxe.",
                                14.0,
                            )?;
                        }
                        let rows = outline["items"].as_array();
                        if rows.is_none_or(Vec::is_empty) {
                            push_label(
                                env,
                                activity,
                                &body,
                                "Nenhum símbolo ou import identificado nesta página.",
                                14.0,
                            )?;
                        }
                        for item in rows.into_iter().flatten() {
                            let item_name = item["name"].as_str().unwrap_or_default();
                            let kind = match item["type"].as_str().unwrap_or_default() {
                                "function" => "Função",
                                "type" => "Tipo",
                                "import" => "Import",
                                "module" => "Módulo",
                                "implementation" => "Implementação",
                                "parse_error" => "Sintaxe",
                                "constant" => "Constante",
                                "variable" => "Variável",
                                "type_alias" => "Alias",
                                _ => "Símbolo",
                            };
                            push_label(
                                env,
                                activity,
                                &body,
                                &format!(
                                    "L{}–{} · {kind} · {item_name}",
                                    item["line"], item["end_line"]
                                ),
                                14.0,
                            )?;
                        }
                        if !outline["next_offset"].is_null() {
                            buttons(env, activity, &body, &[("Próxima página", NEXT_OUTLINE)])?;
                        }
                    }
                    Some(Err(error)) => push_label(env, activity, &body, error, 14.0)?,
                    None => push_label(env, activity, &body, "Analisando…", 15.0)?,
                }
                buttons(
                    env,
                    activity,
                    &root,
                    &[("Voltar ao editor", BACK_TO_EDITOR)],
                )?;
            }
            Screen::Effort => {
                push_label(env, activity, &body, &app.effort_label(), 19.0)?;
                push_label(env, activity, &body, "A seleção vale para a próxima solicitação. Autorizações e verificações continuam obrigatórias.", 14.0)?;
                for depth in Depth::ALL {
                    choice(env, activity, &body, &mut views, &format!("{} · motor", depth.label()),
                        Action::Effort(EffortPreference::Operational(depth)))?;
                }
                let levels = Effort::available(&app.preferences.endpoint, app.selected_model());
                if !levels.is_empty() {
                    push_label(env, activity, &body, "Níveis anunciados pelo modelo", 15.0)?;
                    for level in levels {
                        choice(env, activity, &body, &mut views, &format!("{level} · modelo"),
                            Action::Effort(EffortPreference::Native {
                                endpoint: app.preferences.endpoint.clone(),
                                model: app.preferences.model.clone(),
                                level: level.clone(),
                            }))?;
                    }
                } else {
                    push_label(env, activity, &body, "O catálogo atual não confirma níveis nativos compatíveis.", 14.0)?;
                }
                buttons(env, activity, &root, &[("Voltar", BACK_FROM_EFFORT)])?;
            }
            Screen::Settings => {
                push_label(env, activity, &body, "Provedor e modelo", 19.0)?;
                let row = ui::linear(env, activity, false)?;
                for (label, endpoint) in [
                    ("OpenRouter", provider::OPENROUTER),
                    ("Zen", provider::ZEN),
                    ("OpenAI", provider::OPENAI),
                ] {
                    let id = DYNAMIC + views.actions.len() as i32;
                    let button = ui::button(env, activity, label, id)?;
                    ui::weighted(env, &row, &button, 0, -2)?;
                    views.actions.push(Action::Provider(endpoint));
                }
                ui::add(env, &body, &row)?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Endpoint HTTPS",
                    &app.preferences.endpoint,
                    17,
                    2048,
                )?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Identificador do modelo",
                    &app.preferences.model,
                    1,
                    512,
                )?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Chave da API (somente em memória)",
                    app.credential.as_str(),
                    129,
                    8192,
                )?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Token GitHub opcional (somente em memória)",
                    app.github_token.as_str(),
                    129,
                    8192,
                )?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Servidor MCP HTTPS opcional",
                    &app.preferences.mcp_endpoint,
                    17,
                    2048,
                )?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Token MCP opcional (somente em memória)",
                    app.mcp_token.as_str(),
                    129,
                    8192,
                )?;
                buttons(
                    env,
                    activity,
                    &body,
                    &[
                        ("Salvar", SAVE_PROVIDER),
                        ("Atualizar catálogo", LOAD_MODELS),
                    ],
                )?;
                buttons(env, activity, &body, &[(&app.effort_label(), SELECT_EFFORT)])?;
                let mode = if app.preferences.tools {
                    "Modo agente · ferramentas ligadas"
                } else {
                    "Modo conversa · ferramentas desligadas"
                };
                buttons(
                    env,
                    activity,
                    &body,
                    &[(mode, TOGGLE_TOOLS), ("Medir memória", MEMORY)],
                )?;
                add_input(
                    env,
                    activity,
                    &body,
                    &mut views,
                    "Buscar modelos",
                    &app.model_query,
                    1,
                    120,
                )?;
                buttons(env, activity, &body, &[("Filtrar catálogo", SEARCH_MODELS)])?;
                let panel = ui::linear(env, activity, true)?;
                ui::add(env, &body, &panel)?;
                views.catalog_panel = Some((env.new_global_ref(panel)?, views.actions.len()));
                update_catalog(
                    env,
                    &mut views,
                    &app.models,
                    &app.model_query,
                    app.model_page,
                )?;
            }
        }
        ui::flag(env, &root, "setFocusableInTouchMode", true)?;
        env.call_method(
            activity,
            "showRoot",
            "(Landroid/view/View;)V",
            &[JValue::Object(&root)],
        )?;
        app.views = Some(views);
        refresh(env, app, true)?;
        Ok(())
    })
}

fn refresh(env: &mut JNIEnv, app: &App, follow: bool) -> jni::errors::Result<()> {
    let Some(views) = &app.views else {
        return Ok(());
    };
    ui::text(env, views.notice.as_obj(), "setText", &app.notice)?;
    for (index, button) in views.approval_buttons.iter().enumerate() {
        ui::flag(
            env,
            button.as_obj(),
            "setEnabled",
            if index == 2 {
                app.job.is_some()
            } else {
                app.approval.is_some()
            },
        )?;
    }
    if let Some(recovery) = &views.recovery_controls {
        let visibility = if app.pending_turn && app.job.is_none() {
            0
        } else {
            8
        };
        env.call_method(
            recovery.as_obj(),
            "setVisibility",
            "(I)V",
            &[JValue::Int(visibility)],
        )?;
    }
    if follow {
        if let Some(transcript) = &views.transcript {
            let content = format!("{}{}", app.transcript, app.current);
            let content = if content.is_empty() {
                "Envie uma tarefa ou abra uma conversa em Projetos."
            } else {
                &content
            };
            ui::text(env, transcript.as_obj(), "setText", content)?;
        }
        if let Some(approval) = &views.approval {
            ui::text(
                env,
                approval.as_obj(),
                "setText",
                app.approval.as_deref().unwrap_or_default(),
            )?;
        }
        if let Some(scroll) = views
            .transcript_scroll
            .as_ref()
            .filter(|_| app.approval.is_none())
        {
            env.call_method(
                views.activity.as_obj(),
                "follow",
                "(Landroid/view/View;)V",
                &[JValue::Object(scroll.as_obj())],
            )?;
        }
    }
    Ok(())
}

fn pick(env: &mut JNIEnv, app: &App, operation: i32) -> Result<(), String> {
    let views = app.views.as_ref().ok_or("Interface indisponível.")?;
    env.call_method(
        views.activity.as_obj(),
        "pickDocument",
        "(I)V",
        &[JValue::Int(operation)],
    )
    .map(|_| ())
    .map_err(|error| error.to_string())
}

fn export(env: &mut JNIEnv, app: &App, markdown: bool) -> Result<(), String> {
    let bytes = app.library.export(markdown)?;
    let array = env
        .byte_array_from_slice(&bytes)
        .map_err(|error| error.to_string())?;
    let array = JObject::from(array);
    let views = app.views.as_ref().ok_or("Interface indisponível.")?;
    env.call_method(
        views.activity.as_obj(),
        "saveDocument",
        "([BZ)V",
        &[JValue::Object(&array), JValue::Bool(u8::from(markdown))],
    )
    .map(|_| ())
    .map_err(|error| error.to_string())
}

fn handle(env: &mut JNIEnv, app: &mut App, action: i32) -> Result<bool, String> {
    match action {
        CHAT | PROJECTS | FILES | SETTINGS => {
            if app.screen == Screen::Chat {
                app.draft = app.read(env, 0).unwrap_or_default();
            }
            app.screen = match action {
                CHAT => Screen::Chat,
                PROJECTS => Screen::Projects,
                FILES => Screen::Files,
                _ => Screen::Settings,
            };
            if action == SETTINGS {
                app.start_catalog(false)?;
            }
        }
        SELECT_EFFORT => {
            if app.screen == Screen::Chat {
                app.draft = app.read(env, 0).unwrap_or_default();
            }
            if app.screen == Screen::Settings {
                app.save_settings(env)?;
            }
            app.effort_from = app.screen;
            app.screen = Screen::Effort;
            app.start_catalog(false)?;
        }
        BACK_FROM_EFFORT => app.screen = app.effort_from,
        SEND => {
            app.submit(env, false)?;
            return Ok(false);
        }
        RESUME => {
            app.submit(env, true)?;
            return Ok(false);
        }
        DISMISS_TURN => {
            app.require_idle()?;
            app.confirm_dismiss = !app.confirm_dismiss;
        }
        CONFIRM_DISMISS => {
            app.require_idle()?;
            if !app.confirm_dismiss {
                return Ok(false);
            }
            TurnJournal::dismiss(&app.library.session_path())?;
            app.restore()?;
            app.notice = "Pendência encerrada.".into();
        }
        CHECKS => {
            app.draft = app.read(env, 0).unwrap_or_default();
            app.screen = Screen::Checks;
            app.load_checks()?;
        }
        STOP => {
            if let Some(job) = &app.job {
                job.cancel.store(true, Ordering::Relaxed);
                let _ = job.decision.try_send(Decision::Deny);
                app.notice = "Interrupção solicitada…".into();
            }
            app.approval = None;
            return Ok(false);
        }
        APPROVE | DENY => {
            if app.approval.is_some() {
                if let Some(job) = &app.job {
                    job.decision
                        .try_send(if action == APPROVE {
                            Decision::Approve
                        } else {
                            Decision::Deny
                        })
                        .map_err(|_| "A solicitação já expirou.")?;
                }
                app.approval = None;
            }
            return Ok(false);
        }
        NEW_PROJECT | NEW_CHAT => {
            app.require_idle()?;
            let name = app.read(env, 0)?;
            if action == NEW_PROJECT {
                app.library.create_project(&name)?;
                app.directory = ".".into();
            } else {
                let project = app.library.active().project.clone();
                app.library.new_conversation(&project, &name)?;
            }
            app.draft.clear();
            app.file_results = None;
            app.restore()?;
            app.screen = Screen::Chat;
        }
        SAVE_PROVIDER | TOGGLE_TOOLS => {
            app.save_settings(env)?;
            if action == TOGGLE_TOOLS {
                app.preferences.tools = !app.preferences.tools;
                app.store_preferences()?;
            }
            app.notice = "Preferências salvas.".into();
            app.start_catalog(false)?;
        }
        LOAD_MODELS => {
            app.save_settings(env)?;
            app.start_catalog(true)?;
            return Ok(true);
        }
        MODEL_MORE | SEARCH_MODELS => {
            if action == SEARCH_MODELS {
                app.model_query = app.read(env, 6)?.trim().to_owned();
                app.model_page = 0;
            } else {
                let pages = matching_models(&app.models, &app.model_query)
                    .len()
                    .div_ceil(20)
                    .max(1);
                app.model_page = (app.model_page + 1) % pages;
            }
            if let Some(views) = &mut app.views {
                update_catalog(env, views, &app.models, &app.model_query, app.model_page)
                    .map_err(|error| error.to_string())?;
            }
            return Ok(false);
        }
        MEMORY => {
            let views = app.views.as_ref().ok_or("Interface indisponível.")?;
            env.call_method(views.activity.as_obj(), "memory", "()V", &[])
                .map_err(|error| error.to_string())?;
            return Ok(false);
        }
        IMPORT_PROJECT | EXPORT_PROJECT => {
            app.require_idle()?;
            let views = app.views.as_ref().ok_or("Interface indisponível.")?;
            env.call_method(
                views.activity.as_obj(),
                "chooseProjectArchive",
                "(I)V",
                &[JValue::Int(action)],
            )
            .map_err(|error| error.to_string())?;
            app.archive_selection = Some(action);
            app.notice = "Aguardando o arquivo de projeto…".into();
            return Ok(false);
        }
        IMPORT_CHAT | IMPORT_FILE => {
            app.require_idle()?;
            pick(env, app, action)?;
            return Ok(false);
        }
        EXPORT_JSON | EXPORT_MD => {
            export(env, app, action == EXPORT_MD)?;
            return Ok(false);
        }
        OPEN_FILE | CREATE_FILE | CREATE_DIR => {
            app.require_idle()?;
            let name = app.read(env, 0)?;
            if name.trim().is_empty() {
                return Err("Informe um caminho relativo.".into());
            }
            let path = app.directory.join(name.trim());
            let path = path.to_str().ok_or("Caminho inválido.")?;
            if action == CREATE_DIR {
                app.workspace()?.create_directory(path)?;
            } else {
                app.open_file(path, action == CREATE_FILE)?;
            }
        }
        UP_DIR => {
            app.directory.pop();
            if app.directory.as_os_str().is_empty() {
                app.directory.push(".");
            }
            app.file_results = None;
        }
        FIND_FILES => {
            app.require_idle()?;
            app.file_query = app.read(env, 0)?;
            let result = app
                .workspace()?
                .search(&app.directory.to_string_lossy(), &app.file_query)?;
            let mut lines = Vec::new();
            for entry in result["matches"].as_array().into_iter().flatten() {
                lines.push(format!(
                    "{}:{}\n{}",
                    entry["path"].as_str().unwrap_or_default(),
                    entry["line"],
                    entry["text"].as_str().unwrap_or_default()
                ));
            }
            if lines.is_empty() {
                lines.push("Nenhuma ocorrência.".into());
            }
            if result["truncated"] == true {
                lines.push("Busca limitada. Refine o texto ou a pasta.".into());
            }
            app.file_results = Some(lines.join("\n\n"));
        }
        OPEN_OUTLINE => {
            let draft = app.read(env, 0)?;
            if let Some(editor) = &mut app.editor {
                editor.text = draft;
            }
            app.load_outline(0)?;
            app.screen = Screen::Outline;
        }
        NEXT_OUTLINE => {
            let offset = app
                .outline
                .as_ref()
                .and_then(|result| result.as_ref().ok())
                .and_then(|outline| outline["next_offset"].as_u64())
                .ok_or("Não há próxima página.")? as usize;
            app.load_outline(offset)?;
        }
        BACK_TO_EDITOR => app.screen = Screen::Editor,
        CHECKPOINTS => {
            app.require_idle()?;
            app.restore_id = None;
            app.screen = Screen::Checkpoints;
        }
        RESTORE => {
            app.require_idle()?;
            let id = app.restore_id.as_ref().ok_or("Selecione um checkpoint.")?;
            let restored = app.workspace()?.restore_checkpoint(id)?;
            app.restore_id = None;
            app.notice = format!("{restored} arquivo(s) restaurado(s).");
        }
        SAVE_FILE => {
            app.edit_save(env)?;
            return Ok(false);
        }
        id if id >= DYNAMIC => {
            if app.catalog_running.is_some() && app.screen == Screen::Settings {
                return Ok(false);
            }
            app.dynamic(env, id)?;
        }
        _ => return Ok(false),
    }
    Ok(true)
}

#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeCreate(
    mut env: JNIEnv,
    activity: JObject,
    path: JString,
) {
    let result = (|| -> Result<(), String> {
        let path: String = env
            .get_string(&path)
            .map_err(|error| error.to_string())?
            .into();
        let mut state = APP
            .get_or_init(|| Mutex::new(None))
            .lock()
            .unwrap_or_else(|error| error.into_inner());
        if state.is_none() {
            *state = Some(App::open(path.into())?);
        }
        render(&mut env, &activity, state.as_mut().unwrap()).map_err(|error| error.to_string())
    })();
    if let Err(error) = result {
        show_native_error(&mut env, &activity, &error);
    }
}

#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeAction(
    mut env: JNIEnv,
    activity: JObject,
    action: jint,
) {
    with_app(|app| {
        let result = match handle(&mut env, app, action) {
            Ok(true) => render(&mut env, &activity, app),
            Ok(false) => refresh(
                &mut env,
                app,
                matches!(action, SEND | RESUME | APPROVE | DENY | STOP),
            ),
            Err(error) => {
                app.notice = error;
                refresh(&mut env, app, false)
            }
        };
        if let Err(error) = result {
            show_native_error(&mut env, &activity, &error.to_string());
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativePoll(
    mut env: JNIEnv,
    activity: JObject,
) -> jboolean {
    with_app(|app| {
        let mut changed = false;
        let mut rebuild = false;
        for _ in 0..64 {
            let Ok(message) = app.inbox.try_recv() else {
                break;
            };
            changed = true;
            match message {
                Message::Catalog(revision, result) => {
                    app.catalog_running = None;
                    if revision != app.catalog_revision {
                        if app.screen == Screen::Settings {
                            if let Err(error) = app.start_catalog(false) {
                                app.notice = error;
                            }
                        }
                        continue;
                    }
                    match result {
                        Ok(models) => {
                            app.models = models;
                            app.model_page = 0;
                            rebuild |= app.screen == Screen::Effort;
                            if app.screen == Screen::Settings {
                                app.notice = format!(
                                    "{} modelos retornados pelo provedor.",
                                    app.models.len()
                                );
                                if let Some(views) = &mut app.views {
                                    if let Err(error) = update_catalog(
                                        &mut env,
                                        views,
                                        &app.models,
                                        &app.model_query,
                                        0,
                                    ) {
                                        app.notice = error.to_string();
                                    }
                                }
                            }
                        }
                        Err(error) if app.screen == Screen::Settings => app.notice = error,
                        Err(_) => {}
                    }
                }
                Message::Checks(project, result) => {
                    if project == app.library.active().project {
                        app.checks_loading = false;
                        app.checks = Some(result);
                        rebuild |= app.screen == Screen::Checks;
                    }
                }
                Message::Outline {
                    project,
                    path,
                    result,
                } => {
                    if project == app.library.active().project {
                        app.outline_loading = false;
                        if app
                            .editor
                            .as_ref()
                            .is_some_and(|editor| editor.path == path)
                        {
                            app.outline = Some(result);
                            rebuild |= app.screen == Screen::Outline;
                        }
                    }
                }
                Message::Archive(result) => {
                    app.archive_selection = None;
                    match result {
                        Ok(ArchiveResult::Imported(name, tree)) => {
                            let files = tree.stats.files;
                            let result = app
                                .library
                                .register_archive(&name, tree)
                                .and_then(|_| app.restore());
                            match result {
                                Ok(()) => {
                                    app.screen = Screen::Projects;
                                    app.directory = ".".into();
                                    app.file_results = None;
                                    app.editor = None;
                                    app.draft.clear();
                                    app.notice = format!("Projeto importado. {files} arquivo(s).");
                                    rebuild = true;
                                }
                                Err(error) => app.notice = error,
                            }
                        }
                        Ok(ArchiveResult::Exported(stats)) => {
                            app.notice = format!(
                                "Projeto exportado. {} arquivo(s), {} KiB.",
                                stats.files,
                                stats.bytes.div_ceil(1024)
                            );
                        }
                        Ok(ArchiveResult::Cancelled) => {
                            app.notice = "Transferência cancelada.".into()
                        }
                        Err(error) => app.notice = error,
                    }
                }
                Message::Engine(Event::Delta(text)) => {
                    append_tail(&mut app.current, &text, 24 * 1024)
                }
                Message::Engine(Event::State(text)) => app.notice = text,
                Message::Engine(Event::Result(text)) => {
                    append_tail(&mut app.current, &format!("\n\n{text}\n\n"), 24 * 1024)
                }
                Message::Engine(Event::Approval(text)) => {
                    app.notice =
                        "Operação aguardando autorização. Confira os argumentos no Chat.".into();
                    app.approval = Some(format!(
                        "Operação aguardando autorização
{text}"
                    ));
                    if app.screen == Screen::Chat {
                        app.draft = app.read(&mut env, 0).unwrap_or_default();
                    }
                    rebuild |= app.screen == Screen::Chat;
                }
                Message::Engine(Event::Finished(text) | Event::Error(text)) => {
                    append_tail(&mut app.transcript, &app.current, 32 * 1024);
                    append_tail(&mut app.transcript, &format!("\n\n{text}\n\n"), 32 * 1024);
                    app.current.clear();
                    app.notice = text;
                    app.approval = None;
                    app.job = None;
                    app.pending_turn = TurnJournal::pending(&app.library.session_path());
                    if app.screen == Screen::Checks {
                        if let Err(error) = app.load_checks() {
                            app.notice = error;
                        }
                    }
                }
            }
        }
        let result = if rebuild {
            render(&mut env, &activity, app)
        } else if changed {
            refresh(&mut env, app, true)
        } else {
            Ok(())
        };
        if let Err(error) = result {
            show_native_error(&mut env, &activity, &error.to_string());
        }
        u8::from(
            app.catalog_running.is_some()
                || app.checks_loading
                || app.outline_loading
                || app.archive_selection.is_some()
                || (app.job.is_some() && app.approval.is_none()),
        )
    })
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeImport(
    mut env: JNIEnv,
    activity: JObject,
    operation: jint,
    name: JString,
    bytes: JByteArray,
) {
    with_app(|app| {
        let result = (|| -> Result<(), String> {
            app.require_idle()?;
            let name: String = env
                .get_string(&name)
                .map_err(|error| error.to_string())?
                .into();
            let bytes = env
                .convert_byte_array(&bytes)
                .map_err(|error| error.to_string())?;
            if operation == IMPORT_CHAT {
                app.library.import(&bytes, &name)?;
                app.draft.clear();
                app.restore()?;
                app.screen = Screen::Chat;
            } else if operation == IMPORT_FILE {
                let leaf = Path::new(&name)
                    .file_name()
                    .and_then(|path| path.to_str())
                    .ok_or("Nome inválido.")?;
                let path = app.directory.join(leaf);
                app.workspace()?
                    .import_file(&path.to_string_lossy(), &bytes)?;
                app.screen = Screen::Files;
            }
            app.notice = "Importação concluída.".into();
            Ok(())
        })();
        if let Err(error) = result {
            app.notice = error;
        }
        if let Err(error) = render(&mut env, &activity, app) {
            show_native_error(&mut env, &activity, &error.to_string());
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeArchive(
    mut env: JNIEnv,
    _: JObject,
    operation: jint,
    name: JString,
    descriptor: jint,
) {
    // ParcelFileDescriptor.detachFd transfers ownership even when the selection expired.
    let file = (descriptor >= 0).then(|| unsafe { File::from_raw_fd(descriptor) });
    let name: String = env.get_string(&name).map(Into::into).unwrap_or_default();
    with_app(|app| {
        if app.archive_selection != Some(operation) {
            return;
        }
        let Some(file) = file else {
            let result = if name.is_empty() {
                Ok(ArchiveResult::Cancelled)
            } else {
                Err(name)
            };
            let _ = app.outbox.try_send(Message::Archive(result));
            return;
        };
        let root = app.home.clone();
        let workspace = app.library.workspace_path();
        let sender = app.outbox.clone();
        let transfer = std::thread::Builder::new()
            .name("oc-project-archive".into())
            .stack_size(512 * 1024)
            .spawn(move || {
                let result = if operation == IMPORT_PROJECT {
                    let title = name.strip_suffix(".tar").unwrap_or(&name).to_owned();
                    archive::import(&root, file).map(|tree| ArchiveResult::Imported(title, tree))
                } else {
                    Workspace::open(&workspace)
                        .and_then(|workspace| workspace.export_archive(&file))
                        .map(ArchiveResult::Exported)
                        .map_err(|error| {
                            format!("O arquivo exportado pode estar incompleto. {error}")
                        })
                };
                let _ = sender.send(Message::Archive(result));
            });
        if let Err(error) = transfer {
            app.archive_selection = None;
            app.notice = error.to_string();
        }
    });
}

#[no_mangle]
pub extern "system" fn Java_ai_opencode_rust_MainActivity_nativeDestroy(_: JNIEnv, _: JObject) {
    with_app(|app| {
        app.views = None;
    });
}
