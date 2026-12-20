"""Sahibinin kendi ElevenLabs sesinden iki anlatım tarzı (sahip 2026-12-19).

"Fikret tarzı": sıcak, doğal, sohbet eder gibi. "Kiper tarzı": ağır, derin, duygulu, şiir okur gibi.
Ses her zaman sahibinin kendi klonudur; başka kimsenin kaydı yüklenmez, tını başkasına benzetilmez.
Her tarz için kendi sesinden Voice Remix ile bir varyant denenir ("Fatih · <tarz>" adıyla hesaba kaydedilir);
remix olmazsa kendi sesi + tarz ayarları kullanılır. Her tarzdan bir örnek MP3 ve styles.json üretilir.

Kullanım: python eleven_styles.py create OUT_DIR   (ELEVENLABS_API_KEY, isteğe bağlı ELEVENLABS_VOICE_ID)
Anahtar hiçbir yere yazdırılmaz.
"""
import base64
import json
import os
import sys
import urllib.error
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import eleven_dub as ed  # noqa: E402
import eleven_self as es  # noqa: E402

TTS_MODEL = os.environ.get("ELEVENLABS_TTS_MODEL", "eleven_multilingual_v2")

# server/src/voicestyles.ts ile aynı anahtar, ad ve ayarlar.
STYLES = [
    {"key": "fikret", "label": "Fikret tarzı", "voice_name": "Fatih · Fikret tarzı",
     "remix": ("Same speaker, same identity. Warmer, slightly deeper and fuller tone; relaxed, natural, conversational "
               "storytelling in Turkish, friendly and sincere, as if talking to a close friend, medium-slow pace."),
     "settings": {"stability": 0.5, "similarity_boost": 1.0, "style": 0.3, "use_speaker_boost": True, "speed": 0.95},
     "text": ("Bak sana bir şey anlatayım. Geçen akşam balkona çıktım, çayımı koydum, öylece oturdum. Şehir yavaş yavaş "
              "susuyordu. İnsan bazen hiçbir şey yapmadan oturunca anlıyor, asıl kıymetli olan o sessiz anlarmış. "
              "Sen de dene bir akşam, telefonu bırak, sadece dinle.")},
    {"key": "kiper", "label": "Kiper tarzı", "voice_name": "Fatih · Kiper tarzı",
     "remix": ("Same speaker, same identity. Deeper, richer and more resonant mature tone; slow, solemn and deeply "
               "emotional poetic recitation in Turkish, with long dramatic pauses and a heavy, moving delivery."),
     "settings": {"stability": 0.4, "similarity_boost": 1.0, "style": 0.5, "use_speaker_boost": True, "speed": 0.85},
     "text": ("Gece iner yavaş yavaş, şehrin omuzlarına. Bir pencere yanar uzakta, bir umut gibi titrek. "
              "Ve ben beklerim, susarak, bütün yorgunluğumla. Çünkü bilirim, her karanlığın sonunda bir sabah vardır. "
              "Yeter ki yürek, inanmaktan vazgeçmesin.")},
]


def _post_json(path, body, k, req=None, timeout=300):
    data = json.dumps(body).encode()
    with (req or ed._req)("POST", path, k, data, {"content-type": "application/json"}, timeout=timeout) as r:
        return r.read()


def _err(e):
    try:
        return "HTTP %s %s" % (e.code, e.read().decode("utf-8", "replace")[:300])
    except Exception:
        return "HTTP %s" % getattr(e, "code", "?")


def find_named(voices, name):
    return next((v for v in voices or [] if (v.get("name") or "").strip() == name), None)


def remix_voice(base_id, style, k, req=None):
    """Kendi sesinden remix: ilk önizlemeyi hesaba yeni ses olarak kaydeder, voice_id döner."""
    raw = _post_json("/text-to-voice/%s/remix" % base_id,
                     {"voice_description": style["remix"], "text": style["text"]}, k, req)
    previews = json.loads(raw).get("previews") or []
    if not previews or not previews[0].get("generated_voice_id"):
        raise RuntimeError("remix önizleme dönmedi")
    gid = previews[0]["generated_voice_id"]
    body = {"voice_name": style["voice_name"], "voice_description": style["remix"][:1000], "generated_voice_id": gid,
            "labels": {"apex_style": style["key"], "base": "owner"}}
    for path in ("/text-to-voice", "/text-to-voice/create-voice-from-preview"):
        try:
            return json.loads(_post_json(path, body, k, req)).get("voice_id")
        except urllib.error.HTTPError as e:
            if e.code not in (404, 405):
                raise
    raise RuntimeError("remix sesi kaydedilemedi")


def speak(voice_id, style, dst, k, req=None, text=None):
    raw = _post_json("/text-to-speech/%s?output_format=mp3_44100_128" % voice_id,
                     {"text": text or style["text"], "model_id": TTS_MODEL, "voice_settings": style["settings"]}, k, req)
    Path(dst).write_bytes(raw)
    return Path(dst)


