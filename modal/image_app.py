"""APEX sansürsüz görsel: SDXL (RealVisXL) sahibin Modal hesabında, sansür filtresi yok (SDXL'de yoktur).
Sahip kararı 2026-11-28 ("Kalite istiyorum. İstediğim resmi aynen yapsın."). Soru yokken kapanır, en çok 1 GPU.
Anahtar Heretic ile aynı Modal secret'ı (apex-heretic-key): Render'daki HERETIC_API_KEY ile çağrılır.
Kurulum: .github/workflows/image-modal.yml."""
import base64
import io
import os

import modal

MODEL = os.environ.get("APEX_IMAGE_MODEL_ID", "SG161222/RealVisXL_V4.0")

app = modal.App("apex-image")

image = (
    modal.Image.debian_slim(python_version="3.12")
    .uv_pip_install("torch==2.8.0", "diffusers==0.35.1", "transformers==4.57.1", "accelerate==1.10.1",
                    "safetensors==0.6.2", "huggingface_hub[hf_transfer]==0.35.3", "fastapi[standard]==0.118.0", "pillow==11.3.0")
    .env({"HF_HUB_ENABLE_HF_TRANSFER": "1", "APEX_IMAGE_MODEL_ID": MODEL})
    # fp16 files when the repo has them (half the size); otherwise every safetensors file.
    .run_commands(
        "python -c \"import os, glob; from huggingface_hub import snapshot_download; m=os.environ['APEX_IMAGE_MODEL_ID']; "
        "snapshot_download(m, local_dir='/model', allow_patterns=['*.json', '*.txt', '*fp16.safetensors', 'tokenizer*/*', 'scheduler/*']); "
        "glob.glob('/model/unet/*fp16.safetensors') or snapshot_download(m, local_dir='/model', allow_patterns=['*.safetensors'])\""
    )
)

# Ayrıca sunucu reşit olmayanları içeren istekleri hiç göndermez (images.ts MINOR_RE).
NEGATIVE = ("child, minor, teen, underage, kid, lowres, blurry, jpeg artifacts, deformed, bad anatomy, extra fingers, "
            "extra limbs, mutated hands, disfigured, watermark, text, signature, cartoon, 3d render, painting")


@app.cls(image=image, gpu=os.environ.get("APEX_IMAGE_GPU", "L4"), scaledown_window=300, timeout=600, max_containers=1,
         secrets=[modal.Secret.from_name("apex-heretic-key")])
class ImageGen:
    @modal.enter()
    def load(self):
        import torch
        from diffusers import DPMSolverMultistepScheduler, StableDiffusionXLPipeline
        self.torch = torch
        import glob
        fp16 = bool(glob.glob("/model/unet/*fp16.safetensors"))
        pipe = StableDiffusionXLPipeline.from_pretrained("/model", torch_dtype=torch.float16, use_safetensors=True,
                                                         **({"variant": "fp16"} if fp16 else {}))
        pipe.scheduler = DPMSolverMultistepScheduler.from_config(pipe.scheduler.config, use_karras_sigmas=True)
        self.pipe = pipe.to("cuda")

    def draw(self, prompt: str, width: int, height: int, steps: int, guidance: float, seed: int | None) -> bytes:
        gen = self.torch.Generator("cuda").manual_seed(seed) if seed is not None else None
        img = self.pipe(prompt=prompt, negative_prompt=NEGATIVE, width=width, height=height, num_inference_steps=steps,
                        guidance_scale=guidance, generator=gen).images[0]
        buf = io.BytesIO()
        img.save(buf, format="JPEG", quality=92)
        return buf.getvalue()

    @modal.asgi_app()
    def web(self):
        from fastapi import FastAPI, HTTPException, Request
        api = FastAPI()

        @api.get("/health")
        def health():
            return {"ok": True, "model": MODEL}

        @api.post("/generate")
        async def generate(request: Request):
            want = os.environ.get("HERETIC_API_KEY", "")
            got = request.headers.get("authorization", "").removeprefix("Bearer ").strip()
            if not want or got != want:
                raise HTTPException(401, "yetkisiz")
            b = await request.json()
            prompt = str(b.get("prompt") or "").strip()[:1500]
            if not prompt:
                raise HTTPException(400, "prompt yok")
            side = lambda v, d: max(512, min(1536, int(v or d) // 64 * 64))
            data = self.draw(prompt, side(b.get("width"), 1024), side(b.get("height"), 1024),
                             max(10, min(50, int(b.get("steps") or 30))), float(b.get("guidance") or 6.0),
                             int(b["seed"]) if b.get("seed") is not None else None)
            return {"image": base64.b64encode(data).decode(), "mimeType": "image/jpeg", "model": MODEL}

        return api
