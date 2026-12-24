package com.forkedlab.skysurf

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject

/** The Jarvis website inside the app. Its keys and model order are copied here so the phone control can use them. */
class WebActivity : Activity() {
    private lateinit var web: WebView
    private val ui = Handler(Looper.getMainLooper())
    private val copy = object : Runnable {
        override fun run() { read(); ui.postDelayed(this, 1500) }
    }

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        web = WebView(this)
        web.settings.javaScriptEnabled = true
        web.settings.domStorageEnabled = true
        // Only the Jarvis site is shown here. Every other link opens in the browser.
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest): Boolean {
                if (ours(r.url)) return false
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, r.url)) }
                return true
            }
        }
        setContentView(FrameLayout(this).apply { fitsSystemWindows = true; addView(web) })
        web.loadUrl(Brain.SITE)
    }

    override fun onResume() { super.onResume(); ui.postDelayed(copy, 1500) }
    override fun onPause() { ui.removeCallbacks(copy); read(); super.onPause() }

    private fun ours(u: Uri) = u.scheme == "https" && u.host == Uri.parse(Brain.SITE).host

    private fun read() {
        if (web.url?.let { ours(Uri.parse(it)) } != true) return
        val script = "(function(){try{return JSON.stringify({keys:JSON.parse(localStorage.getItem('jarvis.keys')||'{}'),chain:chain()})}catch(e){return ''}})()"
        web.evaluateJavascript(script) { result ->
            runCatching {
                val s = JSONArray("[$result]").getString(0)
                if (s.isNotEmpty()) {
                    val o = JSONObject(s)
                    val keys = o.getJSONObject("keys")
                    val any = keys.keys().asSequence().any { keys.getString(it).isNotBlank() }
                    val config = Config(this)
                    if (!any) config.web = ""
                    else if (o.getJSONArray("chain").length() > 0 && config.web != s) config.web = s
                }
            }
        }
    }
}
