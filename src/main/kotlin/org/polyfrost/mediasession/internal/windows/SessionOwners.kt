package org.polyfrost.mediasession.internal.windows

import com.sun.jna.Native
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import org.polyfrost.mediasession.internal.windows.com.Com
import org.polyfrost.mediasession.internal.windows.com.combase
import org.polyfrost.mediasession.internal.windows.com.guid
import org.polyfrost.mediasession.internal.windows.com.takeString

internal object SessionOwners {
    private const val CLSCTX_LOCAL_SERVER = 0x4
    private const val CLSCTX_NO_CODE_DOWNLOAD = 0x400
    private const val MAX_FAILURES = 5

    private val CLSID_MANAGER by lazy { guid("bcbb9860-c012-4ad7-a938-6e337ae6aba5") }
    private val IID_MANAGERS by lazy {
        listOf(
            guid("3b6a7908-ce07-4ba9-878c-6e4a15db5e5b"),
            guid("a7052211-8b56-43c4-8f26-12852f7303a3"),
        )
    }
    private val IID_SESSIONS by lazy {
        listOf(
            guid("431268cf-7477-4285-950b-6f892a944712"),
            guid("b363bb85-9230-436b-92dc-516e7ad29a85"),
        )
    }

    private var manager: Com? = null
    private var failures = 0

    fun list(): List<SessionOwner> {
        if (failures >= MAX_FAILURES) return emptyList()
        val owners = runCatching { read() }.getOrNull()
        if (owners == null || owners.isNotEmpty() && owners.all { it.processId == 0L }) {
            failures++
            close()
            return emptyList()
        }
        failures = 0
        return owners
    }

    fun close() {
        manager?.let { runCatching { it.close() } }
        manager = null
    }

    private fun read(): List<SessionOwner>? {
        val manager = manager ?: create()?.also { manager = it } ?: return null
        val count = IntByReference()
        val array = PointerByReference()
        if (manager.call(7, count, array) < 0) return null
        val items = array.value ?: return if (count.value == 0) emptyList() else null
        val sessions = try {
            List(count.value) { items.getPointer(it.toLong() * Native.POINTER_SIZE)?.let(::Com) }
        } finally {
            combase.CoTaskMemFree(items)
        }
        return sessions.map { session ->
            session?.use { runCatching { owner(it) }.getOrNull() } ?: SessionOwner("", 0L, 0L)
        }
    }

    private fun owner(item: Com): SessionOwner? =
        IID_SESSIONS.firstNotNullOfOrNull { item.child(0, it) }?.use { session ->
            SessionOwner(appId(session), session.int(8).toLong() and 0xFFFFFFFFL, session.handle(7))
        }

    private fun appId(session: Com): String {
        val result = PointerByReference()
        return if (session.call(4, result) < 0) "" else result.value?.let(::takeString).orEmpty()
    }

    private fun Com.handle(index: Int): Long = if (Native.POINTER_SIZE == 8) long(index) else int(index).toLong()

    private fun create(): Com? = IID_MANAGERS.firstNotNullOfOrNull { iid ->
        val result = PointerByReference()
        val context = CLSCTX_LOCAL_SERVER or CLSCTX_NO_CODE_DOWNLOAD
        if (combase.CoCreateInstance(CLSID_MANAGER, null, context, iid, result) < 0) null else result.value?.let(::Com)
    }
}
