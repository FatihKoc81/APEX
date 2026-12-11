"""APEX Yüz: dublajda baş karakterin yüzünü sahibinin yüzüyle değiştirme, sahibin Modal hesabında GPU'da (sahip 2026-12-11:
"Bi saat oldu ama." — GitHub runner'ının CPU'sunda bir telefon videosu saatler sürüyordu). media/face_swap.py ile AYNI kod:
InsightFace buffalo_l + inswapper_128 + GPEN-BFR-256 netleştirme, yalnız baş karakter. Ağırlıklar imajın içinde.
Çağıran: dub_clone.face_only → face_swap.swap_remote (runner'da MODAL_TOKEN_ID/SECRET varken); hata → CPU yolu.
Kurulum: .github/workflows/face-modal.yml."""
import os
import sys
import tempfile
from pathlib import Path

import modal

app = modal.App("apex-yuz")

MODELS = "/models"
image = (
    modal.Image.debian_slim(python_version="3.11")
    .apt_install("ffmpeg", "build-essential", "libgl1", "libglib2.0-0", "wget", "unzip")
    .uv_pip_install("numpy<2", "onnxruntime-gpu==1.22.0", "nvidia-cudnn-cu12==9.*", "nvidia-cublas-cu12",
                    "nvidia-cuda-runtime-cu12", "nvidia-cufft-cu12", "nvidia-curand-cu12", "nvidia-cuda-nvrtc-cu12",
                    "opencv-python-headless", "cython")
    .run_commands("pip install insightface==0.7.3")
    .run_commands(
        f"mkdir -p {MODELS} /root/.insightface/models",
        "wget -q -O /tmp/b.zip https://github.com/deepinsight/insightface/releases/download/model-zoo/buffalo_l.zip"
        " && unzip -q /tmp/b.zip -d /root/.insightface/models/buffalo_l && rm /tmp/b.zip",
        f"wget -q -O {MODELS}/inswapper_128.onnx https://github.com/facefusion/facefusion-assets/releases/download/models-3.0.0/inswapper_128.onnx",
        f"wget -q -O {MODELS}/gpen_bfr_256.onnx https://github.com/facefusion/facefusion-assets/releases/download/models-3.0.0/gpen_bfr_256.onnx",
    )
    .add_local_file("media/face_swap.py", "/app/face_swap.py")
)


@app.function(image=image, gpu=os.environ.get("APEX_FACE_GPU", "L4"), timeout=3600, max_containers=1)
def swap(video: bytes, face: bytes, turns: list | None = None) -> bytes:
    import onnxruntime
    try:
        onnxruntime.preload_dlls()  # CUDA/cuDNN pip paketlerinden
    except Exception as e:  # noqa: BLE001
        print("preload_dlls:", e, flush=True)
    print("sağlayıcılar:", onnxruntime.get_available_providers(), flush=True)
    sys.path.insert(0, "/app")
    import face_swap
    work = Path(tempfile.mkdtemp(prefix="yuz_"))
    for name in ("inswapper_128.onnx", "gpen_bfr_256.onnx"):
        os.symlink(f"{MODELS}/{name}", work / name)
    src, img = work / "in.mp4", work / "face.img"
    src.write_bytes(video)
    img.write_bytes(face)
    out = face_swap.swap_video(src, img, work / "out.mp4", work, turns=turns)
    return Path(out).read_bytes()


@app.function(image=image, gpu=os.environ.get("APEX_FACE_GPU", "L4"), timeout=600, max_containers=1)
def check() -> dict:
    """Kurulum denetimi: GPU sağlayıcısı ve modeller yükleniyor mu (sahte yüzle değil, gerçek oturumlarla)."""
    import onnxruntime
    try:
        onnxruntime.preload_dlls()
    except Exception:  # noqa: BLE001
        pass
    import insightface
    from insightface.app import FaceAnalysis
    prov = ["CUDAExecutionProvider", "CPUExecutionProvider"]
    fa = FaceAnalysis(name="buffalo_l", providers=prov, allowed_modules=["detection", "recognition"])
    fa.prepare(ctx_id=0, det_size=(640, 640))
    sw = insightface.model_zoo.get_model(f"{MODELS}/inswapper_128.onnx", providers=prov)
    en = onnxruntime.InferenceSession(f"{MODELS}/gpen_bfr_256.onnx", providers=prov)
    return {"providers": onnxruntime.get_available_providers(), "swapper": sw.session.get_providers(),
            "enhancer": en.get_providers()}


@app.local_entrypoint()
def test(video: str, face: str, out: str = "yuz_test.mp4"):
    Path(out).write_bytes(swap.remote(Path(video).read_bytes(), Path(face).read_bytes(), None))
    print("yazıldı:", out)
