"""Yapay zekâ parçaları: Gemini sesi, Groq Whisper kelime zamanları, Cloudflare/Pollinations görselleri.

Hepsi ücretsiz katmanlarla çalışır ve hepsinin bir yedeği var; bir servis düşerse video yine üretilir:
  ses      Gemini TTS (GEMINI_API_KEY)                 → yoksa edge-tts (video_pipeline.get_audio)
  zaman    Groq Whisper kelime zamanları (DUB_LLM_API_KEY) → yoksa metni süreye eşit böl
  görsel   Cloudflare Workers AI Flux (CLOUDFLARE_*)      → Pollinations (POLLINATIONS_TOKEN) → Pixabay stok video
"""
import base64, difflib, json, os, re, subprocess, time, unicodedata, urllib.parse
from pathlib import Path

import requests

GEMINI = "https://generativelanguage.googleapis.com/v1beta"
GEMINI_VOICES = {"erkek": "Charon", "kadın": "Kore", "kadin": "Kore"}
# Talimat göndermiyoruz: model talimatı da sesli okuyordu ("Aşağıdaki metni okuyacağım…", 2026-11-26).
# İstenirse VIDEO_TTS_STYLE ile kısa bir İngilizce yön verilebilir (ör. "Say warmly:"); baştaki fazlalığı
# trim_intro yine keser.


class AIError(Exception):
    pass


# --- Gemini TTS -----------------------------------------------------------------------------

def gemini_tts_model(key, http=requests):
    """/models içinden en yeni 'flash ... tts' modelini seçer (adlar değiştiği için sabitlenmez)."""
    pinned = (os.environ.get("GEMINI_TTS_MODEL") or "").strip()
    if pinned:
        return pinned
    r = http.get(GEMINI + "/models", params={"key": key, "pageSize": 200}, timeout=30)
    r.raise_for_status()
    names = [m["name"].split("/")[-1] for m in r.json().get("models", [])
             if "tts" in m.get("name", "") and "generateContent" in (m.get("supportedGenerationMethods") or ["generateContent"])]
    if not names:
        raise AIError("Gemini'de TTS modeli yok")

    def rank(n):  # flash > pro (ücretsiz kota), kararlı > önizleme, yüksek sürüm > düşük
        ver = [int(x) for x in re.findall(r"\d+", n.split("-tts")[0])[:2]]
        return ("flash" in n, "lite" not in n, "preview" not in n, ver)
    return sorted(names, key=rank)[-1]


def gemini_tts(text, voice_key, out_mp3, key, http=requests):
    model = gemini_tts_model(key, http)
    style = (os.environ.get("VIDEO_TTS_STYLE") or "").strip()
    body = {"contents": [{"parts": [{"text": (style + " " + text) if style else text}]}],
            "generationConfig": {"responseModalities": ["AUDIO"], "speechConfig": {"voiceConfig": {"prebuiltVoiceConfig": {
                "voiceName": os.environ.get("VIDEO_GEMINI_VOICE") or GEMINI_VOICES.get(voice_key, "Charon")}}}}}
    last = None
    for attempt in range(3):  # Google yoğunlukta 503/429 verebiliyor
        r = http.post(f"{GEMINI}/models/{model}:generateContent", params={"key": key}, json=body, timeout=180)
        if r.status_code in (429, 500, 503):
            last = r.status_code; time.sleep(4 * (attempt + 1)); continue
        r.raise_for_status()
        part = r.json()["candidates"][0]["content"]["parts"][0]["inlineData"]
        rate = int((re.search(r"rate=(\d+)", part.get("mimeType", "")) or [0, 24000])[1])
        pcm = Path(out_mp3).with_suffix(".pcm"); pcm.write_bytes(base64.b64decode(part["data"]))
        cmd = ["ffmpeg", "-y", "-v", "error", "-f", "s16le", "-ar", str(rate), "-ac", "1", "-i", str(pcm)]
        tail = ["-c:a", "libmp3lame", "-b:a", "192k", str(out_mp3)]
        if subprocess.run(cmd + ["-af", "loudnorm=I=-15:TP=-1.5"] + tail).returncode != 0:  # ses seviyesini eşitle
            subprocess.run(cmd + tail, check=True)
        return model
    raise AIError(f"Gemini TTS HTTP {last}")


# --- Groq Whisper kelime zamanları ----------------------------------------------------------

