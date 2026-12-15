use serde_json::{Map, Value};

const MAX_BYTES: usize = 32 * 1024;
const MAX_DETAILS: usize = 64;
const FIELDS: [&str; 3] = ["reasoning_content", "reasoning", "reasoning_details"];

/// Provider-owned continuation data for the current tool loop.
#[derive(Default)]
pub(crate) struct Continuation {
    fields: Map<String, Value>,
    received_bytes: usize,
}

impl Continuation {
    pub fn read_delta(&mut self, delta: &Value) -> Result<(), String> {
        for key in FIELDS {
            let Some(value) = delta.get(key).filter(|value| !value.is_null()) else {
                continue;
            };
            self.received_bytes += serde_json::to_vec(value)
                .map_err(|_| "Bloco de continuidade inválido.")?
                .len();
            if self.received_bytes > MAX_BYTES {
                return Err("A continuidade do provedor excedeu o limite local de 32 KiB.".into());
            }
            if key == "reasoning_details" {
                let fragments = value.as_array().ok_or("Bloco de continuidade inválido.")?;
                let blocks = self
                    .fields
                    .entry(key)
                    .or_insert_with(|| Value::Array(Vec::new()));
                let blocks = blocks
                    .as_array_mut()
                    .ok_or("Bloco de continuidade inválido.")?;
                for fragment in fragments {
                    join_block(blocks, fragment)?;
                }
            } else {
                let fragment = value.as_str().ok_or("Bloco de continuidade inválido.")?;
                let buffer = self
                    .fields
                    .entry(key)
                    .or_insert_with(|| Value::String(String::new()));
                push_fragment(buffer, fragment)?;
            }
        }
        Ok(())
    }

    pub fn attach(self, assistant: &mut Map<String, Value>) {
        // Structured detail blocks carry the signature or opaque token. When supplied,
        // avoid sending both representations of the same reasoning to the provider.
        if let Some(details) = self
            .fields
            .get("reasoning_details")
            .filter(|details| details.as_array().is_some_and(|blocks| !blocks.is_empty()))
        {
            assistant.insert("reasoning_details".into(), details.clone());
        } else if let Some((key, value)) = FIELDS[..2].iter().find_map(|key| {
            self.fields
                .get(*key)
                .filter(|value| value.as_str().is_some_and(|text| !text.is_empty()))
                .map(|value| (*key, value))
        }) {
            assistant.insert(key.into(), value.clone());
        }
    }
}

fn push_fragment(value: &mut Value, fragment: &str) -> Result<(), String> {
    let Value::String(value) = value else {
        return Err("O provedor mudou o tipo de um bloco de continuidade.".into());
    };
    value.push_str(fragment);
    Ok(())
}

fn join_block(blocks: &mut Vec<Value>, fragment: &Value) -> Result<(), String> {
    let parts = fragment
        .as_object()
        .ok_or("Bloco de continuidade inválido.")?;
    let index = parts.get("index").and_then(Value::as_u64);
    let id = parts.get("id").and_then(Value::as_str);
    let same_block = |existing: &Value| match (index, existing["index"].as_u64()) {
        (Some(index), Some(existing_index)) => index == existing_index,
        _ => id.is_some() && id == existing["id"].as_str(),
    };
    if let Some(block) = blocks.iter_mut().find(|existing| same_block(existing)) {
        let block = block
            .as_object_mut()
            .ok_or("Bloco de continuidade inválido.")?;
        for (key, value) in parts {
            match block.get_mut(key) {
                Some(_) if value.is_null() => {}
                Some(previous) if previous.is_null() => *previous = value.clone(),
                Some(previous)
                    if matches!(key.as_str(), "text" | "summary" | "data" | "signature") =>
                {
                    push_fragment(
                        previous,
                        value.as_str().ok_or("Bloco de continuidade inválido.")?,
                    )?;
                }
                Some(previous) if previous != value => {
                    return Err("O provedor mudou a identidade de um bloco de continuidade.".into());
                }
                Some(_) => {}
                None => {
                    block.insert(key.clone(), value.clone());
                }
            }
        }
    } else {
        if blocks.len() >= MAX_DETAILS {
            return Err("O provedor enviou mais de 64 blocos de continuidade.".into());
        }
        blocks.push(fragment.clone());
    }
    Ok(())
}

pub(crate) fn clear_from_history(turn: &mut [Value]) {
    for message in turn {
        if let Some(message) = message.as_object_mut() {
            for field in FIELDS {
                message.remove(field);
            }
        }
    }
}
