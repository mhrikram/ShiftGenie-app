package com.shiftgenie.app

import android.Manifest
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.View
import android.webkit.CookieManager
import android.webkit.DownloadListener
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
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
    private var metaBanner: MetaAdView? = null

    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private var cameraPhotoUri: Uri? = null

    private val fileChooserRequestCode = 1001
    private val cameraPermissionRequestCode = 1002

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        webView = findViewById(R.id.webView)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        adContainer = findViewById(R.id.adContainer)
        admobBanner = findViewById(R.id.admobBanner)

        setupWebView()
        setupAds()

        swipeRefresh.setOnRefreshListener { webView.reload() }
        if (savedInstanceState == null) webView.loadUrl(SITE_URL)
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
        settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE

        // Cookies must persist: session cookie + 30-day "Remember me" cookie.
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView, request: WebResourceRequest
            ): Boolean {
                val url = request.url.toString()
                return when {
                    url.startsWith("mailto:") || url.startsWith("tel:") -> {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (_: ActivityNotFoundException) {
                        }
                        true
                    }
                    url.startsWith("http://") || url.startsWith("https://") -> false // stay in-app
                    else -> {
                        try {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                        } catch (_: ActivityNotFoundException) {
                        }
                        true
                    }
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                swipeRefresh.isRefreshing = false
                CookieManager.getInstance().flush()
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            // File upload: camera + gallery/file picker (photo import on the site).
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
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                } catch (_: ActivityNotFoundException) {
                }
            }
        })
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
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR2) {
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
    private fun setupAds() {
        try {
            MobileAds.initialize(this) {}
        } catch (_: Exception) {
        }
        try {
            AudienceNetworkAds.initialize(this)
        } catch (_: Exception) {
        }
        loadAdMobBanner()
    }

    private fun loadAdMobBanner() {
        admobBanner.adUnitId = ADMOB_BANNER_UNIT_ID
        admobBanner.adListener = object : AdMobListener() {
            override fun onAdLoaded() {
                metaBanner?.destroy()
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
        try {
            val meta = MetaAdView(this, META_PLACEMENT_ID, AdSize.BANNER_HEIGHT_50)
            metaBanner = meta
            // NOTE: Meta SDK 5.6+ removed AdView.setAdListener(); the listener
            // must be passed via buildLoadAdConfig().withAdListener(...).
            val listener = object : AdListener {
                override fun onAdLoaded(ad: Ad) {
                    admobBanner.visibility = View.GONE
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
            adContainer.visibility = View.GONE
        }
    }

    // ------------------------------------------------------------------ Lifecycle
    override fun onBackPressed() {
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        webView.onPause()
        CookieManager.getInstance().flush()
    }

    override fun onResume() {
        super.onResume()
        webView.onResume()
    }

    override fun onDestroy() {
        try {
            admobBanner.destroy()
        } catch (_: Exception) {
        }
        try {
            metaBanner?.destroy()
        } catch (_: Exception) {
        }
        webView.destroy()
        super.onDestroy()
    }
}