def whisper_words(audio_path, key, http=requests):
    with open(audio_path, "rb") as f:
        r = http.post("https://api.groq.com/openai/v1/audio/transcriptions", headers={"Authorization": "Bearer " + key},
                      files={"file": (Path(audio_path).name, f, "audio/mpeg")},
                      data={"model": os.environ.get("APEX_WHISPER_MODEL", "whisper-large-v3-turbo"), "language": "tr",
                            "response_format": "verbose_json", "timestamp_granularities[]": "word"}, timeout=180)
    r.raise_for_status()
    data = r.json()
    words = [(float(w["start"]), float(w["end"]), str(w["word"]).strip()) for w in data.get("words") or [] if str(w.get("word", "")).strip()]
    if not words:  # kelime zamanı yoksa cümle (segment) zamanlarını kelimelere böl
        for seg in data.get("segments") or []:
            toks = str(seg.get("text", "")).split()
            if not toks:
                continue
            s0, s1 = float(seg["start"]), float(seg["end"])
            step = (s1 - s0) / len(toks)
            words += [(s0 + i * step, s0 + (i + 1) * step, t) for i, t in enumerate(toks)]
    print("Whisper: %d kelime zamanı (%s)" % (len(words), "kelime" if data.get("words") else "cümle"))
    return words


def norm(w):
    w = unicodedata.normalize("NFKD", w.lower().replace("ı", "i")).encode("ascii", "ignore").decode()
    return re.sub(r"[^a-z0-9]", "", w)


def align_words(script, heard):
    """Senaryonun kendi kelimelerine (doğru yazım ve noktalama) Whisper'ın duyduğu zamanları verir."""
    words = script.split()
    if not words or not heard:
        return []
    a, b = [norm(w) for w in words], [norm(h[2]) for h in heard]
    times = [None] * len(words)
    for blk in difflib.SequenceMatcher(None, a, b, autojunk=False).get_matching_blocks():
        for k in range(blk.size):
            times[blk.a + k] = heard[blk.b + k][:2]
    # Eşleşmeyenleri komşu zamanlar arasına yay.
    end = heard[-1][1]
    i = 0
    while i < len(words):
        if times[i] is not None:
            i += 1; continue
        j = i
        while j < len(words) and times[j] is None:
            j += 1
        lo = times[i - 1][1] if i > 0 else 0.0
        hi = times[j][0] if j < len(words) else end
        step = max(0.05, (hi - lo) / (j - i))
        for k in range(i, j):
            times[k] = (lo + (k - i) * step, lo + (k - i + 1) * step)
        i = j
    return [(s, e, w) for (s, e), w in zip(times, words)]


# --- Görseller ------------------------------------------------------------------------------

IMAGE_STYLE = ("cinematic still, dramatic lighting, rich colors, ultra detailed, photorealistic, shallow depth of field, "
               "vertical 9:16 composition with the main subject centered, no text, no letters, no watermark, no logo")


# 3D anlatım (explainer): fotoğraf değil, temiz bir 3D animasyon karesi.
RENDER3D_STYLE = ("high quality 3D animation frame, rendered in Unreal Engine 5, clean geometry, physically based materials, "
                  "global illumination, crisp details, educational engineering visualization, "
                  "vertical 9:16 composition with the main subject centered, no text, no letters, no labels, no watermark, no logo")


def styled(prompt, vertical=True, render3d=False):
    base = RENDER3D_STYLE if render3d else IMAGE_STYLE
    style = base if vertical else base.replace("vertical 9:16 composition with the main subject centered", "wide 16:9 composition")
    return prompt.strip().rstrip(".")[:max(200, 900 - len(style) - 2)] + ", " + style  # üslup ("no text") hiç kesilmesin


