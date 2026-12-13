"""Chatterbox Multilingual ses klonu işçisi (MIT lisanslı model, Türkçe dahil 23 dil).

dub_clone.py bunu ayrı bir sanal ortamda başlatır (chatterbox-tts torch/transformers sürümlerini
sabitler; Demucs ve Whisper'ın ortamını bozmasın diye). Protokol: stdin'den satır başına bir JSON
istek, stdout'a "@@" ile başlayan tek satır JSON cevap (kütüphanelerin kendi çıktıları karışmasın).

  {"op": "sig", "wav": yol}                      → {"ok": true, "vec": [...]}   konuşmacı imzası
  {"op": "ref", "id": "0", "wavs": [yollar], "extra": [yollar]?} → {"ok": true, "extra": n}  ses örneği hazırla
      extra: sahibinin sesinden ek parçalar (ElevenLabs sonuçları); konuşmacı imzası hepsinin ortalaması olur.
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
            used = self.blend_speaker(msg.get("extra") or [])
            self.conds[msg["id"]] = self.model.conds
            return {"ok": True, "extra": used}
        if op == "speak":
            import numpy as np

            self.model.conds = self.conds[msg["id"]]
            rate, audio = self.model.sr, []
            # Şiir (sahip 2026-12-13: "hızlı okuyor, duygusuz"): her dize ayrı, kendi duraklamasıyla ve daha duygulu/yavaş
            # ayarla seslendirilir. "lines" = [[dize, sonrasındaki sessizlik sn], ...]; "style" = generate ayarları.
            style = {k: float(v) for k, v in (msg.get("style") or {}).items() if k in ("exaggeration", "cfg_weight", "temperature")}
            pieces = [(str(t), float(g)) for t, g in msg["lines"]] if msg.get("lines") else \
                [(c, GAP_SECONDS) for c in self.split(msg["text"])]
            for chunk, gap in pieces:
                if not chunk.strip():
                    audio.append(np.zeros(int(rate * gap), dtype=np.float32))
                    continue
                try:
                    wav = self.model.generate(chunk, language_id="tr", **style)
                except TypeError:
                    wav = self.model.generate(chunk, language_id="tr")
                audio.append(np.asarray(wav.squeeze(0).cpu().numpy() if hasattr(wav, "cpu") else wav,
                                        dtype=np.float32).ravel())
                audio.append(np.zeros(int(rate * gap), dtype=np.float32))
            if not audio:
                audio = [np.zeros(int(rate * 0.2), dtype=np.float32)]
            return {"ok": True, "seconds": write_wav(msg["dst"], np.concatenate(audio), rate)}
        raise ValueError("Bilinmeyen işlem: %s" % op)

    def blend_speaker(self, extra):
        """Konuşmacı imzası = asıl kayıt %50 + ek parçaların ortalaması %50 (sahip 2026-12-08: "sesimiz gelişsin").
        Ses tınısı (ilk 10 sn) asıl kayıttan kalır; ek parçalar kimliği sağlamlaştırır. Olmazsa 0 döner, asıl kayıt kalır."""
        if not extra:
            return 0
        import numpy as np

        try:
            t3 = self.model.conds.t3
            base = t3.speaker_emb
            wavs = [x for x in (self.load(p, SIG_SR) for p in extra) if len(x) > SIG_SR]
            if not wavs:
                return 0
            ext = np.asarray(self.model.ve.embeds_from_wavs(wavs, sample_rate=SIG_SR), dtype=np.float32).mean(axis=0)
            own = base.detach().float().cpu().numpy().reshape(-1) if hasattr(base, "detach") else np.asarray(base).reshape(-1)
            mix = 0.5 * own + 0.5 * ext
            mix *= (np.linalg.norm(own) or 1.0) / (np.linalg.norm(mix) or 1.0)
            if hasattr(base, "detach"):
                import torch
                t3.speaker_emb = torch.from_numpy(mix.reshape(base.shape)).to(base.device, base.dtype)
            else:
                t3.speaker_emb = mix.reshape(np.asarray(base).shape)
            return len(wavs)
        except Exception as e:  # noqa: BLE001
            sys.stderr.write("Ek ses parçaları kullanılamadı: %s\n" % str(e)[:200])
            return 0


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
