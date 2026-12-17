package ai.opencode.feature.transcript.rows

import ai.opencode.server.model.OpenCodeJSONValue

/** A retained snapshot of verification transitions, not a live execution status. */
internal data class VerificationHistory(
    val latestSequence: Long,
    val omitted: Long,
    val events: List<VerificationEvent>,
) {
    companion object {
        private const val eventLimit = 24
        private const val maxSafeInteger = 9_007_199_254_740_991L
        private const val lastSupportedMillis = 253_402_300_799_999L
        private val id = Regex("[A-Za-z0-9_-]{1,48}")
        private val states = setOf("pending", "running", "passed", "failed", "interrupted", "stale", "unverified")

        /** Malformed data or an unknown protocol must not be presented as verified activity. */
        fun decode(value: OpenCodeJSONValue?): VerificationHistory? {
            val fields = value?.obj ?: return null
            if (fields["version"].wholeNumber() != 1L) return null
            val latest = fields["latestSequence"].wholeNumber() ?: return null
            val omitted = fields["omitted"].wholeNumber() ?: return null
            val entries = (fields["events"] as? OpenCodeJSONValue.Array)?.values ?: return null
            if (entries.size > eventLimit || latest - omitted != entries.size.toLong() ||
                (entries.isEmpty() && latest != 0L)
            ) return null

            val events = entries.mapIndexed { index, entry ->
                val sequence = omitted + index + 1L
                val eventFields = entry.obj ?: return null
                if (eventFields["sequence"].wholeNumber() != sequence) return null
                val at = eventFields["at"].wholeNumber()?.takeIf { it <= lastSupportedMillis } ?: return null
                val plan = eventFields["plan"].safeId() ?: return null
                when (val kind = eventFields["kind"]?.string) {
                    "plan-created" -> VerificationEvent(sequence, at, plan, kind)
                    "plan-replaced" -> VerificationEvent(sequence, at, plan, kind,
                        previousPlan = eventFields["previousPlan"].safeId() ?: return null)
                    "step-state" -> {
                        val step = eventFields["step"].safeId() ?: return null
                        val from = eventFields["from"]?.string ?: return null
                        val to = eventFields["to"]?.string ?: return null
                        val reason = eventFields["reason"]?.string ?: return null
                        if (!validTransition(from, to, reason)) return null
                        val attempt = if ("attempt" !in eventFields) null else
                            eventFields["attempt"].wholeNumber()?.takeIf { n ->
                                if (reason == "shell-started") n == sequence else n in 1L until sequence
                            } ?: return null
                        VerificationEvent(sequence, at, plan, kind, step = step, from = from, to = to,
                            reason = reason, attempt = attempt)
                    }
                    else -> return null
                }
            }
            return VerificationHistory(latest, omitted, events)
        }

        // Pair reason, previous state and destination as written by checks.ts. Legacy journals
        // can emit one "background" transition on restart; it is never a destination.
        private fun validTransition(from: String, to: String, reason: String): Boolean {
            if (from == to) return false
            return when (reason) {
                "shell-started" -> from in states && to == "running"
                "shell-exited" -> from == "running" && to == "passed"
                "shell-failed" -> from == "running" && to == "failed"
                "shell-interrupted" -> from == "running" && to == "interrupted"
                "runtime-restarted" -> (from == "running" || from == "background") && to == "interrupted"
                "dependency-rerun" -> from in states && from != "running" && to == "pending"
                "dependency-no-longer-passed", "revision-changed" ->
                    (from == "running" || from == "passed") && to == "stale"
                "revision-unavailable" -> (from == "running" || from == "passed") && to == "unverified"
                else -> false
            }
        }

        private fun OpenCodeJSONValue?.safeId(): String? = this?.string?.takeIf(id::matches)

        private fun OpenCodeJSONValue?.wholeNumber(): Long? {
            val n = (this as? OpenCodeJSONValue.Number)?.value ?: return null
            if (!n.isFinite() || n < 0 || n > maxSafeInteger.toDouble()) return null
            return n.toLong().takeIf { it.toDouble() == n }
        }
    }
}

internal data class VerificationEvent(
    val sequence: Long,
    val atMillis: Long,
    val plan: String,
    val kind: String,
    val previousPlan: String? = null,
    val step: String? = null,
    val from: String? = null,
    val to: String? = null,
    val reason: String? = null,
    val attempt: Long? = null,
)
