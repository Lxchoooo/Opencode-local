use crate::{clipped, Config};
use serde_json::Value;
use std::{io::Read, time::Duration};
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
    pub tools: Option<bool>,
}

pub fn models(config: &Config) -> Result<Vec<Model>, String> {
    let base = endpoint(&config.endpoint)?;
    let path = if base.host_str() == Some("openrouter.ai") && !config.key.is_empty() {
        "models/user"
    } else {
        "models"
    };
    let mut request = client().get(&format!("{}/{path}", base.as_str().trim_end_matches('/')));
    if !config.key.is_empty() {
        request = request.set("Authorization", &format!("Bearer {}", config.key));
    }
    let response = request.call().map_err(network_error)?;
    const LIMIT: usize = 2 * 1024 * 1024;
    let mut bytes = Vec::new();
    response
        .into_reader()
        .take((LIMIT + 1) as u64)
        .read_to_end(&mut bytes)
        .map_err(|error| error.to_string())?;
    if bytes.len() > LIMIT {
        return Err("O catálogo excede 2 MiB. Informe o ID do modelo manualmente.".into());
    }
    let value: Value = serde_json::from_slice(&bytes).map_err(|_| "Catálogo inválido.")?;
    let entries = value["data"]
        .as_array()
        .ok_or("O provedor não retornou uma lista de modelos.")?;
    let mut models: Vec<Model> = entries
        .iter()
        .filter_map(|entry| {
            let id = entry["id"].as_str()?;
            if id.is_empty() || id.len() > 512 {
                return None;
            }
            let tools = entry["supported_parameters"]
                .as_array()
                .map(|parameters| parameters.iter().any(|parameter| parameter == "tools"));
            Some(Model {
                id: id.to_owned(),
                name: clipped(entry["name"].as_str().unwrap_or(id), 120),
                tools,
            })
        })
        .take(MODEL_LIMIT)
        .collect();
    models.sort_unstable_by(|left, right| left.id.cmp(&right.id));
    models.dedup_by(|left, right| left.id == right.id);
    Ok(models)
}

#[cfg(test)]
mod tests {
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
