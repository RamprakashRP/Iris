import fs from "node:fs";
import path from "node:path";

const TELEMETRY_FILE = path.resolve("telemetry.json");
const MAX_RECENT_EVENTS = 40;

/**
 * Approximate USD per 1M tokens for Gemini Flash tiers (editable for custom billing rates).
 * Cached input tokens are billed at ~25% of standard input rate.
 */
const MODEL_RATES_PER_1M = {
  "gemini-3.5-flash-lite": { input: 0.075, output: 0.3, cached: 0.01875 },
  "gemini-3.1-flash-lite": { input: 0.075, output: 0.3, cached: 0.01875 },
  "gemini-3.5-flash": { input: 0.3, output: 1.2, cached: 0.075 },
  "gemini-2.5-flash-native-audio": { input: 0.5, output: 2.0, cached: 0.125 },
  "gemini-3.1-flash-live": { input: 0.5, output: 2.0, cached: 0.125 },
  default: { input: 0.1, output: 0.4, cached: 0.025 },
};

function getRates(model) {
  const key = Object.keys(MODEL_RATES_PER_1M).find((k) => model && model.includes(k));
  return MODEL_RATES_PER_1M[key || "default"];
}

function emptyBucket() {
  return {
    queries: 0,
    fastPathHits: 0,
    liteQueries: 0,
    smartQueries: 0,
    liveQueries: 0,
    imagesSent: 0,
    promptTokens: 0,
    outputTokens: 0,
    cachedTokens: 0,
    thoughtTokens: 0,
    totalTokens: 0,
    estimatedCostUsd: 0,
  };
}

export class TelemetryStore {
  constructor() {
    this.data = this.#load();
  }

