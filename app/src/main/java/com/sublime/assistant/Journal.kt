package com.sublime.assistant

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Journal des actions (fichier privé de l'application). Ne contient jamais le contenu des fichiers. */
class Journal(ctx: Context) {
    private val file = File(ctx.applicationContext.filesDir, "journal.jsonl")

    @Synchronized
    fun add(action: String, detail: String, ok: Boolean) {
        try {
            val o = JSONObject()
            o.put("t", System.currentTimeMillis())
            o.put("a", action)
            o.put("d", detail.take(200))
            o.put("ok", ok)
            file.appendText(o.toString() + "\n")
            if (file.length() > 400_000L) {
                val lines = file.readLines()
                file.writeText(lines.takeLast(lines.size / 2).joinToString("\n") + "\n")
            }
        } catch (e: Exception) {
            // le journal ne doit jamais faire échouer une action
        }
    }

    @Synchronized
    fun last(n: Int): String {
        if (!file.exists()) return "Le journal est vide."
        val fmt = SimpleDateFormat("dd/MM HH:mm", Locale.FRANCE)
        val lines = try { file.readLines() } catch (e: Exception) { emptyList() }
        val out = ArrayList<String>()
        for (line in lines.takeLast(n)) {
            try {
                val o = JSONObject(line)
                val mark = if (o.optBoolean("ok")) "✔" else "✘"
                out.add(fmt.format(Date(o.optLong("t"))) + " " + mark + " " + o.optString("a") + " — " + o.optString("d"))
            } catch (e: Exception) {
                // ligne abîmée : ignorée
            }
        }
        return if (out.isEmpty()) "Le journal est vide." else "Dernières actions :\n" + out.joinToString("\n")
    }
}
