// Kalıcı dosya deposu (sahip 2026-11-29: "bir filmin sesi bir defa satın alınsın, herkes kullansın").
// Cloudflare R2 (S3 uyumlu; 10 GB ve indirme ücretsiz): R2_ACCOUNT_ID, R2_ACCESS_KEY_ID, R2_SECRET_ACCESS_KEY, R2_BUCKET.
// Ayarlı değilse yerel disk (FILMLIB_DIR, varsayılan ./data/filmlib) — Render'da her deploy'da silinir, yalnız geliştirme için.
import { AwsClient } from "aws4fetch";
import { mkdir, readFile, writeFile } from "node:fs/promises";
import { dirname, join } from "node:path";

export interface BlobStore {
  readonly kind: "r2" | "disk";
  get(key: string): Promise<Buffer | null>;
  put(key: string, body: Buffer, contentType: string): Promise<void>;
}

class R2Store implements BlobStore {
  readonly kind = "r2" as const;
  private aws: AwsClient;
  private base: string;
  constructor(account: string, keyId: string, secret: string, bucket: string) {
    this.aws = new AwsClient({ accessKeyId: keyId, secretAccessKey: secret, service: "s3", region: "auto" });
    this.base = (process.env.R2_ENDPOINT || `https://${account}.r2.cloudflarestorage.com`).replace(/\/$/, "") + "/" + bucket + "/";
  }
  private url(key: string) { return this.base + key.split("/").map(encodeURIComponent).join("/"); }
  async get(key: string) {
    const r = await this.aws.fetch(this.url(key), { method: "GET", signal: AbortSignal.timeout(20_000) });
    if (r.status === 404) return null;
    if (!r.ok) throw new Error(`R2 GET ${r.status}`);
    return Buffer.from(await r.arrayBuffer());
  }
  async put(key: string, body: Buffer, contentType: string) {
    const r = await this.aws.fetch(this.url(key), { method: "PUT", body: new Uint8Array(body), headers: { "content-type": contentType }, signal: AbortSignal.timeout(30_000) });
    if (!r.ok) throw new Error(`R2 PUT ${r.status}`);
  }
}

class DiskStore implements BlobStore {
  readonly kind = "disk" as const;
  constructor(private root: string) {}
  private path(key: string) { return join(this.root, key.replace(/\.\.+/g, "_")); }
  async get(key: string) { try { return await readFile(this.path(key)); } catch (e: any) { if (e?.code === "ENOENT") return null; throw e; } }
  async put(key: string, body: Buffer) { const p = this.path(key); await mkdir(dirname(p), { recursive: true }); await writeFile(p, body); }
}

let store: BlobStore | undefined;
export function blobStore(): BlobStore {
  if (store) return store;
  const { R2_ACCOUNT_ID: a, R2_ACCESS_KEY_ID: k, R2_SECRET_ACCESS_KEY: s, R2_BUCKET: b } = process.env;
  store = a && k && s && b ? new R2Store(a, k, s, b) : new DiskStore(process.env.FILMLIB_DIR || join(process.cwd(), "data", "filmlib"));
  return store;
}
/** Testler için. */
export function _setBlobStore(s: BlobStore | undefined) { store = s; }
