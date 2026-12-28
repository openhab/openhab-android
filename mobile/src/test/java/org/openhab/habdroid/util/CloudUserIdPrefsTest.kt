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

package org.openhab.habdroid.util

import android.content.SharedPreferences
import com.nhaarman.mockitokotlin2.any
import com.nhaarman.mockitokotlin2.anyOrNull
import com.nhaarman.mockitokotlin2.doAnswer
import com.nhaarman.mockitokotlin2.eq
import com.nhaarman.mockitokotlin2.mock
import com.nhaarman.mockitokotlin2.whenever
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CloudUserIdPrefsTest {
    private fun makePrefs(active: Int, primary: Int, cloudUserIds: Map<Int, String?>): SharedPreferences {
        val prefs = mock<SharedPreferences>()
        whenever(prefs.getStringSet(eq(PrefKeys.SERVER_IDS), anyOrNull()))
            .thenReturn(cloudUserIds.keys.map { it.toString() }.toSet())
        whenever(prefs.getInt(eq(PrefKeys.ACTIVE_SERVER_ID), any())).thenReturn(active)
        whenever(prefs.getInt(eq(PrefKeys.PRIMARY_SERVER_ID), any())).thenReturn(primary)
        whenever(prefs.getString(any(), anyOrNull())) doAnswer { invocation ->
            val key = invocation.getArgument<String>(0)
            cloudUserIds.entries
                .firstOrNull { (id, _) -> key == PrefKeys.buildServerKey(id, PrefKeys.CLOUD_USER_ID_PREFIX) }
                ?.value
        }
        return prefs
    }

    @Test
    fun unknownCloudUserIdMapsToNoServer() {
        val prefs = makePrefs(active = 1, primary = 1, cloudUserIds = mapOf(1 to "aaa", 2 to "bbb"))
        assertNull(prefs.findServerIdForCloudUserId("ccc"))
    }

    @Test
    fun serverWithoutRegistrationIsIgnored() {
        val prefs = makePrefs(active = 1, primary = 1, cloudUserIds = mapOf(1 to null, 2 to "bbb"))
        assertNull(prefs.findServerIdForCloudUserId("aaa"))
        assertEquals(2, prefs.findServerIdForCloudUserId("bbb"))
    }

    @Test
    fun cloudUserIdMapsToNonActiveServer() {
        val prefs = makePrefs(active = 1, primary = 1, cloudUserIds = mapOf(1 to "aaa", 2 to "bbb"))
        assertEquals(1, prefs.findServerIdForCloudUserId("aaa"))
        assertEquals(2, prefs.findServerIdForCloudUserId("bbb"))
    }

    @Test
    fun sharedCloudUserIdPrefersActiveThenPrimary() {
        val ids = mapOf(1 to "aaa", 2 to "aaa", 3 to "aaa")
        assertEquals(3, makePrefs(active = 3, primary = 2, cloudUserIds = ids).findServerIdForCloudUserId("aaa"))
        assertEquals(2, makePrefs(active = 4, primary = 2, cloudUserIds = ids).findServerIdForCloudUserId("aaa"))
        assertEquals(1, makePrefs(active = 4, primary = 5, cloudUserIds = ids).findServerIdForCloudUserId("aaa"))
    }
}
