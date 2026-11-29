// Ortak film kütüphanesi (sahip 2026-11-29): bir kez hazırlanan filmin Türkçe senaryosu ve satır sesleri kalıcı depoda
// durur; başka biri aynı filmi istediğinde altyazı/çeviri/ses yeniden yapılmaz, OpenAI'a ikinci kez ödenmez.
// lib/index.json → [{id,title,year,lines,speakers,created}], lib/films/<id>.json → senaryo, tts/<sha256>.ogg → satır sesi.
import { blobStore } from "./blobstore.js";
import { log, sanitizeError } from "./logger.js";
import type { FilmScript } from "./filmscript.js";

export type LibEntry = { id: string; title: string; year?: number; lines: number; speakers: number; created: number };

/** "Başlangıç (Inception)" + 2010 → "baslangic-inception-2010". */
export function filmSlug(title: string, year?: number): string {
  const tr: Record<string, string> = { ç: "c", ğ: "g", ı: "i", İ: "i", ö: "o", ş: "s", ü: "u", â: "a", î: "i", û: "u" };
  const s = title.toLocaleLowerCase("tr").replace(/[çğıİöşüâîû]/g, c => tr[c] ?? c).normalize("NFKD").replace(/[̀-ͯ]/g, "")
    .replace(/[^a-z0-9]+/g, "-").replace(/^-+|-+$/g, "").slice(0, 60) || "film";
  return year ? `${s}-${year}` : s;
}

let indexCache: { at: number; list: LibEntry[] } | undefined;
let writing: Promise<unknown> = Promise.resolve();

export async function listLibrary(): Promise<LibEntry[]> {
  if (indexCache && Date.now() - indexCache.at < 60_000) return indexCache.list;
  const raw = await blobStore().get("lib/index.json");
  const list: LibEntry[] = raw ? JSON.parse(raw.toString("utf8")) : [];
  indexCache = { at: Date.now(), list };
  return list;
}

export async function getLibraryScript(id: string): Promise<FilmScript | null> {
  if (!/^[a-z0-9-]{1,80}$/.test(id)) return null;
  const raw = await blobStore().get(`lib/films/${id}.json`);
  return raw ? JSON.parse(raw.toString("utf8")) : null;
}

/** Aynı ad (ve yıl verildiyse aynı yıl) kütüphanede var mı. */
export async function findInLibrary(title: string, year?: number): Promise<{ id: string; script: FilmScript } | null> {
  const base = filmSlug(title);
  const list = await listLibrary();
  const hit = list.find(e => e.id === filmSlug(title, year)) ?? list.find(e => filmSlug(e.title) === base && (!year || !e.year || e.year === year));
  if (!hit) return null;
  const script = await getLibraryScript(hit.id);
  return script ? { id: hit.id, script } : null;
}

/** Hazırlanan senaryoyu kütüphaneye koyar; aynı film zaten varsa ilkine dokunmaz (sesler ona göre üretilmiş). */
export async function saveToLibrary(script: FilmScript): Promise<string | null> {
  if (script.lines.length < 60) return null;
  const id = filmSlug(script.title, script.year);
  const job = writing.then(async () => {
    indexCache = undefined;
    const list = await listLibrary();
    if (list.some(e => e.id === id)) return;
    await blobStore().put(`lib/films/${id}.json`, Buffer.from(JSON.stringify(script)), "application/json");
    const next = [{ id, title: script.title, year: script.year, lines: script.lines.length, speakers: script.speakers.length, created: Date.now() }, ...list];
    await blobStore().put("lib/index.json", Buffer.from(JSON.stringify(next)), "application/json");
    indexCache = { at: Date.now(), list: next };
    log.info("filmlib.saved", { id, lines: script.lines.length });
  });
  writing = job.catch(() => {});
  try { await job; return id; } catch (e: any) { log.warn("filmlib.save_failed", { error: sanitizeError(e?.message) }); return null; }
}

export function _resetLibraryCache() { indexCache = undefined; }
