// Attachment reading: ZIP archives, PDFs and text/code files are turned into text the models
// can read; images stay image attachments. Before this, non-image files reached the model as
// "Ek dosya: x.zip; bu dosya türünün içeriği henüz okunamıyor" (owner report, 2026-11-24).
import { unzipSync } from "fflate";
import type { Attachment } from "./llm.js";

const TEXT_EXT = /\.(txt|md|markdown|csv|tsv|json|jsonc|ya?ml|toml|ini|cfg|conf|env\.example|xml|html?|css|scss|less|js|mjs|cjs|jsx|ts|tsx|vue|svelte|py|rb|php|java|kt|kts|gradle|swift|go|rs|c|h|cpp|hpp|cc|cs|dart|lua|r|sql|sh|bash|zsh|ps1|bat|dockerfile|makefile|properties|pro|gitignore|log|srt|vtt)$/i;
const BINARY_EXT = /\.(png|jpe?g|gif|webp|bmp|ico|svgz|mp3|wav|ogg|mp4|mov|avi|mkv|webm|pdf|zip|jar|apk|aab|so|dll|exe|bin|class|dex|keystore|jks|ttf|otf|woff2?|psd|ai|sketch|fig)$/i;
// Never show secrets that may sit inside an uploaded project.
const SECRET_NAME = /(^|\/)(\.env(\.[^/]*)?|[^/]*\.(keystore|jks|pem|key|p12)|id_rsa[^/]*|credentials[^/]*\.json|google-services\.json|local\.properties)$/i;

export const LIMITS = { perFile: 20_000, total: 120_000, entryBytes: 2_000_000, zipBytes: 52_500_000, inflatedBytes: 40_000_000, entries: 1000 };

export type ExpandedFiles = { attachments: Attachment[]; text: string; files: { path: string; content: string }[] };

function isZip(a: Attachment) { return /zip/i.test(a.mimeType) || /\.zip$/i.test(a.name); }
function isPdf(a: Attachment) { return /pdf/i.test(a.mimeType) || /\.pdf$/i.test(a.name); }
function isText(a: Attachment) {
  return /^text\//i.test(a.mimeType) || /json|xml|javascript|typescript|yaml|x-sh|x-python|kotlin/i.test(a.mimeType) || TEXT_EXT.test(a.name);
}
function looksBinary(bytes: Uint8Array) {
  const n = Math.min(bytes.length, 4000);
  let bad = 0;
  for (let i = 0; i < n; i++) { const b = bytes[i]; if (b === 0) return true; if (b < 9 || (b > 13 && b < 32)) bad++; }
  return bad > n * 0.1;
}
/** Archive paths are untrusted: drop absolute paths and "..", normalise separators. */
export function safePath(p: string): string | null {
  const parts = p.replace(/\\/g, "/").split("/").filter(x => x && x !== ".");
  if (!parts.length || parts.includes("..") || /^[a-z]:$/i.test(parts[0]) || p.startsWith("/")) return null;
  return parts.join("/");
}
const fence = (path: string, body: string) => `\n--- ${path} ---\n${body}\n`;

async function pdfText(bytes: Uint8Array): Promise<string> {
  const { extractText, getDocumentProxy } = await import("unpdf");
  const doc = await getDocumentProxy(bytes);
  const { text } = await extractText(doc, { mergePages: true });
  return String(text || "").trim();
}

/** Turn attachments into model-readable text; images are kept as attachments. */
export async function expandAttachments(input: Attachment[] = []): Promise<ExpandedFiles> {
  const attachments: Attachment[] = [];
  const files: { path: string; content: string }[] = [];
  const parts: string[] = [];
  let budget = LIMITS.total;
  const take = (s: string, max = LIMITS.perFile) => {
    const cut = s.slice(0, Math.min(max, Math.max(budget, 0)));
    budget -= cut.length;
    return cut.length < s.length ? cut + "\n…(kısaltıldı)" : cut;
  };

  for (const a of input) {
    if (a.mimeType.startsWith("image/")) { attachments.push(a); continue; }
    const bytes = a.data ? Buffer.from(a.data, "base64") : Buffer.alloc(0);
    try {
      if (isZip(a)) {
        if (bytes.length > LIMITS.zipBytes) { parts.push(`\n[Ek: ${a.name}] ZIP çok büyük (${Math.round(bytes.length / 1e6)} MB); en fazla 50 MB okunur; projeyi parça ZIP'lere bölüp birlikte gönderin.`); continue; }
        const listed: string[] = []; const skipped: string[] = [];
        let count = 0, inflated = 0;
        const entries = unzipSync(new Uint8Array(bytes), {
          // Decide before inflating: skips huge entries (zip bombs), folders, secrets and binaries.
          filter: f => {
            if (f.name.endsWith("/") || ++count > LIMITS.entries) return false;
            listed.push(`${f.name} (${f.originalSize} B)`);
            if (SECRET_NAME.test(f.name)) { skipped.push(`${f.name} (gizli bilgi olabilir, okunmadı)`); return false; }
            if (BINARY_EXT.test(f.name) || f.originalSize > LIMITS.entryBytes) return false;
            // Cap what is inflated in total so a big archive cannot exhaust the server's memory.
            if (inflated + f.originalSize > LIMITS.inflatedBytes) return false;
            inflated += f.originalSize;
            return true;
          },
        });
        const body: string[] = [];
        for (const [rawPath, data] of Object.entries(entries)) {
          const path = safePath(rawPath);
          if (!path || looksBinary(data)) continue;
          const content = Buffer.from(data).toString("utf8");
          files.push({ path, content });
          if (budget > 0) body.push(fence(path, take(content)));
        }
        parts.push(`\n[Ek: ${a.name} — ZIP, ${listed.length} dosya]\nDosya listesi:\n${listed.slice(0, 200).join("\n")}` +
          (listed.length > 200 ? `\n…ve ${listed.length - 200} dosya daha` : "") +
          (skipped.length ? `\nOkunmayan: ${skipped.join(", ")}` : "") +
          `\n\nMetin dosyalarının içeriği:${body.join("") || " (okunabilir metin dosyası yok)"}`);
      } else if (isPdf(a)) {
        const text = await pdfText(new Uint8Array(bytes));
        files.push({ path: a.name, content: text });
        parts.push(`\n[Ek: ${a.name} — PDF]${text ? fence(a.name, take(text, 60_000)) : " Metin çıkarılamadı (taranmış görüntü olabilir)."}`);
      } else if (isText(a) || (bytes.length && !looksBinary(bytes))) {
        const text = bytes.toString("utf8");
        files.push({ path: a.name, content: text });
        parts.push(`\n[Ek: ${a.name}]${fence(a.name, take(text, 60_000))}`);
      } else {
        parts.push(`\n[Ek: ${a.name} (${a.mimeType}, ${bytes.length} B)] Bu dosya türünün içeriği okunamıyor.`);
      }
    } catch (e: any) {
      parts.push(`\n[Ek: ${a.name}] Dosya açılamadı: ${String(e?.message || e).slice(0, 120)}`);
    }
  }
  return { attachments, text: parts.join("\n").trim(), files };
}
