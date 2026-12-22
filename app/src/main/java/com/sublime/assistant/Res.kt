package com.sublime.assistant

import org.json.JSONObject

/** Résultat d'une action, renvoyé à la page. */
data class Res(val ok: Boolean, val text: String, val data: JSONObject? = null) {
    companion object {
        fun ok(text: String, data: JSONObject? = null) = Res(true, text, data)
        fun fail(text: String) = Res(false, text, null)
    }
}

/** Erreur « attendue » : son message est montré tel quel à l'utilisateur. */
class OpError(message: String) : Exception(message)
