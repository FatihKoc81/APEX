"""Türkçe kısa video üretimi (APEX'in Video panelinden veya Actions'tan elle).

Konu/talimat → senaryo (ücretsiz Groq, yoksa OpenAI) → seslendirme (edge-tts, ücretsiz) →
Pixabay görüntüleri (anahtar yoksa düz arka plan) → altyazılı MP4 (9:16 veya 16:9).

Ortam değişkenleri (hepsi isteğe bağlı):
  VIDEO_PROMPT    konu veya talimat; boşsa ilgi çekici bir konu seçilir
  VIDEO_ASPECT    "9:16" (varsayılan) veya "16:9"
  VIDEO_DURATION  saniye, 15–180 (varsayılan 60)
  VIDEO_VOICE     "erkek" (varsayılan) veya "kadın"
  DUB_LLM_API_KEY / GROQ_API_KEY, OPENAI_API_KEY, PIXABAY_API_KEY
"""
import asyncio, json, math, os, re, subprocess
from pathlib import Path
import requests

import video_ai as ai

OUT = Path("output")
VOICES = {"erkek": "tr-TR-AhmetNeural", "kadın": "tr-TR-EmelNeural", "kadin": "tr-TR-EmelNeural"}
WORDS_PER_SECOND = 2.4  # Gemini / +12% edge-tts Türkçe anlatım ~2.4 kelime/sn
SCENE_SECONDS = 3.0     # yapay zekâ görseli başına süre


def settings(env=os.environ):
    aspect = "16:9" if env.get("VIDEO_ASPECT", "").strip() == "16:9" else "9:16"
    try:
        duration = int(float(env.get("VIDEO_DURATION") or 60))
    except ValueError:
        duration = 60
    duration = max(15, min(180, duration))
    voice_key = "kadın" if env.get("VIDEO_VOICE", "").strip().lower() in ("kadın", "kadin") else "erkek"
    voice = VOICES[voice_key]
    prompt = (env.get("VIDEO_PROMPT") or "").strip()[:1500]
    return {"prompt": prompt, "aspect": aspect, "duration": duration, "voice": voice, "voice_key": voice_key}


def frame_size(aspect):
    return (1920, 1080) if aspect == "16:9" else (1080, 1920)


def word_range(duration):
    # Gemini anlatıcısı daha sakin konuşuyor (30 sn'lik metin 37,6 sn sürdü): ~2.0 kelime/sn.
    wps = 2.0 if (os.environ.get("GEMINI_API_KEY") and os.environ.get("VIDEO_TTS", "gemini") == "gemini") else WORDS_PER_SECOND
    target = round(duration * wps)
    return max(25, round(target * 0.85)), max(30, round(target * 1.05))


# Saatlik otomatik yayında (VIDEO_MODE=auto, konu boş) her saat başka bir alan seçilir; aynı
# konunun art arda gelmesini önler.
AUTO_TOPICS = (
    "Tarihte az bilinen, doğrulanabilir bir olay",
    "Günlük hayatta işe yarayan bir bilim gerçeği",
    "Otomobil dünyasından şaşırtıcı ama doğru bir bilgi",
    "Uzay ve gökyüzü hakkında doğrulanabilir bir merak konusu",
    "Teknolojinin bir icadının ortaya çıkış hikâyesi",
    "Hayvanlar dünyasından gerçek ve şaşırtıcı bir davranış",
    "Türkiye'nin bir şehrine ait az bilinen gerçek bir bilgi",
    "İnsan beyni ve psikolojisiyle ilgili kanıtlanmış bir bulgu",
    "Dünyadan ilginç ama doğru bir coğrafya bilgisi",
    "Para ve ekonomiyle ilgili günlük hayata dokunan doğru bir bilgi",
)


def auto_topic(hour):
    return AUTO_TOPICS[hour % len(AUTO_TOPICS)]


def scene_count(duration):
    return max(4, min(24, math.ceil(duration / SCENE_SECONDS)))


