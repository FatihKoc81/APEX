"""Türkçe dublaj hattı.

Akış: kaynak video → ses çıkarma (FFmpeg) → yazıya dökme (faster-whisper, yerel, ücretsiz)
→ Türkçeye çeviri (yerel NLLB-200, ücretsiz; isteğe bağlı ücretsiz API anahtarı) → Türkçe
seslendirme (edge-tts, ücretsiz
; hiçbir ücretli servis kullanılmaz) → zamanlamaya oturtma → orijinal sesi kısıp dublajı bindirme → MP4.

Yalnızca hakkına sahip olduğunuz veya dublaj izni olan videoları kullanın.
Anahtarlar yalnızca ortam değişkenlerinden okunur; hiçbir anahtar loglanmaz.
"""
import argparse
import asyncio
import json
import os
import re
import subprocess
import sys
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlparse

import requests

OUT = Path(os.environ.get("DUB_OUTPUT_DIR", "output"))
SAMPLE_RATE = 24000
MAX_SPEEDUP = float(os.environ.get("DUB_MAX_SPEEDUP", "1.45"))
MAX_DOWNLOAD_BYTES = 2048 * 1024 * 1024  # telefondan parça parça yüklenen uzun videolar (2 GB)
MAX_SECONDS = float(os.environ.get("DUB_MAX_SECONDS", "900"))
TRANSLATE_BATCH = 20  # Groq ücretsiz katmanının dakikalık token sınırına sığar


@dataclass
class Segment:
    start: float
    end: float
    text: str
    tr: str = ""
    speaker: int = 0


# ---------------------------------------------------------------- yardımcılar

# Sahip 2026-12-08 ("4 dakika video neden 413 MB? 720p yapalım, standart bundan sonra"): her dublaj çıktısı en çok
# 720p (kısa kenar ≤ 720, oran korunur), H.264 CRF 23 — telefon videosunun 15-20 Mbit/s'lik kopyası yerine ~2-3 Mbit/s.
SCALE_720 = r"scale=w=if(gt(iw\,ih)\,-2\,min(720\,iw)):h=if(gt(iw\,ih)\,min(720\,ih)\,-2)"
VIDEO_720 = ["-c:v", "libx264", "-preset", "veryfast", "-crf", "23", "-pix_fmt", "yuv420p", "-movflags", "+faststart"]

def run(cmd):
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)


def media_duration(path):
    x = subprocess.check_output(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration",
         "-of", "default=nw=1:nk=1", str(path)], text=True)
    return float(x.strip())


def has_audio(path):
    x = subprocess.check_output(
        ["ffprobe", "-v", "error", "-select_streams", "a", "-show_entries",
         "stream=index", "-of", "csv=p=0", str(path)], text=True)
    return bool(x.strip())


def stamp(t):
    n = int(round(max(0.0, t) * 1000))
    h, n = divmod(n, 3600000)
    m, n = divmod(n, 60000)
    s, n = divmod(n, 1000)
    return "%02d:%02d:%02d,%03d" % (h, m, s, n)


def redact(text):
    """Hata metinlerinden anahtar benzeri dizileri temizler."""
    return re.sub(r"(sk-[A-Za-z0-9_\-]{6,}|Bearer\s+\S+|key=[^&\s]+)", "[gizli]", str(text))


# ---------------------------------------------------------------- 1) kaynak
def fetch_source(source):
    p = Path(source)
    if p.exists():
        return p
    if not re.match(r"^https?://", source):
        raise ValueError("Kaynak bir dosya yolu ya da doğrudan http(s) video bağlantısı olmalı.")
    dst = OUT / "source.mp4"
    if is_page_url(source):
        return fetch_with_ytdlp(source, dst)
    with requests.get(source, stream=True, timeout=120) as r:
        r.raise_for_status()
        if "text/html" in (r.headers.get("content-type") or "").lower():
            r.close()
            return fetch_with_ytdlp(source, dst)  # bir video sayfası, doğrudan dosya değil
        size = 0
        with dst.open("wb") as f:
            for chunk in r.iter_content(1 << 20):
                size += len(chunk)
                if size > MAX_DOWNLOAD_BYTES:
                    raise RuntimeError("Kaynak video 2 GB sınırını aşıyor.")
                f.write(chunk)
    return dst


