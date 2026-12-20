package org.polyfrost.mediasession.internal.windows.com

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference

internal val combase: Combase by lazy { Native.loadLibrary("combase", Combase::class.java) as Combase }

internal interface Combase : Library {
    fun CoInitializeEx(reserved: Pointer?, flags: Int): Int
    fun CoUninitialize()
    fun RoInitialize(initType: Int): Int
    fun RoGetActivationFactory(classId: Pointer, iid: Pointer, factory: PointerByReference): Int
    fun WindowsCreateString(source: WString, length: Int, string: PointerByReference): Int
    fun WindowsDeleteString(string: Pointer?): Int
    fun WindowsGetStringRawBuffer(string: Pointer, length: IntByReference?): Pointer?
    fun CoCreateInstance(classId: Pointer, outer: Pointer?, context: Int, iid: Pointer, result: PointerByReference): Int
    fun CoTaskMemFree(memory: Pointer?)
}
