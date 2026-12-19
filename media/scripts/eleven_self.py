#!/usr/bin/env python3
"""Videoyu sahibinin ElevenLabs'teki kendi sesiyle yeniden seslendirir (sahip 2026-12-03: "ElevenLabs'te ses kaydım var,
onu al; önce onu dene, kredi bitince Kaggle ile devam et").

  python scripts/eleven_self.py convert <video|https://…> --out kout/output [--source-lang en]
      Türkçe değilse önce ElevenLabs Dubbing ile Türkçeye çevirir, sonra konuşmayı Speech-to-Speech ile sahibinin sesine
      çevirir (arka plan orijinalden kısık). Kredi/anahtar/hata → 3 ile çıkar, iş akışı Kaggle'a geçer.
  python scripts/eleven_self.py sample <dosya>
      Sahibinin ElevenLabs sesinin kayıt örneğini indirir (Kaggle ses klonu bunu kullanır).

Ses: ELEVENLABS_VOICE_ID, yoksa hesaptaki ilk kendi sesi (cloned / professional). Anahtar ELEVENLABS_API_KEY.
"""
import argparse
import json
import os
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import eleven_dub as ed  # noqa: E402

FALLBACK = 3
OWN = ("cloned", "professional", "generated")
STS_MODEL = os.environ.get("ELEVENLABS_STS_MODEL", "eleven_multilingual_sts_v2")
CHUNK_SECONDS = 240
# dub_pipeline.SCALE_720 / VIDEO_720 ile aynı (sahip 2026-12-08: dublajlar standart 720p).
SCALE_720 = r"scale=w=if(gt(iw\,ih)\,-2\,min(720\,iw)):h=if(gt(iw\,ih)\,min(720\,ih)\,-2)"
VIDEO_720 = ["-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p", "-movflags", "+faststart"]


def key():
    return os.environ.get("ELEVENLABS_API_KEY", "").strip()


def get_json(path, k, req=None):
    with (req or ed._req)("GET", path, k) as r:
        return json.loads(r.read())


def pick_voice(voices, wanted=""):
    """Sahibinin kendi sesi: ELEVENLABS_VOICE_ID ya da hazır kütüphane sesi olmayan ilk ses."""
    voices = voices or []
    if wanted:
        return next((v for v in voices if v.get("voice_id") == wanted), {"voice_id": wanted, "samples": []})
    cat = lambda v: (v.get("category") or "").lower()
    mine = lambda v: v.get("is_owner") is not False and not (v.get("sharing") or {}).get("original_voice_id")
    # Kendi klonun önce; kütüphaneden eklenen profesyonel sesler (ör. "Jessica") sahibi sen değilsen sayılmaz.
    return (next((v for v in voices if cat(v) == "cloned" and mine(v)), None)
            or next((v for v in voices if cat(v) == "professional" and v.get("is_owner") is True), None))


def own_voice(k, req=None):
    voices = get_json("/voices", k, req).get("voices") or []
    print("Hesaptaki sesler: " + ", ".join("%s [%s%s]" % (v.get("name", "?"), v.get("category", "?"),
          ", senin" if v.get("is_owner") else "") for v in voices if (v.get("category") or "") != "premade"), flush=True)
    v = pick_voice(voices, os.environ.get("ELEVENLABS_VOICE_ID", "").strip())
    if not v:
        raise RuntimeError("ElevenLabs hesabında kendi sesin bulunamadı (ELEVENLABS_VOICE_ID ile seçilebilir).")
    return v


REF_TEXT = ("Merhaba, ben bu videoyu kendi sesimle yeniden seslendiriyorum. Bugün size kısa bir hikâye anlatacağım. "
            "Sabah erkenden kalktım, kahvemi içtim ve işe koyuldum. Hayat bazen hızlı akar, bazen de durup düşünmek gerekir. "
            "Önemli olan, her gün biraz daha iyisini yapmaya çalışmak ve sevdiklerimizle vakit geçirmektir.")


def download_sample(dst, k=None, req=None):
    """Sesin kayıt örneklerini sırayla dener; hiçbiri inmezse sesin kendisiyle ~30 sn Türkçe örnek üretir."""
    k = k or key()
    if not k:
        raise RuntimeError("ElevenLabs anahtarı yok.")
    v = own_voice(k, req)
    vid = v["voice_id"]
    try:
        detail = get_json("/voices/" + vid, k, req)
    except Exception:
        detail = {}
    samples = detail.get("samples") or v.get("samples") or []
    print("Ses: %s (%s), %d kayıt örneği" % (v.get("name", vid), v.get("category", "?"), len(samples)), flush=True)
    for s in samples:
        try:
            with (req or ed._req)("GET", "/voices/%s/samples/%s/audio" % (vid, s["sample_id"]), k, timeout=300) as r:
                data = r.read()
            if len(data) > 1024:
                Path(dst).write_bytes(data)
                return Path(dst)
        except urllib.error.HTTPError as e:
            print("Kayıt örneği inmedi (HTTP %s), sıradaki deneniyor." % e.code, flush=True)
    print("Kayıt örneği yok; sesin kendisiyle Türkçe örnek üretiliyor.", flush=True)
    body = json.dumps({"text": REF_TEXT, "model_id": os.environ.get("ELEVENLABS_TTS_MODEL", "eleven_multilingual_v2")}).encode()
    with (req or ed._req)("POST", "/text-to-speech/%s?output_format=mp3_44100_128" % vid, k, body,
                          {"content-type": "application/json"}, timeout=300) as r:
        Path(dst).write_bytes(r.read())
    return Path(dst)


