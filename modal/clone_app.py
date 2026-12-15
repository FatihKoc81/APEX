"""APEX Klon: sahibinin PROFESYONEL ses klonu, APEX'in kendi içinde (sahip 2026-12-10: "Profesyonel ses klonu teknolojisini
Apex'in içine koy. Benim yüklediğim seslerden profesyonel ses klonunu sen yap. Eleven ne yapsın, yaptığı kadar iyi olsun").

Anlık klon (birkaç saniyelik örnekten taklit) yerine ElevenLabs'in "Professional Voice Clone"u gibi sahibinin bütün gerçek
kayıtlarıyla EĞİTİLEN bir model: RVC v2 (Applio, MIT; HuBERT/ContentVec içerik + RMVPE perde + HiFi-GAN 40 kHz, hazır
ağırlıklardan ince ayar). Konuşmanın kelimesi, zamanlaması ve tonlaması aynen kalır, ses tamamen sahibininki olur
(dublajdaki speech-to-speech'in yerini alır).

- POST /upload (ham ses): eğitim kaydı Volume'a (aynı ses bir kez).
- POST /train {ids, version, epochs}: eğitimi arka planda başlatır (L4, ~1-2 sa). Model Volume'da kalır (~70 MB).
- GET /health: {ready, version, status}.
- POST /convert?pitch=N (ham ses): sahibinin sesine çevrilmiş WAV.
- POST /cover/start (ham şarkı/şiir sesi) → {id}; GET /cover/result?id=… → 202 sürüyor / 200 MP3 (sahip 2026-12-15: "şarkıya bir defa
  dokunacağım, APEX benim sesimle okuyacak, müziği de şarkıdan alacak"): Demucs htdemucs vokal/müzik ayırır, vokal bu modelle sahibinin
  sesine çevrilir (kadın sesi otomatik bir oktav aşağı), müziğin üstüne aynı seviyede karıştırılır.
Anahtar Heretic ile aynı Modal secret'ı (apex-heretic-key → HERETIC_API_KEY). Kurulum: .github/workflows/clone-modal.yml."""
import json
import os
import subprocess
import sys
import tempfile
import time

import modal

APPLIO = "/applio"
APPLIO_COMMIT = "804d930565bce5ef1399a4a9b460fb1f7504fc17"
NAME = "sahip"
SR = 40000

app = modal.App("apex-klon")
vol = modal.Volume.from_name("apex-klon", create_if_missing=True)
state = modal.Dict.from_name("apex-klon", create_if_missing=True)

image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("git", "ffmpeg", "build-essential")
    .run_commands(f"git clone https://github.com/IAHispano/Applio {APPLIO} && cd {APPLIO} && git checkout {APPLIO_COMMIT}")
    .run_commands(f"cd {APPLIO} && pip install -q -r requirements-engine.txt")
    .pip_install("fastapi[standard]==0.118.0")
    .env({"APPLIO_LOGS_DIR": "/tmp/applio-logs", "APPLIO_CONFIG_DIR": "/tmp/applio-config", "PYTHONPATH": APPLIO})
    # İçerik/perde modelleri ve 40 kHz HiFi-GAN hazır ağırlıkları imajın içinde (her açılışta indirme yok).
    .run_commands(f"cd {APPLIO} && python rvc/lib/tools/prerequisites_download.py --models",
                  f"cd {APPLIO} && python rvc/lib/tools/prerequisites_download.py --vocoder HiFi-GAN --sample-rate {SR}")
)

GPU = os.environ.get("APEX_KLON_GPU", "L4")
MODEL_DIR = "/data/model"
SAMPLES_DIR = "/data/samples"


def _applio():
    if APPLIO not in sys.path:
        sys.path.insert(0, APPLIO)
    os.chdir(APPLIO)
    import core  # noqa: E402
    return core


def _status(**kw):
    cur = state.get("status") or {}
    cur.update(kw, updated=time.time())
    state["status"] = cur
    print("Durum:", json.dumps({k: v for k, v in cur.items() if k != "updated"}, ensure_ascii=False), flush=True)


def _ok(msg) -> bool:
    return isinstance(msg, str) and "fail" not in msg.lower()


