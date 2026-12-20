package org.polyfrost.mediasession.internal.windows.com

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

internal class Com(val pointer: Pointer) : AutoCloseable {
    private var released = false

    private fun slot(index: Int): Function {
        check(!released) { "COM object used after release" }
        return Function.getFunction(pointer.getPointer(0).getPointer(index.toLong() * Native.POINTER_SIZE))
    }

    fun call(index: Int, vararg args: Any?): Int = slot(index).invokeInt(arrayOf<Any?>(pointer, *args))

    fun child(index: Int, vararg args: Any?): Com? {
        val result = PointerByReference()
        if (call(index, *args, result) < 0) return null
        return result.value?.let(::Com)
    }

    fun string(index: Int): String {
        val result = PointerByReference()
        if (call(index, result) < 0) return ""
        val handle = result.value ?: return ""
        return try {
            val length = IntByReference()
            val buffer = combase.WindowsGetStringRawBuffer(handle, length)
            if (buffer == null) "" else String(buffer.getCharArray(0, length.value))
        } finally {
            combase.WindowsDeleteString(handle)
        }
    }

    fun long(index: Int): Long {
        val value = Memory(8)
        return if (call(index, value) >= 0) value.getLong(0) else 0L
    }

    fun bool(index: Int): Boolean {
        val value = Memory(1)
        return call(index, value) >= 0 && value.getByte(0).toInt() != 0
    }

    fun double(index: Int): Double {
        val value = Memory(8)
        return if (call(index, value) >= 0) value.getDouble(0) else 0.0
    }

    fun int(index: Int): Int {
        val value = Memory(4)
        return if (call(index, value) >= 0) value.getInt(0) else 0
    }

    fun await(): Com? = awaited { child(8) }

    fun awaitBool(): Boolean = awaited { bool(8) } == true

    private fun <T> awaited(results: () -> T?): T? {
        val info = child(0, IID_ASYNC_INFO) ?: return null
        val status = info.use {
            val deadline = System.currentTimeMillis() + ASYNC_TIMEOUT_MS
            var current = it.int(7)
            while (current == ASYNC_STARTED && System.currentTimeMillis() < deadline) {
                try {
                    Thread.sleep(2)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
                current = it.int(7)
            }
            current
        }
        return if (status == ASYNC_COMPLETED) results() else null
    }

    override fun close() {
        if (released) return
        call(RELEASE)
        released = true
    }

    private companion object {
        const val RELEASE = 2
        const val ASYNC_TIMEOUT_MS = 2000L
        const val ASYNC_STARTED = 0
        const val ASYNC_COMPLETED = 1
        val IID_ASYNC_INFO by lazy { guid("00000036-0000-0000-c000-000000000046") }
    }
}
