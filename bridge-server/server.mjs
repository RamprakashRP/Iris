import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { WebSocketServer } from "ws";
import {
  ContextCacheManager,
  RollingContextManager,
  routeQuery,
  tryBridgeFastPath,
  tryLiveWeatherFastPath,
} from "./optimizer.mjs";
import { GeminiLiveSession } from "./live.mjs";
import { createBridgeServer, isAllowedClientIp, resolveBindHost } from "./security.mjs";
import { buildPersonaSystemPrompt } from "./persona.mjs";
import { TelemetryStore } from "./telemetry.mjs";
import { synthesizeSpeech } from "./tts.mjs";

loadDotEnv(path.resolve(".env"));

const PORT = Number(process.env.IRIS_PORT || 8765);
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GEMINI_LITE_MODEL = process.env.GEMINI_MODEL || "gemini-3.5-flash-lite";
const GEMINI_SMART_MODEL = process.env.GEMINI_SMART_MODEL || "gemini-3.5-flash";
const GEMINI_FALLBACK_MODEL = process.env.GEMINI_FALLBACK_MODEL || "gemini-3.1-flash-lite";
const GEMINI_LIVE_MODEL = process.env.GEMINI_LIVE_MODEL || "gemini-2.5-flash-native-audio-latest";
const GEMINI_TTS_MODEL = process.env.GEMINI_TTS_MODEL || "gemini-3.8-flash-lite-tts";
const ELEVENLABS_API_KEY = process.env.ELEVENLABS_API_KEY || "";
const ELEVENLABS_VOICE_ID = process.env.ELEVENLABS_VOICE_ID || "";
const MAX_OUT_LITE = Number(process.env.IRIS_MAX_OUTPUT_TOKENS_LITE || 140);
const MAX_OUT_SMART = Number(process.env.IRIS_MAX_OUTPUT_TOKENS_SMART || 360);
const PROFILE_PATH = path.resolve(process.env.IRIS_PROFILE_PATH || "profile.txt");
const CACHE_ENABLED = process.env.IRIS_CONTEXT_CACHE !== "false";
const INTERFACE_MODE = (process.env.IRIS_INTERFACE_MODE || "auto-private").trim();
const BIND_HOST = resolveBindHost(process.env.IRIS_BIND_HOST || "", INTERFACE_MODE);
const TLS_CERT_PATH = (process.env.IRIS_TLS_CERT || "").trim();
const TLS_KEY_PATH = (process.env.IRIS_TLS_KEY || "").trim();
const TOKEN = resolveToken();

const SYSTEM_PROMPT =
  "You are Iris, a concise, helpful voice and vision assistant running on Ray-Ban Meta smart glasses via the Iris Android app. " +
  "You receive camera snapshots directly from Iris whenever the user asks about what they see—never tell the user to say 'Hey Meta' or use Meta AI. " +
  "Keep spoken answers short (1-2 sentences) unless asked for detail. Avoid markdown formatting, bullet lists, or asterisks.";

const telemetry = new TelemetryStore();
const contextManager = new RollingContextManager(4, 700);
const cacheManager = new ContextCacheManager({
  apiKey: GEMINI_API_KEY,
  baseSystemPrompt: SYSTEM_PROMPT,
  profilePath: PROFILE_PATH,
  enabled: CACHE_ENABLED,
});
let lastReplyText = "";

function telemetryExtras() {
  return {
    liteModel: GEMINI_LITE_MODEL,
    smartModel: GEMINI_SMART_MODEL,
    summaryChars: contextManager.getSummaryText().length,
    cacheStatus: cacheManager.status,
  };
}

const { server, tlsEnabled } = createBridgeServer({
  tlsCertPath: TLS_CERT_PATH,
  tlsKeyPath: TLS_KEY_PATH,
  interfaceMode: INTERFACE_MODE,
  requestListener: (req, res) => {
    if (req.url === "/health") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(
        JSON.stringify({
          ok: true,
          model: GEMINI_LITE_MODEL,
          smartModel: GEMINI_SMART_MODEL,
          tlsEnabled,
          interfaceMode: INTERFACE_MODE,
        }),
      );
      return;
    }
    if (req.url === "/api/telemetry") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify(telemetry.getSnapshot(telemetryExtras())));
      return;
    }
    if (req.url === "/" || req.url === "/dashboard") {
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end(telemetry.renderDashboardHtml(telemetryExtras()));
      return;
    }
    res.writeHead(404);
    res.end("Not found");
  },
});

