import fs from "node:fs";
import path from "node:path";

const COMPLEX_REASONING_REGEX =
  /\b(?:explain|analyze|analyse|compare|difference between|pros and cons|step by step|calculate|debug|troubleshoot|summarize|translate|why did|how does)\b/i;

const DENSE_VISION_REGEX =
  /\b(?:read|transcribe|menu|ingredients|receipt|nutrition|label|serial|error code|fine print|document)\b/i;

/**
 * Deterministic server-side fast-path (Module 3 M3.1) catching simple queries sent over manual text
 * or remote controls without burning Gemini API tokens.
 */
export function tryBridgeFastPath(text, hasImage, telemetryStore, lastReply) {
  if (hasImage) return null;
  const normalized = String(text || "")
    .toLowerCase()
    .replace(/[?.!,;]+$/g, "")
    .replace(/\s+/g, " ")
    .trim();
  if (!normalized) return null;

  if (["what time is it", "whats the time", "what's the time", "current time"].includes(normalized)) {
    return {
      text: `It's ${new Date().toLocaleTimeString([], { hour: "numeric", minute: "2-digit" })}.`,
      reason: "bridge-clock",
    };
  }

  if (["what date is it", "what's today's date", "what day is it", "what day is today"].includes(normalized)) {
    return {
      text: `Today is ${new Date().toLocaleDateString([], { weekday: "long", month: "long", day: "numeric", year: "numeric" })}.`,
      reason: "bridge-date",
    };
  }

  if (["repeat", "repeat that", "say that again", "what did you say"].includes(normalized)) {
    return {
      text: lastReply || "I haven't replied in this session yet.",
      reason: "bridge-repeat",
    };
  }

  if (
    [
      "usage stats",
      "token usage",
      "api usage",
      "cost stats",
      "how much did i spend",
      "telemetry",
    ].includes(normalized)
  ) {
    const snap = telemetryStore.getSnapshot();
    const t = snap.today;
    const costCents = (t.estimatedCostUsd * 100).toFixed(3);
    return {
      text: `Today you ran ${t.queries} queries (${t.fastPathHits} free fast-path), used ${t.totalTokens} tokens, and spent roughly ${costCents} cents.`,
      reason: "bridge-telemetry",
    };
  }

  return null;
}

/**
 * Selects between the cheap/fast Lite model and the Smart model based on query complexity and
 * dense-OCR vision intent (Module 3 M3.2 & M3.4).
 */
export function routeQuery({
  text,
  hasImage,
  visionProfile,
  liteModel,
  smartModel,
  fallbackModel,
  maxOutLite,
  maxOutSmart,
}) {
  const words = String(text || "").trim().split(/\s+/).filter(Boolean).length;
  const needsDetailedText = /\b(?:in detail|step by step|detailed|thoroughly|explain everything)\b/i.test(
    text,
  );
  const needsSmart =
    words >= 24 ||
    COMPLEX_REASONING_REGEX.test(text) ||
    (hasImage && (visionProfile === "1280px@85%" || DENSE_VISION_REGEX.test(text)));

  const tier = needsSmart && smartModel ? "smart" : "lite";
  const primary = tier === "smart" ? smartModel : liteModel;
  const maxOutputTokens = tier === "smart" || needsDetailedText ? maxOutSmart : maxOutLite;

  const candidates = [];
  for (const m of [primary, liteModel, fallbackModel]) {
    if (m && !candidates.includes(m)) candidates.push(m);
  }

  return {
    tier,
    primaryModel: primary,
    modelsToTry: candidates,
    maxOutputTokens,
    reason: needsSmart ? "complex-or-ocr" : "fast-default",
  };
}

/**
 * Compresses rolling multi-turn conversation history so only recent turns stay verbatim while older
 * exchanges fold into a tight text digest (Module 3 M3.5).
 */
export class RollingContextManager {
  constructor(maxRecentTurns = 4, maxSummaryChars = 700) {
    this.maxRecentTurns = maxRecentTurns;
    this.maxSummaryChars = maxSummaryChars;
    this.recentTurns = [];
    this.summaryLines = [];
  }

