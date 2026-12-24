package ai.opencode.app.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class RootLinuxTest {
    private val key = "0123456789abcdef0123456789abcdef"

    @Test fun commandIsSingleLiteralAtAndroidBoundary() {
        val directory = kotlin.io.path.createTempDirectory("quoted ' path").toFile()
        try {
            val helper = File(directory,"liboct_chroot.so")
            helper.writeText("#!/bin/sh\n[ \"\$#\" = 2 ] && printf '%s' \"\$2\"")
            check(helper.setExecutable(true))
            val command = "echo '\$(id)'; echo \"with spaces\"\nexit 44"
            val result = ProcessBuilder("/bin/sh","-c",RootLinux.invocation(helper.path,key,command)).start()
            assertEquals(command,result.inputStream.bufferedReader().readText())
            assertEquals(0,result.waitFor())
        } finally { directory.deleteRecursively() }
    }

    @Test fun rejectMalformedInputs() {
        val binary="/app/liboct_chroot.so"
        for (text in listOf("", "a\u0000b","a".repeat(4097))) {
            assertThrows(IllegalArgumentException::class.java) { RootLinux.invocation(binary,key,text) }
        }
        assertThrows(IllegalArgumentException::class.java) { RootLinux.invocation(binary,"../other","id") }
    }
}
