"""Türkçe kısa video üretimi (APEX'in Video panelinden veya Actions'tan elle).

Konu/talimat → senaryo (ücretsiz Groq, yoksa OpenAI) → seslendirme (edge-tts, ücretsiz) →
sahne sahne Pixabay/Pexels görüntüleri (anahtar yoksa düz arka plan) → altyazılı MP4 (9:16 veya 16:9).

MoneyPrinterTurbo'dan (MIT) alınan iki fikir: altyazılar edge-tts'in kelime zamanlarına göre
konuşmayla eş zamanlı akar; her sahne kendi arama terimiyle, videonun yönüne uyan, daha önce
kullanılmamış bir klip alır.

Ortam değişkenleri (hepsi isteğe bağlı):
  VIDEO_PROMPT    konu veya talimat; boşsa ilgi çekici bir konu seçilir
  VIDEO_ASPECT    "9:16" (varsayılan) veya "16:9"
  VIDEO_DURATION  saniye, 15–180 (varsayılan 60)
  VIDEO_VOICE     "erkek" (varsayılan) veya "kadın"
  DUB_LLM_API_KEY / GROQ_API_KEY, OPENAI_API_KEY, PIXABAY_API_KEY, PEXELS_API_KEY
"""
import asyncio, json, os, random, re, subprocess, textwrap
from pathlib import Path
import requests

OUT = Path("output")
VOICES = {"erkek": "tr-TR-AhmetNeural", "kadın": "tr-TR-EmelNeural", "kadin": "tr-TR-EmelNeural"}
WORDS_PER_SECOND = 2.1


def settings(env=os.environ):
    aspect = "16:9" if env.get("VIDEO_ASPECT", "").strip() == "16:9" else "9:16"
    try:
        duration = int(float(env.get("VIDEO_DURATION") or 60))
    except ValueError:
        duration = 60
    duration = max(15, min(180, duration))
    voice = VOICES.get(env.get("VIDEO_VOICE", "").strip().lower(), VOICES["erkek"])
    prompt = (env.get("VIDEO_PROMPT") or "").strip()[:1500]
    return {"prompt": prompt, "aspect": aspect, "duration": duration, "voice": voice}


def frame_size(aspect):
    return (1920, 1080) if aspect == "16:9" else (1080, 1920)


def word_range(duration):
    target = round(duration * WORDS_PER_SECOND)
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


def story_prompt(cfg, hour=None):
    lo, hi = word_range(cfg["duration"])
    if not cfg["prompt"] and os.environ.get("VIDEO_MODE", "").strip() == "auto":
        import time
        cfg = {**cfg, "prompt": auto_topic(time.gmtime().tm_hour if hour is None else hour)}
    topic = cfg["prompt"] or "Tarih, teknoloji, genel kültür, otomobil veya ilginç bilgiler arasından özgün, doğrulanabilir bir konu seç."
    shape = "yatay (16:9) YouTube videosu" if cfg["aspect"] == "16:9" else "dikey (9:16) kısa video (TikTok, Reels, Shorts)"
    return (
        f"Konu / talimat: {topic}\n\n"
        f"Bunun için {cfg['duration']} saniyelik Türkçe {shape} hazırla. Anlatım {lo}-{hi} kelime olsun; "
        "ilk cümle ilk 2 saniyede merak uyandırsın, klişe giriş kullanma; kısa, konuşma dilinde cümleler kur; "
        "her 1-2 cümlede görüntülenebilecek somut bir sahne olsun; sonda yorum yazdıracak tek soru sor. "
        "Doğrulanmamış iddia, politik propaganda ve yalan clickbait kullanma. Yalnızca JSON döndür: "
        '{"title":"5-8 kelimelik başlık","script":"seslendirme metni","caption":"kısa açıklama ve 3-5 hashtag",'
        '"pixabay_query":"3-5 English search words","scenes":["2-4 English stock-video search words", "..."]}\n'
        f"scenes: anlatımın sırasına göre {scene_count(cfg['duration'])} sahne; her biri o bölümde ekranda görünmesi "
        "gereken somut şeyi stok video sitesinde bulunacak basit İngilizce kelimelerle anlatsın (ör. \"old steam train\")."
    )


def scene_count(duration):
    return max(3, min(12, round(duration / 6)))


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
    story["scenes"] = [str(x).strip()[:60] for x in scenes if isinstance(x, str) and str(x).strip()][:12]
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
                                  json={"model": model, "temperature": 0.9, "messages": messages}, timeout=120)
                r.raise_for_status()
                return parse_story(r.json()["choices"][0]["message"]["content"])
            except Exception as e:  # next try / next lane
                last = e
    raise RuntimeError("Senaryo üretilemedi: " + type(last).__name__)