  #load() {
    if (fs.existsSync(TELEMETRY_FILE)) {
      try {
        const parsed = JSON.parse(fs.readFileSync(TELEMETRY_FILE, "utf8"));
        return {
          startedAt: parsed.startedAt || new Date().toISOString(),
          lifetime: { ...emptyBucket(), ...(parsed.lifetime || {}) },
          daily: parsed.daily || {},
          recentEvents: Array.isArray(parsed.recentEvents) ? parsed.recentEvents : [],
        };
      } catch {
        // Fall through to fresh telemetry file if corrupted
      }
    }
    return {
      startedAt: new Date().toISOString(),
      lifetime: emptyBucket(),
      daily: {},
      recentEvents: [],
    };
  }

  #save() {
    try {
      fs.writeFileSync(TELEMETRY_FILE, JSON.stringify(this.data, null, 2), "utf8");
    } catch {
      // Non-fatal persistence error
    }
  }

  #todayKey() {
    return new Date().toISOString().slice(0, 10);
  }

  estimateCost(model, usage = {}) {
    const rates = getRates(model);
    const cached = usage.cachedContentTokenCount || 0;
    const uncachedPrompt = Math.max(0, (usage.promptTokenCount || 0) - cached);
    const out = (usage.candidatesTokenCount || 0) + (usage.thoughtsTokenCount || 0);
    return (
      (uncachedPrompt * rates.input + cached * rates.cached + out * rates.output) / 1_000_000
    );
  }

  recordEvent({
    text,
    tier,
    model,
    hasImage = false,
    visionProfile = null,
    usage = {},
    latencyMs = 0,
    reason = "",
  }) {
    const dayKey = this.#todayKey();
    if (!this.data.daily[dayKey]) {
      this.data.daily[dayKey] = emptyBucket();
    }

    const promptTok = usage.promptTokenCount || 0;
    const outputTok = usage.candidatesTokenCount || 0;
    const cachedTok = usage.cachedContentTokenCount || 0;
    const thoughtTok = usage.thoughtsTokenCount || 0;
    const totalTok = usage.totalTokenCount || promptTok + outputTok + thoughtTok;
    const costUsd = tier === "fast-path" ? 0 : this.estimateCost(model, usage);

    for (const bucket of [this.data.lifetime, this.data.daily[dayKey]]) {
      bucket.queries += 1;
      if (tier === "fast-path") bucket.fastPathHits += 1;
      else if (tier === "live") bucket.liveQueries = (bucket.liveQueries || 0) + 1;
      else if (tier === "smart") bucket.smartQueries += 1;
      else bucket.liteQueries += 1;
      if (hasImage) bucket.imagesSent += 1;
      bucket.promptTokens += promptTok;
      bucket.outputTokens += outputTok;
      bucket.cachedTokens += cachedTok;
      bucket.thoughtTokens += thoughtTok;
      bucket.totalTokens += totalTok;
      bucket.estimatedCostUsd = Number((bucket.estimatedCostUsd + costUsd).toFixed(8));
    }

    this.data.recentEvents.unshift({
      timestamp: new Date().toISOString(),
      preview: String(text || "").slice(0, 80),
      tier,
      model,
      hasImage,
      visionProfile,
      promptTokens: promptTok,
      outputTokens: outputTok,
      cachedTokens: cachedTok,
      totalTokens: totalTok,
      costUsd: Number(costUsd.toFixed(6)),
      latencyMs,
      reason,
    });
    if (this.data.recentEvents.length > MAX_RECENT_EVENTS) {
      this.data.recentEvents.length = MAX_RECENT_EVENTS;
    }

    this.#save();
    return { totalTokens: totalTok, costUsd };
  }

  getSnapshot(extra = {}) {
    const dayKey = this.#todayKey();
    return {
      todayKey: dayKey,
      today: this.data.daily[dayKey] || emptyBucket(),
      lifetime: this.data.lifetime,
      recentEvents: this.data.recentEvents.slice(0, 20),
      ...extra,
    };
  }

  renderDashboardHtml(extra = {}) {
    const snap = this.getSnapshot(extra);
    const initialJson = JSON.stringify(snap).replace(/</g, "\\u003c");
    return `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Iris Bridge — Token & Cost Telemetry</title>
  <style>
    :root { color-scheme: dark; --bg: #05070b; --card: #0c111a; --border: #1b2434; --accent: #38bdf8; --good: #10b981; --muted: #94a3b8; }
    body { margin: 0; font-family: ui-sans-serif, system-ui, -apple-system, sans-serif; background: var(--bg); color: #e2e8f0; padding: 24px; }
    .wrap { max-width: 1020px; margin: 0 auto; }
    h1 { margin: 0 0 6px; font-size: 24px; letter-spacing: 0.4px; }
    .sub { color: var(--muted); font-size: 13px; margin-bottom: 20px; }
    .grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(190px, 1fr)); gap: 12px; margin-bottom: 20px; }
    .card { background: var(--card); border: 1px solid var(--border); border-radius: 12px; padding: 14px 16px; }
    .label { font-size: 11px; text-transform: uppercase; letter-spacing: 0.08em; color: var(--muted); }
    .val { font-size: 22px; font-weight: 700; margin-top: 6px; color: #f8fafc; }
    .pill { display: inline-block; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 600; }
    .pill-lite { background: rgba(56,189,248,.14); color: var(--accent); }
    .pill-smart { background: rgba(168,85,247,.16); color: #c084fc; }
    .pill-live { background: rgba(244,63,94,.16); color: #fb7185; }
    .pill-fast { background: rgba(16,185,129,.16); color: var(--good); }
    table { width: 100%; border-collapse: collapse; background: var(--card); border: 1px solid var(--border); border-radius: 12px; overflow: hidden; }
    th, td { text-align: left; padding: 10px 12px; border-bottom: 1px solid var(--border); font-size: 13px; }
    th { color: var(--muted); font-weight: 600; font-size: 11px; text-transform: uppercase; }
    tr:last-child td { border-bottom: 0; }
  </style>
</head>
<body>
  <div class="wrap">
    <h1>IRIS Telemetry Dashboard</h1>
    <div class="sub" id="meta">Loading runtime info...</div>
    <div class="grid" id="cards"></div>
    <table>
      <thead>
        <tr><th>Time</th><th>Tier</th><th>Model / Vision</th><th>Tokens (In/Out/Cached)</th><th>Est. Cost</th><th>Latency</th><th>Prompt</th></tr>
      </thead>
      <tbody id="rows"></tbody>
    </table>
  </div>
  <script>
    const fmtCost = (n) => '$' + Number(n || 0).toFixed(5);
    const pillClass = (t) => t === 'fast-path' ? 'pill-fast' : (t === 'live' ? 'pill-live' : (t === 'smart' ? 'pill-smart' : 'pill-lite'));
    function render(d) {
      document.getElementById('meta').textContent =
        'Lite: ' + (d.liteModel || '-') +
        ' · Smart: ' + (d.smartModel || '-') +
        ' · History Digest: ' + (d.summaryChars || 0) + ' chars' +
        ' · Context Cache: ' + (d.cacheStatus || 'standby');
      const t = d.today || {};
      const l = d.lifetime || {};
      const cards = [
        ['Today Queries', t.queries + ' (' + t.fastPathHits + ' fast-path)'],
        ['Today Tokens', Number(t.totalTokens || 0).toLocaleString()],
        ['Today Est. Cost', fmtCost(t.estimatedCostUsd)],
        ['Tier Mix (Today)', t.liteQueries + ' lite / ' + t.smartQueries + ' smart / ' + (t.liveQueries || 0) + ' live'],
        ['Cached Tokens', Number(t.cachedTokens || 0).toLocaleString()],
        ['Lifetime Cost', fmtCost(l.estimatedCostUsd) + ' (' + l.queries + ' reqs)']
      ];
      document.getElementById('cards').innerHTML = cards.map(
        ([k, v]) => '<div class="card"><div class="label">' + k + '</div><div class="val">' + v + '</div></div>'
      ).join('');
      document.getElementById('rows').innerHTML = (d.recentEvents || []).map((e) => {
        const tm = new Date(e.timestamp).toLocaleTimeString();
        const mod = (e.model || '-') + (e.visionProfile ? ' · ' + e.visionProfile : '');
        const tok = e.promptTokens + ' / ' + e.outputTokens + ' / ' + e.cachedTokens;
        return '<tr><td>' + tm + '</td><td><span class="pill ' + pillClass(e.tier) + '">' + e.tier +
          '</span></td><td>' + mod + '</td><td>' + tok + '</td><td>' + fmtCost(e.costUsd) +
          '</td><td>' + e.latencyMs + 'ms</td><td>' + escapeHtml(e.preview) + '</td></tr>';
      }).join('');
    }
    function escapeHtml(s) {
      return String(s || '').replace(/[&<>"]/g, (c) => ({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]));
    }
    render(${initialJson});
    setInterval(async () => {
      try {
        const res = await fetch('/api/telemetry');
        if (res.ok) render(await res.json());
      } catch {}
    }, 5000);
  </script>
</body>
</html>`;
  }
}
