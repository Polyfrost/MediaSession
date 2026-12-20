package org.polyfrost.mediasession.internal.linux

import org.polyfrost.mediasession.MediaCommand
import org.polyfrost.mediasession.MediaInfo
import org.polyfrost.mediasession.internal.MediaBackend
import org.polyfrost.mediasession.internal.apps.Processes
import org.polyfrost.mediasession.internal.linux.dbus.DBusAddress
import org.polyfrost.mediasession.internal.linux.dbus.DBusConnection
import org.polyfrost.mediasession.internal.linux.dbus.DBusErrorException
import org.polyfrost.mediasession.internal.linux.dbus.DBusMessage
import org.polyfrost.mediasession.internal.linux.dbus.DBusPath
import org.polyfrost.mediasession.internal.linux.dbus.DBusTimeoutException
import java.nio.file.Files
import java.nio.file.Path

internal object LinuxMedia : MediaBackend {
    private const val PATH = "/org/mpris/MediaPlayer2"
    private const val ROOT = "org.mpris.MediaPlayer2"
    private const val PLAYER = "org.mpris.MediaPlayer2.Player"
    private const val BUS = "org.freedesktop.DBus"
    private const val BUS_PATH = "/org/freedesktop/DBus"
    private const val PROPERTIES = "org.freedesktop.DBus.Properties"
    private const val PLAYERCTLD = "playerctld"
    private const val NO_TRACK = "/org/mpris/MediaPlayer2/TrackList/NoTrack"
    private const val REDISCOVER_MS = 30_000L
    private const val PLAYER_TIMEOUT_MS = 500L
    private const val COMMAND_TIMEOUT_MS = 1000L
    private const val BACKOFF_START_MS = 10_000L
    private const val BACKOFF_MAX_MS = 60_000L
    private val OBJECT_PATH = Regex("/([A-Za-z0-9_]+(/[A-Za-z0-9_]+)*)?")
    private val MATCH_RULES = listOf(
        "type='signal',sender='$BUS',interface='$BUS',member='NameOwnerChanged',arg0namespace='$ROOT'",
        "type='signal',interface='$PLAYER',member='Seeked'",
        "type='signal',interface='$PROPERTIES',member='PropertiesChanged',path='$PATH',arg0='$PLAYER'",
    )

    private class Identity(val owner: String, val appName: String, val processId: Long)

    private class Backoff(var until: Long, var step: Long)

    private var connection: DBusConnection? = null
    private var players = emptyList<String>()
    private var discoveredAt = 0L
    private var ownersChanged = false
    private val owners = HashMap<String, String>()
    private val identities = HashMap<String, Identity>()
    private val timelines = HashMap<String, Long>()
    private val backoffs = HashMap<String, Backoff>()

    fun isAvailable(): Boolean = DBusAddress.session().any { Files.exists(it.path) }

    @Synchronized
    override fun poll(): List<MediaInfo> {
        val bus = connect() ?: return emptyList()
        return try {
            bus.drain()
            discover(bus)
            dropMirrors(players.mapNotNull { readPlayer(bus, it) })
        } catch (_: Exception) {
            close()
            emptyList()
        }
    }

    override fun appName(info: MediaInfo): String? = Processes.owner(info.processId)?.let { Processes.appName(it) }

    @Synchronized
    override fun send(session: String, command: MediaCommand) {
        val bus = connect() ?: return
        val method = when (command) {
            MediaCommand.Previous -> "Previous"
            MediaCommand.Toggle -> "PlayPause"
            MediaCommand.Next -> "Next"
            MediaCommand.Play -> "Play"
            MediaCommand.Pause -> "Pause"
        }
        guarded { bus.call(session, PATH, PLAYER, method, timeoutMs = COMMAND_TIMEOUT_MS) }
    }

    @Synchronized
    override fun seek(session: String, positionMs: Long) {
        val bus = connect() ?: return
        guarded {
            val target = positionMs.coerceAtLeast(0L) * 1000L
            val metadata = bus.call(session, PATH, PROPERTIES, "Get", PLAYER, "Metadata", timeoutMs = COMMAND_TIMEOUT_MS)
                .firstOrNull() as? Map<*, *>
            val trackId = (metadata?.get("mpris:trackid") as? String)?.takeIf { it != NO_TRACK && OBJECT_PATH.matches(it) }
            if (trackId != null) {
                bus.call(session, PATH, PLAYER, "SetPosition", DBusPath(trackId), target, timeoutMs = COMMAND_TIMEOUT_MS)
            } else {
                val current = micros(
                    bus.call(session, PATH, PROPERTIES, "Get", PLAYER, "Position", timeoutMs = COMMAND_TIMEOUT_MS).firstOrNull(),
                )
                bus.call(session, PATH, PLAYER, "Seek", target - current, timeoutMs = COMMAND_TIMEOUT_MS)
            }
        }
    }

