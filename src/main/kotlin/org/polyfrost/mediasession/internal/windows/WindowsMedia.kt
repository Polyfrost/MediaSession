package org.polyfrost.mediasession.internal.windows

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import org.polyfrost.mediasession.MediaCommand
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.MediaBackend
import org.polyfrost.mediasession.internal.apps.AppNames
import org.polyfrost.mediasession.internal.apps.Processes
import org.polyfrost.mediasession.internal.art.MAX_ART_BYTES
import org.polyfrost.mediasession.internal.windows.com.Com
import org.polyfrost.mediasession.internal.windows.com.combase
import org.polyfrost.mediasession.internal.windows.com.guid
import org.polyfrost.mediasession.mediaInfo
import java.io.ByteArrayOutputStream

internal object WindowsMedia : MediaBackend {
    private const val MANAGER_CLASS = "Windows.Media.Control.GlobalSystemMediaTransportControlsSessionManager"
    private const val EPOCH_DELTA_MS = 11_644_473_600_000L
    private const val TICKS_PER_MS = 10_000L
    private const val DAY_MS = 86_400_000L
    private const val MAX_TIMELINE_MS = 365 * DAY_MS
    private const val CLOCK_SKEW_MS = 1_000L
    private const val STATUS_PLAYING = 4
    private const val APPLE_MUSIC = "AppleInc.AppleMusicWin_"
    private const val APPLE_MUSIC_SEPARATOR = " \u2014 "
    private const val CHUNK = 64 * 1024

    private val IID_MANAGER_STATICS by lazy { guid("2050c4ee-11a0-57de-aed7-c97c70338245") }
    private val IID_STREAM by lazy { guid("0000000c-0000-0000-c000-000000000046") }
    private val IID_RANDOM_ACCESS_STREAM by lazy { guid("905a0fe1-bc53-11df-8c49-001e4fc686da") }

    private val shcore: Shcore by lazy { Native.loadLibrary("shcore", Shcore::class.java) as Shcore }

    private val initialized = ThreadLocal<Boolean>()
    private var manager: Com? = null
    private val refs = ArrayList<Com>()
    private var reads = emptyList<SessionRead>()
    private var names = emptyMap<String, String>()
    private val art = HashMap<String, CachedArt>()

    private class SessionRead(
        val session: Com,
        val owner: SessionOwner?,
        val info: MediaInfo,
        val startTicks: Long,
        val artKey: String,
        val thumbnail: Com?,
    )

    private interface Shcore : Library {
        fun CreateStreamOverRandomAccessStream(stream: Pointer, iid: Pointer, result: PointerByReference): Int
    }

    fun isAvailable(): Boolean =
        (System.getProperty("os.version").orEmpty().substringBefore('.').toIntOrNull() ?: 0) >= 10

    @Synchronized
    override fun poll(): List<MediaInfo> {
        closeRefs()
        reads = runCatching { sessions() }.getOrDefault(emptyList())
        return reads.map { it.info }
    }

    @Synchronized
    override fun art(session: String): ByteArray? =
        reads.firstOrNull { it.info.session == session }?.let { artFor(session, it.artKey, it.thumbnail) }

    override fun appName(info: MediaInfo): String? {
        val id = info.player.trim()
        val shown = if (id.isEmpty()) null else runCatching { Shell.appName(id) }.getOrNull()
        if (shown != null && !AppNames.isHost(AppNames.canonical(shown))) return shown
        val file = Processes.owner(info.processId, Executables::path) ?: return shown
        return Processes.appName(file, runCatching { Executables.descriptions(file.path) }.getOrDefault(emptyList())) ?: shown
    }

    @Synchronized
    override fun send(session: String, command: MediaCommand) {
        val slot = when (command) {
            MediaCommand.Previous -> 17
            MediaCommand.Toggle -> 20
            MediaCommand.Next -> 16
            MediaCommand.Play -> 10
            MediaCommand.Pause -> 11
        }
        val target = target(session) ?: return
        runCatching { target.session.child(slot)?.use { it.awaitBool() } }
    }

