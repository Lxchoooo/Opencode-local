use crate::clipped;
use serde::Deserialize;
use std::{
    io::{BufReader, Read},
    time::Duration,
};
use url::Url;

pub const OPENROUTER: &str = "https://openrouter.ai/api/v1";
pub const ZEN: &str = "https://opencode.ai/zen/v1";
pub const OPENAI: &str = "https://api.openai.com/v1";
pub const MODEL_LIMIT: usize = 2000;

pub(crate) fn endpoint(value: &str) -> Result<Url, String> {
    let url = Url::parse(value).map_err(|_| "Endereço do provedor inválido.")?;
    if url.scheme() != "https"
        || url.host_str().is_none()
        || !url.username().is_empty()
        || url.password().is_some()
        || url.query().is_some()
        || url.fragment().is_some()
    {
        return Err("Use uma URL HTTPS sem credenciais, consulta ou fragmento.".into());
    }
    Ok(url)
}

pub(crate) fn client() -> ureq::Agent {
    ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(30))
        .timeout_write(Duration::from_secs(30))
        .timeout(Duration::from_secs(90))
        .redirects(0)
        .build()
}

pub(crate) fn network_error(error: ureq::Error) -> String {
    match error {
        ureq::Error::Status(code, response) => {
            let retry = response
                .header("Retry-After")
                .map(|value| clipped(value, 64));
            match retry {
                Some(value) => format!("O provedor retornou HTTP {code} (Retry-After: {value})."),
                None => format!("O provedor retornou HTTP {code}."),
            }
        }
        ureq::Error::Transport(_) => "Falha de transporte ou tempo limite no provedor.".into(),
    }
}

#[derive(Debug, Clone)]
pub struct Model {
    pub id: String,
    pub name: String,
    pub canonical_id: Option<String>,
    pub context: Option<u64>,
    pub tools: Option<bool>,
    pub image_input: Option<bool>,
    pub reasoning_efforts: Vec<String>,
    pub free_text: Option<bool>,
    pub chat_compatible: Option<bool>,
    pub required_api: Option<String>,
    pub(crate) zen_chat_effort: bool,
    pub(crate) openrouter_chat_effort: bool,
}

#[derive(Deserialize)]
struct ModelCatalog {
    data: Vec<CatalogEntry>,
}

#[derive(Deserialize)]
struct CatalogEntry {
    id: String,
    name: Option<String>,
    canonical_id: Option<String>,
    #[serde(rename = "type")]
    kind: Option<String>,
    context_length: Option<u64>,
    pricing: Option<RouterPricing>,
    supported_parameters: Option<Vec<String>>,
    reasoning_options: Option<Vec<RouterReasoningOption>>,
    architecture: Option<RouterArchitecture>,
    modalities: Option<ZenModalities>,
    capabilities: Option<ZenCapabilities>,
    limit: Option<ZenLimit>,
    cost: Option<ZenCost>,
    api: Option<std::collections::HashMap<String, ZenApi>>,
    recommended_api: Option<String>,
}

#[derive(Deserialize)]
struct RouterReasoningOption {
    values: Option<Vec<Option<String>>>,
}

#[derive(Deserialize)]
struct ZenApi {
    sdk: Option<ZenSdk>,
}

#[derive(Deserialize)]
struct ZenSdk {
    opencodeai: Option<String>,
}

#[derive(Deserialize)]
struct RouterArchitecture {
    input_modalities: Option<Vec<String>>,
    output_modalities: Option<Vec<String>>,
}

#[derive(Deserialize)]
struct RouterPricing {
    prompt: Option<String>,
    completion: Option<String>,
    request: Option<String>,
}

#[derive(Deserialize)]
struct ZenModalities {
    input: Option<Vec<String>>,
}

#[derive(Deserialize)]
struct ZenCapabilities {
    tools: Option<ZenTools>,
    reasoning: Option<ZenReasoning>,
}

#[derive(Deserialize)]
struct ZenTools {
    supported: Option<bool>,
}

#[derive(Deserialize)]
struct ZenReasoning {
    effort: Option<Vec<String>>,
}

#[derive(Deserialize)]
struct ZenLimit {
    context: Option<u64>,
}

#[derive(Deserialize)]
struct ZenCost {
    text: Option<ZenTextCost>,
}

#[derive(Deserialize)]
struct ZenTextCost {
    input: Option<ZenPrice>,
    output: Option<ZenPrice>,
}

#[derive(Deserialize)]
struct ZenPrice {
    price: Option<f64>,
}

fn nonempty(value: Option<String>, limit: usize) -> Option<String> {
    value
        .filter(|value| !value.trim().is_empty())
        .map(|value| clipped(&value, limit))
}

