"""Her videoya uygun ses tonu (sahip 2026-12-08: "hepsinden benim her videoya uygun seslerimin tonunu ayarlayacak bir sistem").

Sahibinin kütüphanesindeki kayıtlardan (uygulamadan eklenenler, kendi dosyası, ElevenLabs örnekleri ve sonuçları) videodaki
konuşmanın söyleyişine en yakın olanı seçilir: tonlama (perde oynaklığı, yarım ton), dinamik (ses yüksekliği oynaklığı, dB),
parlaklık (spektral ağırlık merkezi, gür/sakin konuşma) ve konuşma yoğunluğu (sessizlik oranı). Seçilen kayıt Chatterbox'ın
tını örneği olur (ilk 10 sn), konuşmacı imzası yine hepsinin karışımıdır. Yalnız numpy; sahibinin perdesi değişmez,
yalnız hangi kaydının taklit edileceği seçilir."""
import math

SR = 16000
FRAME = 640    # 40 ms
HOP = 320      # 20 ms


def _frames(x):
    import numpy as np
    n = 1 + max(0, (len(x) - FRAME) // HOP)
    idx = np.arange(FRAME)[None, :] + HOP * np.arange(n)[:, None]
    return x[idx] if len(x) >= FRAME else np.zeros((0, FRAME), dtype=np.float32)


def _pitch(fr):
    """Otokorelasyonla 70–400 Hz arası temel frekans; sesli değilse 0."""
    import numpy as np
    fr = fr - fr.mean()
    ac = np.correlate(fr, fr, mode="full")[FRAME - 1:]
    if ac[0] <= 0:
        return 0.0
    lo, hi = SR // 400, SR // 70
    k = lo + int(np.argmax(ac[lo:hi]))
    return SR / k if ac[k] / ac[0] > 0.45 else 0.0


def features(x, max_seconds=60.0):
    """{tone, dyn, bright, density} ya da yeterli konuşma yoksa None."""
    import numpy as np
    x = np.asarray(x, dtype=np.float32)[: int(max_seconds * SR)]
    fr = _frames(x)
    if len(fr) < 50:
        return None
    rms = np.sqrt((fr ** 2).mean(axis=1)) + 1e-9
    db = 20 * np.log10(rms)
    loud = db > (np.percentile(db, 95) - 30)
    if loud.sum() < 25:
        return None
    win = np.hanning(FRAME)
    spec = np.abs(np.fft.rfft(fr[loud] * win, axis=1))
    freqs = np.fft.rfftfreq(FRAME, 1.0 / SR)
    bright = float(np.median((spec * freqs).sum(axis=1) / (spec.sum(axis=1) + 1e-9)))
    step = max(1, int(loud.sum() // 400))   # en çok ~400 kare perde hesabı (CPU)
    f0 = np.array([_pitch(f) for f in fr[loud][::step]])
    f0 = f0[f0 > 0]
    tone = float(np.std(12 * np.log2(f0 / np.median(f0)))) if len(f0) >= 10 else 2.0
    return {"tone": tone, "dyn": float(np.std(db[loud])), "bright": bright, "density": float(loud.mean())}


def distance(a, b):
    return (abs(a["tone"] - b["tone"]) / 1.5 + abs(a["dyn"] - b["dyn"]) / 3.0
            + abs(math.log(max(a["bright"], 1) / max(b["bright"], 1))) / 0.25 + abs(a["density"] - b["density"]) / 0.25)


def pick(source, candidates):
    """En yakın adayın sırası; ölçülemezse 0 (asıl kayıt)."""
    if not source:
        return 0
    best, best_d = 0, None
    for i, c in enumerate(candidates):
        if not c:
            continue
        d = distance(source, c)
        if best_d is None or d < best_d:
            best, best_d = i, d
    return best


def speech_of(x, segments, max_seconds=60.0):
    """Videonun konuşma kısımları (Whisper parçaları), en çok max_seconds."""
    import numpy as np
    parts, total = [], 0
    for s in segments:
        a, b = int(s.start * SR), int(s.end * SR)
        if b > a:
            parts.append(x[a:b])
            total += b - a
        if total >= max_seconds * SR:
            break
    return np.concatenate(parts) if parts else np.zeros(0, dtype=np.float32)