    @Synchronized
    override fun seek(session: String, positionMs: Long) {
        val target = target(session)?.takeIf { it.info.canSeek } ?: return
        val ticks = target.startTicks + positionMs.coerceIn(0L, target.info.lengthMs) * TICKS_PER_MS
        runCatching { target.session.child(24, ticks)?.use { it.awaitBool() } }
    }

    @Synchronized
    override fun close() {
        closeRefs()
        closeManager()
        SessionOwners.close()
        art.clear()
    }

    private fun target(session: String): SessionRead? {
        if (reads.none { it.info.session == session }) poll()
        return reads.firstOrNull { it.info.session == session }
    }

    private fun closeRefs() {
        reads = emptyList()
        refs.forEach { runCatching { it.close() } }
        refs.clear()
    }

    private fun closeManager() {
        manager?.let { runCatching { it.close() } }
        manager = null
    }

    private fun sessions(): List<SessionRead> {
        val list = manager()?.child(7)
        if (list == null) {
            closeManager()
            return emptyList()
        }
        val sessions = list.use { view ->
            (0 until view.int(7)).mapNotNull { index -> view.child(6, index)?.also(refs::add) }
        }
        val ids = sessions.map { it.string(6) }
        val owners = if (sessions.isEmpty()) emptyList() else SessionOwners.list()
        val reads = sessions.mapIndexedNotNull { index, session ->
            runCatching { read(session, ids[index], ownerOf(index, ids, owners)) }.getOrNull()
        }
        return named(reads).also { named -> art.keys.retainAll(named.map { it.info.session }.toSet()) }
    }

    private fun ownerOf(index: Int, ids: List<String>, owners: List<SessionOwner>): SessionOwner? {
        val id = ids[index]
        val matches = owners.filter { it.appId == id }
        return if (matches.size == ids.count { it == id }) matches[ids.take(index).count { it == id }] else null
    }

    private fun named(reads: List<SessionRead>): List<SessionRead> {
        val keys = LinkedHashSet<String>()
        for (read in reads) {
            val base = read.info.player + "#" + (read.owner?.let { "${it.processId}.${it.window}" } ?: "")
            keys += generateSequence(1) { it + 1 }.map { if (it == 1) base else "$base-$it" }.first { it !in keys }
        }
        val next = LinkedHashMap<String, String>()
        for (key in keys) names[key]?.let { next[key] = it }
        keys.forEachIndexed { index, key ->
            val id = reads[index].info.player
            if (key !in next) next[key] = if (id in next.values) key else id
        }
        names = next
        return reads.zip(keys) { read, key -> read.named(next.getValue(key)) }
    }

    private fun SessionRead.named(name: String): SessionRead =
        if (name == info.session) this else SessionRead(session, owner, info.copy(session = name), startTicks, artKey, thumbnail)

    private fun read(session: Com, id: String, owner: SessionOwner?): SessionRead? {
        val properties = session.child(7)?.use { it.await() } ?: return null
        val title: String
        var artist: String
        var album: String
        val thumbnail: Com?
        properties.use {
            title = it.string(6)
            artist = it.string(9)
            if (title.isEmpty() && artist.isEmpty()) return null
            album = it.string(10)
            thumbnail = it.child(15)?.also(refs::add)
        }
        val artKey = "$title|$artist|$album"
        if (album.isBlank() && APPLE_MUSIC_SEPARATOR in artist && id.startsWith(APPLE_MUSIC, ignoreCase = true)) {
            album = artist.substringAfter(APPLE_MUSIC_SEPARATOR).trim()
            artist = artist.substringBefore(APPLE_MUSIC_SEPARATOR).trim()
        }

        var startTicks = 0L
        val info = mediaInfo(id) {
            this.title = title.ifEmpty { id }
            this.artist = artist
            this.album = album
            processId = owner?.processId ?: 0L
            var positionEnabled = false
            session.child(9)?.use { playback ->
                playing = playback.int(7) == STATUS_PLAYING
                playback.child(10)?.use { reference -> reference.double(6).takeIf { it > 0.0 }?.let { rate = it } }
                playback.child(6)?.use { controls ->
                    canPlay = controls.bool(6)
                    canPause = controls.bool(7)
                    canNext = controls.bool(12)
                    canPrevious = controls.bool(13)
                    canToggle = controls.bool(16)
                    positionEnabled = controls.bool(20)
                }
            }
            positionEstimated = true
            session.child(8)?.use { timeline ->
                startTicks = timeline.long(6)
                applyTimeline(startTicks, timeline.long(7), timeline.long(10), timeline.long(11))
            }
            canSeek = positionEnabled && lengthMs > 0
        }
        return SessionRead(session, owner, info, startTicks, artKey, thumbnail)
    }

