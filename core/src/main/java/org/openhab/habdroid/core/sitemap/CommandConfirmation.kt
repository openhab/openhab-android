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

package org.openhab.habdroid.core.sitemap

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.openhab.habdroid.model.Item
import org.openhab.habdroid.model.Widget

/**
 * Returns the message to show before sending [command], or null if the command can be sent right away.
 * Like in Basic UI, stopping a rollershutter doesn't need to be confirmed.
 */
fun Widget.commandConfirmMessageFor(command: String, item: Item? = this.item): String? {
    val message = commandConfirmMessage ?: return null
    if (command == "STOP" && item?.isOfTypeOrGroupType(Item.Type.Rollershutter) == true) {
        return null
    }
    return message
}

/**
 * Sends a command of a widget to an item, see [CommandConfirmation.sendCommand]
 */
typealias WidgetCommandSender = (widget: Widget, command: String, item: Item?, onCanceled: () -> Unit) -> Unit

/**
 * A command that waits for confirmation by the user (`confirmCmd` in the sitemap).
 */
data class PendingCommand(
    val title: String,
    val message: String,
    val item: Item?,
    val command: String,
    val onCanceled: () -> Unit,
    val onSent: () -> Unit
)

/**
 * Sends commands of sitemap widgets via [send], after the user confirmed them if the widget requires it.
 * UIs show a dialog while [pending] isn't null and call [confirm] or [cancel].
 */
class CommandConfirmation(private val send: (item: Item?, command: String) -> Unit) {
    private val _pending = MutableStateFlow<PendingCommand?>(null)
    val pending: StateFlow<PendingCommand?> = _pending.asStateFlow()

    /**
     * @param widget Widget that defines whether the command needs to be confirmed
     * @param item Item that receives the command
     * @param onCanceled Invoked if the user doesn't confirm the command, e.g. to revert the UI
     * @param onSent Invoked once the command has been sent
     */
    fun sendCommand(
        widget: Widget,
        command: String,
        item: Item? = widget.item,
        onCanceled: () -> Unit = {},
        onSent: () -> Unit = {}
    ) {
        val message = widget.commandConfirmMessageFor(command, item)
        if (message == null) {
            send(item, command)
            onSent()
            return
        }
        // Only one command can be confirmed at a time
        _pending.value?.onCanceled?.invoke()
        _pending.value = PendingCommand(widget.label, message, item, command, onCanceled, onSent)
    }

    fun confirm() {
        val pending = _pending.value ?: return
        _pending.value = null
        send(pending.item, pending.command)
        pending.onSent()
    }

    fun cancel() {
        val pending = _pending.value ?: return
        _pending.value = null
        pending.onCanceled()
    }
}
