package ai.opencode.app.local

import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate

object AdbPeerTrust {
    @Volatile var expected: String = ""
    @Volatile var pairing: Boolean = false
    @Volatile var candidate: String = ""
    @Volatile var connectionCandidate: String = ""
    class ApprovalRequired(val fingerprint: String) : CertificateException("ADB server key requires confirmation")
    fun fingerprint(certificate: X509Certificate): String = MessageDigest.getInstance("SHA-256")
        .digest(certificate.publicKey.encoded).joinToString("") { "%02x".format(it) }
    @JvmStatic fun verify(chain: Array<X509Certificate>) {
        if (chain.isEmpty()) throw CertificateException("Missing ADB certificate")
        val fingerprint = fingerprint(chain[0])
        if (pairing) candidate = fingerprint
        else if (expected.isEmpty() || !MessageDigest.isEqual(expected.toByteArray(), fingerprint.toByteArray())) {
            connectionCandidate = fingerprint
            throw ApprovalRequired(fingerprint)
        }
    }
}
