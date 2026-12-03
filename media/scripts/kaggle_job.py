"""Dublaj işini Kaggle GPU'sunda çalıştırır (GitHub Actions'tan çağrılır).

  python scripts/kaggle_job.py build --out kernel   # girdiler ortam değişkenlerinden
  python scripts/kaggle_job.py wait <kullanıcı/çekirdek>

Her iş kendi özel (private) Kaggle çekirdeğinde çalışır: dublaj-<job_id>.
Hiçbir anahtar çekirdeğe yazılmaz; çeviri Kaggle'da yerel Qwen3-4B ile (Apache-2.0) yapılır,
olmazsa NLLB-200 (ticari değil) devreye girer.
Ses motoru DUB_VOICE_ENGINE: chatterbox (varsayılan, MIT, kendi sanal ortamında) veya xtts.
"""
import argparse
import base64
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path
from urllib.parse import urlparse

JOB_RE = re.compile(r"^[a-f0-9]{12}$")
LANG_RE = re.compile(r"^([a-z]{2,3})?$")
ENGINES = ("chatterbox", "xtts")
# Betikler APEX deposunun media/ klasöründe (2026-11-26, VIDEO-OTOMASYON'dan taşındı).
REPO = os.environ.get("DUB_REPO_URL") or "https://github.com/FatihKoc81/APEX"
SUBDIR = "media"

