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

import android.content.SharedPreferences
import com.nhaarman.mockitokotlin2.any
import com.nhaarman.mockitokotlin2.anyOrNull
import com.nhaarman.mockitokotlin2.doAnswer
import com.nhaarman.mockitokotlin2.mock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.openhab.habdroid.util.PrefKeys

class ServerCredentialsTest {
    private val settings = mapOf(
        PrefKeys.SERVER_IDS to setOf("2", "1"),
        "local_url_1" to "http://openhab:8080",
        "remote_url_1" to "https://myopenhab.org",
        "local_url_2" to "http://other:8080"
    )
    private val secrets = mapOf(
        "local_username_1" to "oh.app.token",
        "local_password_1" to "",
        "remote_username_1" to "user@example.com",
        "remote_password_1" to "p\u00e4ss\"word"
    )

    @Test
    fun testLoad() {
        val credentials = ServerCredentials.load(createPrefs(settings), createPrefs(secrets))
        assertEquals(
            listOf(
                ServerCredentials.Entry(
                    1,
                    ServerCredentials.Type.LOCAL,
                    "http://openhab:8080",
                    "oh.app.token",
                    null
                ),
                ServerCredentials.Entry(
                    1,
                    ServerCredentials.Type.REMOTE,
                    "https://myopenhab.org",
                    "user@example.com",
                    "p\u00e4ss\"word"
                )
            ),
            credentials.entries
        )
    }

    @Test
    fun testJsonRoundTrip() {
        val credentials = ServerCredentials.load(createPrefs(settings), createPrefs(secrets))
        assertEquals(credentials, ServerCredentials.fromJson(credentials.toJson()))
    }

    @Test
    fun testApplyToRestoredSettings() {
        val credentials = ServerCredentials.load(createPrefs(settings), createPrefs(secrets))
        val restored = mutableMapOf<String, Any?>()
        val prefs = createPrefs(settings)
        val secretPrefs = createPrefs(restored)

        assertEquals(2, credentials.applyTo(prefs, secretPrefs))
        assertEquals(credentials, ServerCredentials.load(prefs, secretPrefs))
        // Nothing left to restore
        assertEquals(0, credentials.applyTo(prefs, secretPrefs))
    }

    @Test
    fun testExistingCredentialsAreKept() {
        val credentials = ServerCredentials.load(createPrefs(settings), createPrefs(secrets))
        val existing = mutableMapOf<String, Any?>("local_username_1" to "new")

        assertEquals(1, credentials.applyTo(createPrefs(settings), createPrefs(existing)))
        assertEquals("new", existing["local_username_1"])
        assertEquals("user@example.com", existing["remote_username_1"])
    }

    @Test
    fun testCredentialsAreNotUsedForOtherServers() {
        val credentials = ServerCredentials.load(createPrefs(settings), createPrefs(secrets))
        val restored = mutableMapOf<String, Any?>()
        val changedUrls = settings + mapOf("local_url_1" to "http://evil", "remote_url_1" to "https://evil")

        assertEquals(0, credentials.applyTo(createPrefs(changedUrls), createPrefs(restored)))
        assertEquals(0, credentials.applyTo(createPrefs(emptyMap()), createPrefs(restored)))
        assertTrue(restored.isEmpty())
    }

    @Test
    fun testToStringDoesNotContainCredentials() {
        val string = ServerCredentials.load(createPrefs(settings), createPrefs(secrets)).toString()
        assertFalse(string.contains("user@example.com"))
        assertFalse(string.contains("oh.app.token"))
    }

    private fun createPrefs(values: Map<String, Any?>): SharedPreferences {
        val editor = mock<SharedPreferences.Editor> {
            on { putString(any(), anyOrNull()) } doAnswer { invocation ->
                @Suppress("UNCHECKED_CAST")
                (values as MutableMap<String, Any?>)[invocation.getArgument(0)] = invocation.getArgument<String?>(1)
                invocation.mock as SharedPreferences.Editor
            }
        }
        return mock {
            on { getString(any(), anyOrNull()) } doAnswer { values[it.getArgument<String>(0)] as String? }
            @Suppress("UNCHECKED_CAST")
            on { getStringSet(any(), anyOrNull()) } doAnswer { values[it.getArgument<String>(0)] as Set<String>? }
            on { edit() } doAnswer { editor }
        }
    }
}
