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
import asyncio, json, os, re, subprocess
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
        '"pixabay_query":"3-5 English search words","scenes":["anlatım sırasıyla 4-8 sahne için 2-4 kelimelik '
        'somut İngilizce stok video araması (gerçek çekim; kişi adı, logo, çizgi film yok)"]}'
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
    story["scenes"] = [str(x).strip()[:60] for x in scenes if str(x).strip()][:8]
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
    """Seslendirir ve kelime zamanlarını döndürür: (mp3 yolu, [(başlangıç sn, bitiş sn, kelime)])."""
    import edge_tts
    p = OUT / "voice.mp3"
    words = []

    async def go():
        com = edge_tts.Communicate(script, voice, rate="+4%", boundary="WordBoundary")
        with open(p, "wb") as f:
            async for m in com.stream():
                if m["type"] == "audio":
                    f.write(m["data"])
                elif m["type"] == "WordBoundary":  # offset/duration 100 ns birimi
                    start = m["offset"] / 1e7
                    words.append((start, start + m["duration"] / 1e7, m["text"]))
    asyncio.run(go())
    return p, words


def group_words(words, max_words=3, max_chars=20):
    """Kelime zamanlarını ekranda okunur kısa parçalara böler (sesle senkron)."""
    out, cur = [], []
    for w in words:
        text = " ".join(x[2] for x in cur + [w])
        if cur and (len(cur) >= max_words or len(text) > max_chars):
            out.append((cur[0][0], cur[-1][1], " ".join(x[2] for x in cur)))
            cur = []
        cur.append(w)
        if re.search(r"[.!?…]$", w[2]):  # cümle sonunda parçayı kapat
            out.append((cur[0][0], cur[-1][1], " ".join(x[2] for x in cur)))
            cur = []
    if cur:
        out.append((cur[0][0], cur[-1][1], " ".join(x[2] for x in cur)))
    # Boşlukları doldur: her parça bir sonrakinin başına kadar ekranda kalsın.
    return [(s, (out[i + 1][0] if i + 1 < len(out) else e), t) for i, (s, e, t) in enumerate(out)]


def even_groups(script, total, max_words=3):
    """Kelime zamanı gelmezse yedek: metni süreye eşit böler."""
    words = script.split()
    chunks = [" ".join(words[i:i + max_words]) for i in range(0, len(words), max_words)] or [""]
    step = total / len(chunks)
    return [(i * step, (i + 1) * step, c) for i, c in enumerate(chunks)]


def ass_time(t):
    cs = int(round(max(0.0, t) * 100)); h = cs // 360000; cs %= 360000; m = cs // 6000; cs %= 6000
    return "%d:%02d:%02d.%02d" % (h, m, cs // 100, cs % 100)


def ass_text(t):
    return t.replace("\\", "").replace("{", "(").replace("}", ")").replace("\n", " ")


def build_ass(groups, title, w, h):
    """Kare boyutunda (PlayRes = video) ASS altyazı: yazılar kadrajdan taşmaz, libass satırı kendisi böler."""
    vertical = h > w
    cap, tit = (84, 96) if vertical else (64, 72)
    side = 70 if vertical else 120
    cap_v, tit_v = (int(h * 0.24), int(h * 0.11)) if vertical else (int(h * 0.10), int(h * 0.08))
    head = (
        "[Script Info]\nScriptType: v4.00+\nPlayResX: %d\nPlayResY: %d\nWrapStyle: 0\nScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, "
        "Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
        "Style: Cap,DejaVu Sans,%d,&H00FFFFFF,&H00FFFFFF,&H00000000,&H64000000,-1,0,0,0,100,100,0,0,1,6,2,2,%d,%d,%d,1\n"
        "Style: Title,DejaVu Sans,%d,&H0000D7FF,&H0000D7FF,&H00000000,&H64000000,-1,0,0,0,100,100,0,0,1,7,3,8,%d,%d,%d,1\n\n"
        "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    ) % (w, h, cap, side, side, cap_v, tit, side, side, tit_v)
    lines = ["Dialogue: 1,%s,%s,Title,,0,0,0,,%s" % (ass_time(0), ass_time(3.0), ass_text(title))] if title else []
    lines += ["Dialogue: 0,%s,%s,Cap,,0,0,0,,%s" % (ass_time(s), ass_time(e), ass_text(t)) for s, e, t in groups if t.strip()]
    return head + "\n".join(lines) + "\n"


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
        for u in search_clips(q, aspect, key)[:3 if q in queries else 8]:
            if u not in seen:
                seen.add(u); urls.append(u)
                if q in queries:
                    break  # sahne başına bir klip, sıra korunur
        if len(urls) >= 12:
            break
    return urls


def media_duration(p):
    x = subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "default=nw=1:nk=1", str(p)], text=True)
    return float(x.strip())


def stamp(t):
    n = int(t * 1000); h = n // 3600000; n %= 3600000; m = n // 60000; n %= 60000; s = n // 1000; n %= 1000
    return "%02d:%02d:%02d,%03d" % (h, m, s, n)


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
    urls = find_clips(story, cfg["aspect"])
    silent = OUT / "silent.mp4"
    if urls:
        segments, seglen = [], max(3.0, min(6.0, total / max(1, len(urls))))
        for i in range(max(1, int(total // seglen) + 1)):
            raw, seg = OUT / ("raw_%02d.mp4" % i), OUT / ("seg_%02d.mp4" % i)
            if not raw.exists():
                rr = requests.get(urls[i % len(urls)], timeout=120); rr.raise_for_status(); raw.write_bytes(rr.content)
            take = min(seglen, total - i * seglen)
            if take <= 0.05:
                break
            run(["ffmpeg", "-y", "-stream_loop", "-1", "-i", str(raw), "-t", str(take), "-vf", scale_filter(w, h), "-an",
                 "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(seg)])
            segments.append(seg)
        listing = OUT / "concat.txt"
        listing.write_text("".join("file '" + str(p.resolve()) + "'\n" for p in segments), encoding="utf-8")
        run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy", str(silent)])
    else:  # no Pixabay key or no hits: dark background, captions carry the video
        run(["ffmpeg", "-y", "-f", "lavfi", "-i", f"color=c=0x0d1020:s={w}x{h}:r=30", "-t", str(total),
             "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(silent)])
    groups = group_words(words) if words else even_groups(story["script"], total)
    ass = OUT / "captions.ass"; ass.write_text(build_ass(groups, story["title"], w, h), encoding="utf-8")
    vf = "subtitles=" + str(ass.resolve())
    subprocess.run(["ffmpeg", "-y", "-i", str(silent), "-i", str(audio), "-vf", vf, "-map", "0:v:0", "-map", "1:a:0", "-t", str(total),
                    "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k", "-movflags", "+faststart",
                    str(OUT / "video.mp4")], check=True)
    print(json.dumps({"title": story["title"], "caption": story["caption"], "aspect": cfg["aspect"], "seconds": round(total, 1), "clips": len(urls)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
