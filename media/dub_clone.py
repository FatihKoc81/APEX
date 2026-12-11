"""Oyuncunun kendi sesiyle Türkçe dublaj (GPU: Kaggle / Colab).

Akış: kaynak → Demucs ile konuşma / arka plan ayrımı → konuşmanın yazıya dökülmesi
→ konuşmacı gruplama (ses imzası) → Türkçe çeviri → her konuşmacının kendi sesiyle
Türkçe seslendirme (ses klonu) → zamanlama → isteğe bağlı yüz değişimi
→ arka plan + Türkçe konuşma + "Yapay zekâ ile dublajlandı" etiketi.

Ses motoru (`--voice-engine`, ortamda DUB_VOICE_ENGINE):
  chatterbox (varsayılan): Resemble AI Chatterbox Multilingual, MIT lisansı (ticari kullanım serbest),
      ayrı sanal ortamda `chatterbox_worker.py` ile çalışır; çıktıda duyulmaz yapay zekâ filigranı var.
  xtts: Coqui XTTS-v2, Coqui Public Model License, YALNIZCA ticari olmayan kullanım.
İzin: Yalnızca hakkına sahip olduğun ve sesi kopyalanan kişilerin izin verdiği videolar
(`--izinli` olmadan çalışmaz). Üretilen videolar yapay zekâ etiketi taşır; yayımlarken
platformun "yapay zekâ ile oluşturuldu/değiştirildi" seçeneğini de işaretle.
"""
import argparse
import json
import os
import re
import subprocess
import sys
import wave
from pathlib import Path

import dub_pipeline as dp

SPEAKER_THRESHOLD = float(os.environ.get("DUB_SPEAKER_THRESHOLD", "0.75"))
MIN_EMBED_SECONDS = 1.0
XTTS_CHAR_LIMIT = 200


# ---------------------------------------------------------------- saf yardımcılar (testli)
def split_text(text, limit=XTTS_CHAR_LIMIT):
    """XTTS'in Türkçe karakter sınırı için metni cümle / virgül / kelime sınırından böler."""
    text = " ".join(text.split())
    if len(text) <= limit:
        return [text] if text else []
    parts = re.split(r"(?<=[.!?…;])\s+", text)
    out = []
    for p in parts:
        while len(p) > limit:
            cut = max(p.rfind(", ", 0, limit), p.rfind(" ", 0, limit))
            cut = cut if cut > 0 else limit
            out.append(p[:cut].strip(" ,"))
            p = p[cut:].strip(" ,")
        if out and len(out[-1]) + 1 + len(p) <= limit:
            out[-1] = out[-1] + " " + p
        elif p:
            out.append(p)
    return out


def cluster_speakers(embeddings, threshold=SPEAKER_THRESHOLD):
    """Ses imzalarını kosinüs benzerliğiyle gruplar. None (çok kısa parça) öncekine katılır."""
    import numpy as np

    labels, cents = [], []
    for e in embeddings:
        if e is None:
            labels.append(labels[-1] if labels else 0)
            continue
        e = np.asarray(e, dtype=float).ravel()
        e = e / (np.linalg.norm(e) or 1.0)
        sims = [float(c @ e / (np.linalg.norm(c) or 1.0)) for c in cents]
        if sims and max(sims) >= threshold:
            k = int(np.argmax(sims))
            cents[k] = cents[k] + e
        else:
            k = len(cents)
            cents.append(e)
        labels.append(k)
    return labels


def pick_references(segments, speaker, min_len=1.5, max_total=24.0):
    """Konuşmacının en uzun, temiz parçalarından toplam ~max_total sn örnek seçer."""
    mine = [i for i, s in enumerate(segments) if s.speaker == speaker]
    good = [i for i in mine if segments[i].end - segments[i].start >= min_len] or mine
    good.sort(key=lambda i: segments[i].end - segments[i].start, reverse=True)
    out, total = [], 0.0
    for i in good:
        if total >= max_total:
            break
        out.append(i)
        total += segments[i].end - segments[i].start
    return sorted(out)


