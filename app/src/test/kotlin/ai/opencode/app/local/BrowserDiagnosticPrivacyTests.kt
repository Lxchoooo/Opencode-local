package ai.opencode.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    @Test fun keepsOrdinaryContentButMasksCommonCredentialFieldsAndPrivateLinks() {
        val input = "Example page\nAPI key: dummyKey123\nCookie: session=dummyCookie\n" +
            "Authorization: Bearer dummyBearer123\npassword=\"dummy value\"\n" +
            "Link https://example.test/page?token=dummyQuery#fragment\nSee https://example.test/help."
        val output = BrowserDiagnosticPrivacy.pageText(input)
        assertTrue(output.contains("Example page"))
        assertTrue(output.contains("See https://example.test/help."))
        assertTrue(output.contains("API key: [redacted]"))
        for (secret in listOf("dummyKey123", "dummyCookie", "dummyBearer123", "dummy value", "dummyQuery", "fragment")) {
            assertFalse(output.contains(secret))
        }
    }

    @Test fun overlappingSourceWindowMasksCredentialsAtPageBoundariesWithoutShiftingOffsets() {
        val input = "Opening text; access_token=dummySecretValue rest of section"
        val start = input.indexOf("Secret")
        assertEquals("[redacted] rest of section", BrowserDiagnosticPrivacy.pageText(input, start))
        assertEquals("Opening text; access_token=[redacted]", BrowserDiagnosticPrivacy.pageText(input, length = start))
        assertEquals("", BrowserDiagnosticPrivacy.pageText(input, input.length + 1))
    }

    @Test fun requiresTheExactNativeApprovalRequestAndLiveOrigin() {
        val requested = "https://example.test"
        assertTrue(BrowserDiagnosticPrivacy.permissionMatches("current", "current", requested, "$requested/profile"))
        assertFalse(BrowserDiagnosticPrivacy.permissionMatches("previous", "current", requested, requested))
        assertFalse(BrowserDiagnosticPrivacy.permissionMatches("current", "current", requested, "https://other.test"))
        assertFalse(BrowserDiagnosticPrivacy.permissionMatches("current", "current", requested, "about:blank"))
        assertFalse(BrowserDiagnosticPrivacy.permissionMatches("current", "current", requested, "$requested:8443"))
        assertFalse(BrowserDiagnosticPrivacy.permissionMatches("", "", requested, requested))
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

    @Test fun quotedHeadersAndLateWindowsRemainPrivate() {
        val text = "token=dummyValue ".repeat(10000) + """{"Authorization":"Basic fakePrivateValue"}"""
        assertEquals("[redacted]", BrowserDiagnosticPrivacy.pageText(text, text.indexOf("fakePrivate")))
        assertEquals("token=[redacted]", BrowserDiagnosticPrivacy.pageText(text, 0, 9))
    }
}