PAGE_HOSTS = ("youtube.com", "youtu.be", "tiktok.com", "instagram.com", "facebook.com", "fb.watch",
              "x.com", "twitter.com", "vimeo.com", "dailymotion.com", "twitch.tv", "reddit.com")


def is_page_url(url):
    """YouTube/TikTok gibi video sayfası mı (doğrudan dosya değil)?"""
    host = (urlparse(url).hostname or "").lower()
    return any(host == h or host.endswith("." + h) for h in PAGE_HOSTS)


def fetch_with_ytdlp(url, dst, runner=subprocess.run):
    """Sayfa bağlantısındaki videoyu yt-dlp ile en çok 720p MP4 olarak indirir."""
    dst = Path(dst)
    tmpl = str(dst.with_suffix("")) + ".%(ext)s"
    cmd = [sys.executable, "-m", "yt_dlp", "--no-playlist", "--no-progress", "-f",
           "bv*[height<=720]+ba/b[height<=720]/bv*+ba/b", "--merge-output-format", "mp4",
           "--max-filesize", str(MAX_DOWNLOAD_BYTES), "-o", tmpl]
    cookies = os.environ.get("YT_COOKIES_FILE")
    if cookies and Path(cookies).is_file():
        cmd += ["--cookies", cookies]
    cmd.append(url)
    print("Kaynak sayfadan indiriliyor (yt-dlp)…", flush=True)
    r = runner(cmd, capture_output=True, text=True)
    if r.returncode != 0 or not dst.exists():
        tail = "\n".join((r.stderr or r.stdout or "").strip().splitlines()[-6:])
        raise RuntimeError("Video bağlantıdan indirilemedi (yt-dlp): " + redact(tail))
    return dst


def extract_wav(video, dst):
    run(["ffmpeg", "-y", "-i", str(video), "-vn", "-ac", "1", "-ar", "16000",
         "-c:a", "pcm_s16le", str(dst)])
    return dst


# ---------------------------------------------------------------- 2) yazıya dökme
def transcribe(wav, model_size="small", language=None):
    from faster_whisper import WhisperModel

    # Diziyi doğrudan ver: faster-whisper 1.1.1, PyAV 15+ ile açılamıyor (metadata_errors, Kaggle 2026-11-27).
    audio = read_wav16k(wav)
    source = audio if audio is not None else str(wav)

    def run(model):
        segs, info = model.transcribe(source, language=language or None, vad_filter=True, beam_size=5)
        # Segmentler tembel üretilir; GPU hatası (ör. libcublas.so.12 yok) burada çıkar.
        return [Segment(s.start, s.end, s.text.strip()) for s in segs if s.text.strip()], info.language

    try:
        import ctranslate2

        if ctranslate2.get_cuda_device_count() > 0:
            return run(WhisperModel(model_size, device="cuda", compute_type="float16"))
    except Exception as e:  # GPU kitaplıkları uyumsuzsa CPU ile baştan yap
        print("UYARI: Whisper GPU'da çalışmadı, CPU kullanılıyor: %s" % redact(e), flush=True)
    return run(WhisperModel(model_size, device="cpu", compute_type="int8"))


def read_wav16k(path):
    """16 kHz mono 16-bit WAV'ı float32 diziye çevirir; başka biçimdeyse None."""
    import wave

    import numpy as np
    try:
        with wave.open(str(path), "rb") as w:
            if w.getframerate() != 16000 or w.getnchannels() != 1 or w.getsampwidth() != 2:
                return None
            data = w.readframes(w.getnframes())
    except (wave.Error, OSError, EOFError):
        return None
    return np.frombuffer(data, dtype="<i2").astype(np.float32) / 32768.0


def merge_short(segments, min_len=1.2, max_gap=0.35, max_len=12.0):
    """Çok kısa parçaları komşusuyla birleştirir; çeviri ve seslendirme daha doğal olur."""
    out = []
    for s in segments:
        if out:
            prev = out[-1]
            short = (prev.end - prev.start) < min_len or (s.end - s.start) < min_len
            if short and s.start - prev.end <= max_gap and s.end - prev.start <= max_len:
                out[-1] = Segment(prev.start, s.end, (prev.text + " " + s.text).strip())
                continue
        out.append(Segment(s.start, s.end, s.text))
    return out


