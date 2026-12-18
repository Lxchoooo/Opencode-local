package ai.opencode.app.local

import android.app.Instrumentation
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import java.io.File
import java.security.MessageDigest

/** Only the physical continuity case may consume a new slotted installation. */
internal object Arm17Guard {
    const val BASE = "ai.opencode.standalone.rustcheckpoint"
    const val CASE = "ai.opencode.app.local.RustCheckpointInstrumentedTest#launcherBunRustSameBun"
    private val digest = Regex("[a-f0-9]{64}")

    data class Evidence(
        val optIn: String?, val method: String?, val app: String, val test: String,
        val sdk: Int, val abi: String?, val physical: Boolean, val isolated: Boolean,
        val fresh: Boolean, val offline: Boolean, val appSigner: String, val testSigner: String,
        val appHash: String, val testHash: String,
    )

    fun verify(actual: Evidence, slot: String?, cert: String?, app: String?, test: String?) = with(actual) {
        require(optIn == "ARM17_OFFLINE_ONCE" && method == CASE)
        require(slot != null && slot.matches(Regex("p[1-9][0-9]{15,18}a[1-9][0-9]{0,8}")))
        require(this.app == "$BASE.$slot" && this.test == "${this.app}.test")
        require(sdk == 37 && abi == "arm64-v8a" && physical && isolated && fresh && offline)
        require(cert != null && digest.matches(cert) && cert == appSigner && cert == testSigner)
        require(app != null && test != null && digest.matches(app) && digest.matches(test))
        require(app != test && app == appHash && test == testHash)
    }

    @Suppress("DEPRECATION")
    fun offline(c: Context): Boolean {
        val network = c.getSystemService(android.net.ConnectivityManager::class.java)!!
        return android.provider.Settings.Global.getInt(c.contentResolver, "airplane_mode_on", 0) == 1 &&
            network.activeNetwork == null && network.allNetworks.isEmpty()
    }

    private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

    private fun apk(c: Context): Pair<String, String> {
        val info = c.applicationInfo
        require(info.splitSourceDirs.isNullOrEmpty())
        val path = info.sourceDir
        val manifest = requireNotNull(c.packageManager.getPackageArchiveInfo(path, PackageManager.GET_SIGNING_CERTIFICATES))
        require(manifest.packageName == c.packageName)
        val signing = requireNotNull(manifest.signingInfo)
        require(!signing.hasMultipleSigners() && !signing.hasPastSigningCertificates())
        val sha = MessageDigest.getInstance("SHA-256")
        val signer = sha.digest(signing.apkContentsSigners.single().toByteArray()).hex()
        File(path).inputStream().use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                sha.update(buffer, 0, count)
            }
        }
        return signer to sha.digest().hex()
    }

    fun admit(i: Instrumentation, args: Bundle) {
        val c = i.targetContext
        require(args.getString("physical") == "ARM17_OFFLINE_ONCE" && args.getString("class") == CASE)
        require(c.packageName.startsWith("$BASE.p") && Build.VERSION.SDK_INT == 37)
        val user = c.getSystemService(UserManager::class.java)!!
        require(!user.isSystemUser && !user.isAdminUser && !user.isProfile)
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        val base = c.noBackupFilesDir
        val clean = info.firstInstallTime == info.lastUpdateTime &&
            System.currentTimeMillis() - info.firstInstallTime in 0L..900000L &&
            listOf("standalone/home", "standalone/projects", "rust-mock-v1", "arm17.used").none { File(base, it).exists() }
        val privateDir = base.canonicalFile == File(c.dataDir.canonicalFile, "no_backup") &&
            c.applicationInfo.uid == android.os.Process.myUid() && !android.os.Environment.isExternalStorageManager() &&
            c.checkSelfPermission(android.Manifest.permission.MANAGE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        val app = apk(c)
        val test = apk(i.context)
        verify(Evidence(args.getString("physical"), args.getString("class"), c.packageName, i.context.packageName,
            Build.VERSION.SDK_INT, Build.SUPPORTED_ABIS.firstOrNull(),
            android.os.Process.is64Bit() && Build.SOC_MANUFACTURER.isNotBlank() &&
                !Build.HARDWARE.startsWith("ranchu") && !Build.HARDWARE.startsWith("goldfish") &&
                !Build.FINGERPRINT.contains("generic") && !Build.MODEL.contains("Emulator", true),
            privateDir, clean, offline(c), app.first, test.first, app.second, test.second),
            args.getString("slot"), args.getString("cert"), args.getString("appHash"), args.getString("testHash"))
        check(File(base, "arm17.used").createNewFile())
    }
}
