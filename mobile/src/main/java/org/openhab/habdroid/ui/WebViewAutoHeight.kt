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

import android.net.Uri
import android.os.SystemClock
import android.util.Log
import android.util.LruCache
import android.webkit.WebView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import kotlin.math.abs
import kotlin.math.ceil
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Pure logic of the opt-in automatic height for sitemap Webview widgets.
 *
 * A page opts in with `<meta name="openhab-webview-height" content="auto">`. The page script
 * (see [script]) then reports its content height in CSS pixels; this class turns it into a
 * view height while guarding against feedback loops.
 *
 * Loop guards: the height is capped, a growth only counts as a loop step when it follows our own
 * resize closely ([CAUSAL_WINDOW_MS]), so pages that grow on their own (e.g. a log adding rows) do
 * not trigger it, and repeated direction changes (oscillation) freeze it as well.
 */
class WebViewAutoHeightPolicy(var maxHeightPx: Int) {
    private var lastHeightPx = 0
    private var lastGrowth = 0
    private var consecutiveSameGrowth = 0
    private var lastAppliedAtMs = 0L
    private var lastDirection = 0
    private val flipTimesMs = ArrayDeque<Long>()

    var frozen = false
        private set

    val hasHeight get() = lastHeightPx > 0

    /** Returns the new height in physical pixels, or null if nothing should change. */
    fun onReportedHeight(cssPixels: Double, density: Float, nowMs: Long): Int? {
        if (frozen || cssPixels.isNaN() || cssPixels <= 0 || density <= 0) {
            return null
        }
        val px = minOf(ceil(cssPixels * density).toInt(), maxHeightPx)
        if (px == lastHeightPx) {
            return null
        }
        val delta = px - lastHeightPx
        if (lastHeightPx > 0 && (checkGrowthLoop(delta, nowMs) || checkOscillation(delta, nowMs))) {
            frozen = true
            Log.w(TAG, "Height is not settling (last change $delta px), freezing at $lastHeightPx px")
            return null
        }
        lastHeightPx = px
        lastAppliedAtMs = nowMs
        return px
    }

    private fun checkGrowthLoop(delta: Int, nowMs: Long): Boolean {
        val causal = lastAppliedAtMs > 0 && nowMs - lastAppliedAtMs <= CAUSAL_WINDOW_MS
        if (delta > LOOP_TOLERANCE_PX && causal) {
            consecutiveSameGrowth = if (abs(delta - lastGrowth) <= LOOP_TOLERANCE_PX) consecutiveSameGrowth + 1 else 1
            lastGrowth = delta
            return consecutiveSameGrowth >= MAX_SAME_GROWTH_STEPS
        }
        consecutiveSameGrowth = 0
        lastGrowth = 0
        return false
    }

    private fun checkOscillation(delta: Int, nowMs: Long): Boolean {
        if (abs(delta) <= LOOP_TOLERANCE_PX) {
            return false
        }
        val direction = if (delta > 0) 1 else -1
        if (lastDirection != 0 && direction != lastDirection) {
            flipTimesMs.addLast(nowMs)
        }
        lastDirection = direction
        while (flipTimesMs.isNotEmpty() && nowMs - flipTimesMs.first() > OSCILLATION_WINDOW_MS) {
            flipTimesMs.removeFirst()
        }
        return flipTimesMs.size >= MAX_DIRECTION_FLIPS
    }

    fun reset() {
        lastHeightPx = 0
        lastGrowth = 0
        consecutiveSameGrowth = 0
        lastAppliedAtMs = 0
        lastDirection = 0
        flipTimesMs.clear()
        frozen = false
    }

