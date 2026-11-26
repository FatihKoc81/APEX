// APEX phone LLM proxy (Termux). Puts a key in front of Ollama so the Cloudflare tunnel
// can expose it safely: only APEX, which knows the key, can use the model.
//   key:   ~/.apex-llm-key (one line), never printed or logged
//   in:    http://127.0.0.1:8088  (the tunnel's public hostname points here)
//   out:   http://127.0.0.1:11434 (Ollama's OpenAI-compatible /v1 API)
import http from "node:http";
import { readFileSync } from "node:fs";
import { timingSafeEqual } from "node:crypto";
import { homedir } from "node:os";

const KEY = Buffer.from(readFileSync(`${homedir()}/.apex-llm-key`, "utf8").trim());
const PORT = Number(process.env.APEX_LLM_PORT || 8088);
const OLLAMA = process.env.OLLAMA_URL || "http://127.0.0.1:11434";
const ALLOWED = new Set(["GET /v1/models", "POST /v1/chat/completions"]);

function authorized(req) {
  const got = Buffer.from(String(req.headers.authorization || "").replace(/^Bearer\s+/i, ""));
  return got.length === KEY.length && timingSafeEqual(got, KEY);
}

http.createServer(async (req, res) => {
  const route = `${req.method} ${(req.url || "").split("?")[0]}`;
  if (!authorized(req)) { res.writeHead(401, { "content-type": "application/json" }); return res.end('{"error":"unauthorized"}'); }
  if (!ALLOWED.has(route)) { res.writeHead(404, { "content-type": "application/json" }); return res.end('{"error":"not found"}'); }
  const chunks = []; let size = 0;
  for await (const c of req) { size += c.length; if (size > 4_000_000) { res.writeHead(413); return res.end(); } chunks.push(c); }
  try {
    const r = await fetch(OLLAMA + req.url, { method: req.method, headers: { "content-type": "application/json" }, body: req.method === "POST" ? Buffer.concat(chunks) : undefined });
    res.writeHead(r.status, { "content-type": r.headers.get("content-type") || "application/json" });
    res.end(Buffer.from(await r.arrayBuffer()));
  } catch {
    res.writeHead(502, { "content-type": "application/json" }); res.end('{"error":"ollama is not running"}');
  }
}).listen(PORT, "127.0.0.1", () => console.log(`apex-llm-proxy on 127.0.0.1:${PORT}`));
