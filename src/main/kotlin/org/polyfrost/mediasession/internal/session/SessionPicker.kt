package org.polyfrost.mediasession.internal.session

import org.polyfrost.mediasession.MediaFilter
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.apps.AppNames

internal fun pickSession(
    sessions: List<MediaInfo>,
    filter: MediaFilter,
    lastActive: String?,
): MediaInfo? {
    val accepted = sessions.filter { info -> filter.sources.all { it.isBlank() } || filter.sources.any { AppNames.matches(info, it) } }
    val playing = accepted.filter { it.playing }
    if (playing.isEmpty()) {
        return accepted.firstOrNull { it.session == lastActive }
            ?: accepted.firstOrNull()
    }
    return playing.maxWithOrNull(
        compareBy<MediaInfo>(
            { filter.preferMusicApps && !AppNames.isBrowser(it) },
            { it.session == lastActive },
        ),
    )
}