def cloudflare_image(prompt, path, http=requests, model=None):
    account = (os.environ.get("CLOUDFLARE_ACCOUNT_ID") or "").strip()
    token = (os.environ.get("CLOUDFLARE_AI_TOKEN") or os.environ.get("CLOUDFLARE_API_TOKEN") or "").strip()
    if not account or not token:
        raise AIError("Cloudflare anahtarı yok")
    model = model or os.environ.get("CLOUDFLARE_IMAGE_MODEL", "@cf/black-forest-labs/flux-1-schnell")
    r = http.post(f"https://api.cloudflare.com/client/v4/accounts/{account}/ai/run/{model}",
                  headers={"Authorization": "Bearer " + token}, json={"prompt": prompt, "steps": 8}, timeout=120)  # sunucudaki çalışan istekle aynı
    if "image/" in r.headers.get("content-type", ""):
        Path(path).write_bytes(r.content); return "cloudflare"
    data = r.json()
    if not r.ok or not data.get("success", True):
        msg = "; ".join(str(e.get("message", ""))[:100] for e in (data.get("errors") or []) if isinstance(e, dict))
        raise AIError("Cloudflare HTTP %d %s" % (r.status_code, msg))
    Path(path).write_bytes(base64.b64decode(data["result"]["image"])); return "cloudflare"


def pollinations_image(prompt, path, w, h, http=requests):
    token = (os.environ.get("POLLINATIONS_TOKEN") or "").strip()
    if not token:  # 2026-11-26: anonim istekler 402 Payment Required alıyor
        raise AIError("Pollinations anahtarı yok")
    url = ("https://image.pollinations.ai/prompt/" + urllib.parse.quote(prompt) +
           f"?width={w}&height={h}&nologo=true&private=true&model=flux&seed={int.from_bytes(os.urandom(3), 'big')}")
    r = http.get(url, headers={"Authorization": "Bearer " + token}, timeout=150)
    r.raise_for_status()
    if "image/" not in r.headers.get("content-type", "image/"):
        raise AIError("Pollinations görsel döndürmedi")
    Path(path).write_bytes(r.content); return "pollinations"


