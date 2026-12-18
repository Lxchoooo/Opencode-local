"""Run Kotlin JUnit against the local executable and a disposable migrated session."""
from contextlib import closing
import os
from pathlib import Path
import sqlite3
import subprocess
import tempfile
from migrate import migrate, digest

here = Path(__file__).resolve().parent
app = here.parents[1] / "app/src"
sources = sorted((app / "rustCheckpoint").rglob("*.kt"))
sources += list((here.parents[1] / "feature/session/src/main").rglob("Rust*.kt"))
sources += list((app / "testRustCheckpoint").rglob("RustCheckpointAdapterTests.kt"))
with tempfile.TemporaryDirectory() as tmp:
    root = Path(tmp)
    db = root / "fixture.sqlite"
    dest = root / "out"
    with closing(sqlite3.connect(db)) as conn:
        conn.executescript("""
            CREATE TABLE session_v2(id TEXT PRIMARY KEY,metadata TEXT);
            CREATE TABLE session_message(id TEXT,session_id TEXT,seq INTEGER,type TEXT,data TEXT);
            CREATE TABLE session_part(message_id TEXT,session_id TEXT,ordinal INTEGER,data TEXT);
            INSERT INTO session_v2 VALUES('fixture','{}');
            INSERT INTO session_message VALUES('m1','fixture',1,'user','{"text":"/counter"}');
        """)
    key = digest(db)
    migrate(db, dest, key)
    before = digest(dest / "archive-v1.sqlite")
    jars = Path(os.environ["KOTLIN_JARS"])
    tests = root / "tests.jar"
    compile_cp = os.pathsep.join([str(jars / "kotlin-stdlib.jar"), str(jars / "junit.jar"), os.environ["ANDROID_JAR"]])
    subprocess.run(["java", "-cp", str(jars / "*"), "org.jetbrains.kotlin.cli.jvm.K2JVMCompiler",
                    "-no-stdlib", "-no-reflect", "-classpath", compile_cp, "-d", tests, *sources], check=True)
    runtime = os.pathsep.join(str(j) for j in (tests, jars / "json.jar", jars / "kotlin-stdlib.jar",
                                               jars / "junit.jar", jars / "hamcrest-core.jar"))
    subprocess.run(["java", "-cp", runtime, "org.junit.runner.JUnitCore",
                    "ai.opencode.app.local.RustCheckpointAdapterTests"], check=True, timeout=90,
                   env=dict(os.environ, OPENCODE_TEST_MOCK_BINARY=str(here / "target/debug/local-engine"),
                            OPENCODE_TEST_ARCHIVE=str(dest)))
    assert digest(db) == key == digest(dest / "backup.sqlite")
    assert before == digest(dest / "archive-v1.sqlite")
