package com.amidexe.smplbike

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.DownloadSimple
import com.adamglin.phosphoricons.regular.UploadSimple
import java.time.LocalDate

@Composable
internal fun BackupScreen(model: DashboardModel, modifier: Modifier) {
    var pendingImport by rememberSaveable { mutableStateOf<Uri?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri?.let { model.transferBackup(it, restore = false) }
    }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pendingImport = it }
    val available = model.canTransferBackup
    SettingsColumn(modifier) {
        Text(t(R.string.backup_android_info), style = MaterialTheme.typography.bodyMedium)
        SettingsGroup {
            SettingsLink(t(R.string.backup_export), PhosphorIcons.Regular.UploadSimple, enabled = available) {
                save.launch("SMPL-Bike-${LocalDate.now()}.zip")
            }
            SettingsGroupDivider()
            SettingsLink(t(R.string.backup_import), PhosphorIcons.Regular.DownloadSimple, enabled = available) {
                open.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            }
        }
        if (model.backupBusy) LinearProgressIndicator()
        else if (!available) Text(t(R.string.backup_busy), style = MaterialTheme.typography.bodyMedium)
        model.backupNotice?.let { result ->
            val message = when (result.operation) {
                BackupOperation.Exported -> t(R.string.backup_exported)
                BackupOperation.Imported -> t(R.string.backup_imported, result.inserted, result.skipped)
                BackupOperation.Failed -> t(R.string.backup_failed)
            }
            Text(message, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.bodyMedium,
                color = if (result.operation == BackupOperation.Failed) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurface)
        }
    }
    pendingImport?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text(t(R.string.backup_import)) },
            text = { Text(t(R.string.backup_import_info)) },
            confirmButton = {
                TextButton(enabled = available, onClick = {
                    pendingImport = null
                    model.transferBackup(uri, restore = true)
                }) { Text(t(R.string.backup_import_confirm)) }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text(t(R.string.cancel)) } },
        )
    }
}
