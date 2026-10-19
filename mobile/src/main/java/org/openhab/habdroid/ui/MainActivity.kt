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

package org.openhab.habdroid.ui

import android.Manifest
import android.app.Dialog
import android.app.PendingIntent
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.Icon
import android.location.LocationManager
import android.nfc.NfcAdapter
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.text.SpannableStringBuilder
import android.text.style.RelativeSizeSpan
import android.util.Base64
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.WindowManager
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.core.content.edit
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.location.LocationManagerCompat
import androidx.core.text.inSpans
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.forEach
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.drawerlayout.widget.DrawerLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import de.duenndns.ssl.MemorizingTrustManager
import java.nio.charset.Charset
import java.util.concurrent.CancellationException
import javax.jmdns.ServiceInfo
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.consumeEach
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.openhab.habdroid.BuildConfig
import org.openhab.habdroid.R
import org.openhab.habdroid.background.BackgroundTasksManager
import org.openhab.habdroid.background.NotificationUpdateObserver
import org.openhab.habdroid.background.PeriodicItemUpdateWorker
import org.openhab.habdroid.background.SystemEventBroadcastReceiver
import org.openhab.habdroid.core.CloudMessagingHelper
import org.openhab.habdroid.core.NotificationHelper
import org.openhab.habdroid.core.OpenHabApplication
import org.openhab.habdroid.core.UpdateBroadcastReceiver
import org.openhab.habdroid.core.connection.Connection
import org.openhab.habdroid.core.connection.ConnectionFactory
import org.openhab.habdroid.core.connection.ConnectionNotInitializedException
import org.openhab.habdroid.core.connection.DemoConnection
import org.openhab.habdroid.core.connection.NetworkNotAvailableException
import org.openhab.habdroid.core.connection.NoUrlInformationException
import org.openhab.habdroid.core.connection.WrongWifiException
import org.openhab.habdroid.databinding.ActivityMainBinding
import org.openhab.habdroid.databinding.DrawerHeaderBinding
import org.openhab.habdroid.model.CloudMessage
import org.openhab.habdroid.model.CloudNotificationId
import org.openhab.habdroid.model.LinkedPage
import org.openhab.habdroid.model.ServerConfiguration
import org.openhab.habdroid.model.ServerProperties
import org.openhab.habdroid.model.Sitemap
import org.openhab.habdroid.model.WebViewUi
import org.openhab.habdroid.model.hasWebViewUiInstalled
import org.openhab.habdroid.model.sortedWithDefaultName
import org.openhab.habdroid.model.toTagData
import org.openhab.habdroid.ui.activity.ContentController
import org.openhab.habdroid.ui.bridge.MainUiBridge
import org.openhab.habdroid.ui.bridge.MainUiMenu
import org.openhab.habdroid.ui.bridge.MenuEntry
import org.openhab.habdroid.ui.homescreenwidget.VoiceWidget
import org.openhab.habdroid.ui.homescreenwidget.VoiceWidgetWithIcon
import org.openhab.habdroid.ui.preference.PreferencesActivity
import org.openhab.habdroid.ui.preference.widgets.toItemUpdatePrefValue
import org.openhab.habdroid.ui.tv.TvMainActivity
import org.openhab.habdroid.util.AsyncServiceResolver
import org.openhab.habdroid.util.CrashReportingHelper
import org.openhab.habdroid.util.HttpClient
import org.openhab.habdroid.util.IconBackground
import org.openhab.habdroid.util.ImageConversionPolicy
import org.openhab.habdroid.util.ItemClient
import org.openhab.habdroid.util.PendingIntent_Immutable
import org.openhab.habdroid.util.PrefKeys
import org.openhab.habdroid.util.ScreenLockMode
import org.openhab.habdroid.util.Util
import org.openhab.habdroid.util.addToPrefs
import org.openhab.habdroid.util.areSitemapsShownInDrawer
import org.openhab.habdroid.util.determineDataUsagePolicy
import org.openhab.habdroid.util.getActiveServerId
import org.openhab.habdroid.util.getBackgroundTasksManager
import org.openhab.habdroid.util.getConfiguredServerIds
import org.openhab.habdroid.util.getConnectionFactory
import org.openhab.habdroid.util.getCurrentWifiSsid
import org.openhab.habdroid.util.getDefaultSitemap
import org.openhab.habdroid.util.getGroupItems
import org.openhab.habdroid.util.getHumanReadableErrorMessage
import org.openhab.habdroid.util.getIconFallbackColor
import org.openhab.habdroid.util.getPrefs
import org.openhab.habdroid.util.getPrimaryServerId
import org.openhab.habdroid.util.getRemoteUrl
import org.openhab.habdroid.util.getSecretPrefs
import org.openhab.habdroid.util.getStringOrNull
import org.openhab.habdroid.util.getWifiManager
import org.openhab.habdroid.util.hasPermissions
import org.openhab.habdroid.util.isDebugModeEnabled
import org.openhab.habdroid.util.isScreenTimerDisabled
import org.openhab.habdroid.util.isTv
import org.openhab.habdroid.util.openInAppStore
import org.openhab.habdroid.util.orDefaultIfEmpty
import org.openhab.habdroid.util.parcelable
import org.openhab.habdroid.util.putActiveServerId
import org.openhab.habdroid.util.registerExportedReceiver
import org.openhab.habdroid.util.resolveThemedColor
import org.openhab.habdroid.util.updateDefaultSitemap

class MainActivity : AbstractBaseActivity() {
    private lateinit var prefs: SharedPreferences
    private val onBackPressedCallback = MainOnBackPressedCallback()
    private var serviceResolveJob: Job? = null
    internal lateinit var binding: ActivityMainBinding
    private lateinit var drawerHeaderBinding: DrawerHeaderBinding
    private lateinit var drawerMenu: Menu
    private lateinit var drawerToggle: ActionBarDrawerToggle
    private var drawerIconTintList: ColorStateList? = null
    lateinit var viewPool: RecyclerView.RecycledViewPool
        private set
    private var sitemapSelectionDialog: AlertDialog? = null
    var connection: Connection? = null
        private set
    private var connectionServerId: Int? = null

    // Content state to restore once a new connection to the same server is established
    private var contentStateToRestore: ContentController.ContentState? = null
    private var lastActiveConnectionResult: ConnectionFactory.ConnectionResult? = null
    private var lastActiveCloudConnectionResult: ConnectionFactory.CloudConnectionResult? = null
    private var lastPrimaryCloudConnectionResult: ConnectionFactory.CloudConnectionResult? = null

    private var pendingAction: PendingAction? = null
    private lateinit var controller: ContentController
    var serverProperties: ServerProperties? = null
        private set
    private var propsRequestJob: Job? = null
    private var retryJob: Job? = null
    private var notificationPollingJob: Job? = null
    private var isStarted: Boolean = false
    private var shortcutManager: ShortcutManager? = null
    private val systemEventReceiver = SystemEventBroadcastReceiver()
    private var inServerSelectionMode = false
    private var mainUiMenu: MainUiMenu? = null
    private val mainUiMenuGroupIds = mutableListOf<Int>()
    private val mainUiMenuItemIds = mutableListOf<Int>()
    private val mainUiMenuEntries = mutableMapOf<Int, MenuEntry>()
    private val mainUiMenuToggles = mutableMapOf<Int, String>()
    private val expandedMainUiMenuEntries = mutableSetOf<String>()
    private var wifiSsidDuringLastOnStart: String? = null

    private var uiCommandItemJob: Job? = null
    private var uiCommandItemNotification: Dialog? = null

