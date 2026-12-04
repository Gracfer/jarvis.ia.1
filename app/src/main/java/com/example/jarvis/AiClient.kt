package com.example.jarvis

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AiException(message: String) : Exception(message)

/**
 * Habla con Gemini directamente (solo con tu clave API) o a través de tu propio servidor.
 * Todas las funciones son bloqueantes: llámalas desde un hilo secundario.
 */
class AiClient(private val prefs: Prefs) {

    fun isConfigured(): Boolean =
        if (prefs.mode == Prefs.MODE_SERVER) prefs.serverUrl.isNotBlank() else prefs.apiKey.isNotBlank()

    /** [history] debe terminar con el mensaje actual del usuario. */
    fun ask(history: List<Turn>): String =
        if (prefs.mode == Prefs.MODE_SERVER) askServer(history) else askGemini(history)

    private fun askGemini(history: List<Turn>): String {
        val turns = history.takeLast(12).dropWhile { it.role != "user" }
        if (turns.isEmpty()) throw AiException("El mensaje está vacío.")

        val contents = JSONArray()
        turns.forEach {
            contents.put(
                JSONObject().put("role", it.role)
                    .put("parts", JSONArray().put(JSONObject().put("text", it.text.take(4000))))
            )
        }
        val now = SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy, HH:mm", Locale("es", "CO")).format(Date())
        val system = SYSTEM_PROMPT + "\nFecha y hora actuales del usuario: $now."
        val body = JSONObject()
            .put("system_instruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("temperature", 0.7).put("maxOutputTokens", 2048))

        val model = prefs.model.trim().ifBlank { Prefs.DEFAULT_MODEL }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/" +
            URLEncoder.encode(model, "UTF-8") + ":generateContent"
        val (code, text) = post(url, body, mapOf("x-goog-api-key" to prefs.apiKey.trim()))

        val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        if (code !in 200..299) {
            val detail = json.optJSONObject("error")?.optString("message").orEmpty()
            throw AiException(
                when {
                    code == 400 && detail.contains("API key", true) ->
                        "La clave API no es válida. Revísala en los ajustes."
                    code == 400 -> "Gemini rechazó la petición. $detail".trim()
                    code == 401 || code == 403 -> "La clave API no tiene permiso o fue desactivada."
                    code == 404 -> "El modelo «$model» no existe o no está disponible. Cámbialo en ajustes."
                    code == 429 -> "Se alcanzó el límite de uso de Gemini. Espera un momento e inténtalo de nuevo."
                    code >= 500 -> "Gemini no está disponible ahora mismo. Inténtalo en unos minutos."
                    else -> "Error del proveedor de IA (HTTP $code)."
                }
            )
        }
        val candidates = json.optJSONArray("candidates")
        val parts = candidates?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
        val reply = buildString {
            if (parts != null) for (i in 0 until parts.length()) append(parts.optJSONObject(i)?.optString("text").orEmpty())
        }.trim()
        if (reply.isEmpty()) {
            val blocked = json.optJSONObject("promptFeedback")?.optString("blockReason").orEmpty()
            throw AiException(
                if (blocked.isNotEmpty()) "La respuesta fue bloqueada por los filtros de seguridad."
                else "La IA devolvió una respuesta vacía."
            )
        }
        return reply
    }

    private fun askServer(history: List<Turn>): String {
        val last = history.lastOrNull { it.role == "user" } ?: throw AiException("El mensaje está vacío.")
        val arr = JSONArray()
        history.takeLast(12).forEach { arr.put(JSONObject().put("role", it.role).put("text", it.text)) }
        val body = JSONObject().put("message", last.text).put("history", arr)
        val headers = HashMap<String, String>()
        if (prefs.serverToken.isNotBlank()) headers["Authorization"] = "Bearer " + prefs.serverToken.trim()

        val (code, text) = post(prefs.serverUrl.trim(), body, headers)
        val json = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        if (code !in 200..299) {
            val msg = json.optString("error")
            throw AiException(
                when {
                    code == 401 -> "El servidor rechazó el token. Revísalo en ajustes."
                    msg.isNotBlank() -> msg
                    else -> "El servidor respondió con error (HTTP $code)."
                }
            )
        }
        return json.optString("reply").ifBlank { throw AiException("No recibí una respuesta del servidor.") }
    }

    private fun post(url: String, body: JSONObject, headers: Map<String, String>): Pair<Int, String> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15000
            c.readTimeout = 60000
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            headers.forEach { (k, v) -> c.setRequestProperty(k, v) }
            c.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            c.disconnect()
        }
    }

    companion object {
        const val SYSTEM_PROMPT = """
Eres JARVIS, un asistente virtual amable, claro y competente, con un tono sereno y elegante.
Responde en español salvo que el usuario pida otro idioma.
Tus respuestas se leen en voz alta: sé breve (2 a 4 frases salvo que pidan más) y no uses markdown, listas con símbolos ni emojis.
Sé honesto: no afirmes que has ejecutado acciones que no puedes realizar.
La app puede hacer por sí sola: decir la hora y la fecha, abrir aplicaciones, buscar en Google o YouTube, poner alarmas y temporizadores, encender la linterna, subir o bajar el volumen, consultar la batería, abrir el marcador con un número y abrir mapas. Si el usuario pide algo así, indícale que lo diga con una frase directa, por ejemplo «abre WhatsApp».
No tienes acceso a contactos, mensajes, archivos ni a la cámara. Si piden algo fuera de tu alcance, explícalo con claridad.
Prioriza la privacidad y pide confirmación antes de acciones importantes.
"""
    }
}
