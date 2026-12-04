package com.example.jarvis

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class Turn(val role: String, val text: String)

/** Ajustes y historial guardados en el almacenamiento privado de la app. */
class Prefs(context: Context) {
    private val sp = context.applicationContext
        .getSharedPreferences("jarvis_settings", Context.MODE_PRIVATE)

    var mode: String
        get() = sp.getString("mode", MODE_DIRECT) ?: MODE_DIRECT
        set(v) { sp.edit().putString("mode", v).apply() }

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) { sp.edit().putString("api_key", v).apply() }

    var model: String
        get() = sp.getString("model", DEFAULT_MODEL) ?: DEFAULT_MODEL
        set(v) { sp.edit().putString("model", v).apply() }

    var serverUrl: String
        get() = sp.getString("server_url", DEFAULT_SERVER) ?: DEFAULT_SERVER
        set(v) { sp.edit().putString("server_url", v).apply() }

    var serverToken: String
        get() = sp.getString("server_token", "") ?: ""
        set(v) { sp.edit().putString("server_token", v).apply() }

    var voiceName: String
        get() = sp.getString("voice_name", "") ?: ""
        set(v) { sp.edit().putString("voice_name", v).apply() }

    var voiceOn: Boolean
        get() = sp.getBoolean("voice_on", true)
        set(v) { sp.edit().putBoolean("voice_on", v).apply() }

    fun loadHistory(): List<Turn> = try {
        val arr = JSONArray(sp.getString("history", "[]"))
        (0 until arr.length()).mapNotNull {
            val o = arr.optJSONObject(it) ?: return@mapNotNull null
            val role = o.optString("role")
            val text = o.optString("text")
            if ((role == "user" || role == "model") && text.isNotBlank()) Turn(role, text) else null
        }
    } catch (_: Exception) {
        emptyList()
    }

    fun saveHistory(list: List<Turn>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("role", it.role).put("text", it.text)) }
        sp.edit().putString("history", arr.toString()).apply()
    }

    companion object {
        const val MODE_DIRECT = "direct"
        const val MODE_SERVER = "server"
        const val DEFAULT_MODEL = "gemini-2.5-flash"
        const val DEFAULT_SERVER = "http://10.0.2.2:3000/chat"
    }
}
