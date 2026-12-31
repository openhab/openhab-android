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
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuInflater
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.view.MenuProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.bottomsheet.BottomSheetDialogFragment
import com.google.android.material.snackbar.Snackbar
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.openhab.habdroid.R
import org.openhab.habdroid.core.connection.Connection
import org.openhab.habdroid.core.connection.DemoConnection
import org.openhab.habdroid.databinding.BottomSheetShortcutLabelBinding
import org.openhab.habdroid.databinding.FragmentWebviewBinding
import org.openhab.habdroid.model.ServerConfiguration
import org.openhab.habdroid.ui.AbstractBaseActivity
import org.openhab.habdroid.ui.ConnectionWebViewClient
import org.openhab.habdroid.ui.MainActivity
import org.openhab.habdroid.ui.WebViewManager
import org.openhab.habdroid.ui.setUpForConnection
import org.openhab.habdroid.util.getActiveServerId
import org.openhab.habdroid.util.getConfiguredServerIds
import org.openhab.habdroid.util.getConnectionFactory
import org.openhab.habdroid.util.getPrefs
import org.openhab.habdroid.util.getSecretPrefs
import org.openhab.habdroid.util.getWebViewManager
import org.openhab.habdroid.util.hasPermissions
import org.openhab.habdroid.util.isDarkModeActive
import org.openhab.habdroid.util.orDefaultIfEmpty
import org.openhab.habdroid.util.toRelativeUrl

