package com.family.manager

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

const val WEB_V = 23
const val APK_V = 10

object Updater {
    fun webFile(c: Context) = File(c.filesDir, "web/index.html")

    fun webVersion(c: Context): Int {
        val v = c.getSharedPreferences("fm", 0).getInt("webv", 0)
        return if (v > WEB_V && webFile(c).exists()) v else WEB_V
    }

    private fun get(u: String): ByteArray {
        val cn = URL(u).openConnection() as HttpURLConnection
        cn.connectTimeout = 10000; cn.readTimeout = 20000
        return cn.inputStream.use { it.readBytes() }
    }

    fun applyLocal(c: Context, b: ByteArray): JSONObject {
        val r = JSONObject(); val t = String(b)
        val m = Regex("var WEBV=(\\d+)").find(t)
        if (b.size < 10000 || m == null || !t.contains("</html>") || !t.contains("id=\"app\""))
            return r.put("status", "error").put("msg", "זה לא קובץ עדכון של האפליקציה")
        val v = m.groupValues[1].toInt()
        if (v <= webVersion(c)) return r.put("status", "error").put("msg", "הקובץ (גרסה $v) אינו חדש מהגרסה המותקנת (${webVersion(c)})")
        val f = webFile(c); f.parentFile?.mkdirs(); f.writeBytes(b)
        c.getSharedPreferences("fm", 0).edit().putInt("webv", v).apply()
        return r.put("status", "ready").put("version", v)
    }

    fun check(c: Context): JSONObject {
        val r = JSONObject()
        var base = (c.getSharedPreferences("fm", 0).getString("updUrl", "") ?: "").trim()
        if (base.isEmpty()) return r.put("status", "error").put("msg", "לא הוגדרה כתובת עדכונים")
        if (!base.endsWith("/")) base += "/"
        try {
            val v = JSONObject(String(get(base + "version.json")))
            val web = v.optInt("web", 0)
            if (web > webVersion(c)) {
                val b = get(base + "index.html")
                val sha = v.optString("sha256", "")
                val h = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }
                if (b.size < 10000 || !String(b).contains("</html>") || (sha.isNotEmpty() && !sha.equals(h, true)))
                    return r.put("status", "error").put("msg", "הקובץ שהורד לא תקין")
                val f = webFile(c); f.parentFile?.mkdirs(); f.writeBytes(b)
                c.getSharedPreferences("fm", 0).edit().putInt("webv", web).apply()
                r.put("status", "ready").put("version", web)
            } else r.put("status", "latest").put("version", webVersion(c))
            if (v.optInt("apkVersion", 0) > APK_V) r.put("apk", v.optString("apk", "")).put("apkVersion", v.optInt("apkVersion"))
        } catch (e: Exception) { r.put("status", "error").put("msg", e.message ?: "שגיאה") }
        return r
    }
}
