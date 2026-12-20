package org.polyfrost.mediasession.internal.linux.dbus

import java.io.IOException

internal open class DBusException(message: String) : IOException(message)

internal class DBusTimeoutException(message: String) : DBusException(message)

internal class DBusErrorException(message: String) : DBusException(message)
