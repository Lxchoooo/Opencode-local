use crate::{clipped, digest, relative, Workspace};
use serde::Serialize;
use serde_json::{json, Value};
use std::{
    path::Path,
    sync::atomic::{AtomicBool, Ordering},
    time::{Duration, Instant},
};
use tree_sitter::{Language, Node, ParseOptions, Parser};

const FILE_LIMIT: usize = 192 * 1024;
const ITEM_LIMIT: usize = 40;
const NODE_LIMIT: usize = 80_000;

#[derive(Serialize)]
struct Item {
    #[serde(rename = "type")]
    kind: &'static str,
    name: String,
    line: usize,
    end_line: usize,
    byte_column: usize,
}

impl Workspace {
    pub fn outline(&self, path: &str, offset: usize, cancel: &AtomicBool) -> Result<Value, String> {
        let relative_path = relative(path)?;
        let file = self
            .dir
            .metadata(relative_path)
            .map_err(|error| error.to_string())?;
        if !file.is_file() || file.len() > FILE_LIMIT as u64 {
            return Err("A análise sintática aceita arquivos de até 192 KiB.".into());
        }
        let bytes = self.bytes(relative_path)?;
        let content =
            std::str::from_utf8(&bytes).map_err(|_| "A análise sintática exige UTF-8.")?;
        analyze(relative_path, content, offset, cancel)
    }
}

fn grammar(path: &Path) -> Option<(&'static str, Language)> {
    Some(match path.extension()?.to_str()? {
        "js" | "cjs" | "mjs" | "jsx" => ("JavaScript", tree_sitter_javascript::LANGUAGE.into()),
        "ts" | "cts" | "mts" => (
            "TypeScript",
            tree_sitter_typescript::LANGUAGE_TYPESCRIPT.into(),
        ),
        "tsx" => ("TSX", tree_sitter_typescript::LANGUAGE_TSX.into()),
        "java" => ("Java", tree_sitter_java::LANGUAGE.into()),
        "kt" | "kts" => ("Kotlin", tree_sitter_kotlin_ng::LANGUAGE.into()),
        "py" => ("Python", tree_sitter_python::LANGUAGE.into()),
        "rs" => ("Rust", tree_sitter_rust::LANGUAGE.into()),
        _ => return None,
    })
}

fn analyze(path: &Path, source: &str, offset: usize, cancel: &AtomicBool) -> Result<Value, String> {
    if source.len() > FILE_LIMIT {
        return Err("A análise sintática aceita arquivos de até 192 KiB.".into());
    }
    let (name, language) =
        grammar(path).ok_or("Linguagem sintática não suportada para esta extensão.")?;
    let deadline = Instant::now() + Duration::from_millis(500);
    let stopped = || cancel.load(Ordering::Relaxed) || Instant::now() >= deadline;
    if stopped() {
        return Err("Análise sintática interrompida.".into());
    }
    let mut parser = Parser::new();
    parser
        .set_language(&language)
        .map_err(|error| error.to_string())?;
    let mut interrupt = |_: &tree_sitter::ParseState| stopped();
    let options = ParseOptions::new().progress_callback(&mut interrupt);
    let mut feed = |position, _| source.as_bytes().get(position..).unwrap_or_default();
    let tree = parser
        .parse_with_options(&mut feed, None, Some(options))
        .ok_or("Análise sintática interrompida ou acima de 500 ms.")?;
    let root = tree.root_node();
    let mut cursor = root.walk();
    let mut items = Vec::new();
    let mut visited = 0usize;
    let mut found = 0usize;
    let mut truncated = false;
    'walk: loop {
        if stopped() || visited >= NODE_LIMIT {
            truncated = true;
            break;
        }
        visited += 1;
        let node = cursor.node();
        if let Some(item) = item(node, source) {
            if found >= offset {
                if items.len() == ITEM_LIMIT {
                    truncated = true;
                    break;
                }
                items.push(item);
            }
            found += 1;
        }
        if cursor.goto_first_child() {
            continue;
        }
        loop {
            if cursor.goto_next_sibling() {
                continue 'walk;
            }
            if !cursor.goto_parent() {
                break 'walk;
            }
        }
    }
    let next = if truncated && !items.is_empty() {
        Some(offset + items.len())
    } else {
        None
    };
    Ok(json!({
        "path":path,"language":name,"analysis":"syntax","sha256":digest(source.as_bytes()),
        "has_parse_errors":root.has_error(),"items":items,"offset":offset,"next_offset":next,
        "truncated":truncated,"column_unit":"utf8_bytes"
    }))
}

