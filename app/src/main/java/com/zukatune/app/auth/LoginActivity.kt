package com.zukatune.app.auth

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import com.zukatune.app.R
import com.zukatune.app.data.auth.SapisidAuth

/**
 * Ephemeral YouTube Music login Activity hosted in an isolated process (`android:process=":login"`).
 *
 * Once valid SAPISID cookies are captured, the result is returned to MainActivity and the `:login`
 * process terminates shortly after `onDestroy()`, ensuring the main `com.zukatune.app` process
 * NEVER loads Chromium WebView into memory (0 MB persistent WebView RAM overhead).
 */
class LoginActivity : ComponentActivity() {

    private var webView: WebView? = null
    private var progressBar: ProgressBar? = null
    private var completed = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0D"))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            fitsSystemWindows = true
        }

        // Compact dark header bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#13141A"))
            val padH = dp(12)
            val padV = dp(8)
            setPadding(padH, padV, padH, padV)
        }

        val btnBack = Button(this).apply {
            text = getString(R.string.login_cancel)
            setTextColor(Color.parseColor("#9BA0B0"))
            setBackgroundColor(Color.TRANSPARENT)
            isAllCaps = false
            setOnClickListener {
                setResult(Activity.RESULT_CANCELED)
                finish()
            }
        }

        val titleView = TextView(this).apply {
            text = getString(R.string.login_title)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val btnDone = Button(this).apply {
            text = getString(R.string.login_done)
            setTextColor(Color.parseColor("#FF4D6D"))
            setBackgroundColor(Color.TRANSPARENT)
            isAllCaps = false
            setOnClickListener { tryCaptureSession(webView) }
        }

        header.addView(btnBack)
        header.addView(titleView)
        header.addView(btnDone)
        root.addView(
            header,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            isIndeterminate = false
            max = 100
            visibility = View.GONE
        }
        progressBar = progress
        root.addView(
            progress,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3))
        )

        val wv = WebView(this)
        webView = wv
        root.addView(
            wv,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )
        setContentView(root)

        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(wv, true)

        if (intent.getBooleanExtra(EXTRA_CLEAR_COOKIES, false)) {
            cookieManager.removeAllCookies(null)
            cookieManager.flush()
        }

        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true
            cacheMode = WebSettings.LOAD_DEFAULT
            // Remove "; wv" token so Google Sign-In allows login cleanly
            userAgentString = CHROME_MOBILE_UA
        }

        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                progressBar?.apply {
                    this.progress = newProgress
                    visibility = if (newProgress in 1..99) View.VISIBLE else View.GONE
                }
            }
        }

        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString().orEmpty()
                if (url.startsWith("https://music.youtube.com") || url.startsWith("http://music.youtube.com")) {
                    checkCookiesQuick(view)
                }
                return false
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val u = url.orEmpty()
                if (u.startsWith("https://music.youtube.com")) {
                    tryCaptureSession(view)
                }
            }
        }

        wv.loadUrl(YTM_SIGNIN_URL)
    }

    private fun checkCookiesQuick(view: WebView?) {
        if (completed) return
        val cm = CookieManager.getInstance()
        cm.flush()
        val cookie = cm.getCookie(SapisidAuth.YTM_ORIGIN).orEmpty()
        if (SapisidAuth.hasValidAuthCookies(cookie)) {
            tryCaptureSession(view)
        }
    }

    private fun tryCaptureSession(view: WebView?) {
        if (completed) return
        val cm = CookieManager.getInstance()
        cm.flush()
        val cookie = cm.getCookie(SapisidAuth.YTM_ORIGIN).orEmpty()
        if (!SapisidAuth.hasValidAuthCookies(cookie)) {
            return
        }

        if (view != null) {
            val js = """
                (function() {
                    try {
                        var cfg = window.ytcfg;
                        var del = cfg && cfg.get ? (cfg.get('DELEGATED_SESSION_ID') || '') : '';
                        var ds = cfg && cfg.get ? (cfg.get('DATASYNC_ID') || '') : '';
                        var vd = cfg && cfg.get ? (cfg.get('VISITOR_DATA') || '') : '';
                        return (del || ds) + '\u001F' + vd;
                    } catch (e) {
                        return '\u001F';
                    }
                })();
            """.trimIndent()
            view.evaluateJavascript(js) { rawResult ->
                val cleaned = rawResult
                    ?.trim()
                    ?.removePrefix("\"")
                    ?.removeSuffix("\"")
                    ?.replace("\\\"", "\"")
                    ?.replace("\\u001f", "\u001F")
                    ?.replace("\\u001F", "\u001F")
                    .orEmpty()
                val parts = cleaned.split('\u001F', limit = 2)
                val dataSyncId = SapisidAuth.normalizeDelegatedDataSyncId(parts.getOrNull(0))
                val visitorData = parts.getOrNull(1)?.trim()?.takeIf { it.isNotBlank() && it != "null" }
                deliverSuccessAndFinish(cookie, dataSyncId, visitorData)
            }
        } else {
            deliverSuccessAndFinish(cookie, null, null)
        }
    }

    private fun deliverSuccessAndFinish(
        cookie: String,
        dataSyncId: String?,
        visitorData: String?
    ) {
        if (completed) return
        completed = true
        val data = Intent().apply {
            putExtra(EXTRA_COOKIE, cookie)
            if (!dataSyncId.isNullOrBlank()) putExtra(EXTRA_DATA_SYNC_ID, dataSyncId)
            if (!visitorData.isNullOrBlank()) putExtra(EXTRA_VISITOR_DATA, visitorData)
        }
        setResult(Activity.RESULT_OK, data)
        clearWebViewSessionData(webView)
        finish()
    }

    private fun clearWebViewSessionData(view: WebView?) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.removeAllCookies(null)
            cm.flush()
        }
        runCatching { WebStorage.getInstance().deleteAllData() }
        runCatching {
            view?.clearCache(true)
            view?.clearHistory()
        }
    }

    override fun onDestroy() {
        clearWebViewSessionData(webView)
        webView?.apply {
            stopLoading()
            webChromeClient = null
            webViewClient = WebViewClient()
            removeAllViews()
            destroy()
        }
        webView = null
        super.onDestroy()

        // Terminate the isolated `:login` process after Binder delivers ActivityResult,
        // reclaiming 100% of Chromium WebView memory immediately.
        Handler(Looper.getMainLooper()).postDelayed({
            Process.killProcess(Process.myPid())
        }, 600L)
    }

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()

    companion object {
        const val EXTRA_COOKIE = "extra_cookie"
        const val EXTRA_DATA_SYNC_ID = "extra_data_sync_id"
        const val EXTRA_VISITOR_DATA = "extra_visitor_data"
        const val EXTRA_CLEAR_COOKIES = "extra_clear_cookies"

        private const val CHROME_MOBILE_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val YTM_SIGNIN_URL =
            "https://accounts.google.com/ServiceLogin?ltmpl=music&service=youtube&passive=true&continue=https%3A%2F%2Fwww.youtube.com%2Fsignin%3Faction_handle_signin%3Dtrue%26next%3Dhttps%253A%252F%252Fmusic.youtube.com%252F"

        fun createIntent(context: Context, clearExistingCookies: Boolean = false): Intent =
            Intent(context, LoginActivity::class.java).apply {
                putExtra(EXTRA_CLEAR_COOKIES, clearExistingCookies)
            }
    }
}