@app.function(image=image, gpu=GPU, timeout=5 * 3600, volumes={"/data": vol})
def train(ids: list, version: str, epochs: int = 250, batch_size: int = 8):
    """Sahibinin kayıtlarıyla RVC v2 ince ayarı; bitince model Volume'a yazılır."""
    try:
        vol.reload()
        ds = tempfile.mkdtemp(prefix="veri_")
        total = 0.0
        for i, sid in enumerate(ids):
            src = os.path.join(SAMPLES_DIR, sid)
            if not os.path.exists(src):
                continue
            dst = os.path.join(ds, "kayit_%02d.wav" % i)
            # Mono 40 kHz; baştaki/sondaki sessizlik ve 70 Hz altı uğultu temizlenir.
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", src, "-vn", "-ac", "1", "-ar", str(SR), "-af",
                            "highpass=f=60,silenceremove=start_periods=1:start_threshold=-50dB", dst], check=True)
            out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", dst],
                                 capture_output=True, text=True).stdout.strip()
            total += float(out or 0)
        if total < 60:
            raise RuntimeError("Eğitim için en az 1 dakika kayıt gerekir (%.0f sn var)." % total)
        _status(state="training", version=version, step="hazırlık", seconds=round(total), epochs=epochs)
        core = _applio()
        cpu = os.cpu_count() or 4
        msg = core.run_preprocess_script(NAME, ds, SR, cpu, "Automatic", False, 3.0, 0.3, "post")
        if not _ok(msg):
            raise RuntimeError(msg)
        _status(step="öznitelik")
        msg = core.run_extract_script(NAME, "rmvpe", cpu, 0, SR, "contentvec", None, 2)
        if not _ok(msg):
            raise RuntimeError(msg)
        _status(step="eğitim")
        msg = core.run_train_script(NAME, save_every_epoch=25, save_only_latest=True, save_every_weights=False,
                                    total_epoch=epochs, sample_rate=SR, batch_size=batch_size, gpu=0, pretrained=True,
                                    cleanup=False, index_algorithm="Auto", cache_data_in_gpu=True, vocoder="HiFi-GAN")
        if not _ok(msg):
            raise RuntimeError(msg)
        exp = os.path.join(os.environ["APPLIO_LOGS_DIR"], NAME)
        pths = sorted((f for f in os.listdir(exp) if f.startswith(NAME + "_") and f.endswith(".pth")),
                      key=lambda f: int(f.split("_")[-2].rstrip("e")))
        if not pths or not os.path.exists(os.path.join(exp, NAME + ".index")):
            raise RuntimeError("Eğitilen model dosyası bulunamadı.")
        os.makedirs(MODEL_DIR, exist_ok=True)
        subprocess.run(["cp", os.path.join(exp, pths[-1]), os.path.join(MODEL_DIR, "model.pth")], check=True)
        subprocess.run(["cp", os.path.join(exp, NAME + ".index"), os.path.join(MODEL_DIR, "model.index")], check=True)
        meta = {"version": version, "epochs": epochs, "seconds": round(total), "file": pths[-1], "trained": time.time()}
        open(os.path.join(MODEL_DIR, "meta.json"), "w").write(json.dumps(meta))
        vol.commit()
        _status(state="ready", version=version, step="hazır", file=pths[-1])
    except Exception as e:  # noqa: BLE001
        _status(state="failed", version=version, error=str(e)[:300])
        raise


