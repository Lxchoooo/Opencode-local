package ai.opencode.feature.session

import ai.opencode.feature.composer.AutocompleteItem
import ai.opencode.server.model.OpenCodeModel
import org.junit.Assert.*
import org.junit.Test

class ChatWorkspaceTests {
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
