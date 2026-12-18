/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */

package org.openhab.habdroid.wear.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextAlign
import androidx.wear.compose.material3.AlertDialog
import androidx.wear.compose.material3.AlertDialogDefaults
import androidx.wear.compose.material3.Text

/**
 * Asks the user to confirm a command (`confirmCmd` in the sitemap) while [title] and [message] aren't null.
 */
@Composable
fun CommandConfirmationDialog(title: String?, message: String?, onConfirm: () -> Unit, onCancel: () -> Unit) {
    // Keep showing the texts while the dialog animates out
    var shownTexts by remember { mutableStateOf<Pair<String, String>?>(null) }
    if (title != null && message != null) {
        shownTexts = title to message
    }
    val (shownTitle, shownMessage) = shownTexts ?: ("" to "")
    AlertDialog(
        visible = message != null,
        onDismissRequest = onCancel,
        // Use the message as title if there is no label
        title = { Text(shownTitle.ifEmpty { shownMessage }, textAlign = TextAlign.Center) },
        text = if (shownTitle.isNotEmpty()) {
            { Text(shownMessage, textAlign = TextAlign.Center) }
        } else {
            null
        },
        confirmButton = { AlertDialogDefaults.ConfirmButton(onClick = onConfirm) },
        dismissButton = { AlertDialogDefaults.DismissButton(onClick = onCancel) }
    )
}
