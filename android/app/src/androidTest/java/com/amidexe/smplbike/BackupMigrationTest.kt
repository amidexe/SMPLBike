package com.amidexe.smplbike

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.UUID
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class BackupMigrationTest : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val report = Bundle()
        try {
            runChecks()
            checkLocalizedPrompts()
            report.putString("result", "PASS migration, recording recovery, ZIP merge and rollback, portable settings, cloud size and restore, English and Russian prompts")
            finish(Activity.RESULT_OK, report)
        } catch (error: Throwable) {
            report.putString("error", error.stackTraceToString())
            finish(Activity.RESULT_CANCELED, report)
        }
    }

    private fun checkLocalizedPrompts() {
        val prefs = targetContext.getSharedPreferences("presentation", 0)
        val previous = prefs.getString("language", null)
        val clips = RideVoiceCue.entries
        check(clips.size == 11)
        try {
            fun readClips(language: BuddyLanguage): List<Int> {
                BuddyPresentation.selectLanguage(language)
                val context = BuddyPresentation.localizedContext
                check(context.resources.configuration.locales[0].language == language.locale.language)
                return clips.map { cue ->
                    val player = checkNotNull(android.media.MediaPlayer.create(context, cue.clip))
                    try {
                        check(player.duration in 500..10000)
                    } finally {
                        player.release()
                    }
                    context.resources.openRawResource(cue.clip).use { it.readBytes().contentHashCode() }
                }
            }
            val en = readClips(BuddyLanguage.English)
            val ru = readClips(BuddyLanguage.Russian)
            check((en + ru).distinct().size == 2 * clips.size)
            check(en == readClips(BuddyLanguage.English))
        } finally {
            check(prefs.edit().putString("language", previous).commit())
            BuddyPresentation.updateDeviceLanguage(targetContext.resources.configuration.locales[0])
        }
    }

    private fun runChecks() {
        val context = targetContext.createDeviceProtectedStorageContext()
        val legacy = context.getSharedPreferences("workouts", 0)
        val dashboard = context.getSharedPreferences("dashboard", 0)
        val secondId = UUID.randomUUID().toString()
        check(!context.getDatabasePath(WorkoutDatabase.NAME).exists() && legacy.all.isEmpty() && dashboard.all.isEmpty())
        val ride = CyclingWorkout(UUID.randomUUID().toString(), CyclingWorkoutType.Outdoor, 1000, 9000,
            meters = 2162.0, pulse = listOf(WorkoutPulse(2500, 91, true)),
            pedaling = listOf(PedalSample(2200, 32.5, 80.125, true), PedalSample(2300, 30.0, null)),
            exported = true, healthExportAttempted = true, healthDeletionPending = true)
        val active = ride.copy(id = UUID.randomUUID().toString(), exported = false, autoResumeUntilMs = 12000,
            pausedSinceMs = 8000, healthExportAttempted = null, healthDeletionPending = false)
        try {
            check(legacy.edit().putString("workout:${ride.id}", encodeWorkout(ride))
                .putString("active-workout", encodeWorkout(active)).commit())
            check(dashboard.edit().putString("bikes:ids", "primary").putString("bikes:active", "primary")
                .putString("bike:primary:name", "Иней").putString("bike:primary:address", "test-device")
                .putString("motor-pin-digest", "test-secret").putString("ride-profile:Eco:watts", "400")
                .putBoolean("ride-voice-enabled", true).commit())
            val settings = PortableSettings(context)
            val profiles = BikeProfiles(dashboard, dashboard)
            check(dashboard.edit().putString("pedal-calibrated-address", "test-device")
                .putString("bikes:ids", "primary,$secondId").putString("bike:$secondId:address", "test-second").commit())
            val initial = profiles.load()
            check(initial.profiles.size == 2 && initial.profiles.all { it.estimateRiderPower })
            val oldSettings = settings.snapshot().apply {
                for (i in 0..1) getJSONArray("bikes").getJSONObject(i).remove("riderPower")
            }
            profiles.save(initial.updateActive(initial.active.copy(estimateRiderPower = false)).select(secondId))
            val reloaded = BikeProfiles(dashboard, dashboard).load()
            check(reloaded.active.estimateRiderPower && !reloaded.select("primary").active.estimateRiderPower)
            settings.restore(oldSettings)
            check(!profiles.load().select("primary").active.estimateRiderPower)
            val snapshot = settings.snapshot()
            check("test-second" !in snapshot.toString())
            check("test-device" !in snapshot.toString() && "test-secret" !in snapshot.toString())
            checkCloudBackup(snapshot, ride, active)
            val backup = ByteArrayOutputStream()

            WorkoutDatabase(context).use { db ->
                db.migrateLegacy()
                check(db.loadWorkout(ride.id) == ride)
                check(db.loadHistory().single().pedaling.isEmpty())
                check(db.loadActive() == active)
                db.migrateLegacy()
                check(db.loadHistory().size == 1)

                val truncated = active.copy(pedaling = active.pedaling.take(1))
                db.saveRecording(truncated, active = true)
                check(db.loadActive() == truncated)
                val finished = truncated.copy(pedaling = truncated.pedaling + PedalSample(6000, 40.0, 70.0))
                db.saveRecording(finished, active = false)
                check(db.loadWorkout(active.id) == finished && db.loadActive() == null)
                WorkoutArchive.write(backup, snapshot, db::exportHistory)

                db.delete(ride.id)
                // Repeated migration must not resurrect stale preferences or previously deleted records.
                check(legacy.edit().putString("workout:${ride.id}", encodeWorkout(ride)).commit())
                db.migrateLegacy()
                check(db.loadWorkout(ride.id) == null)
            }

            WorkoutDatabase(context).use { db ->
                val zip = backup.toByteArray()
                val incomplete = ByteArrayOutputStream()
                ZipInputStream(zip.inputStream()).use { source ->
                    ZipOutputStream(incomplete).use { output ->
                        while (true) {
                            val entry = source.nextEntry ?: break
                            if (entry.name == "complete.json") break
                            output.putNextEntry(java.util.zip.ZipEntry(entry.name))
                            source.copyTo(output)
                            output.closeEntry()
                        }
                    }
                }
                check(runCatching { db.importHistory { add -> WorkoutArchive.read(incomplete.toByteArray().inputStream(), add) } }.isFailure)
                check(db.loadWorkout(ride.id) == null)
                val imported = db.importHistory { add -> WorkoutArchive.read(zip.inputStream(), add) }
                check(imported.inserted == 1 && imported.skipped == 1 && db.loadWorkout(ride.id) == ride)
                val repeat = db.importHistory { add -> WorkoutArchive.read(zip.inputStream(), add) }
                check(repeat.inserted == 0 && repeat.skipped == 2)

                check(dashboard.edit().clear().commit())
                settings.restore(JSONObject(imported.settings.toString()))
                check(dashboard.getString("bike:primary:name", null) == "Иней")
                check(!profiles.load().select("primary").active.estimateRiderPower)
                check(profiles.load().select(secondId).active.estimateRiderPower)
                check(dashboard.getString("ride-profile:Eco:watts", null) == "400")
                check(dashboard.getBoolean("ride-voice-enabled", false))
                check(!dashboard.contains("bike:primary:address") && !dashboard.contains("motor-pin-digest"))
            }
        } finally {
            context.deleteDatabase(WorkoutDatabase.NAME)
            context.deleteSharedPreferences("workouts")
            context.deleteSharedPreferences("dashboard")
            context.deleteSharedPreferences("presentation")
            context.deleteSharedPreferences("ride_profiles_$secondId")
        }
    }

    private fun checkCloudBackup(settings: JSONObject, oldest: CyclingWorkout, paused: CyclingWorkout) {
        val latest = oldest.copy(id = UUID.randomUUID().toString(), endedMs = oldest.endedMs + 1000)
        val oversized = latest.copy(id = UUID.randomUUID().toString(), pedaling = List(12_000) {
            PedalSample(2500L + it, it / 37.0, it / 17.0, true)
        })

        fun backup(rides: List<CyclingWorkout>, active: CyclingWorkout?, budget: Int): ByteArray =
            ByteArrayOutputStream().also { output ->
                CloudWorkoutBackup.write(output, budget, settings, { visit ->
                    for (ride in rides) if (!visit(ride)) break
                }, { active })
            }.toByteArray()

        fun restore(bytes: ByteArray): List<Pair<CyclingWorkout, Boolean>> = buildList {
            check(CloudWorkoutBackup.restore(bytes.inputStream()) { ride, active -> add(ride to active) }
                .toString() == settings.toString())
        }

        val quota = CloudWorkoutBackup.budget(25L * 1024 * 1024)
        check(quota == 24 * 1024 * 1024)
        check(CloudWorkoutBackup.budget(1024L * 1024) < 1024 * 1024)
        val oneRideBudget = backup(listOf(latest), null, quota).size
        val limited = backup(listOf(oversized, latest, oldest), paused, oneRideBudget)
        check(limited.size <= oneRideBudget)
        check(restore(limited) == listOf(latest to false))

        val full = backup(listOf(latest, oldest), paused, quota)
        check(restore(full) == listOf(latest to false, oldest to false, paused to true))
        check(runCatching { restore(full.copyOf(full.size - 1)) }.isFailure)
    }
}
