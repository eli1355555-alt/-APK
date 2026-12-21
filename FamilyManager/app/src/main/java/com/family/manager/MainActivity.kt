package com.family.manager

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient

class MainActivity : Activity() {
    private lateinit var w: WebView
    private var loaded = false
    private var asked = false

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        w = WebView(this)
        setContentView(w)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.allowUniversalAccessFromFileURLs = true
        w.settings.allowFileAccess = true
        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.addJavascriptInterface(object {
            @JavascriptInterface fun setReminders(s: String) {
                getSharedPreferences("fm", 0).edit().putString("rem", s).apply(); Reminder.schedule(this@MainActivity)
            }
            @JavascriptInterface fun setTelegram(t: String, c: String, on: Boolean) {
                getSharedPreferences("fm", 0).edit().putString("tgt", t).putString("tgc", c).putBoolean("tgon", on).apply()
            }
            @JavascriptInterface fun saveData(s: String) { try { java.io.File(filesDir, "data.json").writeText(s) } catch (e: Exception) {} }
            @JavascriptInterface fun loadData(): String = try { java.io.File(filesDir, "data.json").readText() } catch (e: Exception) { "" }
            @JavascriptInterface fun notifOn(): Boolean = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true
            @JavascriptInterface fun openSettings(w: String) {
                val i = if (w == "app") Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).setData(Uri.parse("package:$packageName")) else Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS")
                startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            @JavascriptInterface fun setUpdateUrl(u: String) { getSharedPreferences("fm", 0).edit().putString("updUrl", u.trim()).apply() }
            @JavascriptInterface fun getUpdateUrl(): String = getSharedPreferences("fm", 0).getString("updUrl", "") ?: ""
            @JavascriptInterface fun checkUpdate() {
                Thread { val r = Updater.check(this@MainActivity); runOnUiThread { w.evaluateJavascript("if(window.onUpdate)onUpdate(" + r.toString() + ")", null) } }.start()
            }
            @JavascriptInterface fun applyUpdate() { runOnUiThread { loadApp() } }
            @JavascriptInterface fun openUrl(u: String) { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            @JavascriptInterface fun bootOk() { getSharedPreferences("fm", 0).edit().putBoolean("bootok", true).apply() }
            @JavascriptInterface fun installApk(u: String) {
                Thread {
                    try {
                        val f = java.io.File(cacheDir, "update.apk")
                        val cn = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                        cn.connectTimeout = 15000; cn.readTimeout = 60000
                        cn.inputStream.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
                        val uri = androidx.core.content.FileProvider.getUriForFile(this@MainActivity, "$packageName.fp", f)
                        runOnUiThread {
                            if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls())
                                startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
                            else startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    } catch (e: Exception) {
                        runOnUiThread { w.evaluateJavascript("onUpdate({status:'error',msg:'הורדת העדכון נכשלה'})", null) }
                    }
                }.start()
            }
            @JavascriptInterface fun pickUpdate() {
                runOnUiThread { startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE), 77) }
            }
            @JavascriptInterface fun startVoice() { runOnUiThread { this@MainActivity.startVoice() } }
            @JavascriptInterface fun openPanel(u: String, t: String) { runOnUiThread { this@MainActivity.showPanel(u, t) } }
        }, "Android")
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(v: WebView, u: String) { loaded = true; push(); deliverVoice(); if (wantVoice) { wantVoice = false; startVoice() } }
        }
        if (b == null || w.restoreState(b) == null) loadApp()
        if (intent?.action == "com.family.manager.VOICE") wantVoice = true
        val perms = if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.RECEIVE_SMS)
                    else arrayOf(Manifest.permission.RECEIVE_SMS)
        requestPermissions(perms, 1)
    }

    private fun loadApp() {
        loaded = false
        val pf = getSharedPreferences("fm", 0); val f = Updater.webFile(this)
        var useWeb = Updater.webVersion(this) > WEB_V && f.exists()
        if (useWeb && !pf.getBoolean("bootok", true)) { f.delete(); pf.edit().putInt("webv", 0).apply(); useWeb = false }
        if (useWeb) pf.edit().putBoolean("bootok", false).apply()
        w.loadUrl(if (useWeb) "file://" + f.absolutePath else "file:///android_asset/index.html")
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        super.onActivityResult(req, res, data)
        val uri = data?.data
        if (req == 88) { if (res == RESULT_OK) { pendingVoice = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull(); deliverVoice() }; return }
        if (req == 77 && res == RESULT_OK && uri != null) {
            Thread {
                val r = try { Updater.applyLocal(this, contentResolver.openInputStream(uri)!!.use { it.readBytes() }) }
                        catch (e: Exception) { org.json.JSONObject().put("status", "error").put("msg", "קריאת הקובץ נכשלה") }
                runOnUiThread { w.evaluateJavascript("if(window.onUpdate)onUpdate(" + r.toString() + ")", null) }
            }.start()
        }
    }

    private var pendingVoice: String? = null
    private var wantVoice = false

    private fun startVoice() {
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "he-IL")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "אמור למשל: שילמתי 50 על סופר")
        try { startActivityForResult(i, 88) } catch (e: Exception) {
            w.evaluateJavascript("if(window.voiceFail)voiceFail('אין זיהוי קולי במכשיר')", null)
        }
    }

    private fun deliverVoice() {
        val tx = pendingVoice ?: return
        if (!loaded) return
        pendingVoice = null
        w.evaluateJavascript("if(window.voiceResult)voiceResult(" + org.json.JSONObject.quote(tx) + ")", null)
    }

    private var panel: android.widget.LinearLayout? = null
    private var panelWeb: WebView? = null
    private var panelUrl = ""

    private fun showPanel(url: String, title: String) {
        if (panel == null) {
            val bar = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.HORIZONTAL
                setPadding(24, 16, 24, 16); setBackgroundColor(0xFF1E3A8A.toInt()); gravity = android.view.Gravity.CENTER_VERTICAL
            }
            val close = android.widget.Button(this).apply { text = "✕ סגירה"; setOnClickListener { panel?.visibility = android.view.View.GONE } }
            val tv = android.widget.TextView(this).apply {
                text = title; setTextColor(0xFFFFFFFF.toInt()); textSize = 17f; setPadding(24, 0, 24, 0)
                layoutParams = android.widget.LinearLayout.LayoutParams(0, -2, 1f)
            }
            val reload = android.widget.Button(this).apply { text = "↻"; setOnClickListener { panelWeb?.reload() } }
            bar.addView(close); bar.addView(tv); bar.addView(reload)
            val pw = WebView(this)
            pw.settings.javaScriptEnabled = true
            pw.settings.domStorageEnabled = true
            pw.webViewClient = WebViewClient()
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(pw, true)
            panelWeb = pw
            val box = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL; setBackgroundColor(0xFFFFFFFF.toInt()); isClickable = true
            }
            box.addView(bar); box.addView(pw, android.widget.LinearLayout.LayoutParams(-1, -1))
            addContentView(box, android.view.ViewGroup.LayoutParams(-1, -1))
            panel = box
        }
        if (panelUrl != url) { panelUrl = url; panelWeb?.loadUrl(url) }
        panel?.visibility = android.view.View.VISIBLE
    }

    override fun onNewIntent(i: Intent) {
        super.onNewIntent(i)
        setIntent(i)
        if (i.action == "com.family.manager.VOICE") { if (loaded) startVoice() else wantVoice = true }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        val pp = panel
        if (pp != null && pp.visibility == android.view.View.VISIBLE) {
            val pw = panelWeb
            if (pw != null && pw.canGoBack()) pw.goBack() else pp.visibility = android.view.View.GONE
            return
        }
        w.evaluateJavascript("(window.goBack&&goBack())?'1':'0'") { r -> if (r != "\"1\"") finish() }
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); w.saveState(o) }

    override fun onResume() {
        super.onResume()
        push()
        if (loaded) w.evaluateJavascript("if(window.bgRender)bgRender()", null)
        val on = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")?.contains(packageName) == true
        val pf = getSharedPreferences("fm", 0)
        if (!on && !asked && !pf.getBoolean("askedN", false)) {
            asked = true; pf.edit().putBoolean("askedN", true).apply()
            startActivity(Intent("android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        }
    }

    private fun push() {
        if (!loaded) return
        val j = Core.takePending(this)
        if (j != "[]") w.evaluateJavascript("importPending($j)", null)
    }
}
