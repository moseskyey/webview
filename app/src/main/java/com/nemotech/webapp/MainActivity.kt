package com.nemotech.webapp

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.provider.Settings
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.edit
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import java.io.File
import java.net.URISyntaxException

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var swipe: SwipeRefreshLayout
    private lateinit var progress: LinearProgressIndicator
    private lateinit var offlineView: View
    private lateinit var offlineTitle: TextView
    private lateinit var offlineMessage: TextView
    private lateinit var bottomNav: BottomNavigationView
    private lateinit var ads: Ads
    private var privacyItem: android.view.MenuItem? = null

    @Volatile private var keepSplash = true
    private var firstLoadDone = false
    private var mainFrameError = false
    private var rendererGone = false
    private var lastRequestedUrl: String = BuildConfig.START_URL

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraUri: Uri? = null
    private var cameraFile: File? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val prefs by lazy { getSharedPreferences("app_prefs", MODE_PRIVATE) }

    private val fileChooserLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            handleFileResult(result.resultCode, result.data)
        }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) subscribePush()
        }

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            when {
                webView.canGoBack() -> {
                    showOffline(false)
                    webView.goBack()
                }
                else -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { keepSplash }
        Handler(Looper.getMainLooper()).postDelayed({ keepSplash = false }, SPLASH_MAX_MS)

        enableEdgeToEdge()
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webview)
        swipe = findViewById(R.id.swipe)
        progress = findViewById(R.id.progress)
        offlineView = findViewById(R.id.offline)
        offlineTitle = findViewById(R.id.offline_title)
        offlineMessage = findViewById(R.id.offline_message)
        bottomNav = findViewById(R.id.bottom_nav)
        ads = Ads(this, findViewById<FrameLayout>(R.id.ad_container)) { required ->
            privacyItem?.isVisible = required
        }

        applyInsets()
        setupToolbar()
        setupBottomNav()
        setupWebView()
        setupOffline()
        onBackPressedDispatcher.addCallback(this, backCallback)
        Notifications.createChannel(this)

        val restored = savedInstanceState != null && webView.restoreState(savedInstanceState) != null
        if (restored) keepSplash = false else loadUrl(urlFromIntent(intent) ?: BuildConfig.START_URL)

        if (Notifications.canPost(this)) subscribePush()
        ads.start()
    }

    // ---------------- Layout ----------------

    private fun applyInsets() {
        val root = findViewById<View>(R.id.root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            // Hide bottom nav while typing so forms keep their space
            bottomNav.isVisible = UrlPolicy.navItems.isNotEmpty() && ime.bottom == 0
            ads.setKeyboardVisible(ime.bottom > 0)
            WindowInsetsCompat.CONSUMED
        }
    }

    private fun setupToolbar() {
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        if (!BuildConfig.SHOW_TOOLBAR) {
            toolbar.visibility = View.GONE
            return
        }
        toolbar.title = getString(R.string.app_name)
        toolbar.inflateMenu(R.menu.menu_main)
        privacyItem = toolbar.menu.findItem(R.id.action_privacy)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_refresh -> { reload(); true }
                R.id.action_share -> { shareCurrentPage(); true }
                R.id.action_privacy -> { ads.showPrivacyOptions(); true }
                else -> false
            }
        }
    }

    private fun setupBottomNav() {
        val items = UrlPolicy.navItems
        if (items.isEmpty()) {
            bottomNav.visibility = View.GONE
            return
        }
        items.forEachIndexed { i, item ->
            bottomNav.menu.add(Menu.NONE, i, i, item.label).setIcon(iconFor(item.icon))
        }
        bottomNav.setOnItemSelectedListener { mi ->
            items.getOrNull(mi.itemId)?.let { loadUrl(it.url) }
            true
        }
        bottomNav.setOnItemReselectedListener { mi ->
            items.getOrNull(mi.itemId)?.let { loadUrl(it.url) }
        }
    }

    private fun iconFor(name: String): Int = when (name) {
        "home" -> R.drawable.ic_nav_home
        "person" -> R.drawable.ic_nav_person
        "list" -> R.drawable.ic_nav_list
        "cart" -> R.drawable.ic_nav_cart
        else -> R.drawable.ic_nav_info
    }

    private fun syncNav(url: String?) {
        val items = UrlPolicy.navItems
        if (items.isEmpty() || url == null) return
        val path = Uri.parse(url).path ?: return
        val match = items.indexOfFirst { Uri.parse(it.url).path == path }
        if (match >= 0) bottomNav.menu.findItem(match)?.isChecked = true
    }

    // ---------------- WebView ----------------

    @SuppressLint("SetJavaScriptEnabled")
    @Suppress("DEPRECATION")
    private fun setupWebView() {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            allowFileAccessFromFileURLs = false
            allowUniversalAccessFromFileURLs = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            safeBrowsingEnabled = true
            setSupportMultipleWindows(false) // target=_blank loads here and passes the URL check
            javaScriptCanOpenWindowsAutomatically = false
            setGeolocationEnabled(false)
            mediaPlaybackRequiresUserGesture = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            userAgentString = "$userAgentString WebViewApp/${BuildConfig.VERSION_NAME}"
        }

        CookieManager.getInstance().apply {
            setAcceptCookie(true)
            setAcceptThirdPartyCookies(webView, false)
        }

        swipe.setColorSchemeColors(ContextCompat.getColor(this, R.color.brand_primary))
        swipe.setOnRefreshListener { reload() }
        swipe.setOnChildScrollUpCallback { _, _ -> webView.scrollY > 0 }

        webView.webViewClient = object : WebViewClient() {

            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                return handleNavigation(request.url)
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                mainFrameError = false
            }

            override fun onPageFinished(view: WebView, url: String?) {
                swipe.isRefreshing = false
                keepSplash = false
                if (!mainFrameError) showOffline(false)
                syncNav(url)
                if (!firstLoadDone && !mainFrameError) {
                    firstLoadDone = true
                    maybeAskNotifications()
                } else if (!mainFrameError) {
                    ads.onPageChanged()
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) {
                    mainFrameError = true
                    showOffline(true, sslProblem = false)
                }
            }

            @SuppressLint("WebViewClientOnReceivedSslError")
            override fun onReceivedSslError(view: WebView, handler: SslErrorHandler, error: SslError) {
                handler.cancel() // never accept a bad certificate
                mainFrameError = true
                showOffline(true, sslProblem = true)
            }

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                rendererGone = true
                recreate() // rebuild the screen instead of crashing the app
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {

            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progress.setProgressCompat(newProgress, true)
                progress.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean = openFileChooser(callback, params)

            override fun onPermissionRequest(request: PermissionRequest) {
                request.deny() // no camera/mic access for web pages
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                callback?.invoke(origin, false, false)
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            startDownload(url, userAgent, contentDisposition, mimeType)
        }
    }

    private fun loadUrl(url: String) {
        if (!UrlPolicy.isInternal(url)) return
        lastRequestedUrl = url
        if (!isOnline()) {
            showOffline(true)
            return
        }
        webView.loadUrl(url)
    }

    private fun reload() {
        if (!isOnline()) {
            swipe.isRefreshing = false
            showOffline(true)
            return
        }
        if (webView.url.isNullOrEmpty()) webView.loadUrl(lastRequestedUrl) else webView.reload()
    }

    /** @return true when the WebView must NOT load the URL itself. */
    private fun handleNavigation(uri: Uri): Boolean {
        if (UrlPolicy.isInternal(uri)) return false
        when (uri.scheme?.lowercase()) {
            "https" -> openExternal(Intent(Intent.ACTION_VIEW, uri))
            "http" -> {
                val secure = uri.buildUpon().scheme("https").build()
                if (UrlPolicy.isInternal(secure)) loadUrl(secure.toString())
                else openExternal(Intent(Intent.ACTION_VIEW, uri))
            }
            "intent" -> openIntentUri(uri.toString())
            "mailto" -> openExternal(Intent(Intent.ACTION_SENDTO, uri))
            else -> if (UrlPolicy.isExternalScheme(uri)) openExternal(Intent(Intent.ACTION_VIEW, uri))
            // javascript:, file:, content:, data: and unknown schemes are silently blocked
        }
        return true
    }

    private fun openExternal(intent: Intent) {
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            toast(R.string.no_app_found)
        } catch (_: SecurityException) {
            toast(R.string.no_app_found)
        }
    }

    private fun openIntentUri(url: String) {
        val intent = try {
            Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
        } catch (_: URISyntaxException) {
            return
        }
        if (intent.`package` == packageName) return
        intent.addCategory(Intent.CATEGORY_BROWSABLE)
        intent.component = null
        intent.selector = null
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            val fallback = intent.getStringExtra("browser_fallback_url")?.let { Uri.parse(it) }
            when {
                fallback != null && "https".equals(fallback.scheme, true) ->
                    if (UrlPolicy.isInternal(fallback)) loadUrl(fallback.toString())
                    else openExternal(Intent(Intent.ACTION_VIEW, fallback))
                intent.`package`?.matches(PACKAGE_REGEX) == true ->
                    openExternal(Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=${intent.`package`}")))
                else -> toast(R.string.no_app_found)
            }
        } catch (_: SecurityException) {
            toast(R.string.no_app_found)
        }
    }

    private fun shareCurrentPage() {
        val url = webView.url?.takeIf { UrlPolicy.isInternal(it) } ?: BuildConfig.START_URL
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, url)
            .putExtra(Intent.EXTRA_SUBJECT, webView.title ?: getString(R.string.app_name))
        startActivity(Intent.createChooser(send, null))
    }

    // ---------------- Uploads ----------------

    private fun openFileChooser(
        callback: ValueCallback<Array<Uri>>,
        params: WebChromeClient.FileChooserParams
    ): Boolean {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = callback

        val content = params.createIntent().apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            }
        }
        val accept = params.acceptTypes.joinToString(",").lowercase()
        val extras = if (accept.isBlank() || accept.contains("image") || accept.contains("*/*")) {
            listOfNotNull(createCameraIntent())
        } else emptyList()

        val chooser = Intent.createChooser(content, getString(R.string.choose_file))
            .putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toTypedArray())

        return try {
            fileChooserLauncher.launch(chooser)
            true
        } catch (_: ActivityNotFoundException) {
            filePathCallback = null
            callback.onReceiveValue(null)
            true
        }
    }

    private fun createCameraIntent(): Intent? {
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        if (intent.resolveActivity(packageManager) == null) return null
        val dir = File(cacheDir, "camera").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // remove old captures
        val file = File(dir, "IMG_${System.currentTimeMillis()}.jpg")
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        cameraFile = file
        cameraUri = uri
        intent.putExtra(MediaStore.EXTRA_OUTPUT, uri)
        intent.clipData = ClipData.newRawUri("", uri)
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return intent
    }

    private fun handleFileResult(resultCode: Int, data: Intent?) {
        val cb = filePathCallback ?: return
        filePathCallback = null
        val result: Array<Uri>? = if (resultCode != RESULT_OK) null else {
            val clip = data?.clipData
            val single = data?.data
            val camera = cameraUri
            when {
                clip != null && clip.itemCount > 0 && clip.getItemAt(0).uri != camera ->
                    Array(clip.itemCount) { clip.getItemAt(it).uri }
                single != null -> arrayOf(single)
                camera != null && (cameraFile?.length() ?: 0L) > 0L -> arrayOf(camera)
                else -> null
            }
        }
        cb.onReceiveValue(result)
        cameraUri = null
        cameraFile = null
    }

    // ---------------- Downloads ----------------

    private fun startDownload(url: String, userAgent: String?, contentDisposition: String?, mimeType: String?) {
        val uri = Uri.parse(url)
        if (!"https".equals(uri.scheme, ignoreCase = true)) {
            toast(R.string.download_unsupported) // blob:, data:, http: are not downloaded
            return
        }
        val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
            .take(100)
            .ifBlank { "download" }

        val request = DownloadManager.Request(uri)
            .setTitle(fileName)
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        mimeType?.let { request.setMimeType(it) }
        userAgent?.let { request.addRequestHeader("User-Agent", it) }
        // Session cookies go ONLY to your own domains
        if (UrlPolicy.isInternal(uri)) {
            CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
        } else {
            request.setDestinationInExternalFilesDir(this, Environment.DIRECTORY_DOWNLOADS, fileName)
        }
        try {
            getSystemService(DownloadManager::class.java).enqueue(request)
            toast(R.string.download_started)
        } catch (_: Exception) {
            toast(R.string.download_failed)
        }
    }

    // ---------------- Offline ----------------

    private fun setupOffline() {
        findViewById<Button>(R.id.btn_retry).setOnClickListener {
            if (isOnline()) {
                showOffline(false)
                reload()
            } else toast(R.string.still_offline)
        }
        findViewById<Button>(R.id.btn_settings).setOnClickListener {
            val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
            } else Intent(Settings.ACTION_WIRELESS_SETTINGS)
            try { startActivity(intent) } catch (_: ActivityNotFoundException) { }
        }
    }

    private fun showOffline(show: Boolean, sslProblem: Boolean = false) {
        if (show) {
            keepSplash = false
            swipe.isRefreshing = false
            progress.visibility = View.GONE
            if (sslProblem) {
                offlineTitle.setText(R.string.ssl_title)
                offlineMessage.setText(R.string.ssl_message)
            } else {
                offlineTitle.setText(R.string.offline_title)
                offlineMessage.setText(R.string.offline_message)
            }
        }
        offlineView.isVisible = show
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    if (offlineView.isVisible && !isFinishing) {
                        showOffline(false)
                        reload()
                    }
                }
            }
        }
        try {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        } catch (_: Exception) { }
    }

    private fun unregisterNetworkCallback() {
        val cb = networkCallback ?: return
        try {
            getSystemService(ConnectivityManager::class.java)?.unregisterNetworkCallback(cb)
        } catch (_: Exception) { }
        networkCallback = null
    }

    // ---------------- Push ----------------

    private fun maybeAskNotifications() {
        if (!BuildConfig.FCM_ENABLED || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (Notifications.canPost(this) || prefs.getBoolean(KEY_ASKED_NOTIFY, false)) return
        if (isFinishing || isDestroyed) return

        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_notifications, null)
        view.findViewById<Button>(R.id.btn_allow).setOnClickListener {
            prefs.edit { putBoolean(KEY_ASKED_NOTIFY, true) }
            dialog.dismiss()
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        view.findViewById<Button>(R.id.btn_later).setOnClickListener {
            prefs.edit { putBoolean(KEY_ASKED_NOTIFY, true) }
            dialog.dismiss()
        }
        dialog.setContentView(view)
        dialog.show()
    }

    private fun subscribePush() {
        if (!BuildConfig.FCM_ENABLED || FirebaseApp.getApps(this).isEmpty()) return
        FirebaseMessaging.getInstance().subscribeToTopic(PUSH_TOPIC)
    }

    // ---------------- Intents & lifecycle ----------------

    private fun urlFromIntent(intent: Intent?): String? {
        intent ?: return null
        val candidate = intent.getStringExtra(Notifications.EXTRA_URL) ?: intent.dataString
        return candidate?.takeIf { UrlPolicy.isInternal(it) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        urlFromIntent(intent)?.let { loadUrl(it) }
    }

    override fun onStart() {
        super.onStart()
        registerNetworkCallback()
    }

    override fun onStop() {
        unregisterNetworkCallback()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
        ads.resume()
        backCallback.isEnabled = true
    }

    override fun onPause() {
        webView.onPause()
        ads.pause()
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!rendererGone) webView.saveState(outState)
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        ads.destroy()
        runCatching {
            (webView.parent as? ViewGroup)?.removeView(webView)
            webView.destroy()
        }
        super.onDestroy()
    }

    private fun toast(res: Int) = Toast.makeText(this, res, Toast.LENGTH_SHORT).show()

    companion object {
        private const val SPLASH_MAX_MS = 2500L
        private const val KEY_ASKED_NOTIFY = "asked_notifications"
        private const val PUSH_TOPIC = "all"
        private val PACKAGE_REGEX = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
    }
}