def run(cmd):
    subprocess.run(cmd, check=True, capture_output=True)


# Sahip 2026-12-08 ("benim sesim ne kadar gür, ne kadar net; dublajdaki ton hiç benzemiyor"): benzerlik en üstte,
# konuşmacı güçlendirme açık; Demucs'tan geçmiş konuşmaya ikinci kez gürültü temizliği yapılmaz (sesi inceltiyordu).
# 2026-12-10 ("sesime yeterince benzemiyor"): stabilite 0.45 → 0.6, klonun tınısı daha tutarlı kalır.
STS_SETTINGS = {"stability": float(os.environ.get("SELF_STS_STABILITY", "0.6")),
                "similarity_boost": float(os.environ.get("SELF_STS_SIMILARITY", "1.0")),
                "style": 0.0, "use_speaker_boost": True}
# Gür ve net: hafif sıkıştırma + -14 LUFS (konuşma, müziğin önünde duyulur).
VOICE_FILTER = os.environ.get("SELF_VOICE_FILTER",
                              "highpass=f=70,acompressor=threshold=-20dB:ratio=3:attack=5:release=80:makeup=2,"
                              "loudnorm=I=-14:TP=-1.5:LRA=9")


# Sahip 2026-12-19: anlatım tarzı (VOICE_STYLE=fikret|kiper). Kendi sesinden remix ("Fatih · <tarz>") varsa o ses,
# yoksa kendi sesi; STS ayarları tarza göre (eleven_styles.STYLES ile aynı). Boşsa hiçbir şey değişmez.
STYLE_STS = {"fikret": ("Fatih · Fikret tarzı", 0.45, 0.35), "kiper": ("Fatih · Kiper tarzı", 0.35, 0.6)}


def style_voice(k, base, req=None, style=None):
    style = (style if style is not None else os.environ.get("VOICE_STYLE", "")).strip().lower()
    if style not in STYLE_STS:
        return base
    name, stability, style_amount = STYLE_STS[style]
    STS_SETTINGS.update(stability=stability, style=style_amount)
    try:
        voices = get_json("/voices", k, req).get("voices") or []
    except Exception:
        voices = []
    v = next((v for v in voices if (v.get("name") or "").strip() == name), None)
    print("Anlatım tarzı: %s (%s)" % (style, "remix sesi" if v else "kendi sesi + ayar"), flush=True)
    return v or base


def speech_to_speech(chunk, dst, voice_id, k, req=None, denoise=True):
    body, ctype = ed.multipart({"model_id": STS_MODEL, "remove_background_noise": "true" if denoise else "false",
                                "voice_settings": json.dumps(STS_SETTINGS)}, "audio", chunk)
    body = body.replace(b"Content-Type: video/mp4", b"Content-Type: audio/mpeg")
    with (req or ed._req)("POST", "/speech-to-speech/%s?output_format=mp3_44100_128" % voice_id, k, body,
                          {"content-type": ctype}, timeout=900) as r:
        Path(dst).write_bytes(r.read())


def detect_language(video, k, req=None):
    """Kaynak dil belirtilmemişse ilk 30 sn'yi ElevenLabs Speech-to-Text ile dinler ("tr" / "en" / … ya da "")."""
    clip = Path(tempfile.mkdtemp(prefix="eleven_lang_")) / "clip.mp3"
    try:
        run(["ffmpeg", "-y", "-i", str(video), "-t", "30", "-vn", "-ac", "1", "-ar", "16000", "-b:a", "64k", str(clip)])
        body, ctype = ed.multipart({"model_id": "scribe_v1"}, "file", clip)
        body = body.replace(b"Content-Type: video/mp4", b"Content-Type: audio/mpeg")
        with (req or ed._req)("POST", "/speech-to-text", k, body, {"content-type": ctype}, timeout=300) as r:
            code = (json.loads(r.read()).get("language_code") or "").lower()
    except Exception as e:
        print("Dil algılanamadı (%s); otomatik devam." % str(e)[:120], flush=True)
        return ""
    code = {"tur": "tr", "eng": "en", "deu": "de", "ger": "de", "fra": "fr", "fre": "fr", "spa": "es", "ita": "it",
            "rus": "ru", "ara": "ar", "jpn": "ja", "kor": "ko", "zho": "zh", "chi": "zh"}.get(code, code[:2])
    print("Algılanan dil: %s" % (code or "?"), flush=True)
    return code


def local_language(video):
    """ElevenLabs dili algılayamazsa (izin yok) Whisper tiny ile ilk 30 sn'den dil; olmazsa ""."""
    try:
        from faster_whisper import WhisperModel
        tmp = Path(tempfile.mkdtemp(prefix="lang_")) / "a.wav"
        run(["ffmpeg", "-y", "-t", "30", "-i", str(video), "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", str(tmp)])
        # Dosya yolu verilirse faster-whisper PyAV 15 ile çöküyor (metadata_errors): örnekleri kendimiz veriyoruz.
        sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
        from dub_pipeline import read_wav16k
        samples = read_wav16k(tmp)
        if samples is None:
            raise RuntimeError("ses okunamadı")
        _, info = WhisperModel("tiny", device="cpu", compute_type="int8").transcribe(samples)
        code = (info.language or "").lower()
        print("Dil (Whisper): %s" % (code or "?"), flush=True)
        return code
    except Exception as e:  # noqa: BLE001
        print("Dil Whisper ile de algılanamadı (%s)." % str(e)[:120], flush=True)
        return ""


