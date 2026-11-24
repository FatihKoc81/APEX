// Files APEX hands to the user (owner request, 2026-11-24: "PDF ya da ZIP ya da farklı dosya
// türleri olarak istediğim şeyi bana verebilsin, indirme butonu olsun").
//
// The model writes each file as a fenced block whose info string is `dosya:<name>`:
//   ```dosya:rapor.pdf          → a PDF (the app renders the text into pages)
//   ```dosya:liste.csv          → any text file
//   ```dosya:proje.zip/src/A.kt → entries of one ZIP archive (grouped by the .zip name)
// The server cuts those blocks out of the reply, packs ZIPs and returns them as `files`.
import { zipSync, strToU8 } from "fflate";

export type OutputFile = { name: string; mimeType: string; data?: string; text?: string; size: number };

export const FILE_PROMPT =
  " Kullanıcı bir dosya isterse (PDF, ZIP, TXT, MD, CSV, JSON, HTML, kod dosyası vb.) dosyanın tam içeriğini " +
  "ayrı bir kod bloğunda ver; bloğun ilk satırı ```dosya:ad.uzantı biçiminde olsun (örnek: ```dosya:rapor.pdf). " +
  "PDF için içeriği düz metin ya da basit başlıklarla yaz; uygulama onu PDF'e çevirir. Birden fazla dosyayı ZIP olarak " +
  "vermek için her dosyayı ```dosya:arsiv.zip/klasor/dosya.uzanti biçiminde ayrı bloklara yaz. Dosyanın dışında kısa bir " +
  "açıklama yeterli; dosya içeriğini blok dışında tekrar etme. Kullanıcı dosya istemediyse bu biçimi kullanma.";

const MIME: Record<string, string> = {
  pdf: "application/pdf", zip: "application/zip", txt: "text/plain", md: "text/markdown", csv: "text/csv",
  tsv: "text/tab-separated-values", json: "application/json", html: "text/html", htm: "text/html", css: "text/css",
  js: "text/javascript", ts: "text/plain", xml: "application/xml", yml: "text/yaml", yaml: "text/yaml",
  svg: "image/svg+xml", sql: "text/plain", py: "text/x-python", kt: "text/plain", java: "text/plain", sh: "text/x-shellscript",
};
const LIMITS = { files: 10, entries: 200, bytes: 3_000_000 };
const BLOCK = /```(?:dosya|file):[ \t]*([^\n`]+?)[ \t]*\n([\s\S]*?)```/g;

/** Safe file name / archive path: no "..", no absolute paths, only ordinary characters. */
export function cleanName(raw: string): string | null {
  const parts = raw.replace(/\\/g, "/").split("/").map(p => p.trim().replace(/[<>:"|?*\u0000-\u001f]/g, "_")).filter(p => p && p !== ".");
  if (!parts.length || parts.includes("..")) return null;
  return parts.join("/").slice(0, 160);
}
const ext = (name: string) => (name.match(/\.([a-z0-9]+)$/i)?.[1] || "txt").toLowerCase();

export function extractFiles(reply: string): { text: string; files: OutputFile[] } {
  const files: OutputFile[] = [];
  const zips = new Map<string, Record<string, Uint8Array>>();
  let total = 0;
  const text = reply.replace(BLOCK, (whole, rawName: string, body: string) => {
    const name = cleanName(rawName);
    if (!name || total + body.length > LIMITS.bytes) return whole;
    const zipAt = name.toLowerCase().indexOf(".zip/");
    if (zipAt > 0) {
      const zipName = name.slice(0, zipAt + 4).split("/").pop()!;
      const entry = name.slice(zipAt + 5);
      if (!zips.has(zipName)) { if (files.length + zips.size >= LIMITS.files) return whole; zips.set(zipName, {}); }
      const z = zips.get(zipName)!;
      if (Object.keys(z).length >= LIMITS.entries) return whole;
      z[entry] = strToU8(body);
      total += body.length;
      return Object.keys(z).length === 1 ? `📎 ${zipName}` : "";
    }
    if (files.length + zips.size >= LIMITS.files) return whole;
    const base = name.split("/").pop()!;
    const e = ext(base);
    total += body.length;
    if (e === "pdf") files.push({ name: base, mimeType: MIME.pdf, text: body, size: body.length });
    else files.push({ name: base, mimeType: MIME[e] || "text/plain", data: Buffer.from(body, "utf8").toString("base64"), size: Buffer.byteLength(body) });
    return `📎 ${base}`;
  });
  for (const [name, entries] of zips) {
    const bytes = zipSync(entries, { level: 6 });
    files.push({ name, mimeType: MIME.zip, data: Buffer.from(bytes).toString("base64"), size: bytes.length });
  }
  return { text: text.replace(/\n{3,}/g, "\n\n").trim(), files };
}
