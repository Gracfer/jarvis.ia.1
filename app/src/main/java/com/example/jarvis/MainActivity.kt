package com.example.jarvis

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity(), TextToSpeech.OnInitListener {

    private lateinit var prefs: Prefs
    private lateinit var ai: AiClient
    private lateinit var local: LocalCommands
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val history = mutableListOf<Turn>()

    private lateinit var statusText: TextView
    private lateinit var chat: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var listenButton: Button
    private lateinit var sendButton: Button
    private lateinit var wakeButton: Button
    private lateinit var voiceToggle: TextView
    private lateinit var orb: HoloOrbView

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var spanishVoices: List<Voice> = emptyList()
    private var utteranceSeq = 0
    private var recognizer: SpeechRecognizer? = null

    private var wakeMode = false
    private var manualListening = false
    private var recognizerBusy = false
    private var speaking = false
    private var busy = false
    private var awaitingCommand = false
    private var errorStreak = 0
    private var pendingAfterPermission: (() -> Unit)? = null
    private val clearAwaiting = Runnable { awaitingCommand = false }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    // ------------------------------------------------------------ ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        ai = AiClient(prefs)
        local = LocalCommands(this)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        buildInterface()
        tts = TextToSpeech(this, this)
        setupRecognizer()
        history.addAll(prefs.loadHistory())
        restoreChat()
    }

    override fun onPause() {
        if (wakeMode) {
            stopRecognition()
            setStatus("ESCUCHA PAUSADA AL SALIR DE LA APP")
        }
        awaitingCommand = false
        tts?.stop()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (wakeMode) handler.postDelayed({ startWakeListening() }, 700)
    }

    override fun onDestroy() {
        wakeMode = false
        handler.removeCallbacksAndMessages(null)
        stopRecognition()
        recognizer?.destroy()
        tts?.stop()
        tts?.shutdown()
        executor.shutdownNow()
        super.onDestroy()
    }

    // ------------------------------------------------------------ interfaz

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(Color.rgb(5, 20, 43), BG, Color.rgb(2, 7, 18))
            )
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val l: Int; val t: Int; val r: Int; val b: Int
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val i = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                l = i.left; t = i.top; r = i.right; b = i.bottom
            } else {
                @Suppress("DEPRECATION") run {
                    l = insets.systemWindowInsetLeft; t = insets.systemWindowInsetTop
                    r = insets.systemWindowInsetRight; b = insets.systemWindowInsetBottom
                }
            }
            v.setPadding(dp(16) + l, dp(10) + t, dp(16) + r, dp(10) + b)
            insets
        }

        // cabecera
        val header = FrameLayout(this)
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        titleBox.addView(TextView(this).apply {
            text = "J.A.R.V.I.S"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(CYAN)
            letterSpacing = 0.18f
            typeface = Typeface.create("sans-serif-light", Typeface.BOLD)
        })
        titleBox.addView(TextView(this).apply {
            text = "JUST A RATHER VERY INTELLIGENT SYSTEM"
            textSize = 8.5f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(115, 181, 211))
            letterSpacing = 0.12f
        })
        header.addView(titleBox, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        voiceToggle = iconButton(if (prefs.voiceOn) "🔊" else "🔇") { toggleVoice() }
        header.addView(voiceToggle, FrameLayout.LayoutParams(-2, -2, Gravity.START or Gravity.CENTER_VERTICAL))
        header.addView(iconButton("⚙") { showSettings() }, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL))
        root.addView(header, LinearLayout.LayoutParams(-1, -2))

        statusText = TextView(this).apply {
            text = "● SISTEMA EN LÍNEA"
            textSize = 11f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(102, 235, 255))
            setPadding(0, dp(6), 0, 0)
        }
        root.addView(statusText)

        orb = HoloOrbView(this).apply { setOnClickListener { tts?.stop() } }
        root.addView(orb, LinearLayout.LayoutParams(-1, dp(210)))

        wakeButton = styledButton("ACTIVAR «HOLA JARVIS»") { toggleWakeMode() }
        root.addView(wakeButton, LinearLayout.LayoutParams(-1, -2))

        chat = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(4), dp(2), dp(8))
        }
        scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(chat) }
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })

        input = EditText(this).apply {
            hint = "Escribe un mensaje..."
            setHintTextColor(Color.rgb(105, 145, 170))
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 3
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = GradientDrawable().apply {
                setColor(Color.rgb(10, 29, 52))
                setStroke(dp(1), Color.rgb(35, 133, 177))
                cornerRadius = dp(20).toFloat()
            }
        }
        root.addView(input, LinearLayout.LayoutParams(-1, -2))

        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        listenButton = styledButton("🎙 HABLAR") { startManualListening() }
        sendButton = styledButton("ENVIAR") {
            val msg = input.text.toString().trim()
            if (msg.isNotEmpty()) {
                input.setText("")
                stopRecognition()
                handleCommand(msg)
            }
        }
        row.addView(listenButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })
        row.addView(sendButton, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(6) })
        root.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        root.addView(TextView(this).apply {
            text = "La palabra clave solo escucha mientras esta pantalla está abierta."
            textSize = 9f
            gravity = Gravity.CENTER
            setTextColor(MUTED)
            setPadding(dp(4), dp(6), dp(4), 0)
        })
        setContentView(root)
    }

    private fun iconButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 20f
        setTextColor(CYAN)
        gravity = Gravity.CENTER
        setPadding(dp(12), dp(8), dp(12), dp(8))
        setOnClickListener { onClick() }
    }

    private fun styledButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextColor(Color.WHITE)
        textSize = 14f
        stateListAnimator = null
        background = StateListDrawable().apply {
            addState(intArrayOf(-android.R.attr.state_enabled), pill(Color.argb(40, 40, 90, 120), Color.argb(80, 35, 133, 177)))
            addState(intArrayOf(android.R.attr.state_pressed), pill(Color.argb(150, 35, 133, 177), CYAN))
            addState(intArrayOf(), pill(Color.argb(90, 12, 45, 80), Color.rgb(35, 133, 177)))
        }
        setOnClickListener { onClick() }
    }

    private fun pill(fill: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        setStroke(dp(1), stroke)
        cornerRadius = dp(22).toFloat()
    }

    private fun addBubble(sender: String, text: String) {
        val isUser = sender == USER
        val tv = TextView(this).apply {
            this.text = text
            textSize = 14.5f
            setTextColor(TEXT)
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setTextIsSelectable(true)
            background = GradientDrawable().apply {
                setColor(if (isUser) Color.argb(120, 20, 90, 140) else Color.argb(150, 8, 28, 52))
                setStroke(dp(1), if (isUser) Color.argb(160, 75, 218, 255) else Color.argb(90, 35, 133, 177))
                cornerRadius = dp(16).toFloat()
            }
        }
        val lp = LinearLayout.LayoutParams(-2, -2).apply {
            gravity = if (isUser) Gravity.END else Gravity.START
            topMargin = dp(6)
            if (isUser) marginStart = dp(48) else marginEnd = dp(48)
        }
        chat.addView(tv, lp)
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun restoreChat() {
        if (history.isEmpty()) addBubble(JARVIS, "Sistemas inicializados. Estoy a tu disposición.")
        else history.forEach { addBubble(if (it.role == "user") USER else JARVIS, it.text) }
    }

    private fun setStatus(text: String) { statusText.text = text }
    private fun idleStatus() = if (wakeMode) "MODO «HOLA JARVIS» ACTIVO" else "● SISTEMA EN LÍNEA"

    private fun setBusyUi(on: Boolean) {
        listenButton.isEnabled = !on
        sendButton.isEnabled = !on
        orb.setState(if (on) OrbState.THINKING else OrbState.IDLE)
        setStatus(if (on) "JARVIS ESTÁ PROCESANDO..." else idleStatus())
    }

    // ------------------------------------------------------------ ajustes

    private fun toggleVoice() {
        prefs.voiceOn = !prefs.voiceOn
        voiceToggle.text = if (prefs.voiceOn) "🔊" else "🔇"
        if (!prefs.voiceOn) tts?.stop()
    }

    private fun showSettings() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), 0)
        }
        fun label(t: String) = TextView(this).apply {
            text = t; textSize = 12f; setTextColor(Color.rgb(150, 200, 225)); setPadding(0, dp(12), 0, 0)
        }
        fun field(hint: String, value: String, secret: Boolean) = EditText(this).apply {
            this.hint = hint
            setText(value)
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or
                (if (secret) InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_TEXT_VARIATION_URI)
        }

        val group = RadioGroup(this)
        val rDirect = RadioButton(this).apply { text = "Directo con Gemini (solo tu clave API)"; id = View.generateViewId() }
        val rServer = RadioButton(this).apply { text = "Mediante mi servidor propio"; id = View.generateViewId() }
        group.addView(rDirect); group.addView(rServer)
        group.check(if (prefs.mode == Prefs.MODE_SERVER) rServer.id else rDirect.id)
        box.addView(group)

        val keyLabel = label("Clave API de Gemini (gratis en aistudio.google.com)")
        val key = field("Pega aquí tu clave", prefs.apiKey, true)
        val modelLabel = label("Modelo")
        val model = field(Prefs.DEFAULT_MODEL, prefs.model, false)
        val urlLabel = label("URL del servidor (termina en /chat)")
        val url = field(Prefs.DEFAULT_SERVER, prefs.serverUrl, false)
        val tokenLabel = label("Token del servidor (opcional)")
        val token = field("APP_TOKEN", prefs.serverToken, true)
        listOf(keyLabel, key, modelLabel, model, urlLabel, url, tokenLabel, token).forEach { box.addView(it) }

        fun refresh() {
            val direct = group.checkedRadioButtonId == rDirect.id
            listOf(keyLabel, key, modelLabel, model).forEach { it.visibility = if (direct) View.VISIBLE else View.GONE }
            listOf(urlLabel, url, tokenLabel, token).forEach { it.visibility = if (direct) View.GONE else View.VISIBLE }
        }
        group.setOnCheckedChangeListener { _, _ -> refresh() }
        refresh()

        val voiceBtn = Button(this).apply {
            isAllCaps = false
            text = if (prefs.voiceName.isBlank()) "Cambiar voz (probar la siguiente)" else "Voz: ${prefs.voiceName}"
            setOnClickListener { text = "Voz: " + cycleVoice() }
        }
        box.addView(voiceBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
        box.addView(TextView(this).apply {
            text = "La clave se guarda solo en este teléfono, en el almacenamiento privado de la app."
            textSize = 11f
            setTextColor(Color.rgb(140, 170, 190))
            setPadding(0, dp(12), 0, dp(8))
        })

        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Ajustes de JARVIS")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Guardar") { _, _ ->
                prefs.mode = if (group.checkedRadioButtonId == rServer.id) Prefs.MODE_SERVER else Prefs.MODE_DIRECT
                prefs.apiKey = key.text.toString().trim()
                prefs.model = model.text.toString().trim().ifBlank { Prefs.DEFAULT_MODEL }
                prefs.serverUrl = url.text.toString().trim().ifBlank { Prefs.DEFAULT_SERVER }
                prefs.serverToken = token.text.toString().trim()
                setStatus("AJUSTES GUARDADOS")
            }
            .setNeutralButton("Borrar historial") { _, _ -> clearHistory() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Android no expone el género de las voces de forma fiable: aquí el usuario elige probando. */
    private fun cycleVoice(): String {
        val t = tts
        if (!ttsReady || t == null || spanishVoices.isEmpty()) return "no hay voces en español"
        val idx = spanishVoices.indexOfFirst { it.name == prefs.voiceName }
        val next = spanishVoices[(idx + 1) % spanishVoices.size]
        t.voice = next
        prefs.voiceName = next.name
        speak("Hola, soy JARVIS. ¿Te gusta esta voz?")
        return next.name
    }

    // ------------------------------------------------------------ voz (TTS)

    override fun onInit(status: Int) {
        val t = tts ?: return
        if (status != TextToSpeech.SUCCESS) return
        val r = t.setLanguage(Locale("es", "CO"))
        if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
            t.setLanguage(Locale("es", "ES"))
        }
        try {
            spanishVoices = (t.voices ?: emptySet())
                .filter {
                    it.locale.language == "es" &&
                        it.features?.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) != true
                }
                .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.name }))
            val saved = prefs.voiceName
            val chosen = spanishVoices.firstOrNull { it.name == saved }
                ?: spanishVoices.firstOrNull {
                    val n = it.name.lowercase(Locale.ROOT)
                    !n.contains("female") && (n.contains("male") || n.contains("mascul"))
                }
            if (chosen != null) t.voice = chosen
        } catch (_: Exception) {
        }
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finishSpeech(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finishSpeech(utteranceId)
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) = finishSpeech(utteranceId)
        })
        ttsReady = true
    }

    private fun finishSpeech(id: String?) {
        runOnUiThread { if (id == "jarvis_$utteranceSeq") onSpeechFinished() }
    }

    private fun speak(text: String) {
        val t = tts
        if (!prefs.voiceOn || !ttsReady || t == null) {
            onSpeechFinished()
            return
        }
        val clean = plain(text).take(maxOf(100, TextToSpeech.getMaxSpeechInputLength() - 1))
        stopRecognition()
        speaking = true
        orb.setState(OrbState.SPEAKING)
        setStatus("JARVIS RESPONDE...  (toca el orbe para callar)")
        t.setPitch(0.82f)
        t.setSpeechRate(0.95f)
        utteranceSeq++
        t.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "jarvis_$utteranceSeq")
    }

    private fun onSpeechFinished() {
        speaking = false
        if (!busy) {
            orb.setState(OrbState.IDLE)
            setStatus(idleStatus())
        }
        if (wakeMode) handler.postDelayed({ startWakeListening() }, 450)
    }

    /** Quita markdown para que la voz no lea asteriscos ni almohadillas. */
    private fun plain(s: String) = s
        .replace(Regex("[*_`#>]+"), "")
        .replace(Regex("\\[(.*?)]\\(.*?\\)"), "$1")
        .replace(Regex("\\s+"), " ")
        .trim()

    // ------------------------------------------------------------ reconocimiento de voz

    private fun setupRecognizer() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("RECONOCIMIENTO DE VOZ NO DISPONIBLE")
            return
        }
        recognizer = try { SpeechRecognizer.createSpeechRecognizer(this) } catch (_: Exception) { null }
        recognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                setStatus(if (wakeMode && !manualListening) {
                    if (awaitingCommand) "TE ESCUCHO... HABLA AHORA" else "ESCUCHANDO «HOLA JARVIS»"
                } else "TE ESTOY ESCUCHANDO")
                orb.setState(OrbState.LISTENING)
            }
            override fun onBeginningOfSpeech() { errorStreak = 0 }
            override fun onRmsChanged(rmsdB: Float) { orb.setLevel(rmsdB) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { if (!wakeMode || manualListening) setStatus("PROCESANDO VOZ...") }
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onError(error: Int) {
                recognizerBusy = false
                orb.setState(OrbState.IDLE)
                if (manualListening) {
                    manualListening = false
                    listenButton.isEnabled = true
                    setStatus(if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
                        "PERMISO DE MICRÓFONO DENEGADO" else "NO SE RECONOCIÓ EL AUDIO")
                    return
                }
                if (!wakeMode || isFinishing) return
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT ->
                        handler.postDelayed({ startWakeListening() }, 300)
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                        setWakeMode(false)
                        setStatus("PERMISO DE MICRÓFONO DENEGADO")
                    }
                    else -> {
                        errorStreak++
                        if (errorStreak >= 8) {
                            setWakeMode(false)
                            setStatus("LA ESCUCHA FALLÓ VARIAS VECES. REVISA TU CONEXIÓN Y VUELVE A ACTIVARLA.")
                        } else {
                            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) {
                                try { recognizer?.cancel() } catch (_: Exception) {}
                            }
                            setStatus("REINICIANDO ESCUCHA...")
                            handler.postDelayed({ startWakeListening() }, minOf(4000L, 700L * errorStreak))
                        }
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                recognizerBusy = false
                errorStreak = 0
                orb.setState(OrbState.IDLE)
                val spoken = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim()
                if (manualListening) {
                    manualListening = false
                    listenButton.isEnabled = true
                    if (!spoken.isNullOrBlank()) handleCommand(spoken) else setStatus("NO ENTENDÍ. INTENTA OTRA VEZ.")
                    return
                }
                if (wakeMode) {
                    if (!spoken.isNullOrBlank()) processWakeResult(spoken) else startWakeListening()
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty()
                if (wakeMode && !awaitingCommand && WAKE_REGEX.containsMatchIn(partial)) {
                    setStatus("PALABRA CLAVE DETECTADA...")
                }
            }
        })
    }

    private fun speechIntent(): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-CO")
        putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1500L)
    }

    private fun ensureMic(then: () -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            then()
        } else {
            pendingAfterPermission = then
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_MIC) return
        val action = pendingAfterPermission
        pendingAfterPermission = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) action?.invoke()
        else setStatus("PERMISO DE MICRÓFONO DENEGADO")
    }

    private fun startManualListening() {
        if (busy) return
        ensureMic {
            val rec = recognizer
            if (rec == null) { setStatus("RECONOCIMIENTO DE VOZ NO DISPONIBLE"); return@ensureMic }
            tts?.stop()
            stopRecognition()
            awaitingCommand = false
            manualListening = true
            recognizerBusy = true
            listenButton.isEnabled = false
            try {
                rec.startListening(speechIntent())
            } catch (_: Exception) {
                manualListening = false
                recognizerBusy = false
                listenButton.isEnabled = true
                setStatus("NO SE PUDO INICIAR EL MICRÓFONO")
            }
        }
    }

    private fun toggleWakeMode() {
        if (wakeMode) {
            setWakeMode(false)
            setStatus("MODO DE PALABRA CLAVE DESACTIVADO")
        } else {
            ensureMic {
                setWakeMode(true)
                setStatus("INICIANDO ESCUCHA...")
                startWakeListening()
            }
        }
    }

    private fun setWakeMode(on: Boolean) {
        wakeMode = on
        manualListening = false
        awaitingCommand = false
        errorStreak = 0
        handler.removeCallbacks(clearAwaiting)
        if (on) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            wakeButton.text = "DESACTIVAR PALABRA CLAVE"
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            wakeButton.text = "ACTIVAR «HOLA JARVIS»"
            stopRecognition()
        }
    }

    private fun startWakeListening() {
        if (!wakeMode || isFinishing || isDestroyed || manualListening || recognizerBusy || speaking || busy) return
        val rec = recognizer ?: return
        recognizerBusy = true
        try {
            rec.startListening(speechIntent())
        } catch (_: Exception) {
            recognizerBusy = false
            handler.postDelayed({ startWakeListening() }, 1200)
        }
    }

    private fun stopRecognition() {
        try { recognizer?.cancel() } catch (_: Exception) {}
        recognizerBusy = false
        orb.setState(if (speaking) OrbState.SPEAKING else if (busy) OrbState.THINKING else OrbState.IDLE)
    }

    private fun processWakeResult(spoken: String) {
        val m = WAKE_REGEX.find(spoken)
        if (awaitingCommand) {
            awaitingCommand = false
            handler.removeCallbacks(clearAwaiting)
            val cmd = (if (m != null) spoken.substring(m.range.last + 1) else spoken).trim(*TRIM)
            if (cmd.isNotBlank()) handleCommand(cmd) else startWakeListening()
            return
        }
        if (m == null) { startWakeListening(); return } // lo que no empieza con la palabra clave se ignora
        val cmd = spoken.substring(m.range.last + 1).trim(*TRIM)
        if (cmd.isNotBlank()) {
            handleCommand(cmd)
        } else {
            awaitingCommand = true
            handler.postDelayed(clearAwaiting, 12000)
            speak("Te escucho.")
        }
    }

    // ------------------------------------------------------------ lógica de comandos

    private fun handleCommand(raw: String) {
        val message = raw.trim()
        if (message.isBlank() || busy) return
        tts?.stop()
        addBubble(USER, message)

        if (Regex("borra(r)? (el )?historial|olvida la conversacion|limpia la conversacion")
                .containsMatchIn(normalizeText(message))) {
            clearHistory()
            return
        }
        remember("user", message)
        val answer = try { local.handle(message) } catch (_: Exception) { "No pude ejecutar esa acción." }
        if (answer != null) reply(answer) else askAssistant()
    }

    private fun reply(text: String) {
        addBubble(JARVIS, text)
        remember("model", text)
        speak(text)
    }

    private fun remember(role: String, text: String) {
        history.add(Turn(role, text))
        while (history.size > 12) history.removeAt(0)
        prefs.saveHistory(history)
    }

    private fun dropLastUserTurn() {
        if (history.lastOrNull()?.role == "user") {
            history.removeAt(history.lastIndex)
            prefs.saveHistory(history)
        }
    }

    private fun clearHistory() {
        history.clear()
        prefs.saveHistory(history)
        chat.removeAllViews()
        addBubble(JARVIS, "Historial borrado.")
        speak("Historial borrado.")
    }

    private fun askAssistant() {
        if (!ai.isConfigured()) {
            dropLastUserTurn()
            addBubble(JARVIS, "Aún no estoy conectado a la IA. Toca el engranaje ⚙ y pega tu clave de Gemini.")
            speak("Aún no estoy conectado a la inteligencia artificial. Abre los ajustes y pega tu clave de Gemini.")
            showSettings()
            return
        }
        busy = true
        setBusyUi(true)
        val snapshot = history.toList()
        executor.execute {
            val result = runCatching { ai.ask(snapshot) }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                busy = false
                setBusyUi(false)
                result.onSuccess { reply(it) }.onFailure { e ->
                    dropLastUserTurn()
                    val msg = when (e) {
                        is AiException -> e.message ?: "No pude obtener respuesta."
                        is IOException -> "No pude conectar. Revisa tu conexión a internet" +
                            if (prefs.mode == Prefs.MODE_SERVER) " y que tu servidor esté activo." else "."
                        else -> "Ocurrió un error inesperado."
                    }
                    addBubble(JARVIS, msg)
                    setStatus("ERROR")
                    speak(msg)
                }
            }
        }
    }

    companion object {
        private const val REQ_MIC = 100
        private const val USER = "TÚ"
        private const val JARVIS = "JARVIS"
        private val BG = Color.rgb(3, 10, 24)
        private val CYAN = Color.rgb(75, 218, 255)
        private val TEXT = Color.rgb(222, 242, 255)
        private val MUTED = Color.rgb(120, 151, 174)
        private val TRIM = charArrayOf(',', '.', ':', ';', '!', '?', ' ')

        /** «hola jarvis», «oye jarvis», «ok jarvis» o solo «jarvis» (con variantes que el reconocedor suele escribir). */
        private val WAKE_REGEX = Regex(
            "(?:\\b(?:hola|oye|hey|ok|okay)[,\\s]+)?\\b(?:jarvis|yarvis|jarbis|harvis|jervis|yarvi|jarvi)\\b",
            RegexOption.IGNORE_CASE
        )
    }
}