    @Synchronized
    override fun close() {
        connection?.close()
        connection = null
        players = emptyList()
        discoveredAt = 0L
        ownersChanged = false
        owners.clear()
        identities.clear()
        timelines.clear()
        backoffs.clear()
    }

    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (_: DBusTimeoutException) {
        } catch (_: DBusErrorException) {
        } catch (_: Exception) {
            close()
        }
    }

    private fun connect(): DBusConnection? {
        connection?.let { return it }
        return runCatching {
            DBusConnection.session().also { bus ->
                bus.onSignal = ::onSignal
                bus.call(BUS, BUS_PATH, BUS, "AddMatch", MATCH_RULES[0])
                for (rule in MATCH_RULES.drop(1)) runCatching { bus.call(BUS, BUS_PATH, BUS, "AddMatch", rule) }
                connection = bus
            }
        }.getOrNull()
    }

    private fun onSignal(message: DBusMessage) {
        when {
            message.member == "NameOwnerChanged" -> ownersChanged = true
            message.iface == PLAYER && message.member == "Seeked" ->
                message.sender?.let { timelines[it] = System.currentTimeMillis() }
            message.iface == PROPERTIES && message.member == "PropertiesChanged" -> {
                if (message.body.firstOrNull() != PLAYER) return
                val changed = message.body.getOrNull(1) as? Map<*, *>
                val invalidated = message.body.getOrNull(2) as? List<*>
                if (changed?.containsKey("Metadata") == true || invalidated?.contains("Metadata") == true) {
                    message.sender?.let { timelines[it] = System.currentTimeMillis() }
                }
            }
        }
    }

    private fun discover(bus: DBusConnection) {
        val now = System.currentTimeMillis()
        if (!ownersChanged && now - discoveredAt < REDISCOVER_MS) return
        ownersChanged = false
        discoveredAt = now
        @Suppress("UNCHECKED_CAST")
        val names = (bus.call(BUS, BUS_PATH, BUS, "ListNames").firstOrNull() as? List<String>)
            .orEmpty()
            .filter { it.startsWith(MPRIS_PREFIX) && !isPlayerctld(it) }
        val found = LinkedHashMap<String, String>()
        for (name in names) {
            try {
                (bus.call(BUS, BUS_PATH, BUS, "GetNameOwner", name).firstOrNull() as? String)?.let { found[name] = it }
            } catch (_: DBusErrorException) {
            }
        }
        owners.clear()
        owners.putAll(found)
        players = found.keys.toList()
        identities.keys.retainAll { identities[it]?.owner == found[it] }
        timelines.keys.retainAll(found.values.toSet())
        backoffs.keys.retainAll(found.keys)
    }

    private fun isPlayerctld(name: String): Boolean {
        val short = name.removePrefix(MPRIS_PREFIX)
        return short == PLAYERCTLD || short.startsWith("$PLAYERCTLD.")
    }

    private fun readPlayer(bus: DBusConnection, name: String): MediaInfo? {
        val now = System.currentTimeMillis()
        val backoff = backoffs[name]
        if (backoff != null && now < backoff.until) return null
        return try {
            val before = System.currentTimeMillis()
            val props = bus.call(name, PATH, PROPERTIES, "GetAll", PLAYER, timeoutMs = PLAYER_TIMEOUT_MS).firstOrNull() as? Map<*, *>
            val sampled = (before + System.currentTimeMillis()) / 2
            backoffs.remove(name)
            val identity = identity(bus, name)
            mprisInfo(name, props ?: return null, identity.appName, identity.processId, timelines[owners[name]] ?: 0L, sampled)
        } catch (_: DBusTimeoutException) {
            val step = backoff?.let { (it.step * 2).coerceAtMost(BACKOFF_MAX_MS) } ?: BACKOFF_START_MS
            backoffs[name] = Backoff(System.currentTimeMillis() + step, step)
            null
        } catch (_: DBusErrorException) {
            null
        }
    }

    private fun identity(bus: DBusConnection, name: String): Identity {
        val owner = owners[name].orEmpty()
        identities[name]?.takeIf { it.owner == owner }?.let { return it }
        val raw = try {
            bus.call(name, PATH, PROPERTIES, "Get", ROOT, "Identity", timeoutMs = PLAYER_TIMEOUT_MS).firstOrNull() as? String
        } catch (_: DBusErrorException) {
            null
        }
        val pid = try {
            (bus.call(BUS, BUS_PATH, BUS, "GetConnectionUnixProcessID", name, timeoutMs = PLAYER_TIMEOUT_MS).firstOrNull() as? Number)
                ?.toLong() ?: 0L
        } catch (_: DBusErrorException) {
            0L
        }
        val appName = raw?.trim().orEmpty().takeUnless { it == "Chromium" && isRebranded(pid) }.orEmpty()
        return Identity(owner, appName, pid).also { identities[name] = it }
    }

    private fun isRebranded(processId: Long): Boolean {
        val executable = runCatching { Files.readSymbolicLink(Path.of("/proc/$processId/exe")).fileName.toString() }.getOrNull()
        return executable != null && !executable.contains("chrom", ignoreCase = true)
    }
}
