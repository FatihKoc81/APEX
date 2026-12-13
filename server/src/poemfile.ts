// Ş / Şiir dosyası (owner 2026-12-13): the owner picks a poem book or list he holds (.txt, .pdf, .docx); this turns it into
// separate poems with title, poet and category for the app's list. Plain heuristics, no AI: the text is never rewritten.
import { unzipSync, strFromU8 } from "fflate";

export type ParsedPoem = { title: string; poet: string; category: string; text: string };
export class PoemFileError extends Error { constructor(public status: number, public code: string, msg: string) { super(msg); } }

// Owner 2026-12-13: files up to 200 MB. Render free has 512 MB RAM, so a huge PDF may still fail; text files are light.
export const POEM_FILE_MAX_MB = Number(process.env.POEM_FILE_MAX_MB) || 200;
export const POEM_FILE_MAX_POEMS = Number(process.env.POEM_FILE_MAX_POEMS) || 20_000;

function decodeText(buf: Buffer): string {
  const utf8 = buf.toString("utf8");
  if (!utf8.includes("�")) return utf8.replace(/^﻿/, "");
  // Windows-1254 (Turkish) for old .txt files.
  try { return new TextDecoder("windows-1254").decode(buf); } catch { return utf8; }
}

function docxText(buf: Buffer): string {
  let files: Record<string, Uint8Array>;
  try { files = unzipSync(new Uint8Array(buf), { filter: f => f.name === "word/document.xml" }); }
  catch { throw new PoemFileError(400, "bad_file", "Word dosyası açılamadı"); }
  const xml = files["word/document.xml"];
  if (!xml) throw new PoemFileError(400, "bad_file", "Word dosyasında metin yok");
  return strFromU8(xml)
    .replace(/<w:br[^>]*\/>/g, "\n").replace(/<w:tab[^>]*\/>/g, " ").replace(/<\/w:p>/g, "\n")
    .replace(/<[^>]+>/g, "")
    .replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, "\"").replace(/&apos;/g, "'").replace(/&amp;/g, "&");
}

function htmlToText(html: string): string {
  return html
    .replace(/<(script|style|head)[\s\S]*?<\/\1>/gi, "")
    .replace(/<br\s*\/?>/gi, "\n").replace(/<\/(p|div|h[1-6]|li|tr)>/gi, "\n").replace(/<h[1-6][^>]*>/gi, "\n\n")
    .replace(/<[^>]+>/g, "")
    .replace(/&nbsp;/g, " ").replace(/&lt;/g, "<").replace(/&gt;/g, ">").replace(/&quot;/g, "\"").replace(/&apos;|&#39;/g, "'").replace(/&amp;/g, "&");
}

/** EPUB (owner's design shows TXT, PDF, EPUB): chapters in spine order, each chapter separated like a new page. */
function epubText(buf: Buffer): string {
  let files: Record<string, Uint8Array>;
  try { files = unzipSync(new Uint8Array(buf)); } catch { throw new PoemFileError(400, "bad_file", "EPUB açılamadı"); }
  const read = (n: string) => (files[n] ? strFromU8(files[n]) : "");
  const container = read("META-INF/container.xml");
  const opfPath = /full-path="([^"]+)"/.exec(container)?.[1] ?? Object.keys(files).find(n => n.endsWith(".opf")) ?? "";
  const opf = read(opfPath);
  const dir = opfPath.includes("/") ? opfPath.slice(0, opfPath.lastIndexOf("/") + 1) : "";
  const manifest = new Map<string, string>();
  for (const m of opf.matchAll(/<item\b[^>]*>/g)) {
    const id = /\bid="([^"]+)"/.exec(m[0])?.[1]; const href = /\bhref="([^"]+)"/.exec(m[0])?.[1];
    if (id && href) manifest.set(id, dir + decodeURIComponent(href));
  }
  let order = [...opf.matchAll(/<itemref\b[^>]*idref="([^"]+)"/g)].map(m => manifest.get(m[1])).filter((x): x is string => !!x);
  if (!order.length) order = Object.keys(files).filter(n => /\.x?html?$/i.test(n)).sort();
  const text = order.map(n => htmlToText(read(n))).join("\n\n\n");
  if (!text.trim()) throw new PoemFileError(400, "bad_file", "EPUB'da metin yok");
  return text;
}

async function pdfText(buf: Buffer): Promise<string> {
  try {
    const { extractText, getDocumentProxy } = await import("unpdf");
    const pdf = await getDocumentProxy(new Uint8Array(buf));
    const { text } = await extractText(pdf, { mergePages: false });
    return (Array.isArray(text) ? text : [text]).join("\n\n\n");
  } catch { throw new PoemFileError(400, "bad_file", "PDF okunamadı"); }
}