def make_images(prompts, out_dir, w, h, http=requests, wide=None, render3d=False):
    """Her sahne için bir görsel, sahne sırasıyla. Cloudflare Flux → (ör. yanlış 'NSFW' reddinde) Cloudflare SDXL →
    Pollinations. Tek tük olmayan sahne komşusunun görselini alır (sıra kaymaz, bütün görseller boşa gitmez,
    2026-11-27: 13 sahneden 1'i reddedildi diye video stok klibe düşmüştü). Çoğu olmazsa boş liste (stok videoya düşülür)."""
    slots, engines = [], []
    use_cf, use_poll = True, True
    # SDXL Lightning, 2026-11-27'de kaldırıldı (HTTP 410); bir model kaldırılırsa o çalışmada bir daha denenmez.
    fallback_model = os.environ.get("CLOUDFLARE_IMAGE_FALLBACK_MODEL", "@cf/stabilityai/stable-diffusion-xl-base-1.0")
    for i, p in enumerate(prompts):
        path = Path(out_dir) / ("img_%02d.jpg" % i)
        prompt = styled(p, (h > w) if wide is None else not wide, render3d)
        engine = None
        if use_cf:
            for model in (None, fallback_model):
                if model == "":
                    continue
                try:
                    engine = cloudflare_image(prompt, path, http, model)
                    break
                except Exception as e:
                    msg = str(e)
                    print("Görsel %d: Cloudflare%s olmadı: %s" % (i + 1, "" if model is None else " (yedek)", msg[:120]))
                    if isinstance(e, AIError) and ("yok" in msg or "HTTP 429" in msg):  # anahtar yok / günlük ücretsiz kota bitti
                        use_cf = False
                        break
                    if model and "HTTP 410" in msg:  # yedek model kaldırılmış
                        fallback_model = ""
        if not engine and use_poll:
            try:
                engine = pollinations_image(prompt, path, w if w <= 1080 else 1080, h if h <= 1920 else 1920, http)
            except Exception as e:
                print("Görsel %d: Pollinations olmadı: %s" % (i + 1, str(e)[:120]))
                use_poll = "yok" not in str(e)
                engine = None
        ok = bool(engine) and path.exists() and path.stat().st_size > 5000
        slots.append(path if ok else None)
        if ok:
            engines.append(engine)
    done = [x for x in slots if x]
    print("Görseller: %d/%d hazır %s" % (len(done), len(prompts), sorted(set(engines))))
    if len(done) < max(2, len(prompts) // 2):  # çoğu başarısızsa görsel yolunu bırak
        return [], []
    return fill_gaps(slots), engines


def fill_gaps(slots):
    """Olmayan sahneye önceki (yoksa sonraki) sahnenin görseli."""
    out, last = [], None
    for x in slots:
        last = x or last
        out.append(last)
    first = next(x for x in slots if x)
    return [x or first for x in out]


MOTIONS = ("zoom_in", "zoom_out", "pan_left", "pan_right")


def band_geometry(w, h):
    """Hikâye düzeni (dikey): ortada 16:9 görsel bandı; altında cümle."""
    bh = int(round(w * 9 / 16 / 2)) * 2
    top = int(h * 0.30) // 2 * 2
    return bh, top


def band_filter(w, h, take, motion, src="[0:v]"):
    """Arka planda aynı görüntünün karartılmış bulanık hali, ortada 16:9 bantta görüntünün kendisi (yavaş hareketle)."""
    bh, top = band_geometry(w, h)
    if motion == "zoom_out":
        z = f"(1.10-0.10*t/{take:.2f})"
    else:
        z = f"(1+0.10*t/{take:.2f})"
    if motion in ("pan_left", "pan_right"):
        x = f"(iw-ow)*t/{take:.2f}" if motion == "pan_right" else f"(iw-ow)*(1-t/{take:.2f})"
        move = f"scale={int(w * 1.12) // 2 * 2}:-2:flags=bicubic,crop={w}:{bh}:x='{x}':y='(ih-oh)/2'"
    else:
        move = f"scale=w='trunc({w}*{z}/2)*2':h=-2:eval=frame:flags=bicubic,crop={w}:{bh}"
    return (f"{src}split=2[a][b];"
            f"[a]scale={w // 4}:{h // 4}:force_original_aspect_ratio=increase,crop={w // 4}:{h // 4},boxblur=12:2,"
            f"scale={w}:{h},eq=brightness=-0.30:saturation=0.75,setsar=1[bg];"
            f"[b]scale={w}:{bh}:force_original_aspect_ratio=increase:flags=lanczos,crop={w}:{bh},setsar=1,{move},"
            f"eq=contrast=1.04:saturation=1.08[fg];"
            f"[bg][fg]overlay=0:{top},fps=30,format=yuv420p[v]")


def still_filter(w, h, take, motion):
    """Durağan görsele yumuşak hareket: büyütüp kırpar; kayma t'ye göre (titremesiz, her kare yeniden hesaplanır)."""
    base = f"scale={w}:{h}:force_original_aspect_ratio=increase:flags=lanczos,crop={w}:{h},setsar=1"
    if motion == "zoom_in":
        z = f"(1+0.12*t/{take:.2f})"
        move = f"scale=w='trunc({w}*{z}/2)*2':h=-2:eval=frame:flags=bicubic,crop={w}:{h}"
    elif motion == "zoom_out":
        z = f"(1.12-0.12*t/{take:.2f})"
        move = f"scale=w='trunc({w}*{z}/2)*2':h=-2:eval=frame:flags=bicubic,crop={w}:{h}"
    else:
        x = f"(iw-ow)*t/{take:.2f}" if motion == "pan_right" else f"(iw-ow)*(1-t/{take:.2f})"
        move = f"scale={int(w * 1.14) // 2 * 2}:-2:flags=bicubic,crop={w}:{h}:x='{x}':y='(ih-oh)/2'"
    return base + "," + move + ",eq=contrast=1.05:saturation=1.12,vignette=PI/6,fps=30,format=yuv420p"


def intro_end(script, heard):
    """Seslendirme senaryodan önce fazladan söz içeriyorsa (ör. talimatı okuduysa) senaryonun başladığı saniye."""
    first = [norm(w) for w in script.split()[:3]]
    if not heard or not first:
        return 0.0
    toks = [norm(h[2]) for h in heard]
    for i in range(min(len(toks), 25)):
        if toks[i:i + len(first)] == first or (toks[i] == first[0] and i + 1 < len(toks) and toks[i + 1] == first[1]):
            return heard[i][0] if i >= 2 else 0.0  # bir-iki kelimelik tanıma farkını kesme
    return 0.0


def trim_audio(path, start):
    """Sesin başından start saniyeyi keser (senaryo dışı giriş)."""
    tmp = Path(path).with_name("voice_trim.mp3")
    subprocess.run(["ffmpeg", "-y", "-v", "error", "-ss", "%.3f" % max(0.0, start - 0.12), "-i", str(path),
                    "-c:a", "libmp3lame", "-b:a", "192k", str(tmp)], check=True)
    tmp.replace(path)


def tr_upper(s):
    return s.replace("i", "İ").replace("ı", "I").upper()
