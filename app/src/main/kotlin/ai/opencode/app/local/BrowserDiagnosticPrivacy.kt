package ai.opencode.app.local

import java.net.URI
import java.util.Locale

internal object BrowserDiagnosticPrivacy {
    private const val unknownError = "Falha no navegador; confira a aba e tente novamente"
    private val httpStatus = Regex("HTTP [1-5][0-9]{2}")
    private val safeErrors = setOf(
        "Aguarde as transferências antes de fechar o navegador",
        "A página ainda não disponibilizou o DOM",
        "A operação do navegador excedeu o tempo limite",
        "Ação de aba inválida",
        "Autorize JavaScript do agente nas permissões deste site no navegador",
        "Controle manual ativo",
        "Controle manual ativo; somente o usuário pode fechar o navegador",
        "Elemento fora da área visível",
        "Elemento não encontrado ou fora da página",
        "Elemento não encontrado ou inválido; use browser_upload para arquivos",
        "Feche uma aba antes de abrir outra",
        "Ferramenta de navegador desconhecida",
        "Já há 3 downloads em andamento; aguarde uma transferência terminar",
        "Não foi possível codificar a screenshot",
        "Não foi possível iniciar o navegador",
        "Navegador fechado para liberar memória",
        "Navegador interrompido; arquivos do projeto foram preservados",
        "Navegador não está aberto",
        "O arquivo deve estar no projeto e ter até 1 GiB",
        "O site não abriu um seletor de arquivo; inspecione a página e tente novamente",
        "Redirecionamento inválido ou excessivo",
        "Transferência interrompida; arquivo parcial preservado no projeto",
        "Use uma URL HTTPS válida",
        "Você assumiu o controle manual; devolva o controle à IA no navegador para continuar",
        unknownError,
    )

    const val pageContext = 256
    private const val hidden = "[redacted]"
    private val credentials = listOf(
        Regex("""(?im)\b(?:set-cookie|cookie|proxy-authorization|authorization)["']?[ \t]*:[ \t]*([^\r\n]+)"""),
        Regex("""(?i)\b(?:password|passwd|senha|client[-_ ]secret|secret|api[-_ ]?key|access[-_ ]token|refresh[-_ ]token|session[-_ ]token|id[-_ ]token|token)["']?[ \t]*[:=][ \t]*("[^"\r\n]*"|'[^'\r\n]*'|[^\s&,;}<>"']+)"""),
        Regex("""(?i)\bbearer[ \t]+([A-Z0-9_.~+/-]{8,}={0,2})"""),
        Regex("""\b(eyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}\.[A-Za-z0-9_-]{6,}|(?:gh[pousr]_|github_pat_|sk_live_|sk_test_|sk-proj-)[A-Za-z0-9_-]{12,})\b"""),
    )
    private val urls = Regex("""(?i)\bhttps?://[^\s<>"']+""")

    /**
     * Best-effort common credential masking. Ranges are from the source text,
     * not the redacted output, so paging preserves the original offsets.
     */
    fun pageText(value: String, start: Int = 0, length: Int = value.length): String {
        val begin = start.coerceIn(0, value.length)
        val end = begin + length.coerceIn(0, value.length - begin)
        if (begin == end) return ""
        // A match can begin before the requested page. Keep only intersecting spans.
        val spans = buildList {
            for (pattern in credentials) {
                for (match in pattern.findAll(value)) {
                    if (match.range.first >= end) break
                    val range = match.groups[1]?.range ?: continue
                    if (range.last >= begin && range.first < end) add(range)
                }
            }
            for (match in urls.findAll(value)) {
                if (match.range.first >= end) break
                if (match.range.last < begin) continue
                val url = match.value
                if ('?' in url || '#' in url || '@' in url.substringAfter("://").substringBefore('/')) {
                    add(match.range)
                }
            }
        }
        return buildString {
            var cursor = begin
            for (span in spans.sortedWith(compareBy<IntRange> { it.first }.thenByDescending { it.last })) {
                if (span.last < cursor || span.first >= end) continue
                if (span.first >= cursor) {
                    append(value, cursor, span.first)
                    append(hidden)
                } else if (cursor == begin) {
                    append(hidden)
                }
                cursor = minOf(span.last + 1, end)
            }
            append(value, cursor, end)
        }
    }

    fun permissionMatches(expectedId: String, currentId: String, requestedOrigin: String, activeUrl: String): Boolean {
        val origin = originOnly(activeUrl)
        return expectedId.isNotEmpty() && expectedId == currentId &&
            origin.isNotEmpty() && origin != "about:blank" && origin == originOnly(requestedOrigin)
    }

    fun originOnly(value: String): String {
        if (value == "about:blank") return value
        if (value.length > 8192) return ""
        val uri = runCatching { URI(value) }.getOrNull() ?: return ""
        val host = uri.host?.lowercase(Locale.ROOT) ?: return ""
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return ""
        if (uri.rawUserInfo != null || uri.port !in -1..65535 || uri.port == 0) return ""
        if (scheme != "https" && !(scheme == "http" && host in setOf("localhost", "127.0.0.1", "[::1]"))) return ""
        val defaultPort = if (scheme == "https") 443 else 80
        val port = uri.port.takeIf { it != -1 && it != defaultPort }
        return "$scheme://$host" + (port?.let { ":$it" } ?: "")
    }

    fun errorText(message: String?): String =
        message?.takeIf { it in safeErrors || httpStatus.matches(it) } ?: unknownError
}