impl CatalogEntry {
    fn into_model(self) -> Option<Model> {
        if self.id.trim().is_empty() || self.id.len() > 512 || self.id.chars().any(char::is_control)
        {
            return None;
        }
        let tools = self
            .capabilities
            .as_ref()
            .and_then(|value| value.tools.as_ref())
            .and_then(|value| value.supported)
            .or_else(|| {
                self.supported_parameters
                    .as_ref()
                    .map(|parameters| parameters.iter().any(|value| value == "tools"))
            });
        let zen_chat_effort = self
            .api
            .as_ref()
            .and_then(|apis| apis.get("chat-completions"))
            .and_then(|api| api.sdk.as_ref())
            .and_then(|sdk| sdk.opencodeai.as_deref())
            == Some("@opencode/ai/providers/openai-compatible");
        let openrouter_chat_effort = self
            .supported_parameters
            .as_ref()
            .is_some_and(|parameters| parameters.iter().any(|parameter| parameter == "reasoning"))
            && self.reasoning_options.is_some();
        let zen_efforts = self
            .capabilities
            .and_then(|value| value.reasoning)
            .and_then(|value| value.effort);
        let router_efforts = || {
            self.reasoning_options
                .unwrap_or_default()
                .into_iter()
                .flat_map(|option| option.values.into_iter().flatten().flatten())
                .filter(|effort| {
                    matches!(
                        effort.as_str(),
                        "none" | "minimal" | "low" | "medium" | "high" | "xhigh"
                    )
                })
                .collect()
        };
        let mut reasoning_efforts = Vec::new();
        for effort in zen_efforts
            .unwrap_or_else(router_efforts)
            .into_iter()
            .filter(|effort| {
                !effort.is_empty()
                    && effort.len() <= 24
                    && effort
                        .bytes()
                        .all(|byte| byte.is_ascii_alphanumeric() || byte == b'-')
            })
            .take(12)
        {
            if !reasoning_efforts.contains(&effort) {
                reasoning_efforts.push(effort);
            }
        }
        let image_input = self
            .modalities
            .and_then(|value| value.input)
            .or_else(|| {
                self.architecture
                    .as_ref()
                    .and_then(|value| value.input_modalities.clone())
            })
            .map(|modalities| {
                modalities
                    .iter()
                    .any(|value| value == "image" || value.starts_with("image/"))
            });
        let chat_compatible = self
            .kind
            .as_ref()
            .map(|kind| {
                kind == "chat"
                    && self
                        .api
                        .as_ref()
                        .map_or(true, |apis| apis.contains_key("chat-completions"))
            })
            .or_else(|| {
                self.architecture
                    .and_then(|value| value.output_modalities)
                    .map(|modalities| modalities.iter().any(|value| value == "text"))
            });
        let free_text = self
            .pricing
            .as_ref()
            .and_then(|price| {
                let prompt: f64 = price.prompt.as_deref()?.parse().ok()?;
                let completion: f64 = price.completion.as_deref()?.parse().ok()?;
                let request: f64 = price.request.as_deref().unwrap_or("0").parse().ok()?;
                Some(prompt == 0.0 && completion == 0.0 && request == 0.0)
            })
            .or_else(|| {
                let price = self.cost?.text?;
                Some(price.input?.price? == 0.0 && price.output?.price? == 0.0)
            });
        Some(Model {
            name: nonempty(self.name, 120).unwrap_or_else(|| self.id.clone()),
            id: self.id,
            canonical_id: nonempty(self.canonical_id, 140),
            context: self
                .limit
                .and_then(|value| value.context)
                .or(self.context_length)
                .filter(|value| *value > 0),
            tools,
            image_input,
            reasoning_efforts,
            free_text,
            chat_compatible,
            required_api: nonempty(self.recommended_api.or(self.kind), 40),
            zen_chat_effort,
            openrouter_chat_effort,
        })
    }
}

fn parse_catalog(reader: impl Read) -> Result<Vec<Model>, String> {
    const LIMIT: u64 = 2 * 1024 * 1024;
    let mut reader = BufReader::with_capacity(8192, reader.take(LIMIT + 1));
    let decoded: Result<ModelCatalog, _> = serde_json::from_reader(&mut reader);
    if reader.get_ref().limit() == 0 {
        return Err("O catálogo excede 2 MiB. Informe o ID do modelo manualmente.".into());
    }
    let mut models: Vec<Model> = decoded
        .map_err(|_| "Catálogo inválido.")?
        .data
        .into_iter()
        .filter_map(CatalogEntry::into_model)
        .take(MODEL_LIMIT)
        .collect();
    models.sort_unstable_by(|left, right| left.id.cmp(&right.id));
    models.dedup_by(|left, right| left.id == right.id);
    Ok(models)
}

