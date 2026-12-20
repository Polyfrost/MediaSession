package org.polyfrost.mediasession.internal.linux.dbus

import java.io.ByteArrayOutputStream

internal class DBusWriter {
    private val out = ByteArrayOutputStream()

    fun bytes(): ByteArray = out.toByteArray()

    fun align(n: Int) {
        while (out.size() % n != 0) out.write(0)
    }

    fun byte(value: Int) = out.write(value)

    fun raw(bytes: ByteArray) = out.write(bytes)

    fun int(value: Int) {
        align(4)
        for (shift in 0..24 step 8) out.write(value shr shift and 0xFF)
    }

    fun long(value: Long) {
        align(8)
        for (shift in 0..56 step 8) out.write((value shr shift and 0xFF).toInt())
    }

    fun string(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        int(bytes.size)
        out.write(bytes)
        out.write(0)
    }

    fun field(code: Int, type: Char, value: String) {
        align(8)
        byte(code)
        byte(1)
        byte(type.code)
        byte(0)
        string(value)
    }
}
