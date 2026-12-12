package ai.opencode.feature.session

import ai.opencode.feature.composer.AutocompleteItem
import ai.opencode.server.model.OpenCodeModel
import org.junit.Assert.*
import org.junit.Test

class ChatWorkspaceTests {
    @Test fun outlineJoinsOnlyRelatedBranches() {
        val rows = ChatWorkspace.outline(mapOf("b" to null, "c" to "b"),
            mapOf("b" to "a", "d" to "c", "other" to "unrelated"))
        assertEquals(listOf("a" to 0, "b" to 1, "c" to 2, "d" to 3), rows)
    }
    @Test fun outlineSurvivesCyclesAndOrphans() {
        val rows = ChatWorkspace.outline(mapOf("x" to "y", "y" to "x", "z" to "absent"),emptyMap())
        assertEquals(3,rows.size)
        assertTrue("z" to 0 in rows)
        assertEquals(setOf("x","y","z"),rows.map { it.first }.toSet())
    }
    @Test fun deepOutlineUsesIterativeTraversal() {
        val rows = ChatWorkspace.outline((1..10000).associate { it.toString() to (it-1).toString() },emptyMap())
        assertEquals("10000" to 9999, rows.last())
    }

    @Test fun termsAreBoundedAndNeverCommands() {
        assertEquals(listOf("LazyColumn","API"),ChatWorkspace.terms("Use `LazyColumn` and `API` or `API`, never `rm -rf`."))
    }
    @Test fun projectsAndSessionsDoNotCollide() {
        assertNotEquals(ChatWorkspace.key("ab","c"),ChatWorkspace.key("a","bc"))
        assertNotEquals(ChatWorkspace.key("server","a"),ChatWorkspace.key("server","b"))
    }
    @Test fun memoryRanksRelevantLinesAndBoundsTheExcerpt() {
        val text = "General notes\nUse arm64 for Android\n" + "x".repeat(5000)
        assertTrue(ChatWorkspace.select(text, "Android ARM64").startsWith("Use arm64"))
        assertTrue(ChatWorkspace.select(text,"Android").length <= 1536)
    }
    @Test fun modelMentionsKeepTheCatalogKey() {
        val model = OpenCodeModel("test","router","Example",catalogID = "alias", catalogStatus = "beta", contextLimit = 4194304)
        assertTrue(modelMentionRows(listOf(model),"").isEmpty())
        val row = modelMentionRows(listOf(model,model),"EXAMPLE").single()
        assertEquals("router/alias",(row.payload as AutocompleteItem.Payload.Model).id)
        assertTrue(row.label.contains("beta"))
    }
}
