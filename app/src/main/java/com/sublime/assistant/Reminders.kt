package com.sublime.assistant

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import org.json.JSONArray
import org.json.JSONObject

/** Rappels : conservés dans un fichier privé, reprogrammés après un redémarrage du téléphone. */
object Reminders {
    private const val CHANNEL = "sublime_rappels"
    private const val SP = "sublime_reminders"
    private const val MAX = 50

    data class Item(val id: Int, val at: Long, val text: String)

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(SP, Context.MODE_PRIVATE)

    @Synchronized
    fun all(ctx: Context): List<Item> {
        val out = ArrayList<Item>()
        try {
            val arr = JSONArray(sp(ctx).getString("list", "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Item(o.getInt("id"), o.getLong("at"), o.getString("text")))
            }
        } catch (e: Exception) {
            // liste abîmée : on repart de zéro
        }
        return out.sortedBy { it.at }
    }

    private fun save(ctx: Context, items: List<Item>) {
        val arr = JSONArray()
        for (item in items) {
            val o = JSONObject()
            o.put("id", item.id)
            o.put("at", item.at)
            o.put("text", item.text)
            arr.put(o)
        }
        sp(ctx).edit().putString("list", arr.toString()).apply()
    }

    private fun pending(ctx: Context, item: Item, create: Boolean): PendingIntent? {
        val intent = Intent(ctx.applicationContext, ReminderReceiver::class.java)
            .setAction("com.sublime.assistant.REMINDER")
            .putExtra("id", item.id)
            .putExtra("text", item.text)
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(ctx.applicationContext, item.id, intent, flags)
    }

    fun schedule(ctx: Context, item: Item) {
        val am = ctx.applicationContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(ctx, item, true) ?: return
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, item.at, pi)
    }

    private fun unschedule(ctx: Context, item: Item) {
        val am = ctx.applicationContext.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(ctx, item, false)
        if (pi != null) {
            am.cancel(pi)
            pi.cancel()
        }
    }

    @Synchronized
    fun add(ctx: Context, at: Long, text: String): Item {
        val items = all(ctx)
        if (items.size >= MAX) throw OpError("Tu as déjà $MAX rappels. Annule-en avant d'en ajouter.")
        val next = sp(ctx).getInt("next_id", 1)
        sp(ctx).edit().putInt("next_id", if (next >= Int.MAX_VALUE - 1) 1 else next + 1).apply()
        val item = Item(next, at, text.take(120))
        save(ctx, items + item)
        schedule(ctx, item)
        return item
    }

    /** Retire un rappel de la liste (sans toucher à l'alarme : à utiliser quand elle a déjà sonné). */
    @Synchronized
    fun forget(ctx: Context, id: Int) {
        save(ctx, all(ctx).filter { it.id != id })
    }

    @Synchronized
    fun cancelAll(ctx: Context): Int {
        val items = all(ctx)
        for (r in items) unschedule(ctx, r)
        save(ctx, emptyList())
        return items.size
    }

    fun notifyNow(ctx: Context, id: Int, text: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Rappels Sublime", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_sublime)
            .setContentTitle("Sublime")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        try {
            nm.notify(id, n)
        } catch (e: SecurityException) {
            // notifications refusées : rien à faire
        }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra("id", 0)
        val text = intent.getStringExtra("text") ?: "Rappel"
        Reminders.forget(context, id)
        Reminders.notifyNow(context, id, text)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        val now = System.currentTimeMillis()
        for (r in Reminders.all(context)) {
            val at = if (r.at < now) now + 5000L else r.at
            Reminders.schedule(context, Reminders.Item(r.id, at, r.text))
        }
    }
}
