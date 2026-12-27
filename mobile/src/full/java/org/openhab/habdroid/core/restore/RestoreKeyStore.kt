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
import android.os.Build
import android.util.Base64
import androidx.annotation.RequiresApi
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CreateRestoreCredentialRequest
import androidx.credentials.CreateRestoreCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetRestoreCredentialOption
import androidx.credentials.RestoreCredential
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.exceptions.restorecredential.E2eeUnavailableException
import java.security.SecureRandom
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Stores data in the "largeBlob" of the app's restore key, which Google Play services transfers to new devices.
 *
 * The restore key is meant to be used for signing in to a WebAuthn server. openHAB servers don't support that, so the
 * key itself isn't used and all challenges are created locally.
 *
 * See https://developer.android.com/identity/sign-in/restore-credentials-implementation
 */
@RequiresApi(Build.VERSION_CODES.P)
class RestoreKeyStore(private val context: Context) {
    private val credentialManager = CredentialManager.create(context)

    // Must be a valid domain, but there's no need to host anything there
    private val rpId = context.packageName.replace('_', '-')

    /**
     * Create a new key without data. This replaces the existing key including its data.
     *
     * @return false if storing data isn't supported
     * @throws E2eeUnavailableException if [cloudBackup] is set, but the device doesn't support encrypted backups, e.g.
     * because it has no screen lock. The existing key isn't changed in this case.
     */
    @Throws(CreateCredentialException::class, JSONException::class)
    suspend fun create(cloudBackup: Boolean): Boolean {
        val user = JSONObject()
            .put("id", USER_NAME.toByteArray().toBase64Url())
            .put("name", USER_NAME)
            .put("displayName", USER_NAME)
        val algorithm = JSONObject()
            .put("type", "public-key")
            .put("alg", ALGORITHM_ES256)
        val json = JSONObject()
            .put("challenge", createChallenge())
            .put("rp", JSONObject().put("id", rpId).put("name", USER_NAME))
            .put("user", user)
            .put("pubKeyCredParams", JSONArray().put(algorithm))
            .put("extensions", largeBlobExtension("support", "preferred"))
        val request = CreateRestoreCredentialRequest(json.toString(), cloudBackup)
        val response = credentialManager.createCredential(context, request) as CreateRestoreCredentialResponse
        return getLargeBlobResult(response.responseJson)?.optBoolean("supported") == true
    }

    /**
     * Attach data to the existing key.
     */
    @Throws(GetCredentialException::class, JSONException::class)
    suspend fun write(data: String): Boolean {
        val result = get(largeBlobExtension("write", data.toByteArray().toBase64Url()))
        return result?.optBoolean("written") == true
    }

    /**
     * @return the data attached to the key or null if there's no key or no data
     */
    @Throws(GetCredentialException::class, JSONException::class)
    suspend fun read(): String? {
        val result = try {
            get(largeBlobExtension("read", true))
        } catch (_: NoCredentialException) {
            null
        }
        val blob = result?.takeUnless { it.isNull("blob") }?.getString("blob")
        if (blob.isNullOrEmpty()) {
            return null
        }
        return try {
            String(Base64.decode(blob, Base64.URL_SAFE))
        } catch (e: IllegalArgumentException) {
            throw JSONException("Data isn't valid base64: ${e.message}")
        }
    }

    @Throws(ClearCredentialException::class)
    suspend fun clear() {
        credentialManager.clearCredentialState(
            ClearCredentialStateRequest(ClearCredentialStateRequest.TYPE_CLEAR_RESTORE_CREDENTIAL)
        )
    }

    private suspend fun get(extensions: JSONObject): JSONObject? {
        val json = JSONObject()
            .put("challenge", createChallenge())
            .put("rpId", rpId)
            .put("extensions", extensions)
        val request = GetCredentialRequest(listOf(GetRestoreCredentialOption(json.toString())))
        val credential = credentialManager.getCredential(context, request).credential as? RestoreCredential
        return credential?.let { getLargeBlobResult(it.authenticationResponseJson) }
    }

    private fun largeBlobExtension(key: String, value: Any) =
        JSONObject().put("largeBlob", JSONObject().put(key, value))

    private fun getLargeBlobResult(responseJson: String): JSONObject? = JSONObject(responseJson)
        .optJSONObject("clientExtensionResults")
        ?.optJSONObject("largeBlob")

    private fun createChallenge() = ByteArray(32).also { SecureRandom().nextBytes(it) }.toBase64Url()

    private fun ByteArray.toBase64Url() =
        Base64.encodeToString(this, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    companion object {
        const val MAX_DATA_BYTES = 16 * 1024
        private const val USER_NAME = "openHAB"
        private const val ALGORITHM_ES256 = -7
    }
}
