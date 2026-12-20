package org.polyfrost.mediasession.internal.session

import org.polyfrost.mediasession.MediaInfo
import java.util.concurrent.TimeUnit

internal class PositionTracker {
    private class State(var info: MediaInfo, var atNanos: Long) {
        var position = 0.0
        var staleTimeline = 0L
        var staleLength = 0L
    }

    private val states = HashMap<String, State>()

    fun update(sessions: List<MediaInfo>, nowNanos: Long, nowMs: Long): List<MediaInfo> {
        val tracked = sessions.map { track(it, nowNanos, nowMs) }
        states.values.removeIf { nowNanos - it.atNanos > KEEP_NANOS }
        return tracked
    }

    fun seek(session: String, positionMs: Long, nowNanos: Long) {
        val state = states[session] ?: return
        state.position = positionMs.toDouble()
        state.atNanos = nowNanos
    }

    fun clear() = states.clear()

    private fun track(info: MediaInfo, nowNanos: Long, nowMs: Long): MediaInfo {
        val state = states.getOrPut(info.session) { State(info, nowNanos) }
        advance(state, info, nowNanos, nowMs)
        state.info = info
        state.atNanos = nowNanos

        if (!info.positionEstimated && state.staleTimeline == 0L) {
            state.position = info.positionAt(nowMs).toDouble()
            return info
        }
        val length = if (state.staleTimeline != 0L && info.lengthMs == state.staleLength) 0L else info.lengthMs
        if (length > 0 && state.position > length + REPEAT_SLACK_MS) state.position %= length.toDouble()
        return info.copy(positionMs = state.position.toLong(), positionEstimated = true, lengthMs = length, sampledAtMs = nowMs)
    }

    private fun advance(state: State, info: MediaInfo, nowNanos: Long, nowMs: Long) {
        val last = state.info
        val elapsed = ((nowNanos - state.atNanos) / NANOS_PER_MS).coerceIn(0.0, MAX_STEP_MS)
        if (sameTrack(last, info)) {
            if (last.playing) state.position += elapsed * last.rate
            if (info.timelineAtMs != state.staleTimeline) state.staleTimeline = 0L
            return
        }
        state.position = if (last.playing && info.playing) (elapsed / 2).coerceAtMost(MAX_LEAD_MS) * info.rate else 0.0
        val stale = !info.positionEstimated &&
            info.timelineAtMs != 0L &&
            info.timelineAtMs == last.timelineAtMs &&
            info.positionAt(nowMs) > STALE_POSITION_MS
        state.staleTimeline = if (stale) info.timelineAtMs else 0L
        state.staleLength = last.lengthMs
    }

    private companion object {
        const val NANOS_PER_MS = 1_000_000.0
        const val STALE_POSITION_MS = 5_000L
        const val REPEAT_SLACK_MS = 2_000L
        const val MAX_LEAD_MS = 500.0
        const val MAX_STEP_MS = 60_000.0
        val KEEP_NANOS = TimeUnit.SECONDS.toNanos(3)
    }
}

internal fun sameTrack(a: MediaInfo, b: MediaInfo): Boolean =
    a.title == b.title && (a.artist == b.artist || a.artist.isBlank() || b.artist.isBlank())
