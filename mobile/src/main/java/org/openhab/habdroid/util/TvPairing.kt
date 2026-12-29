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

import android.net.Uri
import android.util.Base64
import androidx.core.net.toUri
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONException
import org.json.JSONObject
import org.openhab.habdroid.model.ServerPath

/**
 * Transfers a server URL and credentials from the phone to the TV, which can't easily enter them with its remote.
 *
 * The TV listens on a TCP port and shows a QR code containing its address and a random key. The phone scans it,
 * connects to the TV and sends the [ServerPath] encrypted with that key, so it can't be read by others in the network.
 * As the TV is contacted directly, both devices have to be in the same network.
 */
object TvPairing {
    private const val SCHEME = "openhab-tv-setup"
    private const val PARAM_HOST = "host"
    private const val PARAM_PORT = "port"
    private const val PARAM_KEY = "key"
    private const val KEY_LENGTH = 32
    private const val IV_LENGTH = 12
    private const val TAG_LENGTH_BITS = 128
    private const val CIPHER = "AES/GCM/NoPadding"
    private const val BASE64_FLAGS = Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING

    const val RESPONSE_OK = "OK"
    const val RESPONSE_ERROR = "ERROR"
    const val MAX_MESSAGE_LENGTH = 16 * 1024
    const val TIMEOUT_MILLIS = 10_000

    data class Invitation(val host: String, val port: Int, val key: ByteArray) {
        fun toQrCodeContent(): String = Uri.Builder()
            .scheme(SCHEME)
            .authority("")
            .appendQueryParameter(PARAM_HOST, host)
            .appendQueryParameter(PARAM_PORT, port.toString())
            .appendQueryParameter(PARAM_KEY, Base64.encodeToString(key, BASE64_FLAGS))
            .build()
            .toString()

        override fun equals(other: Any?) =
            other is Invitation && host == other.host && port == other.port && key.contentEquals(other.key)

        override fun hashCode() = 31 * (31 * host.hashCode() + port) + key.contentHashCode()

        companion object {
            fun create(host: String, port: Int): Invitation {
                val key = ByteArray(KEY_LENGTH).also { SecureRandom().nextBytes(it) }
                return Invitation(host, port, key)
            }

            /**
             * @return the invitation contained in a scanned QR code, or null if it's no openHAB TV setup code
             */
            fun parse(content: String): Invitation? {
                val uri = content.toUri()
                if (uri.scheme != SCHEME) {
                    return null
                }
                val host = uri.getQueryParameter(PARAM_HOST)?.takeIf { it.isNotEmpty() } ?: return null
                val port = uri.getQueryParameter(PARAM_PORT)?.toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
                val key = try {
                    Base64.decode(uri.getQueryParameter(PARAM_KEY) ?: return null, BASE64_FLAGS)
                } catch (_: IllegalArgumentException) {
                    return null
                }
                return if (key.size == KEY_LENGTH) Invitation(host, port, key) else null
            }
        }
    }

    fun encrypt(path: ServerPath, key: ByteArray): String {
        val json = JSONObject()
            .put("url", path.url)
            .putOpt("user", path.userName)
            .putOpt("password", path.password)
        val iv = ByteArray(IV_LENGTH).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val encrypted = cipher.doFinal(json.toString().toByteArray())
        return Base64.encodeToString(iv + encrypted, BASE64_FLAGS)
    }

    /**
     * @return the decrypted path, or null if the message wasn't encrypted with [key] or is malformed
     */
    fun decrypt(message: String, key: ByteArray): ServerPath? = try {
        val data = Base64.decode(message, BASE64_FLAGS)
        if (data.size <= IV_LENGTH) {
            null
        } else {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(
                Cipher.DECRYPT_MODE,
                SecretKeySpec(key, "AES"),
                GCMParameterSpec(TAG_LENGTH_BITS, data, 0, IV_LENGTH)
            )
            val json = JSONObject(String(cipher.doFinal(data, IV_LENGTH, data.size - IV_LENGTH)))
            ServerPath(
                json.getString("url"),
                json.optString("user").ifEmpty { null },
                json.optString("password").ifEmpty { null }
            )
        }
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: GeneralSecurityException) {
        null
    } catch (_: JSONException) {
        null
    }

    /**
     * Sends [path] to the TV that showed [invitation]. Blocking, so call it from a background thread.
     *
     * @throws IOException if the TV can't be reached or rejected the data
     */
    fun send(invitation: Invitation, path: ServerPath) {
        Socket().use { socket ->
            socket.connect(InetSocketAddress(invitation.host, invitation.port), TIMEOUT_MILLIS)
            socket.soTimeout = TIMEOUT_MILLIS
            val writer = OutputStreamWriter(socket.getOutputStream(), Charsets.UTF_8)
            writer.write(encrypt(path, invitation.key))
            writer.write("\n")
            writer.flush()
            val response = BufferedReader(InputStreamReader(socket.getInputStream(), Charsets.UTF_8)).readLine()
            if (response != RESPONSE_OK) {
                throw IOException("TV responded with $response")
            }
        }
    }
}
