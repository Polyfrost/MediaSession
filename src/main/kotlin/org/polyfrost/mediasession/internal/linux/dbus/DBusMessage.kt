package org.polyfrost.mediasession.internal.linux.dbus

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class DBusMessage(
    val type: Int,
    val replySerial: Int,
    val member: String?,
    val error: String?,
    val body: List<Any?>,
    val sender: String? = null,
    val iface: String? = null,
    val malformed: Boolean = false,
) {
    companion object {
        private const val METHOD_CALL = 1
        const val METHOD_RETURN = 2
        const val ERROR = 3
        const val SIGNAL = 4

        private const val FIELD_PATH = 1
        private const val FIELD_INTERFACE = 2
        private const val FIELD_MEMBER = 3
        private const val FIELD_ERROR_NAME = 4
        private const val FIELD_REPLY_SERIAL = 5
        private const val FIELD_DESTINATION = 6
        private const val FIELD_SENDER = 7
        private const val FIELD_SIGNATURE = 8

        fun encodeCall(id: Int, destination: String, path: String, iface: String, member: String, args: Array<out Any>): ByteArray {
            val signature = StringBuilder()
            val bodyWriter = DBusWriter()
            for (arg in args) {
                when (arg) {
                    is String -> {
                        signature.append('s')
                        bodyWriter.string(arg)
                    }
                    is DBusPath -> {
                        signature.append('o')
                        bodyWriter.string(arg.value)
                    }
                    is Long -> {
                        signature.append('x')
                        bodyWriter.long(arg)
                    }
                    else -> throw IllegalArgumentException("unsupported argument ${arg::class.java.name}")
                }
            }
            val body = bodyWriter.bytes()
            val fields = DBusWriter().apply {
                field(FIELD_PATH, 'o', path)
                field(FIELD_INTERFACE, 's', iface)
                field(FIELD_MEMBER, 's', member)
                field(FIELD_DESTINATION, 's', destination)
                if (signature.isNotEmpty()) {
                    align(8)
                    byte(FIELD_SIGNATURE)
                    byte(1)
                    byte('g'.code)
                    byte(0)
                    byte(signature.length)
                    signature.forEach { byte(it.code) }
                    byte(0)
                }
            }.bytes()

            val header = DBusWriter().apply {
                byte('l'.code)
                byte(METHOD_CALL)
                byte(0)
                byte(1)
                int(body.size)
                int(id)
                int(fields.size)
                raw(fields)
                align(8)
            }.bytes()

            return header + body
        }

        fun decode(whole: ByteArray): DBusMessage {
            val order = if (whole[0] == 'l'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
            val head = ByteBuffer.wrap(whole).order(order)
            val bodyStart = (16 + head.getInt(12) + 7) and 7.inv()
            val reader = DBusReader(ByteBuffer.wrap(whole).order(order))
            reader.position = 12
            var replySerial = 0
            var member: String? = null
            var error: String? = null
            var sender: String? = null
            var iface: String? = null
            var signature = ""
            @Suppress("UNCHECKED_CAST")
            for (field in reader.read("a(yv)") as List<List<Any?>>) {
                when ((field[0] as Number).toInt()) {
                    FIELD_INTERFACE -> iface = field[1] as String
                    FIELD_ERROR_NAME -> error = field[1] as String
                    FIELD_REPLY_SERIAL -> replySerial = (field[1] as Number).toInt()
                    FIELD_MEMBER -> member = field[1] as String
                    FIELD_SENDER -> sender = field[1] as String
                    FIELD_SIGNATURE -> signature = field[1] as String
                }
            }
            reader.position = bodyStart
            var malformed = false
            val body = try {
                reader.readAll(signature)
            } catch (_: RuntimeException) {
                malformed = true
                emptyList()
            } catch (_: DBusException) {
                malformed = true
                emptyList()
            }
            return DBusMessage(
                type = head.get(1).toInt(),
                replySerial = replySerial,
                member = member,
                error = error,
                body = body,
                sender = sender,
                iface = iface,
                malformed = malformed,
            )
        }
    }
}
