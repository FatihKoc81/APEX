# APEX — Harita (kısa)

Türkçe öncelikli, mobil öncelikli, çok sağlayıcılı yapay zekâ merkezi. Bu dosya kısa tutulur: her adımda yeniden okunur.
**Tüm geçmiş, sahip kararları ve ayrıntılar `docs/GECMIS.md`'de** (eski CLAUDE.md, olduğu gibi). Bir konuya dokunmadan önce
yalnız ilgili yeri ara: `grep -n "<anahtar kelime>" docs/GECMIS.md` ve o bölümü oku; dosyanın tamamını okuma.
Yeni kayıtlar `docs/GECMIS.md` sonuna (tarih + sahip sözü + ne yapıldı) yazılır; buraya yalnız kalıcı kural/harita eklenir.
Diğer depoların haritası: `docs/DEPO-HARITASI.md`.

## Canlı uçlar (bozma)
- API: Render `https://apex-oknl.onrender.com` (servis `apex-api`, `render.yaml`; `main` otomatik dağıtılır).
- Yedek: Cloudflare Worker `apex-yedek` (`cloudflare/yedek/`), uygulama Render'a ulaşamazsa ona düşer (`ServerFallback.kt`).
- Alan adı `apexai.com.tr` kalır. Android varsayılan adres `BuildConfig.API_BASE_URL`.

## Harita
- `server/src/` (Express, TypeScript, Render): `app.ts` rotalar + zod; `index.ts` başlatma; `llm.ts` sağlayıcılar/yedekleme;
  `auth.ts` cihaz jetonu; `worker.ts` + `hierarchy.ts` görev ajanları (CEO Kimi → yöneticiler → uzmanlar); `github.ts` yürütücü
  araçları; `repolanes.ts`/`issuejobs.ts` depo hatları; `taskstore.ts` görev kalıcılığı (R2); `blobstore.ts` R2/disk;
  medya: `dubbing.ts`, `dubUploads.ts`, `video.ts`, `happywan.ts`, `images.ts`; ses: `dubtts.ts`, `selfvoice.ts`, `ownvoice.ts`,
  `voicelib.ts`, `voicestyles.ts`, `proclone.ts`, `transcribe.ts`; film dublaj: `livedub.ts`, `filmscript.ts`, `filmlib.ts`;
  diğer: `phone.ts` (kapalı), `messageorder.ts`, `poemfile.ts`, `outputs.ts`, `files.ts`, `apkbuild.ts`, `githubAuth.ts`.
  Testler `server/test/` (node:test).
- `android/app/src/main/java/com/apex/app/` (Compose, tek aktivite `MainActivity.kt`): D `DubScreen.kt`, V `VideoScreen.kt`,
  Ş `PoemScreen.kt`/`Poems.kt`/`Songs.kt`, S `SesScreen.kt`, `CoverWorker.kt`, `DubSaveWorker.kt`, `VoiceLibrary.kt`,
  `VoiceStyle.kt`, `VoiceTts.kt`, `WakeService.kt` (Hey APEX), `Messages.kt`/`WaSendService.kt`/`PhoneActions.kt`,
  `MediaOrders.kt`, `Gallery.kt`, `PhoneDownload.kt`, `ModelList.kt`, `OutputFiles.kt`, `ScreenShareService.kt`, `GithubLink.kt`.
- `android-owner/` + `server/src/ownerTest/`: APEX Test (sahip); Google Antigravity bağlantısı `docs/owner-antigravity.md`.
- `livedub/` ayrı uygulama DublajTR (`com.apex.canlidublaj`, telefon + TV).
- `media/` Python dublaj/video hattı (`dub_clone.py`, `dub_pipeline.py`, `eleven_self` betikleri `scripts/`, `face_swap.py`,
  `video_pipeline.py`, `kinetic.py`, `voice_match.py`, `chatterbox_worker.py`); testler `media/tests`.
- `modal/` GPU uygulamaları: `voice_app.py` (APEX Ses), `clone_app.py` (APEX Klon RVC + şarkı), `face_app.py`.
  `cloudflare/` Worker'lar.
- `.github/workflows/`: `server-build.yml`, `android-build.yml` (APK `apex-v<run>`), `livedub-build.yml`, `dub-kaggle.yml`,
  `generate-video.yml`, `autopilot.yml`, `*-modal.yml` (Modal dağıtımları), `apex-ship.yml`, `opencode-task.yml`, `media-tests.yml`.

## Komutlar
```bash
cd server && npm ci && npm run build && npm test
cd android && gradle assembleDebug        # Android SDK gerekir (CI'da var)
```

## Kalıcı kurallar
- Sağlayıcı anahtarları yalnız Render ortamında; uygulamada, depoda, logda asla. `.env`, keystore, jeton, gerçek davet kodu commit edilmez.
- `applicationId` `com.nexora.mobile` ve eski debug keystore bilerek korunur (güncellemeler için).
- Kod: TypeScript strict, ES modules, göreli importlarda `.js`; gövdeler zod ile; JSON hata Türkçe `error` + sabit `code`;
  log `logger.ts` ile, anahtar/içerik loglanmaz. Her sunucu değişikliğine `server/test/`'te test; testlerde gerçek sağlayıcı çağrılmaz.
- Kullanıcı metinleri Türkçe; onaylı siyah karşılama ekranı ve APEX markası korunur.
- Test edilmeden "çalışıyor" denmez; birim testi / yerel duman / CI APK / cihaza kurulum / gerçek kullanım ayrı söylenir.
- Ses: her zaman sahibin KENDİ sesi (klonu); başka birinin sesi yüklenmez/taklit edilmez. Dublajda yalnız baş karakter (en çok
  konuşan) sahibin sesi ve yüzü olur; yalnız konuşma değişir, müzik/efekt korunur. Dudak senkronu yok (kaldırıldı).
- Ücretli sağlayıcı yalnız onaylıysa (`PAID_PROVIDERS`, `APEX_APPROVED_PAID_PROVIDERS`); ayrıntı GECMIS.md "hierarchy".
- Termux telefon komut köprüsü kaldırıldı. FreeLLMAPI ayarı ayrıdır ve değiştirilmedi.

## CLAUDE – KOTA KORUMA VE VERİMLİ ÇALIŞMA PROTOKOLÜ (sahip kararı 2026-11-27)
Gereksiz açıklama, uzun plan, her küçük iş için onay, tekrar okuma/analiz, gereksiz araştırma yok. Yalnız gerekli dosyalar
değişir; hata doğrudan düzeltilir; görev bitmeden konuşma bitmez; en az çıktı ve işlemle çalışılır.
RAPOR: Yapılan işlem (tek cümle) · Değiştirilen dosyalar · Hata · Sonuç (tamamlandı / devam ediyor).

## DOĞRUDAN UYGULAMA (sahip kararı 2026-12-02, tüm depolar için kalıcı)
Testlerden geçen her değişiklik doğrudan `main`'e birleştirilir ve gönderilir; onay sorusu sorulmaz, PR açılmaz (sahip isterse
açılır). Test/derleme geçmezse birleştirilmez; düzeltilir, yeniden test edilir.
