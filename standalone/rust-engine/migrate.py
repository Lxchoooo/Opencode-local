"""Offline archival migration of a closed, synthetic OpenCode SQLite fixture."""
import argparse
import hashlib
import os
import shutil
import sqlite3
import tempfile
from contextlib import closing
from pathlib import Path

TABLES = {
    "session_v2": ("sessions", "id"),
    "session_message": ("messages", "session_id,seq"),
    "session_part": ("parts", "message_id,ordinal"),
}


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def readonly(path):
    db = sqlite3.connect(path.resolve().as_uri() + "?mode=ro&immutable=1", uri=True)
    db.execute("PRAGMA trusted_schema=OFF")
    return db


def check(db):
    if db.execute("PRAGMA integrity_check").fetchall() != [("ok",)] or db.execute("PRAGMA foreign_key_check").fetchone():
        raise ValueError("database integrity")


def preview(path):
    for suffix in ("-wal", "-journal", "-shm"):
        if Path(str(path) + suffix).exists():
            raise ValueError("closed standalone snapshot required")
    key = digest(path)
    with closing(readonly(path)) as db:
        check(db)
        counts = {}
        for table, (name, order) in TABLES.items():
            if db.execute("SELECT type FROM pragma_table_list WHERE name=?", (table,)).fetchone() != ("table",):
                raise ValueError("unsupported schema")
            if db.execute(f"SELECT 1 FROM {table} GROUP BY {order} HAVING count(*)>1 LIMIT 1").fetchone():
                raise ValueError("duplicate order")
            counts[name] = db.execute(f"SELECT count(*) FROM {table}").fetchone()[0]
        for query in [
            "SELECT id FROM session_v2 WHERE id IS NULL OR (metadata IS NOT NULL AND NOT json_valid(metadata))",
            "SELECT id FROM session_message GROUP BY id HAVING count(*)>1",
            """SELECT m.id FROM session_message m LEFT JOIN session_v2 s ON s.id=m.session_id
               WHERE s.id IS NULL OR m.id IS NULL OR typeof(seq)!='integer' OR data IS NULL OR NOT json_valid(data)""",
            """SELECT p.message_id FROM session_part p LEFT JOIN session_message m
               ON m.id=p.message_id AND m.session_id=p.session_id
               WHERE m.id IS NULL OR typeof(ordinal)!='integer' OR p.data IS NULL OR NOT json_valid(p.data)""",
        ]:
            if db.execute(query + " LIMIT 1").fetchone():
                raise ValueError("broken session record")
    if key != digest(path):
        raise ValueError("source changed")
    return key, counts


def verify(target, backup, key):
    if digest(backup) != key:
        raise ValueError("backup mismatch")
    with closing(readonly(target)) as db, closing(readonly(backup)) as src:
        check(db)
        if db.execute("PRAGMA user_version").fetchone() != (1,) or db.execute("SELECT * FROM origin").fetchall() != [(key,)]:
            raise ValueError("wrong archive")
        for table, (name, order) in TABLES.items():
            a = src.execute(f"SELECT * FROM {table} ORDER BY {order}")
            b = db.execute(f"SELECT * FROM {name} ORDER BY {order}")
            if a.description != b.description or any(row != b.fetchone() for row in a) or b.fetchone():
                raise ValueError("archive mismatch")


def migrate(path, dest, confirm):
    key, counts = preview(path)
    print("v1", counts, "SHA256", key, "Full backup and transcript archive in", dest)
    if confirm is None:
        return
    if key != confirm:
        raise ValueError("preview changed")
    dest.mkdir(mode=0o700, exist_ok=True)
    if dest.is_symlink() or dest.stat().st_mode & 0o077:
        raise ValueError("private output directory required")
    backup, target = dest / "backup.sqlite", dest / "archive-v1.sqlite"
    if backup.is_symlink() or target.is_symlink() or path.resolve() in (backup.resolve(), target.resolve()):
        raise ValueError("separate destination required")
    with tempfile.TemporaryDirectory(dir=dest) as stage:
        copy, out = Path(stage) / "copy", Path(stage) / "archive"
        if not backup.exists():
            shutil.copyfile(path, copy)
            if digest(copy) != key:
                raise ValueError("copy changed")
            with copy.open("rb") as f:
                os.fsync(f.fileno())
            os.link(copy, backup)
        if digest(backup) != key:
            raise ValueError("destination belongs to another snapshot")
        if target.exists():
            return verify(target, backup, key)
        with closing(sqlite3.connect(out, uri=True)) as db, db:
            db.execute("PRAGMA trusted_schema=OFF")
            db.execute("ATTACH ? AS old", (backup.resolve().as_uri() + "?mode=ro&immutable=1",))
            db.execute("BEGIN")
            db.execute("PRAGMA user_version=1")
            db.execute("CREATE TABLE origin(sha256 TEXT)")
            db.execute("INSERT INTO origin VALUES(?)", (key,))
            for table, (name, order) in TABLES.items():
                db.execute(f"CREATE TABLE {name} AS SELECT * FROM old.{table} ORDER BY {order}")
                db.execute(f"CREATE UNIQUE INDEX {name}_order ON {name}({order})")
        verify(out, backup, key)
        os.link(out, target)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixture", type=Path)
    parser.add_argument("destination", type=Path)
    parser.add_argument("--confirm-sha256")
    args = parser.parse_args()
    migrate(args.fixture, args.destination, args.confirm_sha256)