# Sahip 2026-12-07 ("altta orijinal ses var, %100 kıs"): sahibinin sesli dublajında orijinal ses hiç duyulmaz.
ORIGINAL_VOLUME = float(os.environ.get("SELF_ORIGINAL_VOLUME", "0"))


def runner_dub(video, tmp, source_lang="", runner=subprocess.run):
    """dub_pipeline.py ile CPU'da Türkçe dublaj; olmazsa None."""
    # Orijinal ses altta kalmasın; satırlar en çok %20 hızlansın (sahip: "hızlı olmuş").
    env = dict(os.environ, DUB_OUTPUT_DIR=str(tmp), DUB_ORIGINAL_VOLUME=str(ORIGINAL_VOLUME),
               DUB_MAX_SPEEDUP=os.environ.get("SELF_MAX_SPEEDUP", "1.2"))
    cmd = [sys.executable, str(Path(__file__).resolve().parents[1] / "dub_pipeline.py"), str(video)]
    if source_lang:
        cmd += ["--source-lang", source_lang]
    r = runner(cmd, env=env)
    out = Path(tmp) / "video_dublaj.mp4"
    if r.returncode != 0 or not out.exists():
        print("Türkçe dublaj burada olmadı (kod %s)." % r.returncode, flush=True)
        return None
    return out


def isolate_vocals(video, workdir, runner=None):
    """Müziği ayırır (Demucs htdemucs, CPU): yalnız konuşma sahibinin sesine çevrilir. Olmazsa None.
    Sahip 2026-12-07: müzikli videoda (müzik baştan sona) ilk yarı bozuk çıktı; müzik de sese çevriliyordu."""
    workdir = Path(workdir)
    workdir.mkdir(parents=True, exist_ok=True)
    mix = workdir / "mix44k.wav"
    try:
        (runner or run)(["ffmpeg", "-y", "-i", str(video), "-vn", "-ac", "2", "-ar", "44100", "-c:a", "pcm_s16le", str(mix)])
        (runner or run)([sys.executable, "-m", "demucs", "--two-stems", "vocals", "-n", "htdemucs", "-d", "cpu",
                         "-o", str(workdir), str(mix)])
    except Exception as e:  # noqa: BLE001
        print("::warning::Müzik ayrılamadı (%s); ses olduğu gibi çevriliyor." % str(e)[:120], flush=True)
        return None
    vocals = workdir / "htdemucs" / mix.stem / "vocals.wav"
    if not vocals.exists():
        print("::warning::Müzik ayrılamadı (vocals.wav yok); ses olduğu gibi çevriliyor.", flush=True)
        return None
    print("Müzik ayrıldı; yalnız konuşma senin sesine çevriliyor.", flush=True)
    return vocals


def music_of(vocals):
    """isolate_vocals'ın yanında bıraktığı müzik/ortam izi (no_vocals.wav) ya da None."""
    m = Path(vocals).parent / "no_vocals.wav" if vocals else None
    return m if m and m.exists() else None


def speech_segments(audio, model="base"):
    """Sahip 2026-12-08 ("gereksiz sesi benim sesimle yapmaya uğraşmış, müzik de bozulmuş"): yalnız gerçekten
    konuşulan anlar (Whisper VAD + no_speech filtresi) sahibinin sesine çevrilir. [(başlangıç, bitiş)] ya da None."""
    try:
        from faster_whisper import WhisperModel
        tmp = Path(tempfile.mkdtemp(prefix="vad_")) / "a.wav"
        run(["ffmpeg", "-y", "-i", str(audio), "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", str(tmp)])
        sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
        from dub_pipeline import read_wav16k
        samples = read_wav16k(tmp)
        if samples is None:
            return None
        segs, _ = WhisperModel(model, device="cpu", compute_type="int8").transcribe(
            samples, language="tr", vad_filter=True, condition_on_previous_text=False)
        out = [(s.start, s.end) for s in segs
               if s.no_speech_prob < 0.6 and s.avg_logprob > -1.2 and len(s.text.strip()) > 1]
        print("Konuşma bölümleri: %d (%.0f sn)" % (len(out), sum(b - a for a, b in out)), flush=True)
        return out
    except Exception as e:  # noqa: BLE001
        print("::warning::Konuşma bölümleri bulunamadı (%s); bütün ses çevriliyor." % str(e)[:120], flush=True)
        return None


# Sahip 2026-12-08 ("diğer oyuncuların sesi bozuluyor; ben yalnız en çok konuşanı, baş karakteri seslendiriyorum, bundan sonra
# hep böyle"): konuşmacılar ayrılır (ElevenLabs Speech-to-Text diarize; olmazsa Resemblyzer + kümeleme), yalnız en çok konuşan
# kişinin bölümleri sahibinin sesine çevrilir; diğer oyuncuların sesi orijinal (ya da Türkçe dublajdaki) haliyle kalır.
TURN_GAP = 0.6       # aynı kişinin iki kelimesi arasında bu kadar boşluk varsa yeni bölüm
MAIN_MIN_SHARE = 0.0  # tek konuşmacılı videoda da çalışır


def turns_from_words(words, gap=TURN_GAP):
    """ElevenLabs kelimeleri → [(konuşmacı, başlangıç, bitiş)]."""
    turns = []
    for w in words:
        if w.get("type") not in (None, "word") or w.get("start") is None:
            continue
        spk, a, b = str(w.get("speaker_id") or "0"), float(w["start"]), float(w["end"])
        if turns and turns[-1][0] == spk and a - turns[-1][2] <= gap:
            turns[-1] = (spk, turns[-1][1], b)
        else:
            turns.append((spk, a, b))
    return turns


