package com.eynnzerr.telemetrycleaner.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.eynnzerr.telemetrycleaner.R
import com.eynnzerr.telemetrycleaner.data.PrivilegeBackend
import com.eynnzerr.telemetrycleaner.data.PrivilegeConnection
import com.eynnzerr.telemetrycleaner.data.PrivilegeStatus
import com.eynnzerr.telemetrycleaner.data.packagemanager.adb.normalizeAdbPairingCode
import com.eynnzerr.telemetrycleaner.ui.components.ExpressiveButton
import com.eynnzerr.telemetrycleaner.ui.components.ExpressiveButtonSize
import com.eynnzerr.telemetrycleaner.ui.components.statusLabel

/**
 * Collects the one-time Wireless debugging pairing code shown by Android.
 *
 * The recommended path hands code entry to a notification so the system pairing dialog can
 * stay open; manual entry remains available for devices where notification replies are blocked.
 */
@Composable
internal fun AdbPairingDialog(
    connection: PrivilegeConnection,
    onPair: (String) -> Unit,
    onStartNotificationPairing: () -> Unit,
    onOpenWirelessDebugging: () -> Unit,
    onSetPort: (Int?) -> Unit,
    onDismiss: () -> Unit,
) {
    var code by rememberSaveable { mutableStateOf("") }
    var port by rememberSaveable { mutableStateOf("") }
    val portValue = port.toIntOrNull()
    val portValid = port.isEmpty() || portValue in 1024..65535
    val busy = connection.backend == PrivilegeBackend.ADB && connection.status == PrivilegeStatus.CONNECTING
    val connected = connection.backend == PrivilegeBackend.ADB && connection.status == PrivilegeStatus.READY
    // Only close after a pairing/connection attempt started while disconnected succeeds.
    // An already connected backend must still be able to open this panel to review status
    // or set a port. Checking the state at open also works when the pairing happened from
    // the notification while this screen was stopped and never observed the busy state.
    val openWhileConnected = remember { connected }
    LaunchedEffect(connected) {
        if (connected && !openWhileConnected) onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.adb_pairing_dialog_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.adb_pairing_steps),
                    style = MaterialTheme.typography.bodyMedium,
                )
                ExpressiveButton(
                    label = R.string.adb_pairing_notification_action,
                    size = ExpressiveButtonSize.SMALL,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    onStartNotificationPairing()
                }
                Text(
                    text = stringResource(R.string.adb_pairing_manual_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { value -> code = normalizeAdbPairingCode(value) },
                    label = { Text(stringResource(R.string.adb_pairing_code)) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (connection.backend == PrivilegeBackend.ADB) {
                    Text(
                        text = stringResource(connection.statusLabel()),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = port,
                    onValueChange = { value -> port = value.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.adb_fixed_port_label)) },
                    supportingText = { Text(stringResource(R.string.adb_fixed_port_hint)) },
                    trailingIcon = {
                        TextButton(
                            onClick = { onSetPort(portValue.takeIf { port.isNotEmpty() }) },
                            enabled = portValid && !busy,
                        ) {
                            Text(stringResource(R.string.adb_fixed_port_save_short))
                        }
                    },
                    singleLine = true,
                    isError = !portValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = onOpenWirelessDebugging) {
                    Text(stringResource(R.string.adb_open_wireless_debugging))
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onPair(code) },
                enabled = code.length == 6 && !busy,
            ) {
                Text(stringResource(R.string.adb_pairing_action))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.close))
            }
        },
    )
}
