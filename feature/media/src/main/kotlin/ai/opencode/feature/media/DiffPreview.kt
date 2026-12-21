package ai.opencode.feature.media

import ai.opencode.core.ui.OpenCodeFonts
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** A unified diff's changed lines, tinted, without the file headers. A line that doesn't fit is cut unless [wraps]. */
@Composable
fun DiffPreview(lines: List<DiffPreviewLines.Line>, modifier: Modifier = Modifier, wraps: Boolean = false) {
    val colors = OpenCodeTheme.colors
    Column(modifier) {
        for (line in lines) {
            val (foreground, fill) = when (line.kind) {
                DiffPreviewLines.Kind.Added -> colors.diffAddedText to colors.diffAddedFill
                DiffPreviewLines.Kind.Removed -> colors.diffRemovedText to colors.diffRemovedFill
                DiffPreviewLines.Kind.Context -> colors.text to Color.Transparent
                DiffPreviewLines.Kind.Hunk -> colors.secondaryText to Color.Transparent
            }
            val body = line.spokenBody
            val spoken = when (line.kind) {
                DiffPreviewLines.Kind.Added -> stringResource(R.string.media_diff_added_description, body)
                DiffPreviewLines.Kind.Removed -> stringResource(R.string.media_diff_removed_description, body)
                DiffPreviewLines.Kind.Context, DiffPreviewLines.Kind.Hunk -> body
            }
            Text(
                line.text.ifEmpty { " " },
                style = OpenCodeTextStyles.footnote.copy(fontFamily = OpenCodeFonts.monospace),
                color = foreground,
                maxLines = if (wraps) Int.MAX_VALUE else 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(fill)
                    .padding(horizontal = 6.dp)
                    .semantics { contentDescription = spoken },
            )
        }
    }
}

object DiffPreviewLines {
    enum class Kind { Added, Removed, Context, Hunk }

    data class Line(val kind: Kind, val text: String, val continuation: Boolean = false) {
        val spokenBody: String get() = if (continuation) text else text.drop(1)
    }

    private fun kindAt(patch: String, start: Int): Kind? = when {
        patch.startsWith("Index:", start) || patch.startsWith("===", start) ||
            patch.startsWith("---", start) || patch.startsWith("+++", start) || patch.startsWith("\\", start) -> null
        patch.startsWith("@@", start) -> Kind.Hunk
        patch.startsWith("+", start) -> Kind.Added
        patch.startsWith("-", start) -> Kind.Removed
        else -> Kind.Context
    }

    fun lines(patch: String, limit: Int = 60): List<Line> = parse(patch, 0, patch.length, limit)

    // Reserve one UTF-16 unit for a surrogate pair carried from the previous page.
    const val STRIDE = 4095

    fun page(patch: String, index: Int): List<Line> {
        require(index in 0..(patch.length - 1).coerceAtLeast(0) / STRIDE)
        fun boundary(offset: Long): Int {
            val i = minOf(offset, patch.length.toLong()).toInt()
            return if (i in 1 until patch.length && patch[i].isLowSurrogate() && patch[i - 1].isHighSurrogate()) i - 1 else i
        }
        val start = index.toLong() * STRIDE
        return parse(patch, boundary(start), boundary(start + STRIDE), Int.MAX_VALUE)
    }

    private fun parse(patch: String, start: Int, end: Int, limit: Int): List<Line> {
        val result = mutableListOf<Line>()
        var cursor = start
        // Inspect the original prefix, never reparse a continuation as a file header.
        var origin = patch.lastIndexOf('\n', start - 1) + 1
        while (cursor < end) {
            var stop = cursor
            while (stop < end && patch[stop] != '\n') stop++
            val kind = kindAt(patch, origin)
            if (kind != null && (stop > cursor || result.isNotEmpty())) {
                result += Line(kind, patch.substring(cursor, stop), cursor != origin)
                if (result.size == limit) break
            }
            if (stop == end) break
            cursor = stop + 1
            origin = cursor
        }
        while (result.lastOrNull()?.let { it.kind == Kind.Context && it.text.isEmpty() } == true) result.removeAt(result.lastIndex)
        return result
    }

    /** A diff of one replaced passage, with the lines both versions share at either end as context. */
    fun replacement(old: String, new: String): List<Line> {
        val oldLines = if (old.isEmpty()) emptyList() else old.split("\n")
        val newLines = if (new.isEmpty()) emptyList() else new.split("\n")
        var start = 0
        while (start < oldLines.size && start < newLines.size && oldLines[start] == newLines[start]) start += 1
        var end = 0
        while (end < oldLines.size - start && end < newLines.size - start && oldLines[oldLines.size - 1 - end] == newLines[newLines.size - 1 - end]) end += 1
        val result = mutableListOf<Line>()
        for (line in oldLines.subList(0, start)) result += Line(Kind.Context, " $line")
        for (line in oldLines.subList(start, oldLines.size - end)) result += Line(Kind.Removed, "-$line")
        for (line in newLines.subList(start, newLines.size - end)) result += Line(Kind.Added, "+$line")
        for (line in oldLines.subList(oldLines.size - end, oldLines.size)) result += Line(Kind.Context, " $line")
        return result
    }
}
