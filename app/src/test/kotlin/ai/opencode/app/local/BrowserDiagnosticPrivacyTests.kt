package ai.opencode.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class BrowserDiagnosticPrivacyTests {
    @Test fun removesEveryUrlComponentBeyondTheOrigin() {
        assertEquals("https://example.test", BrowserDiagnosticPrivacy.originOnly(
            "https://EXAMPLE.test:443/private-path?token=fake-test-value#fragment"
        ))
        assertEquals("https://example.test:8443", BrowserDiagnosticPrivacy.originOnly("https://example.test:8443/app"))
        assertEquals("http://127.0.0.1:7860", BrowserDiagnosticPrivacy.originOnly("http://127.0.0.1:7860/test"))
        assertEquals("http://[::1]:7860", BrowserDiagnosticPrivacy.originOnly("http://[::1]:7860/a"))
        assertEquals("about:blank", BrowserDiagnosticPrivacy.originOnly("about:blank"))
    }

    @Test fun unsupportedMalformedOrCredentialedUrlsNeverGetEchoed() {
        for (input in listOf(
            "https://user:fake@test.invalid/", "https://[bad]/", "https://test.invalid:70000/a",
            "file:///private/path", "http://test.invalid/path", "https://test.invalid:0/a", "null",
        )) {
            assertEquals("", BrowserDiagnosticPrivacy.originOnly(input))
        }
    }

    @Test fun onlyKnownBrowserMessagesAndBareHttpStatusesCanBeExported() {
        val actionable = "Aguarde as transferências antes de fechar o navegador"
        assertEquals(actionable, BrowserDiagnosticPrivacy.errorText(actionable))
        assertEquals("HTTP 404", BrowserDiagnosticPrivacy.errorText("HTTP 404"))
        val generic = BrowserDiagnosticPrivacy.errorText(null)
        for (input in listOf(
            "HTTP 401 https://test.invalid/?token=fake", "HTTP 401\nCookie: fake",
            "$actionable /private/fake", "Connection refused: fake",
        )) {
            val output = BrowserDiagnosticPrivacy.errorText(input)
            assertEquals(generic, output)
            assertFalse(output.contains("fake"))
        }
    }
}
