@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package com.eynnzerr.telemetrycleaner.ui.cleaner

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.eynnzerr.telemetrycleaner.R
import com.eynnzerr.telemetrycleaner.data.MagiskFreezeState
import com.eynnzerr.telemetrycleaner.data.MagiskModuleEntry
import com.eynnzerr.telemetrycleaner.feature.cleaner.MagiskManagerState
import com.eynnzerr.telemetrycleaner.ui.components.PackageNameText
import com.eynnzerr.telemetrycleaner.ui.components.SecondaryListScreen
import com.eynnzerr.telemetrycleaner.ui.components.StatusBadge
import com.eynnzerr.telemetrycleaner.ui.components.StatusTone
import com.eynnzerr.telemetrycleaner.ui.components.helpText
import com.eynnzerr.telemetrycleaner.ui.components.segmentedItemShape

/** Lists all Magisk overlay modules and lets the user restore (remove) each one. */
@Composable
internal fun MagiskManagerScreen(
    state: MagiskManagerState,
    onCancelMount: (String) -> Unit,
    onRemount: (String) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
) {
    SecondaryListScreen(R.string.magisk_manager_title, onBack) {
        item(key = "intro") {
            Text(
                text = stringResource(R.string.magisk_manager_intro),
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        item(key = "refresh") {
            Button(
                onClick = onRefresh,
                enabled = !state.loading,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.magisk_manager_refresh))
            }
        }
        if (state.modules.isEmpty()) {
            item(key = "empty") {
                Text(
                    text = stringResource(R.string.magisk_manager_empty),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            itemsIndexed(state.modules, key = { _, m -> m.moduleId }) { index, module ->
                MagiskModuleRow(
                    module = module,
                    shape = segmentedItemShape(index, state.modules.size),
                    busy = state.removingId == module.moduleId,
                    onCancelMount = { onCancelMount(module.moduleId) },
                    onRemount = { onRemount(module.moduleId) },
                )
            }
        }
    }
}

@Composable
private fun MagiskModuleRow(
    module: MagiskModuleEntry,
    shape: androidx.compose.ui.graphics.Shape,
    busy: Boolean,
    onCancelMount: () -> Unit,
    onRemount: () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = module.packageName,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                )
                module.recordedPath?.let { PackageNameText(it) }
                if (module.disabled) {
                    // If the APK is still present the mount never took effect, so no reboot is
                    // needed. Otherwise a reboot is required for the APK to come back.
                    StatusBadge(
                        text = stringResource(
                            if (module.apkExists) R.string.magisk_cancelled
                            else R.string.magisk_cancelled_pending_reboot,
                        ),
                        tone = StatusTone.SECONDARY,
                    )
                    Text(
                        text = stringResource(
                            if (module.apkExists) R.string.magisk_cancelled_apk_present_help
                            else R.string.magisk_cancelled_help,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    StatusBadge(
                        text = stringResource(module.state.label()),
                        tone = module.state.statusToneForMagisk(),
                    )
                    module.state.helpText()?.let { help ->
                        Text(
                            text = stringResource(help),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            if (module.disabled) {
                // Remount (undo) uses the tertiary container tint — a light orange/coral tone.
                Button(
                    onClick = onRemount,
                    enabled = !busy,
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ),
                ) {
                    Text(stringResource(R.string.magisk_remount))
                }
            } else {
                Button(
                    onClick = onCancelMount,
                    enabled = !busy,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(R.string.magisk_cancel_mount))
                }
            }
        }
    }
}

private fun MagiskFreezeState.label(): Int = when (this) {
    MagiskFreezeState.CANCELLED -> R.string.magisk_cancelled_pending_reboot
    MagiskFreezeState.PENDING_REBOOT -> R.string.magisk_pending_reboot
    MagiskFreezeState.ACTIVE -> R.string.magisk_active
    MagiskFreezeState.FAILED_NOT_APPLIED -> R.string.magisk_not_applied
    MagiskFreezeState.FAILED_WRONG_PATH -> R.string.magisk_failed_path
    MagiskFreezeState.FAILED_APK_ANOMALY -> R.string.magisk_apk_anomaly
    MagiskFreezeState.FAILED_MULTIPLE_PATHS -> R.string.magisk_failed_multiple
    MagiskFreezeState.FAILED_UNSUPPORTED_PATH -> R.string.magisk_failed_unsupported
    MagiskFreezeState.NONE -> R.string.magisk_manager_restore
}
