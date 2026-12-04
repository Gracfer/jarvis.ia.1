import "dotenv/config";
import crypto from "node:crypto";
import express from "express";
import helmet from "helmet";
import rateLimit from "express-rate-limit";

const API_KEY = process.env.GEMINI_API_KEY;
const MODEL = process.env.GEMINI_MODEL || "gemini-2.5-flash";
const PORT = Number(process.env.PORT || 3000);
const APP_TOKEN = process.env.APP_TOKEN || "";

if (!API_KEY) {
  console.error("Falta GEMINI_API_KEY. Crea server/.env a partir de .env.example.");
  process.exit(1);
}
if (!APP_TOKEN) {
  console.warn("AVISO: APP_TOKEN vacío. Cualquiera que llegue al servidor podrá gastar tu cuota. Defínelo antes de exponerlo a internet.");
}

const app = express();
// Detrás de un proxy (Render, Fly, Nginx...) define TRUST_PROXY=1 para que el límite use la IP real.
if (process.env.TRUST_PROXY) app.set("trust proxy", Number(process.env.TRUST_PROXY) || process.env.TRUST_PROXY);
app.use(helmet());
app.use(express.json({ limit: "64kb" }));
app.use(rateLimit({
  windowMs: 60 * 1000,
  limit: 20,
  standardHeaders: "draft-7",
  legacyHeaders: false
}));

const systemInstruction = () => `
Eres JARVIS, un asistente virtual amable, claro y competente, con un tono sereno y elegante.
Responde en español salvo que el usuario pida otro idioma.
Tus respuestas se leen en voz alta: sé breve (2 a 4 frases salvo que pidan más) y no uses markdown, listas con símbolos ni emojis.
Sé honesto: no afirmes que has ejecutado acciones que no puedes realizar.
No tienes acceso a contactos, mensajes, archivos ni a la cámara. Si piden algo fuera de tu alcance, explícalo con claridad.
Prioriza la privacidad y pide confirmación antes de acciones importantes.
Fecha y hora actuales (servidor): ${new Date().toLocaleString("es-CO", { dateStyle: "full", timeStyle: "short" })}.
`;

function authorized(req) {
  if (!APP_TOKEN) return true;
  const header = String(req.get("authorization") || "");
  const given = header.startsWith("Bearer ") ? header.slice(7) : "";
  const a = crypto.createHash("sha256").update(given).digest();
  const b = crypto.createHash("sha256").update(APP_TOKEN).digest();
  return crypto.timingSafeEqual(a, b);
}

app.get("/health", (_req, res) => {
  res.json({ status: "ok", assistant: "JARVIS" });
});

app.post("/chat", async (req, res) => {
  if (!authorized(req)) return res.status(401).json({ error: "Token inválido." });
  try {
    const message = String(req.body?.message || "").trim();
    const history = Array.isArray(req.body?.history) ? req.body.history : [];

    if (!message) return res.status(400).json({ error: "El mensaje está vacío." });
    if (message.length > 4000) {
      return res.status(413).json({ error: "El mensaje es demasiado largo." });
    }

    let contents = history
      .slice(-12)
      .filter(item =>
        item &&
        ["user", "model"].includes(item.role) &&
        typeof item.text === "string" &&
        item.text.trim()
      )
      .map(item => ({
        role: item.role,
        parts: [{ text: item.text.slice(0, 4000) }]
      }));

    // Gemini exige empezar con un turno de usuario.
    while (contents.length && contents[0].role !== "user") contents.shift();

    // El mensaje actual ya viene en el historial de la app; añádelo solo si falta.
    const last = contents[contents.length - 1];
    if (!last || last.role !== "user" || last.parts[0].text !== message) {
      contents.push({ role: "user", parts: [{ text: message }] });
    }

    const response = await fetch(
      `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(MODEL)}:generateContent`,
      {
        method: "POST",
        headers: { "Content-Type": "application/json", "x-goog-api-key": API_KEY },
        signal: AbortSignal.timeout(45000),
        body: JSON.stringify({
          system_instruction: { parts: [{ text: systemInstruction() }] },
          contents,
          generationConfig: { temperature: 0.7, maxOutputTokens: 2048 }
        })
      }
    );

    const data = await response.json().catch(() => ({}));
    if (!response.ok) {
      console.error("Gemini API error:", response.status, data?.error?.message || data);
      const status = response.status === 429 ? 429 : 502;
      return res.status(status).json({
        error: response.status === 429
          ? "Límite de uso de la IA alcanzado. Inténtalo en un momento."
          : "El proveedor de IA no pudo responder."
      });
    }

    const reply = data?.candidates?.[0]?.content?.parts
      ?.map(part => part.text || "")
      .join("")
      .trim();

    if (!reply) {
      const blocked = data?.promptFeedback?.blockReason;
      return res.status(502).json({
        error: blocked ? "La respuesta fue bloqueada por los filtros de seguridad." : "La IA devolvió una respuesta vacía."
      });
    }
    res.json({ reply });
  } catch (error) {
    console.error(error);
    const timeout = error?.name === "TimeoutError" || error?.name === "AbortError";
    res.status(timeout ? 504 : 500).json({ error: timeout ? "La IA tardó demasiado en responder." : "Error interno del servidor." });
  }
});

app.listen(PORT, "0.0.0.0", () => {
  console.log(`JARVIS server escuchando en el puerto ${PORT}`);
});
