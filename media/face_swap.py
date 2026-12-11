"""Videodaki baş karakterin yüzünü sahibinin fotoğrafındaki yüzle değiştirir (sahip 2026-12-03: "bunu benim yüzümle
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
# inswapper yüzü 128×128 üretir; 720p'de bulanık görünür (sahip 2026-12-11: "Yüzü hiç güzel yapmamış").
# GPEN-BFR-256 değişen yüzü netleştirir (CPU'da ~0.16 sn/kare; GFPGAN 1.4 benzer sonuç için ~1.4 sn).
# DUB_ENHANCER_URL başka model (ör. gfpgan_1.4.onnx), DUB_FACE_ENHANCE=0 kapatır, oranı 0..1 (varsayılan 0.8).
ENHANCER_URL = os.environ.get(
    "DUB_ENHANCER_URL",
    "https://github.com/facefusion/facefusion-assets/releases/download/models-3.0.0/gpen_bfr_256.onnx")
FFHQ_512 = [[0.37691676, 0.46864664], [0.62285697, 0.46912813], [0.50123859, 0.61331904],
            [0.39308822, 0.72541100], [0.61150205, 0.72490465]]


def pick_face(faces):
    """En büyük yüz (fotoğrafta asıl kişi). Yüz yoksa None."""
    if not faces:
        return None
    return max(faces, key=lambda f: (f.bbox[2] - f.bbox[0]) * (f.bbox[3] - f.bbox[1]))


def _unit(v):
    import numpy as np
    v = np.asarray(v, dtype=np.float32)
    n = float(np.linalg.norm(v))
    return v / n if n > 0 else v


def sample_times(turns, total, n=48):
    """Baş karakterin konuştuğu anlardan (yoksa bütün videodan) eşit aralıklı [n] zaman (sn)."""
    spans = [(float(a), float(b)) for a, b in (turns or []) if float(b) > float(a)] or [(0.0, float(total))]
    length = sum(b - a for a, b in spans)
    if length <= 0:
        return []
    out = []
    for i in range(n):
        t = (i + 0.5) * length / n
        for a, b in spans:
            if t <= b - a:
                out.append(a + t)
                break
            t -= b - a
    return out


def main_identity(frames, thr=0.45):
    """[frames]: her örnek karedeki yüz kimlikleri (embedding listesi). En çok karede görülen kişinin
    ortalama kimliği; yüz yoksa None. Baş karakter konuşurken ekranda en çok görünen yüz odur."""
    import numpy as np
    clusters = []  # [toplam vektör, kare sayısı]
    for embs in frames:
        seen = set()
        for e in embs:
            e = _unit(e)
            best, bi = thr, -1
            for i, (sv, _) in enumerate(clusters):
                c = float(np.dot(_unit(sv), e))
                if c >= best:
                    best, bi = c, i
            if bi < 0:
                clusters.append([e.copy(), 0])
                bi = len(clusters) - 1
            else:
                clusters[bi][0] = clusters[bi][0] + e
            if bi not in seen:
                seen.add(bi)
                clusters[bi][1] += 1
    if not clusters:
        return None
    return _unit(max(clusters, key=lambda c: c[1])[0])


def pick_target(faces, target, thr=0.3):
    """Karede baş karakterin yüzü (kimliği hedefe en yakın, benzerlik ≥ thr); yoksa None."""
    import numpy as np
    best, out = thr, None
    for f in faces or []:
        e = getattr(f, "normed_embedding", None)
        if e is None:
            continue
        c = float(np.dot(_unit(e), target))
        if c >= best:
            best, out = c, f
    return out


def iou(a, b):
    x1, y1, x2, y2 = max(a[0], b[0]), max(a[1], b[1]), min(a[2], b[2]), min(a[3], b[3])
    inter = max(0.0, x2 - x1) * max(0.0, y2 - y1)
    union = (a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter
    return inter / union if union > 0 else 0.0


def fit_size(w, h, limit=720):
    """Kısa kenarı en çok [limit] olan çift boyutlar (çıktı zaten 720p; büyük kare CPU'da çok yavaş)."""
    scale = min(1.0, limit / float(max(1, min(w, h))))
    return max(2, int(w * scale) // 2 * 2), max(2, int(h * scale) // 2 * 2)


def blend_mask(size=512, feather=0.12):
    """Kenarlara doğru yumuşakça sönen kare maske (0..1): netleştirilen yüz dikişsiz yapışır."""
    import cv2
    import numpy as np
    m = np.zeros((size, size), np.float32)
    pad = int(size * feather)
    m[pad:size - pad, pad:size - pad] = 1.0
    k = pad * 2 + 1
    return cv2.GaussianBlur(m, (k, k), 0)


class Enhancer:
    """Yüz netleştirici (GPEN/GFPGAN onnx): yüzü 5 noktadan FFHQ şablonuna hizalar, netleştirir, geri yapıştırır."""

    def __init__(self, path, providers, strength=0.8):
        import numpy as np
        import onnxruntime
        self.sess = onnxruntime.InferenceSession(str(path), providers=providers)
        inp = self.sess.get_inputs()[0]
        self.name = inp.name
        self.size = int(inp.shape[-1]) if isinstance(inp.shape[-1], int) else 512
        self.tpl = np.array(FFHQ_512, np.float32) * self.size
        self.mask = blend_mask(self.size)
        self.strength = max(0.0, min(1.0, strength))

    def apply(self, frame, kps):
        import cv2
        import numpy as np
        M, _ = cv2.estimateAffinePartial2D(np.asarray(kps, np.float32), self.tpl, method=cv2.LMEDS)
        if M is None:
            return frame
        crop = cv2.warpAffine(frame, M, (self.size, self.size), borderMode=cv2.BORDER_REPLICATE)
        x = crop[:, :, ::-1].astype(np.float32) / 127.5 - 1.0
        y = self.sess.run(None, {self.name: x.transpose(2, 0, 1)[None]})[0][0]
        y = ((np.clip(y, -1, 1) + 1) * 127.5).transpose(1, 2, 0)[:, :, ::-1]
        y = crop.astype(np.float32) * (1 - self.strength) + y * self.strength
        h, w = frame.shape[:2]
        inv = cv2.invertAffineTransform(M)
        back = cv2.warpAffine(y, inv, (w, h), borderMode=cv2.BORDER_REPLICATE)
        m = cv2.warpAffine(self.mask, inv, (w, h))[:, :, None]
        return np.clip(frame.astype(np.float32) * (1 - m) + back * m, 0, 255).astype(np.uint8)


def ensure_model(dst, url=SWAPPER_URL, fetch=urllib.request.urlretrieve):
    dst = Path(dst)
    if not dst.exists() or dst.stat().st_size < 1_000_000:
        dst.parent.mkdir(parents=True, exist_ok=True)
        fetch(url, str(dst))
    return dst


def swap_video(video, face_image, dst, workdir, log=print, turns=None):
    """Yalnız baş karakterin (en çok konuşanın) yüzünü [face_image]'deki yüzle değiştirir (sahip 2026-12-10:
    "Sadece baş rol. En çok konuşan. Her video için geçerli"). [turns]: baş karakterin konuştuğu (başla, bitir)
    aralıkları; o anlarda ekranda en çok görünen kişi baş karakter sayılır. Aralık yoksa bütün videoda en çok
    görünen kişi. Sessiz MP4 yazar ve yolunu döndürür. Fotoğrafta yüz yoksa RuntimeError."""
    import cv2
    import insightface
    from insightface.app import FaceAnalysis

    import onnxruntime
    gpu = "CUDAExecutionProvider" in onnxruntime.get_available_providers()
    providers = ["CUDAExecutionProvider", "CPUExecutionProvider"] if gpu else ["CPUExecutionProvider"]
    # Kaynak fotoğrafta ve gerektiğinde karelerde tanıma: kimlik baş karakteri öbür oyunculardan ayırır.
    src_app = FaceAnalysis(name="buffalo_l", providers=providers, allowed_modules=["detection", "recognition"])
    src_app.prepare(ctx_id=0, det_size=(640, 640))
    det = int(os.environ.get("DUB_FACE_DET", "640" if gpu else "384"))
    app = FaceAnalysis(name="buffalo_l", providers=providers, allowed_modules=["detection"])
    rec = src_app.models["recognition"]

    def faces_with_id(frame):
        faces = app.get(frame)
        for f in faces:
            rec.get(frame, f)
        return faces
    app.prepare(ctx_id=0, det_size=(det, det))
    src_img = cv2.imread(str(face_image))
    if src_img is None:
        raise RuntimeError("Yüz fotoğrafı okunamadı.")
    source = pick_face(src_app.get(src_img))
    if source is None:
        raise RuntimeError("Fotoğrafta yüz bulunamadı; yüzün net göründüğü bir fotoğraf seç.")
    swapper = insightface.model_zoo.get_model(str(ensure_model(Path(workdir) / "inswapper_128.onnx")),
                                              providers=providers)
    enhancer = None
    strength = float(os.environ.get("DUB_FACE_ENHANCE", "0.8") or 0)
    if strength > 0:
        try:
            enhancer = Enhancer(ensure_model(Path(workdir) / ENHANCER_URL.rsplit("/", 1)[-1], ENHANCER_URL), providers, strength)
        except Exception as exc:  # netleştirici yoksa yüz yine değişir
            log("    yüz netleştirici yüklenemedi: %s" % exc, flush=True)
    cap = cv2.VideoCapture(str(video))
    fps = cap.get(cv2.CAP_PROP_FPS) or 25
    w0, h0 = int(cap.get(cv2.CAP_PROP_FRAME_WIDTH)), int(cap.get(cv2.CAP_PROP_FRAME_HEIGHT))
    w, h = fit_size(w0, h0, int(os.environ.get("DUB_FACE_MAX", "720")))
    frames_total = int(cap.get(cv2.CAP_PROP_FRAME_COUNT) or 0)

    def small(frame):
        return cv2.resize(frame, (w, h), interpolation=cv2.INTER_AREA) if (w, h) != (w0, h0) else frame

    samples = []
    for t in sample_times(turns, frames_total / fps if frames_total else 0):
        cap.set(cv2.CAP_PROP_POS_MSEC, t * 1000.0)
        ok, frame = cap.read()
        if ok:
            samples.append([f.normed_embedding for f in faces_with_id(small(frame))])
    target = main_identity(samples)
    log("    baş karakterin yüzü: %d örnek karede %s" % (
        len(samples), "bulundu" if target is not None else "bulunamadı, en büyük yüz kullanılıyor"), flush=True)
    cap.release()
    cap = cv2.VideoCapture(str(video))
    raw = Path(workdir) / "faceswap_raw.mp4"
    out = cv2.VideoWriter(str(raw), cv2.VideoWriter_fourcc(*"mp4v"), fps, (w, h))
    n = swapped = 0
    last = None
    while True:
        ok, frame = cap.read()
        if not ok:
            break
        frame = small(frame)
        faces = app.get(frame)
        if target is None:
            f = pick_face(faces)
        else:
            # Önceki karedeki baş karakterle aynı yerdeki yüz için kimlik yeniden hesaplanmaz (CPU'da pahalı).
            f = next((x for x in faces if last is not None and iou(x.bbox, last) > 0.5), None)
            if f is None:
                for x in faces:
                    rec.get(frame, x)
                f = pick_target(faces, target)
        last = f.bbox if f is not None else None
        if f is not None:
            frame = swapper.get(frame, f, source, paste_back=True)
            if enhancer is not None:
                frame = enhancer.apply(frame, f.kps)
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


def swap_remote(video, face_image, dst, turns=None, log=print):
    """Aynı yüz değiştirme sahibin Modal hesabında GPU'da (modal/face_app.py, uygulama apex-yuz). Runner'da
    MODAL_TOKEN_ID/MODAL_TOKEN_SECRET gerekir; her hata çağırana gider (o da CPU yoluna düşer)."""
    import modal
    fn = modal.Function.from_name(os.environ.get("DUB_FACE_MODAL_APP", "apex-yuz"), "swap")
    log("    yüz değiştirme Modal GPU'da…", flush=True)
    data = fn.remote(Path(video).read_bytes(), Path(face_image).read_bytes(),
                     [[float(a), float(b)] for a, b in (turns or [])] or None)
    if not data or len(data) < 1024:
        raise RuntimeError("Modal boş video döndürdü.")
    Path(dst).write_bytes(data)
    return Path(dst)
