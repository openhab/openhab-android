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
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import androidx.core.content.pm.PackageInfoCompat
import androidx.credentials.exceptions.restorecredential.E2eeUnavailableException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.openhab.habdroid.core.OpenHabApplication
import org.openhab.habdroid.util.PrefKeys
import org.openhab.habdroid.util.getPrefs
import org.openhab.habdroid.util.getSecretPrefs
import org.openhab.habdroid.util.getStringOrNull

/**
 * Transfers the server credentials to new devices.
 *
 * They aren't part of the regular backup, because that one isn't necessarily encrypted.
 */
object RestoreCredentialsHelper {
    private val TAG = RestoreCredentialsHelper::class.java.simpleName

    // First version that can attach data to restore keys
    private const val MIN_PLAY_SERVICES_VERSION = 264310000L
    private const val PLAY_SERVICES_PACKAGE = "com.google.android.gms"

    private const val SYNC_DELAY_MILLIS = 1000L

    // Android cancels the restore after 30 seconds
    private const val RESTORE_TIMEOUT_MILLIS = 15_000L

    /**
     * The data stored on this device, [STATE_CLEARED] or [STATE_UNKNOWN]. It's not set until credentials restored from
     * another device have been read. As it contains credentials, it's stored in the secret prefs, which also aren't
     * part of backups.
     */
    private const val KEY_STATE = "restore_credentials_state"
    private const val KEY_CLOUD_BACKUP = "restore_credentials_cloud_backup"
    private const val STATE_CLEARED = "cleared"
    private const val STATE_UNKNOWN = "unknown"

