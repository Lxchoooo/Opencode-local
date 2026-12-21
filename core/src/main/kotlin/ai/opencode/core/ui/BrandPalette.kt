package ai.opencode.core.ui

/**
 * The OpenCode desktop palette (`packages/ui` theme `oc-2`, `--v2-*` tokens) for
 * [AppTheme.OpenCode]. In light mode a few colours are darkened just enough for WCAG AA (4.5:1) on
 * their fills; dark mode is the desktop's.
 */
internal object BrandPalette {
    private fun hex(value: String, alpha: Double = 1.0): ThemeRGBA {
        val v = value.removePrefix("#").toLong(16)
        return ThemeRGBA(((v shr 16) and 0xFF) / 255.0, ((v shr 8) and 0xFF) / 255.0, (v and 0xFF) / 255.0, alpha)
    }

    val opencode = ThemeDefinition(
        id = AppTheme.OpenCode,
        title = "OpenCode",
        light = ThemeVariant(
            canvas = hex("#FFFFFF"),
            canvasWeak = hex("#FAFAFA"),
            codeBand = hex("#FAFAFA"),
            userBubble = hex("#F2F2F2"),
            surfaceStrong = hex("#EEEEEE"),
            text = hex("#161616"),
            bodyText = hex("#242424"),
            textStrong = hex("#0A0A0A"),
            textWeak = hex("#5C5C5C"),
            textTertiary = hex("#6E6E6E"),
            border = hex("#E6E6E6"),
            borderStrong = hex("#CCCCCC"),
            accent = hex("#242424"),
            link = hex("#3A5BF6"),
            syntaxKeyword = hex("#C83B8A"),
            syntaxString = hex("#188540"),
            syntaxNumber = hex("#007B80"),
            syntaxComment = hex("#5C5C5C"),
            syntaxType = hex("#5230C2"),
            diffAddedFill = hex("#E7F9EA"),
            diffRemovedFill = hex("#FCECEB"),
            glassDiffAddedFill = hex("#198B43", 0.12),
            glassDiffRemovedFill = hex("#B82D35", 0.10),
            diffAddedText = hex("#17813E"),
            diffRemovedText = hex("#B82D35"),
            swatchCanvas = hex("#FFFFFF"),
            swatchRing = hex("#C7C7C7"),
            swatchAccent = hex("#242424"),
        ),
        dark = ThemeVariant(
            canvas = hex("#000000"),
            canvasWeak = hex("#070707"),
            codeBand = hex("#0B0B0B"),
            userBubble = hex("#202020"),
            surfaceStrong = hex("#292929"),
            text = hex("#F2F2F2"),
            bodyText = hex("#E7E7E7"),
            textStrong = hex("#FAFAFA"),
            textWeak = hex("#AEAEAE"),
            textTertiary = hex("#999999"),
            border = hex("#303030"),
            borderStrong = hex("#535353"),
            accent = hex("#F3F3F3"),
            link = hex("#A2BCFF"),
            syntaxKeyword = hex("#CE9EFF"),
            syntaxString = hex("#8DE6AD"),
            syntaxNumber = hex("#FFAE72"),
            syntaxComment = hex("#AEAEAE"),
            syntaxType = hex("#79C5FF"),
            diffAddedFill = hex("#14361D"),
            diffRemovedFill = hex("#461516"),
            glassDiffAddedFill = hex("#6BD586", 0.14),
            glassDiffRemovedFill = hex("#F17471", 0.14),
            diffAddedText = hex("#6BD586"),
            diffRemovedText = hex("#F17471"),
            swatchCanvas = hex("#000000"),
            swatchRing = hex("#535353"),
            swatchAccent = hex("#F3F3F3"),
        ),
    )
}
