package ai.opencode.app.local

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
    private val io = Executors.newSingleThreadExecutor()
    private val streams = Executors.newSingleThreadExecutor()
    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var scroll: ScrollView
    private var engine: RustMockEngine? = null
    private var staged: RustArchiveImport? = null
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setOnApplyWindowInsetsListener { view, insets ->
                val edges = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
                view.setPadding(edges.left + dp(16), edges.top, edges.right + dp(16), edges.bottom)
                insets
            }
        }
        status = TextView(this).apply {
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            setPadding(0, dp(10), 0, dp(10))
        }
        root.addView(status)
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll = ScrollView(this).apply { addView(content) }
        root.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(Button(this).apply {
            tag = "preview_bun"
            text = label("Voltar ao Bun", "Return to Bun")
            isAllCaps = false
            minHeight = dp(48)
            setOnClickListener { finish() }
        })
        setContentView(root)
        selection()
    }

    private fun page(title: String) {
        generation++
        content.removeAllViews()
        scroll.scrollTo(0, 0)
        status.text = title
    }

    private fun note(value: String) = TextView(this).apply {
        text = value
        setTextIsSelectable(true)
        setPadding(0, dp(8), 0, dp(8))
        content.addView(this)
    }

    private fun input(title: String) = EditText(this).apply {
        hint = title
        contentDescription = title
        minHeight = dp(48)
        content.addView(this)
    }

    private fun action(title: String, marker: String? = null, run: () -> Unit) = Button(this).apply {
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
        if (busy || isFinishing) return
        busy = true
        val current = generation
        status.text = label("Aguarde…", "Working…")
        io.execute {
            try {
                val value = task()
                runOnUiThread {
                    busy = false
                    if (generation == current && !isFinishing) done(value)
                }
            } catch (error: Exception) {
                runOnUiThread {
                    busy = false
                    if (generation == current && !isFinishing) failure(error)
                }
            }
        }
    }

    private fun selection() {
        page(label("Bun · padrão", "Bun · default"))
        note(label("O Rust usa conversas separadas. Sair encerra a prévia. Nenhuma mensagem será reenviada ao Bun.",
            "Rust uses separate chats. Leaving stops the preview. No message is sent again to Bun."))
        if (!java.io.File(applicationInfo.nativeLibraryDir, "libocrustmock.so").canExecute()) {
            note(label("Esta versão não inclui o motor Rust de teste.", "This build does not include the test Rust engine."))
            return
        }
        val available = java.io.File(noBackupFilesDir, "session-archive-v1").isDirectory
        if (!available) {
            note(label("Apenas dados de teste. Escolha backup.sqlite e archive-v1.sqlite juntos. O backup contém o banco completo.",
                "Test data only. Select backup.sqlite and archive-v1.sqlite together. The backup contains the entire database."))
            action(label("Selecionar arquivo migrado", "Select migrated archive")) {
                startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    type = "*/*"
                    addCategory(Intent.CATEGORY_OPENABLE)
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    putExtra(Intent.EXTRA_LOCAL_ONLY, true)
                }, 21)
            }
        }
        val archive = CheckBox(this).apply {
            isEnabled = available
            text = label("Abrir histórico migrado, somente leitura", "Open migrated history, read only")
            minHeight = dp(48)
            content.addView(this)
        }
        fun connect(provider: RustMockEngine.Loopback?) {
            val choice = RustMockEngine.Selection.Experimental(provider, archive.isChecked)
            work({
                val opened = checkNotNull(RustMockEngine.open(applicationContext, choice))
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
        val port = input(label("Porta em 127.0.0.1", "Port on 127.0.0.1")).apply { inputType = InputType.TYPE_CLASS_NUMBER }
        val name = input(label("Modelo local", "Local model"))
        action(label("Usar Rust com provedor local", "Use Rust with local provider")) {
            try {
                connect(RustMockEngine.Loopback(port.text.toString().toInt(), name.text.toString().trim()))
            } catch (e: IllegalArgumentException) { failure(e) }
        }
    }

    @Deprecated("Framework document picker callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != 21 || resultCode != RESULT_OK) return
        val clip = data?.clipData
        if (clip == null || clip.itemCount != 2) {
            status.text = label("Escolha os dois arquivos juntos.", "Choose both files together.")
            return
        }
        work({
            val files = (0..1).associate { index ->
                val uri = requireNotNull(clip.getItemAt(index).uri)
                require(uri.scheme == "content")
                val name = contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                    check(it.moveToFirst())
                    it.getString(0)
                }
                requireNotNull(name) to uri
            }
            require(files.keys == RustArchiveImport.names)
            val binary = java.io.File(java.io.File(applicationInfo.nativeLibraryDir).canonicalFile, "libocrustmock.so")
            RustArchiveImport.stage(noBackupFilesDir.canonicalFile, binary) {
                requireNotNull(contentResolver.openInputStream(files.getValue(it)))
            }.also { staged = it }
        }) { draft ->
            page(label("Verificar cópia local", "Review local copy"))
            note(label("Conversas", "Chats") + " · " + draft.sessions)
            note(label("Mensagens", "Messages") + " · " + draft.messages)
            note("SHA-256\n" + draft.digest)
            action(label("Confirmar cópia privada", "Confirm private copy")) {
                work({ draft.confirm(); staged = null }) { selection() }
            }
            action(label("Cancelar", "Cancel")) {
                work({ draft.close(); staged = null }) { selection() }
            }
        }
    }

    private fun home(runtime: RustMockEngine, archived: Boolean) {
        page("Rust · $model")
        action(label("Nova conversa", "New chat"), "preview_new") {
            work({ runtime.createSession() }) { openChat(runtime, archived, it) }
        }
        if (archived) action(label("Histórico migrado", "Migrated history")) { history(runtime, 0) }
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
            note(label("A nova conversa guarda a origem. O histórico não é enviado ao modelo.",
                "The new chat records its origin. History is not sent to the model."))
            action(label("Continuar em nova conversa Rust", "Continue in a new Rust chat")) {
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
                    source == null -> action(row.optString("title").ifBlank { id }) { history(runtime, 0, id) }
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

    private fun openChat(runtime: RustMockEngine, archived: Boolean, chat: RustMockEngine.Chat, draft: String = "") {
        page("Rust · $model")
        action(label("Conversas", "Chats")) { home(runtime, archived) }
        val composer = input(label("Mensagem", "Message")).apply { tag = "preview_prompt"; setText(draft) }
        fun refresh() = openChat(runtime, archived, chat, composer.text.toString())
        action(label("Reconectar sem reenviar", "Reconnect without resending"), "preview_reconnect") { refresh() }
        work({ chat.snapshot() to chat.permissions() }) { (snapshot, pending) ->
            status.text = "Rust · $model"
            val rows = snapshot.getJSONArray("data")
            note(chat.id)
            val active = (0 until rows.length()).map { rows.getJSONObject(it) }.firstOrNull { it.getString("state") == "streaming" }
            if (active == null) {
                action(label("Enviar", "Send"), "preview_send") {
                    val text = composer.text.toString()
                    val id = UUID.randomUUID().toString()
                    work({ chat.send(id, text) }) { openChat(runtime, archived, chat) }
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
            }
            var live: TextView? = null
            for (i in rows.length() - 1 downTo 0) {
                val row = rows.getJSONObject(i)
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
            }
            if (active != null && live != null) observe(chat, snapshot.getLong("cursor"), active.getString("requestID"), live, ::refresh)
        }
    }

    private fun observe(chat: RustMockEngine.Chat, after: Long, key: String, output: TextView, refresh: () -> Unit) {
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
                            if (event.getString("requestID") == key) {
                                if (event.getString("type") == "message.delta") {
                                    val text = event.getString("data")
                                    runOnUiThread { if (current == generation) output.append(text) }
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
                        runOnUiThread { if (generation == current && !busy && !isFinishing) refresh() }
                        break
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { if (current == generation) failure(e) }
            }
        }
    }

    override fun onDestroy() {
        generation++
        streams.shutdownNow()
        io.execute { try { staged?.close() } finally { engine?.close() } }
        io.shutdown()
        super.onDestroy()
    }
}
