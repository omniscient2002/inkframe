package dev.inkframe

import java.io.File
import java.nio.file.Files

/** Publish the validated copy under its existing shelf ID. */
internal fun restoreMissingShelfCopy(destination: File, prepare: (File) -> Unit) {
    check(!destination.exists()) { "This shelf item already has a file." }
    val parent = requireNotNull(destination.parentFile)
    val staging = Files.createTempDirectory(parent.toPath(), "shelf-restore-").toFile()
    try {
        val replacement = File(staging, destination.name)
        prepare(replacement)
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        Files.move(replacement.toPath(), destination.toPath())
    } finally {
        staging.deleteRecursively()
    }
}
