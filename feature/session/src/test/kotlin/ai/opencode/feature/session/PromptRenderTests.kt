package ai.opencode.feature.session

import ai.opencode.core.sharing.shared
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier

import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.core.ui.OpenCodeTheme
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.semantics.SemanticsOwner
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.platform.LocalView
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w360dp-h800dp")
class PromptRenderTests {
    @get:Rule val isolation=TestIsolationRule()
    @Test fun promptScopeDuplicationAndDraft() {
        val framesPaused = ShadowChoreographer.isPaused()
        ShadowChoreographer.setPaused(true)
        val controller=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity=controller.get()
        val saved=shared(ChatWorkspace.prompts)
        saved.set(mapOf("a" to listOf("demo","Local prompt","demo","Insert this"),"b" to listOf("other","Private prompt","other","Never show")))
        var owner:SemanticsOwner?=null
        var draft=""
        fun descendants(node:SemanticsNode):List<SemanticsNode> = listOf(node)+node.children.flatMap(::descendants)
        fun nodes()=owner?.unmergedRootSemanticsNode?.let(::descendants).orEmpty()
        fun text(node:SemanticsNode)=node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        fun editableText(node:SemanticsNode):List<String> = descendants(node).mapNotNull {
            it.config.getOrNull(SemanticsProperties.EditableText)?.text
        }
        fun waitFor(tag:String, ready: (SemanticsNode) -> Boolean = { true }):SemanticsNode {
            repeat(100) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(32,TimeUnit.MILLISECONDS)
                nodes().firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag)==tag && ready(it) }?.let { return it }
                Thread.sleep(3)
            }
            error("Missing $tag in "+nodes().map { Triple(it.config.getOrNull(SemanticsProperties.TestTag), text(it), editableText(it)) })
        }
        fun click(tag:String) {
            val node=waitFor(tag) {
                !it.config.contains(SemanticsProperties.Disabled) && it.config.contains(SemanticsActions.OnClick)
            }
            check(node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true)
            // This is a direct semantics callback, not an Android input event.
            // Explicitly deliver snapshot invalidations before observing recomposition.
            Snapshot.sendApplyNotifications()
        }
        fun scrollTo(index:Int) {
            val list=waitFor("prompt-library") { it.config.contains(SemanticsActions.ScrollToIndex) }
            check(list.config.getOrNull(SemanticsActions.ScrollToIndex)?.action?.invoke(index)==true)
        }
        try {
            activity.setContent {
                val view=LocalView.current
                owner=view.javaClass.getMethod("getSemanticsOwner").invoke(view) as SemanticsOwner
                OpenCodeTheme(reduceMotion=true) {
                    Column(Modifier.fillMaxSize()) { PromptLibrary("demo","") {draft=it} }
                }
            }
            scrollTo(1)
            waitFor("prompt-entry-a")
            Assert.assertTrue(nodes().none { text(it).contains("Private prompt") })
            click("prompt-insert-a")
            Assert.assertEquals("Insert this",draft)
            click("prompt-duplicate-a")
            // Duplicate brings the form into view and keeps its real editable values.
            waitFor("prompt-title") { "Local prompt" in editableText(it) }
            waitFor("prompt-body") { "Insert this" in editableText(it) }
            click("prompt-save")
            Assert.assertEquals(2,saved.value.values.count { it==listOf("demo","Local prompt","demo","Insert this") })
            Assert.assertEquals(listOf("other","Private prompt","other","Never show"),saved.value["b"])
        } finally {
            saved.set(emptyMap())
            controller.pause().stop().destroy()
            ShadowChoreographer.setPaused(framesPaused)
        }
    }
}
