package ai.opencode.feature.composer.modelpicker

import ai.opencode.core.motion.Motion
import ai.opencode.core.motion.MotionPhase
import ai.opencode.core.motion.MotionTunables
import ai.opencode.core.motion.rememberReduceMotion
import ai.opencode.core.strings.localized
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.feature.composer.R
import ai.opencode.server.model.HarnessEffort
import ai.opencode.server.model.OpenCodeModel
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import kotlin.math.max
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.distinctUntilChanged

// One Picker's model list. A `LazyColumn` of immutable row snapshots (no store in a row): rows,
// sections, footer, swipe and long-press favorites, level menu, and the pull-down-from-the-top
// sheet drag reported to the panel through [OnePickerListActions].

/** One row's immutable snapshot. */
data class OnePickerRowItem(
    val sectionID: String,
    val idPrefix: String,
    val model: OpenCodeModel,
    val shortName: String,
    val providerTitle: String,
    val providerSubtitle: String?,
    val isCurrent: Boolean,
    val isFavorite: Boolean,
    val inFavoritesSection: Boolean,
    val isAdjustable: Boolean,
    val shownLevel: String?,
    val levelLabel: String,
    val hasParsedSearchLevel: Boolean,
    val showsArc: Boolean = false,
    val rowHeight: Double,
    val levelAlpha: Double,
    val operationalEffort: HarnessEffort? = null,
) {
    val diffID: String get() = "$sectionID::${model.id}"

    val accessibilityValue: String
        get() = buildList {
            add(providerTitle)
            if (isAdjustable) add(levelLabel)
            if (isFavorite) add(localized(R.string.composer_model_favorite_description))
        }.joinToString(", ")
}

data class OnePickerSectionSnapshot(val id: String, val title: String, val rows: List<OnePickerRowItem>)

/** Whether rows overflow above or below the visible list. */
data class OnePickerScrollEdges(val topOverflow: Boolean = false, val bottomOverflow: Boolean = false)

/** The Show All Models row. */
data class OnePickerFooterSnapshot(val hiddenCount: Int, val showsAll: Boolean)

/**
 * The list's callbacks, held stable across redraws and refreshed by the panel, so the list always
 * calls the latest ones.
 */
@Stable
class OnePickerListActions {
    var onPickModel: (OnePickerRowItem) -> Unit = {}
    var onPickLevel: (OpenCodeModel, String?) -> Unit = { _, _ -> }
    var onToggleFavorite: (OpenCodeModel) -> Unit = {}
    var onToggleShowAllModels: () -> Unit = {}
    var onBeginSheetDrag: () -> Unit = {}
    var onUpdateSheetDrag: (Double) -> Unit = {}
    var onEndSheetDrag: (Double, Double) -> Unit = { _, _ -> }
    var onEdgesChanged: (OnePickerScrollEdges) -> Unit = {}
}