def main_speaker(turns):
    """En çok konuşan kişi ve onun bölümleri: (konuşmacı, [(a, b)], {konuşmacı: sn})."""
    talk = {}
    for spk, a, b in turns:
        talk[spk] = talk.get(spk, 0.0) + (b - a)
    if not talk:
        return None, [], {}
    main = max(talk, key=talk.get)
    return main, [(a, b) for spk, a, b in turns if spk == main], talk


def diarize_eleven(audio, k, req=None, lang="tr"):
    clip = Path(tempfile.mkdtemp(prefix="diar_")) / "konusma.mp3"
    run(["ffmpeg", "-y", "-i", str(audio), "-vn", "-ac", "1", "-ar", "16000", "-b:a", "64k", str(clip)])
    fields = {"model_id": "scribe_v1", "diarize": "true", "timestamps_granularity": "word", "tag_audio_events": "false"}
    if lang:
        fields["language_code"] = lang
    body, ctype = ed.multipart(fields, "file", clip)
    body = body.replace(b"Content-Type: video/mp4", b"Content-Type: audio/mpeg")
    with (req or ed._req)("POST", "/speech-to-text", k, body, {"content-type": ctype}, timeout=900) as r:
        return turns_from_words(json.loads(r.read()).get("words") or [])


def diarize_local(audio, threshold=0.72):
    """ElevenLabs olmazsa: Whisper bölümleri + Resemblyzer konuşmacı imzası + kosinüs kümeleme."""
    import numpy as np
    from resemblyzer import VoiceEncoder, preprocess_wav
    tmp = Path(tempfile.mkdtemp(prefix="diarl_")) / "a.wav"
    run(["ffmpeg", "-y", "-i", str(audio), "-vn", "-ac", "1", "-ar", "16000", "-c:a", "pcm_s16le", str(tmp)])
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
    from dub_pipeline import read_wav16k
    x = read_wav16k(tmp)
    segs = speech_segments(audio) or []
    enc, cents, turns = VoiceEncoder("cpu"), [], []
    for a, b in segs:
        part = x[int(a * 16000):int(b * 16000)]
        if len(part) < 16000 * 0.8:
            turns.append((str(len(cents) - 1 if cents else 0), a, b))
            continue
        e = enc.embed_utterance(preprocess_wav(part, source_sr=16000))
        sims = [float(np.dot(e, c) / (np.linalg.norm(c) or 1)) for c in cents]
        if sims and max(sims) >= threshold:
            i = int(np.argmax(sims))
            cents[i] = cents[i] + e
        else:
            cents.append(e)
            i = len(cents) - 1
        turns.append((str(i), a, b))
    return turns


def main_speaker_segments(audio, k=None, lang="tr", req=None):
    """Baş karakterin konuşma bölümleri [(a, b)] ya da None (ayrılamadı)."""
    turns = None
    if k:
        try:
            turns = diarize_eleven(audio, k, req, lang)
        except Exception as e:  # noqa: BLE001
            print("ElevenLabs konuşmacı ayrımı olmadı (%s); yerel ayrım deneniyor." % str(e)[:120], flush=True)
    if not turns:
        try:
            turns = diarize_local(audio)
        except Exception as e:  # noqa: BLE001
            print("::warning::Konuşmacılar ayrılamadı (%s)." % str(e)[:120], flush=True)
            return None
    main, segs, talk = main_speaker(turns)
    if not segs:
        return None
    print("Konuşmacılar: %s; baş karakter %s (%.0f sn) senin sesine çevriliyor, diğerleri aynen kalıyor."
          % (", ".join("%s=%.0f sn" % (s, t) for s, t in sorted(talk.items(), key=lambda x: -x[1])), main, talk[main]),
          flush=True)
    return segs


GATE_PAD = 0.2   # konuşmanın önüne/arkasına bırakılan pay (sn)
GATE_RAMP = 0.06  # geçiş yumuşatması (sn)


def gate_audio(src, segments, dst, rate=44100, pad=GATE_PAD):
    """Yalnız verilen bölümler duyulur (STS'e diğer oyuncular gitmesin).
    Sahip 2026-12-17 ("ses bir yerlerde kısılıyor"): pay, karışımdaki (gated_mix) payla aynı. Önceden burada 0.05 sn,
    karışımda 0.2 sn idi: ElevenLabs kelime zamanları kelimenin ucunu biraz erken bitirir, o uç sese hiç gitmiyor ama
    karışımda orijinali de siliniyordu; her cümlenin başı/sonu kısılıp kesiliyordu."""
    import numpy as np
    import wave
    a = _pcm(src, rate).mean(axis=1)
    y = a * speech_gate(segments, len(a), rate, pad=pad)
    with wave.open(str(dst), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes((np.clip(y, -1, 1) * 32767).astype("<i2").tobytes())
    return Path(dst)


def speech_gate(segments, n, rate=48000, pad=GATE_PAD, ramp=GATE_RAMP):
    """0..1 kazanç eğrisi: konuşmada 1, dışında 0, kenarlar yumuşak."""
    import numpy as np
    g = np.zeros(n, dtype=np.float32)
    for a, b in segments:
        g[max(0, int((a - pad) * rate)):min(n, int((b + pad) * rate))] = 1.0
    k = max(1, int(ramp * rate))
    if k > 1 and n > k:
        g = np.convolve(g, np.ones(k, dtype=np.float32) / k, mode="same").astype(np.float32)
    return g


def _pcm(path, rate=48000):
    import numpy as np
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-vn", "-ac", "2", "-ar", str(rate), "-f", "f32le", "-"],
                         capture_output=True, check=True).stdout
    return np.frombuffer(raw, dtype=np.float32).reshape(-1, 2)


