package ai.opencode.feature.transcript.rows

import ai.opencode.core.ui.OpenCodeIcon
import ai.opencode.core.ui.OpenCodeTextStyles
import ai.opencode.core.ui.OpenCodeTheme
import ai.opencode.core.ui.appFormattingLocale
import ai.opencode.feature.transcript.R
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** Passive disclosure of the engine snapshot, with no additional requests. */
@Composable
internal fun VerificationTimeline(history: VerificationHistory) {
    var expanded by remember { mutableStateOf(false) }
    val colors = OpenCodeTheme.colors
    val disclosure = stringResource(if (expanded) R.string.transcript_expanded else R.string.transcript_collapsed)

    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { expanded = !expanded }
            .semantics { stateDescription = disclosure },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.transcript_verification_history, history.events.size),
            Modifier.weight(1f), style = OpenCodeTextStyles.footnote, color = colors.text,
        )
        OpenCodeIcon(if (expanded) "chevron.down" else "chevron.right", null, size = 14.dp, tint = colors.tertiaryText)
    }
    if (!expanded) return

    val locale = appFormattingLocale()
    val zone = ZoneId.systemDefault()
    val formatter = remember(locale, zone) {
        DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM).withLocale(locale).withZone(zone)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.transcript_verification_snapshot_note),
            style = OpenCodeTextStyles.footnote, color = colors.secondaryText,
        )
        if (history.omitted > 0) {
            Text(
                stringResource(R.string.transcript_verification_omitted, history.omitted),
                style = OpenCodeTextStyles.footnote, color = colors.secondaryText,
            )
        }
        for (event in history.events.asReversed()) key(event.sequence) {
            val timestamp = remember(event.atMillis, formatter) { formatter.format(Instant.ofEpochMilli(event.atMillis)) }
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.transcript_verification_event_stamp, event.sequence, timestamp),
                    style = OpenCodeTextStyles.footnote, color = colors.secondaryText,
                )
                Text(
                    eventTitle(event), style = OpenCodeTextStyles.footnote.copy(fontWeight = FontWeight.Medium),
                    color = if (event.to == "failed") colors.danger else colors.text,
                )
                val reason = event.reason
                if (reason != null) {
                    Text(verificationReason(reason), style = OpenCodeTextStyles.footnote, color = colors.secondaryText)
                }
                val attempt = event.attempt
                if (attempt != null && attempt != event.sequence) {
                    Text(
                        stringResource(R.string.transcript_verification_attempt, attempt),
                        style = OpenCodeTextStyles.footnote, color = colors.secondaryText,
                    )
                }
            }
        }
    }
}

@Composable
private fun eventTitle(event: VerificationEvent): String = when (event.kind) {
    "plan-created" -> stringResource(R.string.transcript_verification_plan_created)
    "plan-replaced" -> stringResource(R.string.transcript_verification_plan_replaced)
    else -> stringResource(
        R.string.transcript_verification_step_state,
        event.step.orEmpty(), verificationState(event.from), verificationState(event.to),
    )
}

@Composable
private fun verificationState(state: String?): String = stringResource(when (state) {
    "pending" -> R.string.transcript_verification_pending
    "running" -> R.string.transcript_verification_running
    "background" -> R.string.transcript_verification_background
    "passed" -> R.string.transcript_verification_passed
    "failed" -> R.string.transcript_verification_failed
    "interrupted" -> R.string.transcript_verification_interrupted
    "stale" -> R.string.transcript_verification_stale
    else -> R.string.transcript_verification_unverified
})

@Composable
private fun verificationReason(reason: String): String = stringResource(when (reason) {
    "shell-started" -> R.string.transcript_verification_shell_started
    "shell-exited" -> R.string.transcript_verification_shell_exited
    "shell-failed" -> R.string.transcript_verification_shell_failed
    "shell-interrupted" -> R.string.transcript_verification_shell_interrupted
    "runtime-restarted" -> R.string.transcript_verification_runtime_restarted
    "dependency-rerun" -> R.string.transcript_verification_dependency_rerun
    "dependency-no-longer-passed" -> R.string.transcript_verification_dependency_no_longer_passed
    "revision-changed" -> R.string.transcript_verification_revision_changed
    else -> R.string.transcript_verification_revision_unavailable
})
