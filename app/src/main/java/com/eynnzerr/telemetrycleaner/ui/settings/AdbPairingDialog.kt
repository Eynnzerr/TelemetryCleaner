package com.eynnzerr.telemetrycleaner.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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
import com.eynnzerr.telemetrycleaner.ui.components.statusLabel

/**
 * Collects the one-time Wireless debugging pairing code shown by Android.
 *
 * The pairing server only exists while the system pairing dialog is open, so this
 * dialog opens the settings page and keeps its own state across the app switch.
 */
@Composable
internal fun AdbPairingDialog(
    connection: PrivilegeConnection,
    onPair: (String) -> Unit,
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
    LaunchedEffect(connected) {
        if (connected) onDismiss()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.adb_pairing_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(R.string.adb_pairing_steps),
                    style = MaterialTheme.typography.bodyMedium,
                )
                OutlinedTextField(
                    value = code,
                    onValueChange = { value ->
                        code = value.filter(Char::isDigit).take(6)
                    },
                    label = { Text(stringResource(R.string.adb_pairing_code)) },
                    singleLine = true,
                    enabled = !busy,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier,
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
                    singleLine = true,
                    isError = !portValid,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                TextButton(
                    onClick = { onSetPort(portValue.takeIf { port.isNotEmpty() }) },
                    enabled = portValid && !busy,
                ) {
                    Text(stringResource(R.string.adb_fixed_port_save))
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
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onOpenWirelessDebugging) {
                    Text(stringResource(R.string.adb_open_wireless_debugging))
                }
                TextButton(onClick = onDismiss) {
                    Text(stringResource(R.string.close))
                }
            }
        },
    )
}
