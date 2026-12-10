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

package org.openhab.habdroid.core

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.edit
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import com.google.firebase.messaging.FirebaseMessaging
import java.io.IOException
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import org.openhab.habdroid.R
import org.openhab.habdroid.core.connection.CloudConnection
import org.openhab.habdroid.util.HttpClient
import org.openhab.habdroid.util.PendingIntent_Immutable
import org.openhab.habdroid.util.Util
import org.openhab.habdroid.util.getConfiguredServerIds
import org.openhab.habdroid.util.getConnectionFactory
import org.openhab.habdroid.util.getPrefs
import org.openhab.habdroid.util.getPrimaryServerId
import org.openhab.habdroid.util.getRemoteUrl
import org.openhab.habdroid.util.optStringOrNull
import org.openhab.habdroid.util.parcelable
import org.openhab.habdroid.util.putCloudUserId

class FcmRegistrationWorker(private val context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    /**
     * @author https://stackoverflow.com/a/12707479
     */
    private val deviceName: String get() {
        val manufacturer = Build.MANUFACTURER
        val model = Build.MODEL

        val actualModel = if (model.lowercase(Locale.ROOT).startsWith(manufacturer.lowercase(Locale.ROOT))) {
            model
        } else {
            "$manufacturer $model"
        }

        // Capitalize returned value
        val first = actualModel.elementAtOrNull(0)
        return when {
            first == null -> ""
            Character.isUpperCase(first) -> actualModel
            else -> Character.toUpperCase(first) + actualModel.substring(1)
        }
    }

    override suspend fun doWork(): Result {
        val action = inputData.getString(KEY_ACTION)
        Log.d(TAG, "Run with action $action")

        if (action != ACTION_REGISTER) {
            Log.e(TAG, "Invalid action '$action'")
            return Result.failure()
        }

        val prefs = context.getPrefs()
        val serverId = inputData.getInt(KEY_SERVER_ID, NO_SERVER_ID)
        if (serverId == NO_SERVER_ID) {
            // Work enqueued without a server, e.g. by an older app version: register all servers
            scheduleRegistration(context)
            return Result.success()
        }
        if (serverId !in prefs.getConfiguredServerIds()) {
            Log.d(TAG, "Server $serverId has been removed, nothing to register")
            return Result.success()
        }

        val isPrimary = serverId == prefs.getPrimaryServerId()
        val connection = if (isPrimary) {
            context.getConnectionFactory().primaryFlow.first().cloud?.connection
        } else if (prefs.getRemoteUrl(serverId).isEmpty()) {
            Log.d(TAG, "Server $serverId has no remote connection, nothing to register")
            return Result.success()
        } else {
            context.getConnectionFactory().createCloudConnection(serverId)
        }
        if (connection == null) {
            Log.d(TAG, "Got no cloud connection for server $serverId")
            return retryOrFail()
        }

        val result = registerServer(serverId, connection)
        if (isPrimary) {
            // The registration at the primary server is shown as push notification status
            CloudMessagingHelper.registrationFailureReason = result.exceptionOrNull()
            CloudMessagingHelper.registrationDone = true
        }
        return if (result.isSuccess) Result.success() else retryOrFail()
    }

    private suspend fun registerServer(serverId: Int, connection: CloudConnection): kotlin.Result<Unit> = try {
        val cloudUserId = registerFcm(connection)
        context.getPrefs().edit {
            putCloudUserId(serverId, cloudUserId)
        }
        kotlin.Result.success(Unit)
    } catch (e: HttpClient.HttpException) {
        Log.e(TAG, "FCM registration failed for server $serverId", e)
        kotlin.Result.failure(e)
    } catch (e: IOException) {
        Log.e(TAG, "FCM registration failed for server $serverId", e)
        kotlin.Result.failure(e)
    }

    private fun retryOrFail(): Result {
        Log.d(TAG, "retryOrFail() on attempt $runAttemptCount")
        return if (runAttemptCount > 3) Result.failure() else Result.retry()
    }

    // HttpException is thrown by our HTTP code, IOException can be thrown by FCM
    @Throws(HttpClient.HttpException::class, IOException::class)
    private suspend fun registerFcm(connection: CloudConnection): String? {
        val token = suspendCoroutine<String> { continuation ->
            FirebaseMessaging.getInstance().token
                .addOnSuccessListener { continuation.resume(it) }
                .addOnFailureListener { continuation.resumeWithException(it) }
        }
        val deviceName = withContext(Dispatchers.IO) {
            URLEncoder.encode(
                deviceName + if (Util.isFlavorBeta) " (${context.getString(R.string.beta)})" else "",
                "UTF-8"
            )
        }
        val deviceId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID) +
            if (Util.isFlavorBeta) "-beta" else ""
        val registrationUrl = "addAndroidRegistration?deviceId=$deviceId&deviceModel=$deviceName&regId=$token"

        Log.d(TAG, "Register device at openHAB cloud with URL: $registrationUrl")
        val response = connection.httpClient.get(registrationUrl).asText().response
        Log.d(TAG, "FCM reg id success")
        // openHAB Cloud returns the id of the logged in user, which is sent along with each notification
        return try {
            JSONObject(response).optStringOrNull("userId")
        } catch (e: JSONException) {
            Log.d(TAG, "Registration response doesn't contain a user id", e)
            null
        }
    }

    class ProxyReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val actual = intent.parcelable<Intent>("intent") ?: return

            val data = Data.Builder()
                .putString(KEY_ACTION, actual.action)
                .putInt(KEY_NOTIFICATION_ID, actual.getIntExtra(KEY_NOTIFICATION_ID, -1))
                .build()

            enqueueFcmWorker(context, data)
        }

        companion object {
            internal fun wrap(context: Context, intent: Intent, id: Int): PendingIntent {
                val wrapped = Intent(context, ProxyReceiver::class.java)
                    .putExtra("intent", intent)
                return PendingIntent.getBroadcast(
                    context,
                    id,
                    wrapped,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent_Immutable
                )
            }
        }
    }

    companion object {
        private val TAG = FcmRegistrationWorker::class.java.simpleName

        private const val ACTION_REGISTER = "org.openhab.habdroid.action.REGISTER_GCM"
        private const val KEY_ACTION = "action"
        private const val KEY_NOTIFICATION_ID = "notificationId"
        private const val KEY_SERVER_ID = "serverId"
        private const val NO_SERVER_ID = -1

        /**
         * Registers at all configured servers. Each server is registered (and retried) by its own work.
         */
        internal fun scheduleRegistration(context: Context) {
            context.getPrefs().getConfiguredServerIds().forEach { id -> scheduleRegistration(context, id) }
        }

        internal fun scheduleRegistration(context: Context, serverId: Int) {
            val data = Data.Builder()
                .putString(KEY_ACTION, ACTION_REGISTER)
                .putInt(KEY_SERVER_ID, serverId)
                .build()

            enqueueFcmWorker(context, data, "$TAG-$serverId")
        }

        private fun enqueueFcmWorker(context: Context, data: Data, uniqueName: String = TAG) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val workRequest = OneTimeWorkRequest.Builder(FcmRegistrationWorker::class.java)
                .setConstraints(constraints)
                .setBackoffCriteria(
                    BackoffPolicy.LINEAR,
                    WorkRequest.MIN_BACKOFF_MILLIS,
                    TimeUnit.MILLISECONDS
                )
                .setInputData(data)
                .build()

            WorkManager
                .getInstance(context)
                .enqueueUniqueWork(uniqueName, ExistingWorkPolicy.REPLACE, workRequest)
        }
    }
}
