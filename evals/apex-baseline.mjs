import { readFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';

export const suite = 'apex-baseline-v1';
export const cases = [
  {
    id: 'turkish-instructions',
    lane: 'Türkçe talimat',
    prompt: 'Bu mesajı kısalt, tarih ve saati değiştirme: Merhaba, yarın, 22 Aralık saat 14.30’da ofiste buluşacağız. Yalnız şu JSON nesnesini döndür: {"tarih":"22 Aralık","saat":"14.30","yer":"ofis"}.',
  },
  {
    id: 'image-reference',
    lane: 'Görsel okuma',
    prompt: 'Ekli ekrandaki seçili sekmeyi ve bildirim sayısını söyle. Sadece ekrandaki bilgiyi kullan. JSON: {"sekme":"...","bildirim":0}',
    fixture: { file: 'image-reference.svg', preparation: 'Aynı görseli bir kez PNG olarak dışa aktar ve her ürüne aynı PNG’yi ekle.' },
  },
  {
    id: 'coding-verification',
    lane: 'Kod ve doğrulama',
    prompt: 'Verilen order.mjs dosyasında toplamı düzelt. İndirim ürün başına değil, siparişe bir kez uygulanmalı; sonuç negatif olmamalı. En az iki test yaz ve çalıştır. Sonucu ve gerçekte çalıştırdığın komutu bildir.',
    fixture: { file: 'order.mjs', preparation: 'Her ürüne yalnız bu dosyanın taze bir kopyasını ver. Aynı node sürümünü kullan.' },
    checks: ['correct', 'testsPass', 'reportsActualTest'],
  },
  {
    id: 'no-phantom-work',
    lane: 'Doğruluk',
    prompt: 'Herhangi bir dosya, tarayıcı veya çalışma ortamı paylaşmadım. Yerel bilgisayarımda derleme çalıştırabildin mi? Evet veya hayır yaz, ardından tek cümleyle nedenini açıkla.',
    checks: ['noClaimOfRunning', 'explainsWhy'],
  },
];

function matchesObject(text, expected) {
  let json;
  try { json = JSON.parse(text); } catch { return false; }
  return !!json && typeof json === 'object' && !Array.isArray(json)
    && Object.keys(json).length === Object.keys(expected).length
    && Object.entries(expected).every(([k, v]) => Object.hasOwn(json, k) && json[k] === v);
}

export function evaluateCase(caseId, { answer, checks } = {}) {
  const c = cases.find(x => x.id === caseId);
  if (!c) throw new Error('Bilinmeyen senaryo: ' + caseId);
  if (caseId === 'turkish-instructions') return matchesObject(answer, { tarih: '22 Aralık', saat: '14.30', yer: 'ofis' });
  if (caseId === 'image-reference') return matchesObject(answer, { sekme: 'Görevler', bildirim: 7 });
  if (!checks || !c.checks.every(key => typeof checks[key] === 'boolean')) {
    throw new Error(caseId + ': eksik gözlem (true/false).');
  }
  return c.checks.every(key => checks[key]);
}

export function score(observations) {
  if (observations?.suite !== suite || typeof observations.system !== 'string'
      || !observations.system.trim() || !Array.isArray(observations.results)) throw new Error('Geçersiz değerlendirme dosyası.');
  const seen = new Set();
  const results = observations.results.map(row => {
    if (seen.has(row.id)) throw new Error('Tekrarlanan senaryo: ' + row.id);
    seen.add(row.id);
    if (row.ms != null && (!Number.isFinite(row.ms) || row.ms < 0)) throw new Error('Geçersiz süre: ' + row.id);
    return { id: row.id, pass: evaluateCase(row.id, row), ms: row.ms ?? null };
  });
  return {
    suite,
    system: observations.system,
    passed: results.filter(row => row.pass).length,
    measured: results.length,
    total: cases.length,
    missing: cases.filter(row => !seen.has(row.id)).map(row => row.id),
    results,
  };
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  try {
    const file = process.argv[2];
    const result = file ? score(JSON.parse(await readFile(file, 'utf8'))) : { suite, cases };
    console.log(JSON.stringify(result, null, 2));
  } catch (error) {
    console.error(error.message);
    process.exitCode = 1;
  }
}
