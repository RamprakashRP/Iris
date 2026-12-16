import { WebSocket } from "ws";
import { buildPersonaSystemPrompt } from "./persona.mjs";

const LIVE_WS_ENDPOINT =
  "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent";

/**
 * Bidirectional Gemini Live session (Module 4 M4.2) proxying 16kHz PCM audio + ~1fps JPEG frames
 * upstream and streaming 24kHz native audio + live transcripts + barge-in interrupts back to Iris.
 */
export class GeminiLiveSession {
  constructor({
    apiKey,
    model = "gemini-2.5-flash-native-audio-latest",
    baseSystemPrompt,
    personaId = "warm",
    customPersona = "",
    voiceName = "Aoede",
    onClientMessage,
    onUsage,
  }) {
    this.apiKey = apiKey;
    this.model = model;
    this.baseSystemPrompt = baseSystemPrompt;
    this.personaId = personaId;
    this.customPersona = customPersona;
    this.voiceName = voiceName;
    this.onClientMessage = onClientMessage;
    this.onUsage = onUsage;

    this.ws = null;
    this.ready = false;
    this.closed = false;
    this.pendingUserTranscript = "";
    this.pendingModelTranscript = "";
    this.turnStartMs = Date.now();
  }

  start() {
    if (!this.apiKey) {
      this.onClientMessage({
        type: "live_error",
        message: "GEMINI_API_KEY is missing in bridge-server/.env.",
      });
      return;
    }

    const url = `${LIVE_WS_ENDPOINT}?key=${encodeURIComponent(this.apiKey)}`;
    const upstream = new WebSocket(url);
    this.ws = upstream;

    upstream.on("open", () => {
      if (this.closed) {
        upstream.close();
        return;
      }
      const systemText = buildPersonaSystemPrompt(
        this.baseSystemPrompt,
        this.personaId,
        this.customPersona,
        true,
      );
      upstream.send(
        JSON.stringify({
          setup: {
            model: `models/${this.model}`,
            generationConfig: {
              responseModalities: ["AUDIO"],
              speechConfig: {
                voiceConfig: {
                  prebuiltVoiceConfig: { voiceName: this.voiceName || "Aoede" },
                },
              },
            },
            systemInstruction: { parts: [{ text: systemText }] },
            inputAudioTranscription: {},
            outputAudioTranscription: {},
          },
        }),
      );
    });

    upstream.on("message", (raw) => {
      if (this.closed) return;
      let msg;
      try {
        msg = JSON.parse(raw.toString("utf8"));
      } catch {
        return;
      }

      if (msg.setupComplete) {
        this.ready = true;
        console.log(`[Live] Gemini Live connected (${this.model}, voice=${this.voiceName})`);
        this.onClientMessage({ type: "live_started", model: this.model });
        return;
      }

      const sc = msg.serverContent;
      if (sc?.interrupted) {
        this.onClientMessage({ type: "live_interrupted" });
      }

      if (sc?.inputTranscription?.text) {
        this.pendingUserTranscript += sc.inputTranscription.text;
        this.onClientMessage({
          type: "live_transcript",
          role: "user",
          text: this.pendingUserTranscript.trim(),
          final: false,
        });
      }

      if (sc?.outputTranscription?.text) {
        if (!this.pendingModelTranscript) {
          this.turnStartMs = Date.now();
        }
        this.pendingModelTranscript += sc.outputTranscription.text;
        this.onClientMessage({
          type: "live_transcript",
          role: "model",
          text: this.pendingModelTranscript.trim(),
          final: false,
        });
      }

      const parts = sc?.modelTurn?.parts || [];
      for (const part of parts) {
        if (part.inlineData?.data) {
          const mime = part.inlineData.mimeType || "audio/pcm;rate=24000";
          const rateMatch = mime.match(/rate=(\d+)/i);
          this.onClientMessage({
            type: "live_audio",
            pcmBase64: part.inlineData.data,
            sampleRate: rateMatch ? Number(rateMatch[1]) : 24000,
          });
        }
      }

      if (sc?.turnComplete) {
        const userText = this.pendingUserTranscript.trim();
        const modelText = this.pendingModelTranscript.trim();
        if (userText) {
          this.onClientMessage({ type: "live_transcript", role: "user", text: userText, final: true });
        }
        if (modelText) {
          this.onClientMessage({ type: "live_transcript", role: "model", text: modelText, final: true });
        }
        if (this.onUsage && (msg.usageMetadata || modelText)) {
          this.onUsage({
            text: userText || "[Live voice turn]",
            model: this.model,
            usage: msg.usageMetadata || {},
            latencyMs: Date.now() - this.turnStartMs,
          });
        }
        this.pendingUserTranscript = "";
        this.pendingModelTranscript = "";
      }
    });

    upstream.on("close", (code, reason) => {
      const reasonStr = reason ? reason.toString() : "";
      console.log(`[Live] Session closed (${code} ${reasonStr})`);
      this.ready = false;
      if (!this.closed) {
        this.closed = true;
        this.onClientMessage({ type: "live_stopped", reason: reasonStr || `Closed (${code})` });
      }
    });

    upstream.on("error", (err) => {
      console.error(`[Live Error] ${err.message}`);
      this.onClientMessage({ type: "live_error", message: err.message });
    });
  }

  sendAudioPcm(pcmBase64) {
    if (!this.ready || this.closed || !this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    this.ws.send(
      JSON.stringify({
        realtimeInput: {
          audio: { mimeType: "audio/pcm;rate=16000", data: pcmBase64 },
        },
      }),
    );
  }

  sendVideoJpeg(imageBase64, mimeType = "image/jpeg") {
    if (!this.ready || this.closed || !this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    this.ws.send(
      JSON.stringify({
        realtimeInput: {
          video: { mimeType, data: imageBase64 },
        },
      }),
    );
  }

  sendText(text) {
    if (!this.ready || this.closed || !this.ws || this.ws.readyState !== WebSocket.OPEN) return;
    this.ws.send(
      JSON.stringify({
        clientContent: {
          turns: [{ role: "user", parts: [{ text }] }],
          turnComplete: true,
        },
      }),
    );
  }

  close() {
    if (this.closed) return;
    this.closed = true;
    this.ready = false;
    try {
      this.ws?.close(1000, "Stopped by client");
    } catch {
      // ignore close race
    }
    this.ws = null;
  }
}