KERNEL = r'''
import base64, json, os, shutil, subprocess, sys
P = json.loads(base64.b64decode("__PARAMS__").decode("utf-8"))
LS_COMMIT = "a229c3948406bc2cf6eaf4873e662e70c6a04746"  # bytedance/LatentSync, 2026-11-26
W = "/tmp/dub"
OUT = "/kaggle/working/output"
os.makedirs(W, exist_ok=True); os.makedirs(OUT, exist_ok=True)

def sh(cmd, check=True, **kw):
    print("$", " ".join(cmd)[:200], flush=True)
    return subprocess.run(cmd, check=check, **kw)

try:
    sh(["bash", "-c", "apt-get -qq update && apt-get -qq install -y ffmpeg fonts-dejavu-core libgl1 > /dev/null"], check=False)
    sh(["git", "clone", "-q", "--depth", "1", "-b", P["ref"], P["repo"], W + "/repo"])
    base = ["demucs==4.0.1", "faster-whisper==1.1.1", "edge-tts==7.3.1", "sentencepiece", "requests",
            "transformers>=4.56", "accelerate", "yt-dlp[default]", "deno",
            "nvidia-cublas-cu12", "nvidia-cudnn-cu12==9.*"]  # faster-whisper (CTranslate2) CUDA 12 ister
    src = P["source_url"]
    if P.get("source_dataset"):  # GitHub'da indirilip özel Kaggle veri seti olarak bağlandı
        import glob
        found = sorted(glob.glob("/kaggle/input/**/source.mp4", recursive=True))
        print("Hazır kaynak:", found[:1] or "bulunamadı, bağlantıdan indirilecek", flush=True)
        if found:
            src = found[0]
    cmd = [sys.executable, "dub_clone.py", src, "--izinli", "--whisper-model", "medium",
           "--voice-engine", P["voice_engine"]]
    if P["voice_engine"] == "chatterbox":  # MIT; kendi torch/transformers sürümleri ayrı ortamda
        sh([sys.executable, "-m", "pip", "install", "-q", "virtualenv"] + base)
        cb = W + "/cb-venv"
        sh([sys.executable, "-m", "virtualenv", "-q", cb])
        # perth (Chatterbox filigranı) pkg_resources ister; setuptools 81 onu kaldırdı, yoksa
        # PerthImplicitWatermarker None olur (Kaggle 2026-11-27).
        sh([cb + "/bin/pip", "install", "-q", "chatterbox-tts==0.1.7", "requests", "setuptools<81"])
        cmd += ["--chatterbox-python", cb + "/bin/python"]
    else:
        sh([sys.executable, "-m", "pip", "install", "-q", "coqui-tts"] + base)
    if P["source_lang"]:
        cmd += ["--source-lang", P["source_lang"]]
    # Sahibinin ses örneği / yüz fotoğrafı (veri setinde ya da bağlantıdan).
    import glob, urllib.request
    if P.get("face_only"):
        cmd += ["--face-only"]
    for key, fname, flag in (("voice_url", "voice.bin", "--voice-ref"), ("face_url", "face.img", "--face")):
        if not P.get(key) or (P.get("face_only") and key == "voice_url"):
            continue
        found = sorted(glob.glob("/kaggle/input/**/" + fname, recursive=True))
        if found or P[key] == "dataset":
            if not found:
                continue
        path = found[0] if found else W + "/" + fname
        if not found:
            try:
                urllib.request.urlretrieve(P[key], path)
            except Exception as e:
                print("UYARI: %s indirilemedi: %s" % (fname, e), flush=True)
                continue
        cmd += [flag, path]
    if P.get("face_url"):
        sh([sys.executable, "-m", "pip", "install", "-q", "insightface==0.7.3", "onnxruntime-gpu", "opencv-python-headless"], check=False)
    if P["lipsync"]:
        # LatentSync Python 3.10 ister (mediapipe==0.10.11'in 3.12 paketi yok; Kaggle 3.12):
        # uv kendi 3.10'unu indirir. Kurulamazsa dublaj dudak senkronu olmadan biter.
        ls, venv = W + "/LatentSync", W + "/ls-venv"
        try:
            sh([sys.executable, "-m", "pip", "install", "-q", "uv"])
            sh(["git", "clone", "-q", "https://github.com/bytedance/LatentSync", ls])
            sh(["git", "checkout", "-q", LS_COMMIT], cwd=ls)
            sh(["uv", "venv", "-q", "--python", "3.10", venv])
            r = sh(["uv", "pip", "install", "--python", venv + "/bin/python", "--index-strategy",
                    "unsafe-best-match", "-r", "requirements.txt", "huggingface_hub[cli]"],
                   cwd=ls, check=False, capture_output=True, text=True)
            if r.returncode != 0:
                raise RuntimeError("LatentSync kurulumu: " + "\n".join((r.stderr or r.stdout).strip().splitlines()[-15:]))
            sh([venv + "/bin/huggingface-cli", "download", "ByteDance/LatentSync-1.5", "latentsync_unet.pt",
                "whisper/tiny.pt", "--local-dir", "checkpoints"], cwd=ls)
            cmd += ["--lipsync", "--latentsync-dir", ls, "--latentsync-python", venv + "/bin/python"]
        except Exception as e:
            print("UYARI: dudak senkronu kurulamadı, dublaj onsuz sürüyor:\n" + str(e)[:3000], flush=True)
            open(OUT + "/uyari.txt", "w").write(str(e)[:3000])
    env = dict(os.environ, COQUI_TOS_AGREED="1", DUB_OUTPUT_DIR=W + "/output")
    try:  # pip'le gelen CUDA 12 kitaplıkları (Kaggle'ın kendi CUDA'sı daha yeni)
        import glob, site
        libs = [d for sp in site.getsitepackages() for d in glob.glob(sp + "/nvidia/*/lib")]
        env["LD_LIBRARY_PATH"] = ":".join(libs + [env.get("LD_LIBRARY_PATH", "")]).strip(":")
    except Exception as e:
        print("UYARI: CUDA kitaplık yolu bulunamadı:", e, flush=True)
    env.pop("DUB_LLM_API_KEY", None)
    sh(cmd, cwd=W + "/repo/" + P["subdir"], env=env)
    for name in ("video_dublaj.mp4", "dublaj_tr.srt", "dublaj.json"):
        shutil.copy(W + "/output/" + name, OUT + "/" + name)
    if os.path.exists(W + "/output/uyari.txt"):
        shutil.copy(W + "/output/uyari.txt", OUT + "/uyari.txt")
    print("DUBLAJ_TAMAM", flush=True)
except Exception as e:
    open(OUT + "/error.txt", "w").write(str(e)[:2000])
    raise
'''


def validate(job_id, source_url, source_lang, consent):
    if not JOB_RE.match(job_id or ""):
        raise ValueError("job_id 12 haneli küçük harf onaltılık olmalı.")
    u = urlparse(source_url or "")
    if u.scheme != "https" or not u.netloc or len(source_url) > 2000:
        raise ValueError("Kaynak video https:// ile başlayan bir bağlantı olmalı.")
    if not LANG_RE.match(source_lang or ""):
        raise ValueError("Kaynak dil kodu 2-3 küçük harf olmalı (ör. en) ya da boş.")
    if consent != "true":
        raise ValueError("Videonun hakları ve ses sahiplerinin izni onaylanmalı.")


