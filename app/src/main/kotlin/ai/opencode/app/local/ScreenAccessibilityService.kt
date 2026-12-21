package ai.opencode.app.local

import ai.opencode.app.R
import ai.opencode.core.dependencies.dependency
import ai.opencode.feature.session.SessionTools
import android.accessibilityservice.AccessibilityService
import android.app.AlertDialog
import android.app.KeyguardManager
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

class ScreenAccessibilityService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private val scan = Runnable { read() }
    private var dialog: AlertDialog? = null
    private val runtime get() = dependency(ScreenVision)

    override fun onServiceConnected() {
        runtime.requestHierarchy = { handler.post(scan) }
        runtime.actionHandler = ::requestAction
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        handler.removeCallbacks(scan)
        if (runtime.state.value.active) handler.postDelayed(scan, 180)
    }

    private fun restricted(pkg: String) = pkg.isBlank() || pkg == packageName || pkg == "android" ||
        pkg.endsWith(".systemui") || pkg.endsWith(".settings") || pkg.endsWith(".permissioncontroller") ||
        pkg.endsWith(".packageinstaller") || pkg.endsWith(".securitycenter") ||
        pkg.endsWith(".magisk") || getSystemService(KeyguardManager::class.java).isDeviceLocked

    private fun element(node: AccessibilityNodeInfo, id: String, parent: String?): ScreenVision.Element {
        val bounds = Rect().also(node::getBoundsInScreen)
        val text = (node.text ?: node.contentDescription)?.toString().orEmpty().take(1000)
        return ScreenVision.Element(id, SessionTools.safeLog(text), bounds, parent,
            node.className?.toString().orEmpty(), node.isEnabled && node.isClickable && !bounds.isEmpty,
            node.isEnabled && node.isScrollable && !bounds.isEmpty)
    }

    private fun privateField(node: AccessibilityNodeInfo) = node.isPassword || node.isEditable ||
        (android.os.Build.VERSION.SDK_INT >= 34 && node.isAccessibilityDataSensitive)

    /** Walking and resolving a target are deliberately synchronous on the service thread. */
    private fun read() {
        if (!runtime.state.value.active) return
        val root = rootInActiveWindow
        if (root == null) {
            runtime.hierarchy("", emptyList(), true, 0, 0)
            return
        }
        try {
            val pkg = root.packageName?.toString().orEmpty()
            if (pkg == packageName || getSystemService(KeyguardManager::class.java).isDeviceLocked) {
                runtime.hierarchy("", emptyList(), true, 0, 0)
                return
            }
            val elements = mutableListOf<ScreenVision.Element>()
            var count = 0
            var sensitive = false
            var incomplete = false
            fun visit(node: AccessibilityNodeInfo, id: String, parent: String?, depth: Int) {
                if (!node.isVisibleToUser) return
                if (++count > 300 || depth >= 24) { incomplete = true; return }
                if (privateField(node)) { sensitive = true; return }
                elements.add(element(node, id, parent))
                if (node.childCount > 100) incomplete = true
                for (i in 0 until node.childCount.coerceAtMost(100)) {
                    if (count >= 300) { incomplete = true; break }
                    val child = node.getChild(i) ?: continue
                    try { visit(child, "$id.$i", id, depth + 1) } finally { child.recycle() }
                }
            }
            visit(root, "0", null, 0)
            val metrics = resources.displayMetrics
            runtime.hierarchy(pkg, elements, sensitive, metrics.widthPixels, metrics.heightPixels,
                if (incomplete || restricted(pkg)) -1 else root.windowId)
        } finally { root.recycle() }
    }

    private suspend fun requestAction(session: String, state: ScreenVision.State, target: ScreenVision.Element,
                                      action: String): Boolean = withContext(Dispatchers.Main.immediate) {
        val operation = when (action) {
            "tap" -> AccessibilityNodeInfo.ACTION_CLICK to R.string.vision_tap
            "scroll_forward" -> AccessibilityNodeInfo.ACTION_SCROLL_FORWARD to R.string.vision_forward
            "scroll_backward" -> AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD to R.string.vision_backward
            else -> return@withContext false
        }
        read()
        if (!runtime.valid(session,state) || restricted(state.packageName)) return@withContext false
        val approved = withTimeoutOrNull(25000) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                val prompt = AlertDialog.Builder(this@ScreenAccessibilityService, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                    .setTitle(R.string.vision_confirm)
                    .setMessage(getString(R.string.vision_target, state.packageName, getString(operation.second),
                        runtime.targetLabel(state,target), target.id))
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.vision_approve_once) { _, _ ->
                        if (continuation.isActive) continuation.resume(true)
                    }.create()
                dialog = prompt
                prompt.setOnDismissListener {
                    if (dialog === prompt) dialog = null
                    if (continuation.isActive) continuation.resume(false)
                }
                prompt.window?.apply {
                    setType(WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY)
                    addFlags(WindowManager.LayoutParams.FLAG_SECURE or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
                }
                continuation.invokeOnCancellation { handler.post { prompt.dismiss() } }
                prompt.show()
                prompt.getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
            }
        } ?: false
        if (!approved) return@withContext false
        currentCoroutineContext().ensureActive()
        read()
        if (!runtime.valid(session,state) || restricted(state.packageName)) return@withContext false
        var node = rootInActiveWindow ?: return@withContext false
        try {
            for (index in target.id.split('.').drop(1)) {
                val next = node.getChild(index.toInt()) ?: return@withContext false
                node.recycle()
                node = next
            }
            if (!node.refresh() || !node.isVisibleToUser || privateField(node) ||
                node.windowId != state.windowId || node.packageName?.toString() != state.packageName ||
                element(node,target.id,target.parent) != target) return@withContext false
            currentCoroutineContext().ensureActive()
            runtime.valid(session,state) && node.performAction(operation.first)
        } finally { node.recycle() }
    }
    override fun onInterrupt() { dialog?.dismiss(); runtime.stop() }
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        dialog?.dismiss()
        runtime.actionHandler = null
        runtime.requestHierarchy = null
        runtime.stop()
        return super.onUnbind(intent)
    }
    override fun onDestroy() {
        dialog?.dismiss()
        runtime.actionHandler = null
        runtime.requestHierarchy = null
        handler.removeCallbacks(scan)
        runtime.stop()
        super.onDestroy()
    }
}
