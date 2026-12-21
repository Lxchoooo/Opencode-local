package ai.opencode.feature.transcript.markdown.ui

/** Bound cosmetic work only. Never shorten, delay or replace the underlying text.
 * One million pixels corresponds to about 4 MiB for an RGBA8 layer. */
internal object TextFadeBudget {
    fun eligible(length: Int, hasMath: Boolean) = !hasMath && length in 1..2048
    fun fits(width: Float, height: Float) = width > 0f && height > 0f && width * height <= 1_048_576f
}
