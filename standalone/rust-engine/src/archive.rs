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
