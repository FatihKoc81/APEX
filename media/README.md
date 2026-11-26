# APEX Medya: dublaj ve video

Bu klasördeki betikler 2026-11-26'da `FatihKoc81/VIDEO-OTOMASYON` deposundan taşındı.
APEX sunucusu (`server/src/dubbing.ts`, `server/src/video.ts`) bu depodaki iş akışlarını başlatır.

| Dosya | İş |
| --- | --- |
| `video_pipeline.py` | `.github/workflows/generate-video.yml`: Groq ile senaryo, edge-tts ses, Pixabay görüntü, FFmpeg MP4 (artifact `video-<id>`). |
| `scripts/kaggle_job.py` + `dub_clone.py` + `dub_pipeline.py` | `.github/workflows/dub-kaggle.yml`: Kaggle GPU'da Demucs → Whisper → NLLB → XTTS-v2 ses klonu, isteğe bağlı LatentSync (artifact `dublaj-<id>`). Kaggle çekirdeği bu depoyu klonlar ve `media/` içinde çalışır. |
| `dub_pipeline.py` | `.github/workflows/dub-video.yml`: elle tetiklenen, GPU'suz edge-tts dublajı. |
| `dub_gpu.ipynb` | Colab/Kaggle'da elle çalıştırılan aynı dublaj. |

Gerekli Actions secret'ları (APEX deposunda): `KAGGLE_USERNAME`, `KAGGLE_KEY`, `DUB_LLM_API_KEY`,
`PIXABAY_API_KEY` (isteğe bağlı `OPENAI_API_KEY`). Testler: `cd media && python -m unittest discover -s tests`.
XTTS-v2 ticari olmayan lisanslıdır.

## Hesaplara yükleme (TikTok, Instagram Reels, YouTube Shorts)
- `scripts/publish.py` yalnızca aynı çalışmada üretilen `output/video.mp4`'yi yükler; sessiz veya 5 sn'den kısa
  videoyu reddeder. Videolar "yapay zekâ ile üretildi" etiketiyle gider (TikTok `is_aigc`, YouTube `containsSyntheticMedia`).
- **Varsayılan gizlilik "yalnızca ben"** (TikTok `SELF_ONLY`, YouTube `private`). Herkese açık için repository
  variable `TIKTOK_PRIVACY=PUBLIC_TO_EVERYONE` / `YT_PRIVACY=public`. Denetimden geçmemiş TikTok uygulaması zaten
  yalnızca `SELF_ONLY` yayınlayabilir.
- `generate-video.yml` girişi `publish=true` ise yükler (APEX Video panelindeki **Yayınla** karosu).
- `.github/workflows/autopilot.yml` **Saatlik otomatik video** (her saat :17 UTC, 45 sn). **Kapalı başlar**: yalnızca
  repository variable `AUTOPILOT_ON=true` iken ve en az bir platform secret'ı varken video üretir. APEX'teki
  "Saatlik otomatik video" anahtarı bu değişkeni ve iş akışını açar/kapatır (token: Actions + Variables okuma/yazma).
  İsteğe bağlı variables: `AUTOPILOT_TOPIC`, `AUTOPILOT_SECONDS`, `AUTOPILOT_VOICE`, `PUBLISH_TARGETS` (ör. `tiktok`).

| Platform | Secret | Nereden |
| --- | --- | --- |
| TikTok | `TIKTOK_CLIENT_KEY`, `TIKTOK_CLIENT_SECRET`, `TIKTOK_REFRESH_TOKEN` | developers.tiktok.com uygulaması (Content Posting API, `video.publish`); token: `python media/scripts/get_tokens.py tiktok …` |
| Reels | `IG_ACCESS_TOKEN` (`IG_USER_ID` isteğe bağlı) | Instagram API (Profesyonel hesap, `instagram_business_content_publish`); token 60 gün |
| Shorts | `YT_CLIENT_ID`, `YT_CLIENT_SECRET`, `YT_REFRESH_TOKEN` | Google Cloud → YouTube Data API v3; token: `python media/scripts/get_tokens.py youtube …` |
