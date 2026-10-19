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

package org.openhab.habdroid.ui.activity

import android.content.Context
import android.content.Intent
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewStub
import androidx.annotation.AnimRes
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.FragmentManager.FragmentLifecycleCallbacks
import androidx.fragment.app.commit
import androidx.fragment.app.commitNow
import com.faltenreich.skeletonlayout.SkeletonLayout
import java.util.Stack
import org.openhab.habdroid.R
import org.openhab.habdroid.core.OpenHabApplication
import org.openhab.habdroid.core.connection.Connection
import org.openhab.habdroid.core.sitemap.SitemapPageRepository
import org.openhab.habdroid.databinding.FragmentStatusBinding
import org.openhab.habdroid.model.LinkedPage
import org.openhab.habdroid.model.ServerProperties
import org.openhab.habdroid.model.Sitemap
import org.openhab.habdroid.model.WebViewUi
import org.openhab.habdroid.model.Widget
import org.openhab.habdroid.model.hasWebViewUiInstalled
import org.openhab.habdroid.ui.CloudNotificationListFragment
import org.openhab.habdroid.ui.MainActivity
import org.openhab.habdroid.ui.WidgetListFragment
import org.openhab.habdroid.ui.activity.AbstractWebViewFragment.Companion.KEY_IS_STACK_ROOT
import org.openhab.habdroid.ui.activity.AbstractWebViewFragment.Companion.KEY_SUBPAGE
import org.openhab.habdroid.ui.preference.PreferencesActivity
import org.openhab.habdroid.util.CrashReportingHelper
import org.openhab.habdroid.util.HttpClient
import org.openhab.habdroid.util.PrefKeys
import org.openhab.habdroid.util.buildBaseSourceId
import org.openhab.habdroid.util.buildSitemapSourceId
import org.openhab.habdroid.util.getConnectionFactory
import org.openhab.habdroid.util.getHumanReadableErrorMessage
import org.openhab.habdroid.util.getPrefs
import org.openhab.habdroid.util.getWifiManager
import org.openhab.habdroid.util.isDebugModeEnabled
import org.openhab.habdroid.util.openInBrowser
import org.openhab.habdroid.util.parcelable
import org.openhab.habdroid.util.parcelableArrayList
import org.openhab.habdroid.util.resolveThemedColor

/**
 * Controller class for the content area of [MainActivity]
 *
 * It manages the stack of widget lists shown, and shows error UI if needed.
 * The layout of the content area is up to the respective subclasses.
 */
