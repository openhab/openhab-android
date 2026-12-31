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

package org.openhab.habdroid.ui

import android.content.Context
import android.view.LayoutInflater
import androidx.core.view.isGone
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import org.openhab.habdroid.databinding.BottomSheetCommandConfirmationBinding
import org.openhab.habdroid.model.Widget

/**
 * Asks the user to confirm a command if the widget requires it (`confirmCmd` in the sitemap) and suspends until the
 * sheet is closed. If the calling coroutine is cancelled, the sheet is closed as well.
 *
 * @return true if the command can be sent, false if the user dismissed the sheet without confirming
 */
suspend fun Context.confirmWidgetCommandIfNeeded(widget: Widget): Boolean {
    val message = widget.commandConfirmMessage ?: return true
    return suspendCancellableCoroutine { continuation ->
        var confirmed = false
        val sheet = BottomSheetDialog(this)
        val binding = BottomSheetCommandConfirmationBinding.inflate(LayoutInflater.from(sheet.context))
        binding.title.apply {
            text = widget.label
            isGone = widget.label.isEmpty()
        }
        binding.message.text = message
        binding.cancelButton.setOnClickListener { sheet.dismiss() }
        binding.confirmButton.setOnClickListener {
            confirmed = true
            sheet.dismiss()
        }
        sheet.apply {
            setContentView(binding.root)
            behavior.state = BottomSheetBehavior.STATE_EXPANDED
            behavior.skipCollapsed = true
            setOnDismissListener {
                if (continuation.isActive) {
                    continuation.resume(confirmed)
                }
            }
            show()
        }
        continuation.invokeOnCancellation { sheet.dismiss() }
    }
}
