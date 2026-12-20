package org.polyfrost.mediasession.internal.linux.dbus

import java.io.Closeable
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.SelectionKey
import java.nio.channels.Selector
import java.nio.channels.SocketChannel

internal class DBusConnection private constructor(private val channel: SocketChannel) : Closeable {
    private val selector = Selector.open().also { channel.register(it, SelectionKey.OP_READ) }
    private var serial = 0
    private var inbox = ByteArray(INBOX_SIZE)
    private var inboxLength = 0

    var onSignal: (DBusMessage) -> Unit = {}

    @Synchronized
    fun call(
        destination: String,
        path: String,
        iface: String,
        member: String,
        vararg args: Any,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): List<Any?> {
        val id = ++serial
        write(ByteBuffer.wrap(DBusMessage.encodeCall(id, destination, path, iface, member, args)))
        val deadline = deadline(timeoutMs)
        while (true) {
            val message = read(deadline)
            when {
                message.type == DBusMessage.METHOD_RETURN && message.replySerial == id -> {
                    if (message.malformed) throw DBusErrorException("malformed reply")
                    return message.body
                }
                message.type == DBusMessage.ERROR && message.replySerial == id ->
                    throw DBusErrorException("${message.error}: ${message.body.firstOrNull()}")
                message.type == DBusMessage.SIGNAL -> onSignal(message)
            }
        }
    }

    @Synchronized
    fun drain() {
        for (round in 0 until MAX_DRAIN_READS) if (readAvailable() == 0) break
        while (true) {
            val message = parseBuffered() ?: break
            if (message.type == DBusMessage.SIGNAL) onSignal(message)
        }
    }

    override fun close() {
        runCatching { selector.close() }
        runCatching { channel.close() }
    }

    private fun write(buffer: ByteBuffer) {
        val deadline = deadline(DEFAULT_TIMEOUT_MS)
        while (buffer.hasRemaining()) {
            if (channel.write(buffer) == 0) {
                if (System.nanoTime() - deadline > 0) throw DBusException("write timed out")
                Thread.sleep(1)
            }
        }
    }

    private fun connect(address: UnixDomainSocketAddress) {
        val deadline = deadline(DEFAULT_TIMEOUT_MS)
        if (channel.connect(address)) return
        while (!channel.finishConnect()) {
            if (System.nanoTime() - deadline > 0) throw DBusException("connect timed out")
            Thread.sleep(1)
        }
    }

    private fun authenticate() {
        val uid = DBusAddress.uid().toString().toByteArray().joinToString("") { "%02x".format(it) }
        write(ByteBuffer.wrap("\u0000AUTH EXTERNAL $uid\r\n".toByteArray()))
        val reply = readLine(deadline(DEFAULT_TIMEOUT_MS))
        if (!reply.startsWith("OK")) throw DBusException("auth rejected: $reply")
        write(ByteBuffer.wrap("BEGIN\r\n".toByteArray()))
        call("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus", "Hello")
    }

    private fun readLine(deadline: Long): String {
        while (true) {
            val line = String(inbox, 0, inboxLength, Charsets.ISO_8859_1)
            val end = line.indexOf("\r\n")
            if (end >= 0) {
                consume(end + 2)
                return line.substring(0, end)
            }
            if (inboxLength > MAX_AUTH_LINE) throw DBusException("auth failed")
            awaitInput(deadline)
        }
    }

    private fun awaitInput(deadline: Long) {
        while (readAvailable() == 0) {
            val remaining = deadline - System.nanoTime()
            if (remaining <= 0) throw DBusTimeoutException("timed out")
            selector.select((remaining / 1_000_000L).coerceAtLeast(1L))
            selector.selectedKeys().clear()
        }
    }

    private fun consume(count: Int) {
        System.arraycopy(inbox, count, inbox, 0, inboxLength - count)
        inboxLength -= count
    }

    private fun read(deadline: Long): DBusMessage {
        while (true) {
            parseBuffered()?.let { return it }
            awaitInput(deadline)
        }
    }

    private fun readAvailable(): Int {
        if (inboxLength == inbox.size) inbox = inbox.copyOf(inbox.size * 2)
        val count = channel.read(ByteBuffer.wrap(inbox, inboxLength, inbox.size - inboxLength))
        if (count < 0) throw DBusException("connection closed")
        inboxLength += count
        return count
    }

    private fun parseBuffered(): DBusMessage? {
        if (inboxLength < 16) return null
        val order = when (inbox[0].toInt().toChar()) {
            'l' -> ByteOrder.LITTLE_ENDIAN
            'B' -> ByteOrder.BIG_ENDIAN
            else -> throw DBusException("bad endianness marker")
        }
        if (inbox[3].toInt() != 1) throw DBusException("bad protocol version")
        val head = ByteBuffer.wrap(inbox, 0, 16).order(order)
        val bodyLength = head.getInt(4)
        val fieldsLength = head.getInt(12)
        if (bodyLength < 0 || bodyLength > MAX_MESSAGE || fieldsLength < 0 || fieldsLength > MAX_MESSAGE) {
            throw DBusException("bad message length")
        }
        val total = ((16 + fieldsLength + 7) and 7.inv()) + bodyLength
        if (total > MAX_MESSAGE) throw DBusException("bad message length")
        if (inboxLength < total) {
            if (inbox.size < total) inbox = inbox.copyOf(total)
            return null
        }
        val whole = inbox.copyOf(total)
        consume(total)
        if (inbox.size > INBOX_SIZE * 16 && inboxLength < INBOX_SIZE) inbox = inbox.copyOf(INBOX_SIZE)
        return try {
            DBusMessage.decode(whole)
        } catch (_: RuntimeException) {
            throw DBusException("bad message header")
        }
    }

    companion object {
        private const val DEFAULT_TIMEOUT_MS = 2000L
        private const val MAX_MESSAGE = 16 * 1024 * 1024
        private const val INBOX_SIZE = 4096
        private const val MAX_DRAIN_READS = 256
        private const val MAX_AUTH_LINE = 512

        fun session(): DBusConnection {
            var failure: Throwable = DBusException("no usable session bus address")
            for (address in DBusAddress.session()) {
                try {
                    return open(address)
                } catch (e: Exception) {
                    failure = e
                }
            }
            throw failure
        }

        private fun open(address: UnixDomainSocketAddress): DBusConnection {
            val channel = SocketChannel.open(StandardProtocolFamily.UNIX)
            try {
                channel.configureBlocking(false)
                return DBusConnection(channel).apply {
                    connect(address)
                    authenticate()
                }
            } catch (e: Exception) {
                runCatching { channel.close() }
                throw e
            }
        }

        private fun deadline(timeoutMs: Long): Long = System.nanoTime() + timeoutMs * 1_000_000L
    }
}