# Sahip 2026-12-10 ("benim sesim biraz kısık, çok zor duyuluyor"): sahibinin sesi orijinal sahnenin konuşma anlarındaki
# seviyesine getirilir + SELF_VOICE_BOOST (varsayılan 1.6 ≈ +4 dB); altındaki müzik biraz kısılır; tepeler bütün karışımı
# kısmak yerine yumuşak sınırlanır (önceden tek bir yüksek efekt tüm sesi, sahibinin sesi dahil, kısıyordu).
VOICE_BOOST = float(os.environ.get("SELF_VOICE_BOOST", "1.6"))
MUSIC_UNDER_VOICE = float(os.environ.get("SELF_MUSIC_UNDER_VOICE", "0.7"))


# Sahip 2026-12-17 ("ses çok güzel ama bir yerlerde kısılıyor"): yüksek sesli videoda kazanç 2.5× çıkıyordu, sesin tepeleri
# 1'in üstüne taşıp tanh ile ezildi (bozulma ~-29 dB, yüksek/duygulu yerler kısık ve cızırtılı). Kazanç artık sesin tepesine
# göre sınırlı (en çok VOICE_PEAK_ROOM ≈ 3 dB sınırlama payı) ve tepeler eğriyle bükülmez, temiz bir sınırlayıcıyla iner.
VOICE_PEAK_ROOM = float(os.environ.get("SELF_VOICE_PEAK_ROOM", "1.4"))


def voice_gain(original, voice, gate, lo=1.0, hi=8.0):
    """Sesin konuşma anlarındaki RMS'ini orijinalinkine eşitleyip VOICE_BOOST ekleyen kazanç (lo..hi);
    sesin tepesi VOICE_PEAK_ROOM'u aşmayacak kadar."""
    import numpy as np
    w = gate > 0.5
    if not w.any():
        return VOICE_BOOST
    vs = voice[w]
    peaks = np.abs(vs).max(axis=1)
    active = peaks > 1e-3  # sesin sustuğu yerler ortalamayı düşürmesin
    if not active.any():
        return 1.0
    rv = float(np.sqrt(np.mean(vs[active] ** 2)))
    ra = float(np.sqrt(np.mean(original[w] ** 2)))
    if rv <= 0:
        return 1.0
    pk = float(np.percentile(peaks[active], 99.9))
    if pk > 0:
        hi = min(hi, max(lo, VOICE_PEAK_ROOM / pk))
    return float(min(hi, max(lo, ra / rv * VOICE_BOOST)))


def soft_limit(y, knee=0.8, ceil=0.99):
    """knee üstünü tanh ile ceil'e yumuşakça sıkıştırır; altı aynen kalır."""
    import numpy as np
    a = np.abs(y)
    over = a > knee
    if not over.any():
        return y
    out = y.copy()
    r = ceil - knee
    out[over] = np.sign(y[over]) * (knee + r * np.tanh((a[over] - knee) / r))
    return out


def limit(y, ceil=0.97, rate=48000, attack=0.005, release=0.15):
    """Tepe sınırlayıcı: |y| ceil'i aşacaksa kazanç birkaç ms önceden iner, ~release sn'de geri gelir.
    Dalga biçimini bükmez (soft_limit'in tanh'ı yüksek yerlerde sesi bozuyordu). Çıkış |y| ≤ ceil."""
    import numpy as np
    y = np.asarray(y, dtype=np.float32)
    a = np.abs(y) if y.ndim == 1 else np.abs(y).max(axis=1)
    n = len(a)
    if n == 0 or float(a.max()) <= ceil:
        return y
    need = np.minimum(1.0, ceil / np.maximum(a, 1e-9)).astype(np.float32)
    blk = max(1, int(attack * rate))
    nb = -(-n // blk)
    bmin = np.pad(need, (0, nb * blk - n), constant_values=1.0).reshape(nb, blk).min(axis=1)
    b3 = bmin.copy()  # komşu bloklar da: bloklar arası doğrusal geçiş hiçbir örnekte ceil'i aşmaz
    b3[1:] = np.minimum(b3[1:], bmin[:-1])
    b3[:-1] = np.minimum(b3[:-1], bmin[1:])
    up = 1.0 - float(np.exp(-blk / max(1.0, release * rate)))
    g = np.empty(nb, dtype=np.float32)
    cur = 1.0
    for i in range(nb):
        cur = min(float(b3[i]), cur + (1.0 - cur) * up)
        g[i] = cur
    gs = np.interp(np.arange(n), np.arange(nb) * blk + (blk - 1) / 2.0, g).astype(np.float32)
    gs = np.minimum(gs, 1.0)
    return y * (gs if y.ndim == 1 else gs[:, None])


def gated_mix(original, music, voice, segments, dst, rate=48000):
    """Konuşma dışında ORİJİNAL ses aynen (müzik bozulmaz, şarkı/bağırış/efekt kendi haliyle), konuşmada
    müzik/ortam izi + sahibinin sesi. WAV yazar."""
    import numpy as np
    import wave
    a = _pcm(original, rate)
    n = len(a)
    def fit(x):
        x = x[:n]
        return np.pad(x, ((0, n - len(x)), (0, 0))) if len(x) < n else x
    m = fit(_pcm(music, rate)) if music else np.zeros_like(a)
    v = fit(_pcm(voice, rate))
    g = speech_gate(segments, n, rate)[:, None]
    v = v * voice_gain(a, v, g[:, 0])
    y = (1 - g) * a + g * (MUSIC_UNDER_VOICE * m + v)
    y = np.clip(limit(y, rate=rate), -1.0, 1.0)
    with wave.open(str(dst), "wb") as w:
        w.setnchannels(2)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes((y * 32767).astype("<i2").tobytes())
    return Path(dst)


def runner_language(dubbed):
    """dub_pipeline'ın yazdığı dublaj.json'daki kaynak dil; yoksa ""."""
    try:
        return json.loads((Path(dubbed).parent / "dublaj.json").read_text(encoding="utf-8")).get("source_language", "")
    except (OSError, ValueError):
        return ""


def _video_seconds(video):
    try:
        out = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(video)],
                             capture_output=True, text=True, timeout=60).stdout.strip()
        return float(out) if out else None
    except Exception:
        return None