const wss = new WebSocketServer({ server, path: "/ws" });

wss.on("connection", (ws, req) => {
  if (!isAllowedClientIp(req.socket.remoteAddress, INTERFACE_MODE)) {
    ws.close(1008, "Interface policy rejects remote IP");
    return;
  }
  const authHeader = req.headers.authorization || "";
  const provided = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";

  if (TOKEN && provided !== TOKEN) {
    ws.send(JSON.stringify({ type: "error", message: "Invalid bridge token." }));
    ws.close(1008, "Unauthorized");
    return;
  }

  console.log(`[Iris Bridge] Phone connected from ${req.socket.remoteAddress}`);
  let liveSession = null;

  const sendJson = (payload) => {
    if (ws.readyState === ws.OPEN) {
      ws.send(JSON.stringify(payload));
    }
  };

  ws.on("message", async (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw.toString("utf8"));
    } catch {
      sendJson({ type: "error", message: "Invalid JSON payload." });
      return;
    }

    if (msg.type === "live_start") {
      liveSession?.close();
      liveSession = new GeminiLiveSession({
        apiKey: GEMINI_API_KEY,
        model: GEMINI_LIVE_MODEL,
        baseSystemPrompt: SYSTEM_PROMPT,
        personaId: msg.persona || "warm",
        customPersona: msg.customPersona || "",
        voiceName: msg.voiceName || "Aoede",
        onClientMessage: (event) => sendJson(event),
        onUsage: ({ text, model, usage, latencyMs }) => {
          telemetry.recordEvent({
            text,
            tier: "live",
            model,
            hasImage: Boolean(msg.withVideo),
            visionProfile: msg.withVideo ? "live-1fps" : null,
            usage,
            latencyMs,
            reason: "gemini-live",
          });
        },
      });
      liveSession.start();
      return;
    }

    if (msg.type === "live_audio" && msg.pcmBase64) {
      liveSession?.sendAudioPcm(msg.pcmBase64);
      return;
    }

    if (msg.type === "live_video" && msg.imageBase64) {
      liveSession?.sendVideoJpeg(msg.imageBase64, msg.mimeType || "image/jpeg");
      return;
    }

    if (msg.type === "live_text" && msg.text) {
      liveSession?.sendText(msg.text);
      return;
    }

    if (msg.type === "live_stop") {
      liveSession?.close();
      liveSession = null;
      sendJson({ type: "live_stopped", reason: "Stopped by client" });
      return;
    }

    if (msg.type === "capture") {
      try {
        const reply = await saveQuickCapture(msg);
        console.log(`[Capture] ${reply}`);
        lastReplyText = reply;
        ws.send(JSON.stringify({ type: "reply", id: msg.id, text: reply }));
      } catch (err) {
        const message = err instanceof Error ? err.message : String(err);
        console.error(`[Capture Error] ${message}`);
        ws.send(JSON.stringify({ type: "error", id: msg.id, message }));
      }
      return;
    }

    if (msg.type === "telemetry" && msg.text) {
      telemetry.recordEvent({
        text: msg.text,
        tier: msg.tier || "fast-path",
        model: msg.model || "phone-local",
        hasImage: false,
        latencyMs: Number(msg.latencyMs || 1),
        reason: "phone-fast-path",
      });
      if (msg.reply) lastReplyText = msg.reply;
      console.log(`[Phone FastPath] ${msg.text} -> ${msg.reply || ""}`);
      return;
    }

    if (msg.type !== "query" || (!msg.text && !msg.audioBase64)) return;

    const hasImage = Boolean(msg.imageBase64);
    const hasAudio = Boolean(msg.audioBase64);
    const visionProfile = hasImage ? msg.visionProfile || "768px@70%" : null;
    const personaId = msg.persona || "warm";
    const customPersona = msg.customPersona || "";
    const ttsProvider = msg.ttsProvider || "android";
    const ttsVoice = msg.ttsVoice || "Aoede";
    const promptText = msg.text || "";

    console.log(
      `[Query] ${hasImage ? `[+Photo ${visionProfile}] ` : ""}${
        hasAudio ? `[+Audio ${(msg.audioBase64.length * 0.75 / 1024).toFixed(0)}KB] ` : ""
      }${promptText || "(direct voice clip)"}`,
    );

    const fastHit = hasAudio ? null : tryBridgeFastPath(promptText, hasImage, telemetry, lastReplyText);
    if (fastHit) {
      telemetry.recordEvent({
        text: promptText,
        tier: "fast-path",
        model: "local-bridge",
        hasImage: false,
        latencyMs: 1,
        reason: fastHit.reason,
      });
      lastReplyText = fastHit.text;
      console.log(`[FastPath] ${fastHit.text}`);
      const speech = await synthesizeSpeech({
        text: fastHit.text,
        provider: ttsProvider,
        voiceName: ttsVoice,
        personaId,
        geminiApiKey: GEMINI_API_KEY,
        geminiTtsModels: [GEMINI_TTS_MODEL, "gemini-3.1-flash-tts-preview"],
        elevenLabsApiKey: ELEVENLABS_API_KEY,
        elevenLabsVoiceId: ELEVENLABS_VOICE_ID,
      });
      sendJson({
        type: "reply",
        id: msg.id,
        text: fastHit.text,
        ...(speech || {}),
        meta: { tier: "fast-path", model: "local-bridge", totalTokens: 0, latencyMs: 1 },
      });
      return;
    }

    const weatherHit = hasAudio ? null : await tryLiveWeatherFastPath(promptText, hasImage);
    if (weatherHit) {
      telemetry.recordEvent({
        text: promptText,
        tier: "fast-path",
        model: "open-meteo",
        hasImage: false,
        latencyMs: weatherHit.latencyMs,
        reason: weatherHit.reason,
      });
      lastReplyText = weatherHit.text;
      console.log(`[Weather] (${weatherHit.latencyMs}ms) ${weatherHit.text}`);
      const speech = await synthesizeSpeech({
        text: weatherHit.text,
        provider: ttsProvider,
        voiceName: ttsVoice,
        personaId,
        geminiApiKey: GEMINI_API_KEY,
        geminiTtsModels: [GEMINI_TTS_MODEL, "gemini-3.1-flash-tts-preview"],
        elevenLabsApiKey: ELEVENLABS_API_KEY,
        elevenLabsVoiceId: ELEVENLABS_VOICE_ID,
      });
      sendJson({
        type: "reply",
        id: msg.id,
        text: weatherHit.text,
        ...(speech || {}),
        meta: {
          tier: "fast-path",
          model: "open-meteo",
          totalTokens: 0,
          latencyMs: weatherHit.latencyMs,
        },
      });
      return;
    }

    if (!hasAudio && /^(clear history|reset chat|forget conversation)$/i.test(promptText.trim())) {
      contextManager.clear();
      const clearedMsg = "Cleared our conversation memory.";
      lastReplyText = clearedMsg;
      sendJson({
        type: "reply",
        id: msg.id,
        text: clearedMsg,
        meta: { tier: "fast-path", model: "local-bridge", totalTokens: 0, latencyMs: 1 },
      });
      return;
    }

    try {
      const result = await askGemini({
        text: promptText,
        imageBase64: msg.imageBase64,
        mimeType: msg.mimeType || "image/jpeg",
        audioBase64: msg.audioBase64,
        audioMimeType: msg.audioMimeType || "audio/wav",
        visionProfile,
        personaId,
        customPersona,
      });
      lastReplyText = result.text;
      console.log(`[Reply] ${result.text}`);
      const speech = await synthesizeSpeech({
        text: result.text,
        provider: ttsProvider,
        voiceName: ttsVoice,
        personaId,
        geminiApiKey: GEMINI_API_KEY,
        geminiTtsModels: [GEMINI_TTS_MODEL, "gemini-3.1-flash-tts-preview"],
        elevenLabsApiKey: ELEVENLABS_API_KEY,
        elevenLabsVoiceId: ELEVENLABS_VOICE_ID,
      });
      sendJson({
        type: "reply",
        id: msg.id,
        text: result.text,
        ...(speech || {}),
        meta: result.meta,
      });
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err);
      console.error(`[Error] ${message}`);
      sendJson({ type: "error", id: msg.id, message });
    }
  });

  ws.on("close", () => {
    liveSession?.close();
    liveSession = null;
    console.log("[Iris Bridge] Phone disconnected");
  });
});

