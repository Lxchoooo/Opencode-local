package ai.opencode.feature.session

import ai.opencode.core.sharing.shared
import androidx.compose.foundation.layout.Column

import ai.opencode.core.testing.TestIsolationRule
import ai.opencode.core.ui.OpenCodeTheme
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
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
        fun nodes()=owner?.rootSemanticsNode?.let(::descendants).orEmpty()
        fun text(node:SemanticsNode)=node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        fun waitFor(label:String, ready: (SemanticsNode) -> Boolean = { true }):SemanticsNode {
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idleFor(32,TimeUnit.MILLISECONDS)
                nodes().firstOrNull { text(it).contains(label) && ready(it) }?.let { return it }
                Thread.sleep(3)
            }
            error("Missing $label in "+nodes().map(::text))
        }
        fun click(label:String) {
            val node=waitFor(label) {
                !it.config.contains(SemanticsProperties.Disabled) && it.config.contains(SemanticsActions.OnClick)
            }
            check(node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true)
        }
        try {
            activity.setContent {
                val view=LocalView.current
                owner=view.javaClass.getMethod("getSemanticsOwner").invoke(view) as SemanticsOwner
                OpenCodeTheme(reduceMotion=true) {
                    Column { PromptLibrary("demo","") {draft=it} }
                }
            }
            waitFor("Local prompt")
            Assert.assertTrue(nodes().none { text(it).contains("Private prompt") })
            click("Insert in draft")
            Assert.assertEquals("Insert this",draft)
            click("Duplicate")
            shadowOf(Looper.getMainLooper()).idleFor(100,TimeUnit.MILLISECONDS)
            click("Save")
            Assert.assertEquals(2,saved.value.values.count { it[0]=="demo" })
        } finally {
            saved.set(emptyMap())
            controller.pause().stop().destroy()
            ShadowChoreographer.setPaused(framesPaused)
        }
    }
}
