import crypto from "node:crypto";
import fs from "node:fs";
import http from "node:http";
import os from "node:os";
import path from "node:path";
import { WebSocketServer } from "ws";

loadDotEnv(path.resolve(".env"));

const PORT = Number(process.env.IRIS_PORT || 8765);
const GEMINI_API_KEY = process.env.GEMINI_API_KEY || "";
const GEMINI_MODEL = process.env.GEMINI_MODEL || "gemini-2.5-flash";
const TOKEN = resolveToken();

const SYSTEM_PROMPT =
  "You are Iris, a concise, helpful voice and vision assistant running on Ray-Ban Meta smart glasses. " +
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

  const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
    GEMINI_MODEL,
  )}:generateContent?key=${encodeURIComponent(GEMINI_API_KEY)}`;

  const res = await fetch(endpoint, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({
      system_instruction: { parts: [{ text: SYSTEM_PROMPT }] },
      contents,
    }),
  });

  if (!res.ok) {
    const body = await res.text();
    throw new Error(`Gemini HTTP ${res.status}: ${body.slice(0, 220)}`);
  }

  const data = await res.json();
  const replyText =
    data?.candidates?.[0]?.content?.parts
      ?.map((p) => p.text || "")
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
  for (const ifaces of Object.values(nets)) {
    for (const info of ifaces || []) {
      if (info.family === "IPv4" && !info.internal) out.push(info.address);
    }
  }
  return out;
}
