package com.sublime.assistant

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONObject

/** Réglages privés : interrupteurs de permissions, dossier de travail et config IA OpenRouter. */
class Prefs(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("sublime_prefs", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_AI_MODEL = "google/gemini-2.5-flash"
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

    fun aiEnabled(): Boolean = sp.getBoolean("ai_enabled", false)

    fun setAiEnabled(enabled: Boolean) {
        sp.edit().putBoolean("ai_enabled", enabled).apply()
    }

    fun aiApiKey(): String = sp.getString("ai_api_key", "") ?: ""

    fun setAiApiKey(key: String) {
        sp.edit().putString("ai_api_key", key.trim()).apply()
    }

    fun aiModel(): String = (sp.getString("ai_model", DEFAULT_AI_MODEL) ?: DEFAULT_AI_MODEL)
        .trim()
        .ifEmpty { DEFAULT_AI_MODEL }

    fun setAiModel(model: String) {
        val m = model.trim().ifEmpty { DEFAULT_AI_MODEL }
        sp.edit().putString("ai_model", m).apply()
    }

    /** Ne renvoie JAMAIS la clé API brute vers la WebView : seulement aiHasKey. */
    fun snapshot(): JSONObject {
        val o = JSONObject()
        for (g in GROUPS) o.put(g, allowed(g))
        o.put("folder", folderName())
        o.put("aiEnabled", aiEnabled())
        o.put("aiModel", aiModel())
        o.put("aiHasKey", aiApiKey().isNotEmpty())
        return o
    }
}
