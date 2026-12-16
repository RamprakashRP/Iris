import fs from "node:fs";
import http from "node:http";
import https from "node:https";
import os from "node:os";

function normalizeIp(raw = "") {
  const s = String(raw).trim();
  if (s.startsWith("::ffff:")) return s.slice(7);
  return s;
}

function isTailscaleIp(ip) {
  if (!ip.startsWith("100.")) return false;
  const second = Number(ip.split(".")[1] || -1);
  // CGNAT 100.64.0.0/10 used by Tailscale
  return second >= 64 && second <= 127;
}

function isPrivateLanIp(ip) {
  if (ip === "127.0.0.1" || ip === "::1" || ip === "localhost") return true;
  if (ip.startsWith("10.") || ip.startsWith("192.168.")) return true;
  if (ip.startsWith("172.")) {
    const second = Number(ip.split(".")[1] || -1);
    return second >= 16 && second <= 31;
  }
  return isTailscaleIp(ip);
}

/**
 * Enforces LAN / Tailscale interface access boundaries (Module 5 M5.2).
 * Modes: "auto-private" (default: loopback + RFC1918 LAN + Tailscale 100.64/10),
 * "tailscale-only" (loopback + Tailscale 100.64/10), or "all".
 */
export function isAllowedClientIp(remoteAddress, mode = "auto-private") {
  if (mode === "all") return true;
  const ip = normalizeIp(remoteAddress);
  if (ip === "127.0.0.1" || ip === "::1") return true;
  if (mode === "tailscale-only") return isTailscaleIp(ip);
  return isPrivateLanIp(ip);
}

export function resolveBindHost(bindEnv = "", mode = "auto-private") {
  const explicit = String(bindEnv || "").trim();
  if (explicit) return explicit;
  if (mode === "tailscale-only") {
    const nets = os.networkInterfaces();
    for (const ifaces of Object.values(nets)) {
      for (const info of ifaces || []) {
        if (info.family === "IPv4" && !info.internal && isTailscaleIp(info.address)) {
          return info.address;
        }
      }
    }
  }
  return "0.0.0.0";
}

/**
 * Creates either an HTTPS (`wss://`) server when `tlsCertPath` and `tlsKeyPath` exist, or HTTP
 * (`ws://`) otherwise, applying the private-interface filter to every incoming HTTP request.
 */
export function createBridgeServer({ requestListener, tlsCertPath = "", tlsKeyPath = "", interfaceMode = "auto-private" }) {
  const wrappedListener = (req, res) => {
    if (!isAllowedClientIp(req.socket.remoteAddress, interfaceMode)) {
      res.writeHead(403, { "Content-Type": "text/plain" });
      res.end("Forbidden: interface policy rejects non-private IP.");
      return;
    }
    requestListener(req, res);
  };

  const hasTls = Boolean(tlsCertPath && tlsKeyPath && fs.existsSync(tlsCertPath) && fs.existsSync(tlsKeyPath));
  if (hasTls) {
    const server = https.createServer(
      {
        cert: fs.readFileSync(tlsCertPath),
        key: fs.readFileSync(tlsKeyPath),
      },
      wrappedListener,
    );
    return { server, tlsEnabled: true };
  }

  return { server: http.createServer(wrappedListener), tlsEnabled: false };
}