def history_sample(voice_id, dst, k, req=None):
    """Kredi bitince: bu sesle daha önce okunmuş son kayıt ElevenLabs geçmişinden indirilir (kredi harcamaz)."""
    items = es.get_json("/history?page_size=5&voice_id=%s" % voice_id, k, req).get("history") or []
    item = next((h for h in items if h.get("voice_id") in (None, voice_id)), None)
    if not item:
        raise RuntimeError("geçmişte kayıt yok")
    with (req or ed._req)("GET", "/history/%s/audio" % item["history_item_id"], k, timeout=120) as r:
        Path(dst).write_bytes(r.read())
    return Path(dst)


def credits_left(k, req=None):
    try:
        s = es.get_json("/user/subscription", k, req)
        return int(s.get("character_limit", 0)) - int(s.get("character_count", 0))
    except Exception:
        return None


def create(out_dir, k=None, req=None, remix=False, text=None):
    k = k or es.key()
    if not k:
        raise RuntimeError("ElevenLabs anahtarı yok.")
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    base = es.own_voice(k, req)
    voices = es.get_json("/voices", k, req).get("voices") or []
    print("Temel ses: %s (%s)" % (base.get("name", "?"), base.get("category", "?")), flush=True)
    results = []
    left = credits_left(k, req) if text else None
    if text:
        # Kısa örnek (sahip 2026-12-20 "Sesi de ver mp3 olarak", 13 kredi): flash/turbo karakter başı 0.5 kredi.
        per = 0.5 if ("flash" in TTS_MODEL or "turbo" in TTS_MODEL) else 1.0
        print("Kalan kredi: %s, örnek başına ~%d" % (left, len(text) * per), flush=True)
    for st in (sorted(STYLES, key=lambda s: s["key"] != "kiper") if text else STYLES):
        item = {"key": st["key"], "label": st["label"], "voice_name": st["voice_name"], "base_voice_id": base["voice_id"],
                "voice_id": base["voice_id"], "remix": False, "settings": st["settings"]}
        have = find_named(voices, st["voice_name"]) if remix else None
        if have:
            item.update(voice_id=have["voice_id"], remix=True)
            print("%s: hesapta zaten var." % st["label"], flush=True)
        elif remix:
            try:
                vid = remix_voice(base["voice_id"], st, k, req)
                if vid:
                    item.update(voice_id=vid, remix=True)
                    print("%s: kendi sesinden remix kaydedildi." % st["label"], flush=True)
            except urllib.error.HTTPError as e:
                item["remix_error"] = _err(e)
                print("%s: remix olmadı (%s), kendi sesi + tarz ayarı kullanılacak." % (st["label"], item["remix_error"]), flush=True)
            except Exception as e:
                item["remix_error"] = str(e)[:200]
                print("%s: remix olmadı (%s)." % (st["label"], item["remix_error"]), flush=True)
        if text and left is not None and left < len(text) * per:
            print("%s: kredi yetmiyor, atlandı." % st["label"], flush=True)
            results.append(item)
            continue
        try:
            speak(item["voice_id"], st, out / ("%s.mp3" % st["key"]), k, req, text=text)
            item["sample"] = "%s.mp3" % st["key"]
            if left is not None:
                left -= int(len(text) * per + 0.999)
        except urllib.error.HTTPError as e:
            item["sample_error"] = _err(e)
            print("%s: örnek okunamadı (%s)." % (st["label"], item["sample_error"]), flush=True)
            if text:
                results.append(item)
                continue
            try:
                history_sample(item["voice_id"], out / ("%s.mp3" % st["key"]), k, req)
                item["sample"] = "%s.mp3" % st["key"]
                print("%s: geçmişteki son okuma alındı." % st["label"], flush=True)
            except Exception as e2:
                print("%s: geçmişte de kayıt yok (%s)." % (st["label"], str(e2)[:120]), flush=True)
        results.append(item)
    (out / "styles.json").write_text(json.dumps({"styles": results}, ensure_ascii=False, indent=2), encoding="utf-8")
    return results


def main(argv=None):
    argv = argv if argv is not None else sys.argv[1:]
    if len(argv) != 2 or argv[0] != "create":
        print(__doc__)
        return 2
    try:
        res = create(argv[1], remix=os.environ.get("STYLE_REMIX", "0") == "1", text=os.environ.get("STYLE_TEXT", "").strip() or None)  # sahip: remix sesine benzemiyor
    except Exception as e:
        print("Hata: %s" % (str(e)[:300]), flush=True)
        return 1
    ok = [r for r in res if r.get("sample")]
    print("Hazır: %d/%d tarz (%s)" % (len(ok), len(res), ", ".join(
        "%s=%s" % (r["label"], "remix" if r["remix"] else "ayar") for r in res)), flush=True)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main())