/**
 * A new [openGeneration] scrolls back to the top and drops a pull in progress; [scrollDisabled]
 * freezes the list (mid-morph). Structural changes (favoriting) animate, except while searching.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OnePickerListView(
    sections: List<OnePickerSectionSnapshot>,
    openGeneration: Int,
    isSearching: Boolean,
    scrollDisabled: Boolean,
    bottomFooterRow: OnePickerFooterSnapshot?,
    actions: OnePickerListActions,
    modifier: Modifier = Modifier,
    resetKey: String = "",
) {
    val minimalMotion = rememberReduceMotion() || isSearching || remember(sections) { sections.sumOf { it.rows.size } > 80 }
    val listState = rememberLazyListState()
    val pull = rememberOnePickerPullDown(listState, actions)

    LaunchedEffect(openGeneration,resetKey) {
        listState.scrollToItem(0)
        pull.cancel()
    }
    DisposableEffect(pull) { onDispose { pull.cancel() } }
    LaunchedEffect(listState) {
        snapshotFlow { OnePickerScrollEdges(listState.canScrollBackward, listState.canScrollForward) }
            .distinctUntilChanged()
            .collect { actions.onEdgesChanged(it) }
    }

    LazyColumn(
        state = listState,
        userScrollEnabled = !scrollDisabled,
        modifier = modifier
            .pointerInput(listState) {
                // Whether this drag began with the list at its top.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    pull.startedAtTop = !listState.canScrollBackward
                    // A gesture torn down before its release settles the pull.
                    try {
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                        } while (event.changes.any { it.pressed })
                    } catch (cancelled: CancellationException) {
                        pull.cancel()
                        throw cancelled
                    }
                }
            }
            .nestedScroll(pull.connection),
    ) {
        sections.forEachIndexed { index, section ->
            item(key = "spacer-top-${section.id}", contentType = "inset") {
                Spacer(Modifier.height(if (section.title.isEmpty()) 6.dp else 2.dp))
            }
            if (section.title.isNotEmpty()) {
                item(key = "header-${section.id}", contentType = "header") {
                    OnePickerSectionHeader(section.title, isFirst = index == 0)
                }
            }
            items(section.rows, key = { it.diffID }, contentType = { "row" }) { item ->
                OnePickerRowCell(
                    item = item,
                    actions = actions,
                    modifier = if (minimalMotion) Modifier else Modifier.animateItem(),
                )
            }
            item(key = "spacer-bottom-${section.id}", contentType = "inset") { Spacer(Modifier.height(8.dp)) }
        }
        if (bottomFooterRow != null && bottomFooterRow.hiddenCount > 0) {
            item(key = "footer", contentType = "footer") {
                OnePickerShowAllRow(bottomFooterRow, onTap = { actions.onToggleShowAllModels() })
            }
        }
    }
}

/**
 * Sheet pull: a drag that began at the top and pulls down moves the sheet instead of the list,
 * reporting its translation (dp) until released (with its velocity) or pushed back up past its
 * anchor (which cancels).
 */
@Stable
internal class OnePickerPullDown(
    private val listState: LazyListState,
    private val density: () -> Float,
    /** Refreshed every composition, so a pull settles through the latest callbacks. */
    var actions: OnePickerListActions,
) {
    var startedAtTop = true
    private var pulling = false
    private var pullPx = 0f

    /** A cancelled pull (or a new opening) settles the sheet where it was, once. */
    fun cancel() {
        if (pulling) end(0.0, 0.0)
        pullPx = 0f
    }

    private fun end(dy: Double, vy: Double) {
        pulling = false
        pullPx = 0f
        actions.onEndSheetDrag(dy, vy)
    }

    val connection = object : NestedScrollConnection {
        override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
            if (!pulling || source != NestedScrollSource.UserInput) return Offset.Zero
            pullPx += available.y
            if (pullPx < -2f * density()) {
                end(0.0, 0.0)
                return Offset.Zero
            }
            actions.onUpdateSheetDrag(max(0f, pullPx) / density().toDouble())
            return available
        }

        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            if (source != NestedScrollSource.UserInput) return Offset.Zero
            if (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 4f * density()) startedAtTop = false
            if (pulling || !startedAtTop || available.y <= 2f) return Offset.Zero
            // The sheet starts from 0.
            pulling = true
            pullPx = 0f
            actions.onBeginSheetDrag()
            actions.onUpdateSheetDrag(0.0)
            return available
        }

        override suspend fun onPreFling(available: Velocity): Velocity {
            if (!pulling) return Velocity.Zero
            end(max(0f, pullPx) / density().toDouble(), available.y / density().toDouble())
            return available
        }
    }
}

@Composable
private fun rememberOnePickerPullDown(listState: LazyListState, actions: OnePickerListActions): OnePickerPullDown {
    val density = LocalDensity.current
    val pull = remember(listState) { OnePickerPullDown(listState, { density.density }, actions) }
    pull.actions = actions
    return pull
}

