use crate::provider::{Model, OPENROUTER, ZEN};
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};

#[derive(Clone, Copy, PartialEq, Eq, Default, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Depth {
    Reduced,
    #[default]
    Standard,
    Expanded,
}

impl Depth {
    pub const ALL: [Self; 3] = [Self::Reduced, Self::Standard, Self::Expanded];

    pub fn label(self) -> &'static str {
        match self {
            Self::Reduced => "Reduzido",
            Self::Standard => "Padrão",
            Self::Expanded => "Ampliado",
        }
    }

    pub(crate) fn rounds(self) -> usize {
        match self {
            Self::Reduced => 8,
            Self::Standard => 12,
            Self::Expanded => 18,
        }
    }
}

#[derive(Clone, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "snake_case")]
pub enum Preference {
    Operational(Depth),
    Native {
        endpoint: String,
        model: String,
        level: String,
    },
}

impl Default for Preference {
    fn default() -> Self {
        Self::Operational(Depth::Standard)
    }
}

#[derive(Default)]
pub struct Effort {
    pub depth: Depth,
    native: Option<(Transport, String)>,
}

#[derive(Clone, Copy)]
enum Transport {
    ZenCompatibleChat,
    OpenRouterChat,
}

impl Effort {
    pub fn available<'a>(endpoint: &str, model: Option<&'a Model>) -> &'a [String] {
        let Some(model) = model else {
            return &[];
        };
        let supported_transport = match endpoint {
            ZEN => model.zen_chat_effort,
            OPENROUTER => model.openrouter_chat_effort,
            _ => false,
        };
        if supported_transport && model.chat_compatible == Some(true) {
            &model.reasoning_efforts
        } else {
            &[]
        }
    }

    pub fn resolve(
        preference: &Preference,
        endpoint: &str,
        model_id: &str,
        model: Option<&Model>,
    ) -> Self {
        match preference {
            Preference::Operational(depth) => Self {
                depth: *depth,
                native: None,
            },
            Preference::Native {
                endpoint: wanted_endpoint,
                model: wanted_model,
                level,
            } if wanted_endpoint == endpoint
                && wanted_model == model_id
                && Self::available(endpoint, model.filter(|model| model.id == model_id))
                    .contains(level) =>
            {
                let transport = if endpoint == ZEN {
                    Transport::ZenCompatibleChat
                } else {
                    Transport::OpenRouterChat
                };
                let depth = match level.as_str() {
                    "none" | "minimal" | "low" => Depth::Reduced,
                    "high" | "xhigh" | "max" => Depth::Expanded,
                    _ => Depth::Standard,
                };
                Self {
                    depth,
                    native: Some((transport, level.clone())),
                }
            }
            Preference::Native { .. } => Self::default(),
        }
    }

    pub fn native_level(&self) -> Option<&str> {
        self.native.as_ref().map(|(_, level)| level.as_str())
    }

    pub(crate) fn apply(&self, endpoint: &str, body: &mut Value) {
        match &self.native {
            Some((Transport::ZenCompatibleChat, level)) if endpoint == ZEN => {
                body["reasoning_effort"] = json!(level)
            }
            Some((Transport::OpenRouterChat, level)) if endpoint == OPENROUTER => {
                body["reasoning"] = json!({"effort":level})
            }
            _ => {}
        }
    }
}
