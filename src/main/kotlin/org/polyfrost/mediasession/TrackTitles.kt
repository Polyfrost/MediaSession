package org.polyfrost.mediasession

private const val TITLE_NOISE =
    """remaster(?:ed)?|official|music|video|audio|lyrics?|visuali[sz]er|mono|stereo|version|radio|edit(?:ed)?|deluxe|bonus|track|explicit|clean|hd|hq|4k|m/?v|anniversary|edition|single|album|original(?:\smix)?|\d{4}(?:\smix)?"""
private const val ALL_NOISE = """(?:$TITLE_NOISE)(?:[\s,&/]+(?:$TITLE_NOISE))*"""
private const val FEAT = """(?:feat\.?|ft\.?|featuring)\s"""
private const val ORIGIN = """from\s(?:the\s)?(?:original\s|netflix\s|animated\s)?(?:series|movie|film|motion picture|soundtrack|musical|game|anime)\b"""
private val BRACKETED_NOISE =
    Regex("""\s*[(\[]\s*(?:$ALL_NOISE|$FEAT[^)\]]*|$ORIGIN[^)\]]*)\s*[)\]]""", RegexOption.IGNORE_CASE)
private val DASHED_NOISE = Regex("""\s+[-–—|]\s+(?:$ALL_NOISE|$FEAT[^-–—]*|$ORIGIN.*)\s*$""", RegexOption.IGNORE_CASE)
private val TRAILING_NOISE =
    Regex("""(?<=\S)\s+official\s(?:(?:music|lyrics?|hd|4k)\s)?(?:video|audio|m/?v|visuali[sz]er)\s*$""", RegexOption.IGNORE_CASE)

/** Strips tags like `(Official Video)`, `[Remastered 2011]`, `- Radio Edit` and featured artists from [title]. Returns [title] if nothing would remain. */
fun cleanTitle(title: String): String =
    title.replace(BRACKETED_NOISE, "").replace(DASHED_NOISE, "").replace(TRAILING_NOISE, "").trim().ifEmpty { title }
