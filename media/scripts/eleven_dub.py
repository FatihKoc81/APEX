#!/usr/bin/env python3
"""ElevenLabs Dubbing ile Türkçe dublaj (isteğe bağlı, sahip isteği 2026-12-01).

GitHub makinesinde çalışır, GPU gerekmez: videoyu ElevenLabs'e yükler, oyuncuların kendi sesine benzeyen Türkçe dublajı
bekler ve APEX'in beklediği dosyaları yazar: <out>/video_dublaj.mp4, dublaj_tr.srt (varsa), dublaj.json.
Anahtar ELEVENLABS_API_KEY ortam değişkeninden (GitHub secret) okunur; hiçbir yere yazılmaz.
Başarısız olursa (anahtar yok, kota doldu, hata) 3 ile çıkar; iş akışı Kaggle GPU'daki ücretsiz dublaja geçer.

Kullanım: python scripts/eleven_dub.py <video.mp4 | https://…mp4> --out kout/output [--source-lang en]
"""
import argparse
import json
import os
import sys
import time
import urllib.request
from pathlib import Path

API = os.environ.get("ELEVENLABS_BASE_URL", "https://api.elevenlabs.io") + "/v1"
FALLBACK = 3


def _req(method, path, key, data=None, headers=None, timeout=120):
    req = urllib.request.Request(API + path, data=data, method=method, headers={"xi-api-key": key, **(headers or {})})
    return urllib.request.urlopen(req, timeout=timeout)


def multipart(fields, file_field, file_path):
    boundary = "----apexdub%d" % int(time.time() * 1000)
    parts = []
    for k, v in fields.items():
        parts.append(("--%s\r\nContent-Disposition: form-data; name=\"%s\"\r\n\r\n%s\r\n" % (boundary, k, v)).encode())
    parts.append(("--%s\r\nContent-Disposition: form-data; name=\"%s\"; filename=\"%s\"\r\nContent-Type: video/mp4\r\n\r\n"
                  % (boundary, file_field, Path(file_path).name)).encode())
    parts.append(Path(file_path).read_bytes())
    parts.append(("\r\n--%s--\r\n" % boundary).encode())
    return b"".join(parts), "multipart/form-data; boundary=" + boundary


def dub(src, out, source_lang="", key=None, poll=20, limit_minutes=180, sleep=time.sleep):
    key = key or os.environ.get("ELEVENLABS_API_KEY", "").strip()
    if not key:
        print("ElevenLabs anahtarı yok; ücretsiz Kaggle dublajı kullanılacak.", flush=True)
        return False
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    if str(src).startswith("https://"):
        local = out.parent / "eleven_source.mp4"
        urllib.request.urlretrieve(str(src), local)
        src = local
    fields = {"target_lang": "tr", "num_speakers": "0", "watermark": "false", "name": "APEX dublaj"}
    if source_lang:
        fields["source_lang"] = source_lang
    body, ctype = multipart(fields, "file", src)
    try:
        with _req("POST", "/dubbing", key, body, {"content-type": ctype}, timeout=600) as r:
            job = json.loads(r.read())
    except urllib.error.HTTPError as e:
        print("ElevenLabs dublajı başlatılamadı (HTTP %s): %s" % (e.code, e.read()[:300].decode(errors="replace")), flush=True)
        return False
    did = job.get("dubbing_id")
    if not did:
        print("ElevenLabs yanıtında dubbing_id yok.", flush=True)
        return False
    print("ElevenLabs dublajı başladı (%s), tahmini %s sn…" % (did, job.get("expected_duration_sec", "?")), flush=True)
    for _ in range(int(limit_minutes * 60 / poll)):
        with _req("GET", "/dubbing/" + did, key) as r:
            st = json.loads(r.read())
        status = (st.get("status") or "").lower()
        if status == "dubbed":
            break
        if status in ("failed", "error"):
            print("ElevenLabs dublajı başarısız: %s" % st.get("error", ""), flush=True)
            return False
        sleep(poll)
    else:
        print("ElevenLabs dublajı süre sınırını aştı.", flush=True)
        return False
    with _req("GET", "/dubbing/%s/audio/tr" % did, key, timeout=900) as r:
        (out / "video_dublaj.mp4").write_bytes(r.read())
    try:
        with _req("GET", "/dubbing/%s/transcript/tr?format_type=srt" % did, key) as r:
            (out / "dublaj_tr.srt").write_bytes(r.read())
    except Exception:
        pass
    (out / "dublaj.json").write_text(json.dumps({
        "ai_generated": True, "voice_clone": "elevenlabs_dubbing", "translator": "ElevenLabs",
        "lipsync": False, "source_language": source_lang or "otomatik", "elevenlabs_dubbing_id": did,
    }, ensure_ascii=False), encoding="utf-8")
    print("ElevenLabs dublajı hazır.", flush=True)
    return True


def main(argv=None):
    ap = argparse.ArgumentParser()
    ap.add_argument("source")
    ap.add_argument("--out", default="kout/output")
    ap.add_argument("--source-lang", default="")
    a = ap.parse_args(argv)
    try:
        ok = dub(a.source, a.out, a.source_lang)
    except Exception as e:  # ağ hatası vb.: ücretsiz yola geç
        print("ElevenLabs hatası: %s" % str(e)[:300], flush=True)
        ok = False
    sys.exit(0 if ok else FALLBACK)


if __name__ == "__main__":
    main()