@app.cls(image=image, gpu=GPU, scaledown_window=300, timeout=900, max_containers=1, volumes={"/data": vol})
class Klon:
    """Yalnız dönüştürme GPU'da; durum/yükleme/eğitim başlatma GPU'suz web işlevinde (sağlık sorusu GPU açmaz)."""

    @modal.enter()
    def load(self):
        self.vc = None

    @modal.method()
    def convert(self, data: bytes, pitch: int, index_rate: float, protect: float) -> bytes:
        work = tempfile.mkdtemp(prefix="cevir_")
        src = os.path.join(work, "girdi.bin")
        open(src, "wb").write(data)
        return open(self._convert(src, work, pitch, index_rate, protect), "rb").read()

    def _convert(self, src: str, work: str, pitch: int, index_rate: float, protect: float) -> str:
        vol.reload()
        if not os.path.exists(os.path.join(MODEL_DIR, "model.pth")):
            raise RuntimeError("model yok")
        inp, out = os.path.join(work, "girdi.wav"), os.path.join(work, "cikti.wav")
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", src, "-vn", "-ac", "1", "-ar", "44100", inp], check=True)
        core = _applio()
        if self.vc is None:
            self.vc = core.import_voice_converter()
        kw = core._base_infer_kwargs(pitch=pitch, index_rate=index_rate, volume_envelope=1.0, protect=protect,
                                     f0_method="rmvpe", pth_path=os.path.join(MODEL_DIR, "model.pth"),
                                     index_path=os.path.join(MODEL_DIR, "model.index"), export_format="WAV",
                                     embedder_model="contentvec")
        kw["audio_input_path"], kw["audio_output_path"] = inp, out
        self.vc.convert_audio(**kw)
        return out

    @modal.method()
    def cover(self, vocals: bytes, music: bytes) -> bytes:
        """Şarkının vokalini sahibinin sesine çevirir, müziğin üstüne koyar → MP3."""
        import numpy as np
        import librosa
        import soundfile as sf
        work = tempfile.mkdtemp(prefix="cover_")
        vp, mp, outp = (os.path.join(work, n) for n in ("vokal.flac", "muzik.flac", "sarki.mp3"))
        open(vp, "wb").write(vocals)
        open(mp, "wb").write(music)
        y, sr = librosa.load(vp, sr=16000, mono=True)
        # Perde: sahibi erkek; kadın şarkıcının (ortanca F0 > 255 Hz) vokali bir oktav aşağı.
        pitch = 0
        try:
            f0 = librosa.yin(y, fmin=65, fmax=1000, sr=sr, frame_length=1024)
            rms = librosa.feature.rms(y=y, frame_length=1024, hop_length=256)[0][: len(f0)]
            voiced = f0[: len(rms)][rms > max(0.02, float(np.percentile(rms, 60)))]
            if len(voiced) > 50 and float(np.median(voiced)) > 255:
                pitch = -12
        except Exception:
            pass
        conv = self._convert(vp, work, pitch, 0.75, 0.33)
        a, _ = sf.read(vp, always_2d=True)
        b, _ = sf.read(conv, always_2d=True)
        r_orig = float(np.sqrt(np.mean(a ** 2)) + 1e-9)
        r_conv = float(np.sqrt(np.mean(b ** 2)) + 1e-9)
        gain = max(0.25, min(4.0, r_orig / r_conv))
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", mp, "-i", conv, "-filter_complex",
                        f"[1:a]aresample=44100,highpass=f=70,volume={gain:.3f},aformat=channel_layouts=stereo[v];"
                        "[0:a]aresample=44100[m];[m][v]amix=inputs=2:duration=first:normalize=0,alimiter=limit=0.95",
                        "-c:a", "libmp3lame", "-b:a", "192k", outp], check=True)
        return open(outp, "rb").read()


# Demucs ayrı imajda (Applio torch 2.11 ister; demucs 4.0.1 torch 2.5'le sorunsuz, dublajda doğrulanmış sürümler).
sep_image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("ffmpeg")
    .pip_install("torch==2.5.1", "torchaudio==2.5.1", extra_index_url="https://download.pytorch.org/whl/cu121")
    .pip_install("demucs==4.0.1", "soundfile==0.12.1", "numpy<2")
    .run_commands("python -c \"from demucs.pretrained import get_model; get_model('htdemucs')\"")
)


@app.cls(image=sep_image, gpu=GPU, scaledown_window=120, timeout=900, max_containers=1)
class Ayirici:
    @modal.method()
    def split(self, data: bytes) -> tuple:
        work = tempfile.mkdtemp(prefix="ayir_")
        src, inp = os.path.join(work, "sarki.bin"), os.path.join(work, "sarki.wav")
        open(src, "wb").write(data)
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", src, "-vn", "-ac", "2", "-ar", "44100", "-t", "600", inp], check=True)
        subprocess.run([sys.executable, "-m", "demucs", "--two-stems", "vocals", "-n", "htdemucs", "-d", "cuda", "-o", work, inp],
                       check=True)
        outs = []
        for stem in ("vocals", "no_vocals"):
            wav, flac = os.path.join(work, "htdemucs", "sarki", stem + ".wav"), os.path.join(work, stem + ".flac")
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", wav, flac], check=True)
            outs.append(open(flac, "rb").read())
        return outs[0], outs[1]