def story_prompt(cfg, hour=None):
    lo, hi = word_range(cfg["duration"])
    if not cfg["prompt"] and os.environ.get("VIDEO_MODE", "").strip() == "auto":
        import time
        cfg = {**cfg, "prompt": auto_topic(time.gmtime().tm_hour if hour is None else hour)}
    topic = cfg["prompt"] or "Tarih, teknoloji, bilim, uzay, otomobil veya ilginç bilgiler arasından özgün, doğrulanabilir bir konu seç."
    shape = "yatay (16:9) YouTube videosu" if cfg["aspect"] == "16:9" else "dikey (9:16) kısa video (TikTok, Reels, Shorts)"
    return (
        f"Konu / talimat: {topic}\n\n"
        f"Bunun için {cfg['duration']} saniyelik, izleyeni sonuna kadar tutan Türkçe {shape} yaz. Anlatım {lo}-{hi} kelime.\n"
        "Kurallar:\n"
        "1. İLK CÜMLE (kanca): en fazla 9 kelime, şaşırtıcı bir gerçek, rakam ya da 'çoğu kişi bunu yanlış biliyor' "
        "türü bir merak açığı. Asla 'Merhaba', 'Bugün', 'Hiç düşündünüz mü' ile başlama.\n"
        "2. Gövde: 3 somut, doğrulanabilir ve az bilinen bilgi; her birinde bir rakam, tarih, isim ya da karşılaştırma olsun. "
        "Bilgiler giderek daha şaşırtıcı olsun; aralarına 'ama asıl ilginç olan…', 'dahası…' gibi geçişler koy.\n"
        "3. Cümleler kısa (en fazla 12 kelime), konuşma dilinde, enerjik; sen diye hitap et. Liste numarası söyleme.\n"
        "4. Son: tek cümlelik çarpıcı bir kapanış ve yorumlara yazdıracak tek bir soru.\n"
        "5. Doğrulanmamış iddia, politik propaganda ve yalan clickbait yok.\n"
        f"6. {scene_count(cfg['duration'])} adet image_prompts yaz: anlatımın sırasıyla her ~3 saniyesini gösteren, "
        "konuya birebir uyan, sinematik, ayrıntılı İngilizce görsel tarifi (özne, ortam, ışık, açı); yazı, logo, gerçek kişi adı yok.\n"
        "Yalnızca JSON döndür: "
        '{"title":"ekrana büyük yazılacak 3-6 kelimelik merak uyandıran kanca (soru veya şaşırtıcı iddia)",'
        '"script":"seslendirme metni","caption":"merak uyandıran kısa açıklama ve konuyla doğrudan ilgili 3-5 hashtag",'
        '"pixabay_query":"3-5 English search words","scenes":["anlatım sırasıyla 8-12 sahne için 2-4 kelimelik '
        'somut İngilizce stok video araması; gerçek çekim, hareketli, sinematik (kişi adı, logo, çizgi film yok)"],'
        '"image_prompts":["English cinematic image description for scene 1", "..."]}'
    )


def parse_story(raw):
    """Reads the model's JSON even when it is wrapped in a ``` block or has text around it."""
    m = re.search(r"\{.*\}", raw or "", re.S)
    if not m:
        raise ValueError("Senaryo JSON değil")
    obj = json.loads(m.group(0))
    for k in ("title", "script", "caption", "pixabay_query"):
        if not str(obj.get(k) or "").strip():
            raise ValueError("Eksik alan: " + k)
    story = {k: str(obj[k]).strip() for k in ("title", "script", "caption", "pixabay_query")}
    scenes = obj.get("scenes") if isinstance(obj.get("scenes"), list) else []
    story["scenes"] = [str(x).strip()[:60] for x in scenes if str(x).strip()][:12]
    imgs = obj.get("image_prompts") if isinstance(obj.get("image_prompts"), list) else []
    story["image_prompts"] = [str(x).strip()[:500] for x in imgs if str(x).strip()][:24]
    return story


def llm_lanes(env=os.environ):
    lanes = []
    groq = (env.get("DUB_LLM_API_KEY") or env.get("GROQ_API_KEY") or "").strip()
    if groq:
        lanes.append(("https://api.groq.com/openai/v1", env.get("VIDEO_LLM_MODEL", "openai/gpt-oss-120b"), groq))
    openai = (env.get("OPENAI_API_KEY") or "").strip()
    if openai:
        lanes.append(("https://api.openai.com/v1", "gpt-4o-mini", openai))
    return lanes


