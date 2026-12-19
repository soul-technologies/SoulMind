package com.androidharness.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.androidharness.app.R
import com.androidharness.app.access.AppControlService

/**
 * One entry for the hands. The switch is not ours to flip: Android only lets the user turn an
 * accessibility service on, so the row opens that system page and shows the real state on return.
 * When it is off the tools are not offered at all, which is why this row has to be honest.
 */
@Composable
internal fun AppControlSection() {
    val context = LocalContext.current
    var on by remember { mutableStateOf(AppControlService.isEnabled(context)) }
    var connected by remember { mutableStateOf(AppControlService.instance != null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        on = AppControlService.isEnabled(context)
        connected = AppControlService.instance != null
    }
    SettingsAnchor(R.string.app_control_title) {
        SettingsPanel(Modifier.fillMaxWidth()) {
            Column {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { context.startActivity(AppControlService.settingsIntent()) }
                        .padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(stringResource(R.string.app_control_title), style = MaterialTheme.typography.titleSmall)
                        Text(
                            stringResource(
                                if (on && connected) R.string.app_control_on else R.string.app_control_off,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (on && connected) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.error,
                        )
                    }
                    Switch(
                        checked = on && connected,
                        onCheckedChange = { context.startActivity(AppControlService.settingsIntent()) },
                    )
                }
                Text(
                    stringResource(R.string.app_control_body),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                )
            }
        }
    }
}
