import crypto from "node:crypto";
import fs from "node:fs";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import { WebSocketServer } from "ws";

loadDotEnv(path.resolve(".env"));

const PORT = Number(process.env.IRIS_PORT || 8765);
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-3.5-flash-lite";
const GEMINI_FALLBACK_MODEL = process.env.GEMINI_FALLBACK_MODEL || "gemini-3.1-flash-lite";
const TOKEN = resolveToken();

const SYSTEM_PROMPT =
  "You are Iris, a concise, helpful voice and vision assistant running on Ray-Ban Meta smart glasses via the Iris Android app. " +
  "You receive camera snapshots directly from Iris whenever the user asks about what they see—never tell the user to say 'Hey Meta' or use Meta AI. " +
  "Keep spoken answers short (1-3 sentences) unless asked for detail. Avoid markdown formatting, bullet lists, or asterisks.";

const history = [];
const MAX_HISTORY_TURNS = 10;

const server = http.createServer((req, res) => {
  if (req.url === "/health") {
    res.writeHead(200, { "Content-Type": "application/json" });
    res.end(JSON.stringify({ ok: true, model: GEMINI_MODEL }));
    return;
  }
  res.writeHead(404);
  res.end("Not found");
});

const wss = new WebSocketServer({ server, path: "/ws" });

wss.on("connection", (ws, req) => {
  const authHeader = req.headers.authorization || "";
  const provided = authHeader.startsWith("Bearer ") ? authHeader.slice(7).trim() : "";

  if (TOKEN && provided !== TOKEN) {
    ws.send(JSON.stringify({ type: "error", message: "Invalid bridge token." }));
    ws.close(1008, "Unauthorized");
    return;
  }

  console.log(`[Iris Bridge] Phone connected from ${req.socket.remoteAddress}`);

  ws.on("message", async (raw) => {
    let msg;
    try {
      msg = JSON.parse(raw.toString("utf8"));
    } catch {
      ws.send(JSON.stringify({ type: "error", message: "Invalid JSON payload." }));
      return;
    }

    if (msg.type === "capture") {
      try {
        const reply = await saveQuickCapture(msg);
        console.log(`[Capture] ${reply}`);
        ws.send(JSON.stringify({ type: "reply", id: msg.id, text: reply }));
      } catch (err) {
        const message = err instanceof Error ? err.message : String(err);
        console.error(`[Capture Error] ${message}`);
        ws.send(JSON.stringify({ type: "error", id: msg.id, message }));
      }
      return;
    }

    if (msg.type !== "query" || !msg.text) return;

    const hasImage = Boolean(msg.imageBase64);
    console.log(`[Query] ${hasImage ? "[+Photo] " : ""}${msg.text}`);

    try {
      const reply = await askGemini(msg.text, msg.imageBase64, msg.mimeType || "image/jpeg");
      console.log(`[Reply] ${reply}`);
      ws.send(JSON.stringify({ type: "reply", id: msg.id, text: reply }));
    } catch (err) {
      const message = err instanceof Error ? err.message : String(err);
      console.error(`[Error] ${message}`);
      ws.send(JSON.stringify({ type: "error", id: msg.id, message }));
    }
  });

  ws.on("close", () => {
    console.log("[Iris Bridge] Phone disconnected");
  });
});

server.listen(PORT, "0.0.0.0", () => {
  const ips = getLanIps();
  console.log("========================================");
  console.log("  IRIS — Gemini Test Bridge Running");
  console.log("========================================");
  console.log(`Model : ${GEMINI_MODEL}`);
  console.log(`Port  : ${PORT}`);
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
      caption = await askGemini(
        "Give a 1-sentence label describing what is shown in this saved photo.",
        msg.imageBase64,
        msg.mimeType || "image/jpeg",
      );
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

async function askGemini(text, imageBase64, mimeType) {
  if (!GEMINI_API_KEY || GEMINI_API_KEY === "your_gemini_api_key_here") {
    return "Bridge connected, but GEMINI_API_KEY is not set in bridge-server dot env yet.";
  }

  const userParts = [{ text }];
  if (imageBase64) {
    userParts.push({
      inline_data: {
        mime_type: mimeType,
        data: imageBase64,
      },
    });
  }

  const contents = [
    ...history.slice(-MAX_HISTORY_TURNS * 2),
    { role: "user", parts: userParts },
  ];

  const modelsToTry = [GEMINI_MODEL];
  if (GEMINI_FALLBACK_MODEL && GEMINI_FALLBACK_MODEL !== GEMINI_MODEL) {
    modelsToTry.push(GEMINI_FALLBACK_MODEL);
  }

  let data = null;
  let lastError = null;
  for (const model of modelsToTry) {
    const t0 = Date.now();
    const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
      model,
    )}:generateContent`;

    const generationConfig = { maxOutputTokens: 256 };
    if (model.includes("3.5") || model.includes("3.6") || model.includes("3.8")) {
      generationConfig.thinkingConfig = { thinkingLevel: "MINIMAL" };
    }

    const res = await fetch(endpoint, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "x-goog-api-key": GEMINI_API_KEY,
      },
      signal: AbortSignal.timeout(15_000),
      body: JSON.stringify({
        system_instruction: { parts: [{ text: SYSTEM_PROMPT }] },
        contents,
        generationConfig,
      }),
    });

    if (res.ok) {
      data = await res.json();
      console.log(`[Gemini] ${model} responded in ${Date.now() - t0}ms`);
      break;
    }

    const body = await res.text();
    if (res.status === 429) {
      lastError = new Error("Gemini rate limit reached on free tier. Wait a few seconds and try again.");
      continue;
    }
    if (res.status === 503) {
      lastError = new Error("Gemini model temporarily busy. Please try again.");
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

  // Store text-only turn in short history so images don't bloat subsequent turns.
  history.push({ role: "user", parts: [{ text }] });
  history.push({ role: "model", parts: [{ text: replyText }] });
  if (history.length > MAX_HISTORY_TURNS * 2) {
    history.splice(0, history.length - MAX_HISTORY_TURNS * 2);
  }

  return replyText;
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
