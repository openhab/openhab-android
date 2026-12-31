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

package org.openhab.habdroid.wear.tile

import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.wear.compose.material3.AppScaffold
import androidx.wear.compose.material3.CircularProgressIndicator
import androidx.wear.compose.material3.ScreenScaffold
import kotlinx.coroutines.launch
import org.json.JSONException
import org.openhab.habdroid.util.HttpClient
import org.openhab.habdroid.wear.ui.CommandConfirmationDialog
import org.openhab.habdroid.wear.ui.WearTheme
import org.openhab.habdroid.wear.util.buildSourceId
import org.openhab.habdroid.wear.util.findWearSitemap
import org.openhab.habdroid.wear.util.loadPageWidgets
import org.openhab.habdroid.wear.wearApplication

/**
 * Asks the user to confirm a command of a widget on the tile (`confirmCmd` in the sitemap), as the tile itself can't
 * show a dialog. The widget is loaded again before sending the command, so the command goes to its current item.
 */
class TileCommandConfirmationActivity : ComponentActivity() {
    private val sending = mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val widgetId = intent.getStringExtra(EXTRA_WIDGET_ID)
        val command = intent.getStringExtra(EXTRA_COMMAND)
        val title = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        val message = intent.getStringExtra(EXTRA_MESSAGE)
        if (widgetId == null || command == null || message == null) {
            finish()
            return
        }
        setContent {
            WearTheme {
                AppScaffold {
                    ScreenScaffold {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            if (sending.value) {
                                CircularProgressIndicator()
                            }
                        }
                    }
                    CommandConfirmationDialog(
                        title = title.takeIf { !sending.value },
                        message = message.takeIf { !sending.value },
                        onConfirm = { send(widgetId, command) },
                        onCancel = { finish() }
                    )
                }
            }
        }
    }

    private fun send(widgetId: String, command: String) {
        sending.value = true
        lifecycleScope.launch {
            sendCommand(widgetId, command)
            SitemapTileService.requestUpdate(this@TileCommandConfirmationActivity)
            finish()
        }
    }

    private suspend fun sendCommand(widgetId: String, command: String) {
        val connected = wearApplication.connectionManager.awaitConnection() ?: return
        val sitemap = connected.properties.findWearSitemap(
            connected.config.tileSitemapName ?: connected.config.sitemapName
        ) ?: return
        val widget = try {
            connected.connection.loadPageWidgets(sitemap.homepageLink).firstOrNull { widget -> widget.id == widgetId }
        } catch (e: HttpClient.HttpException) {
            Log.w(TAG, "Loading ${sitemap.homepageLink} failed", e)
            null
        } catch (e: JSONException) {
            Log.w(TAG, "Parsing ${sitemap.homepageLink} failed", e)
            null
        }
        if (widget == null) {
            Log.w(TAG, "Widget $widgetId not found, don't send command")
            return
        }
        // The activity is exported for the tile, so make sure only commands of the tile are sent
        val isTileCommand = command == "ON" || command == "OFF" || widget.mappings.any { it.value == command }
        if (!isTileCommand) {
            Log.w(TAG, "$command isn't a command of widget $widgetId, don't send it")
            return
        }
        Log.d(TAG, "Send $command to ${widget.item?.name}")
        connected.connection.httpClient
            .sendItemCommand(widget.item, command, buildSourceId(sitemap, sitemap.homepageLink))
            ?.join()
    }

    companion object {
        private val TAG = TileCommandConfirmationActivity::class.java.simpleName
        const val EXTRA_WIDGET_ID = "widgetId"
        const val EXTRA_COMMAND = "command"
        const val EXTRA_TITLE = "title"
        const val EXTRA_MESSAGE = "message"
    }
}
