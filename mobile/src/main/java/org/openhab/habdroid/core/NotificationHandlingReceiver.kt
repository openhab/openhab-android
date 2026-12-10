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
import android.util.Log
import androidx.core.content.IntentCompat
import androidx.core.net.toUri
import org.openhab.habdroid.BuildConfig
import org.openhab.habdroid.model.CloudNotificationAction
import org.openhab.habdroid.model.CloudNotificationId
import org.openhab.habdroid.ui.MainActivity
import org.openhab.habdroid.util.PendingIntent_Immutable
import org.openhab.habdroid.util.getBackgroundTasksManager

class NotificationHandlingReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Log.d(TAG, "onReceive(): $intent")
        when (intent.action) {
            ACTION_DISMISSED -> {
                val notificationId = intent.getIntExtra(EXTRA_NOTIFICATION_ID, 0)
                Log.d(TAG, "Dismissed notification $notificationId")
                NotificationHelper(context).handleNotificationDismissed(notificationId)
            }

            ACTION_NOTIF_ACTION -> {
                val cna = IntentCompat.getParcelableExtra(
                    intent,
                    EXTRA_NOTIFICATION_ACTION,
                    CloudNotificationAction::class.java
                ) ?: return
                val notificationId = IntentCompat.getParcelableExtra(
                    intent,
                    EXTRA_NOTIFICATION_ID,
                    CloudNotificationId::class.java
                ) ?: return
                val serverId = intent.getIntExtra(EXTRA_SERVER_ID, -1).takeIf { it >= 0 }
                Log.d(TAG, "Received action from $notificationId (server $serverId): $cna")

                when (val action = cna.action) {
                    is CloudNotificationAction.Action.ItemCommandAction ->
                        context.getBackgroundTasksManager().enqueueNotificationAction(action, serverId = serverId)

                    is CloudNotificationAction.Action.NoAction -> {
                        // no-op
                    }

                    else -> {
                        throw IllegalArgumentException("Got unexpected action: $action")
                    }
                }
                NotificationHelper(context).cancelNotificationById(notificationId)
            }
        }
    }

    companion object {
        private val TAG = NotificationHandlingReceiver::class.java.simpleName

        const val ACTION_DISMISSED = "${BuildConfig.APPLICATION_ID}.action.NOTIFICATION_DISMISSED"
        const val ACTION_NOTIF_ACTION = "${BuildConfig.APPLICATION_ID}.action.NOTIFICATION_ACTION"

        const val EXTRA_NOTIFICATION_ID = "notification_id"
        const val EXTRA_NOTIFICATION_ACTION = "notification_action"
        const val EXTRA_SERVER_ID = "server_id"

        fun createDismissedPendingIntent(context: Context, notificationId: Int): PendingIntent {
            val intent = Intent(context, NotificationHandlingReceiver::class.java).apply {
                action = ACTION_DISMISSED
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
            }
            return PendingIntent.getBroadcast(
                context,
                notificationId,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent_Immutable
            )
        }

        /**
         * Create the intent for actions that open an activity
         *
         * @return The intent, or null if the action is handled in the background
         */
        fun createActivityIntent(
            context: Context,
            notificationId: CloudNotificationId,
            cna: CloudNotificationAction,
            serverId: Int? = null
        ): Intent? = when (val cnaAction = cna.action) {
            is CloudNotificationAction.Action.UiCommandAction -> {
                Intent(context, MainActivity::class.java).apply {
                    action = Intent.ACTION_VIEW
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NEW_TASK
                    putExtra(MainActivity.EXTRA_UI_COMMAND, cnaAction.command)
                    putExtra(MainActivity.EXTRA_CLOUD_NOTIFICATION_ID, notificationId)
                    serverId?.let { putExtra(MainActivity.EXTRA_SERVER_ID, it) }
                }
            }

            is CloudNotificationAction.Action.UrlAction -> {
                Intent(Intent.ACTION_VIEW, cnaAction.url.toUri()).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_NEW_TASK
                }
            }

            is CloudNotificationAction.Action.AppAction -> {
                Intent(Intent.ACTION_MAIN).apply {
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    setPackage(cnaAction.packageName)
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED
                }
            }

            else -> null
        }

        fun createActionPendingIntent(
            context: Context,
            notificationId: CloudNotificationId,
            cna: CloudNotificationAction,
            serverId: Int? = null
        ): PendingIntent {
            val activityIntent = createActivityIntent(context, notificationId, cna, serverId)
            if (activityIntent != null) {
                return PendingIntent.getActivity(
                    context,
                    notificationId.notificationId + cna.hashCode(),
                    activityIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent_Immutable
                )
            }
            val intent = Intent(context, NotificationHandlingReceiver::class.java).apply {
                action = ACTION_NOTIF_ACTION
                putExtra(EXTRA_NOTIFICATION_ID, notificationId)
                putExtra(EXTRA_NOTIFICATION_ACTION, cna)
                serverId?.let { putExtra(EXTRA_SERVER_ID, it) }
            }
            return PendingIntent.getBroadcast(
                context,
                notificationId.notificationId + cna.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent_Immutable
            )
        }
    }
}
