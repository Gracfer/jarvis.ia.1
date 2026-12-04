package com.example.jarvis

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.MediaStore
import android.provider.Settings
import java.net.URLEncoder
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Minúsculas, sin tildes ni signos, con espacios simples. */
internal fun normalizeText(s: String): String =
    Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
        .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
        .replace(Regex("[¿?¡!.,;:]"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

/**
 * Acciones que se resuelven en el propio teléfono, sin enviar nada a internet.
 * [handle] devuelve la respuesta a decir en voz alta, o null si no es un comando local.
 * Todo lo que toca apps externas (alarma, marcador, mapas) abre la app para que TÚ confirmes.
 */
class LocalCommands(private val activity: Activity) {

    private val localeCo = Locale("es", "CO")

    fun handle(raw: String): String? {
        val n = normalizeText(raw)
        if (n.isEmpty()) return null

        return when {
            Regex("^(que )?hora (es|son)|dime la hora|^hora$").containsMatchIn(n) ->
                "Son las " + SimpleDateFormat("HH:mm", localeCo).format(Date())

            Regex("que fecha|que dia es( hoy)?$|fecha de hoy|^fecha$").containsMatchIn(n) ->
                "Hoy es " + SimpleDateFormat("EEEE d 'de' MMMM 'de' yyyy", localeCo).format(Date())

            n.contains("bateria") -> battery()

            n.contains("linterna") -> torch(!Regex("apaga|desactiva|quita|cierra").containsMatchIn(n))

            Regex("(sube|subir|aumenta|mas) (el )?volumen").containsMatchIn(n) -> volume(true)
            Regex("(baja|bajar|reduce|menos) (el )?volumen").containsMatchIn(n) -> volume(false)

            n.contains("alarma") && Regex("pon|programa|crea|configura|despiert|activa").containsMatchIn(n) -> alarm(n)

            Regex("temporizador|cronometro|timer|avisame en").containsMatchIn(n) -> timer(n)

            Regex("^(llama|llamar|marca|marcar)( a| al)? [\\d ]{6,}$").containsMatchIn(n) -> dial(n)

            Regex("^(llevame a|navega a|navegar a|como llegar a|ruta a|ruta hasta|mapa de) (.+)$").find(n) != null ->
                navigate(Regex("^(llevame a|navega a|navegar a|como llegar a|ruta a|ruta hasta|mapa de) (.+)$").find(n)!!.groupValues[2])

            Regex("^(busca|buscar|googlea) en youtube (.+)$").find(n) != null -> {
                val q = Regex("^(busca|buscar|googlea) en youtube (.+)$").find(n)!!.groupValues[2]
                openUrl("https://www.youtube.com/results?search_query=" + enc(q), "Buscando $q en YouTube.")
            }

            Regex("^(abre|abrir|abreme|lanza|inicia|iniciar|ejecuta) ").containsMatchIn(n) -> openApp(n)

            Regex("^(busca|buscar|googlea) (en google )?(.+)$").find(n) != null -> {
                val q = Regex("^(busca|buscar|googlea) (en google )?(.+)$").find(n)!!.groupValues[3]
                openUrl("https://www.google.com/search?q=" + enc(q), "Buscando $q.")
            }

            Regex("que puedes hacer|^ayuda$|que comandos|en que me ayudas").containsMatchIn(n) -> HELP
            else -> null
        }
    }

    // ---------- acciones ----------

    private fun battery(): String {
        val bm = activity.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        val pct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        val sticky = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = (sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        return "La batería está al $pct por ciento" + if (plugged) " y se está cargando." else "."
    }

    private fun torch(on: Boolean): String = try {
        val cm = activity.getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val id = cm.cameraIdList.firstOrNull {
            cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        }
        if (id == null) "Este dispositivo no tiene linterna."
        else {
            cm.setTorchMode(id, on)
            if (on) "Linterna encendida." else "Linterna apagada."
        }
    } catch (_: Exception) {
        "No pude controlar la linterna. Puede que otra app esté usando la cámara."
    }

    private fun volume(up: Boolean): String {
        val am = activity.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.adjustStreamVolume(
            AudioManager.STREAM_MUSIC,
            if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER,
            AudioManager.FLAG_SHOW_UI
        )
        return if (up) "Volumen subido." else "Volumen bajado."
    }

    private fun alarm(n: String): String {
        val t = parseTime(n) ?: return "No entendí la hora. Di por ejemplo: pon una alarma a las 7:30 de la mañana."
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, t.first)
            .putExtra(AlarmClock.EXTRA_MINUTES, t.second)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS")
        return launch(i, "Configurando la alarma para las %02d:%02d. Confírmala en el reloj.".format(t.first, t.second))
    }

    private fun timer(n: String): String {
        var seconds = 0
        if (n.contains("media hora")) seconds += 1800
        Regex("(\\d+|un|una|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|quince|veinte|treinta|cuarenta|cincuenta|sesenta)\\s*(horas?|minutos?|min|segundos?|seg)\\b")
            .findAll(n).forEach {
                val v = number(it.groupValues[1])
                val u = it.groupValues[2]
                seconds += when {
                    u.startsWith("hora") -> v * 3600
                    u.startsWith("min") -> v * 60
                    else -> v
                }
            }
        if (seconds <= 0) return "No entendí la duración. Di por ejemplo: temporizador de 5 minutos."
        val i = Intent(AlarmClock.ACTION_SET_TIMER)
            .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_MESSAGE, "JARVIS")
        return launch(i, "Temporizador de " + spoken(seconds) + ". Confírmalo en el reloj.")
    }

    private fun dial(n: String): String {
        val digits = n.filter { it.isDigit() }
        return launch(
            Intent(Intent.ACTION_DIAL, Uri.parse("tel:$digits")),
            "Abriendo el marcador con ese número. Tú decides si llamar."
        )
    }

    private fun navigate(place: String): String =
        launch(Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=" + enc(place))), "Buscando $place en el mapa.")

    private fun openUrl(url: String, say: String): String =
        launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)), say)

    private fun openApp(n: String): String {
        val target = Regex("^(abre|abrir|abreme|lanza|inicia|iniciar|ejecuta) (la aplicacion (de )?|la app (de )?|el |la )?(.+)$")
            .find(n)?.groupValues?.get(5)?.trim().orEmpty()
        if (target.isEmpty()) return "¿Qué aplicación quieres abrir?"

        when (target) {
            "camara" -> return launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), "Abriendo la cámara.")
            "configuracion", "ajustes" -> return launch(Intent(Settings.ACTION_SETTINGS), "Abriendo los ajustes.")
        }
        findApp(target)?.let { (label, intent) -> return launch(intent, "Abriendo $label.") }

        return when (target) {
            "youtube" -> openUrl("https://www.youtube.com", "Abriendo YouTube.")
            "google" -> openUrl("https://www.google.com", "Abriendo Google.")
            "maps", "mapas", "google maps" -> openUrl("https://maps.google.com", "Abriendo Maps.")
            else -> "No encontré una aplicación llamada $target."
        }
    }

    // ---------- utilidades ----------

    private fun findApp(query: String): Pair<String, Intent>? {
        val pm = activity.packageManager
        val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(main, 0).map {
            Triple(it.loadLabel(pm).toString(), normalizeText(it.loadLabel(pm).toString()), it.activityInfo.packageName)
        }
        val hit = apps.firstOrNull { it.second == query }
            ?: apps.firstOrNull { it.second.startsWith(query) }
            ?: apps.firstOrNull { query.length >= 3 && it.second.contains(query) }
            ?: apps.firstOrNull { it.second.length >= 3 && query.contains(it.second) }
            ?: return null
        val intent = pm.getLaunchIntentForPackage(hit.third) ?: return null
        return hit.first to intent
    }

    private fun launch(intent: Intent, say: String): String = try {
        activity.startActivity(intent)
        say
    } catch (_: ActivityNotFoundException) {
        "No hay ninguna aplicación en este teléfono que pueda hacer eso."
    } catch (_: Exception) {
        "No pude completar esa acción."
    }

    private fun parseTime(n: String): Pair<Int, Int>? {
        var h: Int
        var m: Int
        val colon = Regex("(\\d{1,2})\\s*[:h]\\s*(\\d{2})").find(n)
        if (colon != null) {
            h = colon.groupValues[1].toInt()
            m = colon.groupValues[2].toInt()
        } else {
            val x = Regex("(?:a las|a la|para las|para la)\\s*(\\d{1,2})(?:\\s*y\\s*(media|cuarto|\\d{1,2}))?").find(n)
                ?: return null
            h = x.groupValues[1].toInt()
            m = when (val g = x.groupValues[2]) {
                "" -> 0
                "media" -> 30
                "cuarto" -> 15
                else -> g.toInt()
            }
        }
        val pm = Regex("de la tarde|de la noche|\\bpm\\b|\\bp m\\b").containsMatchIn(n)
        val am = Regex("de la manana|de la madrugada|\\bam\\b|\\ba m\\b").containsMatchIn(n)
        if (pm && h in 1..11) h += 12
        if (am && h == 12) h = 0
        return if (h in 0..23 && m in 0..59) h to m else null
    }

    private fun number(token: String): Int = when (token) {
        "un", "una" -> 1; "dos" -> 2; "tres" -> 3; "cuatro" -> 4; "cinco" -> 5
        "seis" -> 6; "siete" -> 7; "ocho" -> 8; "nueve" -> 9; "diez" -> 10
        "quince" -> 15; "veinte" -> 20; "treinta" -> 30; "cuarenta" -> 40
        "cincuenta" -> 50; "sesenta" -> 60
        else -> token.toIntOrNull() ?: 0
    }

    private fun spoken(seconds: Int): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return listOfNotNull(
            if (h > 0) "$h hora" + if (h > 1) "s" else "" else null,
            if (m > 0) "$m minuto" + if (m > 1) "s" else "" else null,
            if (s > 0) "$s segundo" + if (s > 1) "s" else "" else null
        ).joinToString(" y ")
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    companion object {
        const val HELP =
            "Puedo decir la hora y la fecha, abrir aplicaciones, buscar en Google o YouTube, " +
                "poner alarmas y temporizadores, encender la linterna, cambiar el volumen, " +
                "decirte la batería, abrir el marcador o el mapa, y conversar sobre cualquier tema."
    }
}
