"""Türkçe kısa video üretimi (APEX'in Video panelinden veya Actions'tan elle).

Konu/talimat → senaryo (ücretsiz Groq, yoksa OpenAI) → seslendirme (edge-tts, ücretsiz) →
Pixabay görüntüleri (anahtar yoksa düz arka plan) → altyazılı MP4 (9:16 veya 16:9).

Ortam değişkenleri (hepsi isteğe bağlı):
  VIDEO_PROMPT    konu veya talimat; boşsa ilgi çekici bir konu seçilir
  VIDEO_ASPECT    "9:16" (varsayılan) veya "16:9"
  VIDEO_DURATION  saniye, 15–180 (varsayılan 60)
  VIDEO_VOICE     "erkek" (varsayılan), "kadın" veya "benim" (sahibin kendi sesi)
  VIDEO_VOICE_SAMPLE  "benim" için sahibin ses örneği (https); Chatterbox (MIT) bununla seslendirir
  CB_PYTHON       chatterbox-tts kurulu sanal ortamın python'u (iş akışı kurar)
  DUB_LLM_API_KEY / GROQ_API_KEY, OPENAI_API_KEY, PIXABAY_API_KEY
"""
import asyncio, json, math, os, re, subprocess
from pathlib import Path
import requests

import video_ai as ai
import kinetic as kn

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
    asked = env.get("VIDEO_VOICE", "").strip().lower()
    sample = (env.get("VIDEO_VOICE_SAMPLE") or "").strip()
    voice_key = "kadın" if asked in ("kadın", "kadin") else "erkek"
    voice = VOICES[voice_key]
    prompt = (env.get("VIDEO_PROMPT") or "").strip()[:1500]
    own = sample if sample.startswith("https://") and asked in ("benim", "") else ""
    return {"prompt": prompt, "aspect": aspect, "duration": duration, "voice": voice, "voice_key": voice_key, "own_voice": own}


def frame_size(aspect):
    return (1920, 1080) if aspect == "16:9" else (1080, 1920)


def word_range(duration):
    # Gemini anlatıcısı, talimatsız: ölçüm 2026-11-27, 50 kelime 23,3 sn → ~2.1 kelime/sn.
    # Ses hiç hızlandırılmaz (sahibi istemedi); süre kelime sayısıyla tutturulur.
    wps = 2.1 if (os.environ.get("GEMINI_API_KEY") and os.environ.get("VIDEO_TTS", "gemini") == "gemini") else WORDS_PER_SECOND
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


