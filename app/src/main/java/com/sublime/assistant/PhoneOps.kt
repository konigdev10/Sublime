package com.sublime.assistant

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.net.Uri
import android.provider.AlarmClock
import android.provider.Settings
import java.text.Normalizer
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Actions sur le téléphone. Aucune ne contourne une protection d'Android :
 * les réglages s'ouvrent à l'écran (c'est toi qui changes), le composeur s'ouvre
 * (c'est toi qui appuies sur « appeler »).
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
}