def require_consent(flag):
    if not flag:
        raise SystemExit(
            "Ses klonu için --izinli gerekli: videonun haklarına sahip olduğunu ve sesi "
            "kopyalanan kişilerin izin verdiğini onayla.")


# ---------------------------------------------------------------- ses ayrımı
def separate(video, workdir):
    workdir.mkdir(parents=True, exist_ok=True)
    mixwav = workdir / "mix44k.wav"
    dp.run(["ffmpeg", "-y", "-i", str(video), "-vn", "-ac", "2", "-ar", "44100",
            "-c:a", "pcm_s16le", str(mixwav)])
    dp.run([sys.executable, "-m", "demucs", "--two-stems", "vocals", "-n", "htdemucs",
            "-o", str(workdir), str(mixwav)])
    stem = workdir / "htdemucs" / mixwav.stem
    return stem / "vocals.wav", stem / "no_vocals.wav"


def cut(src, dst, start, end, rate=22050):
    dp.run(["ffmpeg", "-y", "-ss", "%.3f" % start, "-to", "%.3f" % end, "-i", str(src),
            "-ac", "1", "-ar", str(rate), "-c:a", "pcm_s16le", str(dst)])
    return dst


# ---------------------------------------------------------------- Chatterbox ses klonu (MIT)
class ChatterboxVoices:
    """chatterbox_worker.py'yi kendi sanal ortamında başlatır ve satır satır JSON ile konuşur.
    XttsVoices ile aynı arayüz: signature(), embed(), latents, speak()."""
    name = "chatterbox_multilingual"
    blends = True

    def __init__(self, python_bin, workdir, worker=None, popen=subprocess.Popen):
        import numpy as np

        self.np = np
        worker = worker or str(Path(__file__).resolve().with_name("chatterbox_worker.py"))
        Path(workdir).mkdir(parents=True, exist_ok=True)
        self.proc = popen([python_bin, worker, "--workdir", str(workdir)], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, text=True, bufsize=1,
                          cwd=str(Path(worker).resolve().parent))
        self.latents = {}
        ready = self._read()
        if not ready.get("ready"):
            raise RuntimeError("Chatterbox başlatılamadı: %s" % ready.get("error", "bilinmiyor"))

    def _read(self):
        for line in self.proc.stdout:
            if line.startswith("@@"):
                return json.loads(line[2:])
        raise RuntimeError("Chatterbox işçisi kapandı (çıkış kodu %s)" % self.proc.poll())

    def ask(self, **msg):
        self.proc.stdin.write(json.dumps(msg, ensure_ascii=False) + "\n")
        self.proc.stdin.flush()
        reply = self._read()
        if not reply.get("ok"):
            raise RuntimeError("Chatterbox: %s" % reply.get("error", "hata"))
        return reply

    def signature(self, wav_path):
        return self.np.asarray(self.ask(op="sig", wav=str(wav_path))["vec"], dtype=self.np.float32)

    def embed(self, wav_paths, extra=()):
        ref_id = str(len(self.latents))
        r = self.ask(op="ref", id=ref_id, wavs=[str(p) for p in wav_paths], extra=[str(p) for p in extra])
        if extra:
            print("    Ek ses parçası: %s/%d kullanıldı" % (r.get("extra", 0), len(extra)), flush=True)
        return ref_id

    def speak(self, text, dst, speaker):
        self.ask(op="speak", id=self.latents[speaker], text=text, dst=str(dst))

    def close(self):
        try:
            self.proc.stdin.close()
            self.proc.wait(timeout=30)
        except Exception:
            self.proc.kill()