def auto_topic(hour, yday=0):
    """4 saatte bir yayın: günde 6 yuva; gün numarasıyla kaydırılır ki her gün aynı 6 konu gelmesin."""
    return AUTO_TOPICS[(yday * 6 + hour // 4) % len(AUTO_TOPICS)]


# "X nasıl çalışır / nasıl kurulur" istekleri 3D anlatım üslubuna gider (sahibin örneği @makineleşelim, 2026-11-27).
EXPLAINER_RE = re.compile(r"nas[ıi]l\s+(?:çal[ıi]ş|calis|yap[ıi]l|kurul|kurar|kuruyor|in[şs]a|üretil|uretil|i[şs]ler)"
                          r"|(?:çal[ıi]şma|calisma)\s+prensib|3\s*d\s+anlat", re.I)


def video_style(aspect="9:16", prompt=""):
    """explainer: 3D 'nasıl çalışır' anlatımı, tam ekran, iri turkuaz/beyaz kelimeler;
    story: sahibin örneği (Güngör Web) gibi ortada 16:9 görsel + altında cümle; shorts: tam ekran, kanca kartı."""
    chosen = os.environ.get("VIDEO_STYLE", "story").strip() or "story"
    if chosen == "kinetic" or kn.KINETIC_RE.search(prompt or ""):
        return "kinetic"
    if chosen == "explainer" or EXPLAINER_RE.search(prompt or ""):
        return "explainer"
    if aspect == "16:9":
        return "shorts"
    return "story" if chosen == "story" else "shorts"


def scene_count(duration, style="shorts"):
    per = 4.5 if style == "story" else 3.6 if style in ("explainer", "kinetic") else SCENE_SECONDS
    return max(4, min(24, math.ceil(duration / per)))


def story_prompt(cfg, hour=None):
    lo, hi = word_range(cfg["duration"])
    if not cfg["prompt"] and os.environ.get("VIDEO_MODE", "").strip() == "auto":
        import time
        now = time.gmtime()
        cfg = {**cfg, "prompt": auto_topic(now.tm_hour if hour is None else hour, now.tm_yday if hour is None else 0)}
    topic = cfg["prompt"] or "Tarih, teknoloji, bilim, uzay, otomobil veya ilginç bilgiler arasından özgün, doğrulanabilir bir konu seç."
    shape = "yatay (16:9) YouTube videosu" if cfg["aspect"] == "16:9" else "dikey (9:16) kısa video (TikTok, Reels, Shorts)"
    style = video_style(cfg["aspect"], cfg["prompt"])
    if style == "explainer":
        return explainer_prompt(cfg, lo, hi, cfg["prompt"])
    if style == "kinetic":
        return kn.kinetic_prompt(cfg, lo, hi, cfg["prompt"], scene_count(cfg["duration"], "kinetic"))
    if style == "story":
        return story_style_prompt(cfg, lo, hi, cfg["prompt"])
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
        f"6. Anlatımı sırasıyla tam {scene_count(cfg['duration'])} sahneye böl; her sahne 1 kısa cümle, 5-7 kelime (~3 saniye). "
        f"Tüm sahnelerin toplamı {lo}-{hi} kelimeyi GEÇMESİN. "
        "Her sahnenin 'say' alanı seslendirilecek metnin O PARÇASI olsun; tüm 'say'ler art arda okunduğunda anlatımın tamamı çıksın. "
        "'query': tam o cümlede anlatılanı gösteren 2-4 kelimelik somut İngilizce Pixabay video araması (gerçek çekim; "
        "soyut kavram değil, kamerayla çekilebilecek bir şey: 'full moon night sky', 'asteroid impact', 'earth from space'). "
        "'image': aynı sahne için ayrıntılı İngilizce sinematik görsel tarifi. Sahneler aynı dünyada geçsin, görsel olarak "
        "birbirini tutsun; 'look' alanına tüm videonun ortak görsel üslubunu yaz (ör. 'deep space, cold blue tones, night').\n"
        "Yalnızca JSON döndür: "
        '{"title":"ekrana büyük yazılacak 3-6 kelimelik merak uyandıran kanca (soru veya şaşırtıcı iddia)",'
        '"look":"ortak İngilizce görsel üslup, 4-8 kelime","caption":"merak uyandıran kısa açıklama ve konuyla doğrudan ilgili 3-5 hashtag",'
        '"pixabay_query":"videonun genel konusu için 2-3 English search words",'
        '"scenes":[{"say":"seslendirme cümlesi","query":"english stock video search","image":"english cinematic image description"}]}'
    )


STORY_TOPICS = ("teknoloji ve oyun tarihinden", "bilim ve keşif tarihinden", "iş dünyası ve markalardan",
                "havacılık ve otomobil tarihinden", "internet ve yazılım tarihinden", "mühendislik ve icatlardan")


def story_style_prompt(cfg, lo, hi, topic):
    topic = topic or ("Az bilinen, gerçek ve doğrulanabilir bir hikâye seç: " + STORY_TOPICS[int.from_bytes(os.urandom(1), "big") % len(STORY_TOPICS)])
    n = scene_count(cfg["duration"], "story")
    return (
        f"Konu / talimat: {topic}\n\n"
        f"{cfg['duration']} saniyelik Türkçe bir belgesel kısa video için TEK bir gerçek hikâye anlat. Anlatım {lo}-{hi} kelime.\n"
        "Kurgu sırası:\n"
        "1. İlk cümle: hikâyenin en çarpıcı sonucunu ya da en tuhaf anını söyle ama nasıl olduğunu sakla "
        "(yalnızca biçim örneği, bu konuyu KULLANMA: 'Bir şirketi batıran şey, tek bir yanlış yazılmış rakamdı.').\n"
        "2. Arka plan: kim, ne zaman, nerede; somut isim, yıl, yer, rakam.\n"
        "3. Engel ya da çatışma: işler neden zorlaştı.\n"
        "4. Beklenmedik dönüş: kimsenin tahmin etmediği hamle ya da gerçek.\n"
        "5. Sonuç ve tek cümlelik akılda kalan kapanış.\n"
        "Dil: akıcı, sakin ama sürükleyici belgesel anlatıcısı; 'sen' diye hitap etme, soru sormak zorunlu değil, "
        "abartılı ünlem ve 'inanılmaz', 'şok' gibi boş sözler yok. Yalnızca doğrulanabilir gerçekler; emin olmadığın ayrıntıyı yazma.\n"
        f"Anlatımı sırasıyla tam {n} sahneye böl; her sahne 1 cümle, 8-14 kelime. Tüm sahnelerin toplamı {hi} kelimeyi geçmesin. "
        "Her sahnenin 'say' alanı anlatımın o parçası; 'image': tam o cümlede anlatılanı gösteren ayrıntılı İngilizce "
        "belgesel fotoğraf tarifi (belirli nesne, yer, dönem, ışık; gerçekçi; yazı ve logo yok; gerçek kişilerin yüzü yok, "
        "insanları arkadan, uzaktan ya da elleriyle göster); 'query': aynı şey için 2-4 kelimelik İngilizce stok video araması. "
        "'look' tüm görsellerin ortak üslubu (ör. 'cinematic 1980s documentary, warm tungsten light, film grain').\n"
        "Yalnızca JSON döndür: "
        '{"title":"videonun 4-8 kelimelik başlığı","look":"ortak İngilizce görsel üslup",'
        '"caption":"merak uyandıran kısa açıklama ve konuyla ilgili 3-5 hashtag","pixabay_query":"2-3 English words",'
        '"scenes":[{"say":"anlatım cümlesi","image":"english documentary photo description","query":"english stock search"}]}'
    )


EXPLAINER_TOPICS = ("istinat duvarı", "asansör", "buzdolabı", "klima", "kule vinç", "ekskavatör", "çamaşır makinesi",
                    "denizaltı", "düdüklü tencere", "kombi", "baraj", "köprü ayağı", "metro tüneli", "rüzgâr türbini",
                    "fren sistemi", "yürüyen merdiven", "şifreli kasa", "su kulesi", "güneş paneli", "deprem izolatörü")
EXPLAINER_LOOK = ("clean 3D animation render, Unreal Engine style, simple realistic materials, soft daylight, "
                  "technical explainer, cutaway cross-section where it helps")


def explainer_prompt(cfg, lo, hi, topic):
    topic = topic or ("Şu konunun nasıl çalıştığını ya da nasıl yapıldığını anlat: " +
                      EXPLAINER_TOPICS[int.from_bytes(os.urandom(1), "big") % len(EXPLAINER_TOPICS)])
    n = scene_count(cfg["duration"], "explainer")
    return (
        f"Konu / talimat: {topic}\n\n"
        f"{cfg['duration']} saniyelik Türkçe, 3D animasyonlu bir 'nasıl çalışır / nasıl yapılır' kısa videosu yaz. "
        f"Anlatım {lo}-{hi} kelime.\n"
        "Kurgu: 1) Kanca: yanlış yapılırsa ne olacağını ya da şaşırtıcı sonucu söyle "
        "(yalnızca biçim örneği: 'Bu duvarı böyle inşa edersen, ilk yağmurda yıkılır.'). "
        "2) Sorunun fiziksel nedeni (kuvvet, basınç, ısı, sürtünme… gerçek mühendislik). "
        "3) Çözüm adım adım: her adımda tek bir parça ya da işlem, neden işe yaradığıyla. "
        "4) Kapanış: sistemin bütün hâlde çalıştığını gösteren tek cümle.\n"
        "Dil: sade, akıcı, 'sen' diye hitap eden usta anlatıcı; teknik terimleri bir kez basitçe açıkla. "
        "Yalnızca doğru mühendislik bilgisi; emin olmadığın rakamı yazma.\n"
        f"Anlatımı sırasıyla tam {n} sahneye böl; her sahne 1 cümle, 6-10 kelime. Toplam {hi} kelimeyi geçmesin. "
        "'say': anlatımın o parçası. 'key': o cümleden ekranda turkuaz parlayacak 1-2 kelime (ör. 'DENGEDE', 'DIŞARI'). "
        "'image': tam o adımı gösteren İngilizce 3D sahne tarifi — HEP AYNI nesne/yapı, aynı çevre ve kamera açısına yakın; "
        "o adımda eklenen parça belirgin; gerekiyorsa kesit (cutaway) görünüm; kuvvet ya da su akışı varsa ok ve akış "
        "olarak tarif et; yazı, etiket, logo, insan yüzü yok. 'look': tüm sahnelerin ortak İngilizce 3D üslubu "
        f"(ör. '{EXPLAINER_LOOK}').\n"
        "Yalnızca JSON döndür: "
        '{"title":"KONU ADI, 1-3 kelime (ör. İSTİNAT DUVARI)","look":"ortak İngilizce 3D üslup",'
        '"caption":"\'... nasıl çalışır?\' tarzı kısa açıklama ve 3-5 hashtag","pixabay_query":"2-3 English words",'
        '"scenes":[{"say":"anlatım cümlesi","key":"VURGU","image":"english 3D render description","query":"english stock search"}]}'
    )


EXPLAINER_TEAL = "&H00C4D42D&"  # #2DD4C4 (ASS BGR) — örnekteki turkuaz


def explainer_keys(scenes):
    keys = set()
    for sc in scenes:
        keys.update(ai.norm(w) for w in str(sc.get("key") or "").split() if len(ai.norm(w)) > 1)
    return keys


def build_explainer_ass(groups, keys, title, w, h, title_seconds=3.0):
    """Örnekteki gibi: söylenen 1-2 kelime ekranın alt-ortasında iri ve kalın; vurgu kelimesi turkuaz, diğerleri beyaz.
    Başta konu adı üstte turkuaz, altında beyaz 'NASIL ÇALIŞIR?'."""
    vertical = h > w
    size = 124 if vertical else 96
    font, bold = caption_font()
    head = (
        "[Script Info]\nScriptType: v4.00+\nPlayResX: %d\nPlayResY: %d\nWrapStyle: 0\nScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, "
        "Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
        "Style: Word,%s,%d,&H00FFFFFF,&H00FFFFFF,&H00201810,&H78000000,%d,0,0,0,100,100,2,0,1,6,5,2,70,70,%d,1\n"
        "Style: Title,%s,%d,%s,&H00FFFFFF,&H00201810,&H78000000,%d,0,0,0,100,100,2,0,1,7,5,8,70,70,%d,1\n\n"
        "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    ) % (w, h, font, size, bold, int(h * (0.30 if vertical else 0.14)), font, size + 8, EXPLAINER_TEAL.rstrip("&"), bold, int(h * 0.10))
    lines = []
    if title:
        lines.append("Dialogue: 1,%s,%s,Title,,0,0,0,,{\\fad(150,250)}%s\\N{\\c&H00FFFFFF&\\fs%d}NASIL ÇALIŞIR?"
                     % (ass_time(0), ass_time(title_seconds), ass_text(ai.tr_upper(title)), int(size * 0.55)))
    for gs, ge, ws in groups:
        parts = []
        for x in ws:
            word = ass_text(ai.tr_upper(x[2])).rstrip(".,;:!?…")
            if word:
                parts.append("{\\c%s}%s{\\c&H00FFFFFF&}" % (EXPLAINER_TEAL, word) if ai.norm(x[2]) in keys else word)
        if not parts or ge - gs < 0.05:
            continue
        lines.append("Dialogue: 0,%s,%s,Word,,0,0,0,,{\\fscx80\\fscy80\\t(0,110,\\fscx100\\fscy100)}%s"
                     % (ass_time(gs), ass_time(ge), " ".join(parts)))
    return head + "\n".join(lines) + "\n"


def story_cues(timed, max_chars=64):
    """Hikâye düzeni altyazısı: cümle cümle (en çok 2 satır, ~31 harf/satır), uzunsa son virgülden bölünür."""
    cues, cur = [], []
    for w in timed:
        if cur and len(" ".join(x[2] for x in cur + [w])) > max_chars:
            commas = [i for i, x in enumerate(cur[:-1]) if re.search(r"[,;:]$", x[2])]
            cut = commas[-1] + 1 if commas else len(cur)
            cues.append(cur[:cut]); cur = cur[cut:]
        cur.append(w)
        if re.search(r"[.!?…]$", w[2]) or (re.search(r"[,;:]$", w[2]) and len(" ".join(x[2] for x in cur)) > max_chars * 0.55):
            cues.append(cur); cur = []
    if cur:
        cues.append(cur)
    return [(c[0][0], cues[i + 1][0][0] if i + 1 < len(cues) else c[-1][1] + 0.4, " ".join(x[2] for x in c)) for i, c in enumerate(cues)]


def build_story_ass(cues, w, h):
    bh, top = ai.band_geometry(w, h)
    head = (
        "[Script Info]\nScriptType: v4.00+\nPlayResX: %d\nPlayResY: %d\nWrapStyle: 0\nScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, "
        "Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
        "Style: Story,Liberation Sans,58,&H00FFFFFF,&H00FFFFFF,&H00000000,&H96000000,-1,0,0,0,100,100,0,0,1,2.5,3,8,70,70,%d,1\n\n"
        "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    ) % (w, h, top + bh + 36)
    lines = ["Dialogue: 0,%s,%s,Story,,0,0,0,,{\\fad(80,80)}%s" % (ass_time(s), ass_time(e), ass_text(t)) for s, e, t in cues if t.strip()]
    return head + "\n".join(lines) + "\n"


def parse_story(raw):
    """Modelin JSON'unu okur (``` içinde ya da etrafında metin olsa da). Sahneli biçimde anlatım = sahnelerin 'say'leri."""
    m = re.search(r"\{.*\}", raw or "", re.S)
    if not m:
        raise ValueError("Senaryo JSON değil")
    obj = json.loads(m.group(0))
    raw_scenes = obj.get("scenes") if isinstance(obj.get("scenes"), list) else []
    scenes = []
    for x in raw_scenes:
        if isinstance(x, dict) and str(x.get("say") or "").strip():
            scenes.append({"say": " ".join(str(x["say"]).split()), "query": str(x.get("query") or "").strip()[:60],
                           "image": str(x.get("image") or "").strip()[:500], "key": str(x.get("key") or "").strip()[:40],
                           **{k: " ".join(str(x.get(k) or "").split())[:60] for k in ("type", "show", "mark", "label", "sub")}})
    if scenes and not str(obj.get("script") or "").strip():
        obj["script"] = " ".join(sc["say"] for sc in scenes)
    if not str(obj.get("pixabay_query") or "").strip():
        obj["pixabay_query"] = (scenes[0]["query"] if scenes else "") or str(obj.get("title") or "")
    for k in ("title", "script", "caption", "pixabay_query"):
        if not str(obj.get(k) or "").strip():
            raise ValueError("Eksik alan: " + k)
    story = {k: str(obj[k]).strip() for k in ("title", "script", "caption", "pixabay_query")}
    story["look"] = str(obj.get("look") or "").strip()[:120]
    if not scenes:  # eski biçim: düz arama listesi, anlatıma eşit yayılır
        legacy = [str(x).strip()[:60] for x in raw_scenes if isinstance(x, str) and str(x).strip()]
        imgs = [str(x).strip()[:500] for x in (obj.get("image_prompts") or []) if str(x).strip()]
        scenes = [{"say": "", "query": q, "image": imgs[i] if i < len(imgs) else q} for i, q in enumerate(legacy)]
    story["scenes"] = scenes[:24]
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


def fit_length(story, max_words):
    """Model uzun yazarsa: kanca (ilk) ve kapanış (son) sahneleri kalır, sondan bir önceki sahneden geriye doğru atılır."""
    scenes = story.get("scenes") or []
    count = lambda: sum(len(sc["say"].split()) for sc in scenes)
    if not scenes or not all(sc["say"] for sc in scenes):
        return story
    while len(scenes) > 2 and count() > max_words:
        scenes.pop(len(scenes) - 2)
    story["scenes"] = scenes
    story["script"] = " ".join(sc["say"] for sc in scenes)
    return story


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
                return fit_length(parse_story(r.json()["choices"][0]["message"]["content"]), round(word_range(cfg["duration"])[1] * 1.1))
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


REF_SECONDS = 10.0  # Chatterbox örneğin ilk 10 sn'sini kullanır


def prepare_reference(src, dst):
    """Örneğin baştaki sessizliğini atar, 24 kHz mono WAV'a çevirir (en çok 10 sn)."""
    run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(src), "-af",
         "highpass=f=70,silenceremove=start_periods=1:start_threshold=-45dB:start_silence=0.2,loudnorm=I=-18:TP=-2",
         "-t", str(REF_SECONDS), "-ac", "1", "-ar", "24000", "-c:a", "pcm_s16le", str(dst)])
    if media_duration(dst) < 3:
        raise RuntimeError("Ses örneği çok kısa ya da sessiz (en az 5 sn net konuşma gerekli).")
    return dst


class OwnVoice:
    """chatterbox_worker.py ile (kendi sanal ortamında) konuşur; numpy bu ortamda gerekmez."""

    def __init__(self, python_bin, workdir, popen=subprocess.Popen):
        worker = Path(__file__).resolve().with_name("chatterbox_worker.py")
        Path(workdir).mkdir(parents=True, exist_ok=True)
        self.proc = popen([python_bin, str(worker), "--workdir", str(workdir)], stdin=subprocess.PIPE,
                          stdout=subprocess.PIPE, text=True, bufsize=1, cwd=str(worker.parent))
        if not self._read().get("ready"):
            raise RuntimeError("Chatterbox başlatılamadı")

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

    def close(self):
        try:
            self.proc.stdin.close()
            self.proc.wait(timeout=60)
        except Exception:
            self.proc.kill()


def own_voice(story, cfg, http=requests, voice_cls=OwnVoice):
    """Sahibin kendi sesiyle seslendirir (Chatterbox Multilingual, MIT; Perth filigranı ekler)."""
    work = OUT / "own_voice"
    work.mkdir(parents=True, exist_ok=True)
    r = http.get(cfg["own_voice"], timeout=120)
    if r.status_code != 200 or len(r.content) < 2000:
        raise RuntimeError("Ses örneği indirilemedi (HTTP %s); uygulamadan sesini yeniden kaydet." % r.status_code)
    raw = work / "sample.bin"
    raw.write_bytes(r.content)
    ref = prepare_reference(raw, work / "ref.wav")
    py = os.environ.get("CB_PYTHON") or "python"
    v = voice_cls(py, work)
    try:
        v.ask(op="ref", id="0", wavs=[str(ref)])
        wav = work / "voice.wav"
        v.ask(op="speak", id="0", text=story["script"], dst=str(wav))
    finally:
        v.close()
    p = OUT / "voice.mp3"
    run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(wav), "-af", "loudnorm=I=-16:TP=-1.5",
         "-ar", "44100", "-b:a", "160k", str(p)])
    return p


