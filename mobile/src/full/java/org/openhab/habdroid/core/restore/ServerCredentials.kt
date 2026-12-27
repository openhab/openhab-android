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
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.openhab.habdroid.util.PrefKeys
import org.openhab.habdroid.util.getConfiguredServerIds
import org.openhab.habdroid.util.getStringOrNull

/**
 * Credentials of all configured servers in the format that's attached to the restore key.
 *
 * The URL is stored along with the credentials to never send them to a different server, as the settings are restored
 * separately and may be from a different point in time.
 */
data class ServerCredentials(val entries: List<Entry>) {
    data class Entry(val serverId: Int, val type: Type, val url: String, val userName: String?, val password: String?) {
        override fun toString() = "Entry(serverId=$serverId, type=$type)"
    }

    enum class Type(val urlPrefix: String, val userNamePrefix: String, val passwordPrefix: String) {
        LOCAL(PrefKeys.LOCAL_URL_PREFIX, PrefKeys.LOCAL_USERNAME_PREFIX, PrefKeys.LOCAL_PASSWORD_PREFIX),
        REMOTE(PrefKeys.REMOTE_URL_PREFIX, PrefKeys.REMOTE_USERNAME_PREFIX, PrefKeys.REMOTE_PASSWORD_PREFIX)
    }

    fun toJson(): String {
        val array = JSONArray()
        entries.forEach { entry ->
            array.put(
                JSONObject()
                    .put("id", entry.serverId)
                    .put("type", entry.type.name)
                    .put("url", entry.url)
                    .putOpt("user", entry.userName)
                    .putOpt("password", entry.password)
            )
        }
        return JSONObject().put("credentials", array).toString()
    }

    /**
     * Save credentials of servers that are configured with the same URL, but don't have any credentials yet.
     *
     * @return Number of URLs credentials have been saved for
     */
    fun applyTo(prefs: SharedPreferences, secretPrefs: SharedPreferences): Int {
        val serverIds = prefs.getConfiguredServerIds()
        val missing = entries.filter { entry ->
            entry.serverId in serverIds &&
                prefs.getServerPref(entry.serverId, entry.type.urlPrefix) == entry.url &&
                secretPrefs.getServerPref(entry.serverId, entry.type.userNamePrefix) == null &&
                secretPrefs.getServerPref(entry.serverId, entry.type.passwordPrefix) == null
        }
        if (missing.isNotEmpty()) {
            // The process may be killed right after restoring a backup, so don't write asynchronously
            secretPrefs.edit(commit = true) {
                missing.forEach { entry ->
                    putString(PrefKeys.buildServerKey(entry.serverId, entry.type.userNamePrefix), entry.userName)
                    putString(PrefKeys.buildServerKey(entry.serverId, entry.type.passwordPrefix), entry.password)
                }
            }
        }
        return missing.size
    }

    companion object {
        private val PREFIXES = Type.entries.flatMap { listOf(it.urlPrefix, it.userNamePrefix, it.passwordPrefix) }

        fun isCredentialsPref(key: String?) =
            key != null && (key == PrefKeys.SERVER_IDS || PREFIXES.any { prefix -> key.startsWith(prefix) })

        fun load(prefs: SharedPreferences, secretPrefs: SharedPreferences): ServerCredentials {
            val entries = prefs.getConfiguredServerIds().sorted().flatMap { id ->
                Type.entries.mapNotNull { type ->
                    val url = prefs.getServerPref(id, type.urlPrefix)
                    val userName = secretPrefs.getServerPref(id, type.userNamePrefix)
                    val password = secretPrefs.getServerPref(id, type.passwordPrefix)
                    if (url == null || (userName == null && password == null)) {
                        null
                    } else {
                        Entry(id, type, url, userName, password)
                    }
                }
            }
            return ServerCredentials(entries)
        }

        @Throws(JSONException::class)
        fun fromJson(json: String): ServerCredentials {
            val array = JSONObject(json).getJSONArray("credentials")
            val entries = (0 until array.length()).mapNotNull { index ->
                val entry = array.getJSONObject(index)
                val type = Type.entries.find { it.name == entry.getString("type") } ?: return@mapNotNull null
                Entry(
                    serverId = entry.getInt("id"),
                    type = type,
                    url = entry.getString("url"),
                    userName = if (entry.has("user")) entry.getString("user") else null,
                    password = if (entry.has("password")) entry.getString("password") else null
                )
            }
            return ServerCredentials(entries)
        }

        private fun SharedPreferences.getServerPref(id: Int, prefix: String): String? =
            getStringOrNull(PrefKeys.buildServerKey(id, prefix))?.ifEmpty { null }
    }
}
