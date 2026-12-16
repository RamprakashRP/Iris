import { resolvePersona } from "./persona.mjs";

function wrapPcm16AsWav(pcmBuffer, sampleRate = 24000, channels = 1) {
  const bitsPerSample = 16;
  const byteRate = sampleRate * channels * (bitsPerSample / 8);
  const blockAlign = channels * (bitsPerSample / 8);
  const dataSize = pcmBuffer.length;
  const header = Buffer.alloc(44);

  header.write("RIFF", 0);
  header.writeUInt32LE(36 + dataSize, 4);
  header.write("WAVE", 8);
  header.write("fmt ", 12);
  header.writeUInt32LE(16, 16);
  header.writeUInt16LE(1, 20);
  header.writeUInt16LE(channels, 22);
  header.writeUInt32LE(sampleRate, 24);
  header.writeUInt32LE(byteRate, 28);
  header.writeUInt16LE(blockAlign, 32);
  header.writeUInt16LE(bitsPerSample, 34);
  header.write("data", 36);
  header.writeUInt32LE(dataSize, 40);

  return Buffer.concat([header, pcmBuffer]);
}

function parsePcmMimeParams(mimeType = "") {
  const rateMatch = mimeType.match(/rate=(\d+)/i);
  const chanMatch = mimeType.match(/channels=(\d+)/i);
  return {
    sampleRate: rateMatch ? Number(rateMatch[1]) : 24000,
    channels: chanMatch ? Number(chanMatch[1]) : 1,
  };
}

async function synthesizeWithGemini({
  text,
  voiceName,
  apiKey,
  models,
}) {
  if (!apiKey) return null;

  for (const model of models) {
    try {
      const endpoint = `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(
        model,
      )}:generateContent`;
      const res = await fetch(endpoint, {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "x-goog-api-key": apiKey,
        },
        signal: AbortSignal.timeout(12_000),
        body: JSON.stringify({
          contents: [{ role: "user", parts: [{ text }] }],
          generationConfig: {
            responseModalities: ["AUDIO"],
            speechConfig: {
              voiceConfig: {
                prebuiltVoiceConfig: {
                  voiceName: voiceName || "Aoede",
                },
              },
            },
          },
        }),
      });
      if (!res.ok) continue;
      const json = await res.json();
      const audioPart = json?.candidates?.[0]?.content?.parts?.find((p) => p.inlineData?.data);
      if (!audioPart?.inlineData?.data) continue;

      const mime = audioPart.inlineData.mimeType || "audio/wav";
      let buf = Buffer.from(audioPart.inlineData.data, "base64");
      let outMime = mime;
      if (/audio\/(?:l16|pcm)/i.test(mime)) {
        const { sampleRate, channels } = parsePcmMimeParams(mime);
        buf = wrapPcm16AsWav(buf, sampleRate, channels);
        outMime = "audio/wav";
      }
      return {
        audioBase64: buf.toString("base64"),
        audioMimeType: outMime,
        provider: "gemini",
        model,
      };
    } catch {
      // Try fallback TTS model cleanly
    }
  }
  return null;
}

async function synthesizeWithElevenLabs({ text, apiKey, voiceId }) {
  if (!apiKey) return null;
  const targetVoice = voiceId || "EXAVITQu4vr4xnSDxMaL";
  const endpoint = `https://api.elevenlabs.io/v1/text-to-speech/${encodeURIComponent(
    targetVoice,
  )}?output_format=mp3_44100_128`;
  const res = await fetch(endpoint, {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "xi-api-key": apiKey,
    },
    signal: AbortSignal.timeout(10_000),
    body: JSON.stringify({
      text,
      model_id: "eleven_flash_v2_5",
    }),
  });
  if (!res.ok) return null;
  const arr = Buffer.from(await res.arrayBuffer());
  return {
    audioBase64: arr.toString("base64"),
    audioMimeType: "audio/mpeg",
    provider: "elevenlabs",
    model: "eleven_flash_v2_5",
  };
}

/**
 * Pluggable Cloud TTS (Module 4 M4.3). Supports Gemini expressive TTS and optional ElevenLabs,
 * always normalizing raw PCM to WAV so Android MediaPlayer plays cleanly over A2DP.
 */
export async function synthesizeSpeech({
  text,
  provider = "android",
  voiceName = "Aoede",
  personaId = "warm",
  geminiApiKey,
  geminiTtsModels = ["gemini-3.8-flash-lite-tts", "gemini-3.1-flash-tts-preview"],
  elevenLabsApiKey = "",
  elevenLabsVoiceId = "",
}) {
  if (!text || provider === "android") return null;

  if (provider === "elevenlabs") {
    const el = await synthesizeWithElevenLabs({
      text,
      apiKey: elevenLabsApiKey,
      voiceId: elevenLabsVoiceId,
    });
    if (el) return el;
  }

  return synthesizeWithGemini({
    text,
    voiceName,
    apiKey: geminiApiKey,
    models: geminiTtsModels,
  });
}
