package org.polyfrost.mediasession.internal.linux.dbus

import java.nio.ByteBuffer

internal class DBusReader(private val buffer: ByteBuffer) {
    private var depth = 0

    var position: Int
        get() = buffer.position()
        set(value) {
            buffer.position(value)
        }

    fun readAll(signature: String): List<Any?> {
        if (signature.length > MAX_SIGNATURE) throw DBusException("signature too long")
        val values = ArrayList<Any?>()
        var i = 0
        while (i < signature.length) {
            val end = typeEnd(signature, i, 0)
            values += read(signature.substring(i, end))
            i = end
        }
        return values
    }

    fun read(type: String): Any? = when (type[0]) {
        'y' -> buffer.get().toInt() and 0xFF
        'b' -> uint() != 0L
        'n' -> {
            align(2)
            buffer.short.toInt()
        }
        'q' -> {
            align(2)
            buffer.short.toInt() and 0xFFFF
        }
        'i' -> {
            align(4)
            buffer.int
        }
        'u', 'h' -> uint()
        'x', 't' -> {
            align(8)
            buffer.long
        }
        'd' -> {
            align(8)
            buffer.double
        }
        's', 'o' -> string(uint())
        'g' -> signature()
        'v' -> nested { variant() }
        'a' -> nested { array(type.substring(1)) }
        '(', '{' -> nested { struct(type) }
        else -> throw DBusException("unsupported type $type")
    }

    private fun variant(): Any? {
        val type = signature()
        if (type.isEmpty() || typeEnd(type, 0, 0) != type.length) throw DBusException("bad variant signature")
        return read(type)
    }

    private fun struct(type: String): List<Any?> {
        align(8)
        val fields = ArrayList<Any?>()
        var i = 1
        while (i < type.length - 1) {
            val end = typeEnd(type, i, 0)
            fields += read(type.substring(i, end))
            i = end
        }
        if (type[0] == '{' && fields.size != 2) throw DBusException("bad dict entry")
        return fields
    }

    private fun array(element: String): Any {
        val length = uint()
        align(alignment(element[0]))
        if (length > buffer.remaining()) throw DBusException("bad array length")
        val end = buffer.position() + length.toInt()
        if (element[0] == '{') {
            val map = LinkedHashMap<Any?, Any?>()
            while (buffer.position() < end) {
                val entry = read(element) as List<*>
                map[entry[0]] = entry[1]
            }
            checkEnd(end)
            return map
        }
        val list = ArrayList<Any?>()
        while (buffer.position() < end) list += read(element)
        checkEnd(end)
        return list
    }

    private fun checkEnd(end: Int) {
        if (buffer.position() != end) throw DBusException("array overran its length")
    }

    private inline fun <T> nested(read: () -> T): T {
        if (++depth > MAX_DEPTH) throw DBusException("nested too deep")
        return read().also { depth-- }
    }

    private fun signature(): String = string(buffer.get().toLong() and 0xFF)

    private fun string(length: Long): String {
        if (length >= buffer.remaining()) throw DBusException("bad string length")
        val bytes = ByteArray(length.toInt())
        buffer.get(bytes)
        if (buffer.get().toInt() != 0) throw DBusException("unterminated string")
        return String(bytes, Charsets.UTF_8)
    }

    private fun uint(): Long {
        align(4)
        return buffer.int.toLong() and 0xFFFFFFFFL
    }

    private fun align(n: Int) {
        buffer.position((buffer.position() + n - 1) and (n - 1).inv())
    }

    private fun alignment(type: Char): Int = when (type) {
        'y', 'g', 'v' -> 1
        'n', 'q' -> 2
        'x', 't', 'd', '(', '{' -> 8
        else -> 4
    }

    private fun typeEnd(signature: String, start: Int, level: Int): Int {
        if (level > MAX_DEPTH || start >= signature.length) throw DBusException("bad signature")
        val close = when (signature[start]) {
            'a' -> return typeEnd(signature, start + 1, level + 1)
            '(' -> ')'
            '{' -> '}'
            else -> return start + 1
        }
        var i = start + 1
        while (i < signature.length && signature[i] != close) i = typeEnd(signature, i, level + 1)
        if (i == start + 1 || i >= signature.length) throw DBusException("bad signature")
        return i + 1
    }

    private companion object {
        const val MAX_DEPTH = 64
        const val MAX_SIGNATURE = 255
    }
}
