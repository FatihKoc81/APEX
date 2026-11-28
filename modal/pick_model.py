"""Hugging Face'te Heretic ile işlenmiş, L4'e (24 GB) sığan bir sohbet modeli seçer: en çok indirilen, 7-9B,
tam ağırlık (GGUF/AWQ/EXL değil), erişim izni istemeyen. Kullanım: python pick_model.py [zorla_model_id]"""
import json
import re
import sys
import urllib.parse
import urllib.request

# 4-14B: 12-14B modeller L4'te fp8 ile çalışır (heretic_app.HERETIC_QUANT).
# "A4B" (MoE active parameters, ör. 26B-A4B) boyut sayılmaz; toplam boyut ölçülür.
SIZE = re.compile(r"(?<![\d.a-z])(4|7|8|9|12|14)(\.\d)?b(?![a-z])", re.I)
BIG = re.compile(r"(?<![\d.a-z])([2-9]\d|1[5-9])(\.\d)?b(?![a-z])", re.I)
SKIP = re.compile(r"gguf|awq|gptq|exl|mlx|int4|int8|fp8|4bit|8bit|bnb|lora|adapter|vl\b|vision|coder|base", re.I)
# Önce Heretic'in yazarı (p-e-w), sonra vLLM 0.11'in bildiği mimariler; Qwen3.5+ gibi yeni mimariler atlanır.
NEW_ARCH = re.compile(r"qwen3\.[5-9]|qwen[4-9]|gemma-?[4-9]|(^|[/_-])g[4-9]-|llama-?[4-9]", re.I)
# Türkçe için Gemma 3 ve Qwen3 önce (2026-11-27: Llama-3 8B Türkçe soruya İngilizce cevap verdi).
PREFER = (re.compile(r"^p-e-w/.*gemma-?3", re.I), re.compile(r"gemma-?3.*(12|14)b", re.I), re.compile(r"qwen3.*(8|14)b", re.I),
          re.compile(r"gemma-?3", re.I), re.compile(r"qwen3", re.I), re.compile(r"^p-e-w/", re.I), re.compile(r"llama-?3\.?1", re.I), re.compile(r"gemma", re.I), re.compile(r".", re.I))


def get(url):
    with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "apex-heretic"}), timeout=60) as r:
        return json.load(r)


def candidates(rows):
    out = []
    for m in rows:
        mid = m.get("id") or m.get("modelId") or ""
        if "heretic" not in mid.lower() or not SIZE.search(mid) or BIG.search(mid) or SKIP.search(mid) or NEW_ARCH.search(mid) or m.get("gated"):
            continue
        out.append(mid)
    return out


def ranked(ids):
    seen = set()
    for pref in PREFER:
        for mid in ids:
            if pref.search(mid) and mid not in seen:
                seen.add(mid)
                yield mid


def main():
    # One broad search misses many (2026-11-28: only 2 candidates); ask per family too and merge.
    rows, seen = [], set()
    for q in ("heretic", "gemma-3 heretic", "qwen3 heretic", "gemma-3-12b heretic", "qwen3-8b heretic", "qwen3-14b heretic"):
        try:
            for m in get("https://huggingface.co/api/models?search=" + urllib.parse.quote(q) + "&sort=downloads&direction=-1&limit=200"):
                if m.get("id") not in seen:
                    seen.add(m.get("id")); rows.append(m)
        except Exception as e:
            print("Arama olmadı:", q, e, file=sys.stderr)
    ids = list(ranked(candidates(rows)))
    print("Adaylar:", ", ".join(ids[:25]), file=sys.stderr)
    if len(sys.argv) > 1 and sys.argv[1].strip():
        print(sys.argv[1].strip()); return
    for mid in ids:
        info = get("https://huggingface.co/api/models/" + mid)
        files = [s.get("rfilename", "") for s in info.get("siblings") or []]
        if not info.get("gated") and any(f.endswith(".safetensors") for f in files) and "config.json" in files:
            print(mid); return
    raise SystemExit("Uygun heretic modeli bulunamadı")


if __name__ == "__main__":
    main()