server.listen(PORT, BIND_HOST, () => {
  const ips = getLanIps();
  const scheme = tlsEnabled ? "https" : "http";
  const wsScheme = tlsEnabled ? "wss" : "ws";
  console.log("========================================");
  console.log("  IRIS — Optimized Gemini Bridge Running");
  console.log("========================================");
  console.log(`Lite  : ${GEMINI_LITE_MODEL} (max ${MAX_OUT_LITE} tok)`);
  console.log(`Smart : ${GEMINI_SMART_MODEL} (max ${MAX_OUT_SMART} tok)`);
  console.log(`Bind  : ${BIND_HOST}:${PORT} (${INTERFACE_MODE}, ${wsScheme}://)`);
  console.log(`Dash  : ${scheme}://localhost:${PORT}/`);
  console.log(`LAN IP: ${ips.join(", ") || "localhost"}`);
  console.log(`Token : ${TOKEN}`);
  if (!GEMINI_API_KEY || GEMINI_API_KEY === "your_gemini_api_key_here") {
    console.log("WARN  : Set GEMINI_API_KEY in bridge-server/.env before querying!");
  }
  console.log("========================================");
});

async function saveQuickCapture(msg) {
  const capturesDir = path.resolve("captures");
  fs.mkdirSync(capturesDir, { recursive: true });

  const now = new Date();
  const dateStr = now.toISOString().slice(0, 10);
  const timeStr = now.toTimeString().slice(0, 8);
  const noteFile = path.join(capturesDir, `${dateStr}.md`);

  let rawText = String(msg.text || "").trim();
  rawText = rawText
    .replace(
      /^(note to self|take a note|quick note|note|save this|save photo|save note|capture this|capture photo|test capture|remember this)\s*[:,-]?\s*/i,
      "",
    )
    .trim();

  let imageFileName = null;
  if (msg.imageBase64) {
    imageFileName = `capture-${Date.now()}.jpg`;
    fs.writeFileSync(path.join(capturesDir, imageFileName), Buffer.from(msg.imageBase64, "base64"));
  }

  let caption = rawText;
  if (!caption && msg.imageBase64) {
    try {
      const labeled = await askGemini({
        text: "Give a 1-sentence label describing what is shown in this saved photo.",
        imageBase64: msg.imageBase64,
        mimeType: msg.mimeType || "image/jpeg",
        visionProfile: "768px@70%",
      });
      caption = labeled.text;
    } catch {
      caption = "Saved photo capture";
    }
  }
  if (!caption) caption = "Quick note";

  const entryLines = [`- [${timeStr}] ${caption}`];
  if (imageFileName) {
    entryLines.push(`  - ![Capture](${imageFileName})`);
  }
  fs.appendFileSync(noteFile, `${entryLines.join("\n")}\n`, "utf8");

  return imageFileName ? `Saved photo note to ${dateStr}.` : `Saved note: ${caption}`;
}

