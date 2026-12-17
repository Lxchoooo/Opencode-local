package ai.opencode.feature.composer.modelpicker

import ai.opencode.server.model.ModelSearch
import ai.opencode.server.model.OpenCodeModel

/** Identity of the ranked list: case, accents and ignored punctuation do not change the results. */
internal fun String.onePickerSearchKey(): String = ModelSearch.normalize(this)

/** IME Go is a pick only for a real search, not an implicit pick from the browse list. */
internal fun resolveOnePickerSearchPick(
    models: List<OpenCodeModel>,
    query: String,
    favorites: Set<String>,
    recents: List<String>,
): ModelSearch.ResolvedPick? {
    val searchKey = query.onePickerSearchKey()
    if (searchKey.isEmpty()) return null
    return ModelSearch.resolvePick(models, searchKey, favorites, recents)
}
