package com.sublime.assistant

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Environment
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Actions sur le téléphone (versions étendues et sécurisées).
 * Respecte toujours les permissions accordées par l'utilisateur dans Android.
 */
class PhoneOps(private val act: Activity) {

    private fun fold(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT).trim()

    /** Lance une activité depuis le fil principal et attend le résultat (appelé hors fil principal). */
    private fun startAndWait(intent: Intent): Boolean {
        val ok = AtomicBoolean(false)
        val latch = CountDownLatch(1)
        act.runOnUiThread {
            try {
                act.startActivity(intent)
                ok.set(true)
            } catch (e: Exception) {
                ok.set(false)
            }
            latch.countDown()
        }
        latch.await(3, TimeUnit.SECONDS)
        return ok.get()
    }

    fun openApp(name: String): String {
        val f = fold(name)
        if (f.length < 2) throw OpError("Dis-moi quelle application ouvrir.")
        val pm = act.packageManager
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = ArrayList<Pair<String, String>>()
        for (ri in pm.queryIntentActivities(query, 0)) {
            val pkg = ri.activityInfo.packageName
            if (pkg == act.packageName) continue
            apps.add(Pair(ri.loadLabel(pm).toString(), pkg))
        }
        val exact = apps.filter { fold(it.first) == f }
        val starts = apps.filter { fold(it.first).startsWith(f) }
        val contains = apps.filter { fold(it.first).contains(f) }
        val pick = if (exact.isNotEmpty()) exact.take(1) else if (starts.isNotEmpty()) starts else contains
        if (pick.isEmpty()) throw OpError("Je ne trouve pas d'application « $name » sur ce téléphone.")
        val pkgs = pick.map { it.second }.distinct()
        if (pkgs.size > 1) {
            throw OpError("Plusieurs applications correspondent : " + pick.map { it.first }.distinct().take(6).joinToString(", ") + ". Précise le nom.")
        }
        val intent = pm.getLaunchIntentForPackage(pkgs[0]) ?: throw OpError("Impossible d'ouvrir « ${pick[0].first} ».")
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(intent)) throw OpError("Android a refusé d'ouvrir « ${pick[0].first} ».")
        return "J'ouvre ${pick[0].first}."
    }

    fun openSettings(which: String): String {
        val action = when (which) {
            "wifi" -> Settings.ACTION_WIFI_SETTINGS
            "bluetooth" -> Settings.ACTION_BLUETOOTH_SETTINGS
            "batterie" -> Settings.ACTION_BATTERY_SAVER_SETTINGS
            "son" -> Settings.ACTION_SOUND_SETTINGS
            "affichage" -> Settings.ACTION_DISPLAY_SETTINGS
            "reseau" -> Settings.ACTION_WIRELESS_SETTINGS
            "stockage" -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
            "applications" -> Settings.ACTION_APPLICATION_SETTINGS
            else -> Settings.ACTION_SETTINGS
        }
        var ok = startAndWait(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        if (!ok && action != Settings.ACTION_SETTINGS) {
            ok = startAndWait(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        if (!ok) throw OpError("Impossible d'ouvrir les réglages.")
        return "J'ouvre les réglages. C'est toi qui modifies ce que tu veux."
    }

    fun openAllFilesPermission(): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                return "L'accès à tous les fichiers est déjà autorisé pour Sublime."
            }
            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
                .setData(Uri.parse("package:" + act.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val ok = startAndWait(i) || startAndWait(
                Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            if (!ok) throw OpError("Impossible d'ouvrir l'écran d'autorisation fichiers.")
            return "Active « Autoriser l'accès à la gestion de tous les fichiers » pour Sublime."
        }
        val i = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
            .setData(Uri.parse("package:" + act.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startAndWait(i)
        return "Ouvre les autorisations de Sublime pour activer l'accès au stockage."
    }

    fun timer(seconds: Int): String {
        if (seconds <= 0 || seconds > 86400) throw OpError("Durée invalide (maximum 24 h).")
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Sublime")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(i)) throw OpError("Aucune application Horloge ne peut démarrer un minuteur.")
        return "Minuteur lancé."
    }

    fun alarm(hour: Int, minute: Int): String {
        if (hour !in 0..23 || minute !in 0..59) throw OpError("Heure invalide.")
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "Sublime")
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(i)) throw OpError("Aucune application Horloge ne peut créer une alarme.")
        return String.format(Locale.FRANCE, "Alarme programmée à %02dh%02d.", hour, minute)
    }

    fun dial(number: String): String {
        if (!Regex("^\\+?\\d{4,15}$").matches(number)) throw OpError("Numéro invalide.")
        val i = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", number, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(i)) throw OpError("Impossible d'ouvrir le composeur.")
        return "Le composeur est ouvert avec $number. Appuie sur « appeler » toi-même."
    }

    fun callDirectOrDial(number: String): String {
        val clean = number.replace(Regex("[\\s\\-.()]"), "")
        if (!Regex("^\\+?\\d{4,15}$").matches(clean)) throw OpError("Numéro invalide.")
        val hasCall = ContextCompat.checkSelfPermission(act, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        if (hasCall) {
            val i = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", clean, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (startAndWait(i)) return "Appel lancé vers $clean."
        }
        return dial(clean)
    }

    fun torch(on: Boolean): String {
        try {
            val cm = act.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            var id: String? = null
            for (cid in cm.cameraIdList) {
                val ch = cm.getCameraCharacteristics(cid)
                val flash = ch.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
                val facing = ch.get(CameraCharacteristics.LENS_FACING)
                if (flash && facing == CameraCharacteristics.LENS_FACING_BACK) { id = cid; break }
            }
            val found = id ?: throw OpError("Cet appareil n'a pas de lampe accessible.")
            cm.setTorchMode(found, on)
            return if (on) "Lampe allumée." else "Lampe éteinte."
        } catch (e: OpError) {
            throw e
        } catch (e: CameraAccessException) {
            throw OpError("La lampe est utilisée par une autre application.")
        } catch (e: SecurityException) {
            throw OpError("Android refuse l'accès à la lampe.")
        } catch (e: Exception) {
            throw OpError("Impossible de commander la lampe.")
        }
    }

    fun batteryStatus(): String {
        val i = act.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            ?: throw OpError("Impossible de lire l'état de la batterie.")
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100)
        val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1)
        val charging = status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)
        val source = when (plugged) {
            BatteryManager.BATTERY_PLUGGED_AC -> "secteur"
            BatteryManager.BATTERY_PLUGGED_USB -> "USB"
            BatteryManager.BATTERY_PLUGGED_WIRELESS -> "sans fil"
            else -> ""
        }
        val tempTenths = i.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0)
        val tempStr = if (tempTenths > 0) String.format(Locale.FRANCE, " • %.1f °C", tempTenths / 10.0) else ""
        val stateStr = when {
            status == BatteryManager.BATTERY_STATUS_FULL -> "pleine"
            charging && source.isNotEmpty() -> "en charge ($source)"
            charging -> "en charge"
            else -> "sur batterie"
        }
        return "Batterie : $pct % ($stateStr$tempStr)."
    }

    fun deviceInfo(): String {
        val stat = StatFs(Environment.getDataDirectory().path)
        val availGb = stat.availableBytes / (1024.0 * 1024.0 * 1024.0)
        val totalGb = stat.totalBytes / (1024.0 * 1024.0 * 1024.0)
        return String.format(
            Locale.FRANCE,
            "Appareil : %s %s\nAndroid : %s (API %d)\nStockage libre : %.1f Go / %.1f Go",
            Build.MANUFACTURER.replaceFirstChar { it.uppercase() },
            Build.MODEL,
            Build.VERSION.RELEASE,
            Build.VERSION.SDK_INT,
            availGb,
            totalGb
        )
    }

    private fun streamOf(name: String): Pair<Int, String> = when (name) {
        "sonnerie", "ring" -> Pair(AudioManager.STREAM_RING, "sonnerie")
        "alarme", "alarm" -> Pair(AudioManager.STREAM_ALARM, "alarme")
        "notification", "notif" -> Pair(AudioManager.STREAM_NOTIFICATION, "notifications")
        else -> Pair(AudioManager.STREAM_MUSIC, "média")
    }

    fun volumeGet(streamName: String = "media"): String {
        val am = act.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val (stream, label) = streamOf(streamName)
        val cur = am.getStreamVolume(stream)
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        val pct = (cur * 100) / max
        return "Volume $label : $pct % ($cur/$max)."
    }

    fun volumeSet(mode: String, levelPct: Int, streamName: String = "media"): String {
        val am = act.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val (stream, label) = streamOf(streamName)
        val max = am.getStreamMaxVolume(stream).coerceAtLeast(1)
        try {
            when (mode) {
                "up" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                "down" -> am.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                "mute" -> am.setStreamVolume(stream, 0, AudioManager.FLAG_SHOW_UI)
                else -> {
                    val clamped = levelPct.coerceIn(0, 100)
                    val target = Math.round((clamped * max) / 100.0f)
                    am.setStreamVolume(stream, target, AudioManager.FLAG_SHOW_UI)
                }
            }
        } catch (e: SecurityException) {
            throw OpError("Android bloque ce changement de volume (mode Ne pas déranger actif ?).")
        }
        val cur = am.getStreamVolume(stream)
        val pct = (cur * 100) / max
        return "Volume $label réglé à $pct %."
    }

    fun brightnessSet(levelPct: Int): String {
        if (!Settings.System.canWrite(act)) {
            val i = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)
                .setData(Uri.parse("package:" + act.packageName))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startAndWait(i)
            return "Autorise « Modifier les paramètres système » pour Sublime, puis relance ta commande."
        }
        val clamped = levelPct.coerceIn(1, 100)
        val value = ((clamped * 255) / 100).coerceIn(1, 255)
        try {
            Settings.System.putInt(act.contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(act.contentResolver, Settings.System.SCREEN_BRIGHTNESS, value)
        } catch (e: Exception) {
            throw OpError("Impossible de modifier la luminosité.")
        }
        return "Luminosité réglée à $clamped %."
    }

    fun findContacts(query: String): List<Pair<String, String>> {
        val f = fold(query)
        if (f.isEmpty()) throw OpError("Dis-moi quel contact chercher.")
        val out = ArrayList<Pair<String, String>>()
        val seen = HashSet<String>()
        val proj = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )
        val cursor = act.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            proj,
            null,
            null,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME + " ASC"
        ) ?: return out
        cursor.use { c ->
            val nameIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME)
            val numIdx = c.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (c.moveToNext()) {
                val n = if (nameIdx >= 0) c.getString(nameIdx) ?: "" else ""
                val num = if (numIdx >= 0) c.getString(numIdx) ?: "" else ""
                if (n.isBlank() || num.isBlank()) continue
                if (fold(n).contains(f)) {
                    val key = fold(n) + "|" + num.replace(Regex("\\s+"), "")
                    if (seen.add(key)) out.add(Pair(n, num))
                    if (out.size >= 10) break
                }
            }
        }
        return out
    }

    fun formatContacts(query: String): String {
        val list = findContacts(query)
        if (list.isEmpty()) return "Aucun contact trouvé pour « $query »."
        return "Contacts trouvés :\n" + list.joinToString("\n") { "• ${it.first} : ${it.second}" }
    }

    fun callContact(name: String): String {
        val list = findContacts(name)
        if (list.isEmpty()) throw OpError("Aucun contact trouvé pour « $name ».")
        val f = fold(name)
        val exact = list.filter { fold(it.first) == f }
        val chosen = if (exact.size == 1) exact[0] else if (list.size == 1) list[0] else null
        if (chosen == null) {
            return "Plusieurs contacts correspondent :\n" +
                list.take(6).joinToString("\n") { "• ${it.first} : ${it.second}" } +
                "\nPrécise le nom complet."
        }
        val numClean = chosen.second.replace(Regex("[\\s\\-.()]"), "")
        val hasCall = ContextCompat.checkSelfPermission(act, Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED
        if (hasCall) {
            val i = Intent(Intent.ACTION_CALL, Uri.fromParts("tel", numClean, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (startAndWait(i)) return "Appel lancé vers ${chosen.first} (${chosen.second})."
        }
        val i = Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", numClean, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(i)) throw OpError("Impossible d'ouvrir le composeur.")
        return "Composeur ouvert pour ${chosen.first} (${chosen.second}). Appuie sur « appeler »."
    }

    fun calendarList(): String {
        val now = System.currentTimeMillis()
        val end = now + 30L * 86_400_000L
        val proj = arrayOf(
            CalendarContract.Events.TITLE,
            CalendarContract.Events.DTSTART
        )
        val sel = "${CalendarContract.Events.DTSTART} >= ? AND ${CalendarContract.Events.DTSTART} <= ?"
        val args = arrayOf(now.toString(), end.toString())
        val items = ArrayList<String>()
        val fmt = SimpleDateFormat("dd/MM 'à' HH'h'mm", Locale.FRANCE)
        val cursor = act.contentResolver.query(
            CalendarContract.Events.CONTENT_URI,
            proj,
            sel,
            args,
            CalendarContract.Events.DTSTART + " ASC"
        ) ?: return "Impossible de lire le calendrier."
        cursor.use { c ->
            val tIdx = c.getColumnIndex(CalendarContract.Events.TITLE)
            val dIdx = c.getColumnIndex(CalendarContract.Events.DTSTART)
            while (c.moveToNext() && items.size < 10) {
                val title = if (tIdx >= 0) c.getString(tIdx) ?: "(sans titre)" else "(sans titre)"
                val dt = if (dIdx >= 0) c.getLong(dIdx) else 0L
                items.add("• ${fmt.format(Date(dt))} — $title")
            }
        }
        return if (items.isEmpty()) "Aucun événement prévu dans les 30 prochains jours." else "Prochains événements :\n" + items.joinToString("\n")
    }

    fun calendarAdd(title: String, startMs: Long): String {
        val cleanTitle = title.ifBlank { "Événement Sublime" }
        val start = if (startMs > 0L) startMs else System.currentTimeMillis() + 3_600_000L
        val i = Intent(Intent.ACTION_INSERT)
            .setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.Events.TITLE, cleanTitle)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 3_600_000L)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(i)) throw OpError("Aucune application Calendrier disponible.")
        return "Agenda ouvert pour créer « $cleanTitle ». Valide l'enregistrement."
    }

    fun openUrl(url: String): String {
        val trimmed = url.trim()
        val finalUrl = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(finalUrl)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(i)) throw OpError("Impossible d'ouvrir le lien $finalUrl.")
        return "Ouverture de $finalUrl dans le navigateur."
    }

    fun shareText(text: String): String {
        if (text.isBlank()) throw OpError("Dis-moi quel texte partager.")
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text)
        val chooser = Intent.createChooser(send, "Partager avec").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!startAndWait(chooser)) throw OpError("Impossible d'ouvrir le menu de partage.")
        return "Menu de partage ouvert."
    }
}
