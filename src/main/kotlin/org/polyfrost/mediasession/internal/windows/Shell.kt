package org.polyfrost.mediasession.internal.windows

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import org.polyfrost.mediasession.internal.windows.com.Com
import org.polyfrost.mediasession.internal.windows.com.combase
import org.polyfrost.mediasession.internal.windows.com.guid
import org.polyfrost.mediasession.internal.windows.com.takeString

internal object Shell {
    private const val APPS_FOLDER = "shell:AppsFolder\\"
    private const val COINIT_APARTMENTTHREADED = 0x2
    private const val COINIT_DISABLE_OLE1DDE = 0x4

    private val IID_SHELL_ITEM by lazy { guid("43826d1e-e718-42ee-bc55-a1e261c37bfe") }

    private val shell32: Shell32 by lazy { Native.loadLibrary("shell32", Shell32::class.java) as Shell32 }

    private interface Shell32 : Library {
        fun SHCreateItemFromParsingName(path: WString, context: Pointer?, iid: Pointer, item: PointerByReference): Int
    }

    fun appName(appId: String): String? {
        val initialized = combase.CoInitializeEx(null, COINIT_APARTMENTTHREADED or COINIT_DISABLE_OLE1DDE)
        try {
            val item = PointerByReference()
            if (shell32.SHCreateItemFromParsingName(WString(APPS_FOLDER + appId), null, IID_SHELL_ITEM, item) < 0) return null
            return item.value?.let(::Com)?.use(::displayName)
        } finally {
            if (initialized >= 0) combase.CoUninitialize()
        }
    }

    private fun displayName(item: Com): String? {
        val name = PointerByReference()
        if (item.call(5, 0, name) < 0) return null
        return name.value?.let(::takeString)?.trim()?.ifEmpty { null }
    }
}
