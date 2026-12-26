package com.amidexe.smplbike

import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

internal class WorkoutPedalTrace(
    private val directory: File,
    private val appVersion: String,
    private val keepRides: Int = 12,
    private val partBytes: Long = 4L * 1024 * 1024,
) {
    fun append(id: String, line: String) {
        val file = file(id) ?: return
        val header = "schema=1 app=$appVersion workout=$id\n"
        val bytes = "$line\n".toByteArray()
        if (file.length() > 0 && file.length() + bytes.size > partBytes) {
            Files.move(file.toPath(), previous(id).toPath(), REPLACE_EXISTING)
        }
        val fresh = file.length() == 0L
        if (fresh) directory.mkdirs()
        FileOutputStream(file, true).use { output ->
            if (fresh) output.write(header.toByteArray())
            output.write(bytes)
        }
        if (fresh) prune(id)
    }

    fun copy(id: String, openOutput: () -> OutputStream): Boolean {
        val current = file(id) ?: return false
        val parts = listOf(previous(id), current).filter(File::isFile)
        if (parts.isEmpty()) return false
        openOutput().use { output ->
            parts.forEach { part -> part.inputStream().use { it.copyTo(output) } }
        }
        return true
    }

    fun contains(id: String): Boolean =
        file(id)?.let { it.isFile || previous(id).isFile } == true

    fun delete(id: String) {
        file(id)?.let {
            Files.deleteIfExists(it.toPath())
            Files.deleteIfExists(previous(id).toPath())
        }
    }

    private fun prune(current: String) {
        val recent = directory.listFiles().orEmpty().filter {
            it.isFile && it.name.endsWith(".log") && !it.name.endsWith(".previous.log")
        }.sortedByDescending(File::lastModified)
        recent.filterNot { it.nameWithoutExtension == current }.drop(keepRides - 1).forEach {
            delete(it.nameWithoutExtension)
        }
    }

    private fun file(id: String): File? {
        val canonical = runCatching { UUID.fromString(id).toString() }.getOrNull()
        return if (canonical == id) directory.resolve("$id.log") else null
    }

    private fun previous(id: String) = directory.resolve("$id.previous.log")
}