def make_story(cfg):
    lanes = llm_lanes()
    if not lanes:
        raise RuntimeError("Senaryo için DUB_LLM_API_KEY (ücretsiz Groq) veya OPENAI_API_KEY secret'ı gerekli.")
    messages = [{"role": "system", "content": "Güvenilir Türkçe video senaristisin. Sadece JSON üret."},
                {"role": "user", "content": story_prompt(cfg)}]
    last = None
    for base, model, key in lanes:
        for _ in range(2):
            try:
                r = requests.post(base + "/chat/completions", headers={"Authorization": "Bearer " + key},
                                  json={"model": model, "temperature": 0.8, "messages": messages}, timeout=120)
                r.raise_for_status()
                return parse_story(r.json()["choices"][0]["message"]["content"])
            except Exception as e:  # next try / next lane
                last = e
    raise RuntimeError("Senaryo üretilemedi: " + type(last).__name__)


def get_audio(script, voice):
    """Seslendirir ve kelime zamanlarını döndürür: (mp3 yolu, [(başlangıç sn, bitiş sn, kelime)])."""
    import edge_tts
    p = OUT / "voice.mp3"
    words = []

    async def go():
        com = edge_tts.Communicate(script, voice, rate=os.environ.get("VIDEO_VOICE_RATE", "+12%"), boundary="WordBoundary")
        with open(p, "wb") as f:
            async for m in com.stream():
                if m["type"] == "audio":
                    f.write(m["data"])
                elif m["type"] == "WordBoundary":  # offset/duration 100 ns birimi
                    start = m["offset"] / 1e7
                    words.append((start, start + m["duration"] / 1e7, m["text"]))
    asyncio.run(go())
    return p, words


def make_voice(story, cfg):
    """Ses + kelime zamanları. Önce Gemini (doğal anlatıcı) + Whisper zamanları, olmazsa edge-tts."""
    gem = (os.environ.get("GEMINI_API_KEY") or "").strip()
    groq = (os.environ.get("DUB_LLM_API_KEY") or os.environ.get("GROQ_API_KEY") or "").strip()
    if gem and os.environ.get("VIDEO_TTS", "gemini") == "gemini":
        p = OUT / "voice.mp3"
        try:
            model = ai.gemini_tts(story["script"], cfg["voice_key"], p, gem)
            words = []
            if groq:
                try:
                    words = ai.align_words(story["script"], ai.whisper_words(p, groq))
                except Exception as e:
                    print("UYARI: Whisper kelime zamanı alınamadı:", type(e).__name__)
            return p, words, "gemini:" + model
        except Exception as e:
            print("UYARI: Gemini sesi olmadı, edge-tts'e geçiliyor:", type(e).__name__, str(e)[:120])
    p, words = get_audio(story["script"], cfg["voice"])
    return p, words, "edge-tts"


def group_words(words, max_words=3, max_chars=18):
    """Kelime zamanlarını kısa, sesle senkron parçalara böler: [(başlangıç, bitiş, [(s, e, kelime), ...])]."""
    out, cur = [], []
    for w in words:
        text = " ".join(x[2] for x in cur + [w])
        if cur and (len(cur) >= max_words or len(text) > max_chars):
            out.append(cur); cur = []
        cur.append(w)
        if re.search(r"[.!?…,:;]$", w[2]):  # noktalama işaretinde parçayı kapat
            out.append(cur); cur = []
    if cur:
        out.append(cur)
    # Her parça bir sonrakinin başına kadar ekranda kalsın (boşlukta yazı kaybolmasın).
    return [(g[0][0], (out[i + 1][0][0] if i + 1 < len(out) else g[-1][1]), g) for i, g in enumerate(out)]


def even_groups(script, total, max_words=3):
    """Kelime zamanı gelmezse yedek: metni süreye eşit böler."""
    words = script.split()
    if not words:
        return []
    step = total / len(words)
    timed = [(i * step, (i + 1) * step, w) for i, w in enumerate(words)]
    return [(g[0][0], g[-1][1], g) for g in (timed[i:i + max_words] for i in range(0, len(timed), max_words))]


