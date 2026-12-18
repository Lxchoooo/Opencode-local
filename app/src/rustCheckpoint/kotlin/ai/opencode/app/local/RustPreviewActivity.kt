package ai.opencode.app.local

import ai.opencode.feature.session.RustComposerDraft
import ai.opencode.feature.session.RustSessionPanel
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.UUID
import java.util.concurrent.Executors
import org.json.JSONObject

/** Only registered in rustCheckpoint. The normal engine and its conversations remain independent. */
class RustPreviewActivity : Activity() {
    private lateinit var panel: RustPreviewPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        panel = RustPreviewPanel(this)
        setContentView(panel)
        val ticket = intent.getStringExtra(RustComposerDraft.Extra)
        intent.removeExtra(RustComposerDraft.Extra)
        panel.open(ticket, { startActivityForResult(it, 21) }, ::finish)
    }

    @Deprecated("Framework document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 21) panel.documents(data.takeIf { resultCode == RESULT_OK })
    }

    override fun onDestroy() {
        if (::panel.isInitialized) panel.close()
        super.onDestroy()
    }
}

/** Shared by Settings and the session composer. Closing this view stops only its own Rust child. */
class RustPreviewPanel @JvmOverloads constructor(
    context: android.content.Context,
    attrs: android.util.AttributeSet? = null,
) : RustSessionPanel(context, attrs) {
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var closed = false
    private var pickerGeneration: Int? = null
    private lateinit var pickDocuments: (Intent) -> Unit
    private fun runOnUiThread(block: () -> Unit) { main.post { if (!closed) block() } }
    private val io = Executors.newSingleThreadExecutor()
    private val streams = Executors.newSingleThreadExecutor()
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var scroll: ScrollView
    private var engine: RustMockEngine? = null
    internal val runningChild: Process? get() = engine?.process
    private var staged: RustArchiveImport? = null
    private var incoming: String? = null
    private var model = ""
    private var busy = false
        set(value) {
            field = value
            for (i in 0 until content.childCount) {
                val view = content.getChildAt(i)
                if (view is Button && view !is CheckBox) view.isEnabled = !value
            }
        }
    @Volatile private var generation = 0
    private val pt get() = resources.configuration.locales[0].language == "pt"
    private fun label(br: String, en: String) = if (pt) br else en
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()

    override fun open(ticket: String?, pick: (Intent) -> Unit, exit: () -> Unit) {
        check(!closed && childCount == 0)
        pickDocuments = pick
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setOnApplyWindowInsetsListener { view, insets ->
                val edges = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
                view.setPadding(edges.left + dp(16), edges.top, edges.right + dp(16), edges.bottom)
                insets
            }
        }
        status = TextView(context).apply {
            tag = "preview_status"
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, dp(10), 0, dp(10))
        }
        root.addView(status)
        content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(context).apply { addView(content) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(context).apply {
            tag = "preview_bun"
            text = label("Voltar ao Bun", "Return to Bun")
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { exit() }
        })
        addView(root)
        incoming = ticket?.let(RustComposerDraft::take)
        selection()
        if (ticket != null && incoming == null) {
            status.text = label("Rascunho expirado. Volte ao compositor.", "Draft expired. Return to the composer.")
        }
    }

    private fun page(title: String) {
        generation++
        content.removeAllViews()
        scroll.scrollTo(0, 0)
        status.text = title
    }

    private fun note(value: String) = TextView(context).apply {
        text = value
        setTextIsSelectable(true)
        setPadding(0, dp(8), 0, dp(8))
        content.addView(this)
    }

    private fun input(title: String) = EditText(context).apply {
        hint = title
        contentDescription = title
        minHeight = dp(48)
        content.addView(this)
    }

    private fun action(title: String, marker: String? = null, run: () -> Unit) = Button(context).apply {
        text = title
        tag = marker
        isAllCaps = false
        minHeight = dp(48)
        setOnClickListener { if (!busy) run() }
        content.addView(this)
    }

    private fun failure(error: Exception) {
        status.text = when {
            error is RustMockEngine.RequestFailure && error.status == 429 ->
                label("Limite ativo. Aguarde antes de enviar.", "Rate limit active. Wait before sending.")
            error is RustMockEngine.RequestFailure && error.status == 409 ->
                label("Operação em conflito. Reconecte para conferir.", "Conflicting operation. Reconnect to check.")
            staged == null && engine == null && error !is IllegalArgumentException ->
                label("Não foi possível abrir a prévia. Confira os arquivos de teste.", "Could not open preview. Check the test files.")
            error is IllegalArgumentException -> label("Revise os dados informados.", "Check the entered values.")
            else -> label("Falha. Confira o histórico antes de reenviar.", "Failed. Check history before sending again.")
        }
    }

    private fun <T> work(task: () -> T, done: (T) -> Unit) {
        if (busy || closed) return
        busy = true
        val current = generation
        status.text = label("Aguarde…", "Working…")
        io.execute {
            try {
                val value = task()
                runOnUiThread {
                    busy = false
                    if (generation == current && !closed) done(value)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    busy = false
                    if (generation == current && !closed) failure(error)
                }
            }
        }
    }

    private fun selection() {
        page(label("Bun · padrão", "Bun · default"))
        note(label("O Rust usa conversas separadas. Sair encerra a prévia. Nenhuma mensagem será reenviada ao Bun.",
            "Rust uses separate chats. Leaving stops the preview. No message is sent again to Bun."))
        if (!java.io.File(context.applicationInfo.nativeLibraryDir, "libocrustmock.so").canExecute()) {
            note(label("Esta versão não inclui o motor Rust de teste.", "This build does not include the test Rust engine."))
            return
        }
        if (incoming != null) {
            note(label("O rascunho original será mantido. Escolha o motor e a conversa para revisar antes de enviar.",
                "Your original draft will remain. Choose an engine and chat to review it before sending."))
        }
        val available = java.io.File(context.noBackupFilesDir, "session-archive-v1").isDirectory
        if (!available) {
            note(label("Apenas dados de teste. Escolha backup.sqlite e archive-v1.sqlite juntos. O backup contém o banco completo.",
                "Test data only. Select backup.sqlite and archive-v1.sqlite together. The backup contains the entire database."))
            action(label("Selecionar arquivo migrado", "Select migrated archive"), "preview_pick") {
                pickerGeneration = generation
                try {
                    pickDocuments(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        type = "*/*"
                        addCategory(Intent.CATEGORY_OPENABLE)
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                        putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                    })
                } catch (_: android.content.ActivityNotFoundException) {
                    pickerGeneration = null
                    status.text = label("Seletor de arquivos indisponível.", "File picker unavailable.")
                } catch (_: SecurityException) {
                    pickerGeneration = null
                    status.text = label("Acesso aos arquivos negado.", "File access denied.")
                }
            }
        }
        val archive = CheckBox(context).apply {
            tag = "preview_archive"
            isEnabled = available
            text = label("Abrir histórico migrado, somente leitura", "Open migrated history, read only")
            minHeight = dp(48)
            content.addView(this)
        }
        fun connect(provider: RustMockEngine.Loopback?) {
            val choice = RustMockEngine.Selection.Experimental(provider, archive.isChecked)
            work({
                val opened = checkNotNull(RustMockEngine.open(context.applicationContext, choice))
                engine = opened
                opened
            }) { opened ->
                model = provider?.let { "127.0.0.1:${it.port} · ${it.model}" } ?: label("Eco de teste", "Test echo")
                home(opened, choice.archive)
            }
        }
        action(label("Usar Rust com eco de teste", "Use Rust with test echo"), "preview_echo") { connect(null) }
        note(label("Opcional. Use apenas um servidor local de confiança. O texto enviado vai para a porta escolhida.",
            "Optional. Only use a trusted local server. Submitted text goes to the selected port."))
        val port = input(label("Porta em 127.0.0.1", "Port on 127.0.0.1")).apply { tag = "preview_port"; inputType = InputType.TYPE_CLASS_NUMBER }
        val name = input(label("Modelo local", "Local model")).apply { tag = "preview_model" }
        action(label("Usar Rust com provedor local", "Use Rust with local provider"), "preview_provider") {
            try {
                connect(RustMockEngine.Loopback(port.text.toString().toInt(), name.text.toString().trim()))
            } catch (e: IllegalArgumentException) { failure(e) }
        }
    }

    override fun documents(data: Intent?) {
        if (closed || pickerGeneration != generation) return
        pickerGeneration = null
        if (busy || data == null) return
        val clip = data.clipData
        if (clip == null || clip.itemCount != 2) {
            status.text = label("Escolha os dois arquivos juntos.", "Choose both files together.")
            return
        }
        work({
            val files = (0..1).associate { index ->
                val uri = requireNotNull(clip.getItemAt(index).uri)
                require(uri.scheme == "content")
                val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    check(it.moveToFirst())
                    it.getString(0)
                }
                requireNotNull(name) to uri
            }
            require(files.keys == RustArchiveImport.names)
            val binary = java.io.File(java.io.File(context.applicationInfo.nativeLibraryDir).canonicalFile, "libocrustmock.so")
            RustArchiveImport.stage(context.noBackupFilesDir.canonicalFile, binary) {
                requireNotNull(context.contentResolver.openInputStream(files.getValue(it)))
            }.also { staged = it }
        }) { draft ->
            page(label("Verificar cópia local", "Review local copy"))
            note(label("Conversas", "Chats") + " · " + draft.sessions)
            note(label("Mensagens", "Messages") + " · " + draft.messages)
            note("SHA-256\n" + draft.digest)
            action(label("Confirmar cópia privada", "Confirm private copy"), "preview_copy") {
                work({ draft.confirm(); staged = null }) { selection() }
            }
            action(label("Cancelar", "Cancel"), "preview_discard") {
                work({ draft.close(); staged = null }) { selection() }
            }
        }
    }

    private fun home(runtime: RustMockEngine, archived: Boolean) {
        page("Rust · $model")
        action(label("Nova conversa", "New chat"), "preview_new") {
            work({ runtime.createSession() }) { openChat(runtime, archived, it) }
        }
        if (archived) action(label("Histórico migrado", "Migrated history"), "preview_history") { history(runtime, 0) }
        action(label("Trocar motor ou modelo", "Change engine or model")) {
            work({ runtime.close(); engine = null }) { selection() }
        }
        action(label("Recarregar", "Refresh")) { home(runtime, archived) }
        work({ runtime.sessions() }) { list ->
            status.text = "Rust · $model"
            for (i in 0 until list.length()) {
                val item = list.getJSONObject(i)
                val id = item.getString("id")
                val source = if (item.isNull("source")) "" else "\n↳ " + item.getString("source")
                action(id + source) { openChat(runtime, archived, runtime.Chat(id)) }
            }
        }
    }

    private fun history(runtime: RustMockEngine, offset: Int, source: String? = null, message: String? = null) {
        page(label("Arquivo · somente leitura", "Archive · read only"))
        action(label("Conversas", "Chats")) { home(runtime, true) }
        if (source != null) {
            note(source)
            note(label("A nova conversa guarda a origem. Para compartilhar texto, revise e confirme em cada envio.",
                "The new chat records its origin. Review and confirm each time you share text."))
            action(label("Continuar em nova conversa Rust", "Continue in a new Rust chat"), "preview_continue") {
                work({ runtime.createSession(source) }) { openChat(runtime, true, it) }
            }
            if (message != null) action(label("Mensagens", "Messages")) { history(runtime, 0, source) }
        }
        work({
            when {
                message != null -> runtime.archiveParts(message, offset)
                source != null -> runtime.archiveMessages(source, offset)
                else -> runtime.archiveSessions(offset)
            }
        }) { result ->
            status.text = label("Arquivo · somente leitura", "Archive · read only")
            val data = result.getJSONArray("data")
            if (data.length() == 0) note(label("Nenhum registro", "No records"))
            for (i in 0 until data.length()) {
                val row = data.getJSONObject(i)
                val id = row.optString("id")
                when {
                    source == null -> action(row.optString("title").ifBlank { id }, "preview_source") { history(runtime, 0, id) }
                    else -> {
                        val value = row.optJSONObject("data")
                        note(value?.optString("text")?.takeIf { it.isNotBlank() } ?: row.optString("data"))
                        if (message == null) action(label("Ver partes", "View parts")) { history(runtime, 0, source, id) }
                    }
                }
            }
            if (!result.isNull("nextOffset")) action(label("Próxima página", "Next page")) {
                history(runtime, result.getInt("nextOffset"), source, message)
            }
        }
    }

    private fun openChat(runtime: RustMockEngine, archived: Boolean, chat: RustMockEngine.Chat, draft: String? = null) {
        page("Rust · $model")
        action(label("Conversas", "Chats")) { home(runtime, archived) }
        val initial = draft ?: incoming.orEmpty()
        incoming = null
        val composer = input(label("Mensagem", "Message")).apply { tag = "preview_prompt"; setText(initial) }
        fun refresh() = openChat(runtime, archived, chat, composer.text.toString())
        action(label("Reconectar sem reenviar", "Reconnect without resending"), "preview_reconnect") { refresh() }
        work({ chat.snapshot() }) { snapshot ->
            val pending = snapshot.getJSONArray("pending")
            status.text = "Rust · $model"
            val rows = snapshot.getJSONArray("data")
            note(chat.id)
            val active = (0 until rows.length()).map { rows.getJSONObject(it) }.firstOrNull { it.getString("state") == "streaming" }
            if (active == null) {
                val canReview = snapshot.optBoolean("canPreview")
                val sendTitle = if (canReview) label("Enviar sem histórico", "Send without history") else label("Enviar", "Send")
                action(sendTitle, "preview_send") {
                    val text = composer.text.toString()
                    val id = UUID.randomUUID().toString()
                    work({ chat.send(id, text) }) { openChat(runtime, archived, chat) }
                }
                if (canReview) {
                    val reviewTitle = if (snapshot.isNull("source")) {
                        label("Revisar contexto desta conversa", "Review this chat’s context")
                    } else label("Revisar contexto migrado", "Review migrated context")
                    action(reviewTitle, "preview_context") {
                        val text = composer.text.toString()
                        if (text.isBlank() || text.toByteArray().size > 4096 || text == "/counter" || text.startsWith("/validate-json ")) {
                            status.text = label("Use uma mensagem de texto de até 4.096 bytes.", "Enter a plain message up to 4,096 bytes.")
                        } else {
                            work({ chat.contextPreview() }) { preview ->
                                if (preview == null || preview.getJSONArray("entries").length() == 0) {
                                    status.text = label("Nenhum texto elegível. O histórico não foi enviado.", "No eligible text. History was not sent.")
                                } else {
                                    reviewContext(runtime, archived, chat, text, preview)
                                }
                            }
                        }
                    }
                }
            } else {
                action(label("Cancelar resposta", "Cancel response"), "preview_abort") {
                    work({ chat.cancel(active.getString("requestID")) }) { refresh() }
                }
            }
            for (i in 0 until pending.length()) {
                val approval = pending.getJSONObject(i)
                note(approval.getString("text"))
                val key = approval.getString("id")
                action(label("Permitir uma vez", "Allow once"), "preview_allow") { work({ chat.reply(key, true) }) { refresh() } }
                action(label("Negar", "Deny"), "preview_deny") { work({ chat.reply(key, false) }) { refresh() } }
                action(label("Cancelar pedido", "Cancel request"), "preview_cancel_request") {
                    work({ chat.cancel(approval.getString("requestID")) }) { refresh() }
                }
            }
            var live: TextView? = null
            for (i in rows.length() - 1 downTo 0) {
                val row = rows.getJSONObject(i)
                if (!row.isNull("contextIDs")) {
                    note(label("Contexto autorizado", "Approved context") + " · " + row.getString("contextIDs"))
                }
                note(row.getString("prompt"))
                val output = note(row.getString("text")).apply { tag = "preview_output" }
                if (row === active) live = output
                val error = when (row.optString("error")) {
                    "client_forbidden" -> label("403 · Cliente não autorizado", "403 · Unauthorized client")
                    "rate_limited" -> {
                        val time = row.optLong("retryAt")
                        val until = if (time in 1..Long.MAX_VALUE / 1000) java.util.Date(time * 1000).toString() else ""
                        label("429 · Limite atingido. ", "429 · Rate limited. ") + until
                    }
                    else -> when (row.getString("state")) {
                        "waiting" -> label("Aguardando autorização", "Waiting for approval")
                        "completed" -> label("Concluída", "Completed")
                        "streaming" -> label("Recebendo resposta…", "Receiving response…")
                        "cancelled" -> label("Cancelada", "Cancelled")
                        "denied" -> label("Permissão negada", "Permission denied")
                        else -> label("Interrompida. Sem reenvio automático.", "Interrupted. No automatic retry.")
                    }
                }
                note(error)
                row.optJSONObject("usage")?.let { usage ->
                    val input = usage.getLong("prompt_tokens")
                    val outputTokens = usage.getLong("completion_tokens")
                    val total = usage.getLong("total_tokens")
                    note(label("Tokens · Entrada $input · Saída $outputTokens · Total $total",
                        "Tokens · Input $input · Output $outputTokens · Total $total")).tag = "preview_usage"
                }
            }
            val waiting = (0 until pending.length()).map { pending.getJSONObject(it).getString("requestID") }.toSet()
            if (active != null || waiting.isNotEmpty()) {
                observe(chat, snapshot.getLong("cursor"), active?.getString("requestID"), waiting, live, ::refresh)
            }
        }
    }

    private fun reviewContext(
        runtime: RustMockEngine,
        archived: Boolean,
        chat: RustMockEngine.Chat,
        text: String,
        preview: JSONObject,
    ) {
        page(label("Revisar envio único", "Review one-time send"))
        val entries = preview.getJSONArray("entries")
        val bytes = preview.getInt("bytes")
        note(label("Destino", "Destination") + " · " + model)
        val source = label("Origem", "Source") + " · " + preview.getString("source")
        if (preview.optString("scope") == "conversation") {
            note(source)
            note(label("Até 3 pares de mensagens concluídas nesta conversa com este modelo e porta. Revise antes de enviar.",
                "Up to 3 completed exchanges from this chat with this model and port. Review before sending."))
        } else {
            note(source + "\nSHA-256 " + preview.getString("digest"))
            note(label("Texto das últimas 24 mensagens. Máximo de 6 trechos e 4.096 bytes UTF-8. Revise possíveis dados privados.",
                "Text from the last 24 messages. At most 6 excerpts and 4,096 UTF-8 bytes. Check for private data."))
        }
        note("${entries.length()} / 6 · $bytes / 4096 bytes")
        action(label("Cancelar e editar", "Cancel and edit"), "preview_edit") { openChat(runtime, archived, chat, text) }
        for (i in 0 until entries.length()) {
            val item = entries.getJSONObject(i)
            note(item.getString("role") + " · " + item.getString("id"))
            note(item.getString("content"))
        }
        note(label("Sua mensagem", "Your message"))
        note(text)
        val key = UUID.randomUUID().toString()
        action(label("Confirmar e enviar uma vez", "Confirm and send once"), "preview_confirm") {
            work({ chat.sendConfirmed(key, text, preview) }) { openChat(runtime, archived, chat) }
        }
    }

    private fun observe(chat: RustMockEngine.Chat, after: Long, key: String?, waiting: Set<String>, output: TextView?, refresh: () -> Unit) {
        val current = generation
        streams.execute {
            var cursor = after
            var reconnects = 0
            try {
                while (current == generation) {
                    var finished = false
                    try {
                        chat.events(cursor, { current == generation }) { seq, event ->
                            cursor = seq
                            val request = event.getString("requestID")
                            if (request in waiting) finished = true
                            if (request == key) {
                                if (event.getString("type") == "message.delta") {
                                    val text = event.getString("data")
                                    runOnUiThread { if (current == generation) output?.append(text) }
                                } else finished = true
                            }
                            current == generation && !finished
                        }
                    } catch (failure: java.io.IOException) {
                        if (failure is RustMockEngine.RequestFailure || reconnects++ >= 2) throw failure
                        Thread.sleep(500)
                        continue
                    }
                    if (finished) {
                        runOnUiThread { if (generation == current && !busy && !closed) refresh() }
                        break
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { if (current == generation) failure(e) }
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        generation++
        streams.shutdownNow()
        io.execute { try { staged?.close() } finally { engine?.close() } }
        io.shutdown()
    }
}