def make_voice(story, cfg):
    """Ses + kelime zamanları. Sahibin sesi istendiyse Chatterbox; yoksa Gemini + Whisper, olmazsa edge-tts."""
    groq = (os.environ.get("DUB_LLM_API_KEY") or os.environ.get("GROQ_API_KEY") or "").strip()
    if cfg.get("own_voice"):
        p = own_voice(story, cfg)  # istenen sesi başka sesle değiştirmeyiz: olmazsa iş başarısız olur
        words = []
        if groq:
            try:
                words = ai.align_words(story["script"], ai.whisper_words(p, groq))
            except Exception as e:
                print("UYARI: Whisper kelime zamanı alınamadı:", type(e).__name__)
        print("Ses (kendi sesin): %d kelime, %.1f sn" % (len(story["script"].split()), media_duration(p)))
        return p, words, "own:chatterbox"
    gem = (os.environ.get("GEMINI_API_KEY") or "").strip()
    if gem and os.environ.get("VIDEO_TTS", "gemini") == "gemini":
        p = OUT / "voice.mp3"
        try:
            model = ai.gemini_tts(story["script"], cfg["voice_key"], p, gem)
            words = []
            if groq:
                try:
                    heard = ai.whisper_words(p, groq)
                    cut = ai.intro_end(story["script"], heard)
                    if cut > 0:  # senaryoda olmayan bir girişle başladıysa kes
                        print("Ses: baştaki %.1f sn senaryo dışı, kesildi" % cut)
                        ai.trim_audio(p, cut)
                        heard = ai.whisper_words(p, groq)
                    words = ai.align_words(story["script"], heard)
                except Exception as e:
                    print("UYARI: Whisper kelime zamanı alınamadı:", type(e).__name__)
            print("Ses: %d kelime, %.1f sn (hızlandırma yok)" % (len(story["script"].split()), media_duration(p)))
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