    private val permissionRequestNoActionCallback =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}

    private val preferenceActivityCallback =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            CrashReportingHelper.d(TAG, "preferenceActivityCallback: $result")
            val data = result.data ?: return@registerForActivityResult
            if (data.getBooleanExtra(PreferencesActivity.RESULT_EXTRA_SITEMAP_CLEARED, false)) {
                updateSitemapDrawerEntries()
                executeOrStoreAction(PendingAction.ChooseSitemap())
            }
            if (data.getBooleanExtra(PreferencesActivity.RESULT_EXTRA_SITEMAP_DRAWER_CHANGED, false)) {
                updateSitemapDrawerEntries()
            }
            if (
                data.getBooleanExtra(PreferencesActivity.RESULT_EXTRA_THEME_CHANGED, false) ||
                data.getBooleanExtra(PreferencesActivity.RESULT_EXTRA_SHOW_ICONS_CHANGED, false)
            ) {
                recreate()
            }
        }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        CrashReportingHelper.d(TAG, "onNewIntent()")
        processIntent(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        CrashReportingHelper.d(TAG, "onCreate()")

        prefs = getPrefs()

        super.onCreate(savedInstanceState)

        if (isTv()) {
            // Some TV launchers, e.g. on Fire TV, use the regular launcher intent
            startActivity(Intent(this, TvMainActivity::class.java))
            finish()
            return
        }

        val controllerClassName = resources.getString(R.string.controller_class)
        try {
            val controllerClass = Class.forName(controllerClassName)
            val constructor = controllerClass.getConstructor(MainActivity::class.java)
            controller = constructor.newInstance(this) as ContentController
        } catch (e: Exception) {
            Log.wtf(TAG, "Could not instantiate activity controller class '$controllerClassName'")
            throw RuntimeException(e)
        }

        // inflate the controller dependent content view
        controller.inflateViews(binding.contentStub)

        supportActionBar?.setHomeButtonEnabled(true)

        setProgressIndicatorVisible(false)

        setupDrawer()

        viewPool = RecyclerView.RecycledViewPool()

        onBackPressedDispatcher.addCallback(this, onBackPressedCallback)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N_MR1) {
            shortcutManager = getSystemService(ShortcutManager::class.java)
        }

        // Check if we have openHAB page url in saved instance state?
        if (savedInstanceState != null) {
            serverProperties = savedInstanceState.parcelable(STATE_KEY_SERVER_PROPERTIES)
            val lastConnectionHash = savedInstanceState.getInt(STATE_KEY_CONNECTION_HASH)
            if (lastConnectionHash != -1) {
                val c = getConnectionFactory().currentActive?.conn?.connection
                if (c != null && c.hashCode() == lastConnectionHash) {
                    connection = c
                    connectionServerId = prefs.getActiveServerId()
                }
            }

            // The interaction between PageConnectionHolderFragment and the WidgetListFragments requires a connection
            // to be present for fragment restoration to be useful, so restore the fragment state if that's the case
            // (most likely case: activity recreation due to configuration change) and skip restoring state if not
            // (e.g. if app + activity restoring from instance state after having been terminated in background)
            if (connection != null) {
                controller.onRestoreInstanceState(savedInstanceState)
                val lastControllerClass = savedInstanceState.getString(STATE_KEY_CONTROLLER_NAME)
                if (controller.javaClass.canonicalName != lastControllerClass) {
                    // Our controller type changed, so we need to make the new controller aware of the
                    // page hierarchy. If the controller didn't change, the hierarchy will be restored
                    // via the fragment state restoration.
                    controller.recreateFragmentState()
                }
                if (savedInstanceState.getBoolean(STATE_KEY_SITEMAP_SELECTION_SHOWN)) {
                    showSitemapSelectionDialog()
                }
            } else {
                controller.updateConnection(null, null, 0)
            }

            updateSitemapDrawerEntries()
        } else {
            controller.updateConnection(null, null, 0)
        }

        processIntent(intent)

        if (prefs.getBoolean(PrefKeys.FIRST_START, true) ||
            prefs.getBoolean(PrefKeys.RECENTLY_RESTORED, false)
        ) {
            NotificationUpdateObserver.createNotificationChannels(this)
            Log.d(TAG, "Start intro")
            val intent = Intent(this, IntroActivity::class.java)
            startActivity(intent)
        }
        UpdateBroadcastReceiver.updateComparableVersion(prefs.edit())

        val isSpeechRecognizerAvailable = SpeechRecognizer.isRecognitionAvailable(this)
        launch {
            showPushNotificationWarningIfNeeded()
            manageVoiceRecognitionShortcut(isSpeechRecognizerAvailable)
            setVoiceWidgetComponentEnabledSetting(VoiceWidget::class.java, isSpeechRecognizerAvailable)
            setVoiceWidgetComponentEnabledSetting(VoiceWidgetWithIcon::class.java, isSpeechRecognizerAvailable)
        }

        ViewCompat.setOnApplyWindowInsetsListener(binding.leftDrawer) { v, insets ->
            val insetsType =
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout()
            val i = insets.getInsets(insetsType)

            binding.leftDrawer.getHeaderView(0)?.updatePadding(top = i.top)
            v.updatePadding(bottom = i.bottom)
            if (v.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                v.updatePadding(right = i.right)
            } else {
                v.updatePadding(left = i.left)
            }
            WindowInsetsCompat.CONSUMED
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                getConnectionFactory().activeFlow.collectLatest { info ->
                    if (info.conn != lastActiveConnectionResult) {
                        lastActiveConnectionResult = info.conn
                        info.conn?.let { onActiveConnectionChanged(it, info.hasLocal) }
                    }
                    if (info.cloud != lastActiveCloudConnectionResult) {
                        lastActiveCloudConnectionResult = info.cloud
                        updateDrawerItemVisibility()
                        handlePendingAction()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                getConnectionFactory().primaryFlow.collectLatest { info ->
                    if (info.cloud != lastPrimaryCloudConnectionResult) {
                        lastPrimaryCloudConnectionResult = info.cloud
                        handlePendingAction()
                        showPushNotificationWarningIfNeeded()
                    }
                }
            }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                NotificationHelper.newNotifications.collect { showNewCloudNotification(it) }
            }
        }
    }

    override fun inflateBinding(): CommonBinding {
        binding = ActivityMainBinding.inflate(layoutInflater)
        return CommonBinding(binding.root, binding.appBar, binding.coordinator, binding.activityContent)
    }

    override fun onPostCreate(savedInstanceState: Bundle?) {
        CrashReportingHelper.d(TAG, "onPostCreate()")
        super.onPostCreate(savedInstanceState)
        // Sync the toggle state after onRestoreInstanceState has occurred.
        drawerToggle.syncState()
    }

    override fun onStart() {
        CrashReportingHelper.d(TAG, "onStart()")
        super.onStart()
        isStarted = true

        window.setFlags(
            if (prefs.isScreenTimerDisabled()) WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON else 0,
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        )

        updateDrawerServerEntries()
        // Make sure the connection to be used is up-to-date. There can be scenarios where the current connection
        // is e.g. a remote one just because the local server lookup timed out for whatever reason when we were last
        // started, and the user might have done changes to fix those timeouts since that time.
        getConnectionFactory().restartNetworkCheck()

        if (connection != null && serverProperties == null) {
            controller.clearServerCommunicationFailure()
            queryServerProperties()
        }

        val currentWifiSsid = getCurrentWifiSsid(OpenHabApplication.DATA_ACCESS_TAG_SELECT_SERVER_WIFI)
        val switchToServer = determineServerIdToSwitchToBasedOnWifi(currentWifiSsid, wifiSsidDuringLastOnStart)
        wifiSsidDuringLastOnStart = currentWifiSsid
        if (pendingAction == null && switchToServer != -1) {
            switchServerBasedOnWifi(switchToServer)
        }
        handlePendingAction()
        startNotificationPolling()
    }

    private fun startNotificationPolling() {
        notificationPollingJob?.cancel()
        if (CloudMessagingHelper.needsPollingForNotifications(this)) {
            notificationPollingJob = launch {
                CloudMessagingHelper.pollForNotifications(this@MainActivity)
                delay(3.minutes)
                startNotificationPolling()
            }
        }
    }

    public override fun onStop() {
        CrashReportingHelper.d(TAG, "onStop()")
        isStarted = false
        super.onStop()
        serviceResolveJob?.cancel()
        serviceResolveJob = null
        if (sitemapSelectionDialog?.isShowing == true) {
            sitemapSelectionDialog?.dismiss()
        }
        propsRequestJob?.cancel()
        notificationPollingJob?.cancel()
    }

    override fun onResume() {
        CrashReportingHelper.d(TAG, "onResume()")
        super.onResume()

        updateBackPressedCallbackState()

        val nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        if (nfcAdapter != null) {
            val intent = Intent(this, javaClass)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
            val pi = PendingIntent.getActivity(this, 0, intent, PendingIntent_Immutable)
            nfcAdapter.enableForegroundDispatch(this, pi, null, null)
        }

        updateTitle()
        showMissingPermissionsWarningIfNeeded()

        val intentFilter = SystemEventBroadcastReceiver.getIntentFilterForForeground(this)
        if (intentFilter.countActions() != 0) {
            registerExportedReceiver(systemEventReceiver, intentFilter)
        }

        showDataSaverHintSnackbarIfNeeded()
    }

    override fun onPause() {
        CrashReportingHelper.d(TAG, "onPause()")
        super.onPause()
        retryJob?.cancel(CancellationException("onPause() was called"))

        val nfcAdapter = NfcAdapter.getDefaultAdapter(this)
        try {
            nfcAdapter?.disableForegroundDispatch(this)
        } catch (e: IllegalStateException) {
            // See #1776
        }

        try {
            unregisterReceiver(systemEventReceiver)
        } catch (e: IllegalArgumentException) {
            // Receiver isn't registered
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        CrashReportingHelper.d(TAG, "onCreateOptionsMenu()")
        val inflater = menuInflater
        inflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu): Boolean {
        CrashReportingHelper.d(TAG, "onPrepareOptionsMenu()")
        menu.findItem(R.id.mainmenu_voice_recognition).isVisible =
            connection != null &&
            SpeechRecognizer.isRecognitionAvailable(this)
        val debugItems = listOf(
            R.id.mainmenu_debug_crash,
            R.id.mainmenu_debug_clear_mtm,
            R.id.mainmenu_poll_notifications
        )
        debugItems.forEach {
            menu.findItem(it).isVisible = BuildConfig.DEBUG
        }
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        CrashReportingHelper.d(TAG, "onOptionsItemSelected()")
        // Handle back navigation arrow
        if (item.itemId == android.R.id.home && controller.showsUpButton()) {
            controller.goBack()
            return true
        }

        // Handle hamburger menu
        if (drawerToggle.onOptionsItemSelected(item)) {
            return true
        }

        // Handle menu items
        return when (item.itemId) {
            R.id.mainmenu_voice_recognition -> {
                launchVoiceRecognition()
                true
            }

            R.id.mainmenu_debug_crash -> {
                throw Exception("Crash menu item pressed")
            }

            R.id.mainmenu_debug_clear_mtm -> {
                Log.d(TAG, "Clear MTM keystore")
                val mtm = MemorizingTrustManager(this)
                mtm.certificates.iterator().forEach {
                    Log.d(TAG, "Remove $it from MTM keystore")
                    mtm.deleteCertificate(it)
                }
                true
            }

            R.id.mainmenu_poll_notifications -> {
                if (CloudMessagingHelper.needsPollingForNotifications(this)) {
                    launch {
                        CloudMessagingHelper.pollForNotifications(this@MainActivity)
                    }
                }
                true
            }

            else -> super.onOptionsItemSelected(item)
        }
    }

    public override fun onSaveInstanceState(outState: Bundle) {
        CrashReportingHelper.d(TAG, "onSaveInstanceState()")
        isStarted = false
        with(outState) {
            putParcelable(STATE_KEY_SERVER_PROPERTIES, serverProperties)
            putBoolean(STATE_KEY_SITEMAP_SELECTION_SHOWN, sitemapSelectionDialog?.isShowing == true)
            putString(STATE_KEY_CONTROLLER_NAME, controller.javaClass.canonicalName)
            putInt(STATE_KEY_CONNECTION_HASH, connection?.hashCode() ?: -1)
            controller.onSaveInstanceState(this)
        }
        super.onSaveInstanceState(outState)
    }

    private inner class MainOnBackPressedCallback : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            CrashReportingHelper.d(TAG, "onBackPressed()")
            when {
                binding.drawerContainer.isDrawerOpen(binding.leftDrawer) -> binding.drawerContainer.closeDrawers()

                controller.canGoBack() -> controller.goBack()

                isFullscreenEnabled -> when {
                    lastSnackbar?.isShown == true &&
                        lastSnackbar?.view?.tag?.toString() == SNACKBAR_TAG_PRESS_AGAIN_EXIT -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }

                    else -> showPressBackAgainToExitSnackbar()
                }

                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
    }

    private fun onActiveConnectionChanged(result: ConnectionFactory.ConnectionResult, hasLocal: Boolean) {
        CrashReportingHelper.d(TAG, "onActiveConnectionChanged($result)")
        val newConnection = result.connection
        val failureReason = result.failureReason

        if (newConnection != null) {
            manageNotificationShortcut(true)
        }

        if (newConnection != null && newConnection === connection) {
            updateDrawerItemVisibility()
            return
        }

        retryJob?.cancel(CancellationException("onAvailableConnectionChanged() was called"))

        val prevServerId = connectionServerId
        // Only take the content state if the previous connection loaded the server properties. Otherwise the
        // content was already reset by a previous connection change and would replace the state to restore.
        if (prevServerId != null && connection !is DemoConnection && serverProperties != null) {
            controller.getContentState(prevServerId)?.let { state -> contentStateToRestore = state }
        }

        connection = newConnection
        connectionServerId = if (newConnection != null) prefs.getActiveServerId() else null
        hideSnackbar(SNACKBAR_TAG_CONNECTION_ESTABLISHED)
        hideSnackbar(SNACKBAR_TAG_SSE_ERROR)
        hideSnackbar(SNACKBAR_TAG_DEMO_MODE_ACTIVE)
        serverProperties = null
        handlePendingAction()

        val wifiManager = getWifiManager(OpenHabApplication.DATA_ACCESS_TAG_SUGGEST_TURN_ON_WIFI)
        when {
            newConnection != null -> {
                handleConnectionChange()
                controller.updateConnection(newConnection, null, 0)
            }

            failureReason is WrongWifiException -> {
                val activeConfig = ServerConfiguration.load(prefs, getSecretPrefs(), prefs.getActiveServerId())
                val ssids = activeConfig?.wifiSsids?.joinToString(", ")
                controller.indicateWrongWifi(getString(R.string.error_wifi_restricted, activeConfig?.name, ssids))
            }

            failureReason is NoUrlInformationException -> {
                // Attempt resolving only if we're connected locally and
                // no local connection is configured yet
                if (failureReason.wouldHaveUsedLocalConnection() && !hasLocal) {
                    if (serviceResolveJob == null) {
                        val resolver = AsyncServiceResolver(
                            this,
                            AsyncServiceResolver.OPENHAB_SERVICE_TYPE,
                            this
                        )
                        serviceResolveJob = launch {
                            handleServiceResolveResult(resolver.resolve())
                            serviceResolveJob = null
                        }
                        controller.updateConnection(
                            null,
                            getString(R.string.resolving_openhab),
                            R.drawable.ic_home_search_outline_grey_340dp
                        )
                    }
                } else {
                    val officialServer = !failureReason.wouldHaveUsedLocalConnection() &&
                        prefs.getRemoteUrl().matches("^(home.)?myopenhab.org$".toRegex())
                    controller.indicateMissingConfiguration(false, officialServer)
                }
            }

            failureReason is NetworkNotAvailableException && !wifiManager.isWifiEnabled -> {
                controller.indicateNoNetwork(getString(R.string.error_wifi_not_available), true)
            }

            failureReason is ConnectionNotInitializedException -> {
                controller.updateConnection(null, null, 0)
            }

            else -> {
                controller.indicateNoNetwork(getString(R.string.error_network_not_available), false)
                scheduleRetry {
                    getConnectionFactory().restartNetworkCheck()
                    recreate()
                }
            }
        }

        viewPool.clear()
        updateSitemapDrawerEntries()
        updateDrawerItemVisibility()
        updateDrawerServerEntries()
        invalidateOptionsMenu()
        updateTitle()
    }

    fun scheduleRetry(runAfterDelay: () -> Unit) {
        retryJob?.cancel(CancellationException("scheduleRetry() was called"))
        retryJob = launch {
            delay(30.seconds)
            if (!isStarted) {
                Log.e(TAG, "Would have runAfterDelay(), but not started anymore")
                return@launch
            }
            Log.d(TAG, "runAfterDelay()")
            runAfterDelay()
        }
    }

    /**
     * Determines whether to switch the server based on the wifi ssid. Returns -1 if no switch is required,
     * the server id otherwise.
     */
    private fun determineServerIdToSwitchToBasedOnWifi(ssid: String?, prevSsid: String?): Int {
        val allServers = prefs
            .getConfiguredServerIds()
            .map { id -> ServerConfiguration.load(prefs, getSecretPrefs(), id) }

        val anyServerHasSetWifi = allServers
            .any { config -> config?.wifiSsids?.isNotEmpty() == true }

        val locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val requiredPermissions = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                val anyServerIsRestrictedToWifi = allServers.any { config -> config?.restrictToWifiSsids == true }
                if (anyServerIsRestrictedToWifi) {
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O -> arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION)

            else -> null
        }

        when {
            !anyServerHasSetWifi -> {
                Log.d(TAG, "Cannot auto select server: No server with configured wifi")
                return -1
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
                !LocationManagerCompat.isLocationEnabled(locationManager) -> {
                Log.d(TAG, "Cannot auto select server: Location off")
                showSnackbar(
                    SNACKBAR_TAG_SWITCHED_SERVER,
                    R.string.settings_multi_server_wifi_ssid_location_off
                )
                return -1
            }

            requiredPermissions != null && !hasPermissions(requiredPermissions) -> {
                Log.d(TAG, "Cannot auto select server: Missing permission ${requiredPermissions.contentToString()}")
                showSnackbar(
                    SNACKBAR_TAG_SWITCHED_SERVER,
                    R.string.settings_multi_server_wifi_ssid_missing_permissions,
                    actionResId = R.string.settings_background_tasks_permission_allow
                ) {
                    requestPermissionsIfRequired(requiredPermissions, permissionRequestNoActionCallback)
                }
                return -1
            }

            ssid == prevSsid -> {
                Log.d(TAG, "Cannot auto select server: SSID didn't change since the last check")
                return -1
            }

            ssid.isNullOrEmpty() -> {
                Log.d(TAG, "Cannot auto select server: SSID empty, probably not connected to wifi")
                return -1
            }
        }

        val serverForCurrentWifi = prefs
            .getConfiguredServerIds()
            .map { id -> ServerConfiguration.load(prefs, getSecretPrefs(), id) }
            .firstOrNull { config -> config?.wifiSsids?.contains(ssid) == true }
            ?: return -1

        val currentActive = prefs.getActiveServerId()
        if (serverForCurrentWifi.id == currentActive) {
            Log.d(TAG, "Server for current wifi already active")
            return -1
        }
        return serverForCurrentWifi.id
    }

    private fun switchServerBasedOnWifi(serverId: Int) {
        val prevActiveServer = prefs.getActiveServerId()
        val serverForCurrentWifi = ServerConfiguration.load(prefs, getSecretPrefs(), serverId) ?: return

        prefs.edit {
            putActiveServerId(serverForCurrentWifi.id)
        }
        val startPageAction = startPageAction(serverForCurrentWifi.id)
        if (startPageAction != null) {
            pendingAction = startPageAction
        }
        showSnackbar(
            SNACKBAR_TAG_SWITCHED_SERVER,
            getString(R.string.settings_multi_server_wifi_ssid_switched, serverForCurrentWifi.name),
            Snackbar.LENGTH_LONG,
            R.string.undo
        ) {
            if (pendingAction == null || pendingAction === startPageAction) {
                pendingAction = startPageAction(prevActiveServer)
            }
            prefs.edit {
                putActiveServerId(prevActiveServer)
            }
        }
    }

    private fun handleConnectionChange() {
        if (connection is DemoConnection) {
            showSnackbar(
                SNACKBAR_TAG_DEMO_MODE_ACTIVE,
                R.string.info_demo_mode_short,
                actionResId = R.string.turn_off
            ) {
                prefs.edit {
                    putBoolean(PrefKeys.DEMO_MODE, false)
                }
            }
        } else {
            val activeInfo = getConnectionFactory().currentActive
            val hasLocalAndRemote = activeInfo?.hasLocal == true && activeInfo.hasRemote
            val type = connection?.connectionType
            if (hasLocalAndRemote && type == Connection.TYPE_LOCAL) {
                showSnackbar(
                    SNACKBAR_TAG_CONNECTION_ESTABLISHED,
                    R.string.info_conn_url,
                    Snackbar.LENGTH_SHORT
                )
            } else if (hasLocalAndRemote && type == Connection.TYPE_REMOTE) {
                showSnackbar(
                    SNACKBAR_TAG_CONNECTION_ESTABLISHED,
                    R.string.info_conn_rem_url,
                    Snackbar.LENGTH_SHORT
                )
            }
        }
        queryServerProperties()
    }

    fun enableWifiAndIndicateStartup() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panelIntent = Intent(Settings.Panel.ACTION_WIFI)
            startActivity(panelIntent)
        } else {
            val wifiManager = getWifiManager(OpenHabApplication.DATA_ACCESS_TAG_SUGGEST_TURN_ON_WIFI)
            @Suppress("DEPRECATION")
            wifiManager.isWifiEnabled = true
            controller.updateConnection(
                null,
                getString(R.string.waiting_for_wifi),
                R.drawable.ic_wifi_strength_outline_grey_24dp
            )
        }
    }

    fun retryServerPropertyQuery() {
        controller.clearServerCommunicationFailure()
        queryServerProperties()
    }

    override fun doesLockModeRequirePrompt(mode: ScreenLockMode): Boolean = mode == ScreenLockMode.Enabled

    private fun queryServerProperties() {
        propsRequestJob?.cancel()
        retryJob?.cancel(CancellationException("queryServerProperties() was called"))
        propsRequestJob = launch {
            val conn = connection!!
            val result = withContext(Dispatchers.IO) {
                ServerProperties.fetch(conn)
            }
            when (result) {
                is ServerProperties.Companion.PropsSuccess -> {
                    serverProperties = result.props
                    updateDrawerServerEntries()
                    val fallbackUi = listOf(WebViewUi.MAIN_UI, WebViewUi.HABPANEL)
                        .firstOrNull { ui -> result.props.hasWebViewUiInstalled(ui) }
                    val contentRestored = restoreContentState()
                    when {
                        contentRestored -> {
                            updateSitemapDrawerEntries()
                        }

                        result.props.sitemaps.isNotEmpty() -> {
                            chooseSitemap()
                            updateSitemapDrawerEntries()
                        }

                        fallbackUi != null -> {
                            Log.d(TAG, "openHAB returned empty Sitemap list, fall back to web UI")
                            if (pendingAction == null) {
                                pendingAction =
                                    PendingAction.OpenWebViewUi(fallbackUi, prefs.getActiveServerId(), null)
                            }
                        }

                        else -> {
                            Log.e(TAG, "openHAB returned empty Sitemap list")
                            controller.indicateServerCommunicationFailure(
                                getString(R.string.error_empty_sitemap_list)
                            )
                            scheduleRetry {
                                retryServerPropertyQuery()
                            }
                        }
                    }
                    if (connection !is DemoConnection) {
                        prefs.edit {
                            putInt(PrefKeys.PREV_SERVER_FLAGS, result.props.flags)
                        }
                    }
                    handlePendingAction()
                }

                is ServerProperties.Companion.PropsFailure -> {
                    handlePropertyFetchFailure(result)
                }
            }
        }
        GlobalScope.launch(Dispatchers.IO) {
            PeriodicItemUpdateWorker.doPeriodicWork(this@MainActivity)
        }
    }

    private fun chooseSitemap() {
        val sitemap = selectConfiguredSitemapFromList()
        if (sitemap != null) {
            controller.openSitemap(sitemap)
        } else {
            showSitemapSelectionDialog()
        }
    }

    /**
     * Shows the content that was shown before the connection changed, e.g. from local to remote.
     *
     * @return true if the content has been restored
     */
    private fun restoreContentState(): Boolean {
        val state = contentStateToRestore ?: return false
        contentStateToRestore = null
        val props = serverProperties
        if (state.serverId != prefs.getActiveServerId() || connection is DemoConnection || props == null) {
            return false
        }
        Log.d(TAG, "Restoring content state $state")
        return controller.restoreContentState(state, props)
    }

    private fun handleServiceResolveResult(info: ServiceInfo?) {
        if (info != null && prefs.getConfiguredServerIds().isEmpty()) {
            info.addToPrefs(this)
        } else {
            Log.d(TAG, "Failed to discover openHAB server")
            controller.indicateMissingConfiguration(resolveAttempted = true, wouldHaveUsedOfficialServer = false)
        }
    }

    private fun handleLink(rawLink: String, serverId: Int) {
        var link = rawLink
        if (!link.startsWith("/")) {
            link = "/$link"
        }
        if (link.startsWith("/basicui/app")) {
            // Add a host here to be able to parse as HttpUrl
            val httpLink = "https://openhab.org$link".toHttpUrlOrNull() ?: return
            val sitemap = httpLink.queryParameter("sitemap")
                ?: prefs.getDefaultSitemap(connection, serverId)?.name ?: return
            val subpage = httpLink.queryParameter("w").orDefaultIfEmpty(sitemap)
            executeOrStoreAction(PendingAction.OpenSitemapUrl("/$sitemap/$subpage", serverId))
        } else {
            executeOrStoreAction(PendingAction.OpenWebViewUi(WebViewUi.MAIN_UI, serverId, link))
        }
    }

    private fun processIntent(intent: Intent) {
        Log.d(TAG, "Got intent: $intent")

        if (intent.action == Intent.ACTION_MAIN) {
            intent.action = prefs.getStringOrNull(PrefKeys.START_PAGE)
        }

        if (!intent.getStringExtra(EXTRA_LINK).isNullOrEmpty()) {
            val link = intent.getStringExtra(EXTRA_LINK) ?: return
            val serverId = intent.getIntExtra(EXTRA_SERVER_ID, prefs.getPrimaryServerId())
            handleLink(link, serverId)
        }

        if (!intent.getStringExtra(EXTRA_UI_COMMAND).isNullOrEmpty()) {
            val command = intent.getStringExtra(EXTRA_UI_COMMAND) ?: return
            handleUiCommand(command, prefs.getPrimaryServerId())
            val notificationId = IntentCompat.getParcelableExtra(
                intent,
                EXTRA_CLOUD_NOTIFICATION_ID,
                CloudNotificationId::class.java
            )
            if (notificationId != null) {
                // The invoking intent came from a notification click, so cancel the notification
                NotificationHelper(this).cancelNotificationById(notificationId)
            }
        }

        when (intent.action) {
            NfcAdapter.ACTION_NDEF_DISCOVERED, Intent.ACTION_VIEW -> {
                val tag = intent.data?.toTagData()
                getBackgroundTasksManager().enqueueNfcUpdateIfNeeded(tag)

                val sitemapUrl = tag?.sitemap
                if (!sitemapUrl.isNullOrEmpty()) {
                    executeOrStoreAction(PendingAction.OpenSitemapUrl(sitemapUrl, 0))
                }
            }

            ACTION_NOTIFICATION_SELECTED -> {
                CloudMessagingHelper.onNotificationSelected(this, intent)
                val notificationId = intent.getStringExtra(EXTRA_PERSISTED_NOTIFICATION_ID).orEmpty()
                executeActionIfPossible(PendingAction.OpenNotification(notificationId, true))
            }

            ACTION_HABPANEL_SELECTED, ACTION_MAIN_UI_SELECTED, ACTION_FRONTAIL_SELECTED -> {
                val serverId = intent.getIntExtra(EXTRA_SERVER_ID, prefs.getActiveServerId())
                val ui = webViewUiForAction(intent.action) ?: WebViewUi.MAIN_UI
                val subpage = intent.getStringExtra(EXTRA_SUBPAGE)
                executeOrStoreAction(PendingAction.OpenWebViewUi(ui, serverId, subpage))
            }

            ACTION_VOICE_RECOGNITION_SELECTED -> executeOrStoreAction(PendingAction.LaunchVoiceRecognition())

            ACTION_SITEMAP_SELECTED -> {
                val sitemapUrl = intent.getStringExtra(EXTRA_SITEMAP_URL) ?: return
                val serverId = intent.getIntExtra(EXTRA_SERVER_ID, prefs.getActiveServerId())
                executeOrStoreAction(PendingAction.OpenSitemapUrl(sitemapUrl, serverId))
            }
        }
    }

    fun triggerPageUpdate(pageUrl: String, forceReload: Boolean) {
        controller.triggerPageUpdate(pageUrl, forceReload)
    }

    private fun setupDrawer() {
        layoutForSnackbar = binding.drawerContainer
        drawerToggle = ActionBarDrawerToggle(
            this,
            binding.drawerContainer,
            R.string.drawer_open,
            R.string.drawer_close
        )
        binding.drawerContainer.apply {
            addDrawerListener(drawerToggle)
            addDrawerListener(
                object : DrawerLayout.SimpleDrawerListener() {
                    override fun onDrawerOpened(drawerView: View) {
                        updateBackPressedCallbackState()
                        val loadedProperties = serverProperties ?: return
                        val connection = connection ?: return
                        if (propsRequestJob?.isActive == true) {
                            return
                        }
                        propsRequestJob = launch {
                            val result = withContext(Dispatchers.IO) {
                                ServerProperties.updateSitemaps(loadedProperties, connection)
                            }
                            when (result) {
                                is ServerProperties.Companion.PropsSuccess -> {
                                    serverProperties = result.props
                                    updateSitemapDrawerEntries()
                                }

                                is ServerProperties.Companion.PropsFailure -> {
                                    handlePropertyFetchFailure(result)
                                }
                            }
                        }
                    }

                    override fun onDrawerClosed(drawerView: View) {
                        super.onDrawerClosed(drawerView)
                        updateDrawerMode(false)
                        updateBackPressedCallbackState()
                    }
                }
            )
            setDrawerShadow(R.drawable.drawer_shadow, GravityCompat.START)
            // Ensure drawer layout uses the same background as the app bar layout,
            // even if the toolbar is currently hidden
            setStatusBarBackgroundColor(resolveThemedColor(R.attr.colorSurface))
        }

        binding.leftDrawer.apply {
            inflateMenu(R.menu.left_drawer)
            drawerMenu = menu
            // We only want to tint the menu icons, but not our loaded sitemap icons. NavigationView
            // unfortunately doesn't support this directly, so we tint the icon drawables manually
            // instead of letting NavigationView do it.
            drawerIconTintList = itemIconTintList
            itemIconTintList = null
        }

        drawerMenu.forEach { item -> item.icon = applyDrawerIconTint(item.icon) }

        binding.leftDrawer.setNavigationItemSelectedListener { item ->
            if (item.groupId in mainUiMenuGroupIds) {
                return@setNavigationItemSelectedListener onMainUiMenuItemSelected(item)
            }
            binding.drawerContainer.closeDrawers()
            var handled = false
            when (item.itemId) {
                R.id.notifications -> {
                    openNotifications(null, false)
                    handled = true
                }

                R.id.nfc -> {
                    val intent = Intent(this, NfcItemPickerActivity::class.java)
                    startActivity(intent)
                    handled = true
                }

                R.id.habpanel -> {
                    openWebViewUi(WebViewUi.HABPANEL, false, null)
                    handled = true
                }

                R.id.main_ui -> {
                    openWebViewUi(WebViewUi.MAIN_UI, false, null)
                    handled = true
                }

                R.id.frontail -> {
                    openWebViewUi(WebViewUi.FRONTAIL, false, null)
                    handled = true
                }

                R.id.settings -> {
                    val settingsIntent = Intent(this@MainActivity, PreferencesActivity::class.java)
                    settingsIntent.putExtra(PreferencesActivity.START_EXTRA_SERVER_PROPERTIES, serverProperties)
                    preferenceActivityCallback.launch(settingsIntent)
                    handled = true
                }

                R.id.about -> {
                    val aboutIntent = Intent(this, AboutActivity::class.java)
                    startActivity(aboutIntent)
                    handled = true
                }

                R.id.default_sitemap -> {
                    val sitemap = serverProperties?.sitemaps?.firstOrNull { s ->
                        s.name == prefs.getDefaultSitemap(connection)?.name
                    }
                    if (sitemap != null) {
                        controller.openSitemap(sitemap)
                        handled = true
                    } else if (prefs.getDefaultSitemap(connection) != null) {
                        executeOrStoreAction(PendingAction.ChooseSitemap())
                        handled = true
                    }
                }
            }
            if (item.groupId == R.id.sitemaps) {
                val sitemap = serverProperties?.sitemaps?.firstOrNull { s -> s.name.hashCode() == item.itemId }
                if (sitemap != null) {
                    controller.openSitemap(sitemap)
                    handled = true
                }
            }
            if (item.groupId == R.id.servers) {
                if (item.itemId != prefs.getActiveServerId()) {
                    // Executed once the properties of the new server are loaded
                    pendingAction = startPageAction(item.itemId)
                }
                prefs.edit {
                    putActiveServerId(item.itemId)
                }
                updateServerNameInDrawer()
                // Menu views aren't updated in a click handler, so defer the menu update
                launch {
                    updateDrawerMode(false)
                }
                handled = true
            }
            handled
        }

        val headerView = binding.leftDrawer.getHeaderView(0)
        drawerHeaderBinding = DrawerHeaderBinding.bind(headerView)
        drawerHeaderBinding.serverSelector.setOnClickListener { updateDrawerMode(!inServerSelectionMode) }
    }

    private fun updateDrawerServerEntries() {
        // Remove existing items from server group
        drawerMenu.getGroupItems(R.id.servers)
            .forEach { item -> drawerMenu.removeItem(item.itemId) }

        // Add new items
        if (connection is DemoConnection) {
            drawerHeaderBinding.drawerModeSwitcher.isGone = true
        } else {
            val configs = prefs.getConfiguredServerIds()
                .mapNotNull { id -> ServerConfiguration.load(prefs, getSecretPrefs(), id) }
            configs.forEachIndexed { index, config ->
                drawerMenu.add(R.id.servers, config.id, APP_DRAWER_ITEM_ORDER + index, config.name)
            }
            drawerHeaderBinding.drawerModeSwitcher.isGone = configs.size <= 1
        }
        drawerHeaderBinding.serverNameLabel.isGone = drawerHeaderBinding.drawerModeSwitcher.isGone
        drawerHeaderBinding.serverSelector.isClickable = drawerHeaderBinding.drawerModeSwitcher.isVisible
        if (!drawerHeaderBinding.serverSelector.isClickable) {
            inServerSelectionMode = false
        }

        updateServerNameInDrawer()
        updateDrawerItemVisibility()
    }

    private fun updateSitemapDrawerEntries() {
        val defaultSitemapItem = drawerMenu.findItem(R.id.default_sitemap)
        val sitemaps = serverProperties?.sitemaps
            ?.sortedWithDefaultName(prefs.getDefaultSitemap(connection)?.name.orEmpty())

        drawerMenu.getGroupItems(R.id.sitemaps)
            .filter { item -> item !== defaultSitemapItem }
            .forEach { item -> drawerMenu.removeItem(item.itemId) }

        if (sitemaps?.isNotEmpty() != true) {
            return
        }

        if (prefs.areSitemapsShownInDrawer()) {
            sitemaps.forEachIndexed { index, sitemap ->
                val item = drawerMenu.add(
                    R.id.sitemaps,
                    sitemap.name.hashCode(),
                    APP_DRAWER_ITEM_ORDER + index,
                    sitemap.label
                )
                loadSitemapIcon(sitemap, item)
            }
        } else {
            val sitemap = serverProperties?.sitemaps?.firstOrNull { s ->
                s.name == prefs.getDefaultSitemap(connection)?.name.orEmpty()
            }
            if (sitemap != null) {
                defaultSitemapItem.title = sitemap.label
                loadSitemapIcon(sitemap, defaultSitemapItem)
            } else {
                defaultSitemapItem.title = getString(R.string.mainmenu_openhab_selectsitemap)
                defaultSitemapItem.icon =
                    applyDrawerIconTint(ContextCompat.getDrawable(this, R.drawable.ic_openhab_appicon_24dp))
            }
        }

        updateDrawerItemVisibility()
    }

    private fun updateServerNameInDrawer() {
        if (connection is DemoConnection) {
            drawerHeaderBinding.serverName.text = getString(R.string.settings_openhab_demomode)
        } else {
            val activeConfig = ServerConfiguration.load(prefs, getSecretPrefs(), prefs.getActiveServerId())
            drawerHeaderBinding.serverName.text = activeConfig?.name
        }
    }

    private fun updateDrawerItemVisibility() {
        val serverItems = drawerMenu.getGroupItems(R.id.servers)
        drawerMenu.setGroupVisible(R.id.servers, serverItems.size > 1 && inServerSelectionMode)
        mainUiMenuGroupIds.forEach { groupId -> drawerMenu.setGroupVisible(groupId, !inServerSelectionMode) }

        if (serverProperties?.sitemaps?.isNotEmpty() == true && !inServerSelectionMode) {
            drawerMenu.setGroupVisible(R.id.sitemaps, true)

            val defaultSitemapItem = drawerMenu.findItem(R.id.default_sitemap)
            defaultSitemapItem.isVisible = !prefs.areSitemapsShownInDrawer()
        } else {
            drawerMenu.setGroupVisible(R.id.sitemaps, false)
        }

        if (inServerSelectionMode) {
            drawerMenu.setGroupVisible(R.id.options, false)
        } else {
            drawerMenu.setGroupVisible(R.id.options, true)

            val notificationsItem = drawerMenu.findItem(R.id.notifications)
            notificationsItem.isVisible = getConnectionFactory().currentActive?.cloud?.connection != null

            val habPanelItem = drawerMenu.findItem(R.id.habpanel)
            habPanelItem.isVisible = serverProperties?.hasWebViewUiInstalled(WebViewUi.HABPANEL) == true &&
                prefs.getBoolean(PrefKeys.DRAWER_ENTRY_HABPANEL, true)
            manageHabPanelShortcut(serverProperties?.hasWebViewUiInstalled(WebViewUi.HABPANEL) == true)

            val mainUiItem = drawerMenu.findItem(R.id.main_ui)
            mainUiItem.isVisible = serverProperties?.hasWebViewUiInstalled(WebViewUi.MAIN_UI) == true &&
                prefs.getBoolean(PrefKeys.DRAWER_ENTRY_MAIN_UI, true)

            val frontailItem = drawerMenu.findItem(R.id.frontail)
            frontailItem.isVisible = serverProperties != null &&
                connection?.connectionType == Connection.TYPE_LOCAL &&
                prefs.getBoolean(PrefKeys.DRAWER_ENTRY_FRONTAIL, false)

            val nfcItem = drawerMenu.findItem(R.id.nfc)
            nfcItem.isVisible = serverProperties != null &&
                (NfcAdapter.getDefaultAdapter(this) != null || Util.isEmulator()) &&
                prefs.getPrimaryServerId() == prefs.getActiveServerId() &&
                prefs.getBoolean(PrefKeys.DRAWER_ENTRY_NFC, true)
        }
    }

    private fun updateDrawerMode(inServerMode: Boolean) {
        if (inServerMode == inServerSelectionMode) {
            return
        }
        inServerSelectionMode = inServerMode
        drawerHeaderBinding.drawerModeSwitcher.setImageResource(
            if (inServerSelectionMode) R.drawable.ic_menu_up_24dp else R.drawable.ic_menu_down_24dp
        )
        updateDrawerItemVisibility()
    }

    /**
     * Shows the entries of Main UI's sidebar at the top of the drawer, or removes them if [menu] is null.
     */
    fun setMainUiMenu(menu: MainUiMenu?) {
        mainUiMenu = menu
        updateMainUiMenu()
    }

    private fun updateMainUiMenu() {
        mainUiMenuGroupIds.forEach { groupId -> drawerMenu.removeGroup(groupId) }
        mainUiMenuEntries.clear()
        mainUiMenuToggles.clear()
        val menu = mainUiMenu ?: return

        val iconColor = getIconFallbackColor(IconBackground.APP_THEME)
        val iconSize = resources.getDimensionPixelSize(R.dimen.main_ui_icon_size)
        var order = 0
        var itemCount = 0
        fun nextItemId() = mainUiMenuItemIds.getOrNull(itemCount++)
            ?: View.generateViewId().also { mainUiMenuItemIds.add(it) }

        menu.sections.forEachIndexed { index, section ->
            val groupId = mainUiMenuGroupIds.getOrNull(index)
                ?: View.generateViewId().also { mainUiMenuGroupIds.add(it) }
            val target = if (section.title.isNullOrEmpty()) {
                drawerMenu
            } else {
                drawerMenu.addSubMenu(groupId, nextItemId(), order++, section.title)
            }

            fun addEntry(entry: MenuEntry) {
                val item = target.add(groupId, nextItemId(), order++, entry.label)
                mainUiMenuEntries[item.itemId] = entry
                item.isCheckable = entry.active
                item.isChecked = entry.active
                item.icon = entry.icon
                    ?.let { icon -> menu.icons.get(icon, iconColor, iconSize) { updateMainUiMenu() } }
                    ?: GradientDrawable().apply { setSize(iconSize, iconSize) }
            }

            section.items.forEach { entry ->
                addEntry(entry)
                entry.children.forEach { child -> addEntry(child) }
                if (entry.more.isNotEmpty()) {
                    val expanded = entry.id in expandedMainUiMenuEntries
                    if (expanded) {
                        entry.more.forEach { child -> addEntry(child) }
                    }
                    val toggleTitle = if (expanded) R.string.main_ui_menu_show_less else R.string.main_ui_menu_show_all
                    val toggle = target.add(groupId, nextItemId(), order++, toggleTitle)
                    mainUiMenuToggles[toggle.itemId] = entry.id
                }
            }
        }
        updateDrawerItemVisibility()
    }

    private fun onMainUiMenuItemSelected(item: MenuItem): Boolean {
        mainUiMenuToggles[item.itemId]?.let { entryId ->
            if (!expandedMainUiMenuEntries.remove(entryId)) {
                expandedMainUiMenuEntries.add(entryId)
            }
            // Menu views aren't updated in a click handler, so defer the menu update
            launch { updateMainUiMenu() }
            return true
        }
        val entry = mainUiMenuEntries[item.itemId] ?: return false
        binding.drawerContainer.closeDrawers()
        mainUiMenu?.onSelected?.invoke(entry)
        return true
    }

    private fun loadSitemapIcon(sitemap: Sitemap, item: MenuItem) {
        val defaultIcon = ContextCompat.getDrawable(this, R.drawable.ic_openhab_appicon_24dp)
        item.icon = applyDrawerIconTint(defaultIcon)
        val conn = connection
        val icon = sitemap.icon

        if (icon == null || conn == null) {
            return
        }
        launch {
            val context = this@MainActivity
            try {
                item.icon = conn.httpClient
                    .get(icon.toUrl(context, context.determineDataUsagePolicy(conn).loadIconsWithState))
                    .asBitmap(
                        defaultIcon!!.intrinsicWidth,
                        getIconFallbackColor(IconBackground.APP_THEME),
                        ImageConversionPolicy.ForceTargetSize
                    )
                    .response
                    .toDrawable(resources)
            } catch (e: HttpClient.HttpException) {
                Log.w(TAG, "Could not fetch icon for sitemap ${sitemap.name}")
            }
        }
    }

    private fun applyDrawerIconTint(icon: Drawable?): Drawable? {
        if (icon == null) {
            return null
        }
        val wrapped = DrawableCompat.wrap(icon.mutate())
        DrawableCompat.setTintList(wrapped, drawerIconTintList)
        return wrapped
    }

    private fun executeOrStoreAction(action: PendingAction) {
        if (!executeActionIfPossible(action)) {
            pendingAction = action
        }
    }

    private fun handlePendingAction() {
        val action = pendingAction
        if (action != null && executeActionIfPossible(action)) {
            pendingAction = null
        }
        setupUiCommandItem()
    }

    private fun executeActionIfPossible(action: PendingAction): Boolean = when {
        action is PendingAction.ChooseSitemap && isStarted -> {
            chooseSitemap()
            true
        }

        action is PendingAction.OpenSitemapUrl && isStarted && serverProperties != null -> {
            executeActionForServer(action.serverId) { buildUrlAndOpenSitemap(action.url) }
        }

        action is PendingAction.OpenWebViewUi &&
            isStarted &&
            serverProperties?.hasWebViewUiInstalled(action.ui) == true -> {
            executeActionForServer(action.serverId) {
                openWebViewUi(action.ui, true, action.subpage, action.bridgeCommand)
            }
        }

        action is PendingAction.OpenWebViewUi &&
            action.serverId == prefs.getActiveServerId() &&
            serverProperties?.hasWebViewUiInstalled(action.ui) == false -> {
            // Drop the action, otherwise it would switch back to this server once another server has this UI
            true
        }

        action is PendingAction.LaunchVoiceRecognition && serverProperties != null -> {
            launchVoiceRecognition()
            true
        }

        action is PendingAction.OpenNotification && isStarted -> {
            val conn = if (action.primary) {
                getConnectionFactory().currentPrimary?.cloud
            } else {
                getConnectionFactory().currentActive?.cloud
            }
            if (conn?.connection != null) {
                openNotifications(action.notificationId, action.primary)
                true
            } else {
                false
            }
        }

        else -> false
    }

    private fun startPageAction(serverId: Int) = webViewUiForAction(prefs.getStringOrNull(PrefKeys.START_PAGE))
        ?.let { ui -> PendingAction.OpenWebViewUi(ui, serverId, null) }

    private fun webViewUiForAction(action: String?) = when (action) {
        ACTION_HABPANEL_SELECTED -> WebViewUi.HABPANEL
        ACTION_MAIN_UI_SELECTED -> WebViewUi.MAIN_UI
        ACTION_FRONTAIL_SELECTED -> WebViewUi.FRONTAIL
        else -> null
    }

    private fun executeActionForServer(serverId: Int, action: () -> Unit): Boolean = when {
        serverId !in prefs.getConfiguredServerIds() -> {
            showSnackbar(
                SNACKBAR_TAG_SERVER_MISSING,
                R.string.home_shortcut_server_has_been_deleted
            )
            true
        }

        serverId != prefs.getActiveServerId() -> {
            prefs.edit {
                putActiveServerId(serverId)
            }
            updateDrawerServerEntries()
            false
        }

        // Wait for the connection to the server, e.g. after a Wi-Fi based server switch
        serverId != connectionServerId -> false

        else -> {
            action()
            true
        }
    }

    private fun selectConfiguredSitemapFromList(): Sitemap? {
        val configuredSitemap = prefs.getDefaultSitemap(connection)?.name.orEmpty()
        val sitemaps = serverProperties?.sitemaps
        val result = when {
            sitemaps == null -> null

            // We only have one sitemap, use it
            sitemaps.size == 1 -> sitemaps[0]

            // Select configured sitemap if still present, nothing otherwise
            configuredSitemap.isNotEmpty() -> sitemaps.firstOrNull { sitemap -> sitemap.name == configuredSitemap }

            // Nothing configured -> can't auto-select anything
            else -> null
        }

        Log.d(TAG, "Configured sitemap is '$configuredSitemap', selected $result")
        if (result == null && configuredSitemap.isNotEmpty()) {
            // clear old configuration
            prefs.updateDefaultSitemap(connection, null)
        } else if (result != null && (configuredSitemap.isEmpty() || configuredSitemap != result.name)) {
            // update result
            prefs.updateDefaultSitemap(connection, result)
            updateSitemapDrawerEntries()
        }

        return result
    }

    private fun showSitemapSelectionDialog() {
        Log.d(TAG, "Opening sitemap selection dialog")
        if (sitemapSelectionDialog?.isShowing == true) {
            sitemapSelectionDialog?.dismiss()
        }
        val sitemaps = serverProperties?.sitemaps
        if (isFinishing || sitemaps == null) {
            return
        }
        val sitemapLabels = sitemaps.map { s -> s.label }.toTypedArray()
        sitemapSelectionDialog = AlertDialog.Builder(this)
            .setTitle(R.string.mainmenu_openhab_selectsitemap)
            .setItems(sitemapLabels) { _, which ->
                val sitemap = sitemaps[which]
                Log.d(TAG, "Selected sitemap $sitemap")
                prefs.updateDefaultSitemap(connection, sitemap)
                controller.openSitemap(sitemap)
                updateSitemapDrawerEntries()
            }
            .show()
    }

    private fun showNewCloudNotification(notification: CloudMessage.CloudNotification) {
        if (controller.reloadNotificationsIfShown()) {
            return
        }
        val text = listOf(notification.title, notification.message)
            .filter { it.isNotEmpty() }
            .joinToString(": ")
        showSnackbar(
            SNACKBAR_TAG_NEW_NOTIFICATION,
            text,
            Snackbar.LENGTH_LONG,
            R.string.notification_show
        ) {
            openNotifications(notification.id.persistedId, true)
        }
    }

    private fun openNotifications(highlightedId: String?, primaryServer: Boolean) {
        controller.openNotifications(highlightedId, primaryServer)
        drawerToggle.isDrawerIndicatorEnabled = false
    }

    private fun openWebViewUi(ui: WebViewUi, isStackRoot: Boolean, subpage: String?, bridgeCommand: String? = null) {
        hideSnackbar(SNACKBAR_TAG_SSE_ERROR)
        controller.showWebViewUi(ui, isStackRoot, subpage, bridgeCommand)
        drawerToggle.isDrawerIndicatorEnabled = isStackRoot
    }

    private fun buildUrlAndOpenSitemap(partUrl: String) {
        controller.openPage("rest/sitemaps$partUrl")
    }

    fun onWidgetSelected(linkedPage: LinkedPage, source: WidgetListFragment) {
        Log.d(TAG, "Got widget link = ${linkedPage.link}")
        controller.openPage(linkedPage, source)
    }

    fun updateTitle() {
        val title = controller.currentTitle
        val activeServerName = ServerConfiguration.load(prefs, getSecretPrefs(), prefs.getActiveServerId())?.name
        setTitle(title.orDefaultIfEmpty(activeServerName.orEmpty()).orDefaultIfEmpty(getString(R.string.app_name)))
        drawerToggle.isDrawerIndicatorEnabled = !controller.showsUpButton()
        updateBackPressedCallbackState()
    }

    /**
     * Only intercept back navigation if we're going to consume it. Otherwise the system can't
     * show the predictive back animation.
     */
    fun updateBackPressedCallbackState() {
        val isExitSnackbarShown = lastSnackbar?.view?.tag == SNACKBAR_TAG_PRESS_AGAIN_EXIT &&
            lastSnackbar?.isShownOrQueued == true
        onBackPressedCallback.isEnabled = binding.drawerContainer.isDrawerOpen(binding.leftDrawer) ||
            controller.canGoBack() ||
            (isFullscreenEnabled && !isExitSnackbarShown)
    }

    private fun showPressBackAgainToExitSnackbar() {
        showSnackbar(
            SNACKBAR_TAG_PRESS_AGAIN_EXIT,
            R.string.press_back_to_exit,
            onDismissListener = { updateBackPressedCallbackState() }
        )
        updateBackPressedCallbackState()
    }

    fun setProgressIndicatorVisible(visible: Boolean) {
        if (visible) {
            binding.appBar.toolbarProgressBar.show()
        } else {
            binding.appBar.toolbarProgressBar.hide()
        }
    }

    private fun launchVoiceRecognition() {
        val speechIntent = BackgroundTasksManager.buildVoiceRecognitionIntent(this, false)
        try {
            startActivity(speechIntent)
        } catch (e: ActivityNotFoundException) {
            showSnackbar(
                SNACKBAR_TAG_NO_VOICE_RECOGNITION_INSTALLED,
                R.string.error_no_speech_to_text_app_found,
                actionResId = R.string.install
            ) {
                openInAppStore("com.google.android.googlequicksearchbox")
            }
        }
    }

    private suspend fun showPushNotificationWarningIfNeeded() {
        val status = CloudMessagingHelper.getPushNotificationStatus(this@MainActivity)
        if (status.notifyUser) {
            showSnackbar(SNACKBAR_TAG_PUSH_NOTIFICATION_FAIL, status.message)
        }
    }

    fun showRefreshHintSnackbarIfNeeded() {
        if (prefs.getBoolean(PrefKeys.SWIPE_REFRESH_EXPLAINED, false)) {
            return
        }

        showSnackbar(
            SNACKBAR_TAG_NO_MANUAL_REFRESH_REQUIRED,
            R.string.swipe_to_refresh_description,
            actionResId = R.string.got_it
        ) {
            prefs.edit {
                putBoolean(PrefKeys.SWIPE_REFRESH_EXPLAINED, true)
            }
        }
    }

    fun showDataSaverHintSnackbarIfNeeded() {
        if (prefs.getBoolean(PrefKeys.DATA_SAVER_EXPLAINED, false) ||
            determineDataUsagePolicy(connection).loadIconsWithState ||
            !prefs.getBoolean(PrefKeys.SHOW_ICONS, true)
        ) {
            return
        }

        showSnackbar(
            SNACKBAR_TAG_DATA_SAVER_ON,
            R.string.data_saver_snackbar,
            actionResId = R.string.got_it
        ) {
            prefs.edit {
                putBoolean(PrefKeys.DATA_SAVER_EXPLAINED, true)
            }
        }
    }

    fun setDrawerLocked(locked: Boolean) {
        binding.drawerContainer.isSwipeDisabled = locked
    }

    private fun handlePropertyFetchFailure(result: ServerProperties.Companion.PropsFailure) {
        Log.e(TAG, "Error: ${result.error}", result.error)
        Log.e(TAG, "HTTP status code: ${result.httpStatusCode}")
        var message = getHumanReadableErrorMessage(
            result.request.url.toString(),
            result.httpStatusCode,
            result.error,
            false
        )
        if (prefs.isDebugModeEnabled()) {
            message = SpannableStringBuilder(message).apply {
                inSpans(RelativeSizeSpan(0.8f)) {
                    append("\n\nURL: ").append(result.request.url.toString())

                    val authHeader = result.request.header("Authorization")
                    if (authHeader?.startsWith("Basic") == true) {
                        val base64Credentials = authHeader.substring("Basic".length).trim()
                        val credentials = String(
                            Base64.decode(base64Credentials, Base64.DEFAULT),
                            Charset.forName("UTF-8")
                        )
                        append("\nUsername: ")
                        append(credentials.substring(0, credentials.indexOf(":")))
                    }

                    append("\nException stack:\n")
                }

                inSpans(RelativeSizeSpan(0.6f)) {
                    var origError: Throwable?
                    var cause: Throwable? = result.error
                    do {
                        append(cause?.toString()).append('\n')
                        origError = cause
                        cause = origError?.cause
                    } while (cause != null && origError !== cause)
                }
            }
        }

        controller.indicateServerCommunicationFailure(message)
        scheduleRetry {
            retryServerPropertyQuery()
        }
    }

    private fun showMissingPermissionsWarningIfNeeded() {
        val missingPermissions = BackgroundTasksManager.KNOWN_KEYS
            .filter { entry ->
                val requiredPermissions = BackgroundTasksManager.getRequiredPermissionsForTask(entry)
                prefs.getStringOrNull(entry)?.toItemUpdatePrefValue()?.first == true &&
                    requiredPermissions != null &&
                    !hasPermissions(requiredPermissions)
            }
            .mapNotNull { entry -> BackgroundTasksManager.getRequiredPermissionsForTask(entry)?.toList() }
            .flatten()
            .toSet()
            .filter { !hasPermissions(arrayOf(it)) }
            .toMutableList()

        val length = if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
        ) {
            missingPermissions.add(Manifest.permission.POST_NOTIFICATIONS)
            Snackbar.LENGTH_LONG
        } else {
            Snackbar.LENGTH_INDEFINITE
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
            missingPermissions.contains(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        ) {
            if (missingPermissions.size > 1) {
                Log.d(TAG, "Remove background location from permissions to request")
                missingPermissions.remove(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            } else {
                showSnackbar(
                    SNACKBAR_TAG_BG_TASKS_MISSING_PERMISSION_LOCATION,
                    getString(
                        R.string.settings_background_tasks_permission_denied_background_location,
                        packageManager.backgroundPermissionOptionLabel
                    ),
                    Snackbar.LENGTH_INDEFINITE,
                    android.R.string.ok
                ) {
                    Intent(Settings.ACTION_APPLICATION_SETTINGS).apply {
                        putExtra(Settings.EXTRA_APP_PACKAGE, BuildConfig.APPLICATION_ID)
                        startActivity(this)
                    }
                }
                return
            }
        }

        if (missingPermissions.isNotEmpty()) {
            Log.d(TAG, "At least one permission for background tasks has been denied")
            showSnackbar(
                SNACKBAR_TAG_MISSING_PERMISSIONS,
                R.string.settings_permission_denied,
                length,
                R.string.settings_background_tasks_permission_allow
            ) {
                requestPermissionsIfRequired(missingPermissions.toTypedArray(), permissionRequestNoActionCallback)
            }
        }
    }

    private fun setupUiCommandItem() {
        uiCommandItemJob?.cancel()
        val setting = prefs.getStringOrNull(PrefKeys.UI_COMMAND_ITEM).toItemUpdatePrefValue()
        if (setting.first) {
            uiCommandItemJob = launch {
                listenUiCommandItem(setting.second)
            }
        }
    }

    private suspend fun listenUiCommandItem(item: String) {
        ItemClient.listenForItemChange(this, connection ?: return, item, ItemClient.EventType.Command)
            .consumeEach { (_, state) ->
                Log.d(TAG, "Got state by event: $state")
                handleUiCommand(state, prefs.getActiveServerId())
            }
    }

    private fun handleUiCommand(command: String, serverId: Int) {
        val prefix = command.substringBefore(":")
        val commandContent = command.removePrefix("$prefix:")
        when (prefix) {
            "notification" -> {
                val split = commandContent.split(":")
                val closeAfter = split.getOrNull(4)?.toIntOrNull()
                uiCommandItemNotification?.dismiss()
                val dialog = MaterialAlertDialogBuilder(this)
                    .setTitle(split.getOrNull(1).orEmpty())
                    .setPositiveButton(android.R.string.ok, null)

                val message = "${split.getOrNull(0).orEmpty()}\n" +
                    "${split.getOrNull(2).orEmpty()}\n" +
                    split.getOrNull(3).orEmpty()
                val trimmedMessage = message.trimEnd('\n')
                if (trimmedMessage.isNotEmpty()) {
                    dialog.setMessage(trimmedMessage)
                }

                uiCommandItemNotification = dialog.show()
                closeAfter?.let {
                    launch {
                        delay(closeAfter.milliseconds)
                        uiCommandItemNotification?.dismiss()
                    }
                }
            }

            "navigate" -> {
                val isSitemapLink = commandContent.removePrefix("/").startsWith("basicui/app")
                if (isSitemapLink || !runMainUiCommand(command, serverId)) {
                    handleLink(commandContent, serverId)
                }
            }

            "popup", "popover", "sheet" -> when {
                runMainUiCommand(command, serverId) -> {}

                MainUiBridge.isSupported() -> executeOrStoreAction(
                    PendingAction.OpenWebViewUi(WebViewUi.MAIN_UI, serverId, null, command)
                )

                else -> Log.d(TAG, "Command not supported without Main UI bridge: $command")
            }

            "close" -> {
                uiCommandItemNotification?.dismiss()
                runMainUiCommand(command, serverId)
            }

            "back" -> onBackPressedCallback.handleOnBackPressed()

            "reload" -> recreate()

            else -> {
                Log.d(TAG, "Command not implemented: $command")
            }
        }
    }

    /**
     * Runs [command] in Main UI if it is shown for [serverId].
     *
     * @return false if Main UI isn't shown or can't run the command.
     */
    private fun runMainUiCommand(command: String, serverId: Int): Boolean {
        if (serverId != prefs.getActiveServerId()) {
            return false
        }
        return controller.currentMainUiFragment?.runCommand(command) == true
    }

    private fun manageHabPanelShortcut(visible: Boolean) {
        manageShortcut(
            visible,
            "habpanel",
            ACTION_HABPANEL_SELECTED,
            R.string.mainmenu_openhab_habpanel,
            R.mipmap.ic_shortcut_habpanel,
            R.string.app_shortcut_disabled_habpanel
        )
    }

    private fun manageNotificationShortcut(visible: Boolean) {
        manageShortcut(
            visible,
            "notification",
            ACTION_NOTIFICATION_SELECTED,
            R.string.app_notifications,
            R.mipmap.ic_shortcut_notifications,
            R.string.app_shortcut_disabled_notifications
        )
    }

    private fun manageVoiceRecognitionShortcut(visible: Boolean) {
        manageShortcut(
            visible,
            "voice_recognition",
            ACTION_VOICE_RECOGNITION_SELECTED,
            R.string.mainmenu_openhab_voice_recognition,
            R.mipmap.ic_shortcut_voice_recognition,
            R.string.app_shortcut_disabled_voice_recognition
        )
    }

    private fun manageShortcut(
        visible: Boolean,
        id: String,
        action: String,
        @StringRes shortLabel: Int,
        @DrawableRes icon: Int,
        @StringRes disableMessage: Int
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) {
            return
        }
        val manager = shortcutManager ?: return
        // ShortcutManager#addDynamicShortcuts() and #disableShortcuts() may take several seconds,
        // so they must not run on the main thread.
        if (visible) {
            val intent = Intent(this, MainActivity::class.java)
                .setAction(action)
            val shortcut = ShortcutInfo.Builder(this, id)
                .setShortLabel(getString(shortLabel))
                .setIcon(Icon.createWithResource(this, icon))
                .setIntent(intent)
                .build()
            launch(Dispatchers.IO) {
                try {
                    manager.addDynamicShortcuts(listOf(shortcut))
                } catch (e: IllegalArgumentException) {
                    Log.e(TAG, "Failed to add shortcut $id", e)
                }
            }
        } else {
            val message = getString(disableMessage)
            launch(Dispatchers.IO) {
                manager.disableShortcuts(listOf(id), message)
            }
        }
    }

    private fun setVoiceWidgetComponentEnabledSetting(component: Class<*>, isSpeechRecognizerAvailable: Boolean) {
        val voiceWidget = ComponentName(this, component)
        val newState = if (isSpeechRecognizerAvailable) {
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        }
        packageManager.setComponentEnabledSetting(voiceWidget, newState, PackageManager.DONT_KILL_APP)
    }

    private sealed class PendingAction {
        class ChooseSitemap : PendingAction()

        class OpenSitemapUrl(val url: String, val serverId: Int) : PendingAction()

        class OpenWebViewUi(
            val ui: WebViewUi,
            val serverId: Int,
            val subpage: String?,
            val bridgeCommand: String? = null
        ) : PendingAction()

        class LaunchVoiceRecognition : PendingAction()

        class OpenNotification(val notificationId: String, val primary: Boolean) : PendingAction()
    }

    companion object {
        const val ACTION_LINK_OPENED = "org.openhab.habdroid.action.LINK_OPENED"
        const val ACTION_NOTIFICATION_SELECTED = "org.openhab.habdroid.action.NOTIFICATION_SELECTED"
        const val ACTION_HABPANEL_SELECTED = "org.openhab.habdroid.action.HABPANEL_SELECTED"
        const val ACTION_MAIN_UI_SELECTED = "org.openhab.habdroid.action.OH3_UI_SELECTED"
        const val ACTION_FRONTAIL_SELECTED = "org.openhab.habdroid.action.FRONTAIL"
        const val ACTION_VOICE_RECOGNITION_SELECTED = "org.openhab.habdroid.action.VOICE_SELECTED"
        const val ACTION_SITEMAP_SELECTED = "org.openhab.habdroid.action.SITEMAP_SELECTED"
        const val EXTRA_SITEMAP_URL = "sitemapUrl"
        const val EXTRA_SERVER_ID = "serverId"
        const val EXTRA_SUBPAGE = "subpage"
        const val EXTRA_LINK = "link"
        const val EXTRA_PERSISTED_NOTIFICATION_ID = "persistedNotificationId"
        const val EXTRA_UI_COMMAND = "uiCommand"

        // Puts entries of the app after those of Main UI's sidebar
        private const val APP_DRAWER_ITEM_ORDER = 10000
        const val EXTRA_CLOUD_NOTIFICATION_ID = "cloudNotificationId"

        const val SNACKBAR_TAG_DEMO_MODE_ACTIVE = "demoModeActive"
        const val SNACKBAR_TAG_PRESS_AGAIN_EXIT = "pressAgainToExit"
        const val SNACKBAR_TAG_CONNECTION_ESTABLISHED = "connectionEstablished"
        const val SNACKBAR_TAG_PUSH_NOTIFICATION_FAIL = "pushNotificationFail"
        const val SNACKBAR_TAG_DATA_SAVER_ON = "dataSaverOn"
        const val SNACKBAR_TAG_NO_VOICE_RECOGNITION_INSTALLED = "noVoiceRecognitionInstalled"
        const val SNACKBAR_TAG_NO_MANUAL_REFRESH_REQUIRED = "noManualRefreshRequired"
        const val SNACKBAR_TAG_MISSING_PERMISSIONS = "missingPermissions"
        const val SNACKBAR_TAG_BG_TASKS_MISSING_PERMISSION_LOCATION = "bgTasksMissingPermissionLocation"
        const val SNACKBAR_TAG_SSE_ERROR = "sseError"
        const val SNACKBAR_TAG_SHORTCUT_INFO = "shortcutInfo"
        const val SNACKBAR_TAG_SERVER_MISSING = "serverMissing"
        const val SNACKBAR_TAG_SWITCHED_SERVER = "switchedServer"
        const val SNACKBAR_TAG_NEW_NOTIFICATION = "newNotification"

        private const val STATE_KEY_SERVER_PROPERTIES = "serverProperties"
        private const val STATE_KEY_SITEMAP_SELECTION_SHOWN = "isSitemapSelectionDialogShown"
        private const val STATE_KEY_CONTROLLER_NAME = "controller"
        private const val STATE_KEY_CONNECTION_HASH = "connectionHash"

        private val TAG = MainActivity::class.java.simpleName
    }
}
