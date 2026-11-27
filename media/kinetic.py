"""Kinetik yazı üslubu (sahibin örneği 2026-11-27, 'Heretic' kısası): koyu kahve zemin, somon renkli iri yazılar,
kelime kelime beliren başlıklar, karışık harflerden çözülen kelime, sayan sayaç, arada 3D karakter görselleri."""
import random
import re

import video_ai as ai

KINETIC_RE = re.compile(r"kinetik|tipografi|yaz[ıi]\s*animasyon|hareketli\s+yaz[ıi]|motion\s*(?:graphic|typograph)", re.I)
BG = "0x2B221D"                 # koyu kahve
SALMON = "&H007BA0F2&"          # #F2A07B (ASS BGR)
CREAM = "&H00E6EEF3&"           # #F3EEE6
MUTED = "&H00868F9C&"           # #9C8F86
SCRAMBLE_CHARS = "%@#$&*?!0123456789ABCDEFGHKXZ"
TYPES = ("text", "number", "scramble", "image")
KINETIC_LOOK = ("stylized 3D cartoon character render, Pixar-like, warm cinematic workshop lighting, "
                "dark brown and burnt orange palette, soft depth of field, subject on the right third")


def kinetic_prompt(cfg, lo, hi, topic, n):
    topic = topic or "Teknoloji veya yapay zekâ dünyasından şaşırtıcı, doğrulanabilir bir gelişme seç."
    return (
        f"Konu / talimat: {topic}\n\n"
        f"{cfg['duration']} saniyelik Türkçe dikey kısa video yaz; ekranda kinetik yazı (motion typography) kullanılacak. "
        f"Anlatım {lo}-{hi} kelime.\n"
        "Kurgu: 1) Kanca: şaşırtıcı iddia ('Bunu otomatik yapan araç bile var'). 2) Konunun adı ve ne yaptığı. "
        "3) Somut rakamlar ve sonuçlar. 4) Kapanış ve tek bir soru.\n"
        "Kısa, enerjik konuşma dili; 'sen' diye hitap et. Yalnızca doğrulanabilir bilgi; emin olmadığın rakamı yazma.\n"
        f"Anlatımı sırasıyla tam {n} sahneye böl; her sahne 1 cümle, 5-9 kelime. Toplam {hi} kelimeyi geçmesin.\n"
        "Her sahnenin alanları: 'say': anlatımın o parçası. 'type': ekranda ne olacağı — "
        "'text' (iri başlık), 'number' (sayan sayaç; yalnızca gerçek bir rakam varsa), "
        "'scramble' (karışık harflerden çözülen tek önemli kelime/isim), 'image' (3D karakter görseli + başlık). "
        "Türleri karıştır: en az 2 'number' ya da 'scramble', en az 2 'image', gerisi 'text'. "
        "'show': ekrana yazılacak 1-5 kelimelik kısa ifade (number için '8500+' gibi rakam, scramble için tek kelime). "
        "'mark': 'show' içinden somon renkle vurgulanacak tek kelime. 'label': üstte küçük harfli gri etiket, 2-4 kelime "
        "(ör. 'SANSÜRÜ KALDIRAN ARAÇ'). 'sub': number için altta kısa açıklama (ör. '88 MİLYON KEZ İNDİRİLDİ'), "
        "diğerlerinde boş. 'image': yalnızca type 'image' ise, anlatılanı simgeleyen İngilizce 3D karakter sahnesi tarifi "
        "(aynı karakter her görselde; yazı, logo yok).\n"
        "Yalnızca JSON döndür: "
        '{"title":"3-6 kelimelik kanca","caption":"kısa açıklama ve 3-5 hashtag","pixabay_query":"2-3 English words",'
        '"look":"ortak İngilizce görsel üslup",'
        '"scenes":[{"say":"anlatım cümlesi","type":"text","show":"EKRAN YAZISI","mark":"YAZISI","label":"ETİKET",'
        '"sub":"","image":""}]}'
    )


def scene_type(sc):
    t = str(sc.get("type") or "").strip().lower()
    if t == "number" and not re.match(r"^\D{0,3}\d", str(sc.get("show") or "")):
        return "text"  # rakamsız sayaç olmaz
    if t == "image" and not str(sc.get("image") or "").strip():
        return "text"
    return t if t in TYPES else "text"


def esc(t):
    return str(t).replace("\\", "").replace("{", "(").replace("}", ")").replace("\n", " ").strip()