fn item(node: Node<'_>, source: &str) -> Option<Item> {
    let from = node.start_position();
    let to = node.end_position();
    let (kind, name) = if node.is_error() || node.is_missing() {
        (
            "parse_error",
            if node.is_missing() {
                node.kind()
            } else {
                "Erro de sintaxe"
            },
        )
    } else {
        let category = match node.kind() {
            "function_item"
            | "function_definition"
            | "function_declaration"
            | "generator_function_declaration"
            | "method_declaration"
            | "method_definition"
            | "constructor_declaration" => "function",
            "class_definition"
            | "class_declaration"
            | "abstract_class_declaration"
            | "object_declaration"
            | "interface_declaration"
            | "struct_item"
            | "enum_item"
            | "enum_declaration"
            | "trait_item"
            | "record_declaration" => "type",
            "type_item" | "type_alias_declaration" | "type_alias" => "type_alias",
            "mod_item" => "module",
            "impl_item" => "implementation",
            "const_item" | "static_item" => "constant",
            "variable_declaration" | "variable_declarator" => "variable",
            "import"
            | "import_statement"
            | "import_from_statement"
            | "import_declaration"
            | "use_declaration" => "import",
            _ => return None,
        };
        let name = if category == "import" {
            node.utf8_text(source.as_bytes()).ok()?.trim()
        } else {
            node.child_by_field_name("name")
                .or_else(|| {
                    node.child_by_field_name("type")
                        .filter(|_| node.kind() == "impl_item")
                })
                .or_else(|| {
                    if node.kind() != "variable_declaration" {
                        return None;
                    }
                    let mut cursor = node.walk();
                    let identifier = node
                        .named_children(&mut cursor)
                        .find(|child| child.kind() == "identifier");
                    identifier
                })?
                .utf8_text(source.as_bytes())
                .ok()?
        };
        (category, name)
    };
    Some(Item {
        kind,
        name: clipped(name, 160),
        line: from.row + 1,
        end_line: to.row + usize::from(to.column > 0 || to.row == from.row),
        byte_column: from.column + 1,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reports_real_declarations_in_all_six_language_families() {
        for (path, snippet, symbol) in [
            ("main.js", "function calculate() { return 1; }", "calculate"),
            (
                "main.ts",
                "function calculate(): number { return 1; }",
                "calculate",
            ),
            (
                "Main.java",
                "class Main { int calculate() { return 1; } }",
                "calculate",
            ),
            ("Main.kt", "fun calculate(): Int = 1", "calculate"),
            ("main.py", "def calculate():\n    return 1\n", "calculate"),
            ("main.rs", "fn calculate() -> i32 { 1 }", "calculate"),
        ] {
            let result = analyze(Path::new(path), snippet, 0, &AtomicBool::new(false)).unwrap();
            assert_eq!(result["analysis"], "syntax");
            assert!(
                !result["has_parse_errors"].as_bool().unwrap(),
                "{path}: {result}"
            );
            assert!(
                result["items"]
                    .as_array()
                    .unwrap()
                    .iter()
                    .any(|item| item["name"] == symbol && item["line"] == 1),
                "{path}: {result}"
            );
        }
    }

    #[test]
    fn incomplete_source_reports_parse_errors_and_pagination_is_explicit() {
        let cancel = AtomicBool::new(false);
        assert_eq!(
            analyze(Path::new("main.rs"), "fn incomplete(", 0, &cancel).unwrap()
                ["has_parse_errors"],
            true
        );
        let source: String = (0..52)
            .map(|index| format!("fn item_{index}() {{}}\n"))
            .collect();
        let first = analyze(Path::new("main.rs"), &source, 0, &cancel).unwrap();
        assert_eq!(first["items"].as_array().unwrap().len(), 40);
        assert_eq!(first["next_offset"], 40);
        let second = analyze(Path::new("main.rs"), &source, 40, &cancel).unwrap();
        assert_eq!(second["items"][0]["name"], "item_40");
        assert_eq!(second["next_offset"], Value::Null);
    }
}
