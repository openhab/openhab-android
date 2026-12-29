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

package org.openhab.habdroid.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.openhab.habdroid.model.ServerPath

class TvPairingTest {
    @Test
    fun testInvitationRoundTrip() {
        val invitation = TvPairing.Invitation.create("192.168.1.23", 41234)
        assertEquals(invitation, TvPairing.Invitation.parse(invitation.toQrCodeContent()))
    }

    @Test
    fun testParseInvalidInvitation() {
        assertNull(TvPairing.Invitation.parse("https://www.openhab.org"))
        assertNull(TvPairing.Invitation.parse("openhab-tv-setup://?host=192.168.1.23&port=41234"))
        assertNull(TvPairing.Invitation.parse("openhab-tv-setup://?host=192.168.1.23&port=41234&key=abc"))
        assertNull(TvPairing.Invitation.parse("openhab-tv-setup://?port=41234&key=abc"))
    }

    @Test
    fun testEncryptionRoundTrip() {
        val key = TvPairing.Invitation.create("192.168.1.23", 41234).key
        val path = ServerPath("https://openhab:8443", "user", "pass word")
        assertEquals(path, TvPairing.decrypt(TvPairing.encrypt(path, key), key))

        val pathWithoutAuth = ServerPath("http://openhab:8080", null, null)
        assertEquals(pathWithoutAuth, TvPairing.decrypt(TvPairing.encrypt(pathWithoutAuth, key), key))
    }

    @Test
    fun testDecryptWithWrongKey() {
        val key = TvPairing.Invitation.create("192.168.1.23", 41234).key
        val otherKey = TvPairing.Invitation.create("192.168.1.23", 41234).key
        val message = TvPairing.encrypt(ServerPath("https://openhab:8443", "user", "password"), key)
        assertNull(TvPairing.decrypt(message, otherKey))
        assertNull(TvPairing.decrypt("garbage", key))
    }
}
