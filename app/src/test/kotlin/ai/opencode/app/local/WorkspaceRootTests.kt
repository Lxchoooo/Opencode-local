package ai.opencode.app.local

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class WorkspaceRootTests {
    @Test fun rootsRejectTraversalAndSymlinks() {
        val dir = Files.createTempDirectory("workspace-policy").toFile()
        try {
            val root = WorkspaceRoot(File(dir, "projects"))
            assertTrue(root.project("chat-1").isDirectory)
            assertNotEquals(root.project("chat-1"), root.project("chat-2"))
            assertThrows(IllegalArgumentException::class.java) { root.project("../escape") }
            assertThrows(IllegalArgumentException::class.java) { root.resolve("../escape") }
            assertThrows(IllegalArgumentException::class.java) { root.resolve("/tmp/escape") }
            Files.createSymbolicLink(File(dir, "projects/link").toPath(), dir.toPath())
            assertThrows(IllegalArgumentException::class.java) { root.resolve("link/private") }
        } finally { dir.deleteRecursively() }
    }
}

class AdbConnectionTrustTests {
    @Test fun connectionKeyRequiresApprovalAndSurvivesCertificateRenewal() {
        val pair = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        fun certificate(key: java.security.KeyPair, serial: Long): java.security.cert.X509Certificate {
            val name = org.bouncycastle.asn1.x500.X500Name("CN=Fixture")
            return org.bouncycastle.cert.jcajce.JcaX509CertificateConverter().getCertificate(
                org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder(name, java.math.BigInteger.valueOf(serial), java.util.Date(0), java.util.Date(4102444800000L), name, key.public)
                    .build(org.bouncycastle.operator.jcajce.JcaContentSignerBuilder("SHA256withRSA").build(key.private)))
        }
        val first = certificate(pair, 1)
        val renewed = certificate(pair, 2)
        try {
            AdbPeerTrust.expected = ""; AdbPeerTrust.pairing = false
            assertThrows(AdbPeerTrust.ApprovalRequired::class.java) { AdbPeerTrust.verify(arrayOf(first)) }
            assertEquals("", AdbPeerTrust.expected)
            assertEquals(AdbPeerTrust.fingerprint(first), AdbPeerTrust.connectionCandidate)
            AdbPeerTrust.expected = AdbPeerTrust.fingerprint(first)
            AdbPeerTrust.verify(arrayOf(renewed))
            val other = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            assertThrows(AdbPeerTrust.ApprovalRequired::class.java) { AdbPeerTrust.verify(arrayOf(certificate(other, 3))) }
            assertThrows(java.security.cert.CertificateException::class.java) { AdbPeerTrust.verify(emptyArray()) }
        } finally { AdbPeerTrust.expected = ""; AdbPeerTrust.connectionCandidate = ""; AdbPeerTrust.candidate = ""; AdbPeerTrust.pairing = false }
    }
    @Test fun pairingKeyDoesNotAuthorizeAConnection() {
        val pair = java.security.KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        val name = org.bouncycastle.asn1.x500.X500Name("CN=Pairing fixture")
        val certificate = org.bouncycastle.cert.jcajce.JcaX509CertificateConverter().getCertificate(
            org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder(name, java.math.BigInteger.ONE, java.util.Date(0), java.util.Date(4102444800000L), name, pair.public)
                .build(org.bouncycastle.operator.jcajce.JcaContentSignerBuilder("SHA256withRSA").build(pair.private)))
        try {
            AdbPeerTrust.expected = ""; AdbPeerTrust.pairing = true
            AdbPeerTrust.verify(arrayOf(certificate))
            assertTrue(AdbPeerTrust.candidate.isNotEmpty())
            assertEquals("", AdbPeerTrust.expected)
            AdbPeerTrust.pairing = false
            assertThrows(AdbPeerTrust.ApprovalRequired::class.java) { AdbPeerTrust.verify(arrayOf(certificate)) }
        } finally { AdbPeerTrust.expected = ""; AdbPeerTrust.connectionCandidate = ""; AdbPeerTrust.candidate = ""; AdbPeerTrust.pairing = false }
    }
}
