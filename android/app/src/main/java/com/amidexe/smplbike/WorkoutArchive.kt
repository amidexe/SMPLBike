package com.amidexe.smplbike

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

internal data class WorkoutArchiveImport(val inserted: Int, val skipped: Int, val settings: JSONObject)

internal object WorkoutArchive {
    private const val FORMAT = "smpl-bike-backup"
    private const val VERSION = 1
    const val MAX_WORKOUT_BYTES = 32 * 1024 * 1024
    const val MAX_SETTINGS_BYTES = 1024 * 1024

    fun write(output: OutputStream, settings: JSONObject, workouts: ((CyclingWorkout) -> Unit) -> Unit) {
        ZipOutputStream(output.buffered()).use { zip ->
            zip.writeEntry("manifest.json", JSONObject().put("format", FORMAT).put("version", VERSION).toString())
            zip.writeEntry("settings.json", settings.toString())
            var count = 0
            workouts { workout ->
                zip.writeEntry("workouts/${workout.id}.json", encodeWorkout(workout))
                count++
            }
            zip.writeEntry("complete.json", JSONObject().put("workouts", count).toString())
        }
    }

    fun read(input: InputStream, add: (CyclingWorkout) -> Boolean): WorkoutArchiveImport =
        ZipInputStream(input.buffered()).use { zip ->
            require(zip.nextEntry?.name == "manifest.json")
            val header = JSONObject(zip.readEntry(4096))
            require(header.getString("format") == FORMAT && header.getInt("version") == VERSION)
            require(zip.nextEntry?.name == "settings.json")
            val settings = JSONObject(zip.readEntry(MAX_SETTINGS_BYTES))
            PortableSettings.validate(settings)
            var inserted = 0
            var skipped = 0
            var entry = zip.nextEntry
            while (entry != null && entry.name != "complete.json") {
                val workout = checkNotNull(decodeWorkout(zip.readEntry(MAX_WORKOUT_BYTES)))
                require(UUID.fromString(workout.id).toString() == workout.id &&
                    entry.name == "workouts/${workout.id}.json" && workout.endedMs > workout.startedMs)
                if (add(workout)) inserted++ else skipped++
                entry = zip.nextEntry
            }
            require(entry?.name == "complete.json" &&
                JSONObject(zip.readEntry(4096)).getInt("workouts") == inserted + skipped &&
                zip.nextEntry == null)
            WorkoutArchiveImport(inserted, skipped, settings)
        }

    private fun ZipOutputStream.writeEntry(name: String, data: String) {
        putNextEntry(ZipEntry(name))
        write(data.toByteArray(Charsets.UTF_8))
        closeEntry()
    }

    private fun ZipInputStream.readEntry(limit: Int): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val length = read(buffer)
            if (length < 0) return output.toString(Charsets.UTF_8.name())
            require(output.size() + length <= limit) { "Backup entry exceeds the supported size" }
            output.write(buffer, 0, length)
        }
    }
}
