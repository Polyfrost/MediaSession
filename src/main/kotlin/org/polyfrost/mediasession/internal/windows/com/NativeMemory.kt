package org.polyfrost.mediasession.internal.windows.com

import com.sun.jna.Memory
import com.sun.jna.Pointer
import java.nio.ByteBuffer
import java.util.UUID

private const val MAX_CHARS = 32_768

internal fun guid(text: String): Memory {
    val uuid = UUID.fromString(text)
    val high = uuid.mostSignificantBits
    return Memory(16).apply {
        setInt(0, (high ushr 32).toInt())
        setShort(4, (high ushr 16).toShort())
        setShort(6, high.toShort())
        write(8, ByteBuffer.allocate(8).putLong(uuid.leastSignificantBits).array(), 0, 8)
    }
}

internal fun takeString(text: Pointer): String = try {
    var length = 0
    while (length < MAX_CHARS && text.getChar(length * 2L) != '\u0000') length++
    String(text.getCharArray(0, length))
} finally {
    combase.CoTaskMemFree(text)
}