    private fun MediaInfo.Builder.applyTimeline(start: Long, end: Long, position: Long, updated: Long) {
        sampledAtMs = System.currentTimeMillis()
        timelineAtMs = (updated / TICKS_PER_MS - EPOCH_DELTA_MS).takeIf { it in 1..sampledAtMs + CLOCK_SKEW_MS } ?: 0L
        lengthMs = ((end - start) / TICKS_PER_MS).takeIf { it in 1..MAX_TIMELINE_MS } ?: 0L
        val reported = ((position - start) / TICKS_PER_MS).takeIf { it in 1..MAX_TIMELINE_MS } ?: 0L
        positionEstimated = lengthMs == 0L && reported == 0L
        if (positionEstimated) return
        val elapsed = if (playing && timelineAtMs > 0L) sampledAtMs - timelineAtMs else 0L
        positionMs = reported + if (elapsed in 1 until DAY_MS) (elapsed * rate).toLong().coerceAtMost(MAX_TIMELINE_MS) else 0L
        if (lengthMs > 0L) positionMs = positionMs.coerceAtMost(lengthMs)
    }

    private fun artFor(session: String, key: String, thumbnail: Com?): ByteArray? {
        val now = System.currentTimeMillis()
        val cached = art[session]?.takeIf { it.key == key }
        if (thumbnail == null || cached != null && now < cached.retryAt) return cached?.bytes
        val opened = runCatching { thumbnail.child(6)?.use { it.await() } }.getOrNull()
        val next = opened?.use { stream ->
            val size = runCatching { streamSize(stream) }.getOrDefault(-1L)
            nextArt(cached, key, size, now) { runCatching { readThumbnail(stream, it) }.getOrNull() }
        } ?: nextArt(cached, key, -1L, now) { null }
        art[session] = next
        return next.bytes
    }

    private fun streamSize(stream: Com): Long =
        stream.child(0, IID_RANDOM_ACCESS_STREAM)?.use { it.long(6) } ?: -1L

    private fun readThumbnail(randomAccess: Com, size: Long): ByteArray? {
        if (size > MAX_ART_BYTES) return null
        val result = PointerByReference()
        if (shcore.CreateStreamOverRandomAccessStream(randomAccess.pointer, IID_STREAM, result) < 0) return null
        val stream = Com(result.value ?: return null)
        stream.use {
            val out = ByteArrayOutputStream(size.toInt())
            val chunk = Memory(CHUNK.toLong())
            val read = Memory(4)
            while (out.size() < size) {
                val hr = it.call(3, chunk, minOf(CHUNK.toLong(), size - out.size()).toInt(), read)
                val count = read.getInt(0)
                if (hr < 0 || count <= 0) break
                out.write(chunk.getByteArray(0, count))
            }
            return out.toByteArray()
        }
    }

    private fun manager(): Com? {
        if (initialized.get() != true) {
            combase.RoInitialize(1)
            initialized.set(true)
        }
        manager?.let { return it }
        val className = PointerByReference()
        if (combase.WindowsCreateString(WString(MANAGER_CLASS), MANAGER_CLASS.length, className) < 0) return null
        try {
            val factory = PointerByReference()
            if (combase.RoGetActivationFactory(className.value, IID_MANAGER_STATICS, factory) < 0) return null
            val statics = Com(factory.value ?: return null)
            val created = statics.use { it.child(6)?.use { op -> op.await() } }
            return created?.also { manager = it }
        } finally {
            combase.WindowsDeleteString(className.value)
        }
    }
}
