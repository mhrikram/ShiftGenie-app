package com.shiftgenie.app

import android.Manifest
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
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
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.facebook.ads.Ad
import com.facebook.ads.AdError
import com.facebook.ads.AdListener
import com.facebook.ads.AdSize
import com.facebook.ads.AdView as MetaAdView
import com.facebook.ads.AudienceNetworkAds
import com.google.android.gms.ads.AdListener as AdMobListener
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdView as AdMobAdView
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ShiftGenie — native WebView wrapper for https://shiftgenie.sunglobe.co.uk/
 * All ShiftGenie features (timer, history, invoices, photo import, downloads,
 * login / email verification) run on the live site inside this WebView.
 * Nothing is re-implemented natively.
 *
 * v1.0.1 fixes (the v1.0.0 app would not open after install on the owner's
 * phone and its logo looked scratched):
 *  1. Splash: the windowSplashScreenAnimatedIcon legacy PNG is gone
 *     (themes.xml) and the activity now switches to the normal theme
 *     before super.onCreate(). The launcher icon is an adaptive icon
 *     (mipmap-anydpi-v26) so Android 12+ no longer circle-crops a
 *     full-bleed square PNG.
 *  2. Ads are initialised LAZILY, off the launch path — first page load
 *     (or 4s after launch as a backstop) — each SDK in its own try/catch.
 *     An ad SDK failure can never kill onCreate any more.
 *  3. A failed page load now shows a native retry screen instead of a
 *     blank dead screen.
 *  4. minSdk 21 (Android 5.0 Lollipop): minSdk 19 was tried first, but the
 *     build's manifest merger rejected it — androidx.appcompat:appcompat
 *     1.7.0 (appcompat-resources) declares minSdk 21, so 21 is the floor
 *     any current AppCompat version allows. Every API-24+ call is still
 *     guarded with a Build.VERSION.SDK_INT check (see the N guards below).
 *
 * ADS — SWAP THESE THREE IDs LATER (user will send the real ones):
 *   1. AdMob App ID      -> AndroidManifest.xml  (meta-data APPLICATION_ID)
 *   2. ADMOB_BANNER_UNIT_ID below  -> real AdMob banner unit ID
 *   3. META_PLACEMENT_ID below      -> real Meta Audience Network banner placement ID
 * Everything below is a TEST ID only. Real ads are NOT live in this build.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        const val SITE_URL = "https://shiftgenie.sunglobe.co.uk/"

        // --- AD IDS: TEST ONLY. Replace with the real IDs when the owner sends them. ---
        // AdMob banner unit ID (the App ID lives in AndroidManifest.xml).
        const val ADMOB_BANNER_UNIT_ID = "ca-app-pub-3940256099942544/6300978111" // Google test banner
        // Meta Audience Network banner placement ID (Meta's documented test placement).
        const val META_PLACEMENT_ID = "123456789012345_123456789012345" // Meta test placement
    }

    private lateinit var webView: WebView
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var adContainer: FrameLayout
    private lateinit var admobBanner: AdMobAdView
    private lateinit var errorView: LinearLayout
    private var metaBanner: MetaAdView? = null

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraPhotoUri: Uri? = null

    private val fileChooserRequestCode = 1001
    private val cameraPermissionRequestCode = 1002

    // Ads are lazy: only initialised once, after the page starts loading.
    private var adsInitScheduled = false
    private var adsInitialized = false
    // True while the current main-frame load has failed (drives the retry screen).
    private var loadFailed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // v1.0.1: leave the navy splash theme BEFORE super.onCreate, so the
        // activity runs under the normal theme from the first frame.
        // (v1.0.0 never switched themes — the activity stayed on the splash theme.)
        setTheme(R.style.Theme_ShiftGenie)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        errorView = findViewById(R.id.errorView)
        findViewById<Button>(R.id.retryButton).setOnClickListener {
            hideError()
            if (::webView.isInitialized) webView.reload()
        }

        try {
            webView = findViewById(R.id.webView)
            swipeRefresh = findViewById(R.id.swipeRefresh)
            adContainer = findViewById(R.id.adContainer)
            admobBanner = findViewById(R.id.admobBanner)

            setupWebView()
            swipeRefresh.setOnRefreshListener {
                if (::webView.isInitialized) webView.reload()
            }
            if (savedInstanceState == null) webView.loadUrl(SITE_URL)
        } catch (_: Exception) {
            // WebView itself failed to initialise (missing/outdated system
            // WebView on the device): show the retry screen, never crash.
            showError()
        }

        // Ads are NOT initialised here any more (v1.0.0 did it synchronously
        // in onCreate). They start lazily, off the critical launch path.
        scheduleAdsInit()
    }

    // ------------------------------------------------------------------ WebView
    private fun setupWebView() {
        val settings: WebSettings = webView.settings
        settings.javaScriptEnabled = true
        settings.domStorageEnabled = true
        settings.databaseEnabled = true
        settings.allowFileAccess = true
        settings.allowContentAccess = true
        settings.setSupportZoom(true)
        settings.builtInZoomControls = true
        settings.displayZoomControls = false
        settings.loadWithOverviewMode = true
        settings.useWideViewPort = true
        settings.cacheMode = WebSettings.LOAD_DEFAULT
        // setMixedContentMode exists only on API 21+ (= our minSdk, guarded anyway).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
        }

        // Cookies must persist: session cookie + 30-day "Remember me" cookie.
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        // setAcceptThirdPartyCookies exists only on API 21+ (= our minSdk, guarded anyway).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            cookieManager.setAcceptThirdPartyCookies(webView, true)
        }

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView, request: WebResourceRequest
            ): Boolean {
                return handleExternalUrl(request.url.toString())
            }

            // API < 24 calls this overload instead of the WebResourceRequest one.
            @Suppress("DEPRECATION")
            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean {
                return handleExternalUrl(url)
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                loadFailed = false
                hideError()
            }

            override fun onPageFinished(view: WebView, url: String) {
                swipeRefresh.isRefreshing = false
                CookieManager.getInstance().flush()
                if (!loadFailed) hideError()
                // First successful page load: safe moment to start ads.
                initAdsOnce()
            }

            // API 23+ error callback (main frame only — sub-resource errors
            // such as a failed image must NOT blank the whole app).
            override fun onReceivedError(
                view: WebView, request: WebResourceRequest, error: WebResourceError
            ) {
                if (isMainFrame(request)) {
                    loadFailed = true
                    showError()
                }
            }

            // Pre-API-23 error callback (called on Android 5.0–6.0 instead).
            @Suppress("DEPRECATION")
            override fun onReceivedError(
                view: WebView, errorCode: Int, description: String?, failingUrl: String?
            ) {
                loadFailed = true
                showError()
            }

            // API 23+ HTTP error callback (e.g. 404 / 500 from the server).
            override fun onReceivedHttpError(
                view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse
            ) {
                if (isMainFrame(request) && errorResponse.statusCode >= 400) {
                    loadFailed = true
                    showError()
                }
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            // File upload: camera + gallery/file picker (photo import on the site).
            // onShowFileChooser exists on API 21+, which is our minSdk.
            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams
            ): Boolean {
                filePathCallback?.onReceiveValue(null)
                filePathCallback = callback
                if (ContextCompat.checkSelfPermission(
                        this@MainActivity, Manifest.permission.CAMERA
                    ) != PackageManager.PERMISSION_GRANTED
                ) {
                    ActivityCompat.requestPermissions(
                        this@MainActivity,
                        arrayOf(Manifest.permission.CAMERA),
                        cameraPermissionRequestCode
                    )
                }
                launchFileChooser(params)
                return true
            }
        }

        // Downloads (PDF / Excel / CSV / images) via DownloadManager.
        webView.setDownloadListener(DownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            try {
                val request = DownloadManager.Request(Uri.parse(url))
                request.setMimeType(mimeType)
                request.addRequestHeader("cookie", CookieManager.getInstance().getCookie(url))
                request.addRequestHeader("User-Agent", userAgent)
                request.setTitle(URLUtil.guessFileName(url, contentDisposition, mimeType))
                request.setDescription("ShiftGenie download")
                request.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED
                )
                request.setDestinationInExternalPublicDir(
                    Environment.DIRECTORY_DOWNLOADS,
                    URLUtil.guessFileName(url, contentDisposition, mimeType)
                )
                val dm = getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
                dm.enqueue(request)
            } catch (_: Exception) {
                // Fall back to opening the URL externally if DownloadManager fails.
                openExternal(url)
            }
        })
    }

    /** Main-frame check that also works on API 23, where
     *  WebResourceRequest.isForMainFrame() does not exist yet (API 24+):
     *  fall back to matching the request host against the site host. */
    private fun isMainFrame(request: WebResourceRequest): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            request.isForMainFrame
        } else {
            request.url.host == Uri.parse(SITE_URL).host
        }
    }

    private fun handleExternalUrl(url: String): Boolean {
        return when {
            url.startsWith("mailto:") || url.startsWith("tel:") -> {
                openExternal(url)
                true
            }
            url.startsWith("http://") || url.startsWith("https://") -> false // stay in-app
            else -> {
                openExternal(url)
                true
            }
        }
    }

    private fun openExternal(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
        }
    }

    private fun showError() {
        try {
            if (::swipeRefresh.isInitialized) swipeRefresh.visibility = View.GONE
            errorView.visibility = View.VISIBLE
            if (::swipeRefresh.isInitialized) swipeRefresh.isRefreshing = false
        } catch (_: Exception) {
        }
    }

    private fun hideError() {
        try {
            errorView.visibility = View.GONE
            if (::swipeRefresh.isInitialized) swipeRefresh.visibility = View.VISIBLE
        } catch (_: Exception) {
        }
    }

    private fun launchFileChooser(params: WebChromeClient.FileChooserParams) {
        val cameraIntent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        var photoFile: File? = null
        try {
            val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            photoFile = File.createTempFile("IMG_${timeStamp}_", ".jpg", cacheDir)
            cameraPhotoUri = FileProvider.getUriForFile(
                this, "com.shiftgenie.app.fileprovider", photoFile
            )
            cameraIntent.putExtra(MediaStore.EXTRA_OUTPUT, cameraPhotoUri)
            cameraIntent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (_: Exception) {
            cameraPhotoUri = null
        }

        val contentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = params.acceptTypes.firstOrNull()?.takeIf { it.isNotEmpty() } ?: "image/*"
            // EXTRA_MIME_TYPES exists only on API 19+ (our minSdk), guard anyway.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                putExtra(Intent.EXTRA_MIME_TYPES, params.acceptTypes)
            }
        }
        val chooser = Intent(Intent.ACTION_CHOOSER).apply {
            putExtra(Intent.EXTRA_INTENT, contentIntent)
            putExtra(Intent.EXTRA_TITLE, getString(R.string.file_chooser_title))
            if (cameraIntent.resolveActivity(packageManager) != null && cameraPhotoUri != null) {
                putExtra(Intent.EXTRA_INITIAL_INTENTS, arrayOf(cameraIntent))
            }
        }
        try {
            startActivityForResult(chooser, fileChooserRequestCode)
        } catch (_: ActivityNotFoundException) {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = null
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != fileChooserRequestCode) return
        val results: Array<Uri>? = when {
            resultCode != RESULT_OK -> null
            data?.data != null -> arrayOf(data.data!!)
            data?.clipData != null -> {
                val clip = data.clipData!!
                Array(clip.itemCount) { i -> clip.getItemAt(i).uri }
            }
            cameraPhotoUri != null -> arrayOf(cameraPhotoUri!!)
            else -> null
        }
        filePathCallback?.onReceiveValue(results)
        filePathCallback = null
        cameraPhotoUri = null
    }

    // ------------------------------------------------------------------ Ads
    // ONE bottom banner slot. AdMob loads first; if it fails, Meta Audience
    // Network loads into the SAME slot. Never two banners at once, and the
    // slot stays hidden (WebView full height) if neither network loads.
    //
    // v1.0.1: initialisation is LAZY and off the launch path. v1.0.0 called
    // MobileAds.initialize + AudienceNetworkAds.initialize synchronously in
    // onCreate — if either SDK stalled or threw during launch, the app
    // could hang or die before the WebView ever appeared. Now ads start
    // only after the first page finishes loading, with a 4-second backstop
    // in case the page load itself stalls, and every step is isolated in
    // its own try/catch so an ad failure can never kill the app.
    private fun scheduleAdsInit() {
        if (adsInitScheduled) return
        adsInitScheduled = true
        Handler(Looper.getMainLooper()).postDelayed({ initAdsOnce() }, 4000)
    }

    private fun initAdsOnce() {
        if (adsInitialized) return
        adsInitialized = true
        try {
            MobileAds.initialize(this) {}
        } catch (_: Exception) {
        }
        try {
            AudienceNetworkAds.initialize(this)
        } catch (_: Exception) {
        }
        try {
            loadAdMobBanner()
        } catch (_: Exception) {
            try {
                loadMetaBanner()
            } catch (_: Exception) {
                try {
                    if (::adContainer.isInitialized) adContainer.visibility = View.GONE
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun loadAdMobBanner() {
        if (!::admobBanner.isInitialized || !::adContainer.isInitialized) return
        admobBanner.adUnitId = ADMOB_BANNER_UNIT_ID
        admobBanner.adListener = object : AdMobListener() {
            override fun onAdLoaded() {
                try {
                    metaBanner?.destroy()
                } catch (_: Exception) {
                }
                metaBanner = null
                adContainer.visibility = View.VISIBLE
                admobBanner.visibility = View.VISIBLE
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                admobBanner.visibility = View.GONE
                loadMetaBanner() // fallback to Facebook/Meta in the same slot
            }
        }
        try {
            admobBanner.loadAd(AdRequest.Builder().build())
        } catch (_: Exception) {
            loadMetaBanner()
        }
    }

    private fun loadMetaBanner() {
        if (!::adContainer.isInitialized) return
        try {
            val meta = MetaAdView(this, META_PLACEMENT_ID, AdSize.BANNER_HEIGHT_50)
            metaBanner = meta
            // NOTE: Meta SDK 5.6+ removed AdView.setAdListener(); the listener
            // must be passed via buildLoadAdConfig().withAdListener(...).
            val listener = object : AdListener {
                override fun onAdLoaded(ad: Ad) {
                    if (::admobBanner.isInitialized) admobBanner.visibility = View.GONE
                    adContainer.visibility = View.VISIBLE
                }

                override fun onError(ad: Ad?, error: AdError?) {
                    adContainer.visibility = View.GONE
                }

                override fun onAdClicked(ad: Ad) {}
                override fun onLoggingImpression(ad: Ad) {}
            }
            // Replace any previous Meta view so the slot holds exactly one banner.
            adContainer.removeView(meta)
            adContainer.addView(meta)
            meta.loadAd(meta.buildLoadAdConfig().withAdListener(listener).build())
        } catch (_: Exception) {
            try {
                adContainer.visibility = View.GONE
            } catch (_: Exception) {
            }
        }
    }

    // ------------------------------------------------------------------ Lifecycle
    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) webView.goBack()
        else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        if (::webView.isInitialized) {
            try {
                webView.onPause()
            } catch (_: Exception) {
            }
        }
        try {
            CookieManager.getInstance().flush()
        } catch (_: Exception) {
        }
    }

    override fun onResume() {
        super.onResume()
        if (::webView.isInitialized) {
            try {
                webView.onResume()
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroy() {
        if (::admobBanner.isInitialized) {
            try {
                admobBanner.destroy()
            } catch (_: Exception) {
            }
        }
        try {
            metaBanner?.destroy()
        } catch (_: Exception) {
        }
        if (::webView.isInitialized) {
            try {
                webView.destroy()
            } catch (_: Exception) {
            }
        }
        super.onDestroy()
    }
}
