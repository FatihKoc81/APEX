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