# ---------------------------------------------------------------- 3) çeviri
def llm_config():
    key = os.environ.get("DUB_LLM_API_KEY")
    if not key:
        raise RuntimeError("API ile çeviri için DUB_LLM_API_KEY gerekli.")
    base = os.environ.get("DUB_LLM_BASE_URL", "https://api.groq.com/openai/v1").rstrip("/")
    model = os.environ.get("DUB_LLM_MODEL", "openai/gpt-oss-120b")
    return base, model, key


# Whisper dil kodu → NLLB-200 dil kodu (yerel, ücretsiz çeviri)
NLLB_CODES = {
    "en": "eng_Latn", "de": "deu_Latn", "fr": "fra_Latn", "es": "spa_Latn", "it": "ita_Latn",
    "pt": "por_Latn", "nl": "nld_Latn", "pl": "pol_Latn", "sv": "swe_Latn", "ro": "ron_Latn",
    "ru": "rus_Cyrl", "uk": "ukr_Cyrl", "el": "ell_Grek", "ar": "arb_Arab", "fa": "pes_Arab",
    "he": "heb_Hebr", "hi": "hin_Deva", "ur": "urd_Arab", "ja": "jpn_Jpan", "ko": "kor_Hang",
    "zh": "zho_Hans", "id": "ind_Latn", "az": "azj_Latn", "ka": "kat_Geor", "bg": "bul_Cyrl",
    "kk": "kaz_Cyrl", "uz": "uzn_Latn", "ku": "kmr_Latn", "sq": "als_Latn", "bs": "bos_Latn",
}
NLLB_MODEL = os.environ.get("DUB_NLLB_MODEL", "facebook/nllb-200-distilled-600M")


def choose_translator(env=None):
    """Bütçe yok: anahtar verilmedikçe yerel NLLB kullanılır, hiçbir ücretli API'ye gidilmez."""
    env = os.environ if env is None else env
    mode = env.get("DUB_TRANSLATOR", "auto")
    if mode not in ("auto", "local", "llm"):
        raise ValueError("DUB_TRANSLATOR auto, local veya llm olmalı.")
    if mode == "auto":
        return "llm" if env.get("DUB_LLM_API_KEY") else "local"
    return mode


def translate_local(segments, source_lang, batch=16):
    code = NLLB_CODES.get(source_lang)
    if not code:
        raise RuntimeError("Yerel çeviri '%s' dilini desteklemiyor; --source-lang ver veya "
                           "DUB_LLM_API_KEY ile ücretsiz bir API anahtarı kullan." % source_lang)
    import torch
    from transformers import AutoModelForSeq2SeqLM, AutoTokenizer

    device = "cuda" if torch.cuda.is_available() else "cpu"
    tok = AutoTokenizer.from_pretrained(NLLB_MODEL, src_lang=code)
    model = AutoModelForSeq2SeqLM.from_pretrained(NLLB_MODEL).to(device).eval()
    target = tok.convert_tokens_to_ids("tur_Latn")
    for start in range(0, len(segments), batch):
        part = segments[start:start + batch]
        enc = tok([s.text for s in part], return_tensors="pt", padding=True, truncation=True,
                  max_length=400).to(device)
        with torch.inference_mode():
            out = model.generate(**enc, forced_bos_token_id=target, num_beams=4,
                                 max_new_tokens=256)
        for s, tr in zip(part, tok.batch_decode(out, skip_special_tokens=True)):
            s.tr = tr.strip() or s.text
    del model
    if device == "cuda":
        torch.cuda.empty_cache()
    return segments


