package com.water.reminder

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Water {
    private fun p(c: Context) = c.getSharedPreferences("water", 0)

    fun load(c: Context): JSONObject? {
        val s = p(c).getString("st", null) ?: return null
        return try { JSONObject(s) } catch (e: Exception) { null }
    }

    fun save(c: Context, o: JSONObject) { p(c).edit().putString("st", o.toString()).apply() }

    private fun cfg(o: JSONObject): JSONObject = o.optJSONObject("cfg") ?: JSONObject()

    private fun mins(s: String): Int {
        val a = s.split(":")
        return a[0].toInt() * 60 + a[1].toInt()
    }

    // אם הזמן t בתוך שעות שקט, מחזיר את סוף השעות; אחרת 0
    fun quietEnd(o: JSONObject, t: Long): Long {
        val cf = cfg(o)
        if (!cf.optBoolean("q", false)) return 0
        val cal = Calendar.getInstance()
        cal.timeInMillis = t
        val cur = cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
        val a = mins(cf.optString("qs", "23:00"))
        val b = mins(cf.optString("qe", "07:00"))
        val inq = if (a <= b) (cur >= a && cur < b) else (cur >= a || cur < b)
        if (!inq) return 0
        val e = Calendar.getInstance()
        e.timeInMillis = t
        e.set(Calendar.HOUR_OF_DAY, b / 60)
        e.set(Calendar.MINUTE, b % 60)
        e.set(Calendar.SECOND, 0)
        e.set(Calendar.MILLISECOND, 0)
        if (e.timeInMillis <= t) e.add(Calendar.DAY_OF_YEAR, 1)
        return e.timeInMillis
    }

    fun schedule(c: Context) {
        val o = load(c) ?: return
        val now = System.currentTimeMillis()
        val nag = cfg(o).optInt("nag", 15) * 60000L
        val due = o.optLong("nextDue", now + 3600000L)
        var t = if (due > now) due else due + ((now - due) / nag + 1) * nag
        val q = quietEnd(o, t)
        if (q > 0) t = q
        val am = c.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(c, 1, Intent(c, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val show = PendingIntent.getActivity(c, 2, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        am.setAlarmClock(AlarmManager.AlarmClockInfo(t, show), pi)
    }

    fun onAlarm(c: Context) {
        val o = load(c) ?: return
        val now = System.currentTimeMillis()
        val due = o.optLong("nextDue", now + 3600000L)
        val qe = quietEnd(o, now)
        if (qe > 0) {
            if (due < qe) { o.put("nextDue", qe); o.put("nagK", -1); o.put("u", now); save(c, o) }
            schedule(c)
            return
        }
        if (due > now + 2000) { schedule(c); return }
        val nag = cfg(o).optInt("nag", 15) * 60000L
        val k = ((now - due) / nag).toInt()
        o.put("nagK", k)
        o.put("u", now)
        save(c, o)
        notifyUser(c, k, (k * nag / 60000L).toInt())
        schedule(c)
    }

    fun notifyUser(c: Context, k: Int, late: Int) {
        val nm = c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel("water", "תזכורות שתייה", NotificationManager.IMPORTANCE_HIGH)
        ch.enableVibration(true)
        ch.vibrationPattern = longArrayOf(0, 400, 150, 400, 150, 400)
        nm.createNotificationChannel(ch)
        val open = PendingIntent.getActivity(c, 3, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val drink = PendingIntent.getBroadcast(c, 4, Intent(c, DrinkReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val title = if (k > 0) "💧 עדיין לא שתית! ($late דק׳ באיחור)" else "💧 הגיע הזמן לשתות 250 מ״ל"
        val n = Notification.Builder(c, "water")
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText("לחץ על שתיתי אחרי ששתית")
            .setOngoing(true)
            .setAutoCancel(false)
            .setCategory(Notification.CATEGORY_ALARM)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_add, "שתיתי 250 מ״ל", drink)
            .build()
        nm.notify(1, n)
    }

    fun onDrink(c: Context) {
        val o = load(c) ?: JSONObject()
        val now = System.currentTimeMillis()
        val today = SimpleDateFormat("EEE MMM dd yyyy", Locale.US).format(Date(now))
        if (o.optString("day") != today) { o.put("day", today); o.put("total", 0) }
        o.put("total", o.optInt("total", 0) + 250)
        var next = now + cfg(o).optInt("hour", 60) * 60000L
        val q = quietEnd(o, next)
        if (q > 0) next = q
        o.put("nextDue", next)
        o.put("nagK", -1)
        o.put("u", now)
        save(c, o)
        (c.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).cancel(1)
        schedule(c)
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Water.onAlarm(c) }
}

class DrinkReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Water.onDrink(c) }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { Water.schedule(c) }
}
