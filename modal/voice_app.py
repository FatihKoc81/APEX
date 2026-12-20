"""APEX Ses: sahibinin ses klonu, sahibin Modal hesabında GPU'da (sahip 2026-12-08: "Klonumuz bir defa kaydedilsin, oradan
üretsin" + "cevap hızlansın, kalite düşmesin"). Dublajdaki CPU yoluyla AYNI model ve aynı kod: Chatterbox Multilingual
(MIT) + media/chatterbox_worker.py (Worker, blend_speaker). Ses örneği bir kez POST /voice ile gelir (sahibinin kaydı +
ElevenLabs'ten saklanan parçalar) ve Modal Dict "apex-ses"te durur; her açılışta yeniden hazırlanır.
Soru yokken kapanır, en çok 1 GPU. Anahtar Heretic ile aynı Modal secret'ı (apex-heretic-key → HERETIC_API_KEY).
Kurulum: .github/workflows/voice-modal.yml."""
import base64
import hashlib
import os
import subprocess
import sys
import tempfile
import threading

import modal

app = modal.App("apex-ses")
store = modal.Dict.from_name("apex-ses", create_if_missing=True)

image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("ffmpeg")
    .uv_pip_install("torch==2.6.0", "torchaudio==2.6.0", "chatterbox-tts==0.1.7", "setuptools<81", "librosa",
                    "requests", "numpy", "fastapi[standard]==0.118.0")
    # Ağırlıklar imajın içinde: soğuk açılışta indirme yok, Volume ücreti yok.
    .run_commands("python -c \"from chatterbox.mtl_tts import ChatterboxMultilingualTTS as M; M.from_pretrained(device='cpu')\"")
    .add_local_file("media/chatterbox_worker.py", "/app/chatterbox_worker.py")
    .add_local_file("media/dub_clone.py", "/app/dub_clone.py")
    .add_local_file("media/dub_pipeline.py", "/app/dub_pipeline.py")
)


def version(rec: bytes, refs: list) -> str:
    h = hashlib.sha256(rec)
    for r in refs:
        h.update(hashlib.sha256(r).digest())
    return h.hexdigest()[:16]



def book_lines(text: str, sentence_gap: float = 0.35, para_gap: float = 0.9, max_len: int = 280):
    """Düzyazıyı [cümle, sessizlik] listesine çevirir; boş satır paragraf sonudur, uzun cümleler virgülde bölünür."""
    import re
    out = []
    for para in [p for p in text.replace("\r", "").split("\n\n") if p.strip()]:
        sents = [x.strip() for x in re.split(r"(?<=[.!?…])\s+", " ".join(para.split())) if x.strip()]
        pieces = []
        for x in sents:
            while len(x) > max_len:
                cut = x.rfind(", ", 0, max_len)
                cut = cut + 1 if cut > 40 else max_len
                pieces.append(x[:cut].strip()); x = x[cut:].strip()
            if x:
                pieces.append(x)
        for i, x in enumerate(pieces):
            out.append([x, para_gap if i == len(pieces) - 1 else sentence_gap])
    return out or [[" ".join(text.split()), sentence_gap]]


def poem_lines(text: str, line_gap: float = 0.8, stanza_gap: float = 1.6):
    """Şiiri [dize, ardından sessizlik] listesine çevirir; boş satır kıta sonudur."""
    out = []
    for stanza in [s for s in text.replace("\r", "").split("\n\n") if s.strip()]:
        lines = [" ".join(l.split()) for l in stanza.split("\n") if l.strip()]
        for i, l in enumerate(lines):
            out.append([l, stanza_gap if i == len(lines) - 1 else line_gap])
    return out or [[" ".join(text.split()), line_gap]]

@app.cls(image=image, gpu=os.environ.get("APEX_VOICE_GPU", "L4"), scaledown_window=300, timeout=900, max_containers=1,
         secrets=[modal.Secret.from_name("apex-heretic-key"), modal.Secret.from_name("apex-klon-yedek")])
