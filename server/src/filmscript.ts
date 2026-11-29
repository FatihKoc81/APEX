// Prepared film dubbing (owner request 2026-11-27): the Canlı Dublaj app sends a film link or name. The server finds
// the film's subtitles (Turkish if they exist, else English/any), turns them into a Turkish dub script — one spoken
// line per cue with the character who says it and their gender — and the app speaks it on the TV in sync with the
// film app (position from its MediaSession) while the film plays at a third of its volume.
// Jobs live in memory (Render's disk is ephemeral); the app downloads the finished script and keeps it.
import { randomBytes } from "node:crypto";
import { chat, type ProviderId } from "./llm.js";
import { log, sanitizeError } from "./logger.js";
import { registerActivity } from "./keepalive.js";
import { findInLibrary, saveToLibrary } from "./filmlib.js";

export type Cue = { s: number; e: number; t: string };
export type ScriptLine = Cue & { sp: string; g: "m" | "f" | "?"; d?: string };
export type FilmScript = { title: string; year?: number; sourceLanguage: string; lines: ScriptLine[]; speakers: { name: string; g: string; lines: number }[] };

export type PrepareInput = { link?: string; title?: string; year?: number; subtitle?: string; subtitleName?: string };
type Job = { id: string; state: "running" | "done" | "failed"; step: string; progress: number; title?: string; error?: string; script?: FilmScript; libraryId?: string; fromLibrary?: boolean; created: number; device: string };

export class FilmError extends Error { constructor(public status: number, public code: string, message: string) { super(message); } }

const jobs = new Map<string, Job>();
registerActivity(() => [...jobs.values()].some(j => j.state === "running"));
const JOB_TTL_MS = 6 * 3600_000;
function sweep() { const now = Date.now(); for (const [id, j] of jobs) if (now - j.created > JOB_TTL_MS) jobs.delete(id); }

// ---- subtitles --------------------------------------------------------------------------------------------

function toMs(h: string, m: string, s: string, ms: string) { return ((+h * 60 + +m) * 60 + +s) * 1000 + +ms.padEnd(3, "0").slice(0, 3); }

/** SRT or WebVTT → cues. Tags, positioning codes and sound descriptions ([music], (laughs)) are removed. */
export function parseSubtitles(text: string): Cue[] {
  const out: Cue[] = [];
  const blocks = text.replace(/^﻿/, "").replace(/\r/g, "").split(/\n{2,}/);
  const time = /(\d{1,2}):(\d{2}):(\d{2})[.,](\d{1,3})\s*-->\s*(\d{1,2}):(\d{2}):(\d{2})[.,](\d{1,3})/;
  for (const b of blocks) {
    const lines = b.split("\n");
    const i = lines.findIndex(l => time.test(l));
    if (i < 0) continue;
    const m = lines[i].match(time)!;
    const t = cleanCue(lines.slice(i + 1).join("\n"));
    if (!t) continue;
    out.push({ s: toMs(m[1], m[2], m[3], m[4]), e: toMs(m[5], m[6], m[7], m[8]), t });
  }
  out.sort((a, b) => a.s - b.s);
  return splitDialogue(out);
}

