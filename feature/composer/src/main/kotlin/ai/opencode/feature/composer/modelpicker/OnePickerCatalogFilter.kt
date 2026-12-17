package ai.opencode.feature.composer.modelpicker

import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.feature.composer.R
import ai.opencode.server.model.ModelSearch
import ai.opencode.server.model.OpenCodeModel
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

enum class OnePickerCatalogFilter(val label: Int) {
    All(R.string.composer_model_filter_all),
    Favorites(R.string.composer_model_filter_favorites),
    Images(R.string.composer_model_filter_images),
    Tools(R.string.composer_model_filter_tools);

    fun candidates(models: List<OpenCodeModel>, favorites: Set<String>): List<OpenCodeModel> = when (this) {
        All -> models
        Favorites -> models.filter { it.id in favorites }
        Images -> models.filter { "image" in it.inputs }
        Tools -> models.filter { it.supportsTools == true }
    }
}

/** Keyboard submission respects the same model visibility and capability filter as touch. */
internal fun ModelPickerState.searchPick(filter: OnePickerCatalogFilter, recents: List<String>) =
    ModelSearch.resolvePick(filter.candidates(pickerModels, favoriteModelIDs), modelFilter, favoriteModelIDs, recents)

@Composable
internal fun OnePickerCatalogFilterButton(
    filter: OnePickerCatalogFilter,
    onChange: (OnePickerCatalogFilter) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(R.string.composer_model_filter_title)
    val selection = stringResource(filter.label)
    val colors = OpenCodeTheme.colors
    val active = filter != OnePickerCatalogFilter.All
    Box {
        Box(
            Modifier.size(48.dp)
                .clip(CircleShape)
                .clickable(role = Role.Button) { expanded = true }
                .semantics { contentDescription = label; stateDescription = selection }
                .testTag("model-catalog-filter"),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(36.dp).background(
                    if (active) colors.accent.copy(alpha = 0.15f) else colors.text.copy(alpha = 0.06f),
                    CircleShape,
                ),
                contentAlignment = Alignment.Center,
            ) {
                OpenCodeIcon(SFSymbol.SliderHorizontal3, null, size = 18.dp,
                    tint = if (active) colors.accent else colors.secondaryText)
                if (active) {
                    Box(Modifier.align(Alignment.TopEnd)) {
                        OpenCodeIcon(SFSymbol.CheckmarkCircleFill, null, size = 12.dp, tint = colors.accent)
                    }
                }
            }
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            OnePickerCatalogFilter.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(stringResource(option.label)) },
                    trailingIcon = if (option == filter) ({ OpenCodeIcon(SFSymbol.Checkmark, null) }) else null,
                    modifier = Modifier.semantics { selected = option == filter }
                        .testTag("model-catalog-filter-${option.name}"),
                    onClick = { expanded = false; onChange(option) },
                )
            }
        }
    }
}