    private val mutex = Mutex()
    private var syncJob: Job? = null
    private lateinit var appContext: Context

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PrefKeys.RESTORE_CREDENTIALS_ENABLED || ServerCredentials.isCredentialsPref(key)) {
            scheduleSync(true)
        }
    }

    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.P)
    fun isSupported(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            return false
        }
        return try {
            val info = context.packageManager.getPackageInfo(PLAY_SERVICES_PACKAGE, 0)
            PackageInfoCompat.getLongVersionCode(info) >= MIN_PLAY_SERVICES_VERSION
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    /**
     * Restore credentials if that hasn't been done yet and store them now and whenever they change
     */
    fun start(context: Context) {
        // Don't touch the restore key if Play services are too old: Creating a new one would delete the data
        // transferred from the old device, which can be read once Play services have been updated.
        if (!isSupported(context)) {
            Log.d(TAG, "Restoring credentials isn't supported")
            return
        }
        appContext = context.applicationContext
        context.getPrefs().registerOnSharedPreferenceChangeListener(prefsListener)
        context.getSecretPrefs().registerOnSharedPreferenceChangeListener(prefsListener)
        scheduleSync(false)
    }

    /**
     * Restore credentials while Android restores the app's settings. There may be no [OpenHabApplication] at this
     * point.
     */
    fun restoreBlocking(context: Context) {
        if (!isSupported(context) || !isEnabled(context)) {
            return
        }
        runBlocking(Dispatchers.IO) {
            try {
                withTimeoutOrNull(RESTORE_TIMEOUT_MILLIS) {
                    restore(context, OpenHabApplication.openSecretPrefs(context))
                } ?: Log.w(TAG, "Timeout when restoring credentials")
            } catch (e: Exception) {
                // It's tried again when the app is started
                Log.w(TAG, "Unable to restore credentials", e)
            }
        }
    }

    private fun scheduleSync(changed: Boolean) {
        syncJob?.cancel()
        syncJob = GlobalScope.launch(Dispatchers.IO) {
            if (changed) {
                // Several preferences are changed at once when saving a server, so wait for further changes
                delay(SYNC_DELAY_MILLIS)
            }
            mutex.withLock {
                try {
                    sync(appContext, changed)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // It's tried again on the next change or app start
                    Log.w(TAG, "Unable to store credentials", e)
                }
            }
        }
    }

    private suspend fun sync(context: Context, changed: Boolean) {
        if (!isSupported(context)) {
            return
        }
        val prefs = context.getPrefs()
        val secretPrefs = context.getSecretPrefs()
        val keyStore = RestoreKeyStore(context)

        if (!isEnabled(context)) {
            clear(keyStore, secretPrefs)
            return
        }

        if (secretPrefs.getStringOrNull(KEY_STATE) == null) {
            try {
                restore(context, secretPrefs)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Unable to restore credentials", e)
                if (!changed) {
                    // Keep the data to try it again later, unless the user has entered credentials in the meantime
                    return
                }
            }
        }

        val credentials = ServerCredentials.load(prefs, secretPrefs)
        val state = secretPrefs.getStringOrNull(KEY_STATE)
        if (credentials.entries.isEmpty()) {
            if (state != null) {
                clear(keyStore, secretPrefs)
            }
            return
        }

        val data = credentials.toJson()
        if (data.toByteArray().size > RestoreKeyStore.MAX_DATA_BYTES) {
            Log.w(TAG, "Credentials are too large")
            // Don't restore outdated credentials
            clear(keyStore, secretPrefs)
            return
        }
        val hasCloudBackup = secretPrefs.getBoolean(KEY_CLOUD_BACKUP, false)
        if (data == state && hasCloudBackup) {
            Log.d(TAG, "Credentials are already stored")
            return
        }
        store(keyStore, secretPrefs, data, data == state)
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private suspend fun store(
        keyStore: RestoreKeyStore,
        secretPrefs: SharedPreferences,
        data: String,
        isStoredWithoutCloudBackup: Boolean
    ) {
        secretPrefs.edit(commit = true) { putString(KEY_STATE, STATE_UNKNOWN) }
        var cloudBackup = true
        val supported = try {
            keyStore.create(true)
        } catch (_: E2eeUnavailableException) {
            cloudBackup = false
            if (isStoredWithoutCloudBackup) {
                Log.d(TAG, "Credentials are already stored, cloud backup is still unavailable")
                secretPrefs.edit { putString(KEY_STATE, data) }
                return
            }
            keyStore.create(false)
        }
        if (supported && keyStore.write(data)) {
            secretPrefs.edit {
                putString(KEY_STATE, data)
                putBoolean(KEY_CLOUD_BACKUP, cloudBackup)
            }
            Log.d(TAG, "Stored credentials, cloud backup: $cloudBackup")
        } else {
            Log.w(TAG, "Credentials not stored, supported: $supported")
        }
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private suspend fun clear(keyStore: RestoreKeyStore, secretPrefs: SharedPreferences) {
        if (secretPrefs.getStringOrNull(KEY_STATE) == STATE_CLEARED) {
            return
        }
        // If clearing fails, it's tried again on the next app start
        secretPrefs.edit(commit = true) { putString(KEY_STATE, STATE_UNKNOWN) }
        keyStore.clear()
        secretPrefs.edit { putString(KEY_STATE, STATE_CLEARED) }
        Log.d(TAG, "Cleared credentials")
    }

    @RequiresApi(Build.VERSION_CODES.P)
    private suspend fun restore(context: Context, secretPrefs: SharedPreferences) {
        val data = RestoreKeyStore(context).read()
        if (data == null) {
            Log.d(TAG, "No credentials to restore")
            return
        }
        val prefs = context.getPrefs()
        val count = ServerCredentials.fromJson(data).applyTo(prefs, secretPrefs)
        Log.d(TAG, "Restored credentials for $count URLs")
        if (count > 0) {
            prefs.edit(commit = true) { putBoolean(PrefKeys.CREDENTIALS_RESTORED, true) }
        }
    }

    private fun isEnabled(context: Context) = context.getPrefs().getBoolean(PrefKeys.RESTORE_CREDENTIALS_ENABLED, true)
}
