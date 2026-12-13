// APEX Ses (owner 2026-12-08: "Klonumuz bir defa kaydedilsin, oradan üretsin" + "cevap hızlansın, kalite düşmesin"):
// the owner's voice clone on Modal GPU (modal/voice_app.py, same Chatterbox model and worker as the dub's CPU path).
// The server sends the owner's recording + the saved ElevenLabs pieces once (and again when they change), then asks for speech:
// spoken replies in /voice/tts and dub lines for the runner through /dub/voice/<link>/speak.
import { createHash } from "node:crypto";
import { log } from "./logger.js";
import { materialAudio, materialList } from "./voicelib.js";

const DEFAULT_URL = "https://fatihkoc7--apex-ses-voicegen-web.us-east.modal.run";

export function ownVoiceUrl(): string { return (process.env.APEX_VOICE_URL?.trim() || DEFAULT_URL).replace(/\/+$/, ""); }
export function ownVoiceConfigured(): boolean {
  return process.env.APEX_VOICE_OWN !== "false" && Boolean(process.env.HERETIC_API_KEY?.trim());
}
const auth = () => ({ authorization: `Bearer ${process.env.HERETIC_API_KEY!.trim()}` });

export class OwnVoiceError extends Error { constructor(public status: number, public code: string, msg: string) { super(msg); } }

/** Wakes the GPU container (cold start ~1 min) without waiting. */
export function warmOwnVoice(): void {
  if (!ownVoiceConfigured()) return;
  fetch(ownVoiceUrl() + "/health", { signal: AbortSignal.timeout(90_000) }).catch(() => undefined);
}

async function material(): Promise<{ rec: Buffer; refs: Buffer[]; version: string } | null> {
  // Same order as GET /dub/voice/<link>/samples (voicelib.materialList): index 0 = recording, then the rest.
  const list = await materialList();
  const rec = list.length ? await materialAudio(list[0]) : null;
  if (!rec) return null;
  const refs: Buffer[] = [];
  for (const it of list.slice(1)) { const b = await materialAudio(it); if (b) refs.push(b); }
  const h = createHash("sha256").update(rec);
  for (const r of refs) h.update(createHash("sha256").update(r).digest());
  return { rec, refs, version: h.digest("hex").slice(0, 16) };
}

let syncing: Promise<boolean> | null = null;
/** Sends the recording + pieces when Modal holds another version. Never throws. */
export function syncOwnVoice(force = false): Promise<boolean> {
  if (!ownVoiceConfigured()) return Promise.resolve(false);
  if (syncing && !force) return syncing;
  syncing = (async () => {
    try {
      const m = await material();
      if (!m) return false;
      const h = await fetch(ownVoiceUrl() + "/health", { signal: AbortSignal.timeout(150_000) });
      const cur = h.ok ? ((await h.json()) as any)?.version : "";
      if (cur === m.version) return true;
      const r = await fetch(ownVoiceUrl() + "/voice", {
        method: "POST", headers: { ...auth(), "content-type": "application/json" },
        body: JSON.stringify({ recording: m.rec.toString("base64"), refs: m.refs.map(b => b.toString("base64")) }),
        signal: AbortSignal.timeout(300_000),
      });
      log.info("ownvoice.synced", { status: r.status, refs: m.refs.length });
      return r.ok;
    } catch (e: any) { log.warn("ownvoice.sync_failed", { code: e?.name || "error" }); return false; }
    finally { syncing = null; }
  })();
  return syncing;
}

/** The owner's voice from the GPU; `format` mp3 (replies) or wav (dub lines). */
export async function speakOwn(text: string, opts: { format?: "mp3" | "wav"; timeoutMs?: number; ref?: number; style?: "siir" | "kitap" } = {}): Promise<Buffer> {
  if (!ownVoiceConfigured()) throw new OwnVoiceError(503, "own_voice_off", "Kendi ses servisi ayarlı değil");
  const call = () => fetch(ownVoiceUrl() + "/speak", {
    method: "POST", headers: { ...auth(), "content-type": "application/json" },
    body: JSON.stringify({ text: text.slice(0, 1500), format: opts.format || "mp3", ...(Number.isInteger(opts.ref) ? { ref: opts.ref } : {}), ...(opts.style ? { style: opts.style } : {}) }),
    signal: AbortSignal.timeout(opts.timeoutMs ?? 120_000),
  });
  let r = await call().catch(() => null);
  if (r?.status === 409) { if (await syncOwnVoice(true)) r = await call().catch(() => null); }   // container lost the voice
  if (!r) throw new OwnVoiceError(504, "own_voice_timeout", "Kendi ses servisi yetişmedi");
  if (!r.ok) throw new OwnVoiceError(502, "own_voice_failed", `Kendi ses servisi HTTP ${r.status}`);
  return Buffer.from(await r.arrayBuffer());
}