  addTurn(userText, modelReply) {
    this.recentTurns.push({
      user: String(userText || "").trim(),
      model: String(modelReply || "").trim(),
    });
    while (this.recentTurns.length > this.maxRecentTurns) {
      const evicted = this.recentTurns.shift();
      const uSnip = evicted.user.replace(/\s+/g, " ").slice(0, 70);
      const aSnip = evicted.model.replace(/\s+/g, " ").slice(0, 90);
      this.summaryLines.push(`U: ${uSnip} -> Iris: ${aSnip}`);
      while (this.summaryLines.join("\n").length > this.maxSummaryChars && this.summaryLines.length > 1) {
        this.summaryLines.shift();
      }
    }
  }

  getSummaryText() {
    return this.summaryLines.join("\n");
  }

  buildContents(currentUserParts) {
    const contents = [];
    const summary = this.getSummaryText();
    if (summary) {
      contents.push({
        role: "user",
        parts: [{ text: `[Earlier conversation digest]\n${summary}` }],
      });
      contents.push({
        role: "model",
        parts: [{ text: "Understood, I have that context." }],
      });
    }
    for (const turn of this.recentTurns) {
      contents.push({ role: "user", parts: [{ text: turn.user }] });
      contents.push({ role: "model", parts: [{ text: turn.model }] });
    }
    contents.push({ role: "user", parts: currentUserParts });
    return contents;
  }

  clear() {
    this.recentTurns = [];
    this.summaryLines = [];
  }
}

/**
 * Manages optional Gemini Context Caching (POST /v1beta/cachedContents) for large static system
 * prompts + Project 2 personal profiles (Module 3 M3.5). Gracefully stays in inline-system mode
 * when total static context is below Gemini's minimum cacheable token threshold (~1024 tokens).
 */
export class ContextCacheManager {
  constructor({ apiKey, baseSystemPrompt, profilePath, enabled }) {
    this.apiKey = apiKey;
    this.baseSystemPrompt = baseSystemPrompt;
    this.profilePath = profilePath;
    this.enabled = enabled;
    this.cachesByModel = new Map();
    this.status = "standby";
  }

  getStaticSystemText() {
    let profileText = "";
    if (this.profilePath && fs.existsSync(this.profilePath)) {
      try {
        profileText = fs.readFileSync(this.profilePath, "utf8").trim();
      } catch {
        profileText = "";
      }
    }
    return profileText
      ? `${this.baseSystemPrompt}\n\n[User Profile & Preferences]\n${profileText}`
      : this.baseSystemPrompt;
  }

  async getOrCreateCacheName(model) {
    if (!this.enabled || !this.apiKey) {
      this.status = "disabled";
      return null;
    }

    const staticText = this.getStaticSystemText();
    const estTokens = Math.ceil(staticText.length / 4);
    if (estTokens < 1200) {
      this.status = `standby (${estTokens} < 1200 tok min)`;
      return null;
    }

    const existing = this.cachesByModel.get(model);
    if (existing && existing.expiresAt > Date.now() + 60_000) {
      this.status = `active (${model})`;
      return existing.name;
    }

    try {
      const res = await fetch("https://generativelanguage.googleapis.com/v1beta/cachedContents", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": this.apiKey,
        },
        signal: AbortSignal.timeout(8_000),
        body: JSON.stringify({
          model: `models/${model}`,
          systemInstruction: { parts: [{ text: this.baseSystemPrompt }] },
          contents: [{ role: "user", parts: [{ text: staticText }] }],
          ttl: "3600s",
        }),
      });
      if (!res.ok) {
        this.status = `inline fallback (HTTP ${res.status})`;
        return null;
      }
      const created = await res.json();
      if (created?.name) {
        this.cachesByModel.set(model, {
          name: created.name,
          expiresAt: Date.now() + 55 * 60_000,
        });
        this.status = `active (${created.name.split("/").pop()})`;
        return created.name;
      }
    } catch {
      this.status = "inline fallback (cache error)";
    }
    return null;
  }

  invalidate(model) {
    this.cachesByModel.delete(model);
  }
}
