"""Chatterbox Multilingual ses klonu işçisi (MIT lisanslı model, Türkçe dahil 23 dil).

dub_clone.py bunu ayrı bir sanal ortamda başlatır (chatterbox-tts torch/transformers sürümlerini
sabitler; Demucs ve Whisper'ın ortamını bozmasın diye). Protokol: stdin'den satır başına bir JSON
istek, stdout'a "@@" ile başlayan tek satır JSON cevap (kütüphanelerin kendi çıktıları karışmasın).

  {"op": "sig", "wav": yol}                      → {"ok": true, "vec": [...]}   konuşmacı imzası
  {"op": "ref", "id": "0", "wavs": [yollar]}     → {"ok": true}                 ses örneği hazırla
  {"op": "speak", "id": "0", "text": t, "dst": y}→ {"ok": true, "seconds": s}   Türkçe seslendir

Model çıktıya Resemble'ın Perth filigranını (duyulmaz) ekler: yapay zekâ ile üretildiği anlaşılır.
"""
import json
import sys
import wave

SIG_SR = 16000
MAX_REF_SECONDS = 10.0  # Chatterbox konuşmacı örneğinin ilk 10 sn'sini kullanır
GAP_SECONDS = 0.12


def write_wav(path, samples, rate):
    import numpy as np

    pcm = (np.clip(np.asarray(samples, dtype=np.float32), -1, 1) * 32767).astype("<i2")
    with wave.open(str(path), "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(pcm.tobytes())
    return len(pcm) / float(rate)


def join_refs(wavs, rate, load, max_seconds=MAX_REF_SECONDS):
    """Konuşmacının örneklerini arka arkaya ekler (en çok max_seconds)."""
    import numpy as np

    parts, total = [], 0
    for p in wavs:
        x = load(p, rate)
        if total + len(x) > max_seconds * rate:
            x = x[: int(max_seconds * rate) - total]
        if len(x):
            parts.append(x)
            total += len(x)
        if total >= max_seconds * rate:
            break
    if not parts:
        raise ValueError("Konuşmacı için ses örneği yok")
    return np.concatenate(parts)


class Worker:
    def __init__(self, model, load, split, workdir="."):
        self.model, self.load, self.split, self.workdir = model, load, split, workdir
        self.conds = {}

    def handle(self, msg):
        op = msg.get("op")
        if op == "sig":
            x = self.load(msg["wav"], SIG_SR)
            vec = self.model.ve.embeds_from_wavs([x], sample_rate=SIG_SR)
            return {"ok": True, "vec": [float(v) for v in list(vec[0])]}
        if op == "ref":
            rate = self.model.sr
            ref = "%s/ref_%s.wav" % (self.workdir, msg["id"])
            write_wav(ref, join_refs(msg["wavs"], rate, self.load), rate)
            self.model.prepare_conditionals(ref)
            self.conds[msg["id"]] = self.model.conds
            return {"ok": True}
        if op == "speak":
            import numpy as np

            self.model.conds = self.conds[msg["id"]]
            rate, audio = self.model.sr, []
            for chunk in self.split(msg["text"]):
                wav = self.model.generate(chunk, language_id="tr")
                audio.append(np.asarray(wav.squeeze(0).cpu().numpy() if hasattr(wav, "cpu") else wav,
                                        dtype=np.float32).ravel())
                audio.append(np.zeros(int(rate * GAP_SECONDS), dtype=np.float32))
            if not audio:
                audio = [np.zeros(int(rate * 0.2), dtype=np.float32)]
            return {"ok": True, "seconds": write_wav(msg["dst"], np.concatenate(audio), rate)}
        raise ValueError("Bilinmeyen işlem: %s" % op)


def serve(worker, lines, out):
    for line in lines:
        line = line.strip()
        if not line:
            continue
        try:
            reply = worker.handle(json.loads(line))
        except Exception as e:  # tek satırda hata; işçi çalışmaya devam eder
            reply = {"ok": False, "error": "%s: %s" % (type(e).__name__, str(e)[:300])}
        out.write("@@" + json.dumps(reply) + "\n")
        out.flush()


def split_for_chatterbox(text, limit=250):
    from dub_clone import split_text  # aynı klasörde; saf fonksiyon, ağır içe aktarma yok

    return split_text(text, limit)


def main(argv=None):
    import argparse
    import os

    import librosa
    import torch
    from chatterbox.mtl_tts import ChatterboxMultilingualTTS

    ap = argparse.ArgumentParser()
    ap.add_argument("--workdir", default=".")
    a = ap.parse_args(argv)
    os.makedirs(a.workdir, exist_ok=True)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    model = ChatterboxMultilingualTTS.from_pretrained(device=device)
    out = sys.stdout
    sys.stdout = sys.stderr  # model/kütüphane çıktıları protokolü bozmasın

    def load(path, rate):
        return librosa.load(path, sr=rate, mono=True)[0]

    out.write("@@" + json.dumps({"ok": True, "ready": True, "device": device}) + "\n")
    out.flush()
    serve(Worker(model, load, split_for_chatterbox, a.workdir), sys.stdin, out)


if __name__ == "__main__":
    main()
