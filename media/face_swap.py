"""Videodaki yüzleri sahibinin fotoğrafındaki yüzle değiştirir (sahip 2026-12-03: "bunu benim yüzümle
yeniden oluştur"). Kaggle GPU'sunda çalışır: InsightFace (buffalo_l algılama) + inswapper_128.

Lisans: InsightFace modelleri ve inswapper_128 yalnızca ticari olmayan / araştırma kullanımı içindir.
Yalnız sahibinin kendi yüzü kullanılır; çıktı "Yapay zekâ ile" etiketi taşır.
"""
import os
import urllib.request
from pathlib import Path

SWAPPER_URL = os.environ.get(
    "DUB_SWAPPER_URL",
    "https://github.com/facefusion/facefusion-assets/releases/download/models-3.0.0/inswapper_128.onnx")


def pick_face(faces):
    """En büyük yüz (fotoğrafta asıl kişi). Yüz yoksa None."""
    if not faces:
        return None
    return max(faces, key=lambda f: (f.bbox[2] - f.bbox[0]) * (f.bbox[3] - f.bbox[1]))


def fit_size(w, h, limit=720):
    """Kısa kenarı en çok [limit] olan çift boyutlar (çıktı zaten 720p; büyük kare CPU'da çok yavaş)."""
    scale = min(1.0, limit / float(max(1, min(w, h))))
    return max(2, int(w * scale) // 2 * 2), max(2, int(h * scale) // 2 * 2)


def ensure_model(dst, url=SWAPPER_URL, fetch=urllib.request.urlretrieve):
    dst = Path(dst)
    if not dst.exists() or dst.stat().st_size < 1_000_000:
        dst.parent.mkdir(parents=True, exist_ok=True)
        fetch(url, str(dst))
    return dst


def swap_video(video, face_image, dst, workdir, log=print):
    """Her karedeki her yüzü [face_image]'deki yüzle değiştirir; sessiz MP4 yazar ve yolunu döndürür.
    Fotoğrafta yüz yoksa RuntimeError."""
    import cv2
    import insightface
    from insightface.app import FaceAnalysis

    import onnxruntime
    gpu = "CUDAExecutionProvider" in onnxruntime.get_available_providers()
    providers = ["CUDAExecutionProvider", "CPUExecutionProvider"] if gpu else ["CPUExecutionProvider"]
    # Kaynak fotoğrafta tanıma (yüz kimliği) gerekir; karelerde yalnız algılama (kps) yeter, CPU'da çok daha hızlı.
    src_app = FaceAnalysis(name="buffalo_l", providers=providers, allowed_modules=["detection", "recognition"])
    src_app.prepare(ctx_id=0, det_size=(640, 640))
    det = int(os.environ.get("DUB_FACE_DET", "640" if gpu else "384"))
    app = FaceAnalysis(name="buffalo_l", providers=providers, allowed_modules=["detection"])
    app.prepare(ctx_id=0, det_size=(det, det))
    src_img = cv2.imread(str(face_image))
    if src_img is None:
        raise RuntimeError("Yüz fotoğrafı okunamadı.")
    source = pick_face(src_app.get(src_img))
    if source is None:
        raise RuntimeError("Fotoğrafta yüz bulunamadı; yüzün net göründüğü bir fotoğraf seç.")
    swapper = insightface.model_zoo.get_model(str(ensure_model(Path(workdir) / "inswapper_128.onnx")),
                                              providers=providers)
    cap = cv2.VideoCapture(str(video))
    fps = cap.get(cv2.CAP_PROP_FPS) or 25
    w0, h0 = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)), int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    w, h = fit_size(w0, h0, int(os.environ.get("DUB_FACE_MAX", "720")))
    # Yalnız baş karakter (karedeki en büyük yüz); DUB_FACE_ALL=true eski davranış: her yüz.
    every_face = os.environ.get("DUB_FACE_ALL", "").lower() == "true"
    raw = Path(workdir) / "faceswap_raw.mp4"
    out = cv2.VideoWriter(str(raw), cv2.VideoWriter_fourcc(*"mp4v"), fps, (w, h))
    n = swapped = 0
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        if (w, h) != (w0, h0):
            frame = cv2.resize(frame, (w, h), interpolation=cv2.INTER_AREA)
        faces = app.get(frame)
        if not every_face:
            faces = [pick_face(faces)] if faces else []
        for f in faces:
            frame = swapper.get(frame, f, source, paste_back=True)
            swapped += 1
        out.write(frame)
        n += 1
        if n % 250 == 0:
            log("    yüz değiştirme: %d kare" % n, flush=True)
    cap.release()
    out.release()
    if n == 0:
        raise RuntimeError("Videodan kare okunamadı.")
    if swapped == 0:
        raise RuntimeError("Videoda değiştirilecek yüz bulunamadı.")
    import subprocess
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-i", str(raw), "-c:v", "libx264", "-preset", "veryfast",
                    "-pix_fmt", "yuv420p", "-an", str(dst)], check=True)
    log("    %d karede %d yüz değiştirildi" % (n, swapped), flush=True)
    return Path(dst)