pub fn models(address: &str, key: &str) -> Result<Vec<Model>, String> {
    let base = endpoint(address)?;
    let path = if base.host_str() == Some("openrouter.ai") && !key.is_empty() {
        "models/user"
    } else {
        "models"
    };
    let mut request = client().get(&format!("{}/{path}", base.as_str().trim_end_matches('/')));
    if !key.is_empty() {
        request = request.set("Authorization", &format!("Bearer {key}"));
    }
    let response = request.call().map_err(network_error)?;
    parse_catalog(response.into_reader())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_metadata_from_both_real_catalog_formats() {
        let json = br#"{"data":[
            {"id":"deepseek-v4.1-flash-free","type":"chat","canonical_id":"deepseek/deepseek-v4.1-flash-1017","limit":{"context":200000},"modalities":{"input":["text","image/png"]},"capabilities":{"tools":{"supported":true},"reasoning":{"effort":["low","high","max"]}},"api":{"chat-completions":{"sdk":{"opencodeai":"@opencode/ai/providers/openai-compatible"}}},"cost":{"text":{"input":{"price":0},"output":{"price":0}}}},
            {"id":"z-ai/glm-5.3:free","context_length":1048576,"architecture":{"input_modalities":["text"],"output_modalities":["text"]},"supported_parameters":["tools","reasoning_effort"],"pricing":{"prompt":"0","completion":"0"}},
            {"id":"claude-example","type":"chat","api":{"messages":{}},"recommended_api":"messages"},
            {"id":"embedding-example","type":"embedding"},
            {"id":"unknown"}
        ]}"#;
        let models = parse_catalog(&json[..]).unwrap();
        let deepseek = &models[1];
        assert_eq!(
            deepseek.canonical_id.as_deref(),
            Some("deepseek/deepseek-v4.1-flash-1017")
        );
        assert_eq!(deepseek.context, Some(200_000));
        assert_eq!(deepseek.reasoning_efforts, ["low", "high", "max"]);
        assert_eq!(deepseek.image_input, Some(true));
        assert_eq!(deepseek.tools, Some(true));
        assert_eq!(deepseek.free_text, Some(true));
        assert_eq!(deepseek.chat_compatible, Some(true));
        let preference = crate::effort::Preference::Native {
            endpoint: ZEN.into(),
            model: deepseek.id.clone(),
            level: "max".into(),
        };
        let zen_effort =
            crate::effort::Effort::resolve(&preference, ZEN, &deepseek.id, Some(deepseek));
        assert_eq!(zen_effort.native_level(), Some("max"));
        let mut body = serde_json::json!({"model":deepseek.id});
        zen_effort.apply(ZEN, &mut body);
        assert_eq!(body["reasoning_effort"], "max");
        let fallback =
            crate::effort::Effort::resolve(&preference, ZEN, "other-model", Some(deepseek));
        assert_eq!(fallback.native_level(), None);
        let glm = &models[4];
        assert_eq!(glm.free_text, Some(true));
        assert_eq!(glm.tools, Some(true));
        assert_eq!(glm.chat_compatible, Some(true));
        assert!(glm.reasoning_efforts.is_empty());
        assert_eq!(models[0].chat_compatible, Some(false));
        assert_eq!(models[2].chat_compatible, Some(false));
        assert_eq!(models[3].chat_compatible, None);
    }

    #[test]
    fn rejects_an_oversize_catalog_even_with_valid_json_prefix() {
        let response = std::io::Cursor::new(br#"{"data":[]}"#)
            .chain(std::io::repeat(b' ').take(2 * 1024 * 1024));
        assert!(parse_catalog(response).unwrap_err().contains("2 MiB"));
    }
    #[test]
    #[ignore = "queries public catalogs of external providers"]
    fn reads_live_zen_and_openrouter_catalogs() {
        for endpoint in [ZEN, OPENROUTER] {
            let catalog = models(endpoint, "").unwrap();
            assert!(!catalog.is_empty(), "{endpoint}");
            assert!(
                catalog
                    .iter()
                    .any(|model| model.chat_compatible == Some(true)),
                "{endpoint}"
            );
            let announced = catalog
                .iter()
                .filter(|model| model.free_text == Some(true))
                .count();
            println!(
                "{endpoint}: {} announced models, {announced} with zero text prices",
                catalog.len()
            );
            for model in catalog.iter().filter(|model| {
                matches!(
                    model.id.as_str(),
                    "deepseek-v4.1-flash-free" | "z-ai/glm-5.3:free" | "~z-ai/glm-latest:free"
                )
            }) {
                println!(
                    "{} · canonical={:?}, available={:?}, context={:?}, free_text={:?}",
                    model.id,
                    model.canonical_id,
                    model.chat_compatible,
                    model.context,
                    model.free_text
                );
            }
        }
    }

    #[test]
    fn provider_address_disallows_user_info_and_queries() {
        for address in [
            "http://example.com",
            "https://u:p@example.com/v1",
            "https://example.com/v1?secret=x",
            "https://example.com/v1#x",
        ] {
            assert!(super::endpoint(address).is_err(), "{address}");
        }
        assert!(super::endpoint(super::OPENROUTER).is_ok());
    }
}

pub fn validate_endpoint(value: &str) -> Result<(), String> {
    endpoint(value).map(|_| ())
}
