package com.sublime.assistant

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Client léger OpenRouter (chat/completions) via HttpURLConnection.
 * Aucune dépendance externe. La clé API ne quitte jamais le code Kotlin.
 */
object OpenRouter {

    private const val ENDPOINT = "https://openrouter.ai/api/v1/chat/completions"
    private const val SYSTEM_PROMPT =
        "Tu es Sublime, un assistant personnel intelligent, clair et concis intégré à une application Android. " +
            "Réponds en français naturel et structuré. " +
            "Si l'utilisateur demande une action directe sur son téléphone (lampe, volume, luminosité, batterie, " +
            "rappels, minuteur, alarme, fichiers, contacts, agenda, ouvrir une appli), indique-lui brièvement la commande " +
            "courte à utiliser si besoin (par exemple : « allume la lampe », « batterie », « volume 60% », « appelle maman », " +
            "« mon agenda », « liste mes fichiers »). Sinon, réponds pleinement comme un assistant IA avancé."

    fun ask(prefs: Prefs, message: String, history: JSONArray?, cancel: AtomicBoolean): String {
        val apiKey = prefs.aiApiKey()
        if (apiKey.isBlank()) {
            throw OpError("Aucune clé API OpenRouter configurée. Ajoute-la dans ⚙️ Réglages.")
        }
        val model = prefs.aiModel()
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))

        if (history != null) {
            val start = (history.length() - 12).coerceAtLeast(0)
            for (i in start until history.length()) {
                val item = history.optJSONObject(i) ?: continue
                val roleRaw = item.optString("role", "")
                val content = item.optString("text", "").trim()
                if (content.isEmpty()) continue
                val role = if (roleRaw == "user") "user" else "assistant"
                messages.put(JSONObject().put("role", role).put("content", content.take(4000)))
            }
        }
        messages.put(JSONObject().put("role", "user").put("content", message.take(4000)))

        val body = JSONObject()
            .put("model", model)
            .put("messages", messages)
            .put("max_tokens", 1024)
            .put("temperature", 0.7)

        var conn: HttpURLConnection? = null
        try {
            if (cancel.get()) throw OpError("Requête annulée.")
            conn = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15_000
                readTimeout = 40_000
                doOutput = true
                setRequestProperty("Authorization", "Bearer $apiKey")
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("HTTP-Referer", "https://github.com/konigdev10/Sublime")
                setRequestProperty("X-Title", "Sublime Android")
            }

            OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                writer.write(body.toString())
                writer.flush()
            }

            if (cancel.get()) throw OpError("Requête annulée.")
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val raw = if (stream != null) {
                BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
            } else {
                ""
            }

            if (code !in 200..299) {
                val detail = try {
                    JSONObject(raw).optJSONObject("error")?.optString("message", "").orEmpty()
                } catch (_: Exception) {
                    ""
                }
                val msg = when (code) {
                    401 -> "Clé API OpenRouter invalide (401). Vérifie-la dans ⚙️ Réglages."
                    402 -> "Crédits OpenRouter insuffisants (402). Choisis un modèle gratuit (:free) ou recharge ton compte."
                    404 -> "Modèle introuvable ($model). Vérifie le nom du modèle dans ⚙️ Réglages."
                    429 -> "Trop de requêtes (429). Réessaie dans quelques secondes."
                    else -> "Erreur OpenRouter ($code)" + if (detail.isNotBlank()) " : $detail" else "."
                }
                throw OpError(msg)
            }

            val json = JSONObject(raw)
            val choices = json.optJSONArray("choices")
            val content = choices
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                ?.trim()
                .orEmpty()
            if (content.isEmpty()) {
                throw OpError("OpenRouter a renvoyé une réponse vide.")
            }
            return content
        } catch (e: OpError) {
            throw e
        } catch (_: UnknownHostException) {
            throw OpError("Pas de connexion Internet pour contacter OpenRouter.")
        } catch (_: SocketTimeoutException) {
            throw OpError("Délai dépassé : OpenRouter met trop de temps à répondre.")
        } catch (e: Exception) {
            throw OpError("Erreur réseau OpenRouter : " + (e.message ?: e.javaClass.simpleName))
        } finally {
            conn?.disconnect()
        }
    }
}