async function askGemini({
  text = "",
  imageBase64 = null,
  mimeType = "image/jpeg",
  audioBase64 = null,
  audioMimeType = "audio/wav",
  visionProfile = null,
  personaId = "warm",
  customPersona = "",
}) {
  if (!GEMINI_API_KEY || GEMINI_API_KEY === "your_gemini_api_key_here") {
    return {
      text: "Bridge connected, but GEMINI_API_KEY is not set in bridge-server dot env yet.",
      meta: { tier: "fast-path", model: "unconfigured", totalTokens: 0, latencyMs: 0 },
    };
  }

  const hasImage = Boolean(imageBase64);
  const hasAudio = Boolean(audioBase64);
  const queryHint = text || "Listen to the user's voice message and respond directly to their request.";
  const plan = routeQuery({
    text: queryHint,
    hasImage,
    visionProfile,
    liteModel: GEMINI_LITE_MODEL,
    smartModel: GEMINI_SMART_MODEL,
    fallbackModel: GEMINI_FALLBACK_MODEL,
    maxOutLite: MAX_OUT_LITE,
    maxOutSmart: MAX_OUT_SMART,
  });

  const userParts = [{ text: hasAudio && !text ? "Respond naturally to the attached spoken audio clip." : queryHint }];
  if (audioBase64) {
    userParts.push({
      inline_data: {
        mime_type: audioMimeType,
        data: audioBase64,
      },
    });
  }
  if (imageBase64) {
    userParts.push({
      inline_data: {
        mime_type: mimeType,
        data: imageBase64,
      },
    });
  }

  const contents = contextManager.buildContents(userParts);

  let data = null;
  let usedModel = plan.primaryModel;
  let latencyMs = 0;
  let lastError = null;

  const personaSystemText = buildPersonaSystemPrompt(
    cacheManager.getStaticSystemText(),
    personaId,
    customPersona,
    false,
  );

  for (const model of plan.modelsToTry) {
    const t0 = Date.now();
    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
      model,
    )}:generateContent`;

    const generationConfig = { maxOutputTokens: plan.maxOutputTokens };
    if (model.includes("3.5") || model.includes("3.6") || model.includes("3.8")) {
      generationConfig.thinkingConfig = { thinkingLevel: "MINIMAL" };
    }

    const useCache = personaId === "warm" && !customPersona;
    const cachedContent = useCache ? await cacheManager.getOrCreateCacheName(model) : null;
    const payload = { contents, generationConfig };
    if (cachedContent) {
      payload.cachedContent = cachedContent;
    } else {
      payload.system_instruction = { parts: [{ text: personaSystemText }] };
    }

    const res = await fetch(endpoint, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-goog-api-key": GEMINI_API_KEY,
      },
      signal: AbortSignal.timeout(15_000),
      body: JSON.stringify(payload),
    });

    if (res.ok) {
      data = await res.json();
      usedModel = model;
      latencyMs = Date.now() - t0;
      console.log(
        `[Gemini] ${plan.tier}/${model} (${plan.reason}) responded in ${latencyMs}ms`,
      );
      break;
    }

    if (cachedContent && (res.status === 400 || res.status === 404)) {
      cacheManager.invalidate(model);
    }

    const body = await res.text();
    if (res.status === 429) {
      lastError = new Error("Gemini rate limit reached on free tier. Wait a few seconds and try again.");
      continue;
    }
    if (res.status === 404 || res.status === 503) {
      lastError = new Error(`Model ${model} unavailable (${res.status}), falling back.`);
      continue;
    }
    throw new Error(`Gemini HTTP ${res.status}: ${body.slice(0, 220)}`);
  }

  if (!data) {
    throw lastError || new Error("Gemini request failed.");
  }

  const replyText =
    data?.candidates?.[0]?.content?.parts
      ?.filter((p) => !p.thought && typeof p.text === "string")
      .map((p) => p.text)
      .join(" ")
      .trim() || "I didn't catch a response.";

  const usage = data?.usageMetadata || {};
  const logLabel = text || "[Direct audio query]";
  const recorded = telemetry.recordEvent({
    text: logLabel,
    tier: plan.tier,
    model: usedModel,
    hasImage,
    visionProfile,
    usage,
    latencyMs,
    reason: hasAudio ? "direct-audio" : plan.reason,
  });

  contextManager.addTurn(logLabel, replyText);

  return {
    text: replyText,
    meta: {
      tier: plan.tier,
      model: usedModel,
      totalTokens: recorded.totalTokens,
      latencyMs,
    },
  };
}

function resolveToken() {
  const envToken = (process.env.IRIS_TOKEN || "").trim();
  if (envToken) return envToken;

  const tokenFile = path.resolve(".bridge-token");
  if (fs.existsSync(tokenFile)) {
    return fs.readFileSync(tokenFile, "utf8").trim();
  }
  const generated = crypto.randomBytes(16).toString("hex");
  fs.writeFileSync(tokenFile, generated, "utf8");
  return generated;
}

function loadDotEnv(filePath) {
  if (!fs.existsSync(filePath)) return;
  const lines = fs.readFileSync(filePath, "utf8").split(/\r?\n/);
  for (const line of lines) {
    const trimmed = line.trim();
    if (!trimmed || trimmed.startsWith("#")) continue;
    const eq = trimmed.indexOf("=");
    if (eq <= 0) continue;
    const key = trimmed.slice(0, eq).trim();
    const val = trimmed.slice(eq + 1).trim();
    if (!(key in process.env)) process.env[key] = val;
  }
}

function getLanIps() {
  const nets = os.networkInterfaces();
  const out = [];
  for (const [name, ifaces] of Object.entries(nets)) {
    for (const info of ifaces || []) {
      if (info.family === "IPv4" && !info.internal && !info.address.startsWith("169.254.")) {
        out.push(`${name}: ${info.address}`);
      }
    }
  }
  return out;
}
