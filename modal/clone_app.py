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
  sesine çevrilir (perde sahibinin perdesine oktav oktav taşınır), müziğin ~3 dB önünde karıştırılır, -12 LUFS.
  ?style=auto|dogal|fikret|kiper (sahip 2026-12-20 "Sesim": "Otomatik seçsin, değiştirilecek ses ile aynı ton ve duyguda; istersem tek
  seferlik değiştireyim"): ses yine sahibinin eğitilmiş klonu; tarz yalnız çeviri ayarı ve vokal işlemesini değiştirir. auto: vokalin
  tonlaması, dinamiği ve konuşma yoğunluğu ölçülür, en yakın tarz seçilir. Sonuç başlığında x-apex-style.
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


def _voiced_f0(y, sr, fmin, fmax):
    """YIN perdesi, yalnız sesli ve yeterince yüksek kareler (pyin bir şarkı için fazla yavaş)."""
    import numpy as np
    import librosa
    f0 = librosa.yin(y, fmin=fmin, fmax=fmax, sr=sr, frame_length=1024, hop_length=256)
    rms = librosa.feature.rms(y=y, frame_length=1024, hop_length=256)[0]
    n = min(len(f0), len(rms))
    f0, rms = f0[:n], rms[:n]
    keep = (rms > max(0.01, float(np.percentile(rms, 60)))) & (f0 > fmin * 1.05) & (f0 < fmax * 0.95)
    return f0[keep]


# Tarzlar (server/src/voicestyles.ts ile aynı adlar). Hepsi sahibinin kendi klonu; yalnız çeviri ayarı ve vokal işlemesi farklı.
STYLES = {
    # Doğal: önceki ayarlar aynen.
    "dogal": {"conv": dict(index_rate=0.9, protect=0.4, volume_envelope=0.3, f0_autotune_strength=0.35),
              "eq": "equalizer=f=250:t=q:w=1:g=-2,equalizer=f=3200:t=q:w=1.2:g=3",
              "comp": "acompressor=threshold=-24dB:ratio=3:attack=5:release=100:makeup=2", "echo": "aecho=0.85:0.6:45|70:0.10|0.06",
              "over": 0.0},
    # Fikret tarzı: sıcak, sohbet eder gibi (alt-orta sıcak, yumuşak sıkıştırma, az yankı).
    "fikret": {"conv": dict(index_rate=0.85, protect=0.45, volume_envelope=0.4, f0_autotune_strength=0.25),
               "eq": "equalizer=f=220:t=q:w=1:g=2,equalizer=f=3000:t=q:w=1.2:g=1.5,equalizer=f=8000:t=q:w=1:g=-1",
               "comp": "acompressor=threshold=-22dB:ratio=2.5:attack=10:release=150:makeup=2", "echo": "aecho=0.8:0.5:35:0.06",
               "over": 0.0},
    # Kiper tarzı: ağır, derin, duygulu (bas gövdesi, koyu tını, dinamik daha çok korunur, uzun yankı, vokal biraz daha önde).
    "kiper": {"conv": dict(index_rate=0.9, protect=0.33, volume_envelope=0.2, f0_autotune_strength=0.3),
              "eq": "equalizer=f=120:t=q:w=1:g=3,equalizer=f=300:t=q:w=1:g=1,equalizer=f=3200:t=q:w=1.2:g=1,equalizer=f=7000:t=q:w=1:g=-2",
              "comp": "acompressor=threshold=-26dB:ratio=2.5:attack=15:release=250:makeup=2", "echo": "aecho=0.85:0.65:60|110:0.14|0.09",
              "over": 1.0},
}


def _pick_style(y, sr, voiced) -> str:
    """Çevrilecek sesin tonuna ve duygusuna en yakın tarz (media/voice_match.py'deki ölçüler): perde oynaklığı (yarım ton),
    yükseklik oynaklığı (dB) ve konuşma yoğunluğu. Ağır/duraklı ya da çok duygulu → kiper; canlı, sıcak → fikret; düz → dogal."""
    import numpy as np
    import librosa
    rms = librosa.feature.rms(y=y, frame_length=1024, hop_length=256)[0] + 1e-9
    db = 20 * np.log10(rms)
    loud = db > (np.percentile(db, 95) - 30)
    if loud.sum() < 50 or len(voiced) < 100:
        return "dogal"
    density = float(loud.mean())
    dyn = float(np.std(db[loud]))
    tone = float(np.std(12 * np.log2(voiced / np.median(voiced))))
    print("Tarz ölçüsü: tonlama", round(tone, 2), "dinamik", round(dyn, 2), "yoğunluk", round(density, 2), flush=True)
    if density < 0.5 or (tone > 4.0 and dyn > 7.0):
        return "kiper"
    if tone > 2.5 or dyn > 6.0:
        return "fikret"
    return "dogal"


def _lufs(path: str) -> float:
    """Dosyanın tümleşik yüksekliği (LUFS, EBU R128); ölçülemezse -23."""
    import re
    out = subprocess.run(["ffmpeg", "-hide_banner", "-nostats", "-i", path, "-af", "ebur128", "-f", "null", "-"],
                         capture_output=True, text=True).stderr
    m = re.findall(r"I:\s+(-?[\d.]+) LUFS", out)
    v = float(m[-1]) if m else -23.0
    return v if v > -70 else -23.0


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

    def _convert(self, src: str, work: str, pitch: int, index_rate: float, protect: float, **extra) -> str:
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
        kw.update(extra)
        kw["audio_input_path"], kw["audio_output_path"] = inp, out
        self.vc.convert_audio(**kw)
        return out

    def _owner_f0(self) -> float:
        """Sahibinin kayıtlarından ortanca konuşma perdesi (Hz); model sürümü başına bir kez hesaplanıp saklanır."""
        import numpy as np
        import librosa
        meta = {}
        try:
            meta = json.loads(open(os.path.join(MODEL_DIR, "meta.json")).read())
        except Exception:
            pass
        key = "owner_f0:" + str(meta.get("version", ""))
        try:
            if state.get(key):
                return float(state[key])
        except Exception:
            pass
        vals = []
        for f in sorted(os.listdir(SAMPLES_DIR))[:12] if os.path.isdir(SAMPLES_DIR) else []:
            try:
                y, sr = librosa.load(os.path.join(SAMPLES_DIR, f), sr=16000, mono=True, duration=90)
                vals.extend(_voiced_f0(y, sr, 60, 500).tolist())
            except Exception:
                continue
        f0 = float(np.median(vals)) if len(vals) > 200 else 120.0
        try:
            state[key] = f0
        except Exception:
            pass
        return f0

    @modal.method()
    def cover(self, vocals: bytes, music: bytes, style: str = "dogal") -> tuple:
        """Şarkının vokalini sahibinin sesine çevirir, müziğin üstüne koyar → MP3.

        Sahip 2026-12-15 ("Müzik güzel. Ama ses kısık ve çok kötü. Benle alakası yok"): seviye artık yalnız şarkı söylenen
        yerlerden ölçülür ve vokal orijinalden ~3 dB önde durur, sonuç -12 LUFS'a çekilir; perde sahibinin kendi ortanca
        perdesine göre oktav oktav taşınır (müzikle ton uyumu bozulmaz); klon benzerliği için index 0.9."""
        import numpy as np
        import librosa
        import soundfile as sf
        work = tempfile.mkdtemp(prefix="cover_")
        vp, mp, outp = (os.path.join(work, n) for n in ("vokal.flac", "muzik.flac", "sarki.mp3"))
        open(vp, "wb").write(vocals)
        open(mp, "wb").write(music)
        y, sr = librosa.load(vp, sr=16000, mono=True)
        pitch = 0
        voiced = np.zeros(0)
        try:
            voiced = _voiced_f0(y, sr, 65, 1000)
            if len(voiced) > 100:
                ratio = float(np.median(voiced)) / max(60.0, self._owner_f0())
                # Şarkıcı sahibinden çok tizse bir/iki oktav aşağı, çok pesse bir oktav yukarı (yalnız oktav: tonu korur).
                pitch = -24 if ratio > 3.0 else -12 if ratio > 1.6 else 12 if ratio < 0.55 else 0
                print("Perde:", round(float(np.median(voiced))), "Hz şarkıcı, oran", round(ratio, 2), "→", pitch, flush=True)
        except Exception as e:  # noqa: BLE001
            print("Perde ölçülemedi:", e, flush=True)
        # Sahip "Daha iyi. Ama daha iyi olsun": şarkıcının ses dinamiği korunur (volume_envelope 0.3), hafif perde düzeltme
        # (autotune 0.35), çıkıştaki gürültü temizlenir.
        if style not in STYLES:
            try:
                style = _pick_style(y, sr, voiced)
            except Exception as e:  # noqa: BLE001
                print("Tarz seçilemedi:", e, flush=True)
                style = "dogal"
        st = STYLES[style]
        print("Tarz:", style, flush=True)
        c = st["conv"]
        conv = self._convert(vp, work, pitch, c["index_rate"], c["protect"], volume_envelope=c["volume_envelope"], f0_autotune=True,
                             f0_autotune_strength=c["f0_autotune_strength"])

        # Sahip 2026-12-15 ikinci kez "Sesim hala kısık": seviye artık ölçülen yüksekliğe (EBU R128) göre sabit: vokal
        # -14 LUFS, müzik VOCAL_OVER_MUSIC dB altında; vokal girince müzik ayrıca kısılır (sidechain), sonuç -11 LUFS.
        vproc, mfix, mixed = (os.path.join(work, n) for n in ("vokal_islem.wav", "muzik_ayar.wav", "karisim.wav"))
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", conv, "-af",
                        f"aresample=44100,highpass=f=80,{st['eq']},deesser=i=0.4,{st['comp']},{st['echo']},aformat=channel_layouts=stereo",
                        vproc], check=True)
        lv, lm = _lufs(vproc), _lufs(mp)
        over = float(os.environ.get("VOCAL_OVER_MUSIC", "3")) + st["over"]
        gv, gm = -14.0 - lv, -14.0 - over - lm
        print("Yükseklik: vokal", lv, "müzik", lm, "→ kazanç", round(gv, 1), round(gm, 1), "dB", flush=True)
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", mp, "-i", vproc, "-filter_complex",
                        f"[1:a]volume={gv:.2f}dB,asplit=2[v][sc];"
                        f"[0:a]aresample=44100,aformat=channel_layouts=stereo,volume={gm:.2f}dB[m0];"
                        "[m0][sc]sidechaincompress=threshold=0.06:ratio=2:attack=30:release=350[m];"
                        "[m][v]amix=inputs=2:duration=first:normalize=0", mixed], check=True)
        gf = -11.0 - _lufs(mixed)
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", mixed, "-af", f"volume={gf:.2f}dB,alimiter=limit=0.95:level=false",
                        "-ar", "44100", "-c:a", "libmp3lame", "-b:a", "256k", outp], check=True)
        return open(outp, "rb").read(), style