abstract class ContentController protected constructor(private val activity: MainActivity) :
    FragmentLifecycleCallbacks(),
    SitemapPageRepository.Callback,
    AbstractWebViewFragment.ParentCallback {
    protected val fm: FragmentManager = activity.supportFragmentManager

    private var noConnectionFragment: Fragment? = null
    protected var defaultProgressFragment: Fragment
    private val connectionFragment: PageConnectionHolderFragment
    private var temporaryPage: Fragment? = null

    // Web UI that was shown when the notification list was opened, shown again when it is closed
    private var webViewUiBelowNotifications: WebViewUiState? = null
    private var currentSitemap: Sitemap? = null
    protected var sitemapFragment: WidgetListFragment? = null
    protected val pageStack = Stack<Pair<LinkedPage, WidgetListFragment>>()
    private val pendingDataLoadUrls = HashSet<String>()
    private lateinit var contentView: View

    override val isDetailedLoggingEnabled get() = activity.getPrefs().isDebugModeEnabled()
    override val serverProperties get() = activity.serverProperties

    /**
     * Get title describing current UI state
     *
     * @return Title to show in action bar, or null if none can be determined
     */
    val currentTitle get() = when {
        noConnectionFragment != null -> null

        temporaryPage is CloudNotificationListFragment ->
            (temporaryPage as CloudNotificationListFragment).getTitle(activity)

        temporaryPage is AbstractWebViewFragment -> (temporaryPage as AbstractWebViewFragment).title

        temporaryPage != null -> null

        else -> fragmentForTitle?.title
    }

    protected abstract val fragmentForTitle: WidgetListFragment?
    protected abstract val fragmentForAppBarScroll: WidgetListFragment?

    protected val overridingFragment get() = when {
        temporaryPage != null -> temporaryPage
        noConnectionFragment != null -> noConnectionFragment
        else -> null
    }

    init {
        var connectionFragment = fm.findFragmentByTag("connections") as PageConnectionHolderFragment?
        if (connectionFragment == null) {
            connectionFragment = PageConnectionHolderFragment()
            fm.commit {
                add(connectionFragment, "connections")
            }
        }
        this.connectionFragment = connectionFragment

        defaultProgressFragment = LoadingSkeletonFragment.newInstance()
        connectionFragment.setCallback(this)

        fm.registerFragmentLifecycleCallbacks(this, true)
    }

    /**
     * Saves the controller's instance state
     * To be called from the onSaveInstanceState callback of the activity
     *
     * @param state Bundle to save state into
     */
    fun onSaveInstanceState(state: Bundle) {
        CrashReportingHelper.d(TAG, "onSaveInstanceState()")
        val pages = ArrayList<LinkedPage>()
        for ((page, fragment) in pageStack) {
            pages.add(page)
            if (fragment.isAdded) {
                fm.putFragment(state, makeStateKeyForPage(page), fragment)
            }
        }
        state.putParcelable(STATE_KEY_SITEMAP, currentSitemap)
        sitemapFragment?.let { page ->
            if (page.isAdded) {
                fm.putFragment(state, STATE_KEY_SITEMAP_FRAGMENT, page)
            }
        }
        if (defaultProgressFragment.isAdded) {
            fm.putFragment(state, STATE_KEY_PROGRESS_FRAGMENT, defaultProgressFragment)
        }
        state.putParcelableArrayList(STATE_KEY_PAGES, pages)
        temporaryPage?.let { page ->
            fm.putFragment(state, STATE_KEY_TEMPORARY_PAGE, page)
        }
        webViewUiBelowNotifications?.let { webViewUi ->
            state.putString(STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS, webViewUi.ui.fragment.name)
            state.putBoolean(STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS_IS_STACK_ROOT, webViewUi.isStackRoot)
            state.putString(STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS_SUBPAGE, webViewUi.subpage)
        }
        noConnectionFragment?.let { page ->
            if (page.isAdded) {
                fm.putFragment(state, STATE_KEY_ERROR_FRAGMENT, page)
            }
        }
    }

    /**
     * Restore instance state previously saved by onSaveInstanceState
     * To be called from the onRestoreInstanceState or onCreate callbacks of the activity
     *
     * @param state Bundle including previously saved state
     */
    open fun onRestoreInstanceState(state: Bundle) {
        CrashReportingHelper.d(TAG, "onRestoreInstanceState()")
        currentSitemap = state.parcelable(STATE_KEY_SITEMAP)
        currentSitemap?.let { sitemap ->
            sitemapFragment = fm.getFragment(state, STATE_KEY_SITEMAP_FRAGMENT) as WidgetListFragment?
                ?: makeSitemapFragment(sitemap)
        }
        val progressFragment = fm.getFragment(state, STATE_KEY_PROGRESS_FRAGMENT)
        if (progressFragment != null) {
            defaultProgressFragment = progressFragment
        }

        pageStack.clear()
        state.parcelableArrayList<LinkedPage>(STATE_KEY_PAGES)?.forEach { page ->
            val f = fm.getFragment(state, makeStateKeyForPage(page)) as WidgetListFragment?
            pageStack.add(Pair(page, f ?: makePageFragment(page)))
        }
        temporaryPage = fm.getFragment(state, STATE_KEY_TEMPORARY_PAGE)
        (temporaryPage as? AbstractWebViewFragment)?.setCallback(this)
        webViewUiBelowNotifications = WebViewUi.forFragmentName(state.getString(STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS))
            ?.let { ui ->
                WebViewUiState(
                    ui,
                    state.getBoolean(STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS_IS_STACK_ROOT),
                    state.getString(STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS_SUBPAGE)
                )
            }
        noConnectionFragment = fm.getFragment(state, STATE_KEY_ERROR_FRAGMENT)

        updateConnectionState()
    }

    /**
     * Show contents of a sitemap
     * Sets up UI to show the sitemap's contents
     *
     * @param sitemap Sitemap to show
     */
    fun openSitemap(sitemap: Sitemap) {
        CrashReportingHelper.d(TAG, "openSitemap()", remoteOnly = true)
        Log.d(TAG, "Opening sitemap $sitemap (current: $currentSitemap)")
        temporaryPage = null
        webViewUiBelowNotifications = null
        showSitemap(sitemap, emptyList())
    }

    private fun showSitemap(sitemap: Sitemap, pages: List<LinkedPage>) {
        currentSitemap = sitemap
        // First clear the old fragment stack to show the progress spinner...
        pageStack.clear()
        sitemapFragment = null
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        // ... and clear remaining page connections ...
        updateConnectionState()
        // ...then create the new sitemap fragment and trigger data loading.
        val newFragment = makeSitemapFragment(sitemap)
        sitemapFragment = newFragment
        handleNewWidgetFragment(newFragment)
        pages.forEach { page ->
            val f = makePageFragment(page)
            pageStack.push(Pair(page, f))
            handleNewWidgetFragment(f)
        }
        if (pages.isNotEmpty()) {
            activity.setProgressIndicatorVisible(true)
        }
    }

    /**
     * Get the currently shown sitemap, page stack, web UI and notification list.
     * Page links are stored relative to the server base URL, so the state can be restored
     * using a different connection to the same server (e.g. after switching from local to remote).
     *
     * @param serverId ID of the server the content belongs to
     * @return Current content state, or null if nothing that can be restored is shown
     */
    fun getContentState(serverId: Int): ContentState? {
        val sitemap = currentSitemap
        val baseUrl = sitemap?.homepageLink?.sitemapBaseUrl()
        val pages = if (baseUrl == null) {
            emptyList()
        } else {
            pageStack
                .map { (page, _) -> page }
                .takeWhile { page -> page.link.startsWith(baseUrl) }
                .map { page -> page.copy(link = page.link.removePrefix(baseUrl)) }
        }
        val notifications = temporaryPage as? CloudNotificationListFragment
        val webViewUi = if (notifications != null) webViewUiBelowNotifications else shownWebViewUiState()
        if (sitemap == null && webViewUi == null) {
            return null
        }
        return ContentState(serverId, sitemap?.name, pages, webViewUi, notifications?.usePrimaryServer())
    }

    /**
     * Restore a state previously returned by [getContentState]
     *
     * @param state State to restore
     * @param props Properties of the server the state is restored on
     * @return true if the state has been restored
     */
    fun restoreContentState(state: ContentState, props: ServerProperties): Boolean {
        val sitemap = props.sitemaps.firstOrNull { s -> s.name == state.sitemapName }
        val webViewUi = state.webViewUi?.takeIf { webViewUi -> props.hasWebViewUiInstalled(webViewUi.ui) }
        if (sitemap == null && webViewUi == null) {
            return false
        }
        // The temporary page survives the connection change and reloads itself with the new connection
        val keptPage = when {
            state.notificationsPrimaryServer != null -> temporaryPage as? CloudNotificationListFragment
            webViewUi != null && shownWebViewUiState()?.ui == webViewUi.ui -> temporaryPage
            else -> null
        }
        if (keptPage == null) {
            temporaryPage = null
        }
        if (sitemap != null) {
            val baseUrl = sitemap.homepageLink.sitemapBaseUrl()
            showSitemap(sitemap, state.pages.map { page -> page.copy(link = baseUrl + page.link) })
        }
        when {
            state.notificationsPrimaryServer != null -> {
                if (keptPage == null) {
                    showTemporaryPage(CloudNotificationListFragment.newInstance(null, state.notificationsPrimaryServer))
                }
                webViewUiBelowNotifications = webViewUi
            }

            keptPage == null && webViewUi != null -> {
                showWebViewUi(webViewUi.ui, webViewUi.isStackRoot, webViewUi.subpage)
            }
        }
        return true
    }

    /**
     * Follow a link in a sitemap page
     * Sets up UI to show the contents of the given page
     *
     * @param page Page link to follow
     * @param source Fragment this action was triggered from
     */
    open fun openPage(page: LinkedPage, source: WidgetListFragment) {
        CrashReportingHelper.d(TAG, "openPage(LinkedPage, WidgetListFragment)", remoteOnly = true)
        Log.d(TAG, "Opening page $page")
        val f = makePageFragment(page)
        while (!pageStack.isEmpty() && pageStack.peek().second !== source) {
            pageStack.pop()
        }
        pageStack.push(Pair(page, f))
        handleNewWidgetFragment(f)
        activity.setProgressIndicatorVisible(true)
    }

    /**
     * Follow a sitemap page link via URL
     * If a page with the given URL is already present in the back stack,
     * that page is brought to the front; otherwise a temporary page with showing
     * the contents of the linked page is opened.
     *
     * @param url URL to follow
     */
    fun openPage(url: String) {
        CrashReportingHelper.d(TAG, "openPage(String)", remoteOnly = true)
        val matchingPageIndex = pageStack.indexOfFirst { entry -> entry.first.link == url }
        Log.d(TAG, "Opening page $url (present at $matchingPageIndex)")

        temporaryPage = null
        webViewUiBelowNotifications = null
        if (matchingPageIndex >= 0) {
            for (i in matchingPageIndex + 1 until pageStack.size) {
                pageStack.pop()
            }
            updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
            updateConnectionState()
            activity.updateTitle()
        } else {
            // we didn't find it
            val page = LinkedPage("", "", null, url)
            val f = makePageFragment(page)
            pageStack.clear()
            pageStack.push(Pair(page, f))
            handleNewWidgetFragment(f)
            activity.setProgressIndicatorVisible(true)
        }
    }

    /**
     * @param bridgeCommand A command to run in Main UI once it is loaded, see [MainUiWebViewFragment.runCommand].
     */
    fun showWebViewUi(ui: WebViewUi, isStackRoot: Boolean, subpage: String?, bridgeCommand: String? = null) {
        webViewUiBelowNotifications = null
        val webViewFragment = ui.fragment.getDeclaredConstructor().newInstance()
        webViewFragment.arguments = Bundle().apply {
            putBoolean(KEY_IS_STACK_ROOT, isStackRoot)
            putString(KEY_SUBPAGE, subpage)
            putString(MainUiWebViewFragment.KEY_BRIDGE_COMMAND, bridgeCommand)
        }
        webViewFragment.setCallback(this)
        showTemporaryPage(webViewFragment)
    }

    /**
     * Indicate to the user that no network connectivity is present.
     *
     * @param message Error message to show
     * @param shouldSuggestEnablingWifi
     */
    fun indicateNoNetwork(message: CharSequence, shouldSuggestEnablingWifi: Boolean) {
        CrashReportingHelper.d(TAG, "Indicate no network (message $message)")
        resetState()
        noConnectionFragment = if (shouldSuggestEnablingWifi) {
            EnableWifiNetworkFragment.newInstance(message)
        } else {
            NoNetworkFragment.newInstance(message)
        }
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        activity.updateTitle()
    }

    /**
     * Indicate to the user that the current Wi-Fi shouldn't be used.
     *
     * @param message Error message to show
     */
    fun indicateWrongWifi(message: CharSequence) {
        CrashReportingHelper.d(TAG, "Indicate wrong Wi-Fi (message $message)")
        resetState()
        noConnectionFragment = WrongWifiFragment.newInstance(message)
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        activity.updateTitle()
    }

    /**
     * Indicate to the user that server configuration is missing.
     *
     * @param resolveAttempted Indicate if discovery was attempted, but not successful
     */
    fun indicateMissingConfiguration(resolveAttempted: Boolean, wouldHaveUsedOfficialServer: Boolean) {
        CrashReportingHelper.d(TAG, "Indicate missing configuration (resolveAttempted $resolveAttempted)")
        resetState()
        val wifiManager = activity.getWifiManager(OpenHabApplication.DATA_ACCESS_TAG_SUGGEST_TURN_ON_WIFI)
        noConnectionFragment = MissingConfigurationFragment.newInstance(
            activity,
            resolveAttempted,
            wifiManager.isWifiEnabled,
            wouldHaveUsedOfficialServer
        )
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        activity.updateTitle()
    }

    /**
     * Indicate to the user that there was a failure in talking to the server
     *
     * @param message Error message to show
     */
    fun indicateServerCommunicationFailure(message: CharSequence) {
        CrashReportingHelper.d(TAG, "Indicate server failure (message $message)")
        noConnectionFragment = CommunicationFailureFragment.newInstance(message)
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        activity.updateTitle()
    }

    /**
     * Clear the error previously set by [indicateServerCommunicationFailure]
     */
    fun clearServerCommunicationFailure() {
        CrashReportingHelper.d(TAG, "clearServerCommunicationFailure()")
        if (noConnectionFragment is CommunicationFailureFragment) {
            noConnectionFragment = null
            resetState()
            activity.updateTitle()
            updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        }
    }

    /**
     * Update the used connection.
     * To be called when the available connection changes.
     *
     * @param connection New connection to use; might be null if none is currently available
     * @param progressMessage Message to show to the user if no connection is available
     */
    fun updateConnection(connection: Connection?, progressMessage: CharSequence?, @DrawableRes icon: Int) {
        CrashReportingHelper.d(TAG, "Update to connection $connection (message $progressMessage)")
        noConnectionFragment = when {
            connection != null -> null
            progressMessage != null -> ProgressFragment.newInstance(progressMessage, icon)
            else -> LoadingSkeletonFragment.newInstance()
        }
        resetState()
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        // Make sure dropped fragments are destroyed immediately to get their views recycled
        fm.executePendingTransactions()
    }

    /**
     * Open a temporary page showing the notification list
     *
     * @param highlightedId ID of notification to be highlighted initially
     */
    fun openNotifications(highlightedId: String?, primaryServer: Boolean) {
        if (temporaryPage !is CloudNotificationListFragment) {
            webViewUiBelowNotifications = shownWebViewUiState()
        }
        showTemporaryPage(CloudNotificationListFragment.newInstance(highlightedId, primaryServer))
    }

    /**
     * Reload the notification list if it's currently shown
     *
     * @return true if the notification list is shown
     */
    fun reloadNotificationsIfShown(): Boolean {
        val page = temporaryPage as? CloudNotificationListFragment ?: return false
        page.reload()
        return true
    }

    /**
     * Recreate all UI state
     * To be called from the activity's onCreate callback if the used controller changes
     */
    fun recreateFragmentState() {
        fm.commitNow {
            @Suppress("DEPRECATION") // TODO: Replace deprecated function
            fm.fragments
                .filterNot { f -> f.retainInstance }
                .forEach { f -> remove(f) }
        }
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
    }

    /**
     * Inflate controller views
     * To be called after activity content view inflation
     *
     * @param stub View stub to inflate controller views into
     */
    fun inflateViews(stub: ViewStub) {
        contentView = inflateContentView(stub)
    }

    protected abstract fun inflateContentView(stub: ViewStub): View

    /**
     * Ask the connection controller to deliver content updates for a given page
     *
     * @param pageUrl URL of the content page
     * @param forceReload Whether to discard previously cached state
     */
    fun triggerPageUpdate(pageUrl: String, forceReload: Boolean) {
        connectionFragment.triggerUpdate(pageUrl, forceReload)
    }

    val currentMainUiFragment get() = temporaryPage as? MainUiWebViewFragment

    /**
     * Checks whether the controller currently can consume the back key
     *
     * @return true if back key can be consumed, false otherwise
     */
    fun canGoBack(): Boolean {
        val tempPageAsWebView = temporaryPage as? AbstractWebViewFragment
        return if (tempPageAsWebView?.isStackRoot == true) {
            return tempPageAsWebView.canGoBack()
        } else {
            temporaryPage != null || !pageStack.empty()
        }
    }

    /**
     * Checks whether the app bar shows an up button instead of the drawer button
     */
    fun showsUpButton(): Boolean = (temporaryPage as? AbstractWebViewFragment)?.showsUpButton ?: canGoBack()

    /**
     * Consumes the back key
     * To be called from activity onBackKeyPressed callback
     *
     * @return true if back key was consumed, false otherwise
     */
    fun goBack(): Boolean {
        if (temporaryPage is AbstractWebViewFragment) {
            if ((temporaryPage as AbstractWebViewFragment).goBack()) {
                return true
            }
        }
        if (temporaryPage is CloudNotificationListFragment && dismissNotifications()) {
            return true
        }
        if (temporaryPage != null) {
            if ((temporaryPage as? AbstractWebViewFragment)?.isStackRoot == true) {
                return false
            }
            temporaryPage = null
            webViewUiBelowNotifications = null
            activity.updateTitle()
            updateActionBarState()
            updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
            updateConnectionState()
            return true
        }
        if (!pageStack.empty()) {
            pageStack.pop()
            activity.updateTitle()
            // no need for updating action bar state, as widget list fragments can't hide the action bar
            updateFragmentState(FragmentUpdateReason.BACK_NAVIGATION)
            updateConnectionState()
            return true
        }
        return false
    }

    override fun closeFragment() {
        if (temporaryPage != null) {
            temporaryPage = null
            webViewUiBelowNotifications = null
            activity.updateTitle()
            updateActionBarState()
            updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
            updateConnectionState()
        }
    }

    private fun dismissNotifications(): Boolean {
        val webViewUi = webViewUiBelowNotifications ?: return false
        showWebViewUi(webViewUi.ui, webViewUi.isStackRoot, webViewUi.subpage)
        return true
    }

    private fun shownWebViewUiState(): WebViewUiState? {
        val page = temporaryPage as? AbstractWebViewFragment ?: return null
        val ui = WebViewUi.forFragmentName(page.javaClass.name) ?: return null
        return WebViewUiState(ui, page.isStackRoot, page.currentSubpage)
    }

    override fun onPageUpdated(pageUrl: String, pageTitle: String?, widgets: List<Widget>) {
        Log.d(TAG, "Got update for URL $pageUrl, pending $pendingDataLoadUrls")
        val fragment = findWidgetFragmentForUrl(pageUrl)
        fragment?.updateTitle(pageTitle.orEmpty())
        fragment?.updateWidgets(widgets)
        if (pendingDataLoadUrls.remove(pageUrl) && pendingDataLoadUrls.isEmpty()) {
            activity.setProgressIndicatorVisible(false)
            activity.updateTitle()
            updateFragmentState(
                if (pageStack.isEmpty()) {
                    FragmentUpdateReason.PAGE_UPDATE
                } else {
                    FragmentUpdateReason.PAGE_ENTER
                }
            )
        }
    }

    override fun onWidgetUpdated(pageUrl: String, widget: Widget) {
        findWidgetFragmentForUrl(pageUrl)?.updateWidget(widget)
    }

    override fun onPageTitleUpdated(pageUrl: String, title: String) {
        findWidgetFragmentForUrl(pageUrl)?.updateTitle(title)
    }

    override fun onLoadFailure(error: HttpClient.HttpException) {
        val url = error.request.url.toString()
        val errorMessage = activity.getHumanReadableErrorMessage(url, error.statusCode, error, false).toString()

        CrashReportingHelper.d(TAG, "onLoadFailure() with message $errorMessage")
        noConnectionFragment = CommunicationFailureFragment.newInstance(
            activity.getString(R.string.error_sitemap_generic_load_error, errorMessage)
        )
        updateFragmentState(FragmentUpdateReason.PAGE_UPDATE)
        activity.updateTitle()
        if (pendingDataLoadUrls.remove(error.originalUrl) && pendingDataLoadUrls.isEmpty()) {
            activity.setProgressIndicatorVisible(false)
        }

        activity.scheduleRetry {
            activity.retryServerPropertyQuery()
        }
    }

    override fun onSseFailure() {
        activity.showSnackbar(MainActivity.SNACKBAR_TAG_SSE_ERROR, R.string.error_sse_failed)
    }

    internal abstract fun executeStateUpdate(reason: FragmentUpdateReason)

    override fun updateActionBarState() {
        val page = temporaryPage
        activity.appBarShown = if (page is AbstractWebViewFragment) {
            page.wantsActionBar
        } else {
            true
        }
    }

    private fun updateFragmentState(reason: FragmentUpdateReason) {
        if (fm.isDestroyed) {
            return
        }
        executeStateUpdate(reason)
        collectWidgetFragments().forEach { f -> f.closeAllDialogs() }
    }

    private fun handleNewWidgetFragment(f: WidgetListFragment) {
        pendingDataLoadUrls.add(f.displayPageUrl)
        // no fragment update yet; fragment state will be updated when data arrives
        updateConnectionState()
        activity.updateTitle()
    }

    private fun showTemporaryPage(page: Fragment) {
        temporaryPage = page
        updateFragmentState(FragmentUpdateReason.TEMPORARY_PAGE)
        updateConnectionState()
        activity.updateTitle()
        updateActionBarState()
    }

    private fun updateConnectionState() {
        val pageUrls = collectWidgetFragments().map { f -> f.displayPageUrl }
        pendingDataLoadUrls.retainAll { url -> pageUrls.contains(url) }
        connectionFragment.updateActiveConnections(pageUrls, activity.connection)
    }

    private fun resetState() {
        webViewUiBelowNotifications = null
        currentSitemap = null
        sitemapFragment = null
        pageStack.clear()
        updateConnectionState()
    }

    private fun findWidgetFragmentForUrl(url: String): WidgetListFragment? = collectWidgetFragments().firstOrNull { f ->
        f.displayPageUrl == url
    }

    private fun collectWidgetFragments(): List<WidgetListFragment> {
        val result = ArrayList<WidgetListFragment>()
        sitemapFragment?.let { result.add(it) }
        for ((_, fragment) in pageStack) {
            result.add(fragment)
        }
        return result
    }

    private fun makeSitemapFragment(sitemap: Sitemap) = WidgetListFragment.withPage(
        sitemap.homepageLink,
        sitemap.label,
        activity.buildSitemapSourceId(sitemap.name, null)
    )

    private fun makePageFragment(page: LinkedPage): WidgetListFragment {
        val sitemapName = currentSitemap?.name ?: throw IllegalStateException()
        return WidgetListFragment.withPage(
            page.link,
            page.title,
            activity.buildSitemapSourceId(sitemapName, page.id)
        )
    }

    private fun String.sitemapBaseUrl() = substringBefore("/rest/sitemaps/")

    data class WebViewUiState(val ui: WebViewUi, val isStackRoot: Boolean, val subpage: String?)

    data class ContentState(
        val serverId: Int,
        val sitemapName: String?,
        val pages: List<LinkedPage>,
        val webViewUi: WebViewUiState?,
        val notificationsPrimaryServer: Boolean?
    )

    internal enum class FragmentUpdateReason {
        PAGE_ENTER,
        BACK_NAVIGATION,
        TEMPORARY_PAGE,
        PAGE_UPDATE
    }

    internal class CommunicationFailureFragment : StatusFragment() {
        override fun onClick(view: View) {
            (activity as MainActivity).retryServerPropertyQuery()
        }

        companion object {
            fun newInstance(message: CharSequence): CommunicationFailureFragment {
                val f = CommunicationFailureFragment()
                f.arguments = buildArgs(
                    message,
                    R.string.try_again_button,
                    R.drawable.ic_openhab_appicon_340dp,
                    false
                )
                return f
            }
        }
    }

    internal class ProgressFragment : StatusFragment() {
        override fun onClick(view: View) {
            // No-op, we don't show the button
        }

        companion object {
            fun newInstance(message: CharSequence, @DrawableRes drawableResId: Int) = ProgressFragment().apply {
                arguments = buildArgs(message, 0, drawableResId, true)
            }
        }
    }

    internal class NoNetworkFragment : StatusFragment() {
        override fun onClick(view: View) {
            activity?.getConnectionFactory()?.restartNetworkCheck()
            activity?.recreate()
        }

        companion object {
            fun newInstance(message: CharSequence): NoNetworkFragment {
                val f = NoNetworkFragment()
                f.arguments = buildArgs(
                    message,
                    R.string.try_again_button,
                    R.drawable.ic_network_strength_off_outline_black_24dp,
                    false
                )
                return f
            }
        }
    }

    internal class EnableWifiNetworkFragment : StatusFragment() {
        override fun onClick(view: View) {
            (activity as MainActivity).enableWifiAndIndicateStartup()
        }

        companion object {
            fun newInstance(message: CharSequence): EnableWifiNetworkFragment {
                val f = EnableWifiNetworkFragment()
                f.arguments = buildArgs(
                    message,
                    R.string.enable_wifi_button,
                    R.drawable.ic_wifi_strength_off_outline_grey_24dp,
                    false
                )
                return f
            }
        }
    }

    internal class WrongWifiFragment : StatusFragment() {
        override fun onClick(view: View) {
            if (view.id == R.id.button1) {
                val preferencesIntent = Intent(activity, PreferencesActivity::class.java)
                startActivity(preferencesIntent)
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    // Open panel to switch Wi-Fi
                    val panelIntent = Intent(Settings.Panel.ACTION_WIFI)
                    startActivity(panelIntent)
                }
            }
        }

        companion object {
            fun newInstance(message: CharSequence): WrongWifiFragment {
                val f = WrongWifiFragment()
                val args = buildArgs(
                    message = message,
                    button1TextResId = R.string.go_to_settings_button,
                    button2TextResId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        R.string.switch_wifi_button
                    } else {
                        0
                    },
                    drawableResId = R.drawable.ic_wifi_strength_off_outline_grey_24dp,
                    showProgress = false
                )
                f.arguments = args
                return f
            }
        }
    }

    internal class MissingConfigurationFragment : StatusFragment() {
        override fun onClick(view: View) {
            if (view.id == R.id.button1) {
                when {
                    arguments?.getBoolean(KEY_RESOLVE_ATTEMPTED) == true -> {
                        // If we attempted resolving, primary button opens settings
                        val preferencesIntent = Intent(activity, PreferencesActivity::class.java)
                        startActivity(preferencesIntent)
                    }

                    arguments?.getBoolean(KEY_WIFI_ENABLED) == true -> {
                        // If Wifi is enabled, primary button suggests retrying
                        activity?.getConnectionFactory()?.restartNetworkCheck()
                        activity?.recreate()
                    }

                    else -> {
                        // If Wifi is disabled, primary button suggests enabling Wifi
                        (activity as MainActivity?)?.enableWifiAndIndicateStartup()
                    }
                }
            } else {
                when {
                    arguments?.getBoolean(KEY_RESOLVE_ATTEMPTED) == true -> {
                        // If we attempted resolving, secondary button enables demo mode
                        context?.apply {
                            getPrefs().edit {
                                putBoolean(PrefKeys.DEMO_MODE, true)
                            }
                        }
                    }

                    else -> {
                        // If connection issue, secondary button suggests opening status.openhab.org
                        "https://status.openhab.org".toUri().openInBrowser(requireContext())
                    }
                }
            }
        }

        companion object {
            fun newInstance(
                context: Context,
                resolveAttempted: Boolean,
                hasWifiEnabled: Boolean,
                wouldHaveUsedOfficialServer: Boolean
            ): MissingConfigurationFragment {
                val f = MissingConfigurationFragment()
                val args = when {
                    resolveAttempted -> buildArgs(
                        context.getString(R.string.configuration_missing),
                        R.string.go_to_settings_button,
                        R.string.enable_demo_mode_button,
                        R.drawable.ic_home_search_outline_grey_340dp,
                        false
                    )

                    hasWifiEnabled -> buildArgs(
                        context.getString(R.string.no_remote_server),
                        R.string.try_again_button,
                        if (wouldHaveUsedOfficialServer) R.string.visit_status_openhab_org else 0,
                        R.drawable.ic_network_strength_off_outline_black_24dp,
                        false
                    )

                    else -> buildArgs(
                        context.getString(R.string.no_remote_server),
                        R.string.enable_wifi_button,
                        if (wouldHaveUsedOfficialServer) R.string.visit_status_openhab_org else 0,
                        R.drawable.ic_wifi_strength_off_outline_grey_24dp,
                        false
                    )
                }
                args.putBoolean(KEY_RESOLVE_ATTEMPTED, resolveAttempted)
                args.putBoolean(KEY_WIFI_ENABLED, hasWifiEnabled)
                f.arguments = args

                return f
            }
        }
    }

    internal abstract class StatusFragment :
        Fragment(),
        View.OnClickListener {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
            val arguments = requireArguments()
            val binding = FragmentStatusBinding.inflate(inflater, container, false)

            binding.description.apply {
                text = arguments.getCharSequence(KEY_MESSAGE)
                isVisible = !text.isNullOrEmpty()
            }

            binding.progress.isVisible = arguments.getBoolean(KEY_PROGRESS)

            @DrawableRes val drawableResId = arguments.getInt(KEY_DRAWABLE)
            if (drawableResId != 0) {
                val drawable = ContextCompat.getDrawable(binding.root.context, drawableResId)
                drawable?.colorFilter = PorterDuffColorFilter(
                    binding.root.context.resolveThemedColor(R.attr.colorOnSurfaceVariant),
                    PorterDuff.Mode.SRC_IN
                )
                binding.image.setImageDrawable(drawable)
            } else {
                binding.image.isVisible = false
            }

            for ((button, key) in mapOf(binding.button1 to KEY_BUTTON_1_TEXT, binding.button2 to KEY_BUTTON_2_TEXT)) {
                val buttonTextResId = arguments.getInt(key)
                if (buttonTextResId != 0) {
                    button.setText(buttonTextResId)
                    button.setOnClickListener(this)
                } else {
                    button.isVisible = false
                }
            }

            return binding.root
        }

        companion object {
            internal const val KEY_MESSAGE = "message"
            internal const val KEY_DRAWABLE = "drawable"
            internal const val KEY_BUTTON_1_TEXT = "button1text"
            internal const val KEY_BUTTON_2_TEXT = "button2text"
            internal const val KEY_PROGRESS = "progress"
            internal const val KEY_RESOLVE_ATTEMPTED = "resolveAttempted"
            internal const val KEY_WIFI_ENABLED = "wifiEnabled"

            internal fun buildArgs(
                message: CharSequence,
                @StringRes buttonTextResId: Int,
                @DrawableRes drawableResId: Int,
                showProgress: Boolean
            ): Bundle = buildArgs(
                message,
                buttonTextResId,
                0,
                drawableResId,
                showProgress
            )

            internal fun buildArgs(
                message: CharSequence?,
                @StringRes button1TextResId: Int,
                @StringRes button2TextResId: Int,
                @DrawableRes drawableResId: Int,
                showProgress: Boolean
            ) = Bundle().apply {
                putCharSequence(KEY_MESSAGE, message)
                putInt(KEY_DRAWABLE, drawableResId)
                putInt(KEY_BUTTON_1_TEXT, button1TextResId)
                putInt(KEY_BUTTON_2_TEXT, button2TextResId)
                putBoolean(KEY_PROGRESS, showProgress)
            }
        }
    }

    internal class LoadingSkeletonFragment : Fragment() {
        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            val view = inflater.inflate(R.layout.fragment_loading_skeleton, container, false) as SkeletonLayout
            view.showSkeleton()
            return view
        }

        companion object {
            fun newInstance() = LoadingSkeletonFragment()
        }
    }

    override fun onFragmentStarted(fm: FragmentManager, f: Fragment) {
        super.onFragmentStarted(fm, f)
        if (f == temporaryPage || f == sitemapFragment || pageStack.any { entry -> f == entry.second }) {
            val scrollingTargetView = when {
                f is CloudNotificationListFragment -> f.recyclerView
                f is WidgetListFragment && f == fragmentForAppBarScroll -> f.recyclerView
                else -> null
            }
            activity.binding.appBar.root.setLiftOnScrollTargetView(scrollingTargetView)
        }
    }

    companion object {
        private val TAG = ContentController::class.java.simpleName

        private const val STATE_KEY_SITEMAP = "controllerSitemap"
        private const val STATE_KEY_PAGES = "controllerPages"
        private const val STATE_KEY_SITEMAP_FRAGMENT = "sitemapFragment"
        private const val STATE_KEY_PROGRESS_FRAGMENT = "progressFragment"
        private const val STATE_KEY_ERROR_FRAGMENT = "errorFragment"
        private const val STATE_KEY_TEMPORARY_PAGE = "temporaryPage"
        private const val STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS = "webUiBelowNotifications"
        private const val STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS_IS_STACK_ROOT = "webUiBelowNotificationsIsStackRoot"
        private const val STATE_KEY_WEB_UI_BELOW_NOTIFICATIONS_SUBPAGE = "webUiBelowNotificationsSubpage"

        private fun makeStateKeyForPage(page: LinkedPage) = "pageFragment-${page.link}"

        @AnimRes
        internal fun determineEnterAnim(reason: FragmentUpdateReason): Int = when (reason) {
            FragmentUpdateReason.PAGE_ENTER -> R.anim.slide_in_right
            FragmentUpdateReason.TEMPORARY_PAGE -> R.anim.slide_in_bottom
            FragmentUpdateReason.BACK_NAVIGATION -> R.anim.slide_in_left
            else -> 0
        }

        @AnimRes
        internal fun determineExitAnim(reason: FragmentUpdateReason): Int = when (reason) {
            FragmentUpdateReason.PAGE_ENTER -> R.anim.slide_out_left
            FragmentUpdateReason.TEMPORARY_PAGE -> R.anim.slide_out_bottom
            FragmentUpdateReason.BACK_NAVIGATION -> R.anim.slide_out_right
            else -> 0
        }
    }
}
