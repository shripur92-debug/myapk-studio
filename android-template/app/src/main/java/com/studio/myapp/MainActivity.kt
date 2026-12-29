package com.studio.myapp

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.MediaStore
import android.util.Base64
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.JsResult
import android.webkit.MimeTypeMap
import android.webkit.PermissionRequest
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import androidx.webkit.WebViewAssetLoader
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var rootContainer: LinearLayout
    private lateinit var statusBarScrim: View
    private lateinit var navBarScrim: View
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var webView: WebView
    private lateinit var pageProgress: ProgressBar
    private lateinit var errorOverlay: LinearLayout
    private lateinit var errorTitle: TextView
    private lateinit var errorSubtitle: TextView
    private lateinit var retryButton: Button
    private lateinit var splashOverlay: LinearLayout
    private lateinit var splashLogo: ImageView
    private lateinit var splashAppName: TextView
    private lateinit var splashTagline: TextView
    private lateinit var splashSpinner: ProgressBar

    private lateinit var appConfig: AppConfig
    private lateinit var rawConfigJson: String
    private var assetLoader: WebViewAssetLoader? = null

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraOutputUri: Uri? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null
    private var pendingGeoOrigin: String? = null
    private var pendingPermissionRequest: PermissionRequest? = null
    private var pendingLegacyDownload: PendingDownload? = null

    private var lastBackPressTime = 0L
    private var splashDismissed = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val localAppOrigin = "https://appassets.androidplatform.net"
    private val localStartUrl = "$localAppOrigin/assets/www/index.html"

    data class PendingDownload(
        val data: ByteArray,
        val fileName: String,
        val mimeType: String
    )

    data class AppConfig(
        val appName: String,
        val sourceMode: String,
        val sourceUrl: String,
        val entryFile: String,
        val primaryColor: Int,
        val statusBarColor: Int,
        val navigationBarColor: Int,
        val lightStatusIcons: Boolean,
        val splashEnabled: Boolean,
        val splashBgColor: Int,
        val splashTextColor: Int,
        val splashTagline: String,
        val splashDurationMs: Long,
        val orientation: String,
        val fullscreen: Boolean,
        val keepScreenOn: Boolean,
        val pullToRefresh: Boolean,
        val pinchToZoom: Boolean,
        val javascriptEnabled: Boolean,
        val domStorageEnabled: Boolean,
        val fileAccessEnabled: Boolean,
        val openExternalLinks: Boolean,
        val doubleTapBackToExit: Boolean,
        val offlineOnly: Boolean,
        val permCamera: Boolean,
        val permMicrophone: Boolean,
        val permStorage: Boolean,
        val permLocation: Boolean,
        val permVibration: Boolean
    )

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val callback = filePathCallback
        filePathCallback = null
        if (callback == null) return@registerForActivityResult

        val uris = mutableListOf<Uri>()
        if (result.resultCode == Activity.RESULT_OK) {
            val data = result.data
            when {
                data?.clipData != null -> {
                    val clip = data.clipData!!
                    for (i in 0 until clip.itemCount) {
                        clip.getItemAt(i).uri?.let { uris.add(it) }
                    }
                }
                data?.data != null -> {
                    data.data?.let { uris.add(it) }
                }
                cameraOutputUri != null -> {
                    uris.add(cameraOutputUri!!)
                }
            }
        }
        callback.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
        cameraOutputUri = null
    }

    private val runtimePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        // Handle pending geolocation callback
        pendingGeoCallback?.let { cb ->
            val granted = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
            cb.invoke(pendingGeoOrigin, granted, false)
            pendingGeoCallback = null
            pendingGeoOrigin = null
        }

        // Handle pending WebRTC / getUserMedia permission request
        pendingPermissionRequest?.let { req ->
            val allowed = mutableListOf<String>()
            req.resources.forEach { res ->
                when (res) {
                    PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                        if (appConfig.permCamera && hasPermission(Manifest.permission.CAMERA)) {
                            allowed.add(res)
                        }
                    }
                    PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                        if (appConfig.permMicrophone && hasPermission(Manifest.permission.RECORD_AUDIO)) {
                            allowed.add(res)
                        }
                    }
                }
            }
            if (allowed.isNotEmpty()) {
                req.grant(allowed.toTypedArray())
            } else {
                req.deny()
            }
            pendingPermissionRequest = null
        }

        // Handle pending legacy storage download (API 24-28)
        pendingLegacyDownload?.let { dl ->
            pendingLegacyDownload = null
            if (grants[Manifest.permission.WRITE_EXTERNAL_STORAGE] == true) {
                writeToLegacyDownloads(dl.data, dl.fileName, dl.mimeType)
            } else {
                showToast("Storage permission denied. Cannot save file.")
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        rawConfigJson = loadRawConfig()
        appConfig = parseConfig(rawConfigJson)

        applyOrientation()
        if (appConfig.keepScreenOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)

        bindViews()
        applyWindowStyling()
        setupSplash()
        setupWebView()
        setupBackNavigation()

        retryButton.setOnClickListener {
            errorOverlay.visibility = View.GONE
            loadStartTarget()
        }

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState)
            hideSplashImmediately()
        } else {
            loadStartTarget()
        }
    }

    private fun bindViews() {
        rootContainer = findViewById(R.id.rootContainer)
        statusBarScrim = findViewById(R.id.statusBarScrim)
        navBarScrim = findViewById(R.id.navBarScrim)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        webView = findViewById(R.id.webView)
        pageProgress = findViewById(R.id.pageProgress)
        errorOverlay = findViewById(R.id.errorOverlay)
        errorTitle = findViewById(R.id.errorTitle)
        errorSubtitle = findViewById(R.id.errorSubtitle)
        retryButton = findViewById(R.id.retryButton)
        splashOverlay = findViewById(R.id.splashOverlay)
        splashLogo = findViewById(R.id.splashLogo)
        splashAppName = findViewById(R.id.splashAppName)
        splashTagline = findViewById(R.id.splashTagline)
        splashSpinner = findViewById(R.id.splashSpinner)
    }

    private fun loadRawConfig(): String {
        return try {
            assets.open("app-config.json").bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        } catch (_: Exception) {
            "{}"
        }
    }

    private fun parseConfig(raw: String): AppConfig {
        val root = try {
            JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }

        val source = root.optJSONObject("source") ?: JSONObject()
        val theme = root.optJSONObject("theme") ?: JSONObject()
        val splash = root.optJSONObject("splash") ?: JSONObject()
        val display = root.optJSONObject("display") ?: JSONObject()
        val perms = root.optJSONObject("permissions") ?: JSONObject()

        val fallbackAppName = getString(R.string.app_name)
        val rawStatusIcons = theme.optString("statusBarIcons", "light").lowercase(Locale.US)

        return AppConfig(
            appName = root.optString("appName", fallbackAppName).ifBlank { fallbackAppName },
            sourceMode = source.optString("mode", "html").lowercase(Locale.US),
            sourceUrl = source.optString("url", "").trim(),
            entryFile = source.optString("entryFile", "index.html").trim().ifBlank { "index.html" },
            primaryColor = parseColorSafe(theme.optString("primaryColor", "#6366F1"), Color.parseColor("#6366F1")),
            statusBarColor = parseColorSafe(theme.optString("statusBarColor", "#0F172A"), Color.parseColor("#0F172A")),
            navigationBarColor = parseColorSafe(theme.optString("navigationBarColor", "#0F172A"), Color.parseColor("#0F172A")),
            lightStatusIcons = rawStatusIcons == "dark",
            splashEnabled = splash.optBoolean("enabled", true),
            splashBgColor = parseColorSafe(splash.optString("bgColor", "#0F172A"), Color.parseColor("#0F172A")),
            splashTextColor = parseColorSafe(splash.optString("textColor", "#F8FAFC"), Color.parseColor("#F8FAFC")),
            splashTagline = splash.optString("tagline", ""),
            splashDurationMs = splash.optLong("durationMs", 1500L).coerceIn(500L, 4000L),
            orientation = display.optString("orientation", "portrait").lowercase(Locale.US),
            fullscreen = display.optBoolean("fullscreen", false),
            keepScreenOn = display.optBoolean("keepScreenOn", false),
            pullToRefresh = display.optBoolean("pullToRefresh", true),
            pinchToZoom = display.optBoolean("pinchToZoom", false),
            javascriptEnabled = display.optBoolean("javascriptEnabled", true),
            domStorageEnabled = display.optBoolean("domStorageEnabled", true),
            fileAccessEnabled = display.optBoolean("fileAccessEnabled", true),
            openExternalLinks = display.optBoolean("openExternalLinks", true),
            doubleTapBackToExit = display.optBoolean("doubleTapBackToExit", true),
            offlineOnly = perms.optBoolean("offlineOnly", true),
            permCamera = perms.optBoolean("camera", false),
            permMicrophone = perms.optBoolean("microphone", false),
            permStorage = perms.optBoolean("storage", true),
            permLocation = perms.optBoolean("location", false),
            permVibration = perms.optBoolean("vibration", true)
        )
    }

    private fun parseColorSafe(value: String, fallback: Int): Int {
        return try {
            Color.parseColor(value.trim())
        } catch (_: Exception) {
            fallback
        }
    }

    private fun applyOrientation() {
        requestedOrientation = when (appConfig.orientation) {
            "portrait" -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            "landscape" -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    @Suppress("DEPRECATION")
    private fun applyWindowStyling() {
        rootContainer.setBackgroundColor(appConfig.statusBarColor)
        statusBarScrim.setBackgroundColor(appConfig.statusBarColor)
        navBarScrim.setBackgroundColor(appConfig.navigationBarColor)
        errorOverlay.setBackgroundColor(appConfig.splashBgColor)
        errorTitle.setTextColor(appConfig.splashTextColor)
        errorSubtitle.setTextColor(appConfig.splashTextColor)
        retryButton.backgroundTintList = android.content.res.ColorStateList.valueOf(appConfig.primaryColor)

        window.statusBarColor = appConfig.statusBarColor
        window.navigationBarColor = appConfig.navigationBarColor

        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.isAppearanceLightStatusBars = appConfig.lightStatusIcons
        controller.isAppearanceLightNavigationBars = isColorLight(appConfig.navigationBarColor)

        if (appConfig.fullscreen) {
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller.show(WindowInsetsCompat.Type.systemBars())
        }

        ViewCompat.setOnApplyWindowInsetsListener(rootContainer) { _, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val topHeight = if (appConfig.fullscreen) 0 else systemBars.top
            val bottomHeight = if (appConfig.fullscreen) {
                ime.bottom
            } else {
                maxOf(systemBars.bottom, ime.bottom)
            }

            statusBarScrim.layoutParams = statusBarScrim.layoutParams.apply {
                height = topHeight
            }
            navBarScrim.layoutParams = navBarScrim.layoutParams.apply {
                height = if (ime.bottom > systemBars.bottom) ime.bottom else if (appConfig.fullscreen) 0 else systemBars.bottom
            }
            rootContainer.setPadding(
                if (appConfig.fullscreen) 0 else systemBars.left,
                0,
                if (appConfig.fullscreen) 0 else systemBars.right,
                0
            )
            // Keep bottom scrim colored matching navigation bar when keyboard closed
            if (ime.bottom > systemBars.bottom) {
                navBarScrim.setBackgroundColor(appConfig.splashBgColor)
            } else {
                navBarScrim.setBackgroundColor(appConfig.navigationBarColor)
            }
            insets
        }
    }

    private fun isColorLight(color: Int): Boolean {
        val luminance = (0.299 * Color.red(color) + 0.587 * Color.green(color) + 0.114 * Color.blue(color)) / 255.0
        return luminance > 0.58
    }

    private fun setupSplash() {
        if (!appConfig.splashEnabled) {
            splashDismissed = true
            splashOverlay.visibility = View.GONE
            return
        }

        splashOverlay.setBackgroundColor(appConfig.splashBgColor)
        splashAppName.text = appConfig.appName
        splashAppName.setTextColor(appConfig.splashTextColor)
        splashTagline.setTextColor(appConfig.splashTextColor)

        if (appConfig.splashTagline.isBlank()) {
            splashTagline.visibility = View.GONE
        } else {
            splashTagline.text = appConfig.splashTagline
            splashTagline.visibility = View.VISIBLE
        }

        splashSpinner.indeterminateTintList =
            android.content.res.ColorStateList.valueOf(appConfig.primaryColor)

        splashOverlay.alpha = 1f
        splashOverlay.visibility = View.VISIBLE

        mainHandler.postDelayed({
            fadeOutSplash()
        }, appConfig.splashDurationMs)
    }

    private fun fadeOutSplash() {
        if (splashDismissed) return
        splashDismissed = true
        splashOverlay.animate()
            .alpha(0f)
            .setDuration(280L)
            .withEndAction {
                splashOverlay.visibility = View.GONE
            }
            .start()
    }

    private fun hideSplashImmediately() {
        splashDismissed = true
        splashOverlay.visibility = View.GONE
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        swipeRefresh.isEnabled = appConfig.pullToRefresh
        swipeRefresh.setColorSchemeColors(appConfig.primaryColor)
        swipeRefresh.setProgressBackgroundColorSchemeColor(appConfig.statusBarColor)
        swipeRefresh.setOnChildScrollUpCallback { _, _ ->
            webView.scrollY > 0
        }
        swipeRefresh.setOnRefreshListener {
            errorOverlay.visibility = View.GONE
            webView.reload()
        }

        pageProgress.progressTintList = android.content.res.ColorStateList.valueOf(appConfig.primaryColor)

        val settings = webView.settings
        settings.javaScriptEnabled = appConfig.javascriptEnabled
        settings.domStorageEnabled = appConfig.domStorageEnabled
        settings.databaseEnabled = appConfig.domStorageEnabled
        settings.allowFileAccess = appConfig.fileAccessEnabled
        settings.allowContentAccess = appConfig.fileAccessEnabled
        settings.useWideViewPort = true
        settings.loadWithOverviewMode = true
        settings.setSupportZoom(appConfig.pinchToZoom)
        settings.builtInZoomControls = appConfig.pinchToZoom
        settings.displayZoomControls = false
        settings.mediaPlaybackRequiresUserGesture = false
        settings.javaScriptCanOpenWindowsAutomatically = true
        settings.setSupportMultipleWindows(false)
        settings.cacheMode = if (appConfig.offlineOnly && appConfig.sourceMode != "url") {
            WebSettings.LOAD_CACHE_ELSE_NETWORK
        } else {
            WebSettings.LOAD_DEFAULT
        }
        settings.mixedContentMode = if (appConfig.offlineOnly) {
            WebSettings.MIXED_CONTENT_NEVER_ALLOW
        } else {
            WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        if (!appConfig.offlineOnly) {
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        }

        val bridge = AndroidBridge()
        webView.addJavascriptInterface(bridge, "MyAPKBridge")
        webView.addJavascriptInterface(bridge, "AndroidDownloader")

        webView.setBackgroundColor(appConfig.splashBgColor)
        webView.webViewClient = createWebViewClient()
        webView.webChromeClient = createWebChromeClient()
        webView.setDownloadListener { url, userAgent, contentDisposition, mimetype, _ ->
            handleDownload(url, userAgent, contentDisposition, mimetype)
        }
    }

    private fun createWebViewClient(): WebViewClient {
        val baseHost = if (appConfig.sourceMode == "url" && appConfig.sourceUrl.isNotBlank()) {
            Uri.parse(appConfig.sourceUrl).host?.lowercase(Locale.US)
        } else {
            null
        }

        return object : WebViewClient() {
            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val uri = request?.url ?: return null
                if (uri.host == "appassets.androidplatform.net") {
                    return assetLoader?.shouldInterceptRequest(uri)
                }
                if (appConfig.offlineOnly && appConfig.sourceMode != "url") {
                    val scheme = uri.scheme?.lowercase(Locale.US)
                    if (scheme == "http" || scheme == "https") {
                        return WebResourceResponse(
                            "text/plain",
                            "utf-8",
                            403,
                            "Offline Mode",
                            emptyMap(),
                            ByteArrayInputStream(ByteArray(0))
                        )
                    }
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val uri = request?.url ?: return false
                val scheme = uri.scheme?.lowercase(Locale.US) ?: ""

                // Handle non-web system schemes cleanly
                if (scheme in setOf("tel", "mailto", "sms", "geo", "market", "whatsapp", "intent")) {
                    return openExternalIntent(uri)
                }

                // Always keep local asset app pages inside the WebView
                if (uri.host == "appassets.androidplatform.net" || scheme == "file" || scheme == "data" || scheme == "blob") {
                    return false
                }

                // Handle HTTP/HTTPS links
                if (scheme == "http" || scheme == "https") {
                    if (appConfig.offlineOnly && appConfig.sourceMode != "url") {
                        if (appConfig.openExternalLinks) {
                            return openExternalIntent(uri)
                        }
                        showToast("Blocked: App is running in 100% Offline Mode")
                        return true
                    }

                    if (appConfig.openExternalLinks) {
                        val targetHost = uri.host?.lowercase(Locale.US)
                        val isSameSite = baseHost != null && targetHost != null &&
                            (targetHost == baseHost || targetHost.endsWith(".$baseHost"))
                        if (!isSameSite) {
                            return openExternalIntent(uri)
                        }
                    }
                }

                return false
            }

            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                errorOverlay.visibility = View.GONE
                if (appConfig.sourceMode == "url") {
                    pageProgress.visibility = View.VISIBLE
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                swipeRefresh.isRefreshing = false
                pageProgress.visibility = View.GONE
                if (appConfig.javascriptEnabled) {
                    injectDownloadBridgeScript(view)
                }
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                super.onReceivedError(view, request, error)
                if (request?.isForMainFrame == true) {
                    swipeRefresh.isRefreshing = false
                    pageProgress.visibility = View.GONE
                    errorTitle.text = if (appConfig.offlineOnly && appConfig.sourceMode == "url") {
                        "Offline Mode Enabled"
                    } else {
                        "Unable to Load Page"
                    }
                    errorSubtitle.text = error?.description?.toString()
                        ?.ifBlank { "Check your internet connection and tap retry." }
                        ?: "Check your internet connection and tap retry."
                    errorOverlay.visibility = View.VISIBLE
                }
            }
        }
    }

    private fun createWebChromeClient(): WebChromeClient {
        return object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (appConfig.sourceMode == "url") {
                    pageProgress.progress = newProgress
                    pageProgress.visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }

            override fun onJsAlert(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                if (isFinishing || isDestroyed) {
                    result?.cancel()
                    return true
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(appConfig.appName)
                    .setMessage(message ?: "")
                    .setPositiveButton("OK") { _, _ -> result?.confirm() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onJsConfirm(
                view: WebView?,
                url: String?,
                message: String?,
                result: JsResult?
            ): Boolean {
                if (isFinishing || isDestroyed) {
                    result?.cancel()
                    return true
                }
                AlertDialog.Builder(this@MainActivity)
                    .setTitle(appConfig.appName)
                    .setMessage(message ?: "")
                    .setPositiveButton("OK") { _, _ -> result?.confirm() }
                    .setNegativeButton("Cancel") { _, _ -> result?.cancel() }
                    .setOnCancelListener { result?.cancel() }
                    .show()
                return true
            }

            override fun onShowFileChooser(
                webView: WebView?,
                callback: ValueCallback<Array<Uri>>?,
                params: FileChooserParams?
            ): Boolean {
                if (!appConfig.fileAccessEnabled) {
                    callback?.onReceiveValue(null)
                    return false
                }
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback

                val acceptTypes = params?.acceptTypes?.filter { it.isNotBlank() } ?: emptyList()
                val allowMultiple = params?.mode == FileChooserParams.MODE_OPEN_MULTIPLE

                val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = if (acceptTypes.size == 1 && acceptTypes[0].contains("/")) {
                        acceptTypes[0]
                    } else {
                        "*/*"
                    }
                    if (acceptTypes.size > 1) {
                        val validTypes = acceptTypes.filter { it.contains("/") }.toTypedArray()
                        if (validTypes.isNotEmpty()) {
                            putExtra(Intent.EXTRA_MIME_TYPES, validTypes)
                        }
                    }
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, allowMultiple)
                }

                val extraIntents = mutableListOf<Intent>()
                val wantsImage = acceptTypes.isEmpty() || acceptTypes.any {
                    it.contains("image") || it.contains("*/*")
                }
                if (wantsImage && appConfig.permCamera && hasPermission(Manifest.permission.CAMERA)) {
                    createCameraCaptureIntent()?.let { extraIntents.add(it) }
                }

                val chooser = Intent.createChooser(contentIntent, "Select File")
                if (extraIntents.isNotEmpty()) {
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extraIntents.toTypedArray())
                }

                return try {
                    fileChooserLauncher.launch(chooser)
                    true
                } catch (_: Exception) {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = null
                    false
                }
            }

            override fun onPermissionRequest(request: PermissionRequest?) {
                if (request == null) return
                val neededAndroidPerms = mutableListOf<String>()
                val directGrants = mutableListOf<String>()

                request.resources.forEach { res ->
                    when (res) {
                        PermissionRequest.RESOURCE_VIDEO_CAPTURE -> {
                            if (appConfig.permCamera) {
                                if (hasPermission(Manifest.permission.CAMERA)) {
                                    directGrants.add(res)
                                } else {
                                    neededAndroidPerms.add(Manifest.permission.CAMERA)
                                }
                            }
                        }
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE -> {
                            if (appConfig.permMicrophone) {
                                if (hasPermission(Manifest.permission.RECORD_AUDIO)) {
                                    directGrants.add(res)
                                } else {
                                    neededAndroidPerms.add(Manifest.permission.RECORD_AUDIO)
                                }
                            }
                        }
                    }
                }

                if (neededAndroidPerms.isNotEmpty()) {
                    pendingPermissionRequest = request
                    runtimePermissionLauncher.launch(neededAndroidPerms.distinct().toTypedArray())
                } else if (directGrants.isNotEmpty()) {
                    request.grant(directGrants.toTypedArray())
                } else {
                    request.deny()
                }
            }

            override fun onGeolocationPermissionsShowPrompt(
                origin: String?,
                callback: GeolocationPermissions.Callback?
            ) {
                if (callback == null || !appConfig.permLocation) {
                    callback?.invoke(origin, false, false)
                    return
                }
                if (hasPermission(Manifest.permission.ACCESS_FINE_LOCATION) ||
                    hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION)
                ) {
                    callback.invoke(origin, true, false)
                } else {
                    pendingGeoOrigin = origin
                    pendingGeoCallback = callback
                    runtimePermissionLauncher.launch(
                        arrayOf(
                            Manifest.permission.ACCESS_FINE_LOCATION,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        )
                    )
                }
            }
        }
    }

    private fun createCameraCaptureIntent(): Intent? {
        return try {
            val cacheDir = File(cacheDir, "camera").apply { mkdirs() }
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val photoFile = File(cacheDir, "IMG_$stamp.jpg")
            val uri = FileProvider.getUriForFile(
                this,
                "${packageName}.fileprovider",
                photoFile
            )
            cameraOutputUri = uri
            Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadStartTarget() {
        val target = if (appConfig.sourceMode == "url" && appConfig.sourceUrl.isNotBlank()) {
            val normalized = if (appConfig.sourceUrl.startsWith("http://") || appConfig.sourceUrl.startsWith("https://")) {
                appConfig.sourceUrl
            } else {
                "https://${appConfig.sourceUrl}"
            }
            normalized
        } else {
            val entry = appConfig.entryFile.trimStart('/')
            "$localAppOrigin/assets/www/$entry"
        }
        webView.loadUrl(target)
    }

    private fun openExternalIntent(uri: Uri): Boolean {
        return try {
            val intent = if (uri.scheme.equals("intent", ignoreCase = true)) {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            showToast("No app found to open this link")
            true
        } catch (_: Exception) {
            true
        }
    }

    private fun injectDownloadBridgeScript(view: WebView?) {
        val js = """
            (function() {
              if (window.__myApkDownloadHooked) return;
              window.__myApkDownloadHooked = true;
              document.addEventListener('click', function(ev) {
                var el = ev.target;
                while (el && el.tagName !== 'A') el = el.parentElement;
                if (!el) return;
                var href = el.getAttribute('href') || el.href || '';
                var dlAttr = el.getAttribute('download');
                if (dlAttr === null && !href.startsWith('blob:') && !href.startsWith('data:')) return;
                var fileName = (dlAttr && dlAttr.trim()) ? dlAttr.trim() : '';
                if (href.startsWith('blob:')) {
                  ev.preventDefault();
                  fetch(href).then(function(r) { return r.blob(); }).then(function(blob) {
                    var reader = new FileReader();
                    reader.onloadend = function() {
                      if (window.MyAPKBridge && typeof reader.result === 'string') {
                        window.MyAPKBridge.saveBase64File(reader.result, fileName || ('download_' + Date.now()), blob.type || 'application/octet-stream');
                      }
                    };
                    reader.readAsDataURL(blob);
                  }).catch(function(err) {
                    if (window.MyAPKBridge) window.MyAPKBridge.showToast('Download failed: ' + err);
                  });
                } else if (href.startsWith('data:') && dlAttr !== null) {
                  ev.preventDefault();
                  var mimeMatch = href.match(/^data:([^;,]+)/);
                  var mime = mimeMatch ? mimeMatch[1] : 'application/octet-stream';
                  if (window.MyAPKBridge) {
                    window.MyAPKBridge.saveBase64File(href, fileName || ('download_' + Date.now()), mime);
                  }
                }
              }, true);
            })();
        """.trimIndent()
        view?.evaluateJavascript(js, null)
    }

    private fun handleDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String
    ) {
        val guessedName = URLUtil.guessFileName(url, contentDisposition, mimeType)

        when {
            url.startsWith("data:", ignoreCase = true) -> {
                saveDataUrl(url, guessedName, mimeType)
            }
            url.startsWith("blob:", ignoreCase = true) -> {
                val escapedUrl = JSONObject.quote(url)
                val escapedName = JSONObject.quote(guessedName)
                val escapedMime = JSONObject.quote(mimeType)
                val js = """
                    (function() {
                      fetch($escapedUrl).then(function(r) { return r.blob(); }).then(function(blob) {
                        var reader = new FileReader();
                        reader.onloadend = function() {
                          if (window.MyAPKBridge && typeof reader.result === 'string') {
                            window.MyAPKBridge.saveBase64File(reader.result, $escapedName, blob.type || $escapedMime);
                          }
                        };
                        reader.readAsDataURL(blob);
                      }).catch(function(err) {
                        if (window.MyAPKBridge) window.MyAPKBridge.showToast('Blob download failed');
                      });
                    })();
                """.trimIndent()
                webView.evaluateJavascript(js, null)
            }
            url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true) -> {
                enqueueSystemDownload(url, userAgent, contentDisposition, mimeType, guessedName)
            }
            else -> {
                showToast("Unsupported download link")
            }
        }
    }

    private fun enqueueSystemDownload(
        url: String,
        userAgent: String,
        contentDisposition: String,
        mimeType: String,
        fileName: String
    ) {
        if (appConfig.offlineOnly) {
            showToast("Cannot download remote file in 100% Offline Mode")
            return
        }
        try {
            val request = DownloadManager.Request(Uri.parse(url)).apply {
                setMimeType(mimeType.ifBlank { null })
                val cookies = CookieManager.getInstance().getCookie(url)
                if (!cookies.isNullOrBlank()) {
                    addRequestHeader("cookie", cookies)
                }
                addRequestHeader("User-Agent", userAgent)
                setDescription("Downloading file...")
                setTitle(sanitizeFileName(fileName, "download"))
                setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    sanitizeFileName(fileName, "download")
                )
            }
            val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
            dm.enqueue(request)
            showToast("Downloading $fileName...")
        } catch (_: Exception) {
            showToast("Unable to start download")
        }
    }

    private fun saveDataUrl(dataUrl: String, requestedName: String, fallbackMime: String) {
        try {
            val commaIndex = dataUrl.indexOf(',')
            if (commaIndex == -1) {
                showToast("Invalid download data")
                return
            }
            val header = dataUrl.substring(5, commaIndex)
            val payload = dataUrl.substring(commaIndex + 1)
            val isBase64 = header.contains(";base64", ignoreCase = true)
            val extractedMime = header.substringBefore(';').trim().ifBlank {
                fallbackMime.ifBlank { "application/octet-stream" }
            }
            val bytes = if (isBase64) {
                Base64.decode(payload, Base64.DEFAULT)
            } else {
                URLDecoder.decode(payload, StandardCharsets.UTF_8.name()).toByteArray(StandardCharsets.UTF_8)
            }
            val finalName = ensureExtension(sanitizeFileName(requestedName, "download"), extractedMime)
            saveBytesToDownloads(bytes, finalName, extractedMime)
        } catch (_: Exception) {
            showToast("Failed to save file")
        }
    }

    private fun saveBytesToDownloads(bytes: ByteArray, fileName: String, mimeType: String) {
        val safeName = ensureExtension(sanitizeFileName(fileName, "download"), mimeType)
        val safeMime = mimeType.ifBlank { "application/octet-stream" }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, safeMime)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: throw IllegalStateException("MediaStore insert failed")
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(bytes)
                    out.flush()
                }
                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                showToast("Saved to Downloads/$safeName")
            } catch (_: Exception) {
                showToast("Could not save $safeName")
            }
        } else {
            if (hasPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                writeToLegacyDownloads(bytes, safeName, safeMime)
            } else {
                pendingLegacyDownload = PendingDownload(bytes, safeName, safeMime)
                runtimePermissionLauncher.launch(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE))
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun writeToLegacyDownloads(bytes: ByteArray, fileName: String, mimeType: String) {
        try {
            val downloadsDir =
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            if (!downloadsDir.exists()) downloadsDir.mkdirs()

            var target = File(downloadsDir, fileName)
            val base = fileName.substringBeforeLast('.', fileName)
            val ext = if (fileName.contains('.')) ".${fileName.substringAfterLast('.')}" else ""
            var counter = 1
            while (target.exists()) {
                target = File(downloadsDir, "$base ($counter)$ext")
                counter++
            }
            FileOutputStream(target).use { out ->
                out.write(bytes)
                out.flush()
            }
            MediaScannerConnection.scanFile(
                this,
                arrayOf(target.absolutePath),
                arrayOf(mimeType),
                null
            )
            showToast("Saved to Downloads/${target.name}")
        } catch (_: Exception) {
            showToast("Could not save $fileName")
        }
    }

    private fun sanitizeFileName(raw: String, fallback: String): String {
        val cleaned = raw
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .trim()
            .trim('.')
        return if (cleaned.isBlank()) fallback else cleaned.take(120)
    }

    private fun ensureExtension(name: String, mimeType: String): String {
        if (name.contains('.') && name.substringAfterLast('.').length in 1..6) {
            return name
        }
        val ext = when (mimeType.lowercase(Locale.US)) {
            "image/png" -> "png"
            "image/jpeg", "image/jpg" -> "jpg"
            "image/webp" -> "webp"
            "application/pdf" -> "pdf"
            "text/plain" -> "txt"
            "text/csv" -> "csv"
            "application/json" -> "json"
            "application/zip" -> "zip"
            else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType)
        }
        return if (!ext.isNullOrBlank()) "$name.$ext" else name
    }

    private fun hasPermission(permission: String): Boolean {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun showToast(message: String) {
        mainHandler.post {
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    webView.goBack()
                    return
                }
                if (appConfig.doubleTapBackToExit) {
                    val now = System.currentTimeMillis()
                    if (now - lastBackPressTime < 2000L) {
                        finish()
                    } else {
                        lastBackPressTime = now
                        showToast("Press back again to exit")
                    }
                } else {
                    finish()
                }
            }
        })
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun saveBase64File(base64Data: String, fileName: String, mimeType: String) {
            mainHandler.post {
                if (base64Data.startsWith("data:", ignoreCase = true)) {
                    saveDataUrl(base64Data, fileName, mimeType)
                } else {
                    try {
                        val bytes = Base64.decode(base64Data, Base64.DEFAULT)
                        saveBytesToDownloads(bytes, fileName, mimeType)
                    } catch (_: Exception) {
                        showToast("Failed to decode file data")
                    }
                }
            }
        }

        @JavascriptInterface
        fun saveTextFile(text: String, fileName: String, mimeType: String) {
            mainHandler.post {
                val bytes = text.toByteArray(StandardCharsets.UTF_8)
                saveBytesToDownloads(bytes, fileName, mimeType.ifBlank { "text/plain" })
            }
        }

        @JavascriptInterface
        fun showToast(message: String) {
            this@MainActivity.showToast(message)
        }

        @JavascriptInterface
        fun vibrate(durationMs: Long) {
            if (!appConfig.permVibration) return
            val ms = durationMs.coerceIn(10L, 1000L)
            mainHandler.post {
                try {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                        vm.defaultVibrator.vibrate(
                            VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE)
                        )
                    } else {
                        @Suppress("DEPRECATION")
                        val v = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE))
                        } else {
                            @Suppress("DEPRECATION")
                            v.vibrate(ms)
                        }
                    }
                } catch (_: Exception) {
                    // Ignore vibration hardware errors
                }
            }
        }

        @JavascriptInterface
        fun getAppConfig(): String = rawConfigJson
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        webView.saveState(outState)
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onPause() {
        webView.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        filePathCallback?.onReceiveValue(null)
        filePathCallback = null
        webView.destroy()
        super.onDestroy()
    }
}
