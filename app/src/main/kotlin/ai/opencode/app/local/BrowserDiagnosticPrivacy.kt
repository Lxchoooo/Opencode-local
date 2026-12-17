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
