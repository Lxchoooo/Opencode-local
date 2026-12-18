//! Read-only v1 transcripts. No archive row is ever passed to the turn dispatcher.
use rusqlite::{Connection, OpenFlags, types::ValueRef};
use serde_json::{Value, json};
use std::path::Path;

type Result<T> = std::result::Result<T, Box<dyn std::error::Error + Send + Sync>>;

fn snapshot(path: &Path) -> Result<Connection> {
    if !path.symlink_metadata()?.is_file() {
        return Err("expected regular file".into());
    }
    let db = Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY)?;
    db.execute_batch("PRAGMA trusted_schema=OFF; PRAGMA query_only=ON; BEGIN")?;
    if db.query_row("PRAGMA integrity_check", [], |r| r.get::<_, String>(0))? != "ok"
        || db.prepare("PRAGMA foreign_key_check")?.exists([])?
    {
        return Err("integrity".into());
    }
    Ok(db)
}

pub fn open(dir: &Path) -> Result<Connection> {
    let db = snapshot(&dir.join("archive-v1.sqlite"))?;
    let source = snapshot(&dir.join("backup.sqlite"))?;
    let version: i64 = db.query_row("PRAGMA user_version", [], |row| row.get(0))?;
    let origin = "SELECT 1 FROM origin WHERE (SELECT count(*) FROM origin)=1
                  AND length(sha256)=64 AND sha256 NOT GLOB '*[^0-9a-f]*'";
    if version != 1 || !db.prepare(origin)?.exists([])? {
        return Err("archive version".into());
    }
    let table = "SELECT 1 FROM pragma_table_list WHERE schema='main' AND name=? AND type='table'";
    for (old, new, order) in [
        ("session_v2", "sessions", "id"),
        ("session_message", "messages", "session_id,seq"),
        ("session_part", "parts", "message_id,ordinal"),
    ] {
        for (conn, name) in [(&source, old), (&db, new)] {
            if !conn.prepare(table)?.exists([name])? {
                return Err("table".into());
            }
        }
        if db
            .prepare(&format!(
                "SELECT 1 FROM {new} GROUP BY {order} HAVING count(*)>1"
            ))?
            .exists([])?
        {
            return Err("duplicate".into());
        }
        let mut a = source.prepare(&format!("SELECT * FROM {old} ORDER BY {order}"))?;
        let mut b = db.prepare(&format!("SELECT * FROM {new} ORDER BY {order}"))?;
        if a.column_names() != b.column_names() {
            return Err("columns".into());
        }
        let columns = a.column_count();
        let mut left = a.query([])?;
        let mut right = b.query([])?;
        while let Some(row) = left.next()? {
            let other = right.next()?.ok_or("missing")?;
            for i in 0..columns {
                if row.get_ref(i)? != other.get_ref(i)? {
                    return Err("changed".into());
                }
            }
        }
        if right.next()?.is_some() {
            return Err("extra".into());
        }
    }
    for sql in [
        "SELECT 1 FROM sessions WHERE id IS NULL OR (metadata IS NOT NULL AND NOT json_valid(metadata))",
        "SELECT 1 FROM messages GROUP BY id HAVING count(*)>1",
        "SELECT 1 FROM messages m LEFT JOIN sessions s ON s.id=m.session_id
         WHERE s.id IS NULL OR m.id IS NULL OR typeof(m.seq)!='integer' OR m.data IS NULL OR NOT json_valid(m.data)",
        "SELECT 1 FROM parts p LEFT JOIN messages m ON m.id=p.message_id AND m.session_id=p.session_id
         WHERE m.id IS NULL OR typeof(p.ordinal)!='integer' OR p.data IS NULL OR NOT json_valid(p.data)",
    ] {
        if db.prepare(sql)?.exists([])? {
            return Err("invalid transcript".into());
        }
    }
    Ok(db)
}

