package ai.opencode.app.local

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight

private val ansi = Regex("\u001b\\[([0-9;]{0,32})m")
private val palette = listOf(0xFF858585,0xFFFF8282,0xFF84EABA,0xFFFFD387,0xFF88B8FF,0xFFD8A4FF,0xFF79DFEE,0xFFF2F3F5)
internal fun coloredLine(line:String) = buildAnnotatedString {
    var start = 0
    var bold = false
    var tint = Color.Unspecified
    fun segment(end:Int) {
        if(end<=start) return
        pushStyle(SpanStyle(color=tint,fontWeight=if(bold) FontWeight.Bold else null))
        append(line.substring(start,end).replace("\u001b",""))
        pop()
    }
    for(match in ansi.findAll(line)) {
        segment(match.range.first)
        for(part in match.groupValues[1].split(';')) when(val n=part.toIntOrNull() ?: 0) {
            0 -> { bold=false; tint=Color.Unspecified }
            1 -> bold=true
            22 -> bold=false
            39 -> tint=Color.Unspecified
            in 30..37, in 90..97 -> tint=Color(palette[n%10])
        }
        start=match.range.last+1
    }
    segment(line.length)
}
