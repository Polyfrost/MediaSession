package org.polyfrost.mediasession.internal.lyrics.matching

import kotlin.math.abs

internal class TrackMatcher(private val track: TrackQuery) {
    private class Wanted(val title: ParsedTitle, val artist: String)

    private val wanted: List<Wanted> = track.names
        .filter { name -> track.names.none { it.artist != name.artist && it.artist.isNotEmpty() && isMember(name.artist, it.artist) } }
        .map { Wanted(parseTitle(it.title, it.artist), it.artist) }
    private val versions = wanted.first().title.versions
    private val remixer = wanted.first().title.remixer

    fun <T> match(candidates: List<Candidate<T>>): List<Match<T>> {
        val matched = candidates.mapNotNull(::match)
        val known = matched.filter { it.credit != Credit.TitleOnly }.ifEmpty { matched.takeIf(::sameArtist).orEmpty() }
        val credited = known.filter { it.credit == Credit.Full }.ifEmpty { known }
        val timed = if (track.lengthMs > 0) credited else nearUsualLength(credited)
        return timed.sortedWith(
            compareBy<Match<T>>({ !it.sameVersion }, { tier(it.lengthDiffMs) }, { !it.exactTitle }, { it.lengthDiffMs ?: 0L }),
        )
    }

    private fun tier(diff: Long?): Int = when {
        diff == null -> 2
        diff <= SAME_RECORDING_MS -> 0
        diff <= NEAR_RECORDING_MS -> 1
        else -> 2
    }

    private fun <T> sameArtist(matches: List<Match<T>>): Boolean {
        val first = matches.firstOrNull()?.artist ?: return false
        return matches.all { credit(it.artist, first, emptyList()) != null }
    }

    private fun <T> nearUsualLength(matches: List<Match<T>>): List<Match<T>> {
        val lengths = matches.filter { it.sameVersion }.mapNotNull { it.lengthMs }
        val usual = lengths.maxByOrNull { length -> lengths.count { abs(it - length) <= SAME_RECORDING_MS } } ?: return matches
        return matches.map { it.copy(lengthDiffMs = it.lengthMs?.let { length -> abs(length - usual) }) }
            .filter { it.lengthDiffMs == null || it.lengthDiffMs <= SAME_RECORDING_MS || !it.sameVersion }
    }

    private fun <T> match(candidate: Candidate<T>): Match<T>? {
        val title = parseTitle(candidate.title, candidate.artist)
        val diff = if (track.lengthMs > 0 && candidate.lengthMs != null) abs(candidate.lengthMs - track.lengthMs) else null
        if ((Version.Instrumental in title.versions) != (Version.Instrumental in versions)) return null
        if ((Version.Karaoke in title.versions) != (Version.Karaoke in versions)) return null
        val sameVersion = title.versions == versions && sameRemixer(title.remixer)
        if (!sameVersion && (Version.Remix in title.versions || Version.Remix in versions)) return null
        var best: Match<T>? = null
        for (name in wanted) {
            val exact = name.title.full == title.full
            if (!exact && !sameTitle(name.title, title, candidate.otherTitles, diff)) continue
            val credit = when {
                name.artist.isEmpty() -> Credit.TitleOnly.takeIf { exact && sameVersion && diff != null && diff <= TITLE_ONLY_MS }
                else -> credit(candidate.artist, name.artist, title.guests + name.title.guests)
                    ?.takeIf { it == Credit.Full || diff == null && track.lengthMs <= 0 || diff != null && diff <= NEAR_RECORDING_MS }
                    ?: Credit.OtherScript.takeIf { sameVersion && otherScript(candidate, name, title, diff) }
            } ?: continue
            if (best == null || credit < best.credit || credit == best.credit && exact && !best.exactTitle) {
                best = Match(candidate.item, candidate.artist, candidate.lengthMs, diff, sameVersion, credit, exact)
            }
        }
        return best
    }

    private fun sameRemixer(other: String): Boolean = remixer.isEmpty() || other.isEmpty() || remixer in other || other in remixer

    private fun sameTitle(wanted: ParsedTitle, found: ParsedTitle, others: List<String>, diff: Long?): Boolean {
        if (wanted.forms.any { it in found.forms }) return true
        if (others.any { titleKey(it) in wanted.forms }) return true
        if (diff != null && diff > NEAR_RECORDING_MS) return false
        val (short, long) = listOf(wanted.words, found.words).sortedBy { it.size }
        val shared = short.sumOf { it.length }
        if (shared < MIN_PART_LENGTH || shared < long.sumOf { it.length } * MIN_PART_SHARE) return false
        val rest = when (short) {
            long.take(short.size) -> long.drop(short.size)
            long.takeLast(short.size) -> long.dropLast(short.size)
            else -> return false
        }
        return rest.none { word -> word.any(Char::isDigit) }
    }

    private fun credit(found: String, wanted: String, guests: List<String>): Credit? {
        val key = artistKey(found)
        val wantedKey = artistKey(wanted)
        if (key.isEmpty()) return null
        if (key == wantedKey) return Credit.Full
        val members = splitArtists(found).map(::artistKey)
        if (wantedKey in members || guests.any { artistKey(it) == wantedKey }) return Credit.Full
        val wantedMembers = splitArtists(wanted).map(::artistKey)
        if (members.size > 1 && members.toSet() == wantedMembers.toSet()) return Credit.Full
        if (key in wantedMembers || members.any { it.length >= MIN_MEMBER_LENGTH && it in wantedMembers }) return Credit.Partial
        val (short, long) = listOf(artistWords(found), artistWords(wanted)).sortedBy { it.size }
        val phrase = short.sumOf { it.length } >= MIN_PHRASE_LENGTH && long.windowed(short.size).any { it == short }
        return Credit.Partial.takeIf { phrase }
    }

    private fun <T> otherScript(candidate: Candidate<T>, name: Wanted, title: ParsedTitle, diff: Long?): Boolean {
        if (diff == null || candidate.artist.isEmpty()) return false
        if (candidate.artist.any(Char::isForeignLetter) == name.artist.any(Char::isForeignLetter)) return false
        if (title.full !in name.title.forms) return false
        if (diff <= OTHER_SCRIPT_ALBUM_MS && track.album.isNotBlank() && albumKey(track.album) == albumKey(candidate.album)) return true
        return diff <= OTHER_SCRIPT_MS && title.full.length >= MIN_DISTINCT_TITLE
    }

    private fun isMember(artist: String, of: String): Boolean =
        artistKey(artist) != artistKey(of) && splitArtists(of).any { artistKey(it) == artistKey(artist) }

    private fun artistWords(artist: String): List<String> =
        ARTIST_WORD.findAll(artist).map { normalize(it.value) }.filter { it.isNotEmpty() && it != "the" && it != "and" }.toList()

    private fun albumKey(album: String): String = titleKey(album.replace(ALBUM_KIND, ""))

    private companion object {
        const val TITLE_ONLY_MS = 1500L
        const val OTHER_SCRIPT_MS = 250L
        const val OTHER_SCRIPT_ALBUM_MS = 1500L
        const val MIN_DISTINCT_TITLE = 8
        const val MIN_PART_LENGTH = 8
        const val MIN_PART_SHARE = 0.5
        const val MIN_MEMBER_LENGTH = 3
        const val MIN_PHRASE_LENGTH = 5
        val ALBUM_KIND = Regex("""\s+-\s+(?:single|ep)\s*$""", RegexOption.IGNORE_CASE)
        val ARTIST_WORD = Regex("""[^\s,;/&+•|~]+""")
    }
}
