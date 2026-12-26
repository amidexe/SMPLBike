package com.amidexe.smplbike

import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

internal object CloudWorkoutBackup {
    const val FILE_NAME = "cloud-journal-v1.gzpack"
    const val MAX_BYTES = 24 * 1024 * 1024
    private const val TRANSPORT_RESERVE = 128 * 1024
    private const val MAGIC = 0x534D504C
    private const val VERSION = 1
    private const val FINISHED = 1
    private const val ACTIVE = 2
    private const val END = 0
    private const val HEADER_BYTES = 12
    private const val ENTRY_BYTES = 5

    fun budget(transportQuota: Long): Int =
        if (transportQuota < 0) MAX_BYTES
        else (transportQuota - TRANSPORT_RESERVE).coerceIn(0L, MAX_BYTES.toLong()).toInt()

    fun write(
        output: OutputStream,
        budget: Int,
        settings: JSONObject,
        newestFirst: ((CyclingWorkout) -> Boolean) -> Unit,
        active: () -> CyclingWorkout?,
    ) {
        require(budget in 1..MAX_BYTES)
        val config = compress(settings.toString(), WorkoutArchive.MAX_SETTINGS_BYTES)
        val rideBudget = budget - HEADER_BYTES - config.size - 1
        require(rideBudget >= 0) { "Cloud backup quota is too small for settings" }
        var remaining = rideBudget
        DataOutputStream(output.buffered()).use { stream ->
            stream.writeInt(MAGIC)
            stream.writeInt(VERSION)
            stream.writeBlock(config)
            newestFirst { workout ->
                if (remaining < ENTRY_BYTES) return@newestFirst false
                val encoded = encodeRide(workout) ?: return@newestFirst true
                val size = ENTRY_BYTES + encoded.size
                // A single oversized ride cannot fit even in an empty backup.
                if (size > rideBudget) return@newestFirst true
                if (size > remaining) return@newestFirst false
                stream.writeByte(FINISHED)
                stream.writeBlock(encoded)
                remaining -= size
                true
            }
            if (remaining >= ENTRY_BYTES) active()?.let { workout ->
                val encoded = encodeRide(workout)
                if (encoded != null && ENTRY_BYTES + encoded.size <= remaining) {
                    stream.writeByte(ACTIVE)
                    stream.writeBlock(encoded)
                }
            }
            stream.writeByte(END)
        }
    }

    fun restore(input: InputStream, add: (CyclingWorkout, Boolean) -> Unit): JSONObject =
        DataInputStream(input.buffered()).use { stream ->
            require(stream.readInt() == MAGIC && stream.readInt() == VERSION)
            val settings = JSONObject(stream.readBlock(WorkoutArchive.MAX_SETTINGS_BYTES))
            PortableSettings.validate(settings)
            var activeSeen = false
            while (true) {
                val type = stream.readUnsignedByte()
                if (type == END) break
                require(!activeSeen && (type == FINISHED || type == ACTIVE))
                val workout = checkNotNull(decodeWorkout(stream.readBlock(WorkoutArchive.MAX_WORKOUT_BYTES)))
                require(UUID.fromString(workout.id).toString() == workout.id)
                activeSeen = type == ACTIVE
                require(activeSeen || workout.endedMs > workout.startedMs)
                add(workout, activeSeen)
            }
            require(stream.read() == -1)
            settings
        }

    private fun encodeRide(workout: CyclingWorkout): ByteArray? {
        val bytes = encodeWorkout(workout).toByteArray(Charsets.UTF_8)
        return bytes.takeIf { it.size <= WorkoutArchive.MAX_WORKOUT_BYTES }?.let(::compress)
    }

    private fun compress(text: String, limit: Int): ByteArray {
        val bytes = text.toByteArray(Charsets.UTF_8)
        require(bytes.size <= limit)
        return compress(bytes)
    }

    private fun compress(bytes: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(bytes) }
        return output.toByteArray()
    }

    private fun DataOutputStream.writeBlock(bytes: ByteArray) {
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readBlock(limit: Int): String {
        val length = readInt()
        require(length in 1..MAX_BYTES)
        val compressed = ByteArray(length)
        readFully(compressed)
        val output = ByteArrayOutputStream()
        GZIPInputStream(compressed.inputStream()).use { input ->
            val buffer = ByteArray(8192)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                require(output.size() + count <= limit)
                output.write(buffer, 0, count)
            }
        }
        return output.toString(Charsets.UTF_8.name())
    }
}