export async function fileText(buf: Buffer, name: string, mimeType: string): Promise<string> {
  if (/pdf/i.test(mimeType) || /\.pdf$/i.test(name)) return pdfText(buf);
  if (/wordprocessingml|msword/i.test(mimeType) || /\.docx$/i.test(name)) return docxText(buf);
  if (/epub/i.test(mimeType) || /\.epub$/i.test(name)) return epubText(buf);
  return decodeText(buf);
}

const SEPARATOR = /^\s*(\*\s*\*\s*\*|\*{3,}|-{3,}|_{3,}|~{3,}|={3,}|•\s*•\s*•)\s*$/;
const CATEGORY = /^\s*(?:#{1,3}\s+|(?:kategori|bölüm)\s*:\s*)(.+)$/i;
const POET = /^\s*(?:(?:şair|yazar|şâir)\s*:\s*|[—–-]\s+)(.{2,60})$/i;
const PAGE_NO = /^\s*(?:sayfa\s*)?\d{1,4}\s*$/i;

function isCapsTitle(line: string): boolean {
  const t = line.trim();
  return t.length >= 2 && t.length <= 60 && /\p{L}{2}/u.test(t) && t === t.toLocaleUpperCase("tr-TR") && t !== t.toLocaleLowerCase("tr-TR");
}

function isTitle(line: string, next: string | undefined): boolean {
  const t = line.trim();
  if (!t || t.length > 60 || /[,;:]$/.test(t)) return false;
  // A title stands alone: the line after it is blank, or it is written in capitals.
  return next === undefined || next.trim() === "" || (t === t.toLocaleUpperCase("tr-TR") && /\p{L}/u.test(t));
}

/**
 * Splits text into poems. Recognised: "# Kategori" / "Kategori: X" headings, separators (***, ---), 2+ blank lines between
 * poems, an ALL-CAPS title after a blank line, a title line (short, then a blank line or ALL CAPS) and a poet line ("Şair: X" or "— X"). A poet line before the
 * first poem applies to every poem until another one appears.
 */
export function splitPoems(text: string, defaultCategory = "Dosyadan"): ParsedPoem[] {
  const lines = text.replace(/\r\n?/g, "\n").split("\n").map(l => l.replace(/\s+$/, "")).filter(l => !PAGE_NO.test(l));
  // Group into blocks: separators or 3+ blank lines end a block; category headings end one too.
  const blocks: { category: string; lines: string[] }[] = [];
  let category = defaultCategory, cur: string[] = [], blank = 0;
  const flush = () => { while (cur.length && !cur[cur.length - 1].trim()) cur.pop(); if (cur.some(l => l.trim())) blocks.push({ category, lines: cur }); cur = []; };
  for (const line of lines) {
    const cat = CATEGORY.exec(line);
    if (cat) { flush(); category = cat[1].trim().slice(0, 40) || defaultCategory; blank = 0; continue; }
    if (SEPARATOR.test(line)) { flush(); blank = 0; continue; }
    if (!line.trim()) { blank++; if (blank >= 2) { flush(); blank = 0; } else if (cur.length) cur.push(""); continue; }
    // An ALL-CAPS short line after a blank line starts a new poem (book layout: TITLE, blank, stanzas).
    if (cur.length && !cur[cur.length - 1].trim() && isCapsTitle(line)) flush();
    blank = 0; cur.push(line);
  }
  flush();

  const out: ParsedPoem[] = [];
  let poet = "";
  for (const b of blocks) {
    const ls = b.lines.slice();
    while (ls.length && !ls[0].trim()) ls.shift();
    // A block that is only a poet line sets the poet for what follows.
    const nonEmpty = ls.filter(l => l.trim());
    if (nonEmpty.length === 1 && POET.test(nonEmpty[0])) { poet = POET.exec(nonEmpty[0])![1].trim(); continue; }
    let title = "";
    if (ls.length > 1 && isTitle(ls[0], ls[1])) { title = ls.shift()!.trim(); while (ls.length && !ls[0].trim()) ls.shift(); }
    let blockPoet = "";
    for (let i = ls.length - 1; i >= 0; i--) {
      const m = POET.exec(ls[i]);
      if (m && (i === ls.length - 1 || i === 0)) { blockPoet = m[1].trim(); ls.splice(i, 1); break; }
    }
    const body = ls.join("\n").replace(/\n{3,}/g, "\n\n").trim();
    if (body.split("\n").filter(l => l.trim()).length < 2) continue;   // too short to be a poem
    if (!title) title = body.split("\n")[0].trim().slice(0, 50);
    out.push({ title, poet: blockPoet || poet || "Bilinmiyor", category: b.category, text: body });
    if (out.length >= POEM_FILE_MAX_POEMS) break;
  }
  return out;
}

export const BOOK_CATEGORY = "Sesli Kitap";

/** Prose (a book or a book summary) rather than verse: most text sits in long lines or long paragraphs. */
export function isProse(text: string): boolean {
  const lines = text.split(/\r?\n/).map(l => l.trim()).filter(l => l.length > 0 && !PAGE_NO.test(l));
  if (lines.length < 3) return false;
  const chars = lines.reduce((n, l) => n + l.length, 0);
  const long = lines.filter(l => l.length >= 70).reduce((n, l) => n + l.length, 0);
  const sentences = (text.match(/[.!?…](\s|$)/g) || []).length;
  return long / chars >= 0.45 || (chars / lines.length >= 60 && sentences >= lines.length * 0.5);
}

const CHAPTER = /^\s*((\d{1,3}|[IVXLC]{1,6})[.)]\s+\S.{0,60}|(bölüm|kısım|chapter|part)\s*[\d\wİIVX]*[:.\-–]?\s*.{0,60}|(giriş|önsöz|sonsöz|sonuç|özet)\s*[:.]?\s*.{0,40})$/i;

