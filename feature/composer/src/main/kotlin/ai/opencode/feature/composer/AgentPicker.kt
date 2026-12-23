package ai.opencode.feature.composer

import ai.opencode.core.motion.rememberReduceMotion
import ai.opencode.core.sharing.FileDirectory
import ai.opencode.core.sharing.SharedKey
import ai.opencode.core.sharing.shared
import ai.opencode.core.ui.OpenCodeButtonMenu
import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeIconSize
import ai.opencode.core.ui.OpenCodeMinTapTarget
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.SFSymbol
import ai.opencode.feature.composer.modelpicker.OnePickerChipRoll
import ai.opencode.feature.composer.plusmenu.findActivity
import ai.opencode.server.model.AgentDisplayName
import ai.opencode.server.model.OpenCodeAutocompleteAgent
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.runtime.key
import ai.opencode.server.model.LocalAgentOrdering
import android.os.SystemClock
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Agent Selection (`SharedKeys.agentSelection`): choose the primary agent (Build, Plan,
// or a custom one) from the composer.

val LocalCreateAgentAction = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }
val LocalAgentManagerAction = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

object AgentPickerSharedKeys {
    /** The agent new sessions start with (an agent ID); empty is the server's default. Declared in `:core` (Settings writes it). */
    val defaultAgentID = ai.opencode.core.sharing.SharedKeys.defaultAgentID

    /** The agent picked in each session (session ID → agent ID). Declared in `:server`. */
    val sessionAgents = ai.opencode.server.ServerSharedKeys.sessionAgents

    /** The primary agents last listed, for Settings' Default Agent. Declared in `:server`. */
    val knownPrimaryAgents = ai.opencode.server.ServerSharedKeys.knownPrimaryAgents
}

/**
 * The agent chip beside the model chip, only while Agent Selection is on ([isEnabled]). [isFolded]
 * hides it as the composer folds.
 */
@Composable
fun ComposerAgentChip(
    isEnabled: Boolean,
    name: String,
    currentID: String?,
    agents: List<OpenCodeAutocompleteAgent>,
    onOpen: () -> Unit,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    isFolded: Boolean = false,
    targetDrop: Dp = 0.dp,
) {
    if (!isEnabled) return
    AgentChip(
        name = name,
        currentID = currentID,
        agents = agents,
        onOpen = onOpen,
        onPick = onPick,
        modifier = if (isFolded) modifier.alpha(0f).clearAndSetSemantics {} else modifier,
        enabled = !isFolded,
        targetDrop = targetDrop,
    )
}

/**
 * The current agent's name, opening a menu of the server's primary agents. [targetDrop]: how far
 * its target sits below its ink (the composer's `pickerTargetDrop`).
 */
@Composable
fun AgentChip(
    name: String,
    currentID: String?,
    agents: List<OpenCodeAutocompleteAgent>,
    onOpen: () -> Unit,
    onPick: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    targetDrop: Dp = 0.dp,
) {
    var open by remember { mutableStateOf(false) }
    var closedAt by remember { mutableLongStateOf(0L) }
    // Mounted as the composer expands: the list is fresh before it opens.
    LaunchedEffect(Unit) { onOpen() }
    val chooseAgentDescription = stringResource(R.string.composer_agent_choose_description)
    val secondary = OpenCodeTheme.colors.secondaryText
    val reduceMotion = rememberReduceMotion()
    AgentMenuBackHandler(enabled = open) { open = false }
    // The chip moves its target down and its ink back up; the menu hangs from the ink.
    Box(modifier.offset(y = targetDrop)) {
        Row(
            Modifier
                .clickable(enabled = enabled, role = Role.Button) {
                    // A tap on the chip while the menu is open has already closed it as an outside tap.
                    if (SystemClock.uptimeMillis() - closedAt > 500) open = !open
                }
                .heightIn(min = 48.dp)
                .clearAndSetSemantics {
                    contentDescription = chooseAgentDescription
                    stateDescription = name
                    role = Role.DropdownList
                }
                .testTag("composer-agent")
                .offset(y = -targetDrop),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val style = OpenCodeTextStyles.subheadline.copy(fontWeight = FontWeight.Medium)
            if (name.equals("build", ignoreCase = true)) OpenCodeIcon(SFSymbol.HammerFill, null, size = 16.dp, tint = OpenCodeTheme.colors.text)
            OnePickerChipRoll(name, animates = true, reduceMotion, label = "agentName") { rolled ->
                Text(rolled, style = style, color = OpenCodeTheme.colors.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 96.dp))
            }
            OpenCodeIcon(SFSymbol.ChevronDown, null, size = 11.dp, tint = secondary)
        }
        Box(Modifier.matchParentSize().offset(y = -targetDrop)) {
            AgentMenu(
                open = open,
                agents = agents,
                currentID = currentID,
                onDismiss = {
                    open = false
                    closedAt = SystemClock.uptimeMillis()
                },
                onPick = { id ->
                    open = false
                    onPick(id)
                },
            )
        }
    }
}