# Yerel çeviri dil modeli: Qwen3-4B-Instruct-2507, Apache-2.0 (ticari kullanım serbest). NLLB-200
# CC-BY-NC'dir (yalnızca ticari olmayan); Qwen açılamazsa uyarıyla ona düşülür ve dublaj.json bunu yazar.
LOCAL_LLM = os.environ.get("DUB_LOCAL_LLM", "Qwen/Qwen3-4B-Instruct-2507")
TRANSLATOR_NAMES = {"llm": "api", "qwen": "qwen3-4b-instruct (Apache-2.0)",
                    "nllb": "nllb-200 (CC-BY-NC, ticari değil)"}
TRANSLATOR_USED = None


class LocalChat:
    """Aynı JSON dublaj istemini (build_translate_messages) yerel bir sohbet modeliyle çalıştırır."""

    def __init__(self, model_id=LOCAL_LLM):
        import torch
        from transformers import AutoModelForCausalLM, AutoTokenizer

        self.torch = torch
        cuda = torch.cuda.is_available()
        dtype = (torch.bfloat16 if torch.cuda.is_bf16_supported() else torch.float16) if cuda else torch.float32
        self.tok = AutoTokenizer.from_pretrained(model_id)
        self.model = AutoModelForCausalLM.from_pretrained(
            model_id, dtype=dtype, device_map="auto" if cuda else None).eval()

    def __call__(self, messages):
        enc = self.tok.apply_chat_template(messages, add_generation_prompt=True, return_dict=True,
                                           return_tensors="pt")
        ids = enc["input_ids"].to(self.model.device)
        with self.torch.inference_mode():
            out = self.model.generate(ids, max_new_tokens=3000, do_sample=False,
                                      repetition_penalty=1.05)
        return self.tok.decode(out[0][ids.shape[-1]:], skip_special_tokens=True)

    def close(self):
        del self.model
        if self.torch.cuda.is_available():
            self.torch.cuda.empty_cache()


def translate_qwen(segments, source_lang, chat_factory=LocalChat):
    chat_fn = chat_factory()
    try:
        return translate(segments, source_lang, chat_fn=chat_fn)
    finally:
        if hasattr(chat_fn, "close"):
            chat_fn.close()


def local_translator(env=None):
    env = os.environ if env is None else env
    v = (env.get("DUB_LOCAL_TRANSLATOR") or "qwen").strip().lower()
    if v not in ("qwen", "nllb"):
        raise ValueError("DUB_LOCAL_TRANSLATOR qwen veya nllb olmalı.")
    return v


def translate_offline(segments, source_lang, qwen_fn=None, nllb_fn=None):
    """Anahtarsız çeviri: önce ticari kullanıma açık Qwen, olmazsa NLLB (uyarıyla)."""
    global TRANSLATOR_USED
    qwen_fn = qwen_fn or translate_qwen
    nllb_fn = nllb_fn or translate_local
    if local_translator() == "qwen":
        try:
            qwen_fn(segments, source_lang)
            TRANSLATOR_USED = "qwen"
            return segments
        except Exception as e:  # bellek, indirme, bozuk JSON: NLLB ile devam
            print("UYARI: yerel Qwen çevirisi olmadı (%s); NLLB-200'e geçiliyor "
                  "(ticari olmayan lisans)." % redact(e), flush=True)
    nllb_fn(segments, source_lang)
    TRANSLATOR_USED = "nllb"
    return segments


def translate_any(segments, source_lang, llm_fn=None, local_fn=None):
    global TRANSLATOR_USED
    llm_fn = llm_fn or translate
    local_fn = local_fn or translate_offline
    if choose_translator() == "llm":
        try:
            llm_fn(segments, source_lang)
            TRANSLATOR_USED = "llm"
            return segments
        except (RuntimeError, ValueError, KeyError) as e:
            print("UYARI: API ile çeviri olmadı (%s); yerel çeviriye geçiliyor." % redact(e),
                  flush=True)
    result = local_fn(segments, source_lang)
    if local_fn is not translate_offline:
        TRANSLATOR_USED = "local"
    return result