def t_ass(t):
    cs = int(round(max(0.0, t) * 100))
    return "%d:%02d:%02d.%02d" % (cs // 360000, cs // 6000 % 60, cs // 100 % 60, cs % 100)


def wrap(words, max_chars):
    lines, cur = [], []
    for w in words:
        if cur and len(" ".join(cur + [w])) > max_chars:
            lines.append(cur); cur = []
        cur.append(w)
    if cur:
        lines.append(cur)
    return lines


def split_number(show):
    m = re.match(r"^(\D{0,3}?)([\d.,]+)(.*)$", show.strip())
    if not m:
        return None
    digits = re.sub(r"[.,]", "", m.group(2))
    return (m.group(1), int(digits), m.group(3), "." in m.group(2)) if digits else None


def fmt_number(prefix, n, suffix, dots):
    s = "{:,}".format(n).replace(",", ".") if dots else str(n)
    return prefix + s + suffix


def scrambled(word, k, steps, rnd):
    """k. adımda kelimenin baştan k/steps kadarı yerinde, gerisi rastgele işaret."""
    keep = round(len(word) * k / steps)
    return word[:keep] + "".join(c if c == " " else rnd.choice(SCRAMBLE_CHARS) for c in word[keep:])


def header(w, h, font, bold):
    big = 190 if h > w else 150
    return (
        "[Script Info]\nScriptType: v4.00+\nPlayResX: %d\nPlayResY: %d\nWrapStyle: 2\nScaledBorderAndShadow: yes\n\n"
        "[V4+ Styles]\nFormat: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, "
        "Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding\n"
        "Style: Head,{f},{s},{c},{c},&H00141A1E,&H64000000,{b},0,0,0,100,100,0,0,1,0,3,5,60,60,0,1\n"
        "Style: Big,{f},{big},{sa},{sa},&H00141A1E,&H64000000,{b},0,0,0,100,100,0,0,1,0,3,5,40,40,0,1\n"
        "Style: Label,DejaVu Sans Mono,{ls},{mu},{mu},&H00000000,&H00000000,-1,0,0,0,100,100,6,0,1,0,0,5,40,40,0,1\n"
        "Style: Sub,{f},{ss},{c},{c},&H00141A1E,&H64000000,{b},0,0,0,100,100,1,0,1,0,2,5,40,40,0,1\n"
        "Style: Bar,DejaVu Sans,10,{sa},{sa},&H00000000,&H00000000,0,0,0,0,100,100,0,0,1,0,0,7,0,0,0,1\n\n"
        "[Events]\nFormat: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text\n"
    ).replace("{f}", font).replace("{b}", str(bold)).replace("{c}", CREAM).replace("{sa}", SALMON).replace("{mu}", MUTED) \
        .replace("{s}", str(118 if h > w else 96)).replace("{big}", str(big)).replace("{ls}", str(34 if h > w else 30)) \
        .replace("{ss}", str(56 if h > w else 46)) % (w, h)


def ev(layer, s, e, style, text):
    return "Dialogue: %d,%s,%s,%s,,0,0,0,,%s" % (layer, t_ass(s), t_ass(e), style, text)


def bar(x, y, width, height=12):
    return "{\\an7\\pos(%d,%d)\\bord0\\shad0\\p1}m 0 0 l %d 0 %d %d 0 %d{\\p0}" % (x, y, width, width, height, height)


def headline(s, e, sc, w, h, left=False, cy=None):
    """Kelimeler 90 ms arayla küçükten büyüyerek gelir; vurgu kelimesi somon ve altı çizgili."""
    words = [esc(ai.tr_upper(x)) for x in str(sc.get("show") or sc.get("say") or "").split()][:8]
    mark = ai.norm(sc.get("mark") or "")
    size = 118 if h > w else 96
    lines = wrap(words, 11 if h > w else 18)
    lh = int(size * 1.08)
    cy = cy if cy is not None else h // 2
    y0 = cy - lh * (len(lines) - 1) // 2
    out, i = [], 0
    for li, line in enumerate(lines):
        y = y0 + li * lh
        parts = []
        for word in line:
            d = int(i * 90)
            col = SALMON if mark and ai.norm(word) == mark else CREAM
            parts.append("{\\alpha&HFF&\\c%s\\fscx70\\fscy70\\t(%d,%d,\\alpha&H00&\\fscx100\\fscy100)}%s"
                         % (col, d, d + 140, word))
            i += 1
        pos = "{\\an4\\pos(70,%d)}" % y if left else "{\\an5\\pos(%d,%d)}" % (w // 2, y)
        out.append(ev(2, s, e, "Head", pos + " ".join(parts)))
        if mark and any(ai.norm(x) == mark for x in line):  # vurgu çizgisi satırın altında
            width = int(min(w - 140, len(" ".join(line)) * size * 0.62))
            x = 70 if left else (w - width) // 2
            out.append(ev(1, s + 0.25, e, "Bar", "{\\fad(120,0)}" + bar(x, y + int(size * 0.48), width)))
    return out


def label_line(s, e, sc, w, y):
    lab = esc(ai.tr_upper(sc.get("label") or ""))
    return [ev(2, s, e, "Label", "{\\fad(150,100)\\pos(%d,%d)}%s" % (w // 2, y, lab))] if lab else []


def kinetic_events(spans, w, h, seed=7):
    rnd = random.Random(seed)
    out = []
    for s, e, sc in spans:
        kind = scene_type(sc)
        if kind == "number" and split_number(str(sc.get("show"))):
            prefix, n, suffix, dots = split_number(str(sc["show"]))
            out += label_line(s, e, sc, w, int(h * 0.36))
            steps, dur = 18, min(0.9, (e - s) * 0.5)
            for k in range(steps):  # ease-out: hızlı başlar, yavaşlayarak durur
                v = int(round(n * (1 - (1 - (k + 1) / steps) ** 3)))
                a = s + dur * k / steps
                b = s + dur * (k + 1) / steps if k + 1 < steps else e
                out.append(ev(2, a, b, "Big", "{\\pos(%d,%d)}%s" % (w // 2, h // 2, esc(fmt_number(prefix, v, suffix, dots)))))
            width = int(w * 0.62)
            out.append(ev(1, s + dur, e, "Bar", "{\\fad(150,0)}" + bar((w - width) // 2, h // 2 + 120, width, 6)))
            sub = esc(ai.tr_upper(sc.get("sub") or ""))
            if sub:
                out.append(ev(2, s + dur, e, "Sub", "{\\fad(200,0)\\pos(%d,%d)}%s" % (w // 2, h // 2 + 185, sub)))
        elif kind == "scramble":
            raw = (str(sc.get("show") or "").split() or [""])[0]
            word = esc(raw if raw.isupper() else ai.tr_upper(raw))  # büyük harfle gelen isim olduğu gibi (HERETIC, HERETİC değil)
            if not word:
                out += headline(s, e, sc, w, h); continue
            out += label_line(s, e, sc, w, int(h * 0.40))
            steps, dur = 12, min(0.8, (e - s) * 0.5)
            for k in range(steps):
                a, b = s + dur * k / steps, s + dur * (k + 1) / steps
                out.append(ev(2, a, b, "Big", "{\\pos(%d,%d)\\c%s}%s" % (w // 2, h // 2, MUTED, scrambled(word, k, steps, rnd))))
            out.append(ev(2, s + dur, e, "Big", "{\\pos(%d,%d)\\fscx108\\fscy108\\t(0,160,\\fscx100\\fscy100)}%s" % (w // 2, h // 2, word)))
        elif kind == "image":
            out += headline(s, e, sc, w, h, left=True, cy=int(h * (0.70 if h > w else 0.62)))
        else:
            out += label_line(s, e, sc, w, int(h * 0.36))
            out += headline(s, e, sc, w, h)
    return out


def build_kinetic_ass(spans, w, h, font="DejaVu Sans", bold=-1):
    return header(w, h, font, bold) + "\n".join(kinetic_events(spans, w, h)) + "\n"


def background_filter(w, h, take):
    """Yazı sahnesi zemini: koyu kahve, kenarları kararan hafif ışık, çok hafif kıpırdayan doku."""
    return (f"color=c={BG}:s={w}x{h}:r=30:d={take:.3f},noise=alls=6:allf=t,"
            "vignette=PI/4,format=yuv420p")


def image_filter(w, h, take, motion):
    """Karakter görseli: hareketli, alt kısmı karartılmış ki başlık okunsun."""
    return ai.still_filter(w, h, take, motion).replace(",fps=30,format=yuv420p", "") + \
        f",drawbox=x=0:y=ih*0.52:w=iw:h=ih*0.48:color=0x1A1410@0.55:t=fill,fps=30,format=yuv420p"