def mix_cmd(video, voice_track, dst, original_volume=None, music=None):
    """Sahip 2026-12-08: "her videoda sadece ses değişecek" — müzik/ortam (orijinal konuşma olmadan) aynen kalır,
    üstünde sahibinin sesi. Müzik ayrılamazsa orijinal ses SELF_ORIGINAL_VOLUME kadar (varsayılan 0 = hiç)."""
    vol = ORIGINAL_VOLUME if original_volume is None else original_volume
    cmd = ["ffmpeg", "-y", "-i", str(video), "-i", str(voice_track)]
    if music:
        cmd += ["-i", str(music)]
        audio = "[2:a]aresample=48000[bg];[1:a]aresample=48000[fg];[bg][fg]amix=inputs=2:duration=first:normalize=0[a]"
    elif vol <= 0:
        audio = "[1:a]aresample=48000,apad[a]"
    else:
        audio = "[0:a]volume=%g[bg];[1:a]aresample=48000[fg];[bg][fg]amix=inputs=2:duration=first:normalize=0[a]" % vol
    # Video de filtreden geçtiği için -shortest apad'li sesi kesmez: süre videonunkiyle sınırlanır.
    secs = _video_seconds(video)
    return cmd + ["-filter_complex", audio + ";[0:v]" + SCALE_720 + "[v]", "-map", "[v]", "-map", "[a]", "-shortest"] \
        + (["-t", "%.3f" % secs] if secs else []) \
        + VIDEO_720 + ["-c:a", "aac", "-b:a", "160k", str(dst)]


# Sahip 2026-12-08: ElevenLabs'in ürettiği ses APEX'in kendi klonuna referans olur (iş akışı sunucuya gönderir).
REF_NAME = "ses_referansi.mp3"
REF_SECONDS = float(os.environ.get("SELF_REF_SECONDS", "90"))


def save_reference(voice_track, dst, runner=None):
    """Sahibinin sesindeki sonucun ilk ~90 sn'si (baştaki sessizlik atılır); olmazsa None. Hata dublajı bozmaz."""
    try:
        (runner or run)(["ffmpeg", "-y", "-i", str(voice_track), "-af",
                         "silenceremove=start_periods=1:start_threshold=-45dB,loudnorm",
                         "-t", "%g" % REF_SECONDS, "-ac", "1", "-ar", "44100", "-b:a", "128k", str(dst)])
        print("Ses referansı kaydedildi: %s" % Path(dst).name, flush=True)
        return Path(dst)
    except Exception as e:  # noqa: BLE001
        print("Ses referansı kaydedilemedi: %s" % str(e)[:120], flush=True)
        return None


# Sahip 2026-12-10 ("benim sesime yeterince benzemiyor"): speech-to-speech kaynak oyuncunun perde/tonlamasını korur;
# klon (anlık klon) kaynağın perdesine çekilince sahibine az benziyor. Baş karakterin konuşması önce sahibinin kendi
# kaydının ortalama perdesine kaydırılır (rubberband, en çok ±SELF_PITCH_MAX_ST yarım ton), sonra STS'e gider.
PITCH_MAX_ST = float(os.environ.get("SELF_PITCH_MAX_ST", "6"))
PITCH_MIN_ST = 0.5


def median_f0(path, rate=16000, lo=70.0, hi=350.0):
    """Sesli karelerin ortanca temel frekansı (Hz), otokorelasyonla; bulunamazsa None."""
    import numpy as np
    raw = subprocess.run(["ffmpeg", "-v", "error", "-i", str(path), "-vn", "-ac", "1", "-ar", str(rate), "-t", "600",
                          "-f", "f32le", "-"], capture_output=True, check=True).stdout
    x = np.frombuffer(raw, dtype=np.float32)
    n = int(0.04 * rate)
    hop = int(0.02 * rate)
    if len(x) < n:
        return None
    lag_lo, lag_hi = int(rate / hi), int(rate / lo)
    frames = np.lib.stride_tricks.sliding_window_view(x, n)[::hop]
    rms = np.sqrt((frames ** 2).mean(axis=1))
    thr = max(1e-3, float(np.percentile(rms, 60)) * 0.5)
    f0s = []
    for f in frames[rms > thr]:
        f = f - f.mean()
        ac = np.correlate(f, f, "full")[n - 1:]
        if ac[0] <= 0:
            continue
        seg = ac[lag_lo:lag_hi]
        i = int(seg.argmax())
        if seg[i] / ac[0] > 0.45:
            f0s.append(rate / (lag_lo + i))
    return float(np.median(f0s)) if len(f0s) >= 10 else None