def build_translate_messages(items, source_lang):
    payload = [{"i": i, "t": t, "sn": round(d, 1)} for i, t, d in items]
    system = ("Profesyonel dublaj çevirmenisin. Metinleri doğal, konuşma dilinde Türkçeye çevir. "
              "Her satır verilen süre (sn, saniye) içinde rahat okunabilecek uzunlukta olsun; "
              "gerekirse kısalt ama anlamı koru. Özel isimleri değiştirme. Yalnızca JSON döndür.")
    user = ("Kaynak dil: %s. Aşağıdaki her öğeyi çevir ve aynı 'i' ile döndür. Biçim: "
            '{"items":[{"i":0,"tr":"..."}]}\n%s' % (source_lang or "bilinmiyor",
                                                    json.dumps(payload, ensure_ascii=False)))
    return [{"role": "system", "content": system}, {"role": "user", "content": user}]


def parse_translation(raw, expected_ids):
    raw = raw.strip()
    m = re.search(r"\{.*\}", raw, re.S)
    if not m:
        raise ValueError("Çeviri yanıtında JSON yok.")
    obj = json.loads(m.group(0))
    got = {int(x["i"]): str(x.get("tr", "")).strip() for x in obj.get("items", [])}
    missing = [i for i in expected_ids if not got.get(i)]
    if missing:
        raise ValueError("Çeviride eksik satırlar: %s" % missing[:10])
    return {i: got[i] for i in expected_ids}


def retry_wait(status, retry_after, attempt):
    """429/5xx için bekleme süresi (sn); None = yeniden deneme yok."""
    if status != 429 and status < 500:
        return None
    try:
        wait = float(retry_after)
    except (TypeError, ValueError):
        wait = 5.0 * (2 ** attempt)
    return min(max(wait, 1.0), 60.0)


def chat(messages, timeout=180, attempts=5, sleep=None):
    import time

    sleep = sleep or time.sleep
    base, model, key = llm_config()
    body = {"model": model, "temperature": 0.3, "messages": messages}
    for attempt in range(attempts):
        try:
            r = requests.post(base + "/chat/completions", json=body, timeout=timeout,
                              headers={"Authorization": "Bearer " + key})
        except requests.RequestException as e:
            raise RuntimeError("Çeviri isteği başarısız: " + redact(e)) from None
        wait = retry_wait(r.status_code, r.headers.get("retry-after"), attempt)
        if wait is not None and attempt + 1 < attempts:
            print("Çeviri API'si HTTP %d, %.0f sn sonra yeniden deneniyor…"
                  % (r.status_code, wait), flush=True)
            sleep(wait)
            continue
        if r.status_code >= 400:
            raise RuntimeError("Çeviri isteği başarısız: HTTP %d" % r.status_code)
        return r.json()["choices"][0]["message"]["content"] or ""
    raise RuntimeError("Çeviri isteği başarısız.")


def translate(segments, source_lang, chat_fn=chat):
    for start in range(0, len(segments), TRANSLATE_BATCH):
        batch = segments[start:start + TRANSLATE_BATCH]
        items = [(start + k, s.text, s.end - s.start) for k, s in enumerate(batch)]
        ids = [i for i, _, _ in items]
        try:
            result = parse_translation(chat_fn(build_translate_messages(items, source_lang)), ids)
        except ValueError:
            # Toplu yanıt bozuksa satır satır dene.
            result = {}
            for item in items:
                result.update(parse_translation(
                    chat_fn(build_translate_messages([item], source_lang)), [item[0]]))
        for i in ids:
            segments[i].tr = result[i]
    return segments


# ---------------------------------------------------------------- 4) seslendirme
def tts_edge(text, dst, voice):
    import edge_tts

    async def go():
        await edge_tts.Communicate(text, voice, proxy=os.environ.get("HTTPS_PROXY")).save(str(dst))
    asyncio.run(go())


def speed_for(duration, slot, max_speed=MAX_SPEEDUP):
    """Seslendirme yuvasına sığmak için gereken hızlandırma (1.0 = değişmez)."""
    if slot <= 0 or duration <= slot:
        return 1.0
    return min(max_speed, duration / slot)


def build_timeline(starts, durations):
    """Her klibin başlangıcını hesaplar; taşan klip sonrakileri iter, üst üste binme olmaz."""
    cursor, out = 0.0, []
    for s, d in zip(starts, durations):
        at = max(s, cursor)
        out.append(at)
        cursor = at + d
    return out