/** Footnote semibold on the 22 pt spine, not pinned. */
@Composable
private fun OnePickerSectionHeader(title: String, isFirst: Boolean) {
    Text(
        title,
        style = OpenCodeTextStyles.footnote.copy(letterSpacing = 0.25.sp),
        fontWeight = FontWeight.SemiBold,
        color = OpenCodeTheme.colors.secondaryText,
        maxLines = 1,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 19.dp, end = 18.dp, top = if (isFirst) 6.dp else 8.dp, bottom = 6.dp)
            .semantics { heading() }
            .testTag("model-section-${title.lowercase().replace(" ", "-")}"),
    )
}

/** Provider mark, name (and provider), favorite badge, level menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun OnePickerRowCell(item: OnePickerRowItem, actions: OnePickerListActions, modifier: Modifier = Modifier) {
    val removeFavoriteText = stringResource(R.string.composer_model_remove_favorite_action)
    val addFavoriteText = stringResource(R.string.composer_model_add_favorite_action)
    val colors = OpenCodeTheme.colors
    val reduceMotion = rememberReduceMotion()
    val interaction = remember { MutableInteractionSource() }
    val bounce = remember { Animatable(1f) }
    var holds by remember { mutableIntStateOf(0) }
    LaunchedEffect(holds) {
        // The shared press: down at once, let go on its release.
        if (holds == 0 || reduceMotion) return@LaunchedEffect
        bounce.snapTo(MotionTunables.pressScale.value)
        bounce.animateTo(1f, Motion.press.animation(MotionPhase.Exit, reduceMotion = false))
    }
    val toggleFavorite = { actions.onToggleFavorite(item.model) }
    // A ripple in the row's rounded inset answers the press.
    val highlight = if (item.isCurrent) colors.selection.copy(alpha = if (colors.isDark || colors.highContrast) 0.19f else 0.085f) else null
    val media = if ("image" in item.model.inputs) stringResource(R.string.picker_media) else null
    val free = if (item.model.zeroTokenCost && item.model.catalogEnabled) stringResource(R.string.picker_free) else null
    val freeInk = if (colors.isDark) Color(0xFF6FE5BC) else Color(0xFF007353)
    val name = if (free != null) item.shortName.removeSuffix(" Free").removeSuffix(" (free)") else item.shortName
    val caption = remember(item, media, free, freeInk) {
        buildAnnotatedString {
            if (free != null) withStyle(SpanStyle(color = freeInk, fontWeight = FontWeight.SemiBold)) { append(free) }
            for (label in listOfNotNull(tokenLabel(item.model.contextLimit), media,
                if ("pdf" in item.model.inputs) "PDF" else null, item.providerSubtitle)) {
                if (length > 0) append(" · ")
                append(label)
            }
        }
    }
    val panelColor = OnePickerSurfaceDefaults.color

    FavoriteSwipeBox(
        isFavorite = item.isFavorite,
        onToggle = toggleFavorite,
        tint = OnePickerFavoriteTint,
        containerColor = panelColor,
        swipesFromStart = true,
        modifier = modifier,
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .heightIn(min = max(62.0, item.rowHeight).dp)
                .let { if (holds == 0 || reduceMotion) it else it.graphicsLayer { scaleX = bounce.value; scaleY = bounce.value } },
        ) {
            if (highlight != null) {
                Box(
                    Modifier
                        .matchParentSize()
                        .padding(horizontal = 12.dp, vertical = 1.dp)
                        .background(highlight, RoundedCornerShape(16.dp))
                        .border(1.dp, if (colors.highContrast) colors.secondaryText else colors.selection.copy(alpha = 0.30f), RoundedCornerShape(16.dp)),
                )
            }
            Box(
                Modifier
                    .matchParentSize()
                    .padding(horizontal = 12.dp, vertical = 1.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .indication(interaction, ripple()),
            )
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                CompositionLocalProvider(LocalViewConfiguration provides rowHoldConfiguration(LocalViewConfiguration.current)) {
                    Row(
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .heightIn(min = max(62.0, item.rowHeight).dp)
                            .combinedClickable(
                                interactionSource = interaction,
                                indication = null,
                                onClick = { actions.onPickModel(item) },
                                onLongClick = {
                                    holds += 1
                                    toggleFavorite()
                                },
                            )
                            .clearAndSetSemantics {
                                contentDescription = item.model.name
                                stateDescription = listOf(item.accessibilityValue, caption.text).filter { it.isNotBlank() }.joinToString(", ")
                                role = Role.Button
                                selected = item.isCurrent
                                onClick { actions.onPickModel(item); true }
                                customActions = listOf(
                                    CustomAccessibilityAction(if (item.isFavorite) removeFavoriteText else addFavoriteText) {
                                        toggleFavorite(); true
                                    },
                                )
                            }
                            .testTag("${item.idPrefix}-${item.model.id}")
                            .padding(start = 22.dp, end = if (item.isAdjustable) 4.dp else 22.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(36.dp)) {
                            OnePickerModelMark(item.model, item.model.providerID, 36.dp, colors.secondaryText)
                            if (item.isCurrent) Box(Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp)
                                .size(16.dp).background(colors.selection, RoundedCornerShape(8.dp))
                                .border(1.dp, panelColor, RoundedCornerShape(8.dp)), contentAlignment = Alignment.Center) {
                                OpenCodeIcon(SFSymbol.Checkmark, null, size = 11.dp, tint = colors.onSelection)
                            }
                        }
                        Spacer(Modifier.size(11.dp))
                        Column(Modifier.weight(1f, fill = false).padding(vertical = 5.dp), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                name + if (item.model.catalogStatus != "active" || !item.model.catalogEnabled) " · ${item.model.catalogStatus}${if (!item.model.catalogEnabled) " · off" else ""}" else "",
                                style = OpenCodeTextStyles.subheadline.copy(fontSize = 15.sp, lineHeight = 19.sp),
                                fontWeight = if (item.isCurrent) FontWeight.SemiBold else FontWeight.Medium,
                                color = colors.strongText,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            caption.takeIf { it.isNotEmpty() }?.let {
                                Text(it, style = OpenCodeTextStyles.footnote.copy(fontSize = 12.sp, lineHeight = 16.sp), color = colors.secondaryText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        if (item.isFavorite && !item.inFavoritesSection) {
                            Box(Modifier.padding(start = 6.dp).size(14.dp), contentAlignment = Alignment.Center) {
                                OpenCodeIcon(SFSymbol.StarFill, null, size = 12.dp, tint = OnePickerFavoriteTint)
                            }
                        }
                        Spacer(Modifier.weight(0.0001f))
                    }
                }
                if (item.isAdjustable) OnePickerLevelButton(item, onPickLevel = { actions.onPickLevel(item.model, it) })
            }
        }
    }
}

/** A 0.35 s row hold (Android's long press is a little longer by default). */
private fun rowHoldConfiguration(base: ViewConfiguration): ViewConfiguration = object : ViewConfiguration by base {
    override val longPressTimeoutMillis: Long get() = 350L
}