def timed_by_chars(script, total):
    """Kelime zamanı yoksa: süreyi harf sayısına (ve noktalamadaki duraklara) göre paylaştırır."""
    words = script.split()
    if not words:
        return []
    weights = [len(w) + 2 + (4 if re.search(r"[.!?…]$", w) else 2 if re.search(r"[,;:]$", w) else 0) for w in words]
    unit, t, out = total / sum(weights), 0.0, []
    for w, k in zip(words, weights):
        out.append((t, t + k * unit, w)); t += k * unit
    return out


def even_groups(script, total, max_words=3):
    timed = timed_by_chars(script, total)
    return [(g[0][0], g[-1][1], g) for g in (timed[i:i + max_words] for i in range(0, len(timed), max_words))]


def scene_spans(scenes, timed, total):
    """Her sahnenin cümlesi seslendirmede ne zaman başlıyorsa görüntüsü de o anda gelir."""
    if not scenes:
        return []
    if not timed or not all(sc["say"] for sc in scenes):  # cümle bilgisi yok: eşit böl
        step = total / len(scenes)
        return [(i * step, (i + 1) * step if i + 1 < len(scenes) else total, sc) for i, sc in enumerate(scenes)]
    starts, idx = [], 0
    for sc in scenes:
        starts.append(timed[min(idx, len(timed) - 1)][0] if idx < len(timed) else total)
        idx += len(sc["say"].split())
    starts[0] = 0.0
    spans = [(starts[i], starts[i + 1] if i + 1 < len(scenes) else total, sc) for i, sc in enumerate(scenes)]
    return [sp for sp in spans if sp[1] - sp[0] > 0.3] or [(0.0, total, scenes[0])]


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
    captions = karaoke_lines(groups) if os.environ.get("VIDEO_CAPTIONS", "off") == "on" else []  # sahibi istemedi (2026-11-27)
    return head + "\n".join(lines + captions) + "\n"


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