def build(out, username, job_id, source_url, source_lang, lipsync, consent, ref="main", voice_engine="chatterbox",
          source_dataset="", voice_url="", face_url="", face_only=False, self_dataset=""):
    validate(job_id, source_url, source_lang, consent)
    for extra in (voice_url, face_url):
        if extra and extra != "dataset" and (urlparse(extra).scheme != "https" or len(extra) > 2000):
            raise ValueError("Ses örneği / yüz fotoğrafı https:// bağlantısı olmalı.")
    voice_engine = (voice_engine or "chatterbox").strip().lower()
    if voice_engine not in ENGINES:
        raise ValueError("DUB_VOICE_ENGINE chatterbox veya xtts olmalı.")
    if not re.match(r"^[A-Za-z0-9_-]{1,64}$", username or ""):
        raise ValueError("KAGGLE_USERNAME eksik veya geçersiz.")
    if self_dataset and not re.match(r"^[A-Za-z0-9_-]{1,64}/apex-ses-klonu$", self_dataset):
        raise ValueError("Ses klonu veri seti geçersiz.")
    if self_dataset and not voice_url:
        voice_url = "dataset"
    slug = "dublaj-" + job_id
    params = {"repo": REPO, "subdir": SUBDIR, "ref": ref, "source_url": source_url, "source_lang": source_lang,
              "lipsync": lipsync == "true", "voice_engine": voice_engine, "source_dataset": source_dataset or "",
              "voice_url": voice_url or "", "face_url": face_url or "", "face_only": bool(face_only)}
    encoded = base64.b64encode(json.dumps(params).encode("utf-8")).decode("ascii")
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    (out / "run.py").write_text(KERNEL.replace("__PARAMS__", encoded), encoding="utf-8")
    meta = {"id": "%s/%s" % (username, slug), "title": slug, "code_file": "run.py",
            "language": "python", "kernel_type": "script", "is_private": True,
            "enable_gpu": True, "enable_internet": True,
            "dataset_sources": [d for d in (source_dataset, self_dataset) if d],
            "competition_sources": [], "kernel_sources": []}
    (out / "kernel-metadata.json").write_text(json.dumps(meta, indent=1), encoding="utf-8")
    return meta["id"]


UPLOAD_PATH_RE = re.compile(r"^/dub/source/[a-f0-9]{32}\.mp4$")


def is_upload_url(url):
    """Telefondan APEX sunucusuna yüklenen video mu? Render diski geçici olduğu için hemen kopyalanır."""
    u = urlparse(url)
    return u.scheme in ("https", "http") and bool(UPLOAD_PATH_RE.match(u.path or ""))


def download_file(url, dst, limit=2048 * 1024 * 1024):
    import requests
    size = 0
    with requests.get(url, stream=True, timeout=(30, 300)) as r:
        if r.status_code == 404:
            raise RuntimeError("Yüklenen video sunucuda bulunamadı (süresi dolmuş ya da sunucu yeniden başlamış); tekrar yükleyin.")
        r.raise_for_status()
        with Path(dst).open("wb") as f:
            for chunk in r.iter_content(1 << 20):
                size += len(chunk)
                if size > limit:
                    raise RuntimeError("Kaynak video 2 GB sınırını aşıyor.")
                f.write(chunk)
    if size < 1024:
        raise RuntimeError("Yüklenen video boş.")
    return Path(dst)


def stage(out, username, job_id, source_url, fetch=None, voice_url="", face_url="", fetch_extra=None, voice_file=""):
    """YouTube gibi sayfa bağlantılarını ve telefondan yüklenen videoları GitHub makinesinde indirir ve özel bir Kaggle veri seti klasörü
    hazırlar. Doğrudan dosya bağlantısında "" döndürür; sayfa indirilemezse SystemExit."""
    sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
    import dub_pipeline as dp
    upload = is_upload_url(source_url or "")
    page = upload or dp.is_page_url(source_url or "")
    extras = [(u, n) for u, n in ((voice_url, "voice.bin"), (face_url, "face.img")) if u]
    if voice_file and Path(voice_file).exists() and not voice_url:  # ElevenLabs'teki ses kaydı
        extras.append(("file://" + str(voice_file), "voice.bin"))
    if not page and not extras:
        return ""
    if not JOB_RE.match(job_id or "") or not re.match(r"^[A-Za-z0-9_-]{1,64}$", username or ""):
        raise ValueError("job_id veya KAGGLE_USERNAME geçersiz.")
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    if page:
        try:
            (fetch or (download_file if upload else dp.fetch_with_ytdlp))(source_url, out / "source.mp4")
        except Exception as e:
            # Kaggle da aynı engeli alıyor (iş 45917208349); GPU kotasını harcamadan dur.
            raise SystemExit("HATA: kaynak video indirilemedi: " + str(e)[:800])
    for url, name in extras:  # sahibinin ses örneği / yüz fotoğrafı (Render diski geçici)
        if url.startswith("file://"):
            import shutil
            shutil.copy(url[7:], out / name)
            continue
        try:
            (fetch_extra or (lambda u, d: download_file(u, d, limit=200 * 1024 * 1024)))(url, out / name)
        except Exception as e:
            raise SystemExit("HATA: %s indirilemedi: %s" % ("ses örneği" if name == "voice.bin" else "yüz fotoğrafı", str(e)[:400]))
    dataset = "%s/dublaj-kaynak-%s" % (username, job_id)
    meta = {"title": "dublaj-kaynak-" + job_id, "id": dataset, "licenses": [{"name": "unknown"}]}
    (out / "dataset-metadata.json").write_text(json.dumps(meta), encoding="utf-8")
    return dataset


