package org.polyfrost.mediasession.internal.linux

import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.apps.AppNames

private const val PLASMA = "${MPRIS_PREFIX}plasma-browser-integration"

internal fun dropMirrors(infos: List<MediaInfo>): List<MediaInfo> {
    val mirrors = infos.filter { it.player == PLASMA }
    if (mirrors.isEmpty()) return infos
    val dropped = HashSet<MediaInfo>()
    for (mirror in mirrors) {
        val twins = infos.filter { it !== mirror && AppNames.isBrowser(AppNames.known(it.player)) && sameTitle(it, mirror) }
        if (twins.isEmpty()) continue
        if (score(mirror) > twins.maxOf(::score)) dropped += twins else dropped += mirror
    }
    return infos.filterNot { it in dropped }
}

private fun sameTitle(a: MediaInfo, b: MediaInfo): Boolean =
    a.title.isNotBlank() && a.title.trim().equals(b.title.trim(), ignoreCase = true)

private fun score(info: MediaInfo): Int = (if (info.positionEstimated) 0 else 1) + (if (info.lengthMs > 0) 1 else 0)