@app.function(image=modal.Image.debian_slim(python_version="3.11"), timeout=1800)
def cover_job(data: bytes) -> bytes:
    vocals, music = Ayirici().split.remote(data)
    return Klon().cover.remote(vocals, music)


web_image = modal.Image.debian_slim(python_version="3.11").pip_install("fastapi[standard]==0.118.0")


@app.function(image=web_image, volumes={"/data": vol}, secrets=[modal.Secret.from_name("apex-heretic-key")],
              scaledown_window=120, timeout=900)
@modal.asgi_app()
def web():
    import hashlib

    from fastapi import FastAPI, HTTPException, Request, Response

    api = FastAPI()

    def auth(request: Request):
        want = os.environ.get("HERETIC_API_KEY", "")
        got = request.headers.get("authorization", "").removeprefix("Bearer ").strip()
        if not want or got != want:
            raise HTTPException(401, "yetkisiz")

    def meta():
        vol.reload()
        p = os.path.join(MODEL_DIR, "meta.json")
        return json.load(open(p)) if os.path.exists(p) else {}

    @api.get("/health")
    def health():
        m = meta()
        st = dict(state.get("status") or {})
        return {"ok": True, "ready": bool(m), "version": m.get("version", ""), "epochs": m.get("epochs"),
                "seconds": m.get("seconds"), "status": st}

    @api.post("/upload")
    async def upload(request: Request):
        auth(request)
        data = await request.body()
        if len(data) < 4096:
            raise HTTPException(400, "kayıt boş")
        sid = hashlib.sha256(data).hexdigest()[:16]
        os.makedirs(SAMPLES_DIR, exist_ok=True)
        p = os.path.join(SAMPLES_DIR, sid)
        if not os.path.exists(p):
            open(p, "wb").write(data)
            vol.commit()
        return {"id": sid}

    @api.post("/train")
    async def start(request: Request):
        auth(request)
        b = await request.json()
        ids = [str(x) for x in (b.get("ids") or []) if str(x).isalnum()][:60]
        version = str(b.get("version") or "")[:32]
        if not ids or not version:
            raise HTTPException(400, "kayıt yok")
        st = state.get("status") or {}
        if st.get("state") == "training" and time.time() - st.get("updated", 0) < 6 * 3600:
            raise HTTPException(409, "eğitim sürüyor")
        epochs = max(50, min(600, int(b.get("epochs") or 250)))
        _status(state="training", version=version, step="sırada", epochs=epochs, error="")
        call = train.spawn(ids, version, epochs)
        state["call"] = call.object_id
        return {"ok": True, "version": version, "epochs": epochs}

    @api.post("/convert")
    async def convert(request: Request):
        auth(request)
        m = meta()
        if not m:
            raise HTTPException(409, "model henüz eğitilmedi")
        q = request.query_params
        data = await request.body()
        if len(data) < 1024:
            raise HTTPException(400, "ses yok")
        pitch = max(-12, min(12, int(float(q.get("pitch", "0")))))
        wav = await Klon().convert.remote.aio(data, pitch, float(q.get("index_rate", "0.75")), float(q.get("protect", "0.33")))
        return Response(wav, media_type="audio/wav", headers={"x-apex-klon-version": m.get("version", "")})

    @api.post("/cover/start")
    async def cover_start(request: Request):
        auth(request)
        if not meta():
            raise HTTPException(409, "model henüz eğitilmedi")
        data = await request.body()
        if len(data) < 4096:
            raise HTTPException(400, "ses yok")
        call = await cover_job.spawn.aio(data)
        return {"id": call.object_id}

    @api.get("/cover/result")
    async def cover_result(request: Request):
        auth(request)
        cid = request.query_params.get("id", "")
        if not cid.startswith("fc-"):
            raise HTTPException(400, "kimlik yok")
        try:
            mp3 = await modal.FunctionCall.from_id(cid).get.aio(timeout=0)
        except TimeoutError:
            return Response('{"state":"running"}', status_code=202, media_type="application/json")
        except Exception as e:
            raise HTTPException(500, f"şarkı hazırlanamadı: {str(e)[:200]}")
        return Response(mp3, media_type="audio/mpeg")

    return api
