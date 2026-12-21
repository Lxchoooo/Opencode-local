package ai.opencode.feature.composer.modelpicker

import ai.opencode.feature.composer.R
import ai.opencode.server.model.OpenCodeModel
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import ai.opencode.core.ui.OpenCodeTheme
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp

internal object ModelMark {
    private val families = mapOf(
        "deepseek" to R.drawable.model_deepseek,
        "muse" to R.drawable.model_ember,
        "subq-savant" to R.drawable.model_savant,
        "big-pickle" to R.drawable.model_zen,
        "grok" to R.drawable.model_grok,
        "kimi" to R.drawable.model_kimi,
        "minimax" to R.drawable.model_minimax,
        "mistral" to R.drawable.model_mistral,
        "codestral" to R.drawable.model_mistral,
        "amazon-ergo" to R.drawable.model_aws,
        "llama" to R.drawable.model_ember,
        "gemma" to R.drawable.model_gemma,
        "hunyuan" to R.drawable.model_hy4,
        "step" to R.drawable.model_stepfun,
        "sonar" to R.drawable.model_perplexity,
        "seed" to R.drawable.model_bytedance,
        "command-r" to R.drawable.model_cohere,
        "o1" to R.drawable.model_openai,
        "o3" to R.drawable.model_openai,
        "o4" to R.drawable.model_openai,
        "flint" to R.drawable.model_flint,
        "tidepool" to R.drawable.model_zen,
        "hy4" to R.drawable.model_hy4,
        "iceman" to R.drawable.model_zen,
        "nemotron" to R.drawable.model_nemotron,
        "mimo" to R.drawable.model_mimo,
        "gpt" to R.drawable.model_openai,
        "codex" to R.drawable.model_codex,
        "claude" to R.drawable.model_claude,
        "gemini" to R.drawable.model_gemini,
        "qwen" to R.drawable.model_qwen,
        "glm" to R.drawable.model_glm,
    )
    private val providers = mapOf(
        "deepseek" to R.drawable.model_deepseek,
        "openai" to R.drawable.model_openai,
        "anthropic" to R.drawable.model_claude,
        "google" to R.drawable.model_gemini,
        "google-vertex" to R.drawable.model_gemini,
        "alibaba" to R.drawable.model_qwen,
        "zai" to R.drawable.model_glm,
        "zhipuai" to R.drawable.model_glm,
        "nvidia" to R.drawable.model_nemotron,
        "xiaomi" to R.drawable.model_mimo,
        "xiaomi-mimo" to R.drawable.model_mimo,
        "subquadratic" to R.drawable.model_savant,
        "subq" to R.drawable.model_savant,
        "recursive" to R.drawable.model_flint,
        "meta" to R.drawable.model_ember,
        "tencent" to R.drawable.model_hy4,
        "xai" to R.drawable.model_grok,
        "moonshotai" to R.drawable.model_kimi,
        "minimax" to R.drawable.model_minimax,
        "mistral" to R.drawable.model_mistral,
        "cohere" to R.drawable.model_cohere,
        "ollama" to R.drawable.model_ollama,
        "openrouter" to R.drawable.model_openrouter,
        "perplexity" to R.drawable.model_perplexity,
        "opencode" to R.drawable.model_zen,
        "opencode-go" to R.drawable.model_zen,
    )

    fun drawable(provider: String, canonical: String?, key: String?, apiID: String?): Int? {
        for (id in listOfNotNull(key, apiID)) {
            val family = id.substringAfterLast('/').substringBefore(':').lowercase()
            if (family.startsWith("gpt-") && "-codex" in family) return R.drawable.model_codex
            val match = families.entries.firstOrNull { (prefix, _) ->
                family.startsWith(prefix) && family.getOrNull(prefix.length).let {
                    it == null || it == '-' || it == '.' || it.isDigit()
                }
            }
            if (match != null) return match.value
        }
        return listOfNotNull(canonical, provider, provider.removePrefix("console-"))
            .firstNotNullOfOrNull { providers[it.lowercase()] }
    }
}

@Composable
internal fun OnePickerModelMark(
    model: OpenCodeModel?,
    provider: String,
    size: Dp,
    tint: Color,
    modelKey: String? = model?.key,
) {
    val drawable = remember(provider, model, modelKey) {
        ModelMark.drawable(provider, model?.canonicalProviderID, modelKey, model?.modelID)
    }
    if (drawable != null) {
        val shape = RoundedCornerShape(size * 0.29f)
        val tile = size >= 28.dp
        val whiteBase = tile || OpenCodeTheme.colors.isDark
        Box(Modifier.size(size)
            .then(if (whiteBase) Modifier.background(Color.White, shape) else Modifier)
            .then(if (tile) Modifier.border(0.7.dp, Color(0x180F172A), shape) else Modifier),
            contentAlignment = Alignment.Center) {
            Image(painterResource(drawable), contentDescription = null,
                modifier = Modifier.size(size * if (tile) 0.68f else if (whiteBase) 0.84f else 1f))
        }
    } else {
        OnePickerProviderMark(provider, canonical = model?.canonicalProviderID, size = size, tint = tint)
    }
}
