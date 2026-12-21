package ai.opencode.feature.composer.modelpicker

import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.feature.composer.R
import ai.opencode.server.model.OpenCodeModel
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

internal enum class PickerFilter(val label: Int) {
    All(R.string.picker_all), Free(R.string.picker_free), Starred(R.string.composer_model_section_favorites),
    Recent(R.string.composer_model_section_recent), Image(R.string.picker_image),
    Pdf(R.string.picker_pdf), LongContext(R.string.picker_context), Levels(R.string.picker_levels);

    fun accepts(model: OpenCodeModel, favorites: Set<String>, recent: Set<String>): Boolean = when (this) {
        All -> true
        Free -> model.catalogEnabled && model.zeroTokenCost
        Starred -> model.id in favorites
        Recent -> model.id in recent
        Image -> "image" in model.inputs
        Pdf -> "pdf" in model.inputs
        LongContext -> (model.contextLimit ?: 0) >= 128000
        Levels -> model.variants.any { it != "default" }
    }
}

internal fun tokenLabel(tokens: Int?): String? = when {
    tokens == null || tokens <= 0 -> null
    tokens >= 1000000 -> {
        val tenths = (tokens.toLong() + 50000) / 100000
        if (tenths % 10L == 0L) "${tenths / 10}M" else "${tenths / 10}.${tenths % 10}M"
    }
    tokens >= 1000 -> "${tokens / 1000}k"
    else -> tokens.toString()
}

@Composable
internal fun PickerFilters(filter: PickerFilter, count: Int, change: (PickerFilter) -> Unit) {
    val palette = OpenCodeTheme.colors
    Row(Modifier.fillMaxWidth().height(48.dp).horizontalScroll(rememberScrollState())
        .selectableGroup().padding(horizontal = 14.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        for (option in PickerFilter.entries) {
            val active = filter == option
            Box(Modifier.height(48.dp).widthIn(min = 48.dp)
                .selectable(active, role = Role.Tab, onClick = { change(option) }),
                contentAlignment = Alignment.Center) {
                val text = stringResource(option.label)
                val shape = RoundedCornerShape(18.dp)
                Text(if (active) "$text  ·  $count" else text,
                    color = if (active) palette.onSelection else palette.secondaryText,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    style = OpenCodeTextStyles.footnote, maxLines = 1,
                    modifier = Modifier.background(if (active) palette.selection else palette.text.copy(alpha = 0.045f), shape)
                        .then(if (!active && palette.highContrast) Modifier.border(1.dp, palette.secondaryText, shape) else Modifier)
                        .padding(horizontal = 13.dp, vertical = 7.dp))
            }
        }
    }
}
