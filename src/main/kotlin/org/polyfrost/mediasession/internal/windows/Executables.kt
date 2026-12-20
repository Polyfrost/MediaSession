package org.polyfrost.mediasession.internal.windows

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

internal object Executables {
    private const val PROCESS_QUERY_LIMITED_INFORMATION = 0x1000
    private const val MAX_PATH_CHARS = 32_768
    private const val MAX_VERSION_BYTES = 1024 * 1024

    private val kernel32: Kernel32 by lazy { Native.loadLibrary("kernel32", Kernel32::class.java) as Kernel32 }
    private val version: Version by lazy { Native.loadLibrary("version", Version::class.java) as Version }

    private interface Kernel32 : Library {
        fun OpenProcess(access: Int, inherit: Int, processId: Int): Pointer?
        fun QueryFullProcessImageNameW(process: Pointer, flags: Int, name: Pointer, size: IntByReference): Int
        fun CloseHandle(handle: Pointer): Int
    }

    private interface Version : Library {
        fun GetFileVersionInfoSizeW(file: WString, handle: IntByReference): Int
        fun GetFileVersionInfoW(file: WString, handle: Int, size: Int, data: Pointer): Int
        fun VerQueryValueW(data: Pointer, path: WString, value: PointerByReference, size: IntByReference): Int
    }

    fun path(processId: Long): String? {
        val process = kernel32.OpenProcess(PROCESS_QUERY_LIMITED_INFORMATION, 0, processId.toInt()) ?: return null
        try {
            val name = Memory(MAX_PATH_CHARS * 2L)
            val size = IntByReference(MAX_PATH_CHARS)
            if (kernel32.QueryFullProcessImageNameW(process, 0, name, size) == 0) return null
            return String(name.getCharArray(0, size.value)).ifEmpty { null }
        } finally {
            kernel32.CloseHandle(process)
        }
    }

    fun descriptions(path: String): List<String> {
        val file = WString(path)
        val size = version.GetFileVersionInfoSizeW(file, IntByReference())
        if (size !in 1..MAX_VERSION_BYTES) return emptyList()
        val data = Memory(size.toLong())
        if (version.GetFileVersionInfoW(file, 0, size, data) == 0) return emptyList()
        val value = PointerByReference()
        val length = IntByReference()
        if (version.VerQueryValueW(data, WString("\\VarFileInfo\\Translation"), value, length) == 0 || length.value < 4) return emptyList()
        val translation = value.value ?: return emptyList()
        val block = "%04x%04x".format(translation.getShort(0).toInt() and 0xFFFF, translation.getShort(2).toInt() and 0xFFFF)
        return listOf("FileDescription", "ProductName").mapNotNull { key ->
            val found = version.VerQueryValueW(data, WString("\\StringFileInfo\\$block\\$key"), value, length) != 0
            if (found && length.value > 0) value.value?.let { String(it.getCharArray(0, length.value)).substringBefore('\u0000') } else null
        }
    }
}
