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

package org.openhab.habdroid.core.restore

import android.content.Context

/**
 * Restoring credentials requires Google Play services, so it isn't available in the FOSS flavor.
 */
object RestoreCredentialsHelper {
    @Suppress("UNUSED_PARAMETER")
    fun isSupported(context: Context): Boolean = false

    @Suppress("UNUSED_PARAMETER")
    fun start(context: Context) {}

    @Suppress("UNUSED_PARAMETER")
    fun restoreBlocking(context: Context) {}
}