class RemoteVoices:
    """APEX Ses (sahip 2026-12-08): sahibinin klonu Modal GPU'da, sunucudaki bağlantıyla (…/dub/voice/<anahtar>/speak).
    Aynı model, aynı kayıt ve ElevenLabs parçaları sunucuda; burada yalnız satırlar istenir. Tek konuşmacı (kendi ses)."""
    name = "chatterbox_multilingual_gpu"
    blends = True

    def __init__(self, url, post=None, attempts=3):
        self.url = url.rstrip("/") + "/speak"
        self.post = post or (lambda u, body: dp.requests.post(u, json=body, timeout=200))
        self.attempts = attempts
        self.latents = {}
        self.prompt = 0   # sunucudaki sıra: 0 = asıl kayıt; ton eşleşmesi başka kaydı seçebilir

    def embed(self, wav_paths, extra=()):
        return "self"   # ses örneği sunucuda; buradaki dosyalar gönderilmez

    def speak(self, text, dst, speaker):
        err = None
        for _ in range(self.attempts):
            try:
                r = self.post(self.url, {"text": text, "ref": self.prompt} if self.prompt else {"text": text})
                if r.status_code == 200 and len(r.content) > 44:
                    Path(dst).write_bytes(r.content)
                    return
                err = "HTTP %s" % r.status_code
            except Exception as e:  # noqa: BLE001
                err = str(e)[:200]
        raise RuntimeError("APEX Ses satırı üretemedi: %s" % err)


def voice_engine(value=None, env=os.environ):
    v = (value or env.get("DUB_VOICE_ENGINE") or "chatterbox").strip().lower()
    if v not in ("chatterbox", "xtts"):
        raise ValueError("Ses motoru chatterbox veya xtts olmalı.")
    return v