def to_wav(src, dst, speed=1.0):
    af = "aresample=%d" % SAMPLE_RATE
    if speed > 1.001:
        af = "atempo=%.3f,%s" % (speed, af)
    run(["ffmpeg", "-y", "-i", str(src), "-af", af, "-ac", "1", "-c:a", "pcm_s16le", str(dst)])
    return dst


def silence(dst, seconds):
    run(["ffmpeg", "-y", "-f", "lavfi", "-i", "anullsrc=r=%d:cl=mono" % SAMPLE_RATE,
         "-t", "%.3f" % seconds, "-c:a", "pcm_s16le", str(dst)])
    return dst


def voice_track(segments, total, tts_fn, voice, workdir, voice_of=None, ext="mp3"):
    """voice_of(segment) verilirse her satırın sesi ondan alınır (ör. konuşmacıya göre)."""
    workdir.mkdir(parents=True, exist_ok=True)
    clips, durs = [], []
    for i, s in enumerate(segments):
        raw = workdir / ("raw_%04d.%s" % (i, ext))  # ext=wav (ses klonu) olunca tts_*.wav ile çakışmasın
        tts_fn(s.tr, raw, voice_of(s) if voice_of else voice)
        slot_end = segments[i + 1].start if i + 1 < len(segments) else total
        speed = speed_for(media_duration(raw), slot_end - s.start)
        wav = to_wav(raw, workdir / ("tts_%04d.wav" % i), speed)
        clips.append(wav)
        durs.append(media_duration(wav))
    places = build_timeline([s.start for s in segments], durs)
    parts, cursor = [], 0.0
    for i, (clip, at, d) in enumerate(zip(clips, places, durs)):
        if at - cursor > 0.01:
            parts.append(silence(workdir / ("gap_%04d.wav" % i), at - cursor))
        parts.append(clip)
        cursor = at + d
    if total - cursor > 0.01:
        parts.append(silence(workdir / "gap_end.wav", total - cursor))
    listing = workdir / "concat.txt"
    listing.write_text("".join("file '%s'\n" % p.resolve() for p in parts), encoding="utf-8")
    track = OUT / "dublaj.wav"
    run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(listing),
         "-c:a", "pcm_s16le", str(track)])
    return track, places, durs


# ---------------------------------------------------------------- 5) birleştirme
def write_srt(segments, places, durs, dst):
    lines = []
    for n, (s, at, d) in enumerate(zip(segments, places, durs), 1):
        lines += [str(n), stamp(at) + " --> " + stamp(at + d), s.tr, ""]
    Path(dst).write_text("\n".join(lines), encoding="utf-8")
    return dst


AI_LABEL = "Yapay zekâ ile dublajlandı"
FONT = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"


def _filter_path(p):
    return str(Path(p).resolve()).replace("\\", "/").replace(":", "\\:").replace("'", "\\'")


