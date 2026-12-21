package com.water.reminder

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var w: WebView

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        w = WebView(this)
        setContentView(w)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.addJavascriptInterface(object {
            @JavascriptInterface fun sync(s: String) {
                try { Water.save(this@MainActivity, JSONObject(s)); Water.schedule(this@MainActivity) } catch (e: Exception) {}
            }
            @JavascriptInterface fun loadState(): String = Water.load(this@MainActivity)?.toString() ?: ""
        }, "Android")
        w.loadUrl("file:///android_asset/index.html")
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
    }
}
