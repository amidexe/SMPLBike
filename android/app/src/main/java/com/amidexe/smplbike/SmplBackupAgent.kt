package com.amidexe.smplbike

import android.app.backup.BackupAgent
import android.app.backup.BackupDataInput
import android.app.backup.BackupDataOutput
import android.app.backup.FullBackupDataOutput
import android.os.ParcelFileDescriptor
import org.json.JSONObject
import java.io.File

class SmplBackupAgent : BackupAgent() {
    private val configFile get() = File(filesDir, "portable-settings-v1.json")
    private val cloudFile get() = File(filesDir, CloudWorkoutBackup.FILE_NAME)

    override fun onFullBackup(data: FullBackupDataOutput) {
        if (data.transportFlags and FLAG_DEVICE_TO_DEVICE_TRANSFER != 0) {
            WorkoutDatabase(this).use { it.migrateLegacy() }
            configFile.writeText(PortableSettings(this).snapshot().toString())
            try {
                super.onFullBackup(data)
            } finally {
                configFile.delete()
            }
        } else if (data.transportFlags and FLAG_CLIENT_SIDE_ENCRYPTION_ENABLED != 0) {
            writeCloudBackup(data)
        }
    }

    private fun writeCloudBackup(data: FullBackupDataOutput) {
        val budget = CloudWorkoutBackup.budget(data.quota)
        val settings = PortableSettings(this).snapshot()
        try {
            WorkoutDatabase(this).use { database ->
                database.migrateLegacy()
                cloudFile.outputStream().use {
                    CloudWorkoutBackup.write(it, budget, settings, database::visitNewestWorkouts, database::loadActive)
                }
            }
            check(cloudFile.length() in 1..budget.toLong())
            // The XML still allows legacy cloud files to be restored. Only the capped archive is sent here.
            fullBackupFile(cloudFile, data)
        } finally {
            cloudFile.delete()
        }
    }

    override fun onRestoreFinished() {
        val cloud = cloudFile
        if (cloud.isFile) {
            check(cloud.length() in 1..CloudWorkoutBackup.MAX_BYTES.toLong())
            val settings = WorkoutDatabase(this).use { database ->
                database.restoreCloudHistory { add ->
                    cloud.inputStream().use { CloudWorkoutBackup.restore(it, add) }
                }
            }
            PortableSettings(this).restore(settings)
            cloud.delete()
            return
        }
        val file = configFile
        if (file.isFile) {
            PortableSettings(this).restore(JSONObject(file.readText()))
            file.delete()
        }
    }

    override fun onBackup(oldState: ParcelFileDescriptor?, data: BackupDataOutput, newState: ParcelFileDescriptor) = Unit

    override fun onRestore(data: BackupDataInput, appVersionCode: Int, newState: ParcelFileDescriptor) = Unit
}
