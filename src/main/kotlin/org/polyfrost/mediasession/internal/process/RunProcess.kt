package org.polyfrost.mediasession.internal.process

import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

internal fun runProcess(command: List<String>, timeoutSeconds: Long = 3L): String? = runCatching {
    val process = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    try {
        process.outputStream.close()
        val out = StringBuffer()
        val reader = thread(isDaemon = true) { runCatching { out.append(process.inputStream.bufferedReader().readText()) } }
        if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) return null
        reader.join(1000L)
        if (process.exitValue() == 0) out.toString() else null
    } finally {
        process.destroyForcibly()
    }
}.getOrNull()
