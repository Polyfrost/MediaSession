package org.polyfrost.mediasession.internal.macos

import org.polyfrost.mediasession.internal.process.runProcess
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest

internal class MacAdapter private constructor(private val prefix: List<String>) {
    fun command(vararg args: String): List<String> = prefix + args

    companion object {
        private const val PERL = "/usr/bin/perl"
        private const val DITTO = "/usr/bin/ditto"
        private const val RESOURCES = "/org/polyfrost/mediasession/macos/"
        private const val SCRIPT_RESOURCE = "${RESOURCES}mediaremote-adapter.pl"
        private const val FRAMEWORK_RESOURCE = "${RESOURCES}MediaRemoteAdapter.framework.zip"
        private const val EXTRACT_WAIT_SECONDS = 60L

        fun isBundled(): Boolean = File(PERL).canExecute() && hasResource(SCRIPT_RESOURCE) && hasResource(FRAMEWORK_RESOURCE)

        private fun hasResource(name: String): Boolean = MacAdapter::class.java.getResource(name) != null

        fun install(): MacAdapter? {
            val zip = MacAdapter::class.java.getResourceAsStream(FRAMEWORK_RESOURCE)?.use { it.readAllBytes() } ?: return null
            val scriptBytes = MacAdapter::class.java.getResourceAsStream(SCRIPT_RESOURCE)?.use { it.readAllBytes() } ?: return null

            val hash = MessageDigest.getInstance("SHA-256").digest(zip + scriptBytes).take(8).joinToString("") { "%02x".format(it) }
            val cache = File(System.getProperty("user.home"), "Library/Caches/mediasession-mediaremote")
            val root = cache.resolve(hash)
            val readyScript = root.resolve("mediaremote-adapter.pl")
            val readyFramework = root.resolve("MediaRemoteAdapter.framework")
            if (readyScript.isFile && readyFramework.isDirectory) return adapterFor(readyScript, readyFramework)

            cache.mkdirs()
            val staging = Files.createTempDirectory(cache.toPath(), "staging-").toFile()
            try {
                val archive = staging.resolve("framework.zip").apply { writeBytes(zip) }
                staging.resolve("mediaremote-adapter.pl").writeBytes(scriptBytes)
                val extracted = runProcess(listOf(DITTO, "-x", "-k", archive.path, staging.path), EXTRACT_WAIT_SECONDS) != null
                if (!extracted || !staging.resolve("MediaRemoteAdapter.framework").isDirectory) return null
                archive.delete()
                val moved = runCatching { Files.move(staging.toPath(), root.toPath(), StandardCopyOption.ATOMIC_MOVE) }.isSuccess
                if (!moved && !(readyScript.isFile && readyFramework.isDirectory)) {
                    root.deleteRecursively()
                    runCatching { Files.move(staging.toPath(), root.toPath(), StandardCopyOption.ATOMIC_MOVE) }
                }
            } finally {
                staging.deleteRecursively()
            }
            return if (readyScript.isFile && readyFramework.isDirectory) adapterFor(readyScript, readyFramework) else null
        }

        private fun adapterFor(script: File, framework: File) = MacAdapter(listOf(PERL, script.path, framework.path))
    }
}