def get_audio(script, voice):
    """Speech plus word timings [(start_s, end_s, word)] from edge-tts (empty list if it sent none)."""
    import edge_tts
    p = OUT / "voice.mp3"

    async def speak():
        words, audio = [], bytearray()
        async for ch in edge_tts.Communicate(script, voice, rate="+4%", boundary="WordBoundary").stream():
            if ch["type"] == "audio":
                audio += ch["data"]
            elif ch["type"] == "WordBoundary":
                start = ch["offset"] / 1e7  # 100 ns ticks
                words.append((start, start + ch["duration"] / 1e7, ch["text"]))
        return bytes(audio), words

    audio, words = asyncio.run(speak())
    p.write_bytes(audio)
    return p, words


def norm(w):
    return re.sub(r"[^\w]", "", w.lower().replace("İ", "i").replace("I", "ı"))


def token_times(script, words):
    """Gives every word of the script (punctuation kept) a (start, end) time from edge-tts' word
    boundaries; words it did not report (numbers read out, odd tokens) are filled in between."""
    tokens = script.split()
    times = [None] * len(tokens)
    j = 0
    for start, end, text in words:
        t = norm(text)
        if not t:
            continue
        for k in range(j, min(j + 4, len(tokens))):
            n = norm(tokens[k])
            if n and (n == t or n.startswith(t) or t.startswith(n)):
                times[k] = (start, end)
                j = k + 1
                break
    known = [i for i, x in enumerate(times) if x]
    if not known:
        return []
    for i in range(len(tokens)):
        if times[i]:
            continue
        prev = max((k for k in known if k < i), default=None)
        nxt = min((k for k in known if k > i), default=None)
        lo = prev if prev is not None else -1
        a = times[prev][1] if prev is not None else 0.0
        if nxt is None:  # after the last timed word: about 0.35 s per word
            times[i] = (a + 0.35 * (i - lo - 1), a + 0.35 * (i - lo))
        else:
            step = (times[nxt][0] - a) / (nxt - lo)
            times[i] = (a + step * (i - lo - 1), a + step * (i - lo))
    return list(zip(tokens, times))


def captions_timed(script, words, total, max_words=4, max_chars=24, gap=0.45):
    """SRT in short lines that follow the voice: a line ends at sentence/comma ends, at a pause or
    when it gets long. Falls back to evenly spread lines when there are no timings."""
    timed = token_times(script, words)
    if not timed:
        return captions_srt(script, total, max_words + 1, max_chars)
    cues, cur = [], []
    for i, (tok, (start, end)) in enumerate(timed):
        cur.append((tok, start, end))
        text = " ".join(t for t, _, _ in cur)
        nxt = timed[i + 1] if i + 1 < len(timed) else None
        pause = nxt is not None and nxt[1][0] - end > gap
        too_long = nxt is not None and len(text) + 1 + len(nxt[0]) > max_chars
        # keep a sentence's last word on this line instead of leaving it alone on the next one
        orphan = (nxt is not None and nxt[0][-1] in ".!?" and len(cur) <= max_words
                  and len(text) + 1 + len(nxt[0]) <= max_chars + 10)
        if nxt is None or tok[-1] in ".!?;:," or pause or ((len(cur) >= max_words or too_long) and not orphan):
            cues.append([cur[0][1], end, text])
            cur = []
    for a, b in zip(cues, cues[1:]):  # no flicker between lines that almost touch
        if b[0] - a[1] < 0.35:
            a[1] = b[0]
    cues[-1][1] = max(cues[-1][1], min(total, cues[-1][1] + 0.4))
    out = []
    for i, (a, b, text) in enumerate(cues, 1):
        out += [str(i), stamp(a) + " --> " + stamp(max(b, a + 0.2)), text, ""]
    return "\n".join(out)


def wants_portrait(aspect):
    return aspect != "16:9"


def pick_rendition(files, url_key="url"):
    """The smallest file that is still sharp enough for 1080p (long side >= 1920, short side <= 1440);
    otherwise the biggest one below that. Keeps 4K downloads out."""
    ok = [f for f in files if isinstance(f, dict) and f.get(url_key) and f.get("width") and f.get("height")]
    if not ok:
        return None
    ok.sort(key=lambda f: f["width"] * f["height"])
    sharp = [f for f in ok if max(f["width"], f["height"]) >= 1920 and min(f["width"], f["height"]) <= 1440]
    if sharp:
        return sharp[0]
    small = [f for f in ok if min(f["width"], f["height"]) <= 1440]
    return (small or ok)[-1 if small else 0]


