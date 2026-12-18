package ai.opencode.app.local

import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inspector.WindowInspector
import android.widget.TextView
import java.io.File
import java.util.concurrent.TimeUnit

/** Runs only on a disposable, offline installation. The fixture observes Bun through its read API. */
internal class BunReturnUi(private val instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext
    private val physical = context.packageName != Arm17Guard.BASE
    private val automation = instrumentation.uiAutomation

    private fun <T : Any> await(label: String, seconds: Long = 30, read: () -> T?): T {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        do {
            read()?.let { return it }
            SystemClock.sleep(150)
        } while (SystemClock.elapsedRealtime() < end)
        val visible = roots().flatMap { nodes(it) }.toList()
        val markers = listOf("New Session", "Message", "Try Again", "Reconnect", "Settings", "Continue",
            "Connect", "Retry", "Get started", "Skip", "Start", "Local", "project", "folder", "server", "error")
            .filter { tag -> visible.any { node -> listOf(node.text, node.contentDescription).any { it?.contains(tag, true) == true } } }
        val awake = context.getSystemService(android.os.PowerManager::class.java)!!.isInteractive
        val active = when (automation.rootInActiveWindow?.packageName?.toString()) {
            context.packageName -> "app"
            "com.android.systemui" -> "system"
            "com.android.permissioncontroller", "com.google.android.permissioncontroller" -> "permission"
            null -> "none"
            else -> "other"
        }
        error("Timed out waiting for $label awake=$awake active=$active UI-count=${visible.size} UI-fields=${visible.count { it.isEditable }} UI-tags=$markers")
    }

    private fun nodes(root: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        if (physical && root.packageName != context.packageName) return@sequence
        if (root.isVisibleToUser && root.packageName == context.packageName) yield(root)
        for (i in 0 until root.childCount) root.getChild(i)?.let { yieldAll(nodes(it)) }
    }

    // The first completed session can ask about notifications. Only decline that
    // system prompt on the guarded disposable emulator. Never grant permissions.
    private fun declineNotifications(root: AccessibilityNodeInfo): Boolean {
        val owner = root.packageName?.toString() ?: return false
        if (owner != "com.android.permissioncontroller" && owner != "com.google.android.permissioncontroller") return false
        if (listOf("notifications", "notificações").none { root.findAccessibilityNodeInfosByText(it).isNotEmpty() }) return false
        val deny = sequenceOf(owner, "com.android.permissioncontroller").distinct()
            .mapNotNull { root.findAccessibilityNodeInfosByViewId("$it:id/permission_deny_button").singleOrNull() }.firstOrNull()
            ?: return false
        return deny.isEnabled && deny.isClickable && deny.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun roots(): Sequence<AccessibilityNodeInfo> {
        automation.clearCache()
        val active = automation.rootInActiveWindow
        if (physical) {
            check(Arm17Guard.offline(context))
            return sequenceOf(active).filterNotNull().filter { it.packageName == context.packageName }
        }
        if (active != null && declineNotifications(active)) return emptySequence()
        return sequenceOf(active).filterNotNull() +
            automation.windows.asSequence().mapNotNull { it.root }
    }

    private fun find(match: (AccessibilityNodeInfo) -> Boolean) =
        roots()
            .flatMap { nodes(it) }.firstOrNull(match)

    private fun visibleReply(text: String) {
        await("visible $text") {
            find { it.text?.contains(text) == true || it.contentDescription?.contains(text) == true }
        }
    }

    private fun click(vararg labels: String) {
        val node = await(labels.first()) {
            find { it.isEnabled && (it.text?.toString() in labels || it.contentDescription?.toString() in labels) }
        }
        val button = generateSequence(node) { it.parent }.first { it.isClickable }
        check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    // A fresh install may land in the drawer. Never open a second draft on return.
    private fun openComposer() {
        val labels = listOf("New Session", "Nova sessão")
        val target = await("Bun entry", 120) {
            find { it.isEnabled && it.isClickable && it.contentDescription?.toString() in labels }
                ?: find { it.isEnabled && it.isEditable && it.actionList.contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_TEXT) }
        }
        if (!target.isEditable) check(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun edit(text: String, previous: String? = null) {
        val field = await("Bun composer", 90) {
            find { it.isEditable && it.isEnabled && (previous == null || it.text?.toString() == previous) }
        }
        check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }))
        await("edited Bun draft") { find { it.isEditable && it.text?.toString() == text } }
    }

    private fun preview(tag: String, expected: String? = null, action: (TextView) -> Unit = {}) {
        await("preview_$tag") {
            var done = false
            instrumentation.runOnMainSync {
                val view = WindowInspector.getGlobalWindowViews().firstNotNullOfOrNull {
                    it.findViewWithTag<TextView>("preview_$tag")
                }
                if (view != null && view.isShown && view.isEnabled && (expected == null || view.text.toString() == expected)) {
                    action(view)
                    done = true
                }
            }
            true.takeIf { done }
        }
    }

    private fun press(tag: String) = preview(tag) { check(it.performClick()) }

    fun run(connect: (BunRoundTrip) -> Unit, checkBun: () -> Unit, stop: () -> Unit) {
        if (physical) {
            check(File(context.noBackupFilesDir, "arm17.used").isFile && Arm17Guard.offline(context))
        } else {
            check(context.packageName == "ai.opencode.standalone.rustcheckpoint")
            check(android.os.Build.SUPPORTED_ABIS.first() == "x86_64")
            check(android.os.Build.HARDWARE.startsWith("ranchu") || android.os.Build.HARDWARE.startsWith("goldfish"))
        }
        check(context.getSystemService(android.net.ConnectivityManager::class.java)!!.activeNetwork == null)
        val base = context.noBackupFilesDir
        val home = File(base, "standalone/home")
        check(!home.exists() && !File(base, "rust-mock-v1").exists()) { "Requires a fresh disposable emulator" }
        BunRoundTrip().use { fixture ->
            val config = fixture.configure(home)
            try {
                val launch = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setClassName(context.packageName, "ai.opencode.app.MainActivity")
                val activity = instrumentation.startActivitySync(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                val previous = requireNotNull(automation.serviceInfo)
                try {
                    val info = requireNotNull(automation.serviceInfo)
                    if (!physical) {
                        info.flags = info.flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                            android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                    }
                    automation.serviceInfo = info
                    connect(fixture)
                    openComposer()
                    edit("BunBefore")
                    click("Send message", "Enviar mensagem")
                    fixture.verify(false)
                    visibleReply("ReplyBefore")
                    edit("RustOnlyDraft")
                    click("Add attachment", "Adicionar anexo")
                    click("Review draft in Rust…", "Revisar rascunho no Rust…")
                    press("echo")
                    press("new")
                    preview("prompt", "RustOnlyDraft")
                    var child: Process? = null
                    preview("send") { send ->
                        val panel = generateSequence<View>(send) { it.parent as? View }
                            .filterIsInstance<RustPreviewPanel>().first()
                        child = requireNotNull(panel.runningChild)
                        check(child!!.isAlive && send.performClick())
                    }
                    preview("output", "Echo: RustOnlyDraft")
                    preview("prompt", "") { it.text = "/counter" }
                    press("send")
                    press("allow")
                    preview("output", "Counter: 1")
                    press("reconnect")
                    preview("output", "Counter: 1")
                    press("bun")
                    val process = requireNotNull(child)
                    verifyClosedRust(base, process, listOf("RustOnlyDraft", "/counter"))
                    checkBun()
                    fixture.verify(false)
                    // The original remains an unsent draft. Replace it before invoking normal Send.
                    visibleReply("ReplyBefore")
                    edit("BunAfter", "RustOnlyDraft")
                    click("Send message", "Enviar mensagem")
                    fixture.verify(true)
                    visibleReply("ReplyAfter")
                    checkBun()
                    SystemClock.sleep(1000)
                    fixture.verify(true)
                    if (physical) check(Arm17Guard.offline(context))
                } finally {
                    automation.serviceInfo = previous
                    instrumentation.runOnMainSync { activity.finish() }
                }
            } finally {
                try { stop() } finally { check(config.delete()) }
            }
        }
    }
}

internal fun verifyClosedRust(base: File, process: Process, expectedPrompts: List<String>) {
    check(process.waitFor(10, TimeUnit.SECONDS) && !process.isAlive && process.exitValue() == 0)
    val file = File(base, "rust-mock-v1/mock-v1.sqlite")
    val sqlite = android.database.sqlite.SQLiteDatabase.openDatabase(
        file.path, null, android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
    )
    sqlite.use { db ->
        db.rawQuery("SELECT prompt FROM turns ORDER BY seq", null).use { rows ->
            val prompts = buildList { while (rows.moveToNext()) add(rows.getString(0)) }
            check(prompts == expectedPrompts)
        }
        db.rawQuery("SELECT prompt,response,state FROM receipts LEFT JOIN turns USING(id)", null).use { rows ->
            check(rows.count == 1 && rows.moveToFirst())
            check(rows.getString(0) == "/counter" && rows.getString(1) == "Counter: 1" && rows.getString(2) == "completed")
        }
    }
}
