# Works around a native crash in JIT-compiled OkHttp hostname parsing by keeping the IDN table out of that method.
-keep,allowobfuscation class okhttp3.internal.idn.** { <fields>; <methods>; }

-keep class io.github.muntashirakon.crypto.spake2.Spake2Context { *; }

# AndroidJUnitRunner shares this dependency with the target. Keep it when instrumenting the minified standalone variant.
-keep class androidx.tracing.** { *; }
-keep class ai.opencode.app.local.ChatShellService { *; }