def scene_clips(spans, story, aspect, max_cut=3.8):
    """Her sahneye kendi aramasından klip(ler); uzun sahne aynı aramanın 2. klibiyle bölünür. Tekrar yok."""
    key = (os.environ.get("PIXABAY_API_KEY") or "").strip()
    if not key:
        return []
    cache, used, plan = {}, set(), []
    fallback = [story.get("pixabay_query") or "", " ".join((story.get("pixabay_query") or "").split()[:2])]
    for start, end, sc in spans:
        cuts = max(1, math.ceil((end - start) / max_cut))
        pick = []
        for q in [sc.get("query") or ""] + fallback:
            if not q:
                continue
            if q not in cache:
                cache[q] = search_clips(q, aspect, key)
            pick += [u for u in cache[q] if u not in used and u not in pick]
            if len(pick) >= cuts:
                break
        if not pick:
            continue
        step = (end - start) / cuts
        for c in range(cuts):
            u = pick[c % len(pick)]; used.add(u)
            plan.append((start + c * step, start + (c + 1) * step, u))
    return plan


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


def finish_kinetic(story, cfg, audio, voice_engine, words, spans, total, w, h):
    """Kinetik yazı: yazı sahneleri koyu kahve zemin, 'image' sahneleri 3D karakter görseli; yazılar ASS ile."""
    want = [i for i, (_, _, sc) in enumerate(spans) if kn.scene_type(sc) == "image"]
    pics, engines = {}, []
    if want and os.environ.get("VIDEO_VISUALS", "ai") == "ai":
        look = story.get("look") or kn.KINETIC_LOOK
        imgs, engines = ai.make_images([spans[i][2]["image"] + ", " + look for i in want], OUT, w, h, render3d=True)
        pics = dict(zip(want, imgs)) if len(imgs) == len(want) else {}
    spans = [(s, e, sc if i in pics or kn.scene_type(sc) != "image" else {**sc, "type": "text"}) for i, (s, e, sc) in enumerate(spans)]
    segments = []
    for i, (start, end, sc) in enumerate(spans):
        take, seg = end - start, OUT / ("seg_%02d.mp4" % i)
        if i in pics:
            src = ["-loop", "1", "-framerate", "30", "-t", "%.3f" % take, "-i", str(pics[i]),
                   "-vf", kn.image_filter(w, h, take, ai.MOTIONS[i % len(ai.MOTIONS)])]
        else:
            src = ["-f", "lavfi", "-i", kn.background_filter(w, h, take)]
        run(["ffmpeg", "-y"] + src + ["-t", "%.3f" % take, "-an", "-c:v", "libx264", "-preset", "veryfast",
                                      "-pix_fmt", "yuv420p", str(seg)])
        segments.append(seg)
    silent, listing, ass = OUT / "silent.mp4", OUT / "concat.txt", OUT / "captions.ass"
    listing.write_text("".join("file '" + str(p.resolve()) + "'\n" for p in segments), encoding="utf-8")
    run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy", str(silent)])
    font, bold = caption_font()
    ass.write_text(kn.build_kinetic_ass(spans, w, h, font, bold), encoding="utf-8")
    fonts = (":fontsdir=" + str(FONTS)) if FONTS.exists() else ""
    music = pick_music()
    mix = audio_mix(bool(music), total)
    cmd = ["ffmpeg", "-hide_banner", "-loglevel", "warning", "-y", "-i", str(silent), "-i", str(audio)]
    if music:
        cmd += ["-stream_loop", "-1", "-i", str(music)]
    cmd += ["-filter_complex", "[0:v]subtitles=" + str(ass.resolve()) + fonts + "[vout]" + (";" + mix if mix else ""),
            "-map", "[vout]", "-map", "[a]" if mix else "1:a:0", "-t", "%.3f" % total, "-c:v", "libx264", "-preset", "medium",
            "-crf", "20", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "192k", "-movflags", "+faststart", str(OUT / "video.mp4")]
    subprocess.run(cmd, check=True)
    print(json.dumps({"title": story["title"], "caption": story["caption"], "aspect": cfg["aspect"], "seconds": round(total, 1),
                      "style": "kinetic", "scenes": len(spans), "clips": 0, "images": len(pics), "imageEngines": sorted(set(engines)),
                      "voice": voice_engine, "timedWords": len(words), "music": bool(music)}, ensure_ascii=False))