/** The level word (a menu of every level, highest first) at the row's end. */
@Composable
private fun OnePickerLevelButton(item: OnePickerRowItem, onPickLevel: (String?) -> Unit) {
    val colors = OpenCodeTheme.colors
    val scale = remember(item.model.variants) { ModelLevelScale(item.model.variants) }
    val operational = item.operationalEffort
    val currentIndex = operational?.ordinal ?: scale.index(item.shownLevel)
    var menuOpen by remember { mutableStateOf(false) }
    val tint = if (item.hasParsedSearchLevel || item.isCurrent) colors.strongText else colors.secondaryText
    val step = { by: Int ->
        val level = if (operational == null) scale.stepped(item.shownLevel, by)
        else "harness:" + HarnessEffort.entries[(operational.ordinal + by).coerceIn(0, HarnessEffort.entries.lastIndex)].id
        onPickLevel(level)
    }
    val levelDescription = if (operational == null) stringResource(R.string.composer_model_level_description, item.shortName)
    else stringResource(R.string.composer_harness_effort_label)
    val higherLevelText = stringResource(R.string.composer_model_level_higher_action)
    val lowerLevelText = stringResource(R.string.composer_model_level_lower_action)
    Box {
        Row(
            Modifier
                .padding(end = 19.dp)
                .widthIn(min = 48.dp, max = 100.dp)
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button) { menuOpen = true }
                .semantics {
                    contentDescription = levelDescription
                    stateDescription = item.levelLabel
                    customActions = listOf(
                        CustomAccessibilityAction(higherLevelText) { step(1); true },
                        CustomAccessibilityAction(lowerLevelText) { step(-1); true },
                    )
                }
                .testTag("${item.idPrefix}-level-${item.model.id}")
                .padding(vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.background(if (item.isCurrent) colors.selection.copy(alpha = 0.12f)
                else colors.text.copy(alpha = 0.055f), RoundedCornerShape(10.dp))
                .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(item.levelLabel, Modifier.weight(1f, fill = false),
                    style = OpenCodeTextStyles.footnote.copy(fontSize = 12.sp, lineHeight = 15.sp),
                    fontWeight = FontWeight.Medium, color = tint, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OpenCodeIcon(SFSymbol.ChevronDown, null, size = 13.dp, tint = tint)
            }
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            if (operational != null) {
                for (effort in HarnessEffort.entries.reversed()) {
                    DropdownMenuItem(
                        text = { Text(stringResource(effort.labelResource())) },
                        trailingIcon = if (effort == operational) ({ OpenCodeIcon(SFSymbol.Checkmark, null) }) else null,
                        onClick = { menuOpen = false; onPickLevel("harness:" + effort.id) },
                    )
                }
            } else for (index in (0 until scale.count).reversed()) {
                val option = scale.level(index)
                DropdownMenuItem(
                    text = { Text(ModelLevelScale.label(option)) },
                    leadingIcon = { AnimatedLevelArc(scale, option, size = 15.dp) },
                    trailingIcon = if (index == currentIndex) ({ OpenCodeIcon(SFSymbol.Checkmark, null) }) else null,
                    onClick = {
                        menuOpen = false
                        onPickLevel(option)
                    },
                    modifier = Modifier.testTag("model-stack-level-${option ?: "default"}"),
                )
            }
        }
    }
}

/** A neutral Show All / Show Fewer row with the hidden count. */
@Composable
private fun OnePickerShowAllRow(footer: OnePickerFooterSnapshot, onTap: () -> Unit) {
    val title = if (footer.showsAll) stringResource(R.string.composer_model_show_fewer) else stringResource(R.string.composer_model_show_all)
    val hiddenText = pluralStringResource(R.plurals.composer_model_hidden_count, footer.hiddenCount, footer.hiddenCount)
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clickable(role = Role.Button, onClick = onTap)
            .semantics { contentDescription = title; stateDescription = hiddenText }
            .testTag("model-show-all")
            .padding(horizontal = 22.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, style = OpenCodeTextStyles.subheadline, fontWeight = FontWeight.Medium, color = OpenCodeTheme.colors.secondaryText, modifier = Modifier.weight(1f))
        Text(hiddenText, style = OpenCodeTextStyles.footnote, color = OpenCodeTheme.colors.tertiaryText)
    }
}

internal fun HarnessEffort.labelResource() = when (this) {
    HarnessEffort.Light -> R.string.composer_harness_effort_light
    HarnessEffort.Standard -> R.string.composer_harness_effort_standard
    HarnessEffort.Thorough -> R.string.composer_harness_effort_thorough
}
