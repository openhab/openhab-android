/*
 * Copyright (c) 2010-2024 Contributors to the openHAB project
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

import org.junit.Assert.assertEquals
import org.junit.Test

class WebViewLoadActionTest {
    @Test
    fun decide() {
        val e = WebViewLoadAction.EMPTY_THEN_LOAD
        val r = WebViewLoadAction.RELOAD
        val l = WebViewLoadAction.LOAD
        assertEquals(e, WebViewLoadAction.decide(null, "https://a/x", null))
        assertEquals(e, WebViewLoadAction.decide("https://a/x", "https://a/y", "https://a/x"))
        assertEquals(r, WebViewLoadAction.decide("https://a/x", "https://a/x", "https://a/x"))
        assertEquals(r, WebViewLoadAction.decide("https://a/x#f", "https://a/x#f", "https://a/x#f"))
        assertEquals(l, WebViewLoadAction.decide("https://a/x#f", "https://a/x#f", "https://a/other"))
    }
}
