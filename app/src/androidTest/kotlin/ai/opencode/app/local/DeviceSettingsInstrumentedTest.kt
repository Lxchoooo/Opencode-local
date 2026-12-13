package ai.opencode.app.local

import android.content.Intent
import android.provider.DocumentsContract
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class DeviceSettingsInstrumentedTest {
    @Test fun documentsProviderCreatesAndReadsOnlySharedProjectFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authority = "${context.packageName}.local.documents"
        val root = DocumentsContract.buildDocumentUri(authority, "projects:")
        val folder = DocumentsContract.createDocument(context.contentResolver, root, DocumentsContract.Document.MIME_TYPE_DIR, "test-" + System.nanoTime())!!
        try {
            val document = DocumentsContract.createDocument(context.contentResolver, folder, "text/plain", "AGENTS.md")!!
            try {
                context.contentResolver.openOutputStream(document, "wt")!!.use { it.write("fixture-only 🦊".toByteArray()) }
                assertEquals("fixture-only 🦊", context.contentResolver.openInputStream(document)!!.bufferedReader().use { it.readText() })
                assertTrue(DocumentsContract.isChildDocument(context.contentResolver, root, document))
                val escaped = DocumentsContract.buildDocumentUri(authority, "projects:../home/.local/share/opencode/opencode.db")
                assertThrows(Exception::class.java) { context.contentResolver.openInputStream(escaped) }
            } finally { DocumentsContract.deleteDocument(context.contentResolver, document) }
        } finally { DocumentsContract.deleteDocument(context.contentResolver, folder) }
    }
    @Test fun nativeWarpSettingsPageIsReachableWithoutRegistration() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val monitor = instrumentation.addMonitor(LocalSettingsActivity::class.java.name, null, false)
        val activity = try {
            context.startActivity(Intent(context, LocalSettingsActivity::class.java).putExtra("localPage", 6).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            checkNotNull(monitor.waitForActivityWithTimeout(90000))
        } finally { instrumentation.removeMonitor(monitor) }
        try {
            instrumentation.waitForIdleSync()
            val title = activity.getString(ai.opencode.app.R.string.local_warp_title)
            fun contains(node: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
                if (node == null) return false
                if (node.text?.toString()?.contains(title) == true) return true
                return (0 until node.childCount).any { contains(node.getChild(it)) }
            }
            val end = android.os.SystemClock.elapsedRealtime() + if (ai.opencode.app.BuildConfig.STANDALONE_ABI=="x86_64") 150000 else 30000
            while (!contains(instrumentation.uiAutomation.rootInActiveWindow) && android.os.SystemClock.elapsedRealtime() < end) android.os.SystemClock.sleep(200)
            assertTrue(contains(instrumentation.uiAutomation.rootInActiveWindow))
            instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                if (android.os.Environment.isExternalStorageManager()) File(android.os.Environment.getExternalStorageDirectory(), "Download/standalone-warp-04.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                bitmap.recycle()
            }
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
    @Test fun manualShellKeepsStderrAndExitCode() = runBlocking {
        val result = ManualShell.run("printf expected-out; printf expected-error >&2; exit 7")
        assertEquals(7, result.exit)
        assertTrue(result.text.contains("expected-out")); assertTrue(result.text.contains("expected-error"))
    }
    @Test fun settingsActivityIsReachableAndHasStorageControls() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, LocalSettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            instrumentation.waitForIdleSync()
            val automation = instrumentation.uiAutomation
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or android.accessibilityservice.AccessibilityServiceInfo.FLAG_INCLUDE_NOT_IMPORTANT_VIEWS
            }
            val deadline = android.os.SystemClock.uptimeMillis() + 30000
            var visible = false
            val expectedTitle = activity.getString(ai.opencode.app.R.string.local_settings_title)
            fun containsTitle(node: android.view.accessibility.AccessibilityNodeInfo?): Boolean {
                if (node == null) return false
                if (node.text?.toString()?.contains(expectedTitle) == true) return true
                return (0 until node.childCount).any { containsTitle(node.getChild(it)) }
            }
            while (!visible && android.os.SystemClock.uptimeMillis() < deadline) {
                visible = containsTitle(automation.rootInActiveWindow)
                if (!visible) android.os.SystemClock.sleep(200)
            }
            assertTrue("Settings window did not become accessible: $expectedTitle", visible)
            fun screenshot(name: String) {
                instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                    val file = File(context.cacheDir, name)
                    file.outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    if (android.os.Environment.isExternalStorageManager()) file.copyTo(File(android.os.Environment.getExternalStorageDirectory(), "Download/$name"), overwrite = true)
                    bitmap.recycle()
                }
            }
            screenshot("standalone-settings-root-03.png")
            val storageTitle = activity.getString(ai.opencode.app.R.string.local_settings_storage)
            fun find(node: android.view.accessibility.AccessibilityNodeInfo?): android.view.accessibility.AccessibilityNodeInfo? {
                if (node == null) return null
                if (node.text?.toString() == storageTitle) return node
                for (index in 0 until node.childCount) find(node.getChild(index))?.let { return it }
                return null
            }
            var target = find(automation.rootInActiveWindow)
            var clicked = false
            repeat(5) { if (!clicked) { clicked = target?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK) == true; target = target?.parent } }
            assertTrue("Storage navigation row was not clickable", clicked)
            instrumentation.waitForIdleSync()
            android.os.SystemClock.sleep(1000)
            screenshot("standalone-settings-storage-03.png")
            val permission = context.packageManager.getPackageInfo(context.packageName, android.content.pm.PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
            assertTrue(permission.contains("android.permission.MANAGE_EXTERNAL_STORAGE"))
        } finally { instrumentation.runOnMainSync { activity.finish() } }
    }
    @Test fun optimizedUpdateKeepsPrivateProjectOnlyWhenExplicitlyEnabled() {
        org.junit.Assume.assumeTrue(InstrumentationRegistry.getArguments().getString("standaloneUpdateProbe") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("baseline-02", File(context.noBackupFilesDir, "standalone/projects/default/update-fixture.txt").readText().trim())
    }
    @Test fun memorySnapshotMarksUnavailableValuesAndIncludesUi() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val result = LocalMemorySnapshot.capture(context, null)
        val rows = result.getJSONArray("processes")
        assertTrue(rows.length() in 1..64)
        assertEquals("KiB", result.getString("unit"))
        assertEquals(android.os.Process.myPid(), rows.getJSONObject(0).getInt("pid"))
        assertEquals("ui", rows.getJSONObject(0).getString("role"))
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            if (!row.isNull("pssKiB")) assertTrue(row.getLong("pssKiB") > 0)
        }
    }
    @Test fun sharedStorageProbeOnlyWhenExplicitlyEnabled() = runBlocking {
        val args = InstrumentationRegistry.getArguments()
        org.junit.Assume.assumeTrue(args.getString("standaloneStorageProbe") == "true")
        val expected = args.getString("expectedSharedStorageAccess") != "denied"
        assertEquals(expected, android.os.Environment.isExternalStorageManager())
        val file = File(android.os.Environment.getExternalStorageDirectory(), "Download/standalone-access-fixture.txt")
        val result = ManualShell.run("cat /storage/emulated/0/Download/standalone-access-fixture.txt")
        if (expected) {
            assertEquals("fixture-storage-visible", file.readText().trim())
            assertEquals(0, result.exit); assertEquals("fixture-storage-visible", result.text.trim())
        } else {
            assertFalse(file.canRead()); assertNotEquals(0, result.exit)
            assertTrue(result.text.isNotBlank())
        }
    }
}