def pitch_semitones(src_f0, ref_f0, limit=None):
    """Kaynak perdeyi sahibininkine taşıyan yarım ton (sınırlı); küçükse 0."""
    import math
    if not src_f0 or not ref_f0:
        return 0.0
    st = 12 * math.log2(ref_f0 / src_f0)
    lim = PITCH_MAX_ST if limit is None else limit
    st = max(-lim, min(lim, st))
    return 0.0 if abs(st) < PITCH_MIN_ST else st


def match_pitch(speech, ref, dst, runner=None):
    """speech'i ref'in perdesine kaydırır; yapılamazsa speech'i döndürür."""
    try:
        st = pitch_semitones(median_f0(speech), median_f0(ref))
        if not st:
            print("Perde zaten yakın; kaydırma yok.", flush=True)
            return Path(speech)
        (runner or run)(["ffmpeg", "-y", "-i", str(speech), "-af",
                         "rubberband=pitch=%.5f:formant=preserved:pitchq=quality" % (2 ** (st / 12)), str(dst)])
        print("Konuşma perdesi senin sesine göre %+.1f yarım ton kaydırıldı." % st, flush=True)
        return Path(dst)
    except Exception as e:  # noqa: BLE001
        print("Perde eşlenemedi: %s" % str(e)[:120], flush=True)
        return Path(speech)


# APEX Klon (sahip 2026-12-10: "profesyonel ses klonunu Apex'in içine koy … Eleven ne yapsın"): sahibinin bütün gerçek
# kayıtlarıyla eğitilen model (modal/clone_app.py, RVC v2). Hazırsa konuşma ona gider; olmazsa ElevenLabs STS.
# Sahip 2026-12-17 ("bir yerlerde kısılıyor"): klonun (RVC) perde bulucusu kısık/alçak konuşmayı sessiz sanar, o heceler
# fısıltı gibi, kısık çıkar. Klona giden konuşma önce sabit bir seviyeye getirilir (alçak cümleler yükselir); duygu için
# dinamik tamamen silinmez (LRA 7). SELF_CLONE_INPUT_FILTER="" kapatır.
CLONE_INPUT_FILTER = os.environ.get("SELF_CLONE_INPUT_FILTER", "highpass=f=60,loudnorm=I=-18:TP=-2:LRA=7")


def clone_url(voice_url=None, opener=None):
    """Eğitilmiş klonun dönüştürme adresi (sunucunun /dub/voice/<link>/convert) ya da ""."""
    v = (os.environ.get("VOICE_URL", "") if voice_url is None else voice_url).rstrip("/")
    if os.environ.get("SELF_CLONE", "true").lower() == "false" or "/dub/voice/" not in v:
        return ""
    try:
        with (opener or urllib.request.urlopen)(v + "/clone", timeout=200) as r:
            ok = bool(json.loads(r.read().decode() or "{}").get("ready"))
    except Exception as e:  # noqa: BLE001
        print("Profesyonel klon sorulamadı: %s" % str(e)[:120], flush=True)
        return ""
    print("Profesyonel klon %s." % ("hazır, ses onunla çevrilecek" if ok else "henüz eğitilmedi, ElevenLabs kullanılacak"), flush=True)
    return v + "/convert" if ok else ""


def clone_convert(src, dst, url, pitch=0, opener=None, tries=3):
    """Bir parçayı klonla sahibinin sesine çevirir (WAV). Başarısızsa False."""
    data = Path(src).read_bytes()
    for t in range(tries):
        try:
            req = urllib.request.Request("%s?pitch=%d" % (url, pitch), data=data, method="POST",
                                         headers={"content-type": "application/octet-stream"})
            with (opener or urllib.request.urlopen)(req, timeout=900) as r:
                out = r.read()
            if len(out) > 1024:
                Path(dst).write_bytes(out)
                return True
        except Exception as e:  # noqa: BLE001
            print("Profesyonel klon parçayı çeviremedi (%d/%d): %s" % (t + 1, tries, str(e)[:120]), flush=True)
            time.sleep(5 * (t + 1))
    return False