# Demucs ayrı imajda (Applio torch 2.11 ister; demucs 4.0.1 torch 2.5'le sorunsuz, dublajda doğrulanmış sürümler).
sep_image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("ffmpeg")
    .pip_install("torch==2.5.1", "torchaudio==2.5.1", extra_index_url="https://download.pytorch.org/whl/cu121")
    .pip_install("demucs==4.0.1", "soundfile==0.12.1", "numpy<2")
    .run_commands("python -c \"from demucs.pretrained import get_model; get_model('htdemucs'); get_model('htdemucs_ft')\"")
)


@app.cls(image=sep_image, gpu=GPU, scaledown_window=120, timeout=900, max_containers=1)
class Ayirici:
    @modal.method()
    def split(self, data: bytes) -> tuple:
        work = tempfile.mkdtemp(prefix="ayir_")
        src, inp = os.path.join(work, "sarki.bin"), os.path.join(work, "sarki.wav")
        open(src, "wb").write(data)
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", src, "-vn", "-ac", "2", "-ar", "44100", "-t", "600", inp], check=True)
        subprocess.run([sys.executable, "-m", "demucs", "--two-stems", "vocals", "-n", "htdemucs_ft", "--shifts", "2", "-d", "cuda", "-o", work, inp],
                       check=True)
        outs = []
        for stem in ("vocals", "no_vocals"):
            wav, flac = os.path.join(work, "htdemucs_ft", "sarki", stem + ".wav"), os.path.join(work, stem + ".flac")
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", wav, flac], check=True)
            outs.append(open(flac, "rb").read())
        return outs[0], outs[1]


