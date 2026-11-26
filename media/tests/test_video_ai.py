import base64, json, os, subprocess, sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
import video_ai as ai


class R:
    def __init__(self, data=None, status=200, headers=None, content=b""):
        self._d, self.status_code, self.headers, self.content = data, status, headers or {"content-type": "application/json"}, content
        self.ok = status < 400
    def json(self): return self._d
    def raise_for_status(self):
        if self.status_code >= 400: raise RuntimeError(self.status_code)


class H:
    def __init__(self, get=None, post=None): self.g, self.p, self.calls = get, post, []
    def get(self, url, **kw): self.calls.append(("GET", url, kw)); return self.g(url, kw)
    def post(self, url, **kw): self.calls.append(("POST", url, kw)); return self.p(url, kw)


class VideoAITest(unittest.TestCase):
    def test_tr_upper(self):
        self.assertEqual(ai.tr_upper("bir ışık iğne"), "BİR IŞIK İĞNE")

    def test_gemini_model_pick(self):
        models = {"models": [{"name": "models/gemini-2.5-pro-preview-tts"}, {"name": "models/gemini-2.5-flash-preview-tts"},
                             {"name": "models/gemini-3.1-flash-tts"}, {"name": "models/gemini-3.8-flash-lite-tts"},
                             {"name": "models/gemini-3.1-flash"}]}
        h = H(get=lambda u, kw: R(models))
        self.assertEqual(ai.gemini_tts_model("k", h), "gemini-3.1-flash-tts")
        os.environ["GEMINI_TTS_MODEL"] = "pinned"
        try:
            self.assertEqual(ai.gemini_tts_model("k", h), "pinned")
        finally:
            del os.environ["GEMINI_TTS_MODEL"]
        with self.assertRaises(ai.AIError):
            ai.gemini_tts_model("k", H(get=lambda u, kw: R({"models": [{"name": "models/gemini-3.1-flash"}]})))

    def test_gemini_tts_retries_then_writes_mp3(self):
        import math, struct
        pcm = b"".join(struct.pack("<h", int(8000 * math.sin(i / 10))) for i in range(24000))  # 1 sn ton
        answers = [R({}, 503), R({"candidates": [{"content": {"parts": [{"inlineData": {
            "mimeType": "audio/L16;codec=pcm;rate=24000", "data": base64.b64encode(pcm).decode()}}]}}]})]
        h = H(get=lambda u, kw: R({"models": [{"name": "models/gemini-3.1-flash-tts"}]}), post=lambda u, kw: answers.pop(0))
        orig = ai.time.sleep; ai.time.sleep = lambda s: None
        try:
            with tempfile.TemporaryDirectory() as d:
                out = Path(d) / "v.mp3"
                self.assertEqual(ai.gemini_tts("Merhaba", "kadın", out, "k", h), "gemini-3.1-flash-tts")
                self.assertTrue(out.exists() and out.stat().st_size > 1000)
        finally:
            ai.time.sleep = orig
        body = h.calls[-1][2]["json"]
        self.assertEqual(body["generationConfig"]["speechConfig"]["voiceConfig"]["prebuiltVoiceConfig"]["voiceName"], "Kore")
        self.assertIn("belgesel anlatıcısı", body["contents"][0]["parts"][0]["text"])

    def test_align_words_keeps_script_spelling(self):
        heard = [(0.0, 0.4, "ay"), (0.5, 1.0, "aslinda"), (1.1, 1.5, "bir"), (2.0, 2.6, "doğdu")]
        out = ai.align_words("Ay aslında bir çarpışmadan doğdu.", heard)
        self.assertEqual([w for _, _, w in out], ["Ay", "aslında", "bir", "çarpışmadan", "doğdu."])
        self.assertEqual(out[0][:2], (0.0, 0.4))
        self.assertEqual(out[3][:2], (1.5, 2.0))  # duyulmayan kelime aradaki boşluğa yayıldı
        self.assertEqual(out[4][:2], (2.0, 2.6))
        self.assertEqual(ai.align_words("x", []), [])

    def test_images_cloudflare_then_pollinations(self):
        jpg = b"\xff\xd8" + b"0" * 6000
        os.environ.update(CLOUDFLARE_ACCOUNT_ID="a", CLOUDFLARE_AI_TOKEN="t", POLLINATIONS_TOKEN="p")
        state = {"n": 0}
        def post(u, kw):
            state["n"] += 1
            if state["n"] == 2:
                return R({"success": False}, 500)
            return R({"success": True, "result": {"image": base64.b64encode(jpg).decode()}})
        h = H(get=lambda u, kw: R(None, 200, {"content-type": "image/jpeg"}, jpg), post=post)
        try:
            with tempfile.TemporaryDirectory() as d:
                paths, engines = ai.make_images(["a moon", "a planet", "the earth"], d, 1080, 1920, h)
                self.assertEqual(len(paths), 3)
                self.assertEqual(engines, ["cloudflare", "pollinations", "cloudflare"])
        finally:
            del os.environ["CLOUDFLARE_ACCOUNT_ID"], os.environ["CLOUDFLARE_AI_TOKEN"], os.environ["POLLINATIONS_TOKEN"]
        self.assertIn("no text", h.calls[0][2]["json"]["prompt"])
        poll = [c for c in h.calls if c[0] == "GET"][0][1]
        self.assertIn("width=1080&height=1920", poll)

    def test_images_give_up_when_most_fail(self):
        h = H(get=lambda u, kw: R(None, 500), post=lambda u, kw: R({}, 500))
        with tempfile.TemporaryDirectory() as d:
            self.assertEqual(ai.make_images(["a", "b", "c", "d"], d, 1080, 1920, h), ([], []))

    def test_whisper_falls_back_to_segments(self):
        h = H(post=lambda u, kw: R({"segments": [{"start": 0.0, "end": 2.0, "text": " Ay nasıl oluştu"}]}))
        with tempfile.NamedTemporaryFile(suffix=".mp3") as f:
            out = ai.whisper_words(f.name, "k", h)
        self.assertEqual([w for _, _, w in out], ["Ay", "nasıl", "oluştu"])
        self.assertAlmostEqual(out[1][0], 2 / 3)
        self.assertEqual(h.calls[0][2]["data"]["timestamp_granularities[]"], "word")

    def test_fit_audio_speeds_up_long_voice(self):
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "v.mp3"
            subprocess.run(["ffmpeg", "-y", "-v", "error", "-f", "lavfi", "-i", "sine=f=300:d=12", str(p)], check=True)
            dur = lambda x: float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration",
                                                            "-of", "default=nw=1:nk=1", str(x)], text=True))
            total, speed = ai.fit_audio(p, 10, dur)
            self.assertAlmostEqual(speed, 12 / 10.5, places=2)
            self.assertLess(total, 11.0)
            self.assertEqual(ai.fit_audio(p, 30, dur)[1], 1.0)  # kısa ses olduğu gibi kalır

    def test_still_filter_motions(self):
        self.assertIn("(1+0.12*t/3.00)", ai.still_filter(1080, 1920, 3.0, "zoom_in"))
        self.assertIn("(1.12-0.12*t/3.00)", ai.still_filter(1080, 1920, 3.0, "zoom_out"))
        self.assertIn("x='(iw-ow)*t/3.00'", ai.still_filter(1080, 1920, 3.0, "pan_right"))
        self.assertIn("x='(iw-ow)*(1-t/3.00)'", ai.still_filter(1080, 1920, 3.0, "pan_left"))


if __name__ == "__main__":
    unittest.main()
