package com.sublime.assistant

import android.Manifest
import android.webkit.JavascriptInterface
import android.webkit.WebView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Pont entre la page (JavaScript) et Android. TOUTES les règles de sécurité sont appliquées ICI,
 * en Kotlin, pas seulement dans la page : permissions désactivables, journal, arrêt immédiat.
 */
class Bridge(private val act: MainActivity, private val webView: WebView) {

    private val prefs = Prefs(act)
    private val journal = Journal(act)
    private val cancel = AtomicBoolean(false)
    private val files = FileOps(act, prefs, cancel)
    private val phone = PhoneOps(act)
    private val exec = Executors.newSingleThreadExecutor()

    /** Arrêt immédiat : exécuté sur le fil du pont, donc jamais bloqué par une action longue. */
    @JavascriptInterface
    fun stop() {
        cancel.set(true)
        act.stopSpeaking()
    }

    @JavascriptInterface
    fun call(id: String, action: String, paramsJson: String) {
        exec.execute {
            cancel.set(false)
            val p = try { JSONObject(paramsJson) } catch (e: Exception) { JSONObject() }
            val done = AtomicBoolean(false)
            val finish: (Res) -> Unit = { r ->
                if (done.compareAndSet(false, true)) {
                    logAction(action, p, r)
                    reply(id, r)
                }
            }
            try {
                route(action, p, finish)
            } catch (e: OpError) {
                finish(Res.fail(e.message ?: "Erreur."))
            } catch (e: Exception) {
                finish(Res.fail("Erreur inattendue : " + (e.message ?: e.javaClass.simpleName)))
            }
        }
    }

    private fun groupOf(action: String): String? = when {
        action.startsWith("fs.") -> "files"
        action.startsWith("app.") || action.startsWith("settings.") || action.startsWith("torch.") ||
            action.startsWith("battery.") || action.startsWith("device.") ||
            action.startsWith("volume.") || action.startsWith("brightness.") ||
            action == "url.open" || action == "share.text" || action == "perm.allFiles" -> "apps"
        action.startsWith("reminder.") || action.startsWith("timer.") || action.startsWith("alarm.") ||
            action.startsWith("calendar.") -> "reminders"
        action == "dial" || action.startsWith("contact.") || action == "call.direct" -> "calls"
        action.startsWith("tts.") || action.startsWith("stt.") -> "voice"
        else -> null
    }

    private fun fmt(ms: Long): String = SimpleDateFormat("dd/MM 'à' HH'h'mm", Locale.FRANCE).format(Date(ms))