    companion object {
        private val TAG = WebViewAutoHeightPolicy::class.java.simpleName
        const val LOOP_TOLERANCE_PX = 2
        const val MAX_SAME_GROWTH_STEPS = 5
        const val CAUSAL_WINDOW_MS = 300L
        const val OSCILLATION_WINDOW_MS = 2000L
        const val MAX_DIRECTION_FLIPS = 4
        const val MAX_SCREENS = 4

        /**
         * Height cap: four screens of the long side (orientation independent), but never less than the
         * sitemap reserve height, so legitimately long pages are not cut (there is no inner scrolling).
         * The real loop protection is the causal growth counter and the oscillation check.
         */
        fun maxHeightFor(widthPx: Int, heightPx: Int, reservePx: Int) =
            maxOf(MAX_SCREENS * maxOf(widthPx, heightPx), reservePx)

        /**
         * Origin rule (scheme://host[:port], IPv6 hosts in brackets) for the message listener, or null.
         */
        fun originOf(url: String): String? {
            val httpUrl = url.toHttpUrlOrNull() ?: return null
            val host = if (httpUrl.host.contains(':')) "[${httpUrl.host}]" else httpUrl.host
            val port = if (httpUrl.port != HttpUrl.defaultPort(httpUrl.scheme)) ":${httpUrl.port}" else ""
            return "${httpUrl.scheme}://$host$port"
        }

        /** Parses a "<generation>:<height>" message, returning the height only for the expected generation. */
        fun parseHeight(message: String?, generation: Int): Double? {
            val parts = message?.trim()?.split(':') ?: return null
            if (parts.size != 2 || parts[0].toIntOrNull() != generation) {
                return null
            }
            return parts[1].toDoubleOrNull()
        }

        /** True for the "<generation>:none" message of a document without the meta tag. */
        fun isNoAutoMessage(message: String?, generation: Int) = message?.trim() == "$generation:none"

        /**
         * Page side, tagged with the navigation [generation] so late messages of a previous page are dropped.
         * Without the meta tag it only reports `none` so the container restores the sitemap height.
         * Does nothing when the bridge object is missing (e.g. after a redirect to
         * another origin), so the page is never acknowledged without a listener. Measures
         * `documentElement.getBoundingClientRect().height` (unlike `scrollHeight`, which never drops below the
         * viewport height, this can shrink again) with a 100 ms debounce, and acknowledges the mode to the page
         * via attribute and event.
         *
         * Caveats for pages: with `html{height:100%}` the measure equals the frame, so the page must drop that
         * when it receives the acknowledgement; `position:absolute/fixed` content is not counted.
         */
        fun script(generation: Int) = "(function(){" +
            "if(typeof openhabWebviewHeight==='undefined'){return;}" +
            "var m=document.querySelector('meta[name=\"openhab-webview-height\"]');" +
            "if(window.__openhabWebviewHeightInstalled){return;}" +
            "if(!m||m.content!=='auto'){openhabWebviewHeight.postMessage('$generation:none');return;}" +
            "window.__openhabWebviewHeightInstalled=true;" +
            "var t=null,last=-1;" +
            "function send(){t=null;var h=Math.ceil(document.documentElement.getBoundingClientRect().height);" +
            "if(h!==last){last=h;openhabWebviewHeight.postMessage('$generation:'+h);}}" +
            "function sched(){if(t===null){t=setTimeout(send,100);}}" +
            "new ResizeObserver(sched).observe(document.documentElement);" +
            "document.documentElement.setAttribute('data-openhab-webview-height','auto');" +
            "window.dispatchEvent(new Event('openhab-webview-height'));" +
            "send();" +
            "})();"

        const val JS_OBJECT_NAME = "openhabWebviewHeight"
    }
}

/** Last measured content height (CSS px) per URL, so a recycled row does not jump when coming back. */
object WebViewHeightCache {
    private val cache = LruCache<String, Int>(32)

    fun get(url: String): Int? = cache.get(url)

    fun remove(url: String) {
        cache.remove(url)
    }

    fun put(url: String, cssPixels: Double) {
        cache.put(url, ceil(cssPixels).toInt())
    }
}