abstract class AbstractWebViewFragment :
    Fragment(),
    CoroutineScope,
    MenuProvider {
    private val job = Job()
    override val coroutineContext: CoroutineContext get() = Dispatchers.Main + job
    private var binding: FragmentWebviewBinding? = null
    protected val webView get() = binding?.webview
    private var callback: ParentCallback? = null
    private var holdingPage = false
    private val showHeldPage = Runnable { showPage() }
    protected val mainActivity get() = context as MainActivity?
    val isStackRoot get() = arguments?.getBoolean(KEY_IS_STACK_ROOT) == true
    var title: String? = null
        protected set
    var wantsActionBar = true
        private set
    val currentSubpage: String?
        get() = webView?.url?.toHttpUrlOrNull()?.toRelativeUrl()
    private var loadedServerId: Int? = null

    private val permissionRequester = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val request = pendingPermissionRequests.remove(results.keys) ?: return@registerForActivityResult
        val grantedResources = permsToWebResources(results.filter { (_, v) -> v }.keys.toTypedArray())
        if (grantedResources.isEmpty()) {
            request.deny()
        } else {
            request.grant(grantedResources)
        }
    }

    private val pendingPermissionRequests = mutableMapOf<Set<String>, PermissionRequest>()

    abstract val titleRes: Int
    abstract val errorMessageRes: Int
    abstract val urlToLoad: String
    abstract val pathForError: String
    abstract val lockDrawer: Boolean
    abstract val shortcutIcon: Int
    abstract val shortcutAction: String
    private val shortcutInfo: ShortcutInfoCompat
        get() {
            val context = requireContext()
            val intent = Intent(context, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_SERVER_ID, context.getPrefs().getActiveServerId())
                .setAction(shortcutAction)

            webView?.url?.toHttpUrlOrNull()?.let {
                intent.putExtra(MainActivity.EXTRA_SUBPAGE, it.toRelativeUrl())
            }

            return ShortcutInfoCompat.Builder(context, "$shortcutAction-${System.currentTimeMillis()}")
                .setShortLabel(title!!)
                .setIcon(IconCompat.createWithResource(context, shortcutIcon))
                .setIntent(intent)
                .build()
        }

    override fun onAttach(context: Context) {
        super.onAttach(context)
        val prefs = context.getPrefs()
        val activeServerId = prefs.getActiveServerId()
        title = context.getString(titleRes)
        if (
            prefs.getConfiguredServerIds().size > 1 &&
            context.getConnectionFactory().currentActive?.conn?.connection !is DemoConnection
        ) {
            val activeServerName = ServerConfiguration.load(prefs, context.getSecretPrefs(), activeServerId)?.name
            title = getString(R.string.ui_on_server, title, activeServerName)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                requireContext().getConnectionFactory().activeFlow.collectLatest { info ->
                    val usedConnection = webView?.tag as? Connection
                    val newConnection = info.conn?.connection
                    if (newConnection != null && newConnection != usedConnection) {
                        // Stay on the current page if only the connection to the same server changed
                        val sameServer = loadedServerId == requireContext().getPrefs().getActiveServerId()
                        loadWebsite(currentSubpage?.takeIf { sameServer }?.let(::urlForRestoredState) ?: urlToLoad)
                    }
                }
            }
        }
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View? {
        requireActivity().addMenuProvider(this, viewLifecycleOwner, Lifecycle.State.RESUMED)
        val binding = FragmentWebviewBinding.inflate(inflater, container, false)
        this.binding = binding
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        webView?.let { it.context.getWebViewManager().setUpForActiveServer(it) }
        webView?.apply {
            // Make sure not to pass window insets into the WebView, we already handle them in the activity
            ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
                WindowInsetsCompat.CONSUMED
            }

            settings.mediaPlaybackRequiresUserGesture = false
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    Log.d(TAG, "progressCallback: progress = $newProgress")
                    if (newProgress == 100 && holdingPage) {
                        // A page that never says it's ready is shown anyway
                        removeCallbacks(showHeldPage)
                        postDelayed(showHeldPage, HELD_PAGE_TIMEOUT_MS)
                    } else if (newProgress == 100) {
                        updateViewVisibility(null, null)
                    } else {
                        updateViewVisibility(null, newProgress)
                    }
                }

                override fun onPermissionRequest(request: PermissionRequest) {
                    val requestedPerms = request.resources
                        .map { res -> PERMISSION_REQUEST_MAPPING.get(res) }
                        .filterNotNull()
                        .flatten()
                        .toTypedArray()

                    if (requestedPerms.isEmpty()) {
                        Log.w(TAG, "Requested unknown permissions ${request.resources}")
                        request.deny()
                    } else if (requireContext().hasPermissions(requestedPerms)) {
                        request.grant(permsToWebResources(requestedPerms))
                    } else {
                        (activity as AbstractBaseActivity).showSnackbar(
                            SNACKBAR_TAG_WEBVIEW_PERMISSIONS,
                            R.string.webview_snackbar_permissions_missing,
                            Snackbar.LENGTH_INDEFINITE,
                            R.string.settings_background_tasks_permission_allow,
                            { request.deny() }
                        ) {
                            pendingPermissionRequests[requestedPerms.toSet()] = request
                            permissionRequester.launch(requestedPerms)
                        }
                    }
                }

                override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                    Log.d(TAG, "${message.message()} -- From line ${message.lineNumber()} of ${message.sourceId()}")
                    return true
                }
            }
        }

        binding?.retryButton?.setOnClickListener {
            Log.d(TAG, "Retry button clicked, reload website")
            loadWebsite()
        }
        binding?.emptyMessage?.text = getString(errorMessageRes)

        val subpage = requireArguments().getString(KEY_SUBPAGE)
        when {
            savedInstanceState != null -> {
                val savedUrl = savedInstanceState.getString(KEY_CURRENT_URL, urlToLoad)
                Log.d(TAG, "Load website from savedInstanceState: $savedUrl")
                webView?.restoreState(savedInstanceState)
                loadWebsite(urlForRestoredState(savedUrl))
            }

            subpage != null && subpage.startsWith("/") -> {
                Log.d(TAG, "Load subpage: $subpage")
                loadWebsite(subpage)
            }

            else -> {
                Log.d(TAG, "Load default website")
                loadWebsite()
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        webView?.removeCallbacks(showHeldPage)
        webView?.destroy()
        binding = null
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        webView?.resumeTimers()
        if (lockDrawer) {
            mainActivity?.setDrawerLocked(true)
        }
    }

    override fun onPause() {
        super.onPause()
        webView?.onPause()
        webView?.pauseTimers()
        if (lockDrawer) {
            mainActivity?.setDrawerLocked(false)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        webView?.url?.let { outState.putString(KEY_CURRENT_URL, it) }
        webView?.saveState(outState)
    }

    override fun onCreateMenu(menu: Menu, inflater: MenuInflater) {
        if (ShortcutManagerCompat.isRequestPinShortcutSupported(requireContext())) {
            inflater.inflate(R.menu.webview_menu, menu)
        }
    }

    override fun onMenuItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.webview_add_shortcut -> {
            pinShortcut()
            true
        }

        else -> false
    }

    fun setCallback(callback: ParentCallback) {
        this.callback = callback
    }

    private fun pinShortcut() {
        if (!isAdded) {
            return
        }
        val f = ShortcutTitleBottomSheet()
        f.show(childFragmentManager, "shortcut_title")
    }

    // called from ShortcutTitleBottomSheet
    private fun createShortcut(info: ShortcutInfoCompat) {
        val context = context ?: return
        val success = ShortcutManagerCompat.requestPinShortcut(context, info, null)
        val textResId = if (success) R.string.home_shortcut_success_pinning else R.string.home_shortcut_error_pinning
        val duration = if (success) Snackbar.LENGTH_SHORT else Snackbar.LENGTH_LONG
        mainActivity?.showSnackbar(MainActivity.SNACKBAR_TAG_SHORTCUT_INFO, textResId, duration)
    }

    open fun goBack(): Boolean {
        if (webView?.canGoBack() == true) {
            val oldUrl = webView?.url
            do {
                webView?.goBack()
                // Skip redundant history entries while going back
            } while (webView?.url == oldUrl && webView?.canGoBack() == true)
            return true
        }
        return false
    }

    open fun canGoBack(): Boolean = webView?.canGoBack() == true

    /**
     * Whether the app bar shows an up button instead of the drawer button, or null to decide by [canGoBack].
     */
    open val showsUpButton: Boolean? get() = null

    /**
     * @param savedUrl The URL the web view showed when the state was saved.
     * @return The URL to load when the fragment is restored.
     */
    protected open fun urlForRestoredState(savedUrl: String) = savedUrl

    protected open fun setUpJavascriptInterfaces(webView: WebView, url: HttpUrl, appInterface: OHAppInterface) {
        webView.addJavascriptInterface(appInterface, "OHApp")
    }

    /**
     * Called when the web view starts loading a page in the main frame.
     */
    protected open fun onPageStarted() {}

    /**
     * Whether a page stays hidden after loading until [showPage] is called, so its first paint isn't seen.
     */
    protected open fun holdsPageUntilShown() = false

    /**
     * Shows a page held back by [holdsPageUntilShown].
     */
    protected fun showPage() {
        val webView = webView ?: return
        webView.removeCallbacks(showHeldPage)
        if (!holdingPage) return
        holdingPage = false
        webView.alpha = 1f
        updateViewVisibility(null, null)
    }

    private fun loadWebsite(urlToLoad: String = this.urlToLoad) {
        val conn = requireContext().getConnectionFactory().currentActive?.usableConnection
        if (conn == null) {
            updateViewVisibility(true, null)
            return
        }
        updateViewVisibility(false, 0)

        val webView = webView ?: return
        val url = buildUrl(conn, urlToLoad)

        Log.d(TAG, "Loading web page $url")
        loadedServerId = requireContext().getPrefs().getActiveServerId()
        webView.setUpForConnection(conn)
        webView.setBackgroundColor(Color.TRANSPARENT)

        val jsInterface = if (ShortcutManagerCompat.isRequestPinShortcutSupported(requireContext())) {
            OHAppInterfaceWithPin(requireContext(), this)
        } else {
            OHAppInterface(requireContext(), this)
        }
        setUpJavascriptInterfaces(webView, url, jsInterface)

        webView.webViewClient = object : ConnectionWebViewClient(conn) {
            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                if (holdsPageUntilShown()) {
                    view.removeCallbacks(showHeldPage)
                    holdingPage = true
                    view.alpha = 0f
                }
                this@AbstractWebViewFragment.onPageStarted()
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                super.doUpdateVisitedHistory(view, url, isReload)
                mainActivity?.updateBackPressedCallbackState()
            }

            private fun handleError(url: Uri) {
                if (url.path == pathForError) {
                    updateViewVisibility(true, null)
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                Log.e(TAG, "onReceivedError() on URL: ${request.url}")
                handleError(request.url)
            }

            @Deprecated(message = "Function is called on older Android versions")
            override fun onReceivedError(view: WebView, errorCode: Int, description: String, failingUrl: String) {
                Log.e(TAG, "onReceivedError() (deprecated) on URL: $failingUrl")
                // This deprecated version is only called for the main resource, so no need to check for 'pathForError' here
                updateViewVisibility(true, null)
            }

            override fun onReceivedHttpError(
                view: WebView,
                request: WebResourceRequest,
                errorResponse: WebResourceResponse
            ) {
                Log.e(TAG, "onReceivedHttpError() on URL: ${request.url}")
                handleError(request.url)
            }
        }
        webView.tag = conn
        webView.loadUrl(url.toString())
    }

    open fun buildUrl(connection: Connection, url: String): HttpUrl = connection.httpClient.buildUrl(url)

    /**
     * Change the visibility of the progress and error indicators and the WebView.
     * @param error null if the error state didn't change, true if an error occurred, false if an error was cleared.
     * @param loadingProgress null if no loading happens, current progress otherwise.
     */
    private fun updateViewVisibility(error: Boolean?, loadingProgress: Int?) {
        error?.let {
            webView?.isVisible = !error
            binding?.empty?.isVisible = error
        }
        binding?.progress?.apply {
            isVisible = loadingProgress != null
            progress = loadingProgress ?: 0
        }
    }

    private fun hideActionBar() = setActionBarWanted(false)

    protected fun setActionBarWanted(wanted: Boolean) {
        if (wantsActionBar != wanted) {
            wantsActionBar = wanted
            callback?.updateActionBarState()
        }
    }

    /**
     * The connection the web view uses.
     */
    protected val webViewConnection get() = webView?.tag as? Connection

    private fun closeFragment() {
        callback?.closeFragment()
    }

    open class OHAppInterface(private val context: Context, private val fragment: AbstractWebViewFragment) {
        @JavascriptInterface
        fun preferTheme(): String {
            return "md" // Material design
        }

        @JavascriptInterface
        fun preferDarkMode(): String {
            val nightMode = if (context.isDarkModeActive()) "dark" else "light"
            Log.d(TAG, "preferDarkMode(): $nightMode")
            return nightMode
        }

        @JavascriptInterface
        fun exitToApp() {
            Log.d(TAG, "exitToApp()")
            fragment.launch {
                fragment.closeFragment()
            }
        }

        @JavascriptInterface
        fun goFullscreen() {
            Log.d(TAG, "goFullscreen()")
            fragment.launch {
                fragment.hideActionBar()
            }
        }

        companion object {
            @JvmStatic
            protected val TAG: String = OHAppInterface::class.java.simpleName
        }
    }

    class OHAppInterfaceWithPin(context: Context, private val fragment: AbstractWebViewFragment) :
        OHAppInterface(context, fragment) {
        @JavascriptInterface
        fun pinToHome() {
            Log.d(TAG, "pinToHome()")
            fragment.launch {
                fragment.pinShortcut()
            }
        }
    }

    companion object {
        private val TAG = AbstractWebViewFragment::class.java.simpleName

        private const val SNACKBAR_TAG_WEBVIEW_PERMISSIONS = "webviewPermissions"

        private val PERMISSION_REQUEST_MAPPING = mapOf(
            PermissionRequest.RESOURCE_AUDIO_CAPTURE to listOf(
                android.Manifest.permission.RECORD_AUDIO,
                android.Manifest.permission.MODIFY_AUDIO_SETTINGS
            ),
            PermissionRequest.RESOURCE_VIDEO_CAPTURE to listOf(
                android.Manifest.permission.CAMERA
            )
        )

        private fun permsToWebResources(androidPermissions: Array<String>) = PERMISSION_REQUEST_MAPPING
            .filter { (_, perms) -> perms.all { perm -> androidPermissions.contains(perm) } }
            .keys
            .toTypedArray()

        private const val KEY_CURRENT_URL = "url"
        private const val HELD_PAGE_TIMEOUT_MS = 2000L
        const val KEY_IS_STACK_ROOT = "is_stack_root"
        const val KEY_SUBPAGE = "subpage"
    }

    interface ParentCallback {
        fun closeFragment()

        fun updateActionBarState()
    }

    class ShortcutTitleBottomSheet : BottomSheetDialogFragment() {
        private val parent get() = parentFragment as AbstractWebViewFragment
        private lateinit var origInfo: ShortcutInfoCompat
        private lateinit var binding: BottomSheetShortcutLabelBinding

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            origInfo = parent.shortcutInfo
        }

        override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
            binding = BottomSheetShortcutLabelBinding.inflate(inflater, container, false)
            return binding.root
        }

        override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            binding.editor.apply {
                setText(origInfo.shortLabel, TextView.BufferType.EDITABLE)
                requestFocus()
            }

            binding.cancelButton.setOnClickListener {
                dismissAllowingStateLoss()
            }
            binding.save.setOnClickListener {
                save()
                dismissAllowingStateLoss()
            }
        }

        private fun save() {
            val label = binding.editor.text.toString().orDefaultIfEmpty(" ")
            val newInfo = ShortcutInfoCompat.Builder(origInfo)
                .setShortLabel(label)
                .build()
            parent.createShortcut(newInfo)
        }
    }
}