    private fun route(action: String, p: JSONObject, finish: (Res) -> Unit) {
        val group = groupOf(action)
        if (group != null && !prefs.allowed(group)) {
            throw OpError("La permission « " + (Prefs.GROUP_LABELS[group] ?: group) + " » est désactivée dans les réglages de Sublime.")
        }
        when (action) {
            "fs.pick" -> act.pickFolder { uri ->
                if (uri == null) {
                    finish(Res.fail("Choix du dossier annulé."))
                } else {
                    try {
                        val name = files.adopt(uri)
                        finish(Res.ok("Dossier de travail : « $name ». Je ne toucherai à rien en dehors.", prefs.snapshot()))
                    } catch (e: Exception) {
                        finish(Res.fail("Android n'autorise pas ce dossier. Choisis ou crée un sous-dossier (par exemple « Sublime » dans Documents)."))
                    }
                }
            }
            "fs.info" -> finish(Res.ok(files.info(), prefs.snapshot()))
            "fs.list" -> finish(Res.ok(files.list(p)))
            "fs.mkdir" -> finish(Res.ok(files.mkdir(p)))
            "fs.rename" -> finish(Res.ok(files.rename(p)))
            "fs.move" -> finish(Res.ok(files.move(p)))
            "fs.copy" -> finish(Res.ok(files.copy(p)))
            "fs.trash" -> finish(Res.ok(files.trash(p)))
            "fs.emptyTrash" -> finish(Res.ok(files.emptyTrash()))
            "fs.restore" -> finish(Res.ok(files.restore(p)))
            "fs.read" -> finish(Res.ok(files.read(p)))
            "fs.write" -> finish(Res.ok(files.write(p)))
            "fs.replace" -> finish(Res.ok(files.replace(p)))
            "fs.find" -> finish(Res.ok(files.find(p)))
            "fs.organize" -> finish(Res.ok(files.organize(p)))
            "fs.batchRename" -> finish(Res.ok(files.batchRename(p)))

            "app.open" -> finish(Res.ok(phone.openApp(p.optString("name", ""))))
            "settings.open" -> finish(Res.ok(phone.openSettings(p.optString("which", "general"))))
            "torch.set" -> finish(Res.ok(phone.torch(p.optBoolean("on", false))))
            "battery.status" -> finish(Res.ok(phone.batteryStatus()))
            "device.info" -> finish(Res.ok(phone.deviceInfo()))
            "volume.get" -> finish(Res.ok(phone.volumeGet(p.optString("stream", "media"))))
            "volume.set" -> finish(Res.ok(phone.volumeSet(p.optString("mode", "set"), p.optInt("level", 50), p.optString("stream", "media"))))
            "brightness.set" -> finish(Res.ok(phone.brightnessSet(p.optInt("level", 50))))
            "url.open" -> finish(Res.ok(phone.openUrl(p.optString("url", ""))))
            "share.text" -> finish(Res.ok(phone.shareText(p.optString("text", ""))))
            "perm.allFiles" -> finish(Res.ok(phone.openAllFilesPermission()))
            "timer.set" -> finish(Res.ok(phone.timer(p.optInt("seconds", 0))))
            "alarm.set" -> finish(Res.ok(phone.alarm(p.optInt("hour", -1), p.optInt("minute", -1))))
            "dial" -> finish(Res.ok(phone.dial(p.optString("number", ""))))
            "call.direct" -> act.ensurePermission(Manifest.permission.CALL_PHONE) { _ ->
                try {
                    finish(Res.ok(phone.callDirectOrDial(p.optString("number", ""))))
                } catch (e: OpError) {
                    finish(Res.fail(e.message ?: "Erreur."))
                }
            }
            "contact.find" -> act.ensurePermission(Manifest.permission.READ_CONTACTS) { granted ->
                if (!granted) {
                    finish(Res.fail("Autorise l'accès aux contacts pour rechercher un numéro."))
                } else {
                    try {
                        finish(Res.ok(phone.formatContacts(p.optString("query", ""))))
                    } catch (e: OpError) {
                        finish(Res.fail(e.message ?: "Erreur."))
                    }
                }
            }
            "contact.call" -> act.ensurePermission(Manifest.permission.READ_CONTACTS) { granted ->
                if (!granted) {
                    finish(Res.fail("Autorise l'accès aux contacts pour appeler par nom."))
                } else {
                    act.ensurePermission(Manifest.permission.CALL_PHONE) { _ ->
                        try {
                            finish(Res.ok(phone.callContact(p.optString("name", ""))))
                        } catch (e: OpError) {
                            finish(Res.fail(e.message ?: "Erreur."))
                        }
                    }
                }
            }
            "calendar.list" -> act.ensurePermission(Manifest.permission.READ_CALENDAR) { granted ->
                if (!granted) {
                    finish(Res.fail("Autorise l'accès au calendrier pour lire tes événements."))
                } else {
                    try {
                        finish(Res.ok(phone.calendarList()))
                    } catch (e: OpError) {
                        finish(Res.fail(e.message ?: "Erreur."))
                    }
                }
            }
            "calendar.add" -> finish(Res.ok(phone.calendarAdd(p.optString("title", ""), p.optLong("atMs", 0L))))

            "reminder.add" -> {
                val at = p.optLong("atMs", 0L)
                val text = p.optString("text", "Rappel").ifBlank { "Rappel" }
                if (at < System.currentTimeMillis() - 60_000L) throw OpError("Cette heure est déjà passée.")
                act.ensureNotifications { granted ->
                    try {
                        val item = Reminders.add(act, at, text)
                        val warn = if (granted) "" else "\nAttention : les notifications sont refusées, le rappel ne s'affichera pas. Autorise-les dans les réglages d'Android."
                        finish(Res.ok("Rappel programmé : « " + item.text + " » le " + fmt(item.at) + ". L'heure peut varier de quelques minutes selon l'économie d'énergie." + warn))
                    } catch (e: OpError) {
                        finish(Res.fail(e.message ?: "Erreur."))
                    } catch (e: Exception) {
                        finish(Res.fail("Impossible de programmer le rappel."))
                    }
                }
            }
            "reminder.list" -> {
                val list = Reminders.all(act)
                finish(Res.ok(if (list.isEmpty()) "Aucun rappel programmé." else "Rappels :\n" + list.joinToString("\n") { "• " + fmt(it.at) + " — " + it.text }))
            }
            "reminder.cancelAll" -> finish(Res.ok(Reminders.cancelAll(act).toString() + " rappel(s) annulé(s)."))

            "tts.speak" -> {
                val err = act.speak(p.optString("text", ""))
                finish(if (err == null) Res.ok("") else Res.fail(err))
            }
            "tts.stop" -> {
                act.stopSpeaking()
                finish(Res.ok(""))
            }
            "stt.listen" -> act.listen { text, err ->
                if (text != null) finish(Res.ok(text)) else finish(Res.fail(err ?: "Je n'ai rien entendu."))
            }

            "journal.get" -> finish(Res.ok(journal.last(p.optInt("n", 10).coerceIn(1, 50))))
            "ai.get" -> finish(Res.ok("", prefs.snapshot()))
            "ai.config" -> {
                if (p.has("enabled")) prefs.setAiEnabled(p.optBoolean("enabled", false))
                if (p.has("model")) prefs.setAiModel(p.optString("model", Prefs.DEFAULT_AI_MODEL))
                if (p.optBoolean("clearKey", false)) {
                    prefs.setAiApiKey("")
                    prefs.setAiEnabled(false)
                } else if (p.has("apiKey")) {
                    val key = p.optString("apiKey", "").trim()
                    if (key.isNotEmpty()) prefs.setAiApiKey(key)
                }
                val note = if (prefs.aiEnabled() && prefs.aiApiKey().isNotEmpty()) {
                    "IA OpenRouter activée (" + prefs.aiModel() + ")."
                } else if (prefs.aiEnabled() && prefs.aiApiKey().isEmpty()) {
                    "Ajoute une clé API OpenRouter pour activer l'IA."
                } else {
                    "Réglages IA enregistrés (mode hors ligne actif)."
                }
                finish(Res.ok(note, prefs.snapshot()))
            }
            "ai.ask" -> {
                val msg = p.optString("message", "").trim()
                if (msg.isEmpty()) throw OpError("Message vide.")
                if (!prefs.aiEnabled()) throw OpError("L'IA OpenRouter est désactivée dans ⚙️ Réglages.")
                val answer = OpenRouter.ask(prefs, msg, p.optJSONArray("history"), cancel)
                finish(Res.ok(answer))
            }
            "perm.get" -> {
                val sb = StringBuilder("Permissions de Sublime :\n")
                for (g in Prefs.GROUPS) {
                    sb.append("• ").append(Prefs.GROUP_LABELS[g] ?: g).append(" : ").append(if (prefs.allowed(g)) "activée" else "désactivée").append("\n")
                }
                sb.append("Dossier de travail : ").append(if (prefs.folderName().isEmpty()) "aucun" else prefs.folderName())
                sb.append("\nSublime n'a pas d'accès Internet et ne lit pas tes mots de passe.")
                finish(Res.ok(sb.toString(), prefs.snapshot()))
            }
            "perm.set" -> {
                val key = p.optString("key", "")
                if (key !in Prefs.GROUPS) throw OpError("Permission inconnue.")
                prefs.setAllowed(key, p.optBoolean("value", true))
                finish(Res.ok("", prefs.snapshot()))
            }
            else -> throw OpError("Action inconnue : $action")
        }
    }

    private fun logAction(action: String, p: JSONObject, r: Res) {
        if (action == "perm.get" || action == "journal.get" || action == "fs.info" || action == "ai.get") return
        val keys = listOf("path", "dest", "newName", "name", "query", "ext", "prefix", "which", "seconds", "hour", "minute", "dry", "model")
        val parts = ArrayList<String>()
        for (k in keys) if (p.has(k)) parts.add(k + "=" + p.opt(k))
        if (action == "dial") parts.add("numéro=…" + p.optString("number", "").takeLast(3))
        if (action == "perm.set") parts.add(p.optString("key", "") + "=" + p.optBoolean("value", true))
        if (action == "ai.config") parts.add("enabled=" + p.optBoolean("enabled", false))
        if (!r.ok) parts.add("→ " + r.text.take(80))
        journal.add(action, parts.joinToString(" "), r.ok)
    }

    private fun reply(id: String, r: Res) {
        val payload = JSONObject()
        payload.put("ok", r.ok)
        payload.put("text", r.text)
        if (r.data != null) payload.put("data", r.data)
        val js = "window.__sublimeResult(" + JSONObject.quote(id) + "," + JSONObject.quote(payload.toString()) + ");"
        webView.post { webView.evaluateJavascript(js, null) }
    }
}
