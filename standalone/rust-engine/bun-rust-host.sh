#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"/../..
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
engine=standalone/rust-engine
java -cp "$KOTLIN_JARS/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect \
  -classpath "$KOTLIN_JARS/kotlin-stdlib.jar:$ANDROID_JAR" -d "$out/test.jar" \
  app/src/androidTestRustCheckpoint/kotlin/ai/opencode/app/local/BunRoundTrip.kt \
  app/src/rustCheckpoint/kotlin/ai/opencode/app/local/RustMockEngine.kt "$engine/BunRustHost.kt"
timeout 180 java -cp "$out/test.jar:$KOTLIN_JARS/kotlin-stdlib.jar:$KOTLIN_JARS/json.jar" \
  ai.opencode.app.local.BunRustHostKt "$OPENCODE_TEST_BUN_NATIVE" "$engine/target/debug/local-engine"
