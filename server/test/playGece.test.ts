import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { AddressInfo } from "node:net";
import express from "express";
import { createPlayAccess } from "../src/playAccess.js";
import { createPlayGece, geceEmri } from "../src/playGece.js";

test("F TV gece bakımı yalnız sahibin hesabında: başka hesap ve inceleme göremez, durduramaz", async () => {
  const dir = mkdtempSync(join(tmpdir(), "apex-play-gece-")), code = "V".repeat(43);
  const claims = new Map<string, any>(); let model = 0, acik = true, alici = 0, origin = "", dur = false;
  // Alıcının yerine geçen: numarayı gerçekten bu sunucuya HTTP ile geri sorar
  const gece = createPlayGece({ fetchImpl: (async (_url: unknown, init: RequestInit) => {
    alici++; if (dur) throw Error("ağ yok");
    const govde = JSON.parse(String(init.body)), sor = () => fetch(origin + "/play/ftv-gece/dogrula", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify(govde) });
    const yanlis = await fetch(origin + "/play/ftv-gece/dogrula", { method: "POST", headers: { "Content-Type": "application/json" }, body: JSON.stringify({ ...govde, islem: govde.islem === "durdur" ? "baslat" : "durdur" }) });
    assert.equal(yanlis.status, 404, "numara başka iş için geçmez");
    const r = await sor(); assert.equal(r.status, 200); assert.deepEqual(await r.json(), { ok: true, ...govde });
    assert.equal((await sor()).status, 404, "numara bir kez geçer");
    if (govde.islem !== "durum") acik = govde.islem === "baslat";
    return Response.json({ acik, sonGece: { gece: "2026-12-27", durum: "bitti", ozet: "Yeni hata yok, hiçbir şey değişmedi." } });
  }) as typeof fetch });
  const groq = { model: "fixture-text", visionModel: "qwen/qwen3.8-27b" };
  const guard = createPlayAccess({ dbPath: join(dir, "play.db"), googleClientId: "123-fixture.apps.googleusercontent.com", ownerSub: "fixture-owner", publicOnly: true,
    publicGroq: { ...groq, providerKey: "gsk_fixture_public_not_a_real_credential" }, review: { ...groq, providerKey: "gsk_fixture_review_not_a_real_credential", codeDigest: createHash("sha256").update(code).digest() } }, {
    async verify(token) { return claims.get(token); }, gece,
    async modelFetch() { model++; return Response.json({ choices: [{ message: { content: "model cevabı" } }] }); },
  });
  const app = express(); app.use(guard.router);
  const server = app.listen(0, "127.0.0.1"); await new Promise<void>(r => server.once("listening", r));
  origin = "http://127.0.0.1:" + (server.address() as AddressInfo).port;
  const req = async (url: string, method = "GET", body?: unknown, token?: string) => { const r = await fetch(origin + url, { method, headers: { ...(token ? { Authorization: "Bearer " + token } : {}), ...(body !== undefined ? { "Content-Type": "application/json" } : {}) }, ...(body !== undefined ? { body: JSON.stringify(body) } : {}) }); return { status: r.status, body: await r.json() as any }; };
  const gir = async (sub: string, email: string) => {
    const nonce = (await req("/play/auth/challenge", "POST", {})).body.nonce, idToken = "fixture-google-token-" + sub;
    claims.set(idToken, { sub, email, nonce, iss: "https://accounts.google.com", email_verified: true });
    return (await req("/play/auth/google", "POST", { idToken })).body.token as string;
  };
  const yaz = async (token: string, content: string) => (await req("/play/chat", "POST", { provider: "groq", messages: [{ role: "user", content }] }, token));
  try {
    const inceleme = (await req("/play/auth/review", "POST", { code })).body.token, sahip = await gir("fixture-owner", "fatihkoc7@gmail.com"), uye = await gir("fixture-member", "member@example.test");
    // Sahibin adını ya da adresini taşıyan başka bir Google kimliği de sahip değildir
    const benzer = await gir("fixture-lookalike", "fatihkoc7@gmail.com");
    for (const t of [uye, inceleme, benzer]) {
      assert.equal((await req("/play/ftv-gece", "GET", undefined, t)).status, 404);
      assert.equal((await req("/play/ftv-gece", "POST", { islem: "durdur" }, t)).status, 404);
      assert.equal((await yaz(t, "gece işini durdur")).body.text, "model cevabı");
    }
    assert.equal((await req("/play/ftv-gece")).status, 401); assert.equal((await req("/play/ftv-gece", "POST", { islem: "durdur" })).status, 401);
    assert.equal(alici, 0); assert.equal(acik, true); assert.equal(model, 3);
    assert.equal((await req("/play/ftv-gece/dogrula", "POST", { no: "x".repeat(43), islem: "durdur" })).status, 404);

    const sonuc = await yaz(sahip, "F TV gece işi ne oldu?");
    assert.match(sonuc.body.text, /açık\.[^]*27 Aralık gecesi: Yeni hata yok/); assert.equal(sonuc.body.provider, "groq"); assert.equal(sonuc.body.reportId, undefined);
    assert.match((await yaz(sahip, "gece işini durdur")).body.text, /kapalı/); assert.equal(acik, false);
    const satir = await req("/play/ftv-gece", "GET", undefined, sahip); assert.equal(satir.status, 200); assert.equal(satir.body.acik, false);
    assert.equal((await req("/play/ftv-gece", "POST", { islem: "sil" }, sahip)).status, 400);
    assert.equal((await req("/play/ftv-gece", "POST", { islem: "baslat" }, sahip)).body.acik, true);
    assert.equal(model, 3, "gece cümleleri modele gitmez");
    assert.equal((await yaz(sahip, "Bu gece hava nasıl?")).body.text, "model cevabı");
    dur = true; assert.match((await yaz(sahip, "gece işini durdur")).body.text, /ulaşamadım, hiçbir şey değişmedi/); assert.equal(acik, true);
    assert.equal((await req("/play/ftv-gece", "GET", undefined, sahip)).status, 503);
  } finally { guard.close(); server.close(); rmSync(dir, { recursive: true, force: true }); }
});

test("yalnız bu konuyu soran cümle tanınır", () => {
  for (const [s, i] of [["F TV gece bakımı", "durum"], ["ftv gece işini kapat lütfen", "durdur"], ["GECE İŞİNİ DURDUR!", "durdur"], ["gece bakımını aç", "baslat"], ["Gece bakımı", null], ["gece bakımı için krem öner", null], ["gece işi arıyorum", null], ["gece işini durdur ve bana şiir yaz", null]] as const) assert.equal(geceEmri(s), i, s);
});