/** The agents in the composer's button menu, scrolled to the current one. */
@Composable
private fun AgentMenu(
    open: Boolean,
    agents: List<OpenCodeAutocompleteAgent>,
    currentID: String?,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit,
) {
    val manager = LocalAgentManagerAction.current
    val density = LocalDensity.current
    val order = remember { shared(LocalAgentOrdering.manual) }
    val preferred by order.flow.collectAsState()
    val custom by remember { shared(LocalAgentOrdering.order) }.flow.collectAsState()
    val rows = remember(agents, custom, preferred, manager != null) {
        if (manager == null) agents else LocalAgentOrdering.ordered(agents, custom, preferred)
    }
    var arranging by remember(open) { mutableStateOf(false) }
    if (!open) return
    val create = LocalCreateAgentAction.current
    ChatActions(stringResource(R.string.composer_mode_title), onDismiss,
        caption = stringResource(R.string.composer_mode_caption)) {
        if (agents.isEmpty()) Text(stringResource(R.string.composer_agent_loading))
        for (agent in rows) key(agent.id) {
            if (!arranging) {
                val build = agent.id.equals("build", true)
                val plan = agent.id.equals("plan", true)
                ChatActionRow(agent.displayName, when {
                    build -> SFSymbol.HammerFill
                    plan -> SFSymbol.DocOnClipboard
                    else -> SFSymbol.PersonCropCircle
                }, chosen = agent.id == (currentID ?: rows.firstOrNull()?.id),
                    subtitle = when {
                        build -> stringResource(R.string.composer_mode_build)
                        plan -> stringResource(R.string.composer_mode_plan)
                        else -> agent.description.orEmpty().ifBlank { stringResource(R.string.composer_mode_custom) }
                    }) { onPick(agent.id) }
            }
            else {
                val move by rememberUpdatedState<(Int) -> Boolean> { delta ->
                    val ids = rows.map { it.id }.toMutableList()
                    val from = ids.indexOf(agent.id)
                    val to = from + delta
                    if (from < 0 || to !in ids.indices) false else {
                        ids.add(to, ids.removeAt(from))
                        order.set(ids)
                        true
                    }
                }
                val up = stringResource(R.string.order_up)
                val down = stringResource(R.string.order_down)
                val threshold = with(density) { OpenCodeMinTapTarget.toPx() }
                var moving by remember { mutableStateOf(false) }
                Row(Modifier.fillMaxWidth().heightIn(min = OpenCodeMinTapTarget).padding(horizontal = 12.dp)
                    .semantics { customActions = listOf(CustomAccessibilityAction(up) { move(-1) }, CustomAccessibilityAction(down) { move(1) }) }
                    .pointerInput(agent.id) {
                        var distance = 0f
                        detectDragGesturesAfterLongPress(
                            onDragStart = { moving = true; distance = 0f },
                            onDragEnd = { moving = false }, onDragCancel = { moving = false },
                        ) { change, amount ->
                            change.consume()
                            distance += amount.y
                            if (kotlin.math.abs(distance) >= threshold) {
                                move(if (distance < 0) -1 else 1)
                                distance = 0f
                            }
                        }
                    }, verticalAlignment = Alignment.CenterVertically) {
                    OpenCodeIcon(SFSymbol.Line3Horizontal, null, size = OpenCodeIconSize.small)
                    Text(agent.displayName, modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                        color = if (moving) OpenCodeTheme.colors.text else OpenCodeTheme.colors.secondaryText, maxLines = 1)
                    androidx.compose.material3.IconButton(onClick = { move(-1) }, enabled = agent.id != rows.first().id) { OpenCodeIcon(SFSymbol.ArrowUp, up) }
                    androidx.compose.material3.IconButton(onClick = { move(1) }, enabled = agent.id != rows.last().id) { OpenCodeIcon(SFSymbol.ArrowDown, down) }
                }
            }
        }
        if (manager != null) {
            androidx.compose.material3.HorizontalDivider(Modifier.padding(vertical = 10.dp), color = OpenCodeTheme.colors.border)
            if (rows.size > 1) ChatActionRow(stringResource(if (arranging) ai.opencode.core.R.string.common_done else R.string.order_modes),
                SFSymbol.ListBullet) { arranging = !arranging }
            ChatActionRow(stringResource(R.string.composer_mode_manage), SFSymbol.SliderHorizontal3) { onDismiss(); manager() }
        }
        if (create != null) {
            androidx.compose.material3.Button(onClick = { onDismiss(); create() },
                shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                colors = androidx.compose.material3.ButtonDefaults.buttonColors(containerColor = OpenCodeTheme.colors.text, contentColor = OpenCodeTheme.colors.canvas),
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp).heightIn(min = 50.dp)) {
                OpenCodeIcon(SFSymbol.Plus, null, size = 19.dp, tint = OpenCodeTheme.colors.canvas)
                Text(stringResource(R.string.composer_mode_add), Modifier.padding(start = 8.dp))
            }
        }
    }
}

