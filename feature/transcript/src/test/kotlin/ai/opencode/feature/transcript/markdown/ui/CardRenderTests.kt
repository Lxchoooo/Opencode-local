package ai.opencode.feature.transcript.markdown.ui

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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],qualifiers="w360dp-h800dp")
class CardRenderTests {
    @get:Rule val isolation=TestIsolationRule()
    @Test fun rendersAndPinsRealNativeCards() {
        val controller=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity=controller.get()
        val kind=mutableStateOf("chart")
        var owner:SemanticsOwner?=null
        var draft=""
        fun descendants(node:SemanticsNode):List<SemanticsNode> = listOf(node)+node.children.flatMap(::descendants)
        fun nodes()=owner?.rootSemanticsNode?.let(::descendants).orEmpty()
        fun text(node:SemanticsNode)=node.config.getOrNull(SemanticsProperties.Text)?.joinToString { it.text }.orEmpty()
        fun waitFor(label:String):SemanticsNode {
            repeat(100) {
                shadowOf(Looper.getMainLooper()).idleFor(32,TimeUnit.MILLISECONDS)
                nodes().firstOrNull { text(it).contains(label) }?.let { return it }
                Thread.sleep(3)
            }
            error("Missing $label in "+nodes().map(::text))
        }
        fun click(label:String) {
            waitFor(label)
            val node=nodes().first { text(it).contains(label) && !it.config.contains(SemanticsProperties.Disabled) }
            check(node.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true)
        }
        try {
            activity.setContent {
                val view=LocalView.current
                owner=view.javaClass.getMethod("getSemanticsOwner").invoke(view) as SemanticsOwner
                OpenCodeTheme(reduceMotion=true) {
                    key(kind.value) {
                        val type=kind.value
                        val extra=if(type=="quiz") ""","answer":"2"""" else ""
                        val answerB=if(type=="quiz") ""","answer":"4"""" else ""
                        val source="""{"schemaVersion":1,"componentId":"demo","type":"$type","title":"UI-$type","fallbackText":"Example","sharedGroup":"numbers","unit":"MB","fields":[{"id":"a","label":"A","type":"select","options":["1","2"]$extra},{"id":"b","label":"B","type":"select","options":["4"]$answerB}]}"""
                        CardBlock(source,"server","dir","session","message",0,{draft=it},{})
                    }
                }
            }
            waitFor("UI-chart")
            click("Pin")
            waitFor("Unpin")
            for(type in listOf("comparison","diagram","organizer","notification","preview","suggestions","calculator","quiz","form","chart")) {
                kind.value=type
                waitFor("UI-$type")
                when(type) {
                    "comparison" -> waitFor("300%")
                    "quiz" -> {
                        Assert.assertTrue(nodes().none { text(it).contains("1 / 2") })
                        click("Check answers")
                        waitFor("1 / 2")
                    }
                    "organizer" -> {
                        click("↑")
                        click("Insert in draft")
                        Assert.assertEquals("""{"b":"4","a":"1"}""",draft)
                    }
                }
            }
            click("Unpin")
            click("Insert in draft")
            Assert.assertEquals("""{"a":"1","b":"4"}""",draft)
            fun sync() {
                val toggle=nodes().single { it.config.contains(SemanticsProperties.ToggleableState) }
                check(toggle.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true)
                shadowOf(Looper.getMainLooper()).idleFor(150,TimeUnit.MILLISECONDS)
            }
            sync()
            val two=nodes().first { text(it)=="2" && it.config.contains(SemanticsActions.OnClick) }
            check(two.config.getOrNull(SemanticsActions.OnClick)?.action?.invoke()==true)
            waitFor("✓  2")
            kind.value="calculator"
            waitFor("UI-calculator")
            waitFor("= 5 MB")
            sync()
            waitFor("= 6 MB")
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
