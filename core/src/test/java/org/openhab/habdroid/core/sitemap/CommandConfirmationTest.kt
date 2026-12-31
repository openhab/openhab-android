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

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.openhab.habdroid.model.Item
import org.openhab.habdroid.model.Widget
import org.openhab.habdroid.model.collectWidgets

class CommandConfirmationTest {
    private val sent = mutableListOf<Pair<String?, String>>()
    private val sut = CommandConfirmation { item, command -> sent += item?.name to command }

    private fun widget(itemType: String, confirmMessage: String?): Widget {
        val message = confirmMessage?.let { "'commandConfirmMessage': '$it'," }.orEmpty()
        val json = """
            { 'widgetId': '1', 'type': 'Switch', 'label': 'Garage', $message
              'item': { 'name': 'Door', 'type': '$itemType', 'state': 'OFF', 'link': 'http://foo/Door' } }
        """.trimIndent()
        return JSONObject(json).collectWidgets(null).first()
    }

    @Test
    fun testSendsWithoutConfirmation() {
        sut.sendCommand(widget("Switch", null), "ON")
        assertEquals(listOf("Door" to "ON"), sent)
        assertNull(sut.pending.value)
    }

    @Test
    fun testConfirm() {
        var sentCallbacks = 0
        sut.sendCommand(widget("Switch", "Really?"), "ON", onSent = { sentCallbacks++ })
        assertEquals(emptyList<Pair<String?, String>>(), sent)
        assertEquals("Really?", sut.pending.value?.message)
        assertEquals("Garage", sut.pending.value?.title)

        sut.confirm()
        assertEquals(listOf("Door" to "ON"), sent)
        assertEquals(1, sentCallbacks)
        assertNull(sut.pending.value)
    }

    @Test
    fun testCancel() {
        var canceled = 0
        sut.sendCommand(widget("Switch", "Really?"), "ON", onCanceled = { canceled++ })
        sut.cancel()
        assertEquals(emptyList<Pair<String?, String>>(), sent)
        assertEquals(1, canceled)
        assertNull(sut.pending.value)
    }

    @Test
    fun testNewCommandCancelsPendingOne() {
        var canceled = 0
        val widget = widget("Switch", "Really?")
        sut.sendCommand(widget, "ON", onCanceled = { canceled++ })
        sut.sendCommand(widget, "OFF")
        assertEquals(1, canceled)
        sut.confirm()
        assertEquals(listOf("Door" to "OFF"), sent)
    }

    @Test
    fun testRollershutterStopDoesNotNeedConfirmation() {
        val widget = widget("Rollershutter", "Really?")
        assertNull(widget.commandConfirmMessageFor("STOP"))
        assertEquals("Really?", widget.commandConfirmMessageFor("UP"))
        // STOP to other items needs confirmation
        assertEquals("Really?", widget("String", "Really?").commandConfirmMessageFor("STOP"))
        assertEquals(Item.Type.Rollershutter, widget.item?.type)
    }
}
