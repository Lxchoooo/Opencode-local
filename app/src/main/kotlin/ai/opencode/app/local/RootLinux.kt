package ai.opencode.app.local

import org.json.JSONObject

internal object RootLinux {
    const val PREFIX = "linux-root "
    // The Android shell receives three literals. Only the chroot shell interprets the last one.
    fun invocation(binary: String, installation: String, command: String): String {
        require(binary.startsWith("/") && binary.endsWith("/liboct_chroot.so"))
        require(installation.matches(Regex("[a-f0-9]{32}")))
        require(command.isNotBlank() && command.length <= 4096 && '\u0000' !in command)
        fun quote(input: String) = "'" + input.replace("'", "'\\''") + "'"
        val args = mutableListOf(binary, installation, command)
        // Android's normal app resolver is available even on ROMs where su lacks netd access.
        if ("apk " in command && "--no-network" !in command) {
            val addresses = runCatching { java.net.InetAddress.getAllByName("dl-cdn.alpinelinux.org").toList() }.getOrDefault(emptyList())
            (addresses.firstOrNull { it is java.net.Inet4Address } ?: addresses.firstOrNull())?.hostAddress
                ?.takeIf { it.matches(Regex("[0-9a-fA-F:.]{2,45}")) }?.let { args.add(it) }
        }
        return "exec " + args.joinToString(" ") { quote(it) }
    }

    const val DIAGNOSTIC = "set -e; test \"\$(id -u)\" = 0; test \"\$OC_LINUX_MODE\" = chroot; " +
        "echo Alpine \$(cat /etc/alpine-release); " +
        "if head -n 1 /proc/stat >/dev/null 2>&1; then echo 'CPU disponível'; else echo 'Leitura de /proc/stat bloqueada'; fi; " +
        "if command -v htop >/dev/null; then htop --version; else echo 'htop ainda não instalado neste ambiente'; fi"

    fun describe(raw: String): String {
        val result = runCatching { JSONObject(raw) }.getOrNull()
            ?: return "Teste não concluído. " + raw.take(240)
        val output = result.optString("output").trim().take(420)
        return if (result.optBoolean("ok") && result.optInt("uid", -1) == 0 &&
            result.optInt("exit", -1) == 0 && result.optString("route") == "linux_root" &&
            output.lineSequence().any { it.startsWith("Alpine ") }) {
            "Linux com root verificado · UID 0\n$output"
        } else {
            "Linux com root indisponível. " + output.ifEmpty { "Confira a autorização do gerenciador de root." }
        }
    }
}