class VoiceGen:
    @modal.enter()
    def load(self):
        sys.path.insert(0, "/app")
        os.chdir("/app")
        import librosa
        import chatterbox_worker as cw
        from chatterbox.mtl_tts import ChatterboxMultilingualTTS

        self.work = tempfile.mkdtemp(prefix="ses_")
        model = ChatterboxMultilingualTTS.from_pretrained(device="cuda")
        self.worker = cw.Worker(model, lambda p, r: librosa.load(p, sr=r, mono=True)[0], cw.split_for_chatterbox, self.work)
        self.lock = threading.Lock()
        self.ver, self.extra, self.files, self.ready = "", 0, [], set()
        try:
            rec, refs = store.get("rec"), store.get("refs") or []
            if rec:
                self.prepare(rec, refs)
        except Exception as e:  # noqa: BLE001
            print("Kayıtlı ses hazırlanamadı:", str(e)[:200], flush=True)

    def prepare(self, rec: bytes, refs: list):
        rp = os.path.join(self.work, "kayit.bin")
        open(rp, "wb").write(rec)
        wav = os.path.join(self.work, "kayit.wav")
        # Dublajdaki assign_self_voice ile aynı: ilk 30 sn, mono 22.05 kHz.
        subprocess.run(["ffmpeg", "-y", "-t", "30", "-i", rp, "-vn", "-ac", "1", "-ar", "22050", "-c:a", "pcm_s16le", wav],
                       check=True, capture_output=True)
        extra = []
        for i, r in enumerate(refs):
            p = os.path.join(self.work, "ek_%d.mp3" % i)
            open(p, "wb").write(r)
            extra.append(p)
        with self.lock:
            reply = self.worker.handle({"op": "ref", "id": "self", "wavs": [wav], "extra": extra})
            self.files, self.ready = [wav] + extra, {"self"}
        self.ver, self.extra = version(rec, refs), reply.get("extra", 0)

    def voice_for(self, ref: int) -> str:
        """Ton eşleşmesi (sahip 2026-12-08): dublaj videoya en uygun kaydı seçer; tını o kayıttan, imza hepsinin karışımı."""
        if not ref or ref >= len(self.files):
            return "self"
        key = "p%d" % ref
        if key not in self.ready:
            wav = os.path.join(self.work, "istem_%d.wav" % ref)
            subprocess.run(["ffmpeg", "-y", "-t", "30", "-i", self.files[ref], "-vn", "-ac", "1", "-ar", "22050",
                            "-c:a", "pcm_s16le", wav], check=True, capture_output=True)
            rest = [p for i, p in enumerate(self.files) if i != ref]
            self.worker.handle({"op": "ref", "id": key, "wavs": [wav], "extra": rest})
            self.ready.add(key)
        return key

    def speak(self, text: str, fmt: str, ref: int = 0, style: str = "") -> bytes:
        dst = os.path.join(self.work, "cikti.wav")
        msg = {"op": "speak", "text": text, "dst": dst}
        if style == "siir":
            # Şiir okuma: dize dize, dize sonu 0.8 sn, kıta sonu 1.6 sn; daha duygulu (exaggeration) ve daha ağır (düşük cfg).
            msg["lines"] = poem_lines(text)
            msg["style"] = {"exaggeration": 0.8, "cfg_weight": 0.3, "temperature": 0.75}
        elif style == "kitap":
            # Sesli kitap: cümle cümle, cümle sonu 0.35 sn, paragraf sonu 0.9 sn; anlatıcı tonu (orta duygu, sakin hız).
            msg["lines"] = book_lines(text)
            msg["style"] = {"exaggeration": 0.55, "cfg_weight": 0.4, "temperature": 0.75}
        with self.lock:
            try:
                vid = self.voice_for(ref)
            except Exception as e:  # noqa: BLE001
                print("Ton örneği hazırlanamadı:", str(e)[:200], flush=True)
                vid = "self"
            msg["id"] = vid
            self.worker.handle(msg)
        tempo = ["-af", "atempo=0.92"] if style == "siir" else []
        if fmt == "wav":
            if not tempo:
                return open(dst, "rb").read()
            out = subprocess.run(["ffmpeg", "-y", "-i", dst, *tempo, "-f", "wav", "-"], check=True, capture_output=True)
            return out.stdout
        out = subprocess.run(["ffmpeg", "-y", "-i", dst, *tempo, "-ac", "1", "-ar", "24000", "-b:a", "128k", "-f", "mp3", "-"],
                             check=True, capture_output=True)
        return out.stdout

    @modal.asgi_app()
    def web(self):
        from fastapi import FastAPI, HTTPException, Request, Response

        api = FastAPI()

        def auth(request: Request):
            # KLON_YEDEK_KEY: Cloudflare yedek Worker'ı (sahip 2026-12-20, Render kapalıyken şiir okuma).
            import hmac
            got = request.headers.get("authorization", "").removeprefix("Bearer ").strip()
            wants = [w for w in (os.environ.get("HERETIC_API_KEY", ""), os.environ.get("KLON_YEDEK_KEY", "")) if w]
            if not got or not any(hmac.compare_digest(got, w) for w in wants):
                raise HTTPException(401, "yetkisiz")

        @api.get("/health")
        def health():
            return {"ok": True, "voice": bool(self.ver), "version": self.ver, "extra": self.extra}

        @api.post("/voice")
        async def voice(request: Request):
            auth(request)
            b = await request.json()
            rec = base64.b64decode(b.get("recording") or "")
            refs = [base64.b64decode(x) for x in (b.get("refs") or [])][:16]
            if len(rec) < 4096:
                raise HTTPException(400, "kayıt yok")
            self.prepare(rec, refs)
            store["rec"], store["refs"] = rec, refs
            return {"ok": True, "version": self.ver, "extra": self.extra}

        @api.post("/speak")
        async def speak(request: Request):
            auth(request)
            b = await request.json()
            style = b.get("style") if b.get("style") in ("siir", "kitap") else ""
            raw = str(b.get("text") or "")[:1500]
            text = raw.strip() if style else " ".join(raw.split())   # şiirde satır sonları korunur
            if not text:
                raise HTTPException(400, "metin yok")
            if not self.ver:
                raise HTTPException(409, "ses kaydı yok")
            fmt = "wav" if b.get("format") == "wav" else "mp3"
            ref = b.get("ref") if isinstance(b.get("ref"), int) and b.get("ref") > 0 else 0
            data = self.speak(text, fmt, ref, style)
            return Response(data, media_type="audio/wav" if fmt == "wav" else "audio/mpeg",
                            headers={"x-apex-voice-version": self.ver})

        return api