// The menu's popup doesn't take focus, so back goes to the activity; overlay priority runs it before the keyboard's.
@Composable
private fun AgentMenuBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val activity = LocalContext.current.findActivity() ?: return
    val currentOnBack by rememberUpdatedState(onBack)
    if (android.os.Build.VERSION.SDK_INT < 33) {
        androidx.activity.compose.BackHandler(enabled = enabled) { currentOnBack() }
        return
    }
    DisposableEffect(activity, enabled) {
        if (!enabled) return@DisposableEffect onDispose { }
        val callback = OnBackInvokedCallback { currentOnBack() }
        activity.onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, callback)
        onDispose { activity.onBackInvokedDispatcher.unregisterOnBackInvokedCallback(callback) }
    }
}

/**
 * Settings › Composer › Default Agent, the agent new sessions start with, only while Agent
 * Selection is on. Reads [AgentPickerSharedKeys.defaultAgentID] and
 * [AgentPickerSharedKeys.knownPrimaryAgents]; [onChange] hands the choice to the settings reducer,
 * which writes the key.
 *
 * Note: Settings sits beside (not above) this module, so the settings area needs these keys and
 * this section moved to a module it can see (`:server`); see the composer parity row.
 */
@Composable
fun DefaultAgentSection(
    isEnabled: Boolean,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!isEnabled) return
    val selectionShared = remember { shared(AgentPickerSharedKeys.defaultAgentID) }
    val agentsShared = remember { shared(AgentPickerSharedKeys.knownPrimaryAgents) }
    val selection by selectionShared.flow.collectAsState()
    val agents by agentsShared.flow.collectAsState()
    var open by remember { mutableStateOf(false) }
    val serverDefault = stringResource(R.string.composer_agent_server_default)
    val defaultAgentTitle = stringResource(R.string.composer_agent_default_title)

    data class Option(val id: String, val title: String)
    val options = buildList {
        add(Option("", serverDefault))
        agents.forEach { add(Option(it.id, it.displayName)) }
        // A saved agent this server doesn't list stays choosable.
        if (selection.isNotEmpty() && agents.none { it.id == selection }) add(Option(selection, AgentDisplayName.titleCased(selection)))
    }
    val current = options.firstOrNull { it.id == selection }?.title ?: serverDefault

    Column(modifier.fillMaxWidth()) {
        Box {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.DropdownList) { open = true }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp)
                    .clearAndSetSemantics {
                        contentDescription = defaultAgentTitle
                        stateDescription = current
                        role = Role.DropdownList
                    }
                    .testTag("settings-default-agent"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(defaultAgentTitle, style = OpenCodeTextStyles.body, color = OpenCodeTheme.colors.text, modifier = Modifier.weight(1f))
                Text(current, style = OpenCodeTextStyles.body, color = OpenCodeTheme.colors.secondaryText)
                OpenCodeIcon(SFSymbol.ChevronUpChevronDown, null, size = 14.dp, tint = OpenCodeTheme.colors.secondaryText, modifier = Modifier.padding(start = 4.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (option in options) {
                    val isOn = option.id == selection
                    DropdownMenuItem(
                        text = { Text(option.title) },
                        leadingIcon = { Box(Modifier.width(24.dp)) { if (isOn) OpenCodeIcon(SFSymbol.Checkmark, null, size = OpenCodeIconSize.small) } },
                        modifier = Modifier.semantics { selected = isOn },
                        onClick = {
                            open = false
                            onChange(option.id)
                        },
                    )
                }
            }
        }
        Text(
            stringResource(R.string.composer_agent_default_footer),
            style = OpenCodeTextStyles.footnote,
            color = OpenCodeTheme.colors.secondaryText,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
    }
}
