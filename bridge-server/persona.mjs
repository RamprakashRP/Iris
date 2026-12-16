export const PERSONA_PRESETS = {
  warm: {
    id: "warm",
    label: "Natural Warm",
    instruction:
      "Speak like a thoughtful, warm human companion. Use natural contractions, calm warmth, and conversational phrasing. Keep spoken replies brief (1-3 sentences) unless asked for depth, with zero markdown or bullet symbols.",
    ttsInstruction: "Say warmly in a natural conversational tone",
  },
  concise: {
    id: "concise",
    label: "Concise Direct",
    instruction:
      "Be crisp, direct, and efficient. Give the answer immediately in under 15-20 words when possible, with zero filler or fluff and zero markdown.",
    ttsInstruction: "Say crisply and directly",
  },
  witty: {
    id: "witty",
    label: "Witty Companion",
    instruction:
      "Be sharp, upbeat, and lightly witty like an insightful friend on smart glasses. Keep answers tight (1-2 sentences) and genuinely helpful, never cringey or verbose, and avoid markdown.",
    ttsInstruction: "Say in an upbeat, friendly, lightly witty tone",
  },
  coach: {
    id: "coach",
    label: "Calm Coach",
    instruction:
      "Be steady, clear, and encouraging like an expert hands-free coach guiding someone through a real-world task. Give one clear step at a time unless asked for the full list, with zero markdown.",
    ttsInstruction: "Say steadily and reassuringly like a calm coach",
  },
};

export function resolvePersona(personaId = "warm") {
  const key = String(personaId || "warm").toLowerCase().trim();
  return PERSONA_PRESETS[key] || PERSONA_PRESETS.warm;
}

export function buildPersonaSystemPrompt(basePrompt, personaId = "warm", customStyle = "", isLive = false) {
  const preset = resolvePersona(personaId);
  const parts = [basePrompt, `[Voice & Phrasing Style: ${preset.label}] ${preset.instruction}`];
  if (customStyle && String(customStyle).trim()) {
    parts.push(`[User Custom Style Note] ${String(customStyle).trim()}`);
  }
  if (isLive) {
    parts.push(
      "[Live Mode Active] You are in a real-time duplex voice (and optional ~1fps glasses camera) session. " +
        "Keep turns short so conversation feels natural, respond immediately when spoken to, and only describe camera changes when asked or genuinely helpful.",
    );
  }
  return parts.join("\n");
}