def wait_dataset(dataset, interval=15, limit_minutes=20, sleep=time.sleep, status_fn=None):
    def default_status():
        r = subprocess.run(["kaggle", "datasets", "status", dataset], capture_output=True, text=True)
        return r.stdout + r.stderr
    status_fn = status_fn or default_status
    for _ in range(int(limit_minutes * 60 / interval)):
        t = status_fn().strip().lower()
        print("Veri seti durumu:", t[-80:], flush=True)
        if "ready" in t:
            return True
        if "error" in t or "fail" in t:
            return False
        sleep(interval)
    return False


def parse_status(text):
    t = (text or "").lower()
    for key, value in (("complete", "complete"), ("error", "error"), ("cancel", "cancelled"),
                       ("running", "running"), ("queued", "queued")):
        if key in t:
            return value
    return "unknown"


def wait(kernel_id, interval=60, limit_minutes=270, sleep=time.sleep, status_fn=None):
    def default_status():
        r = subprocess.run(["kaggle", "kernels", "status", kernel_id], capture_output=True,
                           text=True)
        return r.stdout + r.stderr
    status_fn = status_fn or default_status
    sleep(interval)  # yeni sürüm kuyruğa girsin
    for _ in range(int(limit_minutes * 60 / interval)):
        s = parse_status(status_fn())
        print("Kaggle durumu:", s, flush=True)
        if s in ("complete", "error", "cancelled"):
            return s
        sleep(interval)
    return "timeout"


def main(argv=None):
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    b = sub.add_parser("build")
    b.add_argument("--out", default="kernel")
    w = sub.add_parser("wait")
    w.add_argument("kernel_id")
    st = sub.add_parser("stage")
    st.add_argument("--out", default="srcdata")
    wd = sub.add_parser("wait-dataset")
    wd.add_argument("dataset")
    a = ap.parse_args(argv)
    e = os.environ
    gh = e.get("GITHUB_OUTPUT")
    if a.cmd == "stage":
        ds = stage(a.out, e.get("KAGGLE_USERNAME", ""), e.get("JOB_ID", ""), e.get("SOURCE_URL", ""),
                   voice_url=e.get("VOICE_URL", ""), face_url=e.get("FACE_URL", ""), voice_file=e.get("VOICE_FILE", ""))
        print("Veri seti:", ds or "yok")
        if gh:
            with open(gh, "a") as f:
                f.write("dataset=%s\n" % ds)
        return
    if a.cmd == "wait-dataset":
        if not wait_dataset(a.dataset):
            print("UYARI: veri seti hazır olmadı; çekirdek bağlantıyı kendisi dener.", flush=True)
        return
    if a.cmd == "build":
        kid = build(a.out, e.get("KAGGLE_USERNAME", ""), e.get("JOB_ID", ""),
                    e.get("SOURCE_URL", ""), e.get("SOURCE_LANG", ""), e.get("LIPSYNC", "false"),
                    e.get("CONSENT", ""), e.get("DUB_REF", "main"), e.get("DUB_VOICE_ENGINE", "chatterbox"),
                    e.get("SOURCE_DATASET", ""), e.get("VOICE_URL", "") or ("dataset" if e.get("VOICE_FILE") and Path(e["VOICE_FILE"]).exists() else ""),
                    e.get("FACE_URL", ""), e.get("FACE_ONLY", "") == "true", e.get("SELF_DATASET", ""))
        print(kid)
        if gh:
            with open(gh, "a") as f:
                f.write("kernel_id=%s\n" % kid)
    else:
        s = wait(a.kernel_id)
        if s != "complete":
            print("Kaggle işi bitmedi: %s" % s, flush=True)
            sys.exit(1)


if __name__ == "__main__":
    main()
