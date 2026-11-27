"""Deneme: Kaggle'ın ücretsiz GPU'sunda açık kaynak video modelleriyle hareketli klip üretilebiliyor mu, ne kadar sürüyor?

  python scripts/anim_bench.py build --out kernel     # KAGGLE_USERNAME, JOB_ID, ANIM_PROMPT ortamdan
  python scripts/kaggle_job.py wait <kullanıcı/çekirdek>

Çekirdek iki modeli dener (biri çalışmazsa diğeri yine denenir) ve her biri için süre, GPU ve bellek yazar:
  Wan2.1-T2V-1.3B (Diffusers)   dikey 480x832, 49 kare (~3 sn, 16 fps)
  LTX-Video (2B, Diffusers)     dikey 512x768, 73 kare (~3 sn, 24 fps)
Çıktı: /kaggle/working/output/{wan.mp4, ltx.mp4, bench.json}. Hiçbir anahtar çekirdeğe yazılmaz.
"""
import argparse
import base64
import json
import os
import re
import sys
from pathlib import Path

DEFAULT_PROMPT = ("Pixar style 3D animated short film still, a cute toddler girl in pink floral pajamas holding a small "
                  "pink coin purse walks across a cozy living room rug toward her smiling grandparents on a sofa, warm "
                  "lamp light, soft shadows, cinematic, high detail, smooth natural motion")

KERNEL = r'''
import json, os, subprocess, sys, time, traceback, base64
P = json.loads(base64.b64decode("__PARAMS__").decode("utf-8"))
OUT = "/kaggle/working/output"
os.makedirs(OUT, exist_ok=True)
R = {"prompt": P["prompt"], "results": {}}

def sh(cmd):
    print("$", cmd[:200], flush=True)
    return subprocess.run(cmd, shell=True, capture_output=True, text=True)

R["gpu"] = sh("nvidia-smi --query-gpu=name,memory.total --format=csv,noheader").stdout.strip()
print("GPU:", R["gpu"], flush=True)
sh(sys.executable + " -m pip install -q -U diffusers transformers accelerate sentencepiece ftfy imageio imageio-ffmpeg")

import torch
from diffusers.utils import export_to_video
NEG = "blurry, distorted, deformed hands, extra fingers, low quality, static, text, watermark"

def run(name, fn):
    t0 = time.time()
    try:
        torch.cuda.reset_peak_memory_stats()
        info = fn()
        R["results"][name] = {"ok": True, "seconds": round(time.time() - t0, 1),
                              "peak_gb": round(torch.cuda.max_memory_allocated() / 1e9, 2), **info}
    except Exception as e:
        R["results"][name] = {"ok": False, "seconds": round(time.time() - t0, 1), "error": (type(e).__name__ + ": " + str(e))[:400]}
        traceback.print_exc()
    print(name, json.dumps(R["results"][name]), flush=True)
    torch.cuda.empty_cache()
    json.dump(R, open(OUT + "/bench.json", "w"), indent=1)

def wan():
    from diffusers import AutoencoderKLWan, WanPipeline
    mid = "Wan-AI/Wan2.1-T2V-1.3B-Diffusers"
    t_load = time.time()
    vae = AutoencoderKLWan.from_pretrained(mid, subfolder="vae", torch_dtype=torch.float32)
    pipe = WanPipeline.from_pretrained(mid, vae=vae, torch_dtype=torch.float16)
    pipe.enable_model_cpu_offload()
    load = time.time() - t_load
    t = time.time()
    frames = pipe(prompt=P["prompt"], negative_prompt=NEG, height=832, width=480, num_frames=49,
                  num_inference_steps=P["steps"], guidance_scale=5.0).frames[0]
    gen = time.time() - t
    export_to_video(frames, OUT + "/wan.mp4", fps=16)
    del pipe
    return {"load_s": round(load, 1), "gen_s": round(gen, 1), "frames": len(frames)}

def ltx():
    from diffusers import LTXPipeline
    t_load = time.time()
    pipe = LTXPipeline.from_pretrained("Lightricks/LTX-Video", torch_dtype=torch.float16)
    pipe.enable_model_cpu_offload()
    load = time.time() - t_load
    t = time.time()
    frames = pipe(prompt=P["prompt"], negative_prompt=NEG, height=768, width=512, num_frames=73,
                  num_inference_steps=P["steps"], guidance_scale=3.0).frames[0]
    gen = time.time() - t
    export_to_video(frames, OUT + "/ltx.mp4", fps=24)
    del pipe
    return {"load_s": round(load, 1), "gen_s": round(gen, 1), "frames": len(frames)}

for name, fn in (("wan", wan), ("ltx", ltx)):
    if name in P["models"]:
        run(name, fn)
print("BENCH_DONE", json.dumps(R), flush=True)
'''


def build(out, username, job_id, prompt, models=("wan", "ltx"), steps=25):
    if not re.match(r"^[a-f0-9]{12}$", job_id or ""):
        raise ValueError("job_id 12 haneli küçük harf onaltılık olmalı.")
    if not re.match(r"^[A-Za-z0-9_-]{1,64}$", username or ""):
        raise ValueError("KAGGLE_USERNAME eksik veya geçersiz.")
    slug = "anim-" + job_id
    params = {"prompt": (prompt or DEFAULT_PROMPT)[:800], "models": list(models), "steps": int(steps)}
    encoded = base64.b64encode(json.dumps(params).encode("utf-8")).decode("ascii")
    out = Path(out)
    out.mkdir(parents=True, exist_ok=True)
    (out / "run.py").write_text(KERNEL.replace("__PARAMS__", encoded), encoding="utf-8")
    meta = {"id": "%s/%s" % (username, slug), "title": slug, "code_file": "run.py", "language": "python",
            "kernel_type": "script", "is_private": True, "enable_gpu": True, "enable_internet": True,
            "dataset_sources": [], "competition_sources": [], "kernel_sources": []}
    (out / "kernel-metadata.json").write_text(json.dumps(meta, indent=1), encoding="utf-8")
    return meta["id"]


def main(argv=None):
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="cmd", required=True)
    b = sub.add_parser("build")
    b.add_argument("--out", default="kernel")
    a = ap.parse_args(argv)
    e = os.environ
    models = [m for m in (e.get("ANIM_MODELS") or "wan,ltx").split(",") if m in ("wan", "ltx")]
    kid = build(a.out, e.get("KAGGLE_USERNAME", ""), e.get("JOB_ID", ""), e.get("ANIM_PROMPT", ""),
                models, int(e.get("ANIM_STEPS") or 25))
    print(kid)
    if e.get("GITHUB_OUTPUT"):
        with open(e["GITHUB_OUTPUT"], "a") as f:
            f.write("kernel_id=%s\n" % kid)


if __name__ == "__main__":
    main()
