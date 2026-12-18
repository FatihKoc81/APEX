# APEX Medya: dublaj ve video

Bu klasördeki betikler 2026-11-26'da `FatihKoc81/VIDEO-OTOMASYON` deposundan taşındı.
APEX sunucusu (`server/src/dubbing.ts`, `server/src/video.ts`) bu depodaki iş akışlarını başlatır.

| Dosya | İş |
| --- | --- |
| `video_pipeline.py` | `.github/workflows/generate-video.yml`: Groq ile senaryo, edge-tts ses, Pixabay görüntü, FFmpeg MP4 (artifact `video-<id>`). |
| `video_pipeline.py` üslup `explainer` | "X nasıl çalışır / nasıl kurulur" konuları (ör. "İstinat duvarı nasıl kurulur?") kendiliğinden 3D anlatım üslubuna geçer: adım adım mühendislik anlatımı, her sahne aynı nesnenin 3D render görseli, ekranın alt-ortasında iri beyaz kelimeler, vurgu kelimesi turkuaz. Repository variable `VIDEO_STYLE=explainer` her videoyu (otomatik yayın dahil) bu üsluba alır. |
| `scripts/kaggle_job.py` + `dub_clone.py` + `dub_pipeline.py` | `.github/workflows/dub-kaggle.yml`: Kaggle GPU'da Demucs → Whisper → yerel Qwen3-4B çevirisi (Apache-2.0; olmazsa NLLB) → ses klonu (varsayılan Chatterbox Multilingual, MIT; `chatterbox_worker.py` kendi sanal ortamında; repository variable `DUB_VOICE_ENGINE=xtts` eski XTTS-v2'ye döner), isteğe bağlı yüz değişimi (artifact `dublaj-<id>`). Kaggle çekirdeği bu depoyu klonlar ve `media/` içinde çalışır. |
| `dub_pipeline.py` | `.github/workflows/dub-video.yml`: elle tetiklenen, GPU'suz edge-tts dublajı. |
| `dub_gpu.ipynb` | Colab/Kaggle'da elle çalıştırılan aynı dublaj. |

Gerekli Actions secret'ları (APEX deposunda): `KAGGLE_USERNAME`, `KAGGLE_KEY`, `DUB_LLM_API_KEY`,
`PIXABAY_API_KEY` (isteğe bağlı `OPENAI_API_KEY`). Testler: `cd media && python -m unittest discover -s tests`.
Lisanslar: Chatterbox (MIT) ticari kullanıma açıktır, çıktıya duyulmaz bir yapay zekâ filigranı ekler. XTTS-v2 ve Kaggle'daki yerel çeviri modeli NLLB-200 (CC-BY-NC) yalnızca ticari olmayan kullanım içindir.

## Hesaplara yükleme (TikTok, Instagram Reels, YouTube Shorts)
- `scripts/publish.py` yalnızca aynı çalışmada üretilen `output/video.mp4`'yi yükler; sessiz veya 5 sn'den kısa
  videoyu reddeder. Videolar "yapay zekâ ile üretildi" etiketiyle gider (açıklama notu, TikTok `is_aigc`, YouTube
  `containsSyntheticMedia`; sahip kararı 2026-11-26). Repository variable `AI_LABEL=false` kapatır.
- **Varsayılan herkese açık** (sahip kararı 2026-11-26). Gizli için `TIKTOK_PRIVACY=SELF_ONLY` / `YT_PRIVACY=private`.
  Denetimden geçmemiş TikTok uygulaması yalnızca `SELF_ONLY` sunar (o zaman o seçilir); doğrulanmamış YouTube
  projesinin yüklemeleri Google tarafından gizliye kilitlenir.
- `generate-video.yml` girişi `publish=true` ise yükler (APEX Video panelindeki **Yayınla** karosu).
- `.github/workflows/autopilot.yml` **Otomatik video** (4 saatte bir, TR 03:17/07:17/11:17/15:17/19:17/23:17, 60 sn, güncel konu).
  **Kapalı başlar**: yalnızca repository variable `AUTOPILOT_ON=true` iken üretir. APEX'teki Başla/Durdur bu değişkeni ve
  iş akışını açar/kapatır, Başla ilk videoyu hemen başlatır (token: Actions + Variables okuma/yazma).
  İsteğe bağlı variables: `AUTOPILOT_TOPIC`, `AUTOPILOT_SECONDS`, `AUTOPILOT_VOICE`, `PUBLISH_TARGETS` (ör. `tiktok`).

| Platform | Secret | Nereden |
| --- | --- | --- |
| TikTok | `TIKTOK_CLIENT_KEY`, `TIKTOK_CLIENT_SECRET`, `TIKTOK_REFRESH_TOKEN` | developers.tiktok.com uygulaması (Content Posting API, `video.publish`); yönlendirme adresi `https://github.com/FatihKoc81/APEX`; token: Actions → **Hesap bağla** → tiktok, dönüş adresini yapıştır (ya da `get_tokens.py tiktok`) |
| Reels | `IG_ACCESS_TOKEN` (`IG_USER_ID` isteğe bağlı) | Instagram API (Profesyonel hesap, `instagram_business_content_publish`); Meta geliştirici panelinde "Token oluştur" (yalnızca tarayıcı); token 60 gün; `APEX_SECRETS_PAT` varsa ayda bir kendiliğinden yenilenir |
| Shorts | `YT_CLIENT_ID`, `YT_CLIENT_SECRET`, `YT_REFRESH_TOKEN` | Google Cloud → YouTube Data API v3, OAuth istemcisi (Web, yönlendirme `https://developers.google.com/oauthplayground`), izin ekranı **In production** (Testing'de anahtar 7 günde biter); token telefondan OAuth Playground'da (kendi kimlik bilgilerinle, kapsam `youtube.upload`) ya da `get_tokens.py youtube`. Google denetimi bitene kadar yüklemeler gizli |
| (hepsi) | `APEX_SECRETS_PAT` | Yalnız APEX deposuna, **Secrets: Read and write** izinli ince ayarlı token. **Hesap bağla** iş akışı anahtarları log'a yazmadan secret'a kaydeder ve Instagram anahtarını ayda bir yeniler |