def pixabay_search(q, key, aspect):
    params = {"key": key, "q": q, "per_page": 30, "safesearch": "true", "video_type": "film"}
    r = requests.get("https://pixabay.com/api/videos/", params=params, timeout=60)
    r.raise_for_status()
    out = []
    for h in r.json().get("hits", []):
        v = pick_rendition(list((h.get("videos") or {}).values()))
        if v:
            out.append({"id": "pixabay:%s" % h.get("id"), "url": v["url"], "w": v["width"], "h": v["height"],
                        "dur": float(h.get("duration") or 0)})
    return out


def pexels_search(q, key, aspect):
    params = {"query": q, "per_page": 20, "orientation": "portrait" if wants_portrait(aspect) else "landscape"}
    r = requests.get("https://api.pexels.com/videos/search", params=params, headers={"Authorization": key}, timeout=60)
    r.raise_for_status()
    out = []
    for v in r.json().get("videos", []):
        files = [f for f in v.get("video_files", []) if (f.get("file_type") or "video/mp4") == "video/mp4"]
        f = pick_rendition(files, "link")
        if not f:
            continue
        out.append({"id": "pexels:%s" % v.get("id"), "url": f["link"], "w": f["width"], "h": f["height"],
                    "dur": float(v.get("duration") or 0)})
    return out


def rank_clips(clips, aspect, min_seconds=3.0):
    """Clips that fit the frame's orientation first, too-short ones out, no duplicates."""
    seen, good = set(), []
    for c in clips:
        if c["id"] in seen or (c["dur"] and c["dur"] < min_seconds):
            continue
        seen.add(c["id"])
        good.append(c)
    portrait = wants_portrait(aspect)
    return sorted(good, key=lambda c: (c["h"] > c["w"]) != portrait)  # stable: keeps the site's relevance order


def search_clips(q, aspect, env=os.environ):
    clips = []
    for name, fn in (("PIXABAY_API_KEY", pixabay_search), ("PEXELS_API_KEY", pexels_search)):
        key = (env.get(name) or "").strip()
        if not key:
            continue
        try:
            found = fn(q, key, aspect)
            if not found and " " in q:  # broader search with the first two words
                found = fn(" ".join(q.split()[:2]), key, aspect)
            clips += found
        except Exception:
            pass
    return rank_clips(clips, aspect)