def convert(src, out, source_lang="", k=None):
    k = k or key()
    if not k:
        print("ElevenLabs anahtarı yok; Kaggle kullanılacak.", flush=True)
        return False
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    voice = style_voice(k, own_voice(k))
    print("ElevenLabs sesi: %s" % voice.get("name", voice["voice_id"]), flush=True)
    video = Path(src)
    if str(src).startswith("https://"):
        video = out.parent / "eleven_self_source.mp4"
        urllib.request.urlretrieve(str(src), video)
    original = video
    if not source_lang:
        source_lang = detect_language(video, k) or local_language(video)
    # Türkçe video (sahip 2026-12-03): çeviri/dublaj yok; yalnız ses sahibinin sesine, yüz Kaggle'da değişir.
    if source_lang == "tr":
        print("Video Türkçe: çeviri yok, yalnız ses senin sesine çevriliyor.", flush=True)
    else:  # Türkçe değilse (ya da bilinmiyorsa) önce Türkçe dublaj
        tmp = out.parent / "eleven_tr"
        if ed.dub(video, tmp, source_lang, key=k):
            video = tmp / "video_dublaj.mp4"
        else:
            # ElevenLabs Dubbing yok (izin/kredi): Türkçe dublaj bu makinede (Whisper + LLM çeviri + edge-tts),
            # ses sonra yine sahibinin sesine çevrilir. Kaggle GPU sırası beklenmez.
            print("ElevenLabs dublajı yok; Türkçe dublaj burada hazırlanıyor (Whisper + çeviri).", flush=True)
            dubbed = runner_dub(video, out.parent / "runner_tr", source_lang)
            if dubbed is None:
                return False
            if runner_language(dubbed) == "tr":
                # Video aslında Türkçeymiş: yeniden seslendirme yok, sahibinin konuşması aynı hızda yalnız sesine çevrilir.
                print("Video Türkçe çıktı: dublaj atlanıyor, yalnız ses senin sesine çevriliyor.", flush=True)
                source_lang = "tr"
            else:
                video = dubbed
    work = Path(tempfile.mkdtemp(prefix="eleven_self_"))
    vocals = isolate_vocals(video, work / "sep")
    speech = vocals or video
    # Müzik her zaman ORİJİNAL videodan gelir (Türkçe dublajda konuşma yeni, müzik aynı).
    orig_vocals = vocals if video == original else isolate_vocals(original, work / "sep_orig")
    music = music_of(orig_vocals)
    # Yalnız baş karakter (en çok konuşan) sahibinin sesine; konuşmacılar orijinal videodan ayrılır (dublaj aynı zamanlamada).
    main_segs = main_speaker_segments(orig_vocals or original, k, "tr" if source_lang == "tr" else (source_lang or ""))
    if main_segs:
        speech = gate_audio(speech, main_segs, work / "bas_karakter.wav")
    clone = clone_url()
    pitch_st = 0
    if os.environ.get("SELF_PITCH_MATCH", "true").lower() != "false":
        try:
            ref = download_sample(work / "sahip_ornek.bin", k)
            if clone:  # profesyonel klon perdeyi kendisi taşır (rubberband sesi bozmasın)
                pitch_st = int(round(pitch_semitones(median_f0(speech), median_f0(ref))))
                print("Profesyonel klon perdesi: %+d yarım ton." % pitch_st, flush=True)
            else:
                speech = match_pitch(speech, ref, work / "perde.wav")
        except Exception as e:  # noqa: BLE001
            print("Sahip örneği alınamadı, perde eşleme atlandı: %s" % str(e)[:120], flush=True)
    level = ["-af", CLONE_INPUT_FILTER] if clone and CLONE_INPUT_FILTER else []
    run(["ffmpeg", "-y", "-i", str(speech), "-vn"] + level + ["-ac", "1", "-ar", "44100", "-b:a", "192k",
         "-f", "segment", "-segment_time", str(CHUNK_SECONDS), str(work / "in_%03d.mp3")])
    parts = sorted(work.glob("in_*.mp3"))
    if not parts:
        raise RuntimeError("Videoda ses yok.")
    outs = []
    engine = "apex-klon" if clone else "elevenlabs"
    for i, p in enumerate(parts):
        print("Sesine çevriliyor %d/%d (%s)…" % (i + 1, len(parts), engine), flush=True)
        o = work / ("out_%03d.wav" % i)
        if not (clone and clone_convert(p, o, clone, pitch_st)):
            m = work / ("out_%03d.mp3" % i)
            speech_to_speech(p, m, voice["voice_id"], k, denoise=vocals is None)
            run(["ffmpeg", "-y", "-i", str(m), "-ac", "1", "-ar", "44100", str(o)])
            if clone:
                engine = "elevenlabs"
        outs.append(o)
    (work / "list.txt").write_text("".join("file '%s'\n" % o for o in outs))
    voice_track = work / "voice.mp3"
    run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(work / "list.txt"), "-af", VOICE_FILTER,
         "-ar", "48000", "-b:a", "192k", str(voice_track)])
    # Yalnız konuşulan (baş karakterin) anları değişir; geri kalan ses — diğer oyuncular, müzik, efekt — aynen kalır.
    segments = main_segs or (speech_segments(speech) if video == original else None)
    if segments is not None:
        mixed = gated_mix(video, music, voice_track, segments, work / "karisim.wav")
        run(mix_cmd(video, mixed, out / "video_dublaj.mp4"))
    else:
        run(mix_cmd(video, voice_track, out / "video_dublaj.mp4", music=music))
    srt = video.parent / "dublaj_tr.srt"
    if srt.exists() and srt.parent != out:
        (out / "dublaj_tr.srt").write_bytes(srt.read_bytes())
    elif not (out / "dublaj_tr.srt").exists():
        (out / "dublaj_tr.srt").write_text("", encoding="utf-8")
    (out / "dublaj.json").write_text(json.dumps({
        "ai_generated": True, "voice_clone": "elevenlabs_sts", "self_voice": True, "face_swap": False,
        "elevenlabs_voice": voice.get("name", ""), "source_language": source_lang or "otomatik",
        "only_main_speaker": bool(main_segs),
        "main_turns": [[round(a, 2), round(b, 2)] for a, b in (main_segs or [])],
        "voice_engine": engine,
    }, ensure_ascii=False), encoding="utf-8")
    print("ElevenLabs: video senin sesinle hazır.", flush=True)
    return True


def main(argv=None):
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    c = sub.add_parser("convert")
    c.add_argument("source")
    c.add_argument("--out", default="kout/output")
    c.add_argument("--source-lang", default="")
    s = sub.add_parser("sample")
    s.add_argument("dst")
    a = ap.parse_args(argv)
    try:
        if a.cmd == "sample":
            print("Ses örneği:", download_sample(a.dst), flush=True)
            return
        ok = convert(a.source, a.out, a.source_lang)
    except urllib.error.HTTPError as e:
        print("ElevenLabs HTTP %s (kredi/anahtar?): %s" % (e.code, e.read()[:300].decode(errors="replace")), flush=True)
        ok = False
    except Exception as e:
        print("ElevenLabs hatası: %s" % str(e)[:300], flush=True)
        ok = False
    sys.exit(0 if ok else FALLBACK)


if __name__ == "__main__":
    main()
