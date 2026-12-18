#!/usr/bin/env bash
# Linux host only. Requires a prebuilt target/debug/local-engine.
set -euo pipefail
cd "$(dirname "$0")"/../..
engine=$PWD/standalone/rust-engine
: "${KOTLIN_JARS:?Kotlin compiler directory}" "${ANDROID_JAR:?Android SDK android.jar}"
r=$(mktemp -d)
trap 'rm -rf "$r"' EXIT
cp "$engine/panel-deps.gradle" "$r/build.gradle"
touch "$r/settings.gradle"
"${GRADLE:-gradle}" -p "$r" deps sdkFixtures
for a in "$r"/libs/*.aar; do unzip -p "$a" classes.jar >"${a%.aar}.jar"; done
classpath="$KOTLIN_JARS/kotlin-stdlib.jar:$ANDROID_JAR"
for jar in "$r"/libs/*.jar; do classpath="$classpath:$jar"; done
mapfile -t sources < <(find app/src/rustCheckpoint -name '*.kt')
java -cp "$KOTLIN_JARS/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
    -classpath "$classpath" -d "$r/panel.jar" "${sources[@]}" \
    app/src/androidTestRustCheckpoint/kotlin/ai/opencode/app/local/Bun{ReturnUi,RoundTrip}.kt \
    feature/session/src/main/kotlin/ai/opencode/feature/session/Rust{ComposerDraft,SessionPanel}.kt "$engine/PanelSmoke.kt"
if [[ ${PANEL_RESOURCES:-0} == 1 ]]; then bash "$engine/panel-resources.sh" "$r"; fi
export PANEL_ARCHIVE="$r/archive"
PYTHONPATH="$engine" python3 -B - <<'PYTHON'
import os, sqlite3
from pathlib import Path
from contextlib import closing
from migrate import digest, migrate
dest = Path(os.environ["PANEL_ARCHIVE"])
db = dest.with_name("fixture.sqlite")
with closing(sqlite3.connect(db)) as conn:
    conn.executescript("""
        CREATE TABLE session_v2(id TEXT PRIMARY KEY,metadata TEXT);
        CREATE TABLE session_message(id TEXT,session_id TEXT,seq INTEGER,type TEXT,data TEXT);
        CREATE TABLE session_part(message_id TEXT,session_id TEXT,ordinal INTEGER,type TEXT,data TEXT);
        INSERT INTO session_v2 VALUES('origin','{}');
        INSERT INTO session_message VALUES('m1','origin',1,'user','{"text":"sample"}');
        INSERT INTO session_message VALUES('m2','origin',2,'tool','{"text":"/counter"}');
    """)
migrate(db, dest, digest(db))
PYTHON
OPENCODE_TEST_MOCK_BINARY="$engine/target/debug/local-engine" java -Drobolectric.offline=true \
    -Drobolectric.dependency.dir="$r/sdk" -cp "$r:$r/panel.jar:$KOTLIN_JARS/kotlin-stdlib.jar:$r/libs/*:$ANDROID_JAR" \
    org.junit.runner.JUnitCore ai.opencode.app.local.PanelSmoke
