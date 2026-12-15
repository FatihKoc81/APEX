// Ş / Şiir dosyası: a poem book (.txt/.docx) the owner holds is split into poems with title, poet and category.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import type { AddressInfo } from "node:net";
import type { Server } from "node:http";
import { zipSync, strToU8 } from "fflate";

process.env.DATABASE_PATH = ":memory:";
process.env.APEX_ENROLLMENT_CODE = "test-invite-code";
process.env.APEX_ENROLL_RATE_PER_15MIN = "1000";

const { createApp } = await import("../src/app.js");
const { splitPoems, parsePoemFile } = await import("../src/poemfile.js");

const BOOK = `# Aşk
Şair: Yunus Emre

BEN YÜRÜRÜM

Ben yürürüm yane yane
Aşk boyadı beni kane

Gah eserim yeller gibi
Gel gör beni aşk neyledi

DAĞLAR İLE

Dağlar ile taşlar ile
Çağırayım Mevlam seni
— Yunus

***
Tek satır
12
# Milli
Vatan

Bir ülke ki camiinde
Köylü anlar manasını
`;

let server: Server, base = "", token = "";
before(async () => {
  server = createApp().listen(0);
  await new Promise(r => server.once("listening", r));
  base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`;
  const r = await fetch(`${base}/auth/enroll`, { method: "POST", headers: { "content-type": "application/json" }, body: JSON.stringify({ inviteCode: "test-invite-code", deviceName: "t" }) });
  token = (await r.json()).token;
});
after(() => server.close());

test("splits titles, stanzas, poet and category", () => {
  const poems = splitPoems(BOOK, "Kitap");
  assert.deepEqual(poems.map(p => [p.title, p.poet, p.category]), [
    ["BEN YÜRÜRÜM", "Yunus Emre", "Aşk"],
    ["DAĞLAR İLE", "Yunus", "Aşk"],
    ["Vatan", "Yunus Emre", "Milli"],
  ]);
  assert.equal(poems[0].text, "Ben yürürüm yane yane\nAşk boyadı beni kane\n\nGah eserim yeller gibi\nGel gör beni aşk neyledi");
  assert.ok(!poems.some(p => p.text.includes("12")));   // page numbers dropped
});

test("POST /poems/parse reads .txt and .docx", async () => {
  const post = (body: Uint8Array | string, name: string, type: string) => fetch(`${base}/poems/parse`, {
    method: "POST", headers: { authorization: `Bearer ${token}`, "content-type": type, "x-apex-name": encodeURIComponent(name) }, body,
  });
  const txt = await post(BOOK, "Şiirlerim.txt", "text/plain");
  assert.equal(txt.status, 200);
  assert.equal((await txt.json()).poems.length, 3);

  const xml = `<w:document><w:body><w:p><w:r><w:t>GÜZ</w:t></w:r></w:p><w:p></w:p>` +
    `<w:p><w:r><w:t>Yapraklar düşer</w:t></w:r></w:p><w:p><w:r><w:t>Rüzgâr eser &amp; geçer</w:t></w:r></w:p></w:body></w:document>`;
  const docx = zipSync({ "word/document.xml": strToU8(xml) });
  const d = await post(docx, "kitap.docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document");
  assert.equal(d.status, 200);
  const dp = (await d.json()).poems;
  assert.equal(dp[0].title, "GÜZ");
  assert.equal(dp[0].category, "kitap");
  assert.match(dp[0].text, /Rüzgâr eser & geçer/);

  const epub = zipSync({
    "META-INF/container.xml": strToU8('<container><rootfiles><rootfile full-path="OEBPS/content.opf"/></rootfiles></container>'),
    "OEBPS/content.opf": strToU8('<package><manifest><item id="b" href="b.xhtml"/><item id="a" href="a.xhtml"/></manifest>' +
      '<spine><itemref idref="a"/><itemref idref="b"/></spine></package>'),
    "OEBPS/a.xhtml": strToU8("<html><body><h2>SABAH</h2><p>Gün doğar</p><p>Kuşlar öter</p></body></html>"),
    "OEBPS/b.xhtml": strToU8("<html><body><h2>AKŞAM</h2><p>Gün batar<br/>Yıldız çıkar</p></body></html>"),
  });
  const e = await post(epub, "kitap.epub", "application/epub+zip");
  assert.equal(e.status, 200);
  assert.deepEqual((await e.json()).poems.map((p: any) => p.title), ["SABAH", "AKŞAM"]);

  const none = await post("tek", "a.txt", "text/plain");
  assert.equal(none.status, 422);
});

