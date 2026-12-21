package ai.opencode.feature.composer

import ai.opencode.core.ui.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatActions(title: String, dismiss: () -> Unit, modifier: Modifier = Modifier,
                caption: String? = null, actions: @Composable ColumnScope.() -> Unit) {
    val palette = OpenCodeTheme.colors
    OpenCodeBottomSheet(dismiss, rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding()
            .padding(start = 18.dp, end = 18.dp, bottom = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, color = palette.text,
                    style = OpenCodeTextStyles.title2.copy(fontWeight = FontWeight.SemiBold))
                IconButton(onClick = dismiss) { OpenCodeIcon(SFSymbol.Xmark, stringResource(ai.opencode.core.R.string.common_close), size = 18.dp) }
            }
            if (caption != null) Text(caption, color = palette.secondaryText, style = OpenCodeTextStyles.footnote)
            Spacer(Modifier.height(14.dp))
            actions()
        }
    }
}

@Composable
fun ChatActionRow(title: String, icon: SFSymbol, modifier: Modifier = Modifier,
                  subtitle: String? = null, chosen: Boolean? = null, onClick: () -> Unit) {
    val p = OpenCodeTheme.colors
    val shape = RoundedCornerShape(12.dp)
    val active = chosen == true
    val mint = if (p.isDark) Color(0xFF9AF0BF) else Color(0xFF146D48)
    Row(modifier.fillMaxWidth().clip(shape)
        .then(if (active) Modifier.background(p.text.copy(alpha = .065f)).openCodeHairline(shape) else Modifier)
        .clickable(role = if (chosen == null) Role.Button else Role.RadioButton, onClick = onClick)
        .semantics { if (chosen != null) selected = chosen }
        .heightIn(min = if (subtitle == null) 54.dp else 70.dp)
        .padding(horizontal = if (chosen == null) 4.dp else 14.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        OpenCodeIcon(icon, null, size = 21.dp, tint = p.text)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = OpenCodeTextStyles.body.copy(fontWeight = FontWeight.Medium), color = p.text)
            if (!subtitle.isNullOrBlank()) Text(subtitle, style = OpenCodeTextStyles.footnote, color = p.secondaryText)
        }
        OpenCodeIcon(when (chosen) { null -> SFSymbol.ChevronRight; true -> SFSymbol.CheckmarkCircleFill; false -> SFSymbol.Circle },
            null, size = if (chosen == null) 16.dp else 21.dp, tint = if (active) mint else p.secondaryText)
    }
}
