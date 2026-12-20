package org.polyfrost.mediasession.internal.lyrics.matching

internal enum class Version(pattern: String, val inline: Boolean = false) {
    Live("""^live$|^live\s(?:at|in|from|on|version|sessions?|performance|@|\d)|\blive$|\blive\s(?:at|in|from|on|version)\b|\bunplugged\b|\baudiotree\b|\btiny desk\b"""),
    Acoustic("""\bacoustic\b|\bstripped\b"""),
    Remix("""\b(?:remix|rmx|rework|bootleg|mashup|mixed)\b|\bmix$"""),
    Cover("""\bcover(?:ed)?\b|\boriginally performed\b|\bin the style of\b|翻唱|翻自"""),
    Instrumental("""\binstrumental\b|^inst\.?$|\boff vocal\b|\bbacking\s?track\b|伴奏"""),
    Karaoke("""\bkaraoke\b"""),
    SpedUp("""\bsped[\s-]?up\b|\bspeed[\s-]?up\b|\bnightcore\b""", inline = true),
    Slowed("""\bslowed\b|\bdaycore\b""", inline = true),
    Demo("""\bdemo\b"""),
    Piano("""\b(?:piano|orchestral|strings?)\s(?:version|ver)\b|^(?:piano|orchestral)$"""),
    Short("""\btv[\s-](?:size|edit|ver(?:sion)?)\b|\banime edit\b|\bshort ver(?:sion)?\b"""),
    Extended("""\bextended\b"""),
    Acapella("""\ba\s?cappella\b|\bacapella\b"""),
    Rerecorded("""\b\S+['’]s\sversion\b"""),
    ;

    val regex = Regex(pattern, RegexOption.IGNORE_CASE)
}
