package com.sublime.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Réglages privés : interrupteurs de permissions + dossier de travail choisi. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("sublime_prefs", Context.MODE_PRIVATE)

    companion object {
        val GROUPS = listOf("files", "apps", "reminders", "calls", "voice")
        val GROUP_LABELS = mapOf(
            "files" to "Fichiers",
            "apps" to "Applications et réglages",
            "reminders" to "Rappels et alarmes",
            "calls" to "Appels",
            "voice" to "Voix"
        )
    }

    fun allowed(group: String): Boolean = sp.getBoolean("perm_$group", true)

    fun setAllowed(group: String, value: Boolean) {
        if (group in GROUPS) sp.edit().putBoolean("perm_$group", value).apply()
    }

    fun folderUri(): String? = sp.getString("folder_uri", null)

    fun folderName(): String = sp.getString("folder_name", "") ?: ""

    fun setFolder(uri: String?, name: String) {
        sp.edit().putString("folder_uri", uri).putString("folder_name", name).apply()
    }

    fun snapshot(): JSONObject {
        val o = JSONObject()
        for (g in GROUPS) o.put(g, allowed(g))
        o.put("folder", folderName())
        return o
    }
}
