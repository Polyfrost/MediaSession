package org.polyfrost.mediasession.internal.macos

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.polyfrost.mediasession.MediaCommand
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.MediaBackend
import org.polyfrost.mediasession.internal.json.child
import org.polyfrost.mediasession.internal.json.flag
import org.polyfrost.mediasession.internal.json.long
import org.polyfrost.mediasession.internal.json.number
import org.polyfrost.mediasession.internal.json.string
import org.polyfrost.mediasession.internal.process.runProcess
import org.polyfrost.mediasession.mediaInfo
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal object MacMedia : MediaBackend {
    private const val BACKOFF_START_MS = 1000L
    private const val BACKOFF_MAX_MS = 60_000L
    private const val HEALTHY_RUN_MS = 300_000L
    private const val MAX_RECORD_CHARS = 12 * 1024 * 1024
    private const val REAP_WAIT_MS = 2000L
    private const val JOIN_WAIT_MS = 3000L
    private const val COMMAND_PLAY = 0
    private const val COMMAND_PAUSE = 1
    private const val COMMAND_TOGGLE = 2
    private const val COMMAND_NEXT = 4
    private const val COMMAND_PREVIOUS = 5

    private val lock = Any()

    @Volatile
    private var adapter: MacAdapter? = null

    private var payload: JsonObject? = null
    private var streamThread: Thread? = null
    private var process: Process? = null
    private var artSource: String? = null
    private var artBytes: ByteArray? = null

    fun isAvailable(): Boolean = MacAdapter.isBundled()

    override fun poll(): List<MediaInfo> {
        synchronized(lock) {
            if (streamThread == null) startStream()
            return listOfNotNull(payload?.let { parse(it, System.currentTimeMillis()) })
        }
    }

    override fun art(session: String): ByteArray? = synchronized(lock) {
        val current = payload ?: return null
        if (identity(current) != session) return null
        artwork(current.string("artworkData"))
    }

    override fun appName(info: MediaInfo): String? = MacApps.name(info)

    override fun send(session: String, command: MediaCommand) {
        val id = when (command) {
            MediaCommand.Previous -> COMMAND_PREVIOUS
            MediaCommand.Toggle -> COMMAND_TOGGLE
            MediaCommand.Next -> COMMAND_NEXT
            MediaCommand.Play -> COMMAND_PLAY
            MediaCommand.Pause -> COMMAND_PAUSE
        }
        run(session, "send", id.toString())
    }

    override fun seek(session: String, positionMs: Long) {
        run(session, "seek", (positionMs.coerceAtLeast(0L) * 1000L).toString())
    }

    override fun close() {
        val running: Thread?
        val stopping: Process?
        synchronized(lock) {
            running = streamThread
            stopping = process
            streamThread = null
            process = null
            payload = null
            artSource = null
            artBytes = null
        }
        stopping?.destroyForcibly()
        running?.interrupt()
        try {
            running?.join(JOIN_WAIT_MS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    private fun parse(json: JsonObject, nowMs: Long): MediaInfo? {
        val title = json.string("title").orEmpty()
        val artist = json.string("artist").orEmpty()
        if (title.isEmpty() && artist.isEmpty()) return null

        val playing = json.flag("playing")
        val elapsedKnown = json.has("elapsedTimeMicros") && json.has("timestampEpochMicros")
        val elapsed = (json.long("elapsedTimeMicros") ?: 0L) / 1000L
        val timestamp = (json.long("timestampEpochMicros") ?: 0L) / 1000L
        val reportedRate = json.number("playbackRate") ?: 1.0
        val rate = if (reportedRate <= 0.0 && playing) 1.0 else reportedRate
        val length = ((json.long("durationMicros") ?: 0L) / 1000L).coerceAtLeast(0L)
        val usable = elapsedKnown && timestamp > 0L && (elapsed != 0L || length != 0L)
        val position = if (playing) elapsed + ((nowMs - timestamp).coerceAtLeast(0L) * rate).toLong() else elapsed
        val player = identity(json)

        return mediaInfo(player) {
            this.title = title.ifEmpty { player }
            this.artist = artist
            album = json.string("album").orEmpty()
            processId = (json.long("processIdentifier") ?: 0L).coerceAtLeast(0L)
            this.playing = playing
            if (usable) {
                positionMs = if (length > 0L) position.coerceIn(0L, length) else position.coerceAtLeast(0L)
            } else {
                positionEstimated = true
                positionMs = 0L
            }
            timelineAtMs = timestamp.coerceAtLeast(0L)
            lengthMs = length
            val skippable = !json.flag("prohibitsSkip")
            canPrevious = skippable
            canNext = skippable
            canToggle = true
            canPlay = true
            canPause = true
            canSeek = length > 0L
            sampledAtMs = nowMs
            this.rate = rate
        }
    }

    private fun merge(current: JsonObject?, line: String): JsonObject? {
        val record = runCatching { JsonParser.parseString(line) }.getOrNull()?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return current
        val update = record.child("payload") ?: return current
        val merged = if (record.flag("diff") && current != null) current.deepCopy() else JsonObject()
        for ((key, value) in update.entrySet()) {
            if (value.isJsonNull) merged.remove(key) else merged.add(key, value)
        }
        return merged
    }

    private fun identity(json: JsonObject): String =
        json.string("parentApplicationBundleIdentifier") ?: json.string("bundleIdentifier") ?: "macos"

    private fun run(session: String, vararg args: String) {
        val ready = adapter ?: return
        val current = synchronized(lock) { payload?.let(::identity) }
        if (current != session) return
        runProcess(ready.command(*args))
    }

    private fun artwork(base64: String?): ByteArray? {
        if (base64 == null) return null
        if (base64 != artSource) {
            artSource = base64
            artBytes = runCatching { Base64.getMimeDecoder().decode(base64) }.getOrNull()
        }
        return artBytes
    }

    private fun startStream() {
        streamThread = thread(isDaemon = true, name = "MediaSession Stream") { streamLoop() }
    }

    private fun isCurrent(): Boolean = synchronized(lock) { streamThread === Thread.currentThread() }

    private fun streamLoop() {
        var backoff = BACKOFF_START_MS
        while (isCurrent() && !Thread.currentThread().isInterrupted) {
            val started = System.currentTimeMillis()
            var received = false
            try {
                val ready = adapter ?: MacAdapter.install()?.also { adapter = it }
                if (ready != null) received = runStream(ready)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {
            }
            if (!isCurrent() || Thread.currentThread().isInterrupted) return
            synchronized(lock) {
                payload = null
            }
            if (received || System.currentTimeMillis() - started >= HEALTHY_RUN_MS) backoff = BACKOFF_START_MS
            try {
                Thread.sleep(backoff)
            } catch (_: InterruptedException) {
                return
            }
            backoff = (backoff * 2).coerceAtMost(BACKOFF_MAX_MS)
        }
    }

    private fun launch(command: List<String>): Process? {
        val started = ProcessBuilder(command)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        synchronized(lock) {
            if (streamThread !== Thread.currentThread()) {
                started.destroyForcibly()
                return null
            }
            process = started
        }
        started.outputStream.close()
        return started
    }

    private fun reap(started: Process) {
        started.destroyForcibly()
        try {
            started.waitFor(REAP_WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        synchronized(lock) {
            if (process === started) process = null
        }
    }

    private fun runStream(adapter: MacAdapter): Boolean {
        val started = launch(adapter.command("stream", "--micros", "--debounce=100")) ?: return false
        var received = false
        try {
            started.inputStream.bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    if (line.length > MAX_RECORD_CHARS) continue
                    synchronized(lock) {
                        if (streamThread !== Thread.currentThread()) return received
                        val next = merge(payload, line)
                        if (next !== payload) {
                            payload = next
                            received = true
                        }
                    }
                }
            }
        } finally {
            reap(started)
        }
        return received
    }
}