# ---------------------------------------------------------------- XTTS ses klonu
class XttsVoices:
    name = "xtts_v2"

    def __init__(self, device=None):
        import torch
        from TTS.api import TTS

        self.torch = torch
        device = device or ("cuda" if torch.cuda.is_available() else "cpu")
        self.model = TTS("tts_models/multilingual/multi-dataset/xtts_v2").to(device) \
            .synthesizer.tts_model
        self.latents = {}

    def embed(self, wav_paths):
        gpt, spk = self.model.get_conditioning_latents(audio_path=[str(p) for p in wav_paths])
        return gpt, spk

    def signature(self, wav_path):
        _, spk = self.embed([wav_path])
        return spk.detach().float().cpu().numpy().ravel()

    def speak(self, text, dst, speaker):
        import numpy as np

        gpt, spk = self.latents[speaker]
        audio = []
        for chunk in split_text(text):
            with self.torch.inference_mode():
                out = self.model.inference(chunk, "tr", gpt, spk, temperature=0.7,
                                           enable_text_splitting=False)
            audio.append(np.asarray(out["wav"], dtype=np.float32))
            audio.append(np.zeros(int(24000 * 0.12), dtype=np.float32))
        pcm = (np.clip(np.concatenate(audio), -1, 1) * 32767).astype("<i2")
        with wave.open(str(dst), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(24000)
            w.writeframes(pcm.tobytes())


def assign_speakers(segments, vocals, voices, workdir):
    Path(workdir).mkdir(parents=True, exist_ok=True)  # ffmpeg olmayan klasöre yazamaz (Kaggle, çıkış 254)
    sigs = []
    for i, s in enumerate(segments):
        if s.end - s.start < MIN_EMBED_SECONDS:
            sigs.append(None)
            continue
        sigs.append(voices.signature(cut(vocals, workdir / ("sig_%04d.wav" % i), s.start, s.end)))
    for s, k in zip(segments, cluster_speakers(sigs)):
        s.speaker = k
    for k in sorted({s.speaker for s in segments}):
        refs = [cut(vocals, workdir / ("ref_%d_%04d.wav" % (k, i)),
                    segments[i].start, segments[i].end)
                for i in pick_references(segments, k)]
        voices.latents[k] = voices.embed(refs)
    return len(voices.latents)


def assign_self_voice(segments, voice_ref, voices, workdir, max_seconds=30.0, extra=(), match_wav=None):
    """Sahibinin ses örneği: tüm satırlar tek konuşmacı (0), onun sesiyle (sahip 2026-12-03).
    extra: sahibinin diğer kayıtları (uygulamadan eklenenler, ElevenLabs örnekleri ve sonuçları); konuşmacı imzasını güçlendirir.
    match_wav: videonun konuşması (16 kHz); verilirse söyleyişi ona en yakın kayıt tını örneği olur (voice_match, sahip 2026-12-08)."""
    Path(workdir).mkdir(parents=True, exist_ok=True)
    extra = [p for p in extra if Path(p).exists()]
    cands = [voice_ref] + extra
    best = 0
    if match_wav and extra:
        try:
            best = match_voice(cands, match_wav, segments, Path(workdir))
        except Exception as e:  # noqa: BLE001
            print("UYARI: ton eşleştirilemedi: %s" % str(e)[:200], flush=True)
    ref = Path(workdir) / "self_voice.wav"
    dp.run(["ffmpeg", "-y", "-t", "%.1f" % max_seconds, "-i", str(cands[best]), "-vn",
            "-ac", "1", "-ar", "22050", "-c:a", "pcm_s16le", str(ref)])
    for s in segments:
        s.speaker = 0
    rest = [p for i, p in enumerate(cands) if i != best]
    if hasattr(voices, "prompt"):
        stem = Path(cands[best]).stem
        voices.prompt = int(stem) if best and stem.isdigit() else best
    voices.latents[0] = voices.embed([ref], extra=rest) if rest and getattr(voices, "blends", False) else \
        voices.embed([ref] + rest)
    return 1


def match_voice(cands, match_wav, segments, workdir):
    """Videodaki konuşmaya söyleyişi en yakın kaydın sırası (0 = asıl kayıt)."""
    import voice_match as vm
    x = dp.read_wav16k(match_wav)
    if x is None:
        return 0
    source = vm.features(vm.speech_of(x, segments))
    feats = []
    for i, p in enumerate(cands):
        w = workdir / ("aday_%d.wav" % i)
        try:
            dp.run(["ffmpeg", "-y", "-t", "90", "-i", str(p), "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", str(w)])
            y = dp.read_wav16k(w)
            feats.append(vm.features(y) if y is not None else None)
        except Exception:  # noqa: BLE001
            feats.append(None)
    best = vm.pick(source, feats)
    print("    Ton eşleşmesi: %d kayıttan %d. seçildi (video: %s)" % (len(cands), best,
          {k: round(v, 2) for k, v in (source or {}).items()}), flush=True)
    return best


# Sahip 2026-12-08: "ben yalnız en çok konuşanı, baş karakteri seslendiriyorum; bundan sonra hep böyle".
# Kendi sesli dublajda yalnız baş karakterin satırları sahibinin sesine geçer; Türkçe videoda diğer oyuncular orijinal
# sesleriyle kalır, çevrilen videoda kendi (ayrı) Türkçe dublaj sesleriyle konuşur.
OTHER_VOICES = ["tr-TR-AhmetNeural", "tr-TR-EmelNeural"]


def spectral_signature(x, rate=16000):
    """Ses klonu modeli yokken kaba konuşmacı imzası: ortalaması çıkarılmış log mel-benzeri bantlar."""
    import numpy as np
    x = np.asarray(x, dtype=float)
    if len(x) < rate // 2:
        return None
    frame = 1024
    n = len(x) // frame
    spec = np.abs(np.fft.rfft(x[:n * frame].reshape(n, frame) * np.hanning(frame), axis=1)) ** 2
    energy = spec.sum(axis=1)
    spec = spec[energy > np.percentile(energy, 40)] if n > 4 else spec
    freqs = np.fft.rfftfreq(frame, 1.0 / rate)
    edges = np.geomspace(100, 5000, 17)
    bands = np.array([spec[:, (freqs >= a) & (freqs < b)].mean() for a, b in zip(edges[:-1], edges[1:])])
    v = np.log(bands + 1e-9)
    return v - v.mean()


def _main_from_labels(segments, labels):
    talk = {}
    for s, k in zip(segments, labels):
        talk[k] = talk.get(k, 0.0) + (s.end - s.start)
    main = max(talk, key=talk.get)
    return {i for i, k in enumerate(labels) if k == main}, len(talk)


def main_speaker_lines(segments, vocals, voices, workdir, key=None):
    """Baş karakterin (en çok konuşan) satır sıraları. Ayrılamazsa None (o zaman tüm satırlar, eski davranış)."""
    workdir = Path(workdir)
    workdir.mkdir(parents=True, exist_ok=True)
    key = key if key is not None else os.environ.get("ELEVENLABS_API_KEY", "").strip()
    if key:
        try:
            sys.path.insert(0, str(Path(__file__).resolve().parent / "scripts"))
            import eleven_self as es
            turns = es.diarize_eleven(vocals, key)
            _, segs, talk = es.main_speaker(turns)
            if segs:
                main = set()
                for i, s in enumerate(segments):
                    ov = sum(max(0.0, min(b, s.end) - max(a, s.start)) for a, b in segs)
                    if ov >= 0.5 * max(s.end - s.start, 0.01):
                        main.add(i)
                if main:
                    print("    Baş karakter (ElevenLabs ayrımı, %d konuşmacı): %d/%d satır senin sesinle"
                          % (len(talk), len(main), len(segments)), flush=True)
                    return main
        except Exception as e:  # noqa: BLE001
            print("    ElevenLabs konuşmacı ayrımı olmadı (%s); yerel ayrım." % str(e)[:120], flush=True)
    try:
        sigs = []
        if hasattr(voices, "signature"):
            for i, s in enumerate(segments):
                sigs.append(None if s.end - s.start < MIN_EMBED_SECONDS else
                            voices.signature(cut(vocals, workdir / ("sig_%04d.wav" % i), s.start, s.end)))
            labels = cluster_speakers(sigs)
        else:
            w = dp.extract_wav(vocals, workdir / "ayrim16k.wav")
            x = dp.read_wav16k(w)
            for s in segments:
                sigs.append(spectral_signature(x[int(s.start * 16000):int(s.end * 16000)]) if x is not None else None)
            labels = cluster_speakers(sigs, threshold=0.9)
        main, n = _main_from_labels(segments, labels)
        print("    Baş karakter (yerel ayrım, %d konuşmacı): %d/%d satır senin sesinle" % (n, len(main), len(segments)),
              flush=True)
        return main
    except Exception as e:  # noqa: BLE001
        print("UYARI: konuşmacılar ayrılamadı, tüm satırlar senin sesinle: %s" % str(e)[:200], flush=True)
        return None


def keep_others(video, background, segments, dst):
    """Türkçe videoda arka plan: baş karakterin konuşması dışında ORİJİNAL ses (diğer oyuncular, müzik, efekt aynen),
    onun konuştuğu yerde yalnız konuşmasız iz (Demucs)."""
    sys.path.insert(0, str(Path(__file__).resolve().parent / "scripts"))
    import eleven_self as es
    import numpy as np
    import wave
    rate = 48000
    a = es._pcm(video, rate)
    n = len(a)
    m = es._pcm(background, rate)[:n] if background else np.zeros_like(a)
    if len(m) < n:
        m = np.pad(m, ((0, n - len(m)), (0, 0)))
    g = es.speech_gate([(s.start, s.end) for s in segments], n, rate)[:, None]
    y = np.clip((1 - g) * a + g * m, -1, 1)
    with wave.open(str(dst), "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes((y * 32767).astype("<i2").tobytes())
    return Path(dst)


def load_turns(path):
    """Baş karakterin konuştuğu aralıklar: dublaj.json'daki "main_turns" ya da düz liste. Yoksa None."""
    if not path:
        return None
    try:
        data = json.loads(Path(path).read_text(encoding="utf-8"))
    except Exception:
        return None
    if isinstance(data, dict):
        data = data.get("main_turns")
    return [(float(a), float(b)) for a, b in data] if data else None


def swap_face(face_swap, video, face, work, turns):
    """Önce sahibin Modal GPU'su (dakikalar), olmazsa runner/Kaggle'da yerel (CPU'da saatler; sahip 2026-12-11:
    "Bi saat oldu ama."). DUB_FACE_GPU=0 Modal'ı atlar."""
    if os.environ.get("MODAL_TOKEN_ID") and os.environ.get("DUB_FACE_GPU", "1") != "0":
        try:
            return face_swap.swap_remote(video, face, work / "faceswap.mp4", turns=turns)
        except Exception as e:
            print("UYARI: Modal GPU'da yüz değişmedi, yerelde deneniyor: %s" % dp.redact(str(e))[:300], flush=True)
    return face_swap.swap_video(video, face, work / "faceswap.mp4", work, turns=turns)


def face_only(a, video, out, work):
    """Ses ElevenLabs'te sahibinin sesine çevrildi; burada yalnız yüz değişir."""
    import shutil
    work.mkdir(parents=True, exist_ok=True)
    picture, swapped = video, False
    if a.face:
        print("Yüz değiştiriliyor (InsightFace)…", flush=True)
        try:
            import face_swap
            picture, swapped = swap_face(face_swap, video, a.face, work, load_turns(a.main_turns)), True
        except Exception as e:
            print("UYARI: yüz değiştirilemedi: %s" % dp.redact(str(e))[:400], flush=True)
            (out / "uyari.txt").write_text("Yüz değiştirilemedi: %s" % str(e)[:400], encoding="utf-8")
    final = out / "video_dublaj.mp4"
    dp.run(["ffmpeg", "-y", "-i", str(picture), "-i", str(video), "-map", "0:v", "-map", "1:a?", "-vf", dp.SCALE_720]
           + dp.VIDEO_720 + ["-c:a", "aac", "-b:a", "160k", "-shortest", str(final)])
    (out / "dublaj_tr.srt").write_text("", encoding="utf-8")
    (out / "dublaj.json").write_text(json.dumps({
        "ai_generated": True, "voice_clone": "elevenlabs_sts", "self_voice": True, "face_swap": swapped},
        ensure_ascii=False), encoding="utf-8")
    print(json.dumps({"video": str(final), "face_swap": swapped}, ensure_ascii=False))


# ---------------------------------------------------------------- giriş
def main(argv=None):
    ap = argparse.ArgumentParser(description="Oyuncunun kendi sesiyle Türkçe dublaj.")
    ap.add_argument("source")
    ap.add_argument("--izinli", action="store_true",
                    help="Videonun haklarına sahibim ve ses sahipleri izin verdi")
    ap.add_argument("--source-lang", default="")
    ap.add_argument("--whisper-model", default="medium")
    ap.add_argument("--burn-subtitles", action="store_true")
    ap.add_argument("--voice-engine", default="", help="chatterbox (MIT, varsayılan) veya xtts (ticari değil)")
    ap.add_argument("--chatterbox-python", default=sys.executable)
    ap.add_argument("--voice-ref", default="", help="Sahibinin ses örneği: tüm satırlar bu sesle")
    ap.add_argument("--voice-remote", default="", help="APEX Ses bağlantısı (…/dub/voice/<anahtar>): satırlar GPU'da sahibinin sesiyle")
    ap.add_argument("--voice-extra", action="append", default=[],
                    help="Sahibinin diğer kayıtları (kütüphane, ElevenLabs), birden çok verilebilir; ad sunucudaki sıra (1.bin …)")
    ap.add_argument("--face", default="", help="Sahibinin yüz fotoğrafı: videodaki yüzler bununla değişir")
    ap.add_argument("--main-turns", default="", help="Baş karakterin konuştuğu aralıklar (eleven_self dublaj.json)")
    ap.add_argument("--face-only", action="store_true", help="Ses hazır (ElevenLabs): yalnız yüz değişir")
    a = ap.parse_args(argv)
    require_consent(a.izinli)
    engine = voice_engine(a.voice_engine)

    out = dp.OUT
    out.mkdir(parents=True, exist_ok=True)
    work = out / "clone"
    video = dp.fetch_source(a.source)
    total = dp.media_duration(video)
    if total > dp.MAX_SECONDS:
        raise RuntimeError("Video %.0f sn; sınır %.0f sn (DUB_MAX_SECONDS)." % (total, dp.MAX_SECONDS))
    if not dp.has_audio(video):
        raise RuntimeError("Kaynak videoda ses yok.")
    if a.face_only:
        return face_only(a, video, out, work)

    print("1/5 Konuşma ve arka plan ayrılıyor (Demucs)…", flush=True)
    vocals, background = separate(video, work)
    print("2/5 Yazıya dökülüyor (Whisper %s)…" % a.whisper_model, flush=True)
    segments, lang = dp.transcribe(dp.extract_wav(vocals, work / "vocals16k.wav"),
                                   a.whisper_model, a.source_lang)
    if not segments:
        raise RuntimeError("Videoda konuşma algılanmadı.")
    segments = dp.merge_short(segments)

    # Çeviri konuşmacı ayrımından önce: yerel dil modeli GPU'yu boşaltsın, sonra ses klonu yüklensin.
    print("3/5 Türkçeye çevriliyor…", flush=True)
    if lang == "tr":
        for s in segments:
            s.tr = s.text
    else:
        dp.translate_any(segments, lang)

    print("4/5 Konuşmacılar ayrılıyor, ses örnekleri alınıyor (%s)…" % engine, flush=True)
    if a.voice_remote and a.voice_ref:
        voices = RemoteVoices(a.voice_remote)
    else:
        voices = ChatterboxVoices(a.chatterbox_python, work / "chatterbox") if engine == "chatterbox" else XttsVoices()
    main_lines = None
    if a.voice_ref:
        main_lines = main_speaker_lines(segments, vocals, voices, work / "ayrim")
        n_speakers = assign_self_voice(segments, a.voice_ref, voices, work / "refs", extra=a.voice_extra,
                                       match_wav=work / "vocals16k.wav")
    else:
        n_speakers = assign_speakers(segments, vocals, voices, work / "refs")
    print("    %d parça, %d konuşmacı, dil: %s" % (len(segments), n_speakers, lang), flush=True)

    voiced = segments
    if main_lines is not None:
        for i, s in enumerate(segments):
            if i not in main_lines:
                s.speaker = 1
        if lang == "tr":
            voiced = [s for i, s in enumerate(segments) if i in main_lines]
            background = keep_others(video, background, voiced, work / "diger_oyuncular.wav")

    def speak(text, dst, spk):
        if spk == 0:
            voices.speak(text, dst, 0)
        else:
            dp.tts_edge(text, dst, OTHER_VOICES[0])

    print("5/5 Türkçe seslendiriliyor (baş karakter senin sesinle)…" if main_lines is not None
          else "5/5 Oyuncuların sesiyle Türkçe seslendiriliyor…", flush=True)
    track, places, durs = dp.voice_track(
        voiced, total, speak if main_lines is not None else (lambda text, dst, spk: voices.speak(text, dst, spk)), None,
        work / "tts", voice_of=lambda s: s.speaker, ext="wav")
    if hasattr(voices, "close"):
        voices.close()
    srt = dp.write_srt(voiced, places, durs, out / "dublaj_tr.srt")

    picture = video
    face_swapped = False
    if a.face:
        print("    Yüz değiştiriliyor (InsightFace)…", flush=True)
        try:
            import face_swap
            turns = [(segments[i].start, segments[i].end) for i in sorted(main_lines)] if main_lines else None
            picture = swap_face(face_swap, video, a.face, work, turns)
            face_swapped = True
        except Exception as e:
            print("UYARI: yüz değiştirilemedi, orijinal yüz kalıyor: %s" % dp.redact(str(e))[:400], flush=True)
            (out / "uyari.txt").write_text("Yüz değiştirilemedi: %s" % str(e)[:400], encoding="utf-8")

    final = dp.mix(picture, track, srt, out / "video_dublaj.mp4", burn=a.burn_subtitles,
                   background=background, label=dp.AI_LABEL)
    (out / "dublaj.json").write_text(json.dumps({
        "ai_generated": True, "voice_clone": voices.name,
        "translator": "kaynak Türkçe" if lang == "tr" else dp.TRANSLATOR_NAMES.get(dp.TRANSLATOR_USED, dp.TRANSLATOR_USED),
        "self_voice": bool(a.voice_ref), "face_swap": face_swapped,
        "only_main_speaker": main_lines is not None,
        "source_language": lang, "speakers": n_speakers, "seconds": round(total, 1),
        "lines": [{"start": round(p, 2), "speaker": s.speaker, "src": s.text, "tr": s.tr}
                  for s, p in zip(segments, places)],
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"video": str(final), "speakers": n_speakers},
                     ensure_ascii=False))


if __name__ == "__main__":
    main()