@app.function(image=modal.Image.debian_slim(python_version="3.11"), timeout=1800)
def cover_job(data: bytes, style: str = "auto") -> dict:
    vocals, music = Ayirici().split.remote(data)
    mp3, chosen = Klon().cover.remote(vocals, music, style)
    return {"mp3": mp3, "style": chosen, "auto": style not in STYLES}


web_image = modal.Image.debian_slim(python_version="3.11").pip_install("fastapi[standard]==0.118.0")


# apex-klon-yedek (KLON_YEDEK_KEY): the Cloudflare yedek Worker's own key (sahip 2026-12-20, Render kapalıyken de "Sesimle çevir").
@app.function(image=web_image, volumes={"/data": vol},
              secrets=[modal.Secret.from_name("apex-heretic-key"), modal.Secret.from_name("apex-klon-yedek")],
              scaledown_window=120, timeout=900)
@modal.asgi_app()
def web():
    import hashlib

    from fastapi import FastAPI, HTTPException, Request, Response

    api = FastAPI()

    def auth(request: Request):
        import hmac
        got = request.headers.get("authorization", "").removeprefix("Bearer ").strip()
        wants = [w for w in (os.environ.get("HERETIC_API_KEY", ""), os.environ.get("KLON_YEDEK_KEY", "")) if w]
        if not got or not any(hmac.compare_digest(got, w) for w in wants):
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
        style = request.query_params.get("style", "auto")
        if style not in STYLES:
            style = "auto"
        call = await cover_job.spawn.aio(data, style)
        return {"id": call.object_id, "style": style}

    @api.post("/cover/cancel")
    async def cover_cancel(request: Request):
        """Sahip 2026-12-20 ("Sil ve durdur seçeneği yok"): uygulamada durdurulan iş GPU'da da durur."""
        auth(request)
        cid = request.query_params.get("id", "")
        if not cid.startswith("fc-"):
            raise HTTPException(400, "kimlik yok")
        try:
            await modal.FunctionCall.from_id(cid).cancel.aio()
        except Exception as e:  # noqa: BLE001
            print("İptal edilemedi:", e, flush=True)
            return {"ok": False}
        return {"ok": True}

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
        if isinstance(mp3, dict):   # tarzlı iş; eski işler düz MP3 döner
            return Response(mp3["mp3"], media_type="audio/mpeg",
                            headers={"x-apex-style": mp3.get("style", ""), "x-apex-style-auto": "1" if mp3.get("auto") else "0"})
        return Response(mp3, media_type="audio/mpeg")

    return api
