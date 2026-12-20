package org.polyfrost.mediasession.internal.http

import com.google.gson.JsonElement
import com.google.gson.JsonParser
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URLEncoder

private const val TIMEOUT_MS = 5000
private const val USER_AGENT = "MediaSession (https://github.com/Polyfrost/MediaSession)"

internal fun fetchText(url: String, headers: Map<String, String> = emptyMap()): String? {
    val connection = URI(url).toURL().openConnection() as HttpURLConnection
    var done = false
    try {
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = TIMEOUT_MS
        connection.setRequestProperty("User-Agent", USER_AGENT)
        for ((name, value) in headers) connection.setRequestProperty(name, value)
        val status = connection.responseCode
        if (status == HttpURLConnection.HTTP_NOT_FOUND) return null
        if (status !in 200..299) throw IOException("HTTP $status from ${connection.url.host}")
        return connection.inputStream.use { it.readLimited().toString(Charsets.UTF_8) }.also { done = true }
    } finally {
        if (!done) connection.disconnect()
    }
}

internal fun fetchJson(url: String, headers: Map<String, String> = emptyMap()): JsonElement? =
    fetchText(url, headers)?.let(JsonParser::parseString)

internal fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")
