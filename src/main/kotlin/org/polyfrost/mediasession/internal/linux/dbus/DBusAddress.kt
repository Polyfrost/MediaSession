package org.polyfrost.mediasession.internal.linux.dbus

import java.io.ByteArrayOutputStream
import java.net.UnixDomainSocketAddress
import java.nio.file.Files
import java.nio.file.Path

internal object DBusAddress {
    fun session(): List<UnixDomainSocketAddress> {
        val addresses = parse(System.getenv("DBUS_SESSION_BUS_ADDRESS").orEmpty()).toMutableList()
        runCatching {
            val runtime = System.getenv("XDG_RUNTIME_DIR") ?: "/run/user/${uid()}"
            UnixDomainSocketAddress.of(Path.of(runtime, "bus"))
        }.getOrNull()?.takeIf { it !in addresses }?.let { addresses += it }
        return addresses
    }

    private fun parse(address: String): List<UnixDomainSocketAddress> {
        val result = ArrayList<UnixDomainSocketAddress>()
        for (entry in address.split(';')) {
            if (!entry.startsWith("unix:")) continue
            val params = HashMap<String, String>()
            for (pair in entry.removePrefix("unix:").split(',')) {
                val split = pair.indexOf('=')
                if (split > 0) params[pair.substring(0, split)] = unescape(pair.substring(split + 1))
            }
            val opened = params["path"]?.let { runCatching { UnixDomainSocketAddress.of(Path.of(it)) }.getOrNull() }
            if (opened != null) result += opened
        }
        return result
    }

    private fun unescape(value: String): String {
        val bytes = value.toByteArray(Charsets.UTF_8)
        val out = ByteArrayOutputStream()
        var i = 0
        while (i < bytes.size) {
            val hex = if (bytes[i] == '%'.code.toByte() && i + 2 < bytes.size) hexPair(bytes[i + 1], bytes[i + 2]) else -1
            if (hex >= 0) {
                out.write(hex)
                i += 3
            } else {
                out.write(bytes[i].toInt())
                i++
            }
        }
        return String(out.toByteArray(), Charsets.UTF_8)
    }

    private fun hexPair(high: Byte, low: Byte): Int {
        val h = Character.digit(high.toInt().toChar(), 16)
        val l = Character.digit(low.toInt().toChar(), 16)
        return if (h < 0 || l < 0) -1 else h * 16 + l
    }

    fun uid(): Int = Files.getAttribute(Path.of("/proc/self"), "unix:uid") as Int
}