/** Re-flows PDF lines into paragraphs: a line break inside a sentence is a soft wrap, a blank line or a finished
 *  sentence followed by a capital starts a new paragraph. */
export function reflow(text: string): string[] {
  const out: string[] = [];
  let cur = "";
  for (const raw of text.replace(/\r\n?/g, "\n").split("\n")) {
    const l = raw.trim();
    // A blank line ends a paragraph only after a finished sentence (PDF page breaks fall mid-sentence).
    if (!l || PAGE_NO.test(l)) { if (!l && cur && /[.!?…:"”»)]$/.test(cur)) { out.push(cur); cur = ""; } continue; }
    if (cur && /-$/.test(cur) && /^\p{Ll}/u.test(l)) { cur = cur.slice(0, -1) + l; continue; }   // hyphenated word
    if (l.length <= 70 && (CHAPTER.test(l) || (isCapsTitle(l) && l.split(" ").length <= 8))) {   // a heading stands alone
      if (cur) out.push(cur);
      out.push(l); cur = ""; continue;
    }
    cur = cur ? cur + " " + l : l;
  }
  if (cur) out.push(cur);
  return out.map(p => p.replace(/\s+/g, " ").trim()).filter(Boolean);
}

/** Splits a book into chapters (headings "Bölüm 3", "1. …", "GİRİŞ" or ALL-CAPS lines); without headings into
 *  ~6000-character parts at paragraph ends. Text is never rewritten. */
export function splitBook(text: string, title: string): ParsedPoem[] {
  const paras = reflow(text);
  const chapters: { title: string; paras: string[] }[] = [];
  let cur: { title: string; paras: string[] } | null = null;
  for (const p of paras) {
    const heading = p.length <= 70 && (CHAPTER.test(p) || (isCapsTitle(p) && p.split(" ").length <= 8));
    if (heading) { cur = { title: p.replace(/[.:]$/, ""), paras: [] }; chapters.push(cur); continue; }
    if (!cur) { cur = { title: "", paras: [] }; chapters.push(cur); }
    cur.paras.push(p);
  }
  const usable = chapters.filter(c => c.paras.join(" ").length >= 200);
  const MAX = Number(process.env.BOOK_PART_CHARS) || 6000;
  const parts: { title: string; text: string }[] = [];
  const src = usable.length >= 2 ? usable : [{ title: "", paras }];
  for (const c of src) {
    let buf: string[] = [], n = 0, k = 1;
    const flush = () => { if (buf.length) parts.push({ title: c.title + (n > 0 && k > 1 ? ` (${k})` : ""), text: buf.join("\n\n") }); buf = []; };
    for (const p of c.paras) {
      if (buf.length && buf.join("").length + p.length > MAX) { flush(); k++; n++; }
      buf.push(p);
    }
    flush();
  }
  return parts.map((p, i) => ({
    title: `${title} — ${p.title || `Bölüm ${i + 1}`}`.slice(0, 90),
    poet: title, category: BOOK_CATEGORY, text: p.text,
  }));
}

export async function parsePoemFile(buf: Buffer, name: string, mimeType: string): Promise<ParsedPoem[]> {
  if (!buf.length) throw new PoemFileError(400, "empty", "Dosya boş");
  const text = await fileText(buf, name, mimeType);
  const base = name.replace(/\.[^.]+$/, "").trim().slice(0, 40) || "Dosyadan";
  // Owner 2026-12-13: "Kitapsa kitap gibi okusun" — prose files become audiobook chapters, not poems.
  if (isProse(text)) {
    const book = splitBook(text, base.replace(/[_-]+/g, " ").trim());
    if (book.length) return book;
  }
  const poems = splitPoems(text, base);
  if (!poems.length) throw new PoemFileError(422, "no_poems", "Dosyada şiir bulunamadı");
  return poems;
}
