package ai.opencode.feature.session

import ai.opencode.server.model.OpenCodeModel
import ai.opencode.server.model.OpenCodeModelRef

object LocalModelRouter {
    @Volatile var enabled = false
    @Volatile var economy = false

    @Volatile var fallbackProvider = ""
    private val retried = LinkedHashSet<String>()
    @Synchronized fun fallback(message: String, models: List<OpenCodeModel>, original: OpenCodeModelRef?, text: String, media: Set<String>): OpenCodeModelRef? {
        val target = fallbackProvider
        if (!enabled || original == null || target.isBlank() || target == original.providerID || message in retried) return null
        val selection = choose(models, original.copy(providerID=target, variant=null), text, media, false) ?: return null
        if (retried.size >= 256) retried.remove(retried.first())
        retried.add(message)
        return selection
    }

    fun choose(models: List<OpenCodeModel>, selected: OpenCodeModelRef?, text: String, media: Set<String>, retry: Boolean): OpenCodeModelRef? {
        if (!enabled || selected == null || selected.variant != null) return null
        val query = text.take(6000).lowercase()
        val deep = query.contains(Regex("arquitet|architecture|complex|refator|planej|design system|migra"))
        val code = query.contains(Regex("código|code|github|bug|compil|apk|debug|script|implement|api|teste"))
        val short = !deep && (!code || economy) && text.length < 4000
        val candidates = models.filter {
            it.providerID == selected.providerID && it.catalogEnabled && it.catalogStatus == "active" &&
                it.zeroTokenCost && it.inputs.containsAll(media) && (!retry || !it.matches(selected)) &&
                (it.contextLimit ?: Int.MAX_VALUE) >= text.length / 2 + 2048
        }
        return candidates.maxByOrNull { model ->
            val id = model.name.lowercase() + " " + model.key.lowercase()
            var score = if (model.matches(selected)) 1 else 0
            if (code && Regex("coder|codex|code").containsMatchIn(id)) score += 12
            if (short && Regex("mini|flash|light|fast|small").containsMatchIn(id)) score += 8
            if (deep && model.variants.isNotEmpty()) score += 9
            if (deep || text.length >= 4000) score += (model.contextLimit ?: 0).coerceAtMost(512000) / 32000
            score
        }?.ref
    }
}