/**
 * Connects a [WebView] in a widget row with [WebViewAutoHeightPolicy]. Without the meta tag nothing
 * is acknowledged in the page and the row keeps the height the caller set (the sitemap height).
 * The caller applies the default height itself before [prepareFor].
 */
class WebViewAutoHeightController(private val webView: WebView, private val onNoAutoHeight: () -> Unit) {
    private val policy = WebViewAutoHeightPolicy(maxHeight())
    private var listenerOrigin: String? = null
    private var url: String? = null
    private var generation = 0
    private var heightControlled = false

    /** True while the row height is controlled by the page (or a remembered page height). */
    val isActive get() = heightControlled

    val isSupported get() = WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)

    private fun maxHeight(reservePx: Int = 0) = webView.resources.displayMetrics.let {
        WebViewAutoHeightPolicy.maxHeightFor(it.widthPixels, it.heightPixels, reservePx)
    }

    /** Forget everything about the current page, e.g. when the holder is recycled. */
    fun reset() {
        policy.reset()
        url = null
        heightControlled = false
        generation++
    }

    /** Call before every navigation to [newUrl]; [reserveHeightPx] is the sitemap height (0 if none). */
    fun prepareFor(newUrl: String?, origin: String?, reserveHeightPx: Int) {
        generation++
        policy.maxHeightPx = maxHeight(reserveHeightPx)
        if (newUrl != url) {
            policy.reset()
            heightControlled = false
            url = newUrl
            val cached = newUrl?.let { WebViewHeightCache.get(it) }
            if (cached != null) {
                applyHeight((cached * webView.resources.displayMetrics.density).toInt())
                heightControlled = true
            }
        }
        if (isSupported && origin != listenerOrigin) {
            updateListener(origin)
        }
    }

    private fun updateListener(origin: String?) {
        try {
            if (listenerOrigin != null) {
                WebViewCompat.removeWebMessageListener(webView, WebViewAutoHeightPolicy.JS_OBJECT_NAME)
            }
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Could not remove message listener", e)
        }
        listenerOrigin = null
        if (origin == null) {
            return
        }
        try {
            WebViewCompat.addWebMessageListener(
                webView,
                WebViewAutoHeightPolicy.JS_OBJECT_NAME,
                setOf(origin),
                ::onMessage
            )
            listenerOrigin = origin
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "Could not add message listener for origin $origin", e)
        }
    }

    /** Call from onPageFinished of the real page. */
    fun onPageFinished() {
        if (isSupported && listenerOrigin != null) {
            // A new document (also an in-frame navigation): start from a clean policy, keep the frame height
            // until the page reports; a page without the meta tag restores the sitemap height.
            generation++
            policy.reset()
            webView.evaluateJavascript(WebViewAutoHeightPolicy.script(generation), null)
        }
    }

    @Suppress("UNUSED_PARAMETER")
    private fun onMessage(
        view: WebView,
        message: WebMessageCompat,
        origin: Uri,
        isMainFrame: Boolean,
        proxy: JavaScriptReplyProxy
    ) {
        if (!isMainFrame) {
            return
        }
        if (WebViewAutoHeightPolicy.isNoAutoMessage(message.data, generation)) {
            heightControlled = false
            url?.let { WebViewHeightCache.remove(it) }
            onNoAutoHeight()
            return
        }
        val css = WebViewAutoHeightPolicy.parseHeight(message.data, generation) ?: return
        val density = webView.resources.displayMetrics.density
        val px = policy.onReportedHeight(css, density, SystemClock.uptimeMillis()) ?: return
        heightControlled = true
        url?.let { WebViewHeightCache.put(it, css) }
        applyHeight(px)
    }

    private fun applyHeight(px: Int) {
        val lp = webView.layoutParams ?: return
        if (lp.height != px) {
            lp.height = px
            webView.layoutParams = lp
        }
    }

    companion object {
        private val TAG = WebViewAutoHeightController::class.java.simpleName
    }
}
