"""APEX sansürsüz şerit: Heretic ile sansürü kaldırılmış açık bir model, sahibin Modal hesabında vLLM ile
(OpenAI uyumlu /v1). Soru yokken kapanır (scale to zero), aynı anda en çok 1 GPU. Kurulum:
.github/workflows/heretic-modal.yml (modal deploy). Ağırlıklar imaja gömülü; Volume yok (depolama ücreti çıkmasın)."""
import os
import subprocess

import modal

MODEL = os.environ.get("HERETIC_MODEL_ID", "")     # deploy sırasında iş akışı seçer; konteynerde imaj env'inden
MAX_LEN = int(os.environ.get("HERETIC_MAX_LEN", "8192"))
GPU = os.environ.get("HERETIC_GPU", "L4")
# 12-14B modeller bf16'da L4'e (24 GB) sığmaz; fp8 (L4 destekler) ile ~13 GB. İş akışı model adına göre seçer.
QUANT = os.environ.get("HERETIC_QUANT", "")
# Heretic repos of multimodal models (Gemma 3) can lack preprocessor_config.json; vLLM then fails with "Can't load image
# processor" (2026-11-28). Missing processor files are copied from an ungated copy of the base model.
BASE_REPO = os.environ.get("HERETIC_BASE_REPO", "")

app = modal.App("apex-heretic")

image = (
    modal.Image.from_registry("nvidia/cuda:12.8.0-devel-ubuntu22.04", add_python="3.12")
    .entrypoint([])
    .uv_pip_install("vllm==0.11.0", "huggingface_hub[hf_transfer]==0.35.3")
    .env({"HF_HUB_ENABLE_HF_TRANSFER": "1", "HERETIC_MODEL_ID": MODEL, "HERETIC_MAX_LEN": str(MAX_LEN), "HERETIC_QUANT": QUANT, "HERETIC_BASE_REPO": BASE_REPO, "HERETIC_GPU": GPU,
          "HERETIC_IDLE": os.environ.get("HERETIC_IDLE", "600")})
    .run_commands(
        "python -c \"import os; from huggingface_hub import snapshot_download; "
        "snapshot_download(os.environ['HERETIC_MODEL_ID'], local_dir='/model', "
        "allow_patterns=['*.json', '*.safetensors', '*.model', '*.txt', '*.jinja', 'tokenizer*'])\"",
        # transformers 5 ile kaydedilmiş modeller "TokenizersBackend" yazıyor; vLLM 0.11'in transformers 4.57'si bunu
        # tanımıyor (2026-11-27 kurulumu bu yüzden açılmadı). Aynı tokenizer.json'u hızlı tokenizer olarak okut.
        "python -c \"import json; p='/model/tokenizer_config.json'; c=json.load(open(p)); "
        "c['tokenizer_class']='PreTrainedTokenizerFast' if c.get('tokenizer_class')=='TokenizersBackend' else c.get('tokenizer_class'); "
        "x=c.get('extra_special_tokens'); "
        "(isinstance(x, list) and (c.pop('extra_special_tokens'), c.setdefault('additional_special_tokens', x))); "
        "json.dump(c, open(p, 'w'))\"",
        "python -c \"import os, shutil; from huggingface_hub import snapshot_download; b=os.environ.get('HERETIC_BASE_REPO'); "
        "d=b and snapshot_download(b, local_dir='/base', allow_patterns=['preprocessor_config.json', 'processor_config.json', "
        "'chat_template.json', 'chat_template.jinja']); "
        "[shutil.copy(os.path.join('/base', f), os.path.join('/model', f)) for f in (os.listdir('/base') if d else []) "
        "if f.endswith(('.json', '.jinja')) and not os.path.exists(os.path.join('/model', f))]\"",
    )
)


@app.function(image=image, gpu=GPU, scaledown_window=int(os.environ.get("HERETIC_IDLE", "600")), timeout=900, max_containers=1,
              secrets=[modal.Secret.from_name("apex-heretic-key")])
@modal.concurrent(max_inputs=8)
@modal.web_server(port=8000, startup_timeout=600)
def serve():
    subprocess.Popen([
        "vllm", "serve", "/model", "--served-model-name", "heretic", "--host", "0.0.0.0", "--port", "8000",
        "--api-key", os.environ["HERETIC_API_KEY"], "--max-model-len", str(MAX_LEN),
        "--gpu-memory-utilization", "0.92", "--enforce-eager",
    ] + (["--quantization", QUANT] if QUANT else []))