pub fn page(db: &Connection, path: &str, offset: u32) -> Result<Value> {
    let segments: Vec<_> = path.split('/').collect();
    let (sql, id) = match segments.as_slice() {
        ["session"] => (
            "SELECT * FROM sessions WHERE ?1='' ORDER BY id LIMIT 33 OFFSET ?2",
            "",
        ),
        ["session", id, "message"] => (
            "SELECT * FROM messages WHERE session_id=?1 ORDER BY seq LIMIT 33 OFFSET ?2",
            *id,
        ),
        ["message", id, "part"] => (
            "SELECT * FROM parts WHERE message_id=?1 ORDER BY ordinal LIMIT 33 OFFSET ?2",
            *id,
        ),
        _ => return Err("route".into()),
    };
    let mut stmt = db.prepare(sql)?;
    let names = stmt
        .column_names()
        .into_iter()
        .map(String::from)
        .collect::<Vec<_>>();
    let mut rows = stmt.query(rusqlite::params![id, offset])?;
    let mut data = Vec::new();
    let mut remaining = 512 * 1024;
    let mut next = None;
    while let Some(row) = rows.next()? {
        let mut record = serde_json::Map::new();
        for (i, key) in names.iter().enumerate() {
            let value = match row.get_ref(i)? {
                ValueRef::Text(bytes) if bytes.len() <= 512 * 1024 => {
                    let text = std::str::from_utf8(bytes)?;
                    if key == "metadata" || key == "data" {
                        serde_json::from_str(text)?
                    } else {
                        json!(text)
                    }
                }
                ValueRef::Null => Value::Null,
                ValueRef::Integer(n) => json!(n),
                ValueRef::Real(n) => json!(n),
                _ => return Err("unsupported field".into()),
            };
            record.insert(key.clone(), value);
        }
        let bytes = serde_json::to_vec(&record)?.len();
        if bytes > remaining || data.len() == 32 {
            if data.is_empty() {
                return Err("record too large".into());
            }
            next = Some(offset.checked_add(data.len() as u32).ok_or("overflow")?);
            break;
        }
        remaining -= bytes;
        data.push(record);
    }
    Ok(json!({"data":data,"nextOffset":next,"readOnly":true}))
}

/// Only typed conversation text can cross the preview boundary. Read at most the
/// last 24 envelopes and eight text parts per assistant. Skip oversized entries
/// whole. Never reinterpret archived commands as tool or system messages.
pub fn context(store: &Connection, source: &str, digest: &str) -> rusqlite::Result<Value> {
    if !store
        .prepare("SELECT 1 FROM origin WHERE sha256=?")?
        .exists([digest])?
    {
        return Ok(Value::Null);
    }
    let has_type = store
        .prepare("SELECT 1 FROM pragma_table_info('messages') WHERE name='type'")?
        .exists([])?;
    let typed_parts = store
        .prepare("SELECT 1 FROM pragma_table_info('parts') WHERE name='type'")?
        .exists([])?;
    if !has_type {
        // A JSON field supplied by a message cannot establish its speaker.
        return Ok(Value::Null);
    }
    let mut stmt = store.prepare(
        "SELECT id,type,
        CASE WHEN length(CAST(data AS BLOB))<=65536 AND json_type(data,'$.text')='text'
             THEN json_extract(data,'$.text') END
        FROM messages WHERE session_id=? ORDER BY seq DESC LIMIT 24",
    )?;
    let mut rows = stmt.query([source])?;
    let mut entries = Vec::new();
    let mut total = 0;
    while let Some(row) = rows.next()? {
        let Some(role) = row.get::<_, Option<String>>(1)? else {
            continue;
        };
        if !matches!(role.as_str(), "user" | "assistant") {
            continue;
        }
        let id: String = row.get(0)?;
        if id.len() > 128 {
            continue;
        }
        let mut text = row.get::<_, Option<String>>(2)?.unwrap_or_default();
        if role == "assistant" && text.is_empty() && typed_parts {
            let mut parts = store.prepare(
                "SELECT json_extract(data,'$.text') FROM parts
                WHERE message_id=? AND session_id=? AND type='text'
                AND length(CAST(data AS BLOB))<=65536 AND json_type(data,'$.text')='text'
                ORDER BY ordinal LIMIT 8",
            )?;
            for part in parts.query_map([&id, source], |r| r.get::<_, String>(0))? {
                if !text.is_empty() {
                    text.push('\n')
                }
                text.push_str(&part?);
                if text.len() > 4096 {
                    break;
                }
            }
        }
        if text.trim().is_empty() || text.len() + total > 4096 {
            continue;
        }
        let entry = json!({"id":id,"role":role,"content":text});
        entries.push(entry);
        if json!(entries).to_string().len() > 6144 {
            entries.pop();
            continue;
        }
        total += text.len();
        if entries.len() == 6 {
            break;
        }
    }
    entries.reverse();
    Ok(json!({"source":source,"digest":digest,"bytes":total,"entries":entries}))
}