function cleanCue(t: string): string {
  return t.replace(/<[^>]+>/g, "").replace(/\{\\[^}]*\}/g, "")
    .replace(/\[[^\]]*\]|\([^)]*\)|♪[^♪]*♪?|#/g, "")
    .split("\n").map(l => l.replace(/^[A-ZÇĞİÖŞÜ][A-ZÇĞİÖŞÜ .'-]{1,24}:\s*/, "").trim()).filter(Boolean).join("\n").trim();
}

/** "- Hi.\n- Hello." is two speakers in one cue: split it, sharing the time by length. */
function splitDialogue(cues: Cue[]): Cue[] {
  const out: Cue[] = [];
  for (const c of cues) {
    const parts = c.t.split("\n");
    if (parts.length > 1 && parts.filter(p => /^[-–]/.test(p)).length >= 2) {
      const texts = parts.map(p => p.replace(/^[-–]\s*/, "")).filter(Boolean);
      const total = texts.reduce((n, p) => n + p.length, 0) || 1;
      let s = c.s;
      texts.forEach((p, k) => {
        const e = k === texts.length - 1 ? c.e : Math.round(s + (c.e - c.s) * p.length / total);
        out.push({ s, e, t: p }); s = e;
      });
    } else out.push({ s: c.s, e: c.e, t: c.t.replace(/^[-–]\s*/, "").replace(/\n/g, " ") });
  }
  return out;
}

// ---- finding the film -------------------------------------------------------------------------------------

/** Title (and IMDb id) from a Netflix / HBO / Disney / YouTube / IMDb link, or the typed name. */
export async function resolveTitle(input: PrepareInput): Promise<{ title: string; year?: number; imdbId?: string }> {
  const typed = input.title?.trim();
  const link = input.link?.trim() ?? "";
  const imdbId = link.match(/\b(tt\d{6,9})\b/)?.[1];
  if (typed) return { title: typed, year: input.year, imdbId };
  if (!/^https?:\/\//.test(link)) {
    if (link) return { title: link, year: input.year };
    throw new FilmError(400, "no_title", "Film linki veya adı gerekli.");
  }
  try {
    if (/youtu\.?be/.test(link)) {
      const r = await fetch(`https://www.youtube.com/oembed?format=json&url=${encodeURIComponent(link)}`, { signal: AbortSignal.timeout(10_000) });
      if (r.ok) return { title: String(((await r.json()) as any).title ?? ""), imdbId };
    }
    const r = await fetch(link, { headers: { "user-agent": "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131 Safari/537.36", "accept-language": "en-US,en;q=0.8" }, redirect: "follow", signal: AbortSignal.timeout(12_000) });
    const html = (await r.text()).slice(0, 400_000);
    const og = html.match(/<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)/i)?.[1] ?? html.match(/<title>([^<]+)<\/title>/i)?.[1] ?? "";
    const title = decodeEntities(og).replace(/\s*[|–-]\s*(Netflix|HBO Max|Max|Disney\+|Prime Video|IMDb|YouTube).*$/i, "")
      .replace(/^(Watch|İzle)\s+/i, "").replace(/\s*\|.*$/, "").trim();
    const year = Number(html.match(/"(?:releaseYear|datePublished)"\s*:\s*"?(\d{4})/)?.[1]) || input.year;
    if (title) return { title, year, imdbId };
  } catch (e: any) {
    log.warn("film.resolve_failed", { error: sanitizeError(e?.message) });
  }
  if (imdbId) return { title: imdbId, imdbId };
  throw new FilmError(422, "title_not_found", "Linkten film adı bulunamadı. Film adını yazın.");
}

function decodeEntities(s: string) {
  return s.replace(/&amp;/g, "&").replace(/&quot;/g, '"').replace(/&#39;|&#x27;/g, "'").replace(/&lt;/g, "<").replace(/&gt;/g, ">")
    .replace(/&#(\d+);/g, (_, n) => String.fromCodePoint(+n));
}

/** OpenSubtitles (needs OPENSUBTITLES_API_KEY; optional OPENSUBTITLES_USERNAME/PASSWORD for more downloads). */
export async function findSubtitles(film: { title: string; year?: number; imdbId?: string }): Promise<{ text: string; language: string; name: string }> {
  const key = process.env.OPENSUBTITLES_API_KEY;
  if (!key) throw new FilmError(503, "no_subtitle_source", "Sunucuda altyazı arama anahtarı (OpenSubtitles) yok. Altyazı dosyasını (.srt) uygulamadan seçin.");
  const base = (process.env.OPENSUBTITLES_BASE_URL || "https://api.opensubtitles.com/api/v1").replace(/\/+$/, "");
  const headers: Record<string, string> = { "Api-Key": key, "User-Agent": "APEX v0.2", accept: "application/json", "content-type": "application/json" };
  const user = process.env.OPENSUBTITLES_USERNAME, pass = process.env.OPENSUBTITLES_PASSWORD;
  if (user && pass) {
    const r = await fetch(`${base}/login`, { method: "POST", headers, body: JSON.stringify({ username: user, password: pass }), signal: AbortSignal.timeout(15_000) });
    const tok = r.ok ? String(((await r.json()) as any).token ?? "") : "";
    if (tok) headers.authorization = `Bearer ${tok}`;
  }
  const q = new URLSearchParams({ languages: "tr,en", order_by: "download_count" });
  if (film.imdbId) q.set("imdb_id", film.imdbId.replace(/^tt/, "")); else q.set("query", film.title);
  if (film.year && !film.imdbId) q.set("year", String(film.year));
  const sr = await fetch(`${base}/subtitles?${q}`, { headers, signal: AbortSignal.timeout(15_000) });
  if (!sr.ok) throw new FilmError(502, "subtitle_search_failed", `Altyazı aranamadı (HTTP ${sr.status}).`);
  const items: any[] = ((await sr.json()) as any)?.data ?? [];
  const usable = items.filter(i => i?.attributes?.files?.[0]?.file_id && !i.attributes.foreign_parts_only && !i.attributes.machine_translated);
  // Turkish first (no translation needed), then the most downloaded English one.
  const pick = (lang: string) => usable.filter(i => i.attributes.language === lang).sort((a, b) => (b.attributes.download_count ?? 0) - (a.attributes.download_count ?? 0))[0];
  const best = pick("tr") ?? pick("en") ?? usable[0];
  if (!best) throw new FilmError(404, "subtitle_not_found", `"${film.title}" için altyazı bulunamadı. Adını farklı yazın veya .srt dosyası seçin.`);
  const dr = await fetch(`${base}/download`, { method: "POST", headers, body: JSON.stringify({ file_id: best.attributes.files[0].file_id, sub_format: "srt" }), signal: AbortSignal.timeout(15_000) });
  const d: any = await dr.json().catch(() => ({}));
  if (!dr.ok || !d?.link) throw new FilmError(dr.status === 406 ? 429 : 502, "subtitle_download_failed", dr.status === 406 ? "Günlük altyazı indirme sınırı doldu. Yarın tekrar deneyin veya .srt seçin." : "Altyazı indirilemedi.");
  const fr = await fetch(d.link, { signal: AbortSignal.timeout(20_000) });
  const text = Buffer.from(await fr.arrayBuffer()).toString("utf8");
  return { text, language: best.attributes.language, name: String(best.attributes.release ?? best.attributes.feature_details?.title ?? film.title) };
}

// ---- Turkish script with speakers -------------------------------------------------------------------------

export const SCRIPT_SYSTEM_PROMPT =
  "Sen bir film dublaj yönetmenisin. Sana bir filmin numaralı altyazı satırları gelecek. Her satır için: " +
  "(1) satırı söyleyen karakteri bul (bilinen filmlerde oyuncu/karakter adını kullan, emin değilsen sahnedeki konuşma sırasına göre tutarlı bir ad ver, ör. 'Adam 1'), " +
  "(2) karakterin cinsiyetini yaz: m (erkek), f (kadın) veya ? , " +
  "(3) satırın doğal, konuşma dilinde, sesli okunacak Türkçesini yaz; satır zaten Türkçeyse aynen bırak. Türkçe metin orijinal kadar kısa olmalı. " +
  "(4) satırın sahnedeki duygusunu 1-3 kelimeyle yaz (ör. sakin, öfkeli, korkmuş, fısıltı, alaycı, heyecanlı, üzgün, bağırarak); seslendirmede kullanılacak. " +
  "YALNIZCA şu biçimde JSON dizi döndür, her giriş için bir öğe, aynı sırada: " +
  '[{"i":1,"sp":"Karakter","g":"m","t":"Türkçe metin","d":"sakin"}]';

/** Builds the dub script batch by batch. */
export async function buildScript(film: { title: string; year?: number }, cues: Cue[], sourceLanguage: string, opts: { provider?: ProviderId; batch?: number; concurrency?: number; onProgress?: (done: number) => void; requestId?: string } = {}): Promise<FilmScript> {
  const size = opts.batch ?? Number(process.env.FILMSCRIPT_BATCH || 60);
  // A whole film is ~25 batches; one at a time took ~20 min (2026-11-27, Inception) and a deploy killed it. The first
  // batch runs alone so the others get its character names, then up to 4 run at once.
  const parallel = Math.max(1, opts.concurrency ?? Number(process.env.FILMSCRIPT_CONCURRENCY || 4));
  const parts: Cue[][] = [];
  for (let k = 0; k < cues.length; k += size) parts.push(cues.slice(k, k + size));
  const results: ScriptLine[][] = new Array(parts.length);
  let cast: string[] = [];
  let done = 0;
  const run = async (n: number) => {
    const part = parts[n];
    const listing = part.map((c, j) => `${j + 1}. ${c.t}`).join("\n");
    const content = `Film: ${film.title}${film.year ? ` (${film.year})` : ""}\nAltyazı dili: ${sourceLanguage}\n` +
      (cast.length ? `Filmde konuşan karakterler (aynı adları kullan): ${cast.join(", ")}\n` : "") + `\n${listing}`;
    let parsed: any[] = [];
    for (let attempt = 0; attempt < 2 && !parsed.length; attempt++) {
      try {
        const r = await chat({ messages: [{ role: "user", content }], system: SCRIPT_SYSTEM_PROMPT, provider: opts.provider, maxTokens: 6000, timeoutMs: 90_000, budgetMs: 180_000, requestId: opts.requestId });
        parsed = parseJsonArray(r.reply);
      } catch (e: any) { log.warn("film.batch_failed", { attempt, error: sanitizeError(e?.message) }); }
    }
    const out: ScriptLine[] = [];
    part.forEach((c, j) => {
      const p = parsed.find(x => Number(x?.i) === j + 1) ?? parsed[j];
      const g = String(p?.g ?? "?").toLowerCase();
      const t = String(p?.t ?? "").trim() || (sourceLanguage === "tr" ? c.t : "");
      const d = String(p?.d ?? "").replace(/[^\p{L}\s,-]/gu, "").trim().slice(0, 30);
      if (t) out.push({ ...c, t, sp: String(p?.sp ?? "?").slice(0, 40) || "?", g: g === "m" || g === "f" ? g : "?", ...(d ? { d } : {}) });
    });
    results[n] = out;
    done += part.length;
    opts.onProgress?.(Math.min(cues.length, done));
  };
  if (parts.length) {
    await run(0);
    cast = [...new Set(results[0].map(l => l.sp).filter(s => s !== "?"))].slice(0, 16);
    let next = 1;
    await Promise.all(Array.from({ length: Math.min(parallel, parts.length - 1) }, async () => {
      while (next < parts.length) await run(next++);
    }));
  }
  const lines = results.flat();
  const counts = new Map<string, { g: string; lines: number }>();
  for (const l of lines) { const c = counts.get(l.sp) ?? { g: l.g, lines: 0 }; c.lines++; if (c.g === "?") c.g = l.g; counts.set(l.sp, c); }
  const speakers = [...counts].map(([name, c]) => ({ name, g: c.g, lines: c.lines })).sort((a, b) => b.lines - a.lines);
  return { title: film.title, year: film.year, sourceLanguage, lines, speakers };
}

export function parseJsonArray(reply: string): any[] {
  const s = reply.replace(/<think>[\s\S]*?<\/think>/gi, "").replace(/```(?:json)?/g, "");
  const a = s.indexOf("["), b = s.lastIndexOf("]");
  if (a < 0) return [];
  try { const v = JSON.parse(s.slice(a, b + 1)); return Array.isArray(v) ? v : []; } catch { /* salvage complete objects */ }
  const out: any[] = [];
  for (const m of s.slice(a).matchAll(/\{[^{}]*\}/g)) { try { out.push(JSON.parse(m[0])); } catch { /* skip */ } }
  return out;
}

// ---- jobs ---------------------------------------------------------------------------------------------------

export function startPrepare(input: PrepareInput, device: string, provider?: ProviderId, requestId?: string): Job {
  sweep();
  const running = [...jobs.values()].filter(j => j.device === device && j.state === "running").length;
  if (running >= 2) throw new FilmError(429, "too_many_jobs", "Zaten hazırlanan iki film var. Bitmesini bekleyin.");
  const job: Job = { id: randomBytes(6).toString("hex"), state: "running", step: "Film aranıyor…", progress: 0, created: Date.now(), device };
  jobs.set(job.id, job);
  void (async () => {
    try {
      let film: { title: string; year?: number; imdbId?: string };
      let sub: { text: string; language: string };
      if (input.subtitle) {
        film = { title: input.title?.trim() || input.subtitleName?.replace(/\.(srt|vtt)$/i, "").replace(/[._]/g, " ") || input.link || "Film", year: input.year };
        sub = { text: input.subtitle, language: guessLanguage(input.subtitle) };
      } else {
        film = await resolveTitle(input);
        job.title = film.title;
        const lib = await findInLibrary(film.title, film.year).catch(() => null);
        if (lib) {
          job.script = lib.script; job.libraryId = lib.id; job.fromLibrary = true; job.title = lib.script.title;
          job.state = "done"; job.step = "Hazır (kütüphaneden)"; job.progress = 1;
          log.info("film.from_library", { requestId, id: lib.id });
          return;
        }
        job.step = "Altyazı aranıyor…";
        sub = await findSubtitles(film);
      }
      job.title = film.title;
      const cues = parseSubtitles(sub.text);
      if (cues.length < 5) throw new FilmError(422, "subtitle_empty", "Altyazı dosyası okunamadı veya boş.");
      job.step = sub.language === "tr" ? "Konuşmacılar belirleniyor…" : "Türkçeye çevriliyor ve konuşmacılar belirleniyor…";
      const script = await buildScript(film, cues, sub.language, { provider, requestId, onProgress: d => { job.progress = d / cues.length; } });
      if (script.lines.length < cues.length * 0.5) throw new FilmError(502, "script_failed", "Çeviri yarıda kaldı (ücretsiz model sınırı). Biraz sonra tekrar deneyin.");
      job.libraryId = (await saveToLibrary(script)) ?? undefined;
      job.script = script; job.state = "done"; job.step = "Hazır"; job.progress = 1;
      log.info("film.prepared", { requestId, lines: script.lines.length, speakers: script.speakers.length, lang: sub.language });
    } catch (e: any) {
      job.state = "failed";
      job.error = e instanceof FilmError ? e.message : "Hazırlanamadı. Biraz sonra tekrar deneyin.";
      job.step = "Başarısız";
      log.warn("film.prepare_failed", { requestId, code: e?.code, error: sanitizeError(e?.message) });
    }
  })();
  return job;
}

export function getJob(id: string, device: string): Job | undefined {
  const j = jobs.get(id);
  return j && j.device === device ? j : undefined;
}

/** Turkish letters and common words → "tr", else "en" (only used for uploaded files). */
export function guessLanguage(text: string): string {
  const sample = text.slice(0, 20_000).toLocaleLowerCase("tr");
  const tr = (sample.match(/[ğışçöü]|\b(ve|bir|bu|ne|için|değil|evet|hayır)\b/g) ?? []).length;
  return tr > sample.length / 400 ? "tr" : "en";
}

export function _resetJobs() { jobs.clear(); }
