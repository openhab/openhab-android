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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewAutoHeightPolicyTest {
    @Test
    fun convertsCssPixelsToPhysicalPixels() {
        val policy = WebViewAutoHeightPolicy(10000)
        assertEquals(750, policy.onReportedHeight(300.0, 2.5f, 1000))
    }

    @Test
    fun roundsUpAndIgnoresInvalidValues() {
        val policy = WebViewAutoHeightPolicy(10000)
        assertNull(policy.onReportedHeight(Double.NaN, 2f, 1000))
        assertNull(policy.onReportedHeight(0.0, 2f, 1000))
        assertNull(policy.onReportedHeight(-5.0, 2f, 1000))
        assertNull(policy.onReportedHeight(100.0, 0f, 1000))
        assertEquals(201, policy.onReportedHeight(100.2, 2f, 1000))
    }

    @Test
    fun sameHeightIsNotApplied() {
        val policy = WebViewAutoHeightPolicy(10000)
        assertEquals(200, policy.onReportedHeight(100.0, 2f, 1000))
        assertNull(policy.onReportedHeight(100.0, 2f, 1000))
    }

    @Test
    fun canShrink() {
        val policy = WebViewAutoHeightPolicy(10000)
        policy.onReportedHeight(500.0, 1f, 1000)
        assertEquals(120, policy.onReportedHeight(120.0, 1f, 1000))
    }

    @Test
    fun clampsToMaximum() {
        val policy = WebViewAutoHeightPolicy(1000)
        assertEquals(1000, policy.onReportedHeight(5000.0, 1f, 1000))
        assertNull(policy.onReportedHeight(6000.0, 1f, 1000))
    }

    @Test
    fun freezesWhenHeightKeepsGrowingRightAfterOurOwnResize() {
        val policy = WebViewAutoHeightPolicy(1000000)
        var h = 100.0
        var t = 1000L
        var applied = 0
        repeat(20) {
            if (policy.onReportedHeight(h, 1f, t) != null) applied++
            h += 40.0
            t += 150
        }
        assertTrue(policy.frozen)
        assertTrue(applied < 20)
        assertNull(policy.onReportedHeight(100000.0, 1f, t))
    }

    @Test
    fun slowEqualGrowthIsNotALoop() {
        val policy = WebViewAutoHeightPolicy(1000000)
        var h = 100.0
        var t = 1000L
        repeat(20) {
            assertEquals(h.toInt(), policy.onReportedHeight(h, 1f, t))
            h += 40.0
            t += 2000
        }
        assertFalse(policy.frozen)
    }

    @Test
    fun freezesOnOscillation() {
        val policy = WebViewAutoHeightPolicy(1000000)
        var t = 1000L
        repeat(10) {
            policy.onReportedHeight(if (it % 2 == 0) 100.0 else 300.0, 1f, t)
            t += 200
        }
        assertTrue(policy.frozen)
    }

    @Test
    fun irregularGrowthDoesNotFreeze() {
        val policy = WebViewAutoHeightPolicy(1000000)
        var h = 100.0
        var t = 1000L
        for (step in listOf(10, 50, 7, 90, 20, 200, 33, 61)) {
            h += step
            assertEquals(h.toInt(), policy.onReportedHeight(h, 1f, t))
            t += 150
        }
        assertFalse(policy.frozen)
    }

    @Test
    fun resetUnfreezes() {
        val policy = WebViewAutoHeightPolicy(1000000)
        var h = 100.0
        var t = 1000L
        repeat(20) {
            policy.onReportedHeight(h, 1f, t)
            h += 40.0
            t += 150
        }
        policy.reset()
        assertFalse(policy.frozen)
        assertFalse(policy.hasHeight)
        assertEquals(50, policy.onReportedHeight(50.0, 1f, 99999))
    }

    @Test
    fun maxHeightCanBeUpdated() {
        val policy = WebViewAutoHeightPolicy(1000)
        assertEquals(1000, policy.onReportedHeight(5000.0, 1f, 1000))
        policy.maxHeightPx = 2000
        assertEquals(2000, policy.onReportedHeight(5000.0, 1f, 5000))
    }

    @Test
    fun originAndMessageParsing() {
        assertEquals("https://h.example", WebViewAutoHeightPolicy.originOf("https://h.example/static/p.html?a=1"))
        assertEquals("https://h.example", WebViewAutoHeightPolicy.originOf("https://h.example:443/x"))
        assertEquals("http://10.0.0.1:8080", WebViewAutoHeightPolicy.originOf("http://10.0.0.1:8080/x"))
        assertEquals("http://[fe80::1]:8080", WebViewAutoHeightPolicy.originOf("http://[fe80::1]:8080/x"))
        assertNull(WebViewAutoHeightPolicy.originOf("about:blank"))
        assertEquals(123.0, WebViewAutoHeightPolicy.parseHeight(" 3:123 ", 3))
        assertNull(WebViewAutoHeightPolicy.parseHeight("2:123", 3))
        assertNull(WebViewAutoHeightPolicy.parseHeight("123", 3))
        assertNull(WebViewAutoHeightPolicy.parseHeight("3:abc", 3))
        assertNull(WebViewAutoHeightPolicy.parseHeight(null, 3))
    }

    @Test
    fun scriptGuardsAgainstMissingBridgeAndTagsGeneration() {
        val script = WebViewAutoHeightPolicy.script(7)
        assertTrue(script.indexOf("typeof openhabWebviewHeight") < script.indexOf("data-openhab-webview-height"))
        assertTrue(script.contains("postMessage('7:'"))
    }

    @Test
    fun noMetaMessageAndScript() {
        assertTrue(WebViewAutoHeightPolicy.isNoAutoMessage(" 4:none ", 4))
        assertFalse(WebViewAutoHeightPolicy.isNoAutoMessage("3:none", 4))
        assertNull(WebViewAutoHeightPolicy.parseHeight("4:none", 4))
        val script = WebViewAutoHeightPolicy.script(4)
        assertTrue(script.contains("postMessage('4:none')"))
        assertTrue(script.indexOf("4:none") < script.indexOf("data-openhab-webview-height"))
    }

    @Test
    fun capUsesLongSideAndSitemapReserve() {
        // No reserve: four screens of the long side, in either orientation
        assertEquals(4 * 2400, WebViewAutoHeightPolicy.maxHeightFor(1080, 2400, 0))
        assertEquals(4 * 2400, WebViewAutoHeightPolicy.maxHeightFor(2400, 1080, 0))
        // A big reserve wins, so a long page is not cut
        val reserve = 230 * 56
        val cap = WebViewAutoHeightPolicy.maxHeightFor(1080, 2400, reserve)
        assertEquals(reserve, cap)
        val policy = WebViewAutoHeightPolicy(cap)
        assertEquals(7000, policy.onReportedHeight(7000.0, 1f, 1000))
    }
}
