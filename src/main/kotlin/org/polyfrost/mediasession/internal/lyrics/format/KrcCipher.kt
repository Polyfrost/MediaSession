package org.polyfrost.mediasession.internal.lyrics.format

import org.polyfrost.mediasession.internal.http.readLimited
import java.util.zip.InflaterInputStream

private val KRC_KEY = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)

internal fun decryptKrc(raw: ByteArray): String {
    require(raw.size > 4 && String(raw, 0, 4, Charsets.US_ASCII) == "krc1") { "not a KRC file" }
    val data = ByteArray(raw.size - 4) { (raw[it + 4].toInt() xor KRC_KEY[it % KRC_KEY.size]).toByte() }
    return InflaterInputStream(data.inputStream()).use { it.readLimited() }.toString(Charsets.UTF_8)
}