def mix(video, track, srt, dst, original_volume=0.12, burn=False, background=None,
        label=None):
    """Görüntü + Türkçe ses (+ ayrıştırılmış müzik/efekt veya kısılmış orijinal ses).

    background: konuşmasız arka plan sesi (Demucs). Verilirse orijinal ses kullanılmaz.
    label: verilirse köşeye küçük, kalıcı bir yazı eklenir (yapay zekâ etiketi).
    """
    cmd = ["ffmpeg", "-y", "-i", str(video), "-i", str(track)]
    if background:
        cmd += ["-i", str(background)]
        fc = ("[2:a]aresample=48000[bg];[1:a]aresample=48000[fg];"
              "[bg][fg]amix=inputs=2:duration=first:normalize=0[a]")
    elif has_audio(video) and original_volume > 0:
        fc = ("[0:a]aresample=48000,volume=%.3f[bg];[1:a]aresample=48000[fg];"
              "[bg][fg]amix=inputs=2:duration=first:normalize=0[a]" % original_volume)
    else:
        fc = "[1:a]aresample=48000[a]"
    vf = []
    if burn:
        style = ("FontName=DejaVu Sans,FontSize=16,Bold=1,PrimaryColour=&H00FFFFFF,"
                 "OutlineColour=&H00101010,BorderStyle=1,Outline=2,Alignment=2,MarginV=40")
        vf.append("subtitles='%s':force_style='%s'" % (_filter_path(srt), style))
    if label:
        font = ("fontfile='%s':" % _filter_path(FONT)) if Path(FONT).exists() else ""
        vf.append("drawtext=%stext='%s':fontcolor=white@0.85:fontsize=h/34:"
                  "box=1:boxcolor=black@0.45:boxborderw=8:x=w*0.03:y=h*0.03" % (font, label))
    if vf:
        fc += ";[0:v]" + ",".join(vf + [SCALE_720]) + "[v]"
        cmd += ["-filter_complex", fc, "-map", "[v]", "-map", "[a]"] + VIDEO_720
    else:
        n = 3 if background else 2
        fc += ";[0:v]" + SCALE_720 + "[v]"
        cmd += ["-i", str(srt), "-filter_complex", fc, "-map", "[v]", "-map", "[a]",
                "-map", "%d:s:0" % n] + VIDEO_720 + ["-c:s", "mov_text",
                "-metadata:s:s:0", "language=tur"]
    cmd += ["-c:a", "aac", "-b:a", "160k", "-metadata:s:a:0", "language=tur",
            "-metadata", "comment=" + AI_LABEL, "-t", "%.3f" % media_duration(video), "-movflags", "+faststart", str(dst)]
    run(cmd)
    return dst


# ---------------------------------------------------------------- giriş
def main(argv=None):
    ap = argparse.ArgumentParser(description="Videoyu Türkçeye dublajlar.")
    ap.add_argument("source", help="Video dosyası veya doğrudan MP4 bağlantısı")
    ap.add_argument("--source-lang", default=os.environ.get("DUB_SOURCE_LANG", ""),
                    help="Kaynak dil kodu (ör. en); boşsa otomatik algılanır")
    ap.add_argument("--whisper-model", default=os.environ.get("DUB_WHISPER_MODEL", "small"))
    ap.add_argument("--voice", default=os.environ.get("DUB_VOICE", ""))
    ap.add_argument("--original-volume", type=float,
                    default=float(os.environ.get("DUB_ORIGINAL_VOLUME", "0.12")))
    ap.add_argument("--burn-subtitles", action="store_true",
                    default=os.environ.get("DUB_BURN_SUBTITLES", "") == "true")
    a = ap.parse_args(argv)

    OUT.mkdir(parents=True, exist_ok=True)
    voice = a.voice or "tr-TR-AhmetNeural"
    tts_fn = tts_edge

    video = fetch_source(a.source)
    total = media_duration(video)
    if total > MAX_SECONDS:
        raise RuntimeError("Video %.0f sn; sınır %.0f sn (DUB_MAX_SECONDS)." % (total, MAX_SECONDS))
    if not has_audio(video):
        raise RuntimeError("Kaynak videoda ses yok; dublajlanacak konuşma bulunamadı.")

    wav = extract_wav(video, OUT / "source_16k.wav")
    segments, lang = transcribe(wav, a.whisper_model, a.source_lang)
    if not segments:
        raise RuntimeError("Videoda konuşma algılanmadı.")
    segments = merge_short(segments)
    print("Algılanan dil: %s, %d parça" % (lang, len(segments)), flush=True)

    if lang == "tr":
        for s in segments:
            s.tr = s.text
    else:
        translate_any(segments, lang)

    track, places, durs = voice_track(segments, total, tts_fn, voice, OUT / "parts")
    srt = write_srt(segments, places, durs, OUT / "dublaj_tr.srt")
    final = mix(video, track, srt, OUT / "video_dublaj.mp4", a.original_volume,
                a.burn_subtitles)
    (OUT / "dublaj.json").write_text(json.dumps({
        "source_language": lang, "segments": len(segments), "seconds": round(total, 1),
        "tts": "edge", "voice": voice,
        "lines": [{"start": round(p, 2), "src": s.text, "tr": s.tr}
                  for s, p in zip(segments, places)],
    }, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps({"video": str(final), "language": lang, "segments": len(segments),
                      "seconds": round(total, 1)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