def main():
    OUT.mkdir(exist_ok=True)
    cfg = settings()
    w, h = frame_size(cfg["aspect"])
    story = make_story(cfg)
    (OUT / "metadata.json").write_text(json.dumps({**story, "aspect": cfg["aspect"]}, ensure_ascii=False, indent=2), encoding="utf-8")
    audio, words, voice_engine = make_voice(story, cfg)
    total = media_duration(audio)
    silent = OUT / "silent.mp4"
    style = video_style(cfg["aspect"], cfg["prompt"])
    timed = ai.align_words(story["script"], words) if words else timed_by_chars(story["script"], total)
    spans = scene_spans(story["scenes"], timed, total)
    images, engines, plan = [], [], []
    if style == "kinetic":
        return finish_kinetic(story, cfg, audio, voice_engine, words, spans, total, w, h)
    if os.environ.get("VIDEO_VISUALS", "ai") == "ai" and spans and all(sc.get("image") for _, _, sc in spans):
        look = story.get("look") or ""
        if style == "explainer" and not look:
            look = EXPLAINER_LOOK
        images, engines = ai.make_images([sc["image"] + (", " + look if look else "") for _, _, sc in spans], OUT, w, h,
                                         wide=(style == "story"), render3d=(style == "explainer"))
        if len(images) != len(spans):
            images = []  # sahne ile görsel sırası kaymasın
    if not images:
        plan = scene_clips(spans, story, cfg["aspect"])
    segments = []
    if images:  # yapay zekâ görselleri: her biri kendi cümlesi boyunca, yumuşak hareketle
        for i, ((start, end, _), img) in enumerate(zip(spans, images)):
            take = end - start
            seg = OUT / ("seg_%02d.mp4" % i)
            motion = ai.MOTIONS[i % len(ai.MOTIONS)]
            look = (["-filter_complex", ai.band_filter(w, h, take, motion), "-map", "[v]"] if style == "story"
                    else ["-vf", ai.still_filter(w, h, take, motion)])
            run(["ffmpeg", "-y", "-loop", "1", "-framerate", "30", "-t", "%.3f" % take, "-i", str(img)] + look +
                ["-an", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(seg)])
            segments.append(seg)
    elif plan:  # stok video: her klip kendi cümlesi söylenirken ekranda
        raws = {}
        for i, (start, end, url) in enumerate(plan):
            take = (plan[i + 1][0] if i + 1 < len(plan) else total) - start
            if url not in raws:
                raws[url] = OUT / ("raw_%02d.mp4" % len(raws))
                rr = requests.get(url, timeout=120); rr.raise_for_status(); raws[url].write_bytes(rr.content)
            seg = OUT / ("seg_%02d.mp4" % i)
            look = (["-filter_complex", ai.band_filter(w, h, take, "zoom_in" if i % 2 == 0 else "zoom_out"), "-map", "[v]"]
                    if style == "story" else ["-vf", scale_filter(w, h, take, i % 2 == 0)])
            run(["ffmpeg", "-y", "-stream_loop", "-1", "-i", str(raws[url]), "-t", "%.3f" % take] + look +
                ["-an", "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(seg)])
            segments.append(seg)
    if segments:
        listing = OUT / "concat.txt"
        listing.write_text("".join("file '" + str(p.resolve()) + "'\n" for p in segments), encoding="utf-8")
        run(["ffmpeg", "-y", "-f", "concat", "-safe", "0", "-i", str(listing), "-c", "copy", str(silent)])
    else:  # no Pixabay key or no hits: dark background, captions carry the video
        run(["ffmpeg", "-y", "-f", "lavfi", "-i", f"color=c=0x0d1020:s={w}x{h}:r=30", "-t", str(total),
             "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", str(silent)])
    ass = OUT / "captions.ass"
    fonts = (":fontsdir=" + str(FONTS)) if FONTS.exists() else ""
    if style == "story":  # örnekteki gibi: cümle görselin altında, ilerleme çubuğu yok (TikTok kendi çubuğunu gösterir)
        ass.write_text(build_story_ass(story_cues(timed), w, h), encoding="utf-8")
        vf = "subtitles=" + str(ass.resolve()) + fonts
    elif style == "explainer":  # örnek kanal gibi ilerleme çubuğu yok, kelimeler hep açık
        ass.write_text(build_explainer_ass(group_words(timed, 2, 15), explainer_keys(story["scenes"]), story["title"], w, h),
                       encoding="utf-8")
        vf = "subtitles=" + str(ass.resolve()) + fonts
    else:
        ass.write_text(build_ass(group_words(timed, 2, 14), story["title"], w, h), encoding="utf-8")
        bar = 14 if h > w else 10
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
    print(json.dumps({"title": story["title"], "caption": story["caption"], "aspect": cfg["aspect"], "seconds": round(total, 1), "style": style, "scenes": len(spans), "clips": len(plan), "images": len(images),
                      "imageEngines": sorted(set(engines)), "voice": voice_engine, "timedWords": len(words), "music": bool(music)}, ensure_ascii=False))


if __name__ == "__main__":
    main()