def plan_clips(scene_clips, fallback, segments):
    """One clip per segment: segment i belongs to scene i*len/segments; each scene takes its own
    clips first, then the general pool; a clip is reused only when everything has been used."""
    if not segments:
        return []
    pool = [c for c in fallback]
    for found in scene_clips:
        pool += found
    if not pool:
        return []
    used, plan = set(), []
    for i in range(segments):
        own = scene_clips[i * len(scene_clips) // segments] if scene_clips else []
        pick = next((c for c in list(own) + list(fallback) + pool if c["id"] not in used), None)
        if pick is None:  # everything used once: start again in the same order
            pick = (own or fallback or pool)[i % len(own or fallback or pool)]
        used.add(pick["id"])
        plan.append(pick)
    return plan


def media_duration(p):
    x = subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", str(p)], text=True)
    return float(x.strip())


def stamp(t):
    n = int(t * 1000); h = n // 3600000; n %= 3600000; m = n // 60000; n %= 60000; s = n // 1000; n %= 1000
    return "%02d:%02d:%02d,%03d" % (h, m, s, n)


def captions_srt(script, total, words_per_line=5, wrap=25):
    words = script.split()
    chunks = [" ".join(words[i:i + words_per_line]) for i in range(0, len(words), words_per_line)]
    weights = [len(c.split()) for c in chunks]
    denom = sum(weights) or 1
    pos, out = 0.0, []
    for i, c in enumerate(chunks, 1):
        end = total * sum(weights[:i]) / denom
        out += [str(i), stamp(pos) + " --> " + stamp(end), textwrap.fill(c, wrap), ""]
        pos = end
    return "\n".join(out)


def ass_time(stamp_srt):
    h, m, rest = stamp_srt.strip().split(":")
    sec, ms = rest.split(",")
    return "%d:%s:%s.%02d" % (int(h), m, sec, int(ms) // 10)


def srt_to_ass(srt, w, h, size, color, align, margin_v, outline):
    """ASS file in the video's own pixels. libass draws plain SRT on a 384x288 canvas and scales it
    up, so FontSize 38 became ~250 px on a 1080x1920 video and the lines ran off the screen."""
    head = (
        "[Script Info]\nScriptType: v4.00+\nPlayResX: %d\nPlayResY: %d\nWrapStyle: 0\nScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, "
        "Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, "
        "MarginR, MarginV, Encoding\n"
        "Style: S,DejaVu Sans,%d,%s,&H000000FF,&H00101010,&H80000000,-1,0,0,0,100,100,0,0,1,%d,2,%d,%d,%d,%d,1\n\n"
        "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    ) % (w, h, size, color, outline, align, w // 14, w // 14, margin_v)
    lines = []
    for block in srt.strip().split("\n\n"):
        rows = block.strip().split("\n")
        if len(rows) < 3 or "-->" not in rows[1]:
            continue
        a, b = rows[1].split("-->")
        text = "\\N".join(r.strip() for r in rows[2:]).replace("{", "(").replace("}", ")")
        lines.append("Dialogue: 0,%s,%s,S,,0,0,0,,%s" % (ass_time(a), ass_time(b), text))
    return head + "\n".join(lines) + "\n"


def scale_filter(w, h):
    return f"scale={w}:{h}:force_original_aspect_ratio=increase,crop={w}:{h},fps=30,setsar=1"


def run(cmd):
    subprocess.run(cmd, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)


def main():
    OUT.mkdir(exist_ok=True)
    cfg = settings()
    w, h = frame_size(cfg["aspect"])
    story = make_story(cfg)
    (OUT / "metadata.json").write_text(json.dumps({**story, "aspect": cfg["aspect"]}, ensure_ascii=False, indent=2), encoding="utf-8")
    audio, words = get_audio(story["script"], cfg["voice"])
    total = media_duration(audio)
    seglen = 4.5
    nseg = max(1, -(-int(total * 10) // int(seglen * 10)))
    scenes = story.get("scenes") or []
    scene_clips = [search_clips(q, cfg["aspect"]) for q in scenes]
    plan = plan_clips(scene_clips, search_clips(story["pixabay_query"], cfg["aspect"]), nseg)
    silent = OUT / "silent.mp4"
    if plan:
        segments, files = [], {}
        for i, clip in enumerate(plan):
            take = min(seglen, total - i * seglen)
            if take <= 0.05:
                break
            raw = files.get(clip["id"])
            if raw is None:
                raw = OUT / ("raw_%02d.mp4" % len(files))
                rr = requests.get(clip["url"], timeout=120); rr.raise_for_status(); raw.write_bytes(rr.content)
                files[clip["id"]] = raw
            seg = OUT / ("seg_%02d.mp4" % i)
            start = random.uniform(0, clip["dur"] - take - 0.5) if clip["dur"] > take + 1.5 else 0.0
            run(["ffmpeg", "-y", "-ss", "%.2f" % start, "-stream_loop", "-1", "-i", str(raw), "-t", str(take),
                 "-vf", scale_filter(w, h), "-an", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(seg)])
            segments.append(seg)
        listing = OUT / "concat.txt"
        listing.write_text("".join("file '" + str(p.resolve()) + "'\n" for p in segments), encoding="utf-8")
        run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy", str(silent)])
    else:  # no Pixabay/Pexels key or no hits: dark background, captions carry the video
        run(["ffmpeg", "-y", "-f", "lavfi", "-i", f"color=c=0x0d1020:s={w}x{h}:r=30", "-t", str(total),
             "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(silent)])
    vertical = cfg["aspect"] == "9:16"
    srt_text = captions_timed(story["script"], words, total, 4 if vertical else 7, 24 if vertical else 42)
    (OUT / "captions.srt").write_text(srt_text, encoding="utf-8")
    title_text = "1\n00:00:00,000 --> 00:00:03,000\n" + textwrap.fill(story["title"], 20 if vertical else 40) + "\n"
    # 9:16: captions sit above TikTok/Reels' bottom bar, the title below their top icons
    size, tsize, margin, tmargin = (84, 100, 420, 250) if vertical else (60, 76, 70, 70)
    caps, title = OUT / "captions.ass", OUT / "title.ass"
    caps.write_text(srt_to_ass(srt_text, w, h, size, "&H00FFFFFF", 2, margin, 6), encoding="utf-8")
    title.write_text(srt_to_ass(title_text, w, h, tsize, "&H0000D7FF", 8, tmargin, 7), encoding="utf-8")
    vf = "ass=" + str(caps.resolve()) + ",ass=" + str(title.resolve())
    subprocess.run(["ffmpeg", "-y", "-i", str(silent), "-i", str(audio), "-vf", vf, "-map", "0:v:0", "-map", "1:a:0", "-t", str(total),
                    "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart",
                    str(OUT / "video.mp4")], check=True)
    print(json.dumps({"title": story["title"], "caption": story["caption"], "aspect": cfg["aspect"], "seconds": round(total, 1), "clips": len({c["id"] for c in plan}), "timedCaptions": bool(words)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
