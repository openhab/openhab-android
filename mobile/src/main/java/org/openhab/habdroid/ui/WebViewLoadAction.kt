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

/** How a Webview widget should (re)load its URL when it is bound. */
enum class WebViewLoadAction {
    /** Another URL: go through the empty page first, so no stale content is shown. */
    EMPTY_THEN_LOAD,

    /** Same URL as before and still shown: reload it in place, without a blank flash. */
    RELOAD,

    /** Same widget URL, but the user navigated inside the frame: load the widget URL directly. */
    LOAD;

    companion object {
        /**
         * Loading an identical URL again would be a same-document navigation (e.g. with a #fragment)
         * that does not reload, hence [RELOAD] if the WebView still shows the widget URL.
         */
        fun decide(previousWidgetUrl: String?, newUrl: String?, currentWebViewUrl: String?) = when {
            previousWidgetUrl != newUrl -> EMPTY_THEN_LOAD
            currentWebViewUrl == newUrl -> RELOAD
            else -> LOAD
        }
    }
}
