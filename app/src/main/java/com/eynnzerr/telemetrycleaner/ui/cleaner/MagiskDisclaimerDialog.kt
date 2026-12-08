@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.eynnzerr.telemetrycleaner.ui.cleaner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.eynnzerr.telemetrycleaner.R

/** Sky blue used for the confirmed disclaimer phrase. */
private val ConfirmedPhraseBlue = Color(0xFF2196F3)

/** Shared title used by both disclaimer dialogs. */
@Composable
private fun DisclaimerTitle() {
    Text(
        stringResource(R.string.magisk_disclaimer_title),
        style = MaterialTheme.typography.titleLarge,
    )
}

/** Shared risk text used by both disclaimer dialogs. */
@Composable
private fun DisclaimerBody() {
    Text(stringResource(R.string.magisk_disclaimer_body))
}

/**
 * First-time disclaimer: the user must type the exact confirmation phrase before agreeing.
 * Includes a Cancel button since this is a real consent decision.
 */
@Composable
internal fun MagiskDisclaimerDialog(
    onAgree: () -> Unit,
    onDismiss: () -> Unit,
) {
    var input by remember { mutableStateOf("") }
    val required = stringResource(R.string.magisk_disclaimer_required_text)
    val matched = input.trim() == required

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DisclaimerTitle() },
        text = {
            Column {
                DisclaimerBody()
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    label = { Text(stringResource(R.string.magisk_disclaimer_input_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = onAgree,
                enabled = matched,
                colors = ButtonDefaults.textButtonColors(contentColor = DisclaimerGreen),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.magisk_disclaimer_agree))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

/**
 * Review dialog shown after the disclaimer was already accepted. The confirmation is
 * display-only (disabled field), with a single Confirm button and no Cancel.
 */
@Composable
internal fun MagiskDisclaimerReviewDialog(
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val required = stringResource(R.string.magisk_disclaimer_required_text)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { DisclaimerTitle() },
        text = {
            Column {
                DisclaimerBody()
                // Shift the label + blue block down visually without changing layout height.
                Column(Modifier.offset(y = 20.dp)) {
                    Text(
                        stringResource(R.string.magisk_disclaimer_confirmed_label),
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Surface(
                        modifier = Modifier.fillMaxWidth().padding(top = 15.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = ConfirmedPhraseBlue,
                    ) {
                        Text(
                            required,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            color = Color.Black,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = Modifier.offset(y = 8.dp),
                colors = ButtonDefaults.textButtonColors(contentColor = DisclaimerGreen),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(R.string.magisk_disclaimer_confirm))
            }
        },
    )
}
