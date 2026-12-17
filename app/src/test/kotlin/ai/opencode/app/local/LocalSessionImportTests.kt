package ai.opencode.app.local

import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class LocalSessionImportTests {
    @Test fun importsBothJsonExportShapesWithoutTransferringPrivileges() {
        val export = """{"info":{"id":"ses_export","title":"Conversa","permissions":[],"parentID":"ses_old",
            "location":{"directory":"/other"}},"messages":[{"id":"msg_user","type":"user","text":"olá"},
            {"id":"msg_system","type":"system","text":"instructions"},
            {"id":"msg_assistant","type":"assistant","content":[],"snapshot":{"start":"old"}}]}"""
        val imported = LocalSessionImport.json(export, "/projects/default")
        assertEquals(imported, LocalSessionImport.json("""{"data":$export}""", "/projects/default"))
        val info = imported.getValue("info").jsonObject
        assertEquals("ses_export", info.getValue("id").jsonPrimitive.content)
        assertEquals(imported["location"], info["location"])
        assertFalse("permissions" in info || "parentID" in info)
        val messages = imported.getValue("messages").jsonArray
        assertEquals(listOf("user", "assistant"), messages.map { it.jsonObject.getValue("type").jsonPrimitive.content })
        assertFalse("snapshot" in messages.last().jsonObject)
    }

    @Test fun parsesExportedMarkdownAndPreservesHeadingsInsideCodeFences() {
        val markdown = """
            # Conversa de teste

            **Session ID:** ses_old

            ---

            ## User

            Olá

            ---

            ## Assistant

            ```markdown
            ---

            ## User
            ```

            ---

            ## Shell

            ```
            $ pwd
            /projects/default
            ```
        """.trimIndent()
        val imported = LocalSessionImport.markdown(markdown, "file", "/projects/default", 12)
        val messages = imported.getValue("messages").jsonArray
        assertEquals(listOf("user", "assistant", "assistant"), messages.map { it.jsonObject.getValue("type").jsonPrimitive.content })
        val answer = messages[1].jsonObject.getValue("content").jsonArray.single().jsonObject
        assertEquals("```markdown\n---\n\n## User\n```", answer.getValue("text").jsonPrimitive.content)
        assertEquals("Conversa de teste", imported.getValue("info").jsonObject.getValue("title").jsonPrimitive.content)
        val repeated = LocalSessionImport.markdown(markdown, "file", "/projects/default", 13)
        assertEquals(imported.getValue("info").jsonObject["id"], repeated.getValue("info").jsonObject["id"])
    }

    @Test fun importsFilesSequentiallyBeyondSingleFileBudgetAndSkipsDuplicates() = runBlocking {
        val read = mutableListOf<String>()
        val destination = mutableMapOf("ses_existing" to "keep this")
        val progress = mutableListOf<LocalSessionImport.BatchResult>()
        val text = "a".repeat(LocalSessionTransfer.MaxBytes / 2 + 9)
        val fixtures = listOf("first", "existing", "bad", "large", "missing", "first", "second")
        val result = LocalSessionImport.batch(
            sources = fixtures,
            load = { source ->
                read += source
                when (source) {
                    "bad" -> throw LocalSessionImport.Invalid()
                    "large" -> throw LocalSessionTransfer.TooLarge()
                    "missing" -> throw IOException()
                    else -> fixturePayload("ses_" + source, text)
                }
            },
            submit = { payload ->
                val info = payload.getValue("info").jsonObject
                val id = info.getValue("id").jsonPrimitive.content
                assertEquals("/projects/receiving", info.getValue("location").jsonObject["directory"]?.jsonPrimitive?.content)
                assertFalse("permissions" in info)
                if (destination.containsKey(id)) LocalSessionImport.Outcome.Duplicate else {
                    destination[id] = payload.getValue("messages").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
                    LocalSessionImport.Outcome.Imported
                }
            },
            onProgress = { progress += it },
        )
        assertEquals(fixtures.distinct(), read)
        assertEquals(LocalSessionImport.BatchResult(6, 2, 1, 1, 1, 1), result)
        assertEquals((6 downTo 0).toList(), progress.map { it.remaining })
        assertEquals("keep this", destination["ses_existing"])
        assertEquals(text, destination["ses_first"])
        assertEquals(text, destination["ses_second"])
    }

    @Test fun rejectsOversizedSelectionBeforeOpeningAnything() {
        assertThrows(LocalSessionImport.TooManyFiles::class.java) {
            runBlocking {
                LocalSessionImport.batch(
                    sources = (0..LocalSessionImport.MaxBatchFiles).toList(),
                    load = { error("must not open anything") },
                    submit = { error("must not submit anything") },
                )
            }
        }
    }

    @Test fun stopsWithoutResubmittingOnUncertainResponse() = runBlocking {
        val attempts = mutableListOf<String>()
        val result = LocalSessionImport.batch(
            sources = listOf("first", "second", "third"),
            load = { fixturePayload("ses_" + it) },
            submit = {
                val id = it.getValue("info").jsonObject.getValue("id").jsonPrimitive.content
                attempts += id
                if (id == "ses_second") throw IOException("ambiguous delivery")
                LocalSessionImport.Outcome.Imported
            },
        )
        assertEquals(listOf("ses_first", "ses_second"), attempts)
        assertEquals(LocalSessionImport.BatchResult(selected = 3, imported = 1, interrupted = true), result)
        assertEquals(2, result.remaining)
    }

    @Test fun doesNotTreatCancellationAsRetryable() {
        assertThrows(CancellationException::class.java) {
            runBlocking {
                LocalSessionImport.batch(
                    sources = listOf("first"),
                    load = { fixturePayload("ses_" + it) },
                    submit = { throw CancellationException() },
                )
            }
        }
    }

    private fun fixturePayload(id: String, contents: String = "synthetic"): JsonObject =
        """{"info":{"id":"$id","permissions":[]},"messages":[{"id":"msg_one","type":"user","text":"$contents"}]}"""
            .byteInputStream().use(LocalSessionImport::read).let { LocalSessionImport.json(it, "/projects/receiving") }

    @Test fun enforcesUtf8AndSizeBeforeParsing() {
        assertEquals("olá", LocalSessionImport.read("\uFEFFolá".byteInputStream()))
        assertThrows(LocalSessionImport.Invalid::class.java) { LocalSessionImport.read(byteArrayOf(0xff.toByte()).inputStream()) }
        assertThrows(LocalSessionTransfer.TooLarge::class.java) { LocalSessionImport.read(ByteArray(LocalSessionTransfer.MaxBytes + 1).inputStream()) }
        assertThrows(LocalSessionImport.Invalid::class.java) { LocalSessionImport.json("{}", "/projects/default") }
    }
}
