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
        vol.reload()
        if not os.path.exists(os.path.join(MODEL_DIR, "model.pth")):
            raise RuntimeError("model yok")
        work = tempfile.mkdtemp(prefix="cevir_")
        src, inp, out = (os.path.join(work, n) for n in ("girdi.bin", "girdi.wav", "cikti.wav"))
        open(src, "wb").write(data)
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
        return open(out, "rb").read()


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

    return api
