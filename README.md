# JARVIS Android 3.0

Asistente con voz para Android (Kotlin nativo, sin librerías externas).

## Novedades de la 3.0
- **Funciona sin servidor**: pega tu clave de Gemini en ⚙ Ajustes y listo. El servidor propio sigue siendo opcional.
- **Orbe holográfico animado** (reposo, escucha, pensando, hablando). Toca el orbe para callar a JARVIS.
- **Palabra clave más fiable**: acepta «hola / oye / ok Jarvis» o solo «Jarvis»; si solo la dices, responde «Te escucho» y espera la orden. JARVIS deja de escuchar mientras habla (ya no se oye a sí mismo).
- **Más comandos locales** (sin internet): hora, fecha, batería, linterna, volumen, abrir cualquier app instalada, buscar en Google/YouTube, alarmas, temporizadores, marcador, mapas.
- **Historial guardado** entre sesiones («borra el historial» lo limpia).
- **Selector de voz**: en ajustes puedes probar las voces en español instaladas y quedarte con la que prefieras (Android no permite elegir el género de forma fiable).
- Interfaz con tamaños en dp, burbujas de chat y compatible con Android 15 (bordes a pantalla completa y teclado).
- Errores claros (clave inválida, límite de uso, sin conexión) y botón de ajustes.
- Servidor: token opcional `APP_TOKEN`, comparación segura, tiempo máximo de espera y mejores errores.
- Icono propio.

## Obtener el APK (sin instalar Android Studio)
1. Crea un repositorio en GitHub y sube **todo el contenido** de esta carpeta.
2. Ve a la pestaña **Actions → Build JARVIS APK → Run workflow** (también corre solo con cada push).
3. Al terminar (unos 5 min), descarga el artefacto **JARVIS-APK** y descomprímelo: dentro está `JARVIS-3.0.apk`.
4. Cópialo al teléfono, ábrelo y permite «instalar apps de origen desconocido» si Android lo pide.

El APK sale firmado con la clave de depuración: sirve para instalar y usar, no para publicar en Google Play.

## Compilar con Android Studio
Abre la carpeta, espera la sincronización (JDK 17, SDK 35) y pulsa **Run**, o usa **Build → Build APK(s)**.

## Primer uso
1. Abre la app → ⚙ → pega tu clave de https://aistudio.google.com → Guardar.
2. Pulsa **HABLAR** (concede el micrófono) o escribe. Prueba: «¿qué hora es?», «abre WhatsApp», «pon una alarma a las 7:30 de la mañana», «temporizador de 5 minutos», «enciende la linterna», «explícame qué es la inteligencia artificial».
3. Para «Hola JARVIS»: pulsa **ACTIVAR «HOLA JARVIS»**. Solo escucha con la pantalla abierta (se mantiene encendida).

## Servidor propio (opcional)
```
cd server
cp .env.example .env     # pon GEMINI_API_KEY y un APP_TOKEN largo
npm install
npm start
```
En la app: ⚙ → «Mediante mi servidor propio» → URL (`http://10.0.2.2:3000/chat` en emulador, `http://IP-DE-TU-PC:3000/chat` en teléfono físico) y el mismo token. Para usarlo fuera de casa ponlo detrás de HTTPS.

## Privacidad y límites
- La clave se guarda en el almacenamiento privado de la app, sin cifrado adicional. Usa una clave con cuota limitada.
- El micrófono solo se usa con el botón o con la palabra clave activa y la pantalla abierta. El reconocimiento lo hace el servicio de voz de Android/Google.
- Lo que escribes o dices a la IA se envía a Gemini por internet. Los comandos locales no salen del teléfono.
- Alarmas, temporizadores, marcador y mapas abren la app correspondiente para que tú confirmes; JARVIS no llama ni envía mensajes.
- No es un detector de palabra clave dedicado: no funciona con la app cerrada ni con la pantalla apagada.

## Estructura
- `app/.../MainActivity.kt`: interfaz, voz, palabra clave, ajustes.
- `AiClient.kt`: Gemini directo o vía servidor. `LocalCommands.kt`: comandos del teléfono.
- `HoloOrbView.kt`: orbe animado. `Prefs.kt`: ajustes e historial.
- `server/`: API opcional. `.github/workflows/build-apk.yml`: genera el APK en GitHub.
