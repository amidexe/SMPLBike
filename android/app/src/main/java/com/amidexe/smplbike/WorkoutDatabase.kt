package com.amidexe.smplbike

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

internal class WorkoutDatabase(context: Context) : SQLiteOpenHelper(context, NAME, null, 1) {
    private val legacy = context.getSharedPreferences("workouts", Context.MODE_PRIVATE)

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("PRAGMA auto_vacuum = FULL")
        db.execSQL("""CREATE TABLE rides (
            row_id INTEGER PRIMARY KEY,
            id TEXT NOT NULL UNIQUE,
            active INTEGER NOT NULL,
            started_ms INTEGER NOT NULL,
            header TEXT NOT NULL
        )""")
        db.execSQL("CREATE INDEX ride_history ON rides(active, started_ms DESC)")
        db.execSQL("CREATE UNIQUE INDEX single_active_ride ON rides(active) WHERE active = 1")
        db.execSQL("""CREATE TABLE samples (
            ride INTEGER NOT NULL REFERENCES rides(row_id) ON DELETE CASCADE,
            stream INTEGER NOT NULL,
            position INTEGER NOT NULL,
            time_ms INTEGER NOT NULL,
            value REAL NOT NULL,
            watts REAL,
            segment_start INTEGER NOT NULL,
            PRIMARY KEY (ride, stream, position)
        ) WITHOUT ROWID""")
        db.execSQL("CREATE TABLE metadata (name TEXT PRIMARY KEY NOT NULL) WITHOUT ROWID")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) =
        error("Unsupported workout database upgrade: $oldVersion to $newVersion")

    fun migrateLegacy() {
        val db = writableDatabase
        val migratedKeys = db.transaction {
            val migrated = rawQuery("SELECT 1 FROM metadata WHERE name = 'legacy-imported'", null)
                .use { it.moveToFirst() }
            if (migrated) return@transaction emptyList()
            val migratedEntries = mutableListOf<String>()
            for ((key, data) in legacy.all) {
                if (!key.startsWith("workout:") || data !is String) continue
                val workout = decodeWorkout(data, key.removePrefix("workout:")) ?: continue
                if (findRow(workout.id) == null) save(workout, active = false)
                migratedEntries.add(key)
            }
            legacy.getString("active-workout", null)?.let(::decodeWorkout)?.let { workout ->
                if (findRow(workout.id) == null && !hasActive()) save(workout, active = true)
                migratedEntries.add("active-workout")
            }
            execSQL("INSERT INTO metadata VALUES ('legacy-imported')")
            migratedEntries
        }
        // The marker and rows commit together. A stale preference file cannot reimport a deleted ride.
        if (migratedKeys.isNotEmpty()) {
            legacy.edit().also { editor -> migratedKeys.forEach(editor::remove) }.apply()
        }
    }

    private fun SQLiteDatabase.hasActive(): Boolean =
        rawQuery("SELECT 1 FROM rides WHERE active = 1", null).use { it.moveToFirst() }

    fun loadActive(): CyclingWorkout? = readableDatabase.let { db ->
        db.rawQuery("SELECT row_id, header FROM rides WHERE active = 1", null).use {
            if (it.moveToFirst()) db.withSamples(it.getLong(0), checkedHeader(it.getString(1))) else null
        }
    }

    fun loadHistory(): List<CyclingWorkout> = readableDatabase.rawQuery(
        "SELECT header FROM rides WHERE active = 0 ORDER BY started_ms DESC, row_id DESC", null,
    ).use { cursor ->
        buildList { while (cursor.moveToNext()) add(checkedHeader(cursor.getString(0))) }
    }

    fun loadWorkout(id: String): CyclingWorkout? = readableDatabase.let { db ->
        db.rawQuery("SELECT row_id, header FROM rides WHERE id = ? AND active = 0", arrayOf(id)).use {
            if (it.moveToFirst()) db.withSamples(it.getLong(0), checkedHeader(it.getString(1))) else null
        }
    }

    fun saveRecording(workout: CyclingWorkout, active: Boolean) {
        writableDatabase.transaction { save(workout, active) }
    }

    fun updateHeader(workout: CyclingWorkout) {
        val values = ContentValues().apply { put("header", encodeWorkout(workout, withSamples = false)) }
        check(writableDatabase.update("rides", values, "id = ? AND active = 0", arrayOf(workout.id)) == 1)
    }

    fun delete(id: String) {
        writableDatabase.delete("rides", "id = ?", arrayOf(id))
    }

    fun exportHistory(write: (CyclingWorkout) -> Unit) {
        readableDatabase.transaction {
            rawQuery("SELECT row_id, header FROM rides WHERE active = 0 ORDER BY started_ms", null).use { cursor ->
                while (cursor.moveToNext()) write(withSamples(cursor.getLong(0), checkedHeader(cursor.getString(1))))
            }
        }
    }

    fun visitNewestWorkouts(visit: (CyclingWorkout) -> Boolean) {
        readableDatabase.transaction {
            rawQuery("SELECT row_id, header FROM rides WHERE active = 0 ORDER BY started_ms DESC, row_id DESC", null)
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        if (!visit(withSamples(cursor.getLong(0), checkedHeader(cursor.getString(1))))) break
                    }
                }
        }
    }

    fun <T> restoreCloudHistory(read: (add: (CyclingWorkout, Boolean) -> Unit) -> T): T =
        writableDatabase.transaction {
            read { workout, active ->
                if (findRow(workout.id) == null && (!active || !hasActive())) save(workout, active)
            }
        }

    fun <T> importHistory(read: (add: (CyclingWorkout) -> Boolean) -> T): T = writableDatabase.transaction {
        read { workout ->
            if (findRow(workout.id) != null) false
            else {
                save(workout, active = false)
                true
            }
        }
    }

    private fun checkedHeader(header: String): CyclingWorkout =
        checkNotNull(decodeWorkout(header)) { "Invalid workout header" }

    private fun SQLiteDatabase.findRow(id: String): Long? =
        rawQuery("SELECT row_id FROM rides WHERE id = ?", arrayOf(id)).use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else null
        }

    private fun SQLiteDatabase.save(workout: CyclingWorkout, active: Boolean) {
        val values = ContentValues().apply {
            put("id", workout.id)
            put("started_ms", workout.startedMs)
            put("active", active)
            put("header", encodeWorkout(workout, withSamples = false))
        }
        val existing = findRow(workout.id)
        val row = if (existing == null) insertOrThrow("rides", null, values) else existing.also {
            update("rides", values, "row_id = ?", arrayOf(it.toString()))
        }
        saveSamples(row, PULSE, workout.pulse, WorkoutPulse::timeMs) { sample ->
            bindDouble(5, sample.bpm.toDouble())
            bindNull(6)
            bindLong(7, if (sample.segmentStart) 1 else 0)
        }
        saveSamples(row, PEDAL, workout.pedaling, PedalSample::timeMs) { sample ->
            bindDouble(5, sample.rpm)
            if (sample.watts == null) bindNull(6) else bindDouble(6, sample.watts)
            bindLong(7, if (sample.segmentStart) 1 else 0)
        }
    }

    private fun <T> SQLiteDatabase.saveSamples(
        row: Long,
        stream: Int,
        samples: List<T>,
        time: (T) -> Long,
        bindValues: android.database.sqlite.SQLiteStatement.(T) -> Unit,
    ) {
        val args = arrayOf(row.toString(), stream.toString())
        val firstNew = rawQuery(
            "SELECT position, time_ms FROM samples WHERE ride = ? AND stream = ? AND position < ? ORDER BY position DESC LIMIT 1",
            args + samples.size.toString(),
        ).use { cursor ->
            if (!cursor.moveToFirst()) 0 else {
                val last = cursor.getInt(0)
                if (time(samples[last]) == cursor.getLong(1)) last + 1 else 0
            }
        }
        delete("samples", "ride = ? AND stream = ? AND position >= ?", args + firstNew.toString())
        if (firstNew == samples.size) return
        compileStatement("INSERT INTO samples VALUES (?, ?, ?, ?, ?, ?, ?)").use { statement ->
            statement.bindLong(1, row)
            statement.bindLong(2, stream.toLong())
            for (position in firstNew until samples.size) {
                val sample = samples[position]
                statement.bindLong(3, position.toLong())
                statement.bindLong(4, time(sample))
                statement.bindValues(sample)
                statement.executeInsert()
            }
        }
    }

    private fun SQLiteDatabase.withSamples(row: Long, workout: CyclingWorkout): CyclingWorkout =
        rawQuery("""SELECT stream, time_ms, value, watts, segment_start FROM samples
            WHERE ride = ? ORDER BY stream, position""", arrayOf(row.toString())).use { cursor ->
            val pulse = mutableListOf<WorkoutPulse>()
            val pedaling = mutableListOf<PedalSample>()
            while (cursor.moveToNext()) {
                val time = cursor.getLong(1)
                val segment = cursor.getInt(4) != 0
                if (cursor.getInt(0) == PULSE) pulse.add(WorkoutPulse(time, cursor.getInt(2), segment))
                else pedaling.add(PedalSample(time, cursor.getDouble(2),
                    if (cursor.isNull(3)) null else cursor.getDouble(3), segment))
            }
            workout.copy(pulse = pulse, pedaling = pedaling)
        }

    private inline fun <T> SQLiteDatabase.transaction(block: SQLiteDatabase.() -> T): T {
        beginTransaction()
        try {
            return block().also { setTransactionSuccessful() }
        } finally {
            endTransaction()
        }
    }

    companion object {
        const val NAME = "workouts.db"
        private const val PULSE = 0
        private const val PEDAL = 1
    }
}
