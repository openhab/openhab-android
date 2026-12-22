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

package org.openhab.habdroid.car

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.ApplicationInfo
import android.util.Log
import androidx.annotation.CallSuper
import androidx.car.app.CarAppService
import androidx.car.app.Session
import androidx.car.app.SessionInfo
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ServiceLifecycleDispatcher
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.openhab.habdroid.core.connection.Connection
import org.openhab.habdroid.core.connection.ConnectionFactory
import org.openhab.habdroid.core.sitemap.SitemapPageRepository
import org.openhab.habdroid.model.DefaultSitemap
import org.openhab.habdroid.model.ServerConfiguration
import org.openhab.habdroid.model.ServerProperties
import org.openhab.habdroid.model.Widget
import org.openhab.habdroid.util.HttpClient
import org.openhab.habdroid.util.PrefKeys
import org.openhab.habdroid.util.getConfiguredServerIds
import org.openhab.habdroid.util.getConnectionFactory
import org.openhab.habdroid.util.getPrefs
import org.openhab.habdroid.util.getPrimaryServerId
import org.openhab.habdroid.util.getSecretPrefs
import org.openhab.habdroid.util.isDemoModeEnabled
import org.openhab.habdroid.util.onDestroy

class CarService :
    CarAppService(),
    LifecycleOwner,
    SitemapPageRepository.Callback {

    private val dispatcher = ServiceLifecycleDispatcher(this)
    private val pageRepository = SitemapPageRepository(lifecycleScope)
    private val sessions = mutableMapOf<String, CarSession>()
    private val initDataFlow = MutableStateFlow<Result<InitData>?>(null)
    private val sitemapFlow = MutableStateFlow<DefaultSitemap?>(null)
    private val demoModeFlow = MutableStateFlow(false)

    override val lifecycle get() = dispatcher.lifecycle
    override val isDetailedLoggingEnabled get() = false
    override val serverProperties get() = initDataFlow.value?.getOrNull()?.props

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == PrefKeys.DEMO_MODE || key == PrefKeys.SERVER_IDS) {
            updateDemoMode()
        }
        if (key == PrefKeys.PRIMARY_SERVER_ID ||
            key == PrefKeys.DEMO_MODE ||
            key == PrefKeys.SERVER_IDS ||
            key?.startsWith(PrefKeys.CAR_SITEMAP_NAME_PREFIX) == true ||
            key?.startsWith(PrefKeys.CAR_SITEMAP_LABEL_PREFIX) == true ||
            key?.startsWith(PrefKeys.DEFAULT_SITEMAP_NAME_PREFIX) == true ||
            key?.startsWith(PrefKeys.DEFAULT_SITEMAP_LABEL_PREFIX) == true
        ) {
            updateDefaultSitemap()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @CallSuper
    override fun onCreate() {
        dispatcher.onServicePreSuperOnCreate()
        super.onCreate()

        getPrefs().registerOnSharedPreferenceChangeListener(prefsListener)
        updateDemoMode()
        updateDefaultSitemap()

        pageRepository.setCallback(this)
        pageRepository.start()

        lifecycleScope.launch {
            demoModeFlow
                .flatMapLatest { demoMode ->
                    if (demoMode) {
                        flowOf(ConnectionFactory.ConnectionResult(getConnectionFactory().createDemoConnection(), null))
                    } else {
                        getConnectionFactory().primaryFlow.map { info -> info.conn }
                    }
                }
                .collectLatest { conn ->
                    Log.d(TAG, "Primary connection change, trigger init data reload")
                    initDataFlow.value = initializeConnectionAndLoadData(conn)
                }
        }
    }

    @CallSuper
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        dispatcher.onServicePreSuperOnStart()
        return super.onStartCommand(intent, flags, startId)
    }

    @CallSuper
    override fun onDestroy() {
        dispatcher.onServicePreSuperOnDestroy()
        pageRepository.stop()
        getPrefs().unregisterOnSharedPreferenceChangeListener(prefsListener)
        super.onDestroy()
    }

    override fun onCreateSession(sessionInfo: SessionInfo): Session {
        dispatcher.onServicePreSuperOnBind()
        val session = CarSession(
            sitemapsFlow = initDataFlow.map { result -> result?.map { it.props.sitemaps } },
            defaultSitemapFlow = sitemapFlow,
            onPageListChanged = this::updateConnections,
            onSendWidgetCommand = this::sendWidgetCommand
        )
        session.lifecycle.onDestroy {
            sessions.remove(sessionInfo.sessionId)
        }
        sessions[sessionInfo.sessionId] = session
        return session
    }

    override fun createHostValidator(): HostValidator =
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator.Builder(this)
                .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
                .build()
        }

    override fun onPageUpdated(pageUrl: String, pageTitle: String?, widgets: List<Widget>) {
        sessions.values.forEach { it.handlePageUpdate(pageUrl, widgets) }
    }

    override fun onWidgetUpdated(pageUrl: String, widget: Widget) {
        sessions.values.forEach { it.handleWidgetUpdate(pageUrl, widget) }
    }

    override fun onPageTitleUpdated(pageUrl: String, title: String) {
        // Ignored (page title updates count against step limit)
    }

    override fun onLoadFailure(error: HttpClient.HttpException) {
        sessions.values.forEach { it.handleLoadFailure(error) }
    }

    override fun onSseFailure() {
        // ignored
    }

    private suspend fun initializeConnectionAndLoadData(connResult: ConnectionFactory.ConnectionResult?) = when {
        connResult == null -> null

        connResult.connection != null ->
            when (val result = ServerProperties.fetch(connResult.connection)) {
                is ServerProperties.Companion.PropsSuccess -> {
                    Result.success(InitData(connResult.connection, result.props))
                }

                is ServerProperties.Companion.PropsFailure ->
                    Result.failure(result.error)
            }

        connResult.failureReason != null -> Result.failure(connResult.failureReason)

        else -> throw IllegalStateException()
    }

    private fun updateConnections() {
        val data = initDataFlow.value?.getOrNull() ?: return
        val pageUrlSet = mutableSetOf<String>()
        sessions.values.forEach { pageUrlSet += it.pageUrls }
        pageRepository.updateActiveConnections(pageUrlSet.toList(), data.connection)
    }

    private fun sendWidgetCommand(widget: Widget, command: String, sourceId: String) {
        val connection = initDataFlow.value?.getOrNull()?.connection ?: return
        connection.httpClient.sendItemCommand(widget.item, command, sourceId)
    }

    /**
     * Use the demo server if demo mode is enabled or no server is configured yet, so the car app is usable
     * without setting up the app on the phone first.
     */
    private fun shouldUseDemoMode(): Boolean {
        val prefs = getPrefs()
        return prefs.isDemoModeEnabled() || prefs.getConfiguredServerIds().isEmpty()
    }

    private fun updateDemoMode() {
        demoModeFlow.value = shouldUseDemoMode()
    }

    private fun updateDefaultSitemap() {
        val prefs = getPrefs()
        if (shouldUseDemoMode()) {
            // Same sitemap the phone app shows in demo mode
            sitemapFlow.value = DefaultSitemap("home", "Smart Home")
            return
        }
        val config = ServerConfiguration.load(prefs, getSecretPrefs(), prefs.getPrimaryServerId())
        sitemapFlow.value = config?.autoSitemap ?: config?.defaultSitemap
    }

    private data class InitData(val connection: Connection, val props: ServerProperties)

    companion object {
        const val TAG = "CarService"
    }
}
