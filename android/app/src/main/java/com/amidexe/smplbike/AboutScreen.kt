package com.amidexe.smplbike

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.adamglin.PhosphorIcons
import com.adamglin.phosphoricons.Regular
import com.adamglin.phosphoricons.regular.CaretRight
import com.adamglin.phosphoricons.regular.ShieldCheck
import com.adamglin.phosphoricons.regular.User

@Composable
internal fun SettingsGroup(title: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        title?.let { Text(it, Modifier.padding(horizontal = 4.dp), style = MaterialTheme.typography.titleMedium) }
        Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
internal fun settingsRowColors() = ListItemDefaults.colors(
    containerColor = Color.Transparent,
    leadingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
    trailingIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun SettingsLink(title: String, icon: ImageVector, detail: String? = null, onClick: () -> Unit) =
    SettingsLink(title, icon, detail, enabled = true, onClick = onClick)

@Composable
internal fun SettingsLink(title: String, icon: ImageVector, detail: String? = null, enabled: Boolean, onClick: () -> Unit) {
    ListItem(
        modifier = Modifier.clickable(enabled = enabled, onClick = onClick),
        headlineContent = { Text(title, style = MaterialTheme.typography.bodyMedium) },
        supportingContent = detail?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
        leadingContent = { Icon(icon, null, Modifier.size(22.dp)) },
        trailingContent = { Icon(PhosphorIcons.Regular.CaretRight, null, Modifier.size(16.dp)) },
        colors = settingsRowColors(),
    )
}

@Composable
internal fun SettingsGroupDivider() {
    HorizontalDivider(Modifier.padding(start = 56.dp, end = 12.dp), color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun AboutScreen(dark: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        SettingsGroup {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 20.dp, horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SmplBikeMark(dark, Modifier.size(width = 72.dp, height = 52.8.dp))
                Text(t(R.string.app_full_name), style = MaterialTheme.typography.titleLarge)
                Text(t(R.string.about_version, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SettingsGroup(t(R.string.about_author_section)) {
            ListItem(headlineContent = { Text(t(R.string.about_author)) },
                leadingContent = { Icon(PhosphorIcons.Regular.User, null) },
                colors = settingsRowColors())
        }
        SettingsGroup(t(R.string.about_links_section)) {
            SettingsLink(t(R.string.about_data), PhosphorIcons.Regular.ShieldCheck, "Health Connect") {
                context.startActivity(Intent(context, WorkoutPrivacyActivity::class.java))
            }
        }
    }
}
