package com.fader.mobil.radio.aa

/** Where Android Auto's search should look, inferred from the last browse node. */
enum class AaSearchScope {
    RADIO,
    RADIO_COUNTRIES,
    RADIO_GENRES,
    FOLDER,
    LIST,
    GENERAL,
}

fun aaSearchScope(parentId: String?): AaSearchScope = when {
    parentId == null || parentId == "root" -> AaSearchScope.GENERAL
    parentId == RadioAaIds.COUNTRIES -> AaSearchScope.RADIO_COUNTRIES
    parentId == RadioAaIds.GENRES -> AaSearchScope.RADIO_GENRES
    parentId == RadioAaIds.ROOT || parentId.startsWith("radio:") -> AaSearchScope.RADIO
    parentId.startsWith("folder:") -> AaSearchScope.FOLDER
    parentId == "favorites" || parentId == "queue" || parentId.startsWith("playlist:") ->
        AaSearchScope.LIST
    else -> AaSearchScope.GENERAL
}
