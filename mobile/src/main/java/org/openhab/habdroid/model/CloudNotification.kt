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

package org.openhab.habdroid.model

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Parcelable
import android.util.Base64
import android.util.Log
import java.text.ParseException
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import kotlinx.parcelize.Parcelize
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONException
import org.json.JSONObject
import org.openhab.habdroid.core.connection.Connection
import org.openhab.habdroid.util.HttpClient
import org.openhab.habdroid.util.IconBackground
import org.openhab.habdroid.util.ImageConversionPolicy
import org.openhab.habdroid.util.ItemClient
import org.openhab.habdroid.util.getIconFallbackColor
import org.openhab.habdroid.util.map
import org.openhab.habdroid.util.optStringOrNull

@Parcelize
@ConsistentCopyVisibility
data class CloudNotificationId internal constructor(val persistedId: String, val referenceId: String?) : Parcelable {
    val notificationId get() = (referenceId ?: persistedId).hashCode()
}

sealed class CloudMessage : Parcelable {
    abstract val id: CloudNotificationId

    @Parcelize
    @ConsistentCopyVisibility
    data class CloudNotification internal constructor(
        override val id: CloudNotificationId,
        val title: String,
        val message: String,
        val createdTimestamp: Long,
        val icon: IconResource?,
        val tag: String?,
        val actions: List<CloudNotificationAction>?,
        val onClickAction: CloudNotificationAction?,
        val mediaAttachmentUrl: String?,
        // Configured server this notification originates from, null if unknown
        val serverId: Int? = null
    ) : CloudMessage() {
        /**
         * Item attachments show the current item state, so only the image saved when the notification arrived
         * belongs to the notification
         */
        val hasItemAttachment: Boolean get() = mediaAttachmentUrl?.startsWith("item:") == true

        suspend fun loadImage(connection: Connection, context: Context, size: Int): Bitmap? {
            if (mediaAttachmentUrl == null) {
                return null
            }
            val targetSize = if (size > 0) size else context.resources.displayMetrics.widthPixels
            val itemStateFromMedia = if (mediaAttachmentUrl.startsWith("item:")) {
                val itemName = mediaAttachmentUrl.removePrefix("item:")
                val item = try {
                    ItemClient.loadItem(connection, itemName)
                } catch (e: HttpClient.HttpException) {
                    Log.e(TAG, "Error loading item for image", e)
                    null
                }
                item?.state?.asString
            } else {
                null
            }
            if (itemStateFromMedia != null && itemStateFromMedia.toHttpUrlOrNull() == null) {
                // media attachment is an item, but item state is not a URL -> interpret as base64 encoded image
                return try {
                    val dataString = itemStateFromMedia.substring(itemStateFromMedia.indexOf(",") + 1)
                    val data = Base64.decode(dataString, Base64.DEFAULT)
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
                    var sampleSize = 1
                    while (bounds.outWidth / (sampleSize * 2) >= targetSize) {
                        sampleSize *= 2
                    }
                    val options = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                    BitmapFactory.decodeByteArray(data, 0, data.size, options)
                } catch (e: IllegalArgumentException) {
                    null
                }
            }
            val fallbackColor = context.getIconFallbackColor(IconBackground.APP_THEME)
            return try {
                connection.httpClient
                    .get(itemStateFromMedia ?: mediaAttachmentUrl)
                    .asBitmap(targetSize, fallbackColor, ImageConversionPolicy.PreferTargetSize)
                    .response
            } catch (e: HttpClient.HttpException) {
                Log.e(TAG, "Error loading image", e)
                null
            }
        }
    }

    @Parcelize
    data class CloudHideNotificationRequest(override val id: CloudNotificationId, val tag: String?) : CloudMessage()

    companion object {
        val TAG = CloudNotification::class.java.simpleName
    }
}

@Throws(JSONException::class)
fun JSONObject.toCloudMessage(): CloudMessage? {
    val payload = optJSONObject("payload")
    val id = CloudNotificationId(getString("_id"), payload?.optStringOrNull("reference-id"))
    val tag = payload?.optStringOrNull("tag") ?: optStringOrNull("severity")
    // Old notifications don't contain "type", so fallback to normal notifications here.
    val type = payload?.optStringOrNull("type") ?: "notification"

    return when (type) {
        "notification" -> {
            val created = if (has("created")) {
                val format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.S'Z'", Locale.US)
                format.timeZone = TimeZone.getTimeZone("UTC")
                try {
                    format.parse(getString("created"))?.time ?: 0L
                } catch (e: ParseException) {
                    0L
                }
            } else {
                0L
            }
            CloudMessage.CloudNotification(
                id = id,
                title = payload?.optString("title").orEmpty(),
                message = payload?.optString("message", "") ?: getString("message"),
                createdTimestamp = created,
                icon = (payload?.optStringOrNull("icon") ?: optStringOrNull("icon")).toOH2IconResource(),
                tag = tag,
                actions = payload?.optJSONArray("actions")?.map { it.toCloudNotificationAction() }?.filterNotNull(),
                onClickAction = payload?.optStringOrNull("on-click")?.let { CloudNotificationAction("", it) },
                mediaAttachmentUrl = payload?.optStringOrNull("media-attachment-url")
            )
        }

        "hideNotification" -> {
            CloudMessage.CloudHideNotificationRequest(id, tag)
        }

        else -> {
            Log.w(CloudMessage.TAG, "Got unknown message type $type")
            null
        }
    }
}

@Parcelize
@ConsistentCopyVisibility
data class CloudNotificationAction internal constructor(val label: String, private val internalAction: String) :
    Parcelable {
    sealed class Action {
        data class UrlAction(val url: String) : Action()
        data class ItemCommandAction(val itemName: String, val command: String) : Action()
        data class UiCommandAction(val command: String) : Action()
        data class AppAction(val packageName: String) : Action()
        data object NoAction : Action()
    }

    val action: Action get() {
        val split = internalAction.split(":", limit = 3)
        return when {
            split[0] == "command" && split.size == 3 ->
                Action.ItemCommandAction(split[1], split[2])

            internalAction.startsWith("http://") || internalAction.startsWith("https://") ->
                Action.UrlAction(internalAction)

            split[0] == "ui" && split.size == 3 -> {
                Action.UiCommandAction("${split[1]}:${split[2]}")
            }

            split[0] == "ui" && split.size == 2 -> {
                Action.UiCommandAction("navigate:${split[1]}")
            }

            split[0] == "app" -> {
                // Syntax: app:android=$appId,ios=$appId:$path, either platform may be omitted
                internalAction.removePrefix("app:")
                    .split(",")
                    .map { it.trim() }
                    .firstOrNull { it.startsWith("android=") }
                    ?.removePrefix("android=")
                    ?.takeIf { it.isNotEmpty() }
                    ?.let { Action.AppAction(it) }
                    ?: Action.NoAction
            }

            else -> Action.NoAction
        }
    }
}

fun String?.toCloudNotificationAction(): CloudNotificationAction? {
    val split = this?.split("=", limit = 2)
    if (split?.size != 2) {
        return null
    }
    return CloudNotificationAction(split.component1(), split.component2())
}

fun JSONObject?.toCloudNotificationAction(): CloudNotificationAction? {
    val action = this?.optStringOrNull("action") ?: return null
    val title = optStringOrNull("title") ?: return null
    return CloudNotificationAction(title, action)
}