def ass_time(t):
    cs = int(round(max(0.0, t) * 100)); h = cs // 360000; cs %= 360000; m = cs // 6000; cs %= 6000
    return "%d:%02d:%02d.%02d" % (h, m, cs // 100, cs % 100)


def ass_text(t):
    return t.replace("\\", "").replace("{", "(").replace("}", ")").replace("\n", " ")


HIGHLIGHT = "&H0000D7FF&"  # sarı (ASS renkleri BGR)
FONTS = Path(__file__).resolve().parent / "fonts"


def caption_font():
    """Poppins ExtraBold (iş akışı indirir) varsa o, yoksa DejaVu Sans."""
    return ("Poppins ExtraBold", 0) if (FONTS / "Poppins-ExtraBold.ttf").exists() else ("DejaVu Sans", -1)


def karaoke_lines(groups):
    """Her kelime söylenirken o kelime sarı ve biraz büyük; parça ilk göründüğünde küçük bir 'pop'."""
    lines = []
    for gs, ge, ws in groups:
        for i, (s, e, _) in enumerate(ws):
            start = gs if i == 0 else s
            end = ws[i + 1][0] if i + 1 < len(ws) else ge
            if end - start < 0.02:
                continue
            parts = []
            for j, (_, _, w) in enumerate(ws):
                w = ass_text(ai.tr_upper(w))
                parts.append("{\\c%s\\fscx112\\fscy112}%s{\\c&H00FFFFFF&\\fscx100\\fscy100}" % (HIGHLIGHT, w) if j == i else w)
            pop = "{\\fscx86\\fscy86\\t(0,90,\\fscx100\\fscy100)}" if i == 0 else ""
            lines.append("Dialogue: 0,%s,%s,Cap,,0,0,0,,%s%s" % (ass_time(start), ass_time(end), pop, " ".join(parts)))
    return lines


def build_ass(groups, title, w, h, hook_seconds=2.6):
    """Kare boyutunda (PlayRes = video) ASS: kanca başlık ortada, altyazı kelime kelime vurgulu; taşma yok."""
    vertical = h > w
    cap, tit = (138, 128) if vertical else (92, 100)
    font, bold = caption_font()
    side = 80 if vertical else 160
    cap_v = int(h * 0.30) if vertical else int(h * 0.12)
    head = (
        "[Script Info]\nScriptType: v4.00+\nPlayResX: %d\nPlayResY: %d\nWrapStyle: 0\nScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, "
        "Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
        "Style: Cap,%s,%d,&H00FFFFFF,&H00FFFFFF,&H00000000,&H90000000,%d,0,0,0,100,100,1,0,1,9,4,2,%d,%d,%d,1\n"
        "Style: Hook,%s,%d,&H00FFFFFF,&H00FFFFFF,&H00000000,&HB4000000,%d,0,0,0,100,100,1,0,3,28,0,5,%d,%d,0,1\n\n"
        "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    ) % (w, h, font, cap, bold, side, side, cap_v, font, tit, bold, side, side)
    lines = []
    if title:
        lines.append("Dialogue: 1,%s,%s,Hook,,0,0,0,,{\\fad(120,250)\\fscx70\\fscy70\\t(0,180,\\fscx100\\fscy100)\\c%s}%s"
                     % (ass_time(0), ass_time(hook_seconds), HIGHLIGHT, ass_text(ai.tr_upper(title))))
        # Kanca ekrandayken altyazıyı gizle: üst üste iki yazı olmasın.
        groups = [(max(gs, hook_seconds), ge, [x for x in ws if x[1] > hook_seconds] or ws) for gs, ge, ws in groups if ge > hook_seconds]
    return head + "\n".join(lines + karaoke_lines(groups)) + "\n"


def pick_file(hit, vertical):
    """Pixabay kaydından en uygun dosya: büyükten küçüğe, en az 720 px kısa kenar."""
    for size in ("large", "medium", "small"):
        v = (hit.get("videos") or {}).get(size) or {}
        if v.get("url") and min(v.get("width") or 0, v.get("height") or 0) >= 540:
            return v["url"]
    return None


def search_clips(q, aspect, key, http=requests):
    vertical = aspect == "9:16"
    params = {"key": key, "q": q, "per_page": 30, "safesearch": "true", "video_type": "film"}  # çizgi film/animasyon yok
    try:
        r = http.get("https://pixabay.com/api/videos/", params=params, timeout=60)
        r.raise_for_status()
        hits = r.json().get("hits", [])
    except Exception:
        return []
    def portrait(h):
        v = (h.get("videos") or {}).get("medium") or {}
        return (v.get("height") or 0) > (v.get("width") or 0)
    hits.sort(key=lambda h: (portrait(h) != vertical, -(h.get("downloads") or 0)))  # dikeyde dikey klipler önce
    return [u for u in (pick_file(h, vertical) for h in hits) if u]


def find_clips(story, aspect):
    """Her sahne için ayrı arama; anlatım sırasıyla, tekrarsız klip listesi."""
    key = (os.environ.get("PIXABAY_API_KEY") or "").strip()
    if not key:
        return []
    queries = story.get("scenes") or []
    main = story.get("pixabay_query") or ""
    urls, seen = [], set()
    for q in queries + [main, " ".join(main.split()[:2])]:
        for u in search_clips(q, aspect, key)[:4 if q in queries else 10]:
            if u not in seen:
                seen.add(u); urls.append(u)
                if q in queries:
                    break  # sahne başına bir klip, sıra korunur
        if len(urls) >= 14:
            break
    return urls


def media_duration(p):
    x = subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", str(p)], text=True)
    return float(x.strip())


def stamp(t):
    n = int(t * 1000); h = n // 3600000; n %= 3600000; m = n // 60000; n %= 60000; s = n // 1000; n %= 1000
    return "%02d:%02d:%02d,%03d" % (h, m, s, n)


def scale_filter(w, h, take=3.0, zoom_in=True):
    """Kadrajı doldurur, yavaşça yakınlaşır/uzaklaşır (Ken Burns), rengi canlandırır."""
    z = f"(1+0.09*t/{take:.2f})" if zoom_in else f"(1.09-0.09*t/{take:.2f})"
    return (f"scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h},"
            f"scale=w='trunc({w}*{z}/2)*2':h=-2:eval=frame,crop={w}:{h},"
            "eq=contrast=1.06:saturation=1.2:brightness=0.01,vignette=PI/5,fps=30,setsar=1")


def pick_music():
    """media/music/*.mp3 (sahibin eklediği telifsiz parçalar) ya da MUSIC_URL; yoksa müziksiz."""
    files = sorted(Path(__file__).resolve().parent.joinpath("music").glob("*.mp3"))
    if files:
        return files[int.from_bytes(os.urandom(2), "big") % len(files)]
    url = (os.environ.get("MUSIC_URL") or "").strip()
    if url.startswith("https://"):
        try:
            r = requests.get(url, timeout=60); r.raise_for_status()
            p = OUT / "music.mp3"; p.write_bytes(r.content); return p
        except Exception:
            return None
    return None


def audio_mix(has_music, total):
    """Müzik sesin altında kısık; konuşma varken daha da kısılır (sidechain ducking)."""
    if not has_music:
        return None
    fade = max(0.0, total - 1.5)
    return ("[1:a]asplit=2[v][key];"
            f"[2:a]volume=0.32,afade=t=in:d=0.8,afade=t=out:st={fade:.2f}:d=1.5[m0];"
            "[m0][key]sidechaincompress=threshold=0.02:ratio=10:attack=15:release=350[m];"
            "[v][m]amix=inputs=2:duration=first:normalize=0[a]")


def run(cmd):
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def main():
    OUT.mkdir(exist_ok=True)
    cfg = settings()
    w, h = frame_size(cfg["aspect"])
    story = make_story(cfg)
    (OUT / "metadata.json").write_text(json.dumps({**story, "aspect": cfg["aspect"]}, ensure_ascii=False, indent=2), encoding="utf-8")
    audio, words, voice_engine = make_voice(story, cfg)
    total = media_duration(audio)
    silent = OUT / "silent.mp4"
    images, engines, urls = [], [], []
    if os.environ.get("VIDEO_VISUALS", "ai") == "ai" and story.get("image_prompts"):
        images, engines = ai.make_images(story["image_prompts"][:scene_count(total)], OUT, w, h)
    if not images:
        urls = find_clips(story, cfg["aspect"])
    if images:  # yapay zekâ görselleri: her biri eşit süre, yumuşak hareketle
        segments, seglen = [], total / len(images)
        for i, img in enumerate(images):
            take = seglen if i < len(images) - 1 else total - seglen * i + 0.05
            seg = OUT / ("seg_%02d.mp4" % i)
            run(["ffmpeg", "-y", "-loop", "1", "-framerate", "30", "-t", "%.3f" % take, "-i", str(img),
                 "-vf", ai.still_filter(w, h, take, ai.MOTIONS[i % len(ai.MOTIONS)]), "-an",
                 "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(seg)])
            segments.append(seg)
        listing = OUT / "concat.txt"
        listing.write_text("".join("file '" + str(p.resolve()) + "'\n" for p in segments), encoding="utf-8")
        run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy", str(silent)])
    elif urls:
        segments, seglen = [], float(os.environ.get("VIDEO_CUT_SECONDS") or 2.6)  # hızlı kesmeler izletir
        n = max(1, int(total // seglen) + 1)
        for i in range(n):
            take = min(seglen, total - i * seglen)
            if take <= 0.05:
                break
            raw, seg = OUT / ("raw_%02d.mp4" % (i % len(urls))), OUT / ("seg_%02d.mp4" % i)
            if not raw.exists():
                rr = requests.get(urls[i % len(urls)], timeout=120); rr.raise_for_status(); raw.write_bytes(rr.content)
            offset = (i // len(urls)) * seglen  # aynı klip tekrar gelirse başka anından al
            run(["ffmpeg", "-y", "-ss", "%.2f" % offset, "-stream_loop", "-1", "-i", str(raw), "-t", "%.3f" % take,
                 "-vf", scale_filter(w, h, take, i % 2 == 0), "-an", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(seg)])
            segments.append(seg)
        listing = OUT / "concat.txt"
        listing.write_text("".join("file '" + str(p.resolve()) + "'\n" for p in segments), encoding="utf-8")
        run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy", str(silent)])
    else:  # no Pixabay key or no hits: dark background, captions carry the video
        run(["ffmpeg", "-y", "-f", "lavfi", "-i", f"color=c=0x0d1020:s={w}x{h}:r=30", "-t", str(total),
             "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(silent)])
    groups = group_words(words, 2, 14) if words else even_groups(story["script"], total, 2)
    ass = OUT / "captions.ass"; ass.write_text(build_ass(groups, story["title"], w, h), encoding="utf-8")
    bar = 14 if h > w else 10
    fonts = (":fontsdir=" + str(FONTS)) if FONTS.exists() else ""
    vf = ("subtitles=" + str(ass.resolve()) + fonts +
          f",drawbox=x=0:y=ih-{bar}:w='iw*t/{total:.3f}':h={bar}:color=0xFFD700@0.95:t=fill")  # ilerleme çubuğu
    music = pick_music()
    mix = audio_mix(bool(music), total)
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "warning", "-y", "-i", str(silent), "-i", str(audio)]
    if music:
        cmd += ["-stream_loop", "-1", "-i", str(music)]
    cmd += ["-filter_complex", "[0:v]" + vf + "[vout]" + (";" + mix if mix else ""), "-map", "[vout]",
            "-map", "[a]" if mix else "1:a:0", "-t", "%.3f" % total, "-c:v", "libx264", "-preset", "medium", "-crf", "20",
            "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", str(OUT / "video.mp4")]
    subprocess.run(cmd, check=True)
    print(json.dumps({"title": story["title"], "caption": story["caption"], "aspect": cfg["aspect"], "seconds": round(total, 1), "clips": len(urls), "images": len(images),
                      "imageEngines": sorted(set(engines)), "voice": voice_engine, "timedWords": len(words), "music": bool(music)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
