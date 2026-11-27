"""Dublaj hattı testleri. Ağ, Whisper veya gerçek TTS kullanmaz; FFmpeg gerekir."""
import json
import os
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import dub_pipeline as dp  # noqa: E402

HAS_FFMPEG = shutil.which("ffmpeg") and shutil.which("ffprobe")


class PureTests(unittest.TestCase):
    def test_speed_for(self):
        self.assertEqual(dp.speed_for(2.0, 3.0), 1.0)
        self.assertAlmostEqual(dp.speed_for(3.0, 2.5), 1.2)
        self.assertEqual(dp.speed_for(10.0, 2.0, max_speed=1.45), 1.45)
        self.assertEqual(dp.speed_for(1.0, 0.0), 1.0)

    def test_build_timeline_pushes_overflow(self):
        self.assertEqual(dp.build_timeline([0.0, 2.0, 5.0], [1.0, 4.0, 1.0]), [0.0, 2.0, 6.0])

    def test_merge_short(self):
        segs = [dp.Segment(0.0, 0.5, "Hi"), dp.Segment(0.6, 3.0, "there friend"),
                dp.Segment(5.0, 8.0, "Next")]
        out = dp.merge_short(segs)
        self.assertEqual(len(out), 2)
        self.assertEqual((out[0].start, out[0].end, out[0].text), (0.0, 3.0, "Hi there friend"))

    def test_parse_translation(self):
        raw = '```json\n{"items":[{"i":3,"tr":"Merhaba"},{"i":4,"tr":"Dünya"}]}\n```'
        self.assertEqual(dp.parse_translation(raw, [3, 4]), {3: "Merhaba", 4: "Dünya"})
        with self.assertRaises(ValueError):
            dp.parse_translation('{"items":[{"i":3,"tr":"x"}]}', [3, 4])

    def test_translate_falls_back_to_single_lines(self):
        segs = [dp.Segment(0, 1, "a"), dp.Segment(1, 2, "b")]
        calls = []

        def fake_chat(messages):
            payload = json.loads(messages[1]["content"].split("\n", 1)[1])
            calls.append(len(payload))
            if len(payload) > 1:
                return "bozuk yanıt"
            return json.dumps({"items": [{"i": payload[0]["i"], "tr": "TR-" + payload[0]["t"]}]})

        dp.translate(segs, "en", chat_fn=fake_chat)
        self.assertEqual([s.tr for s in segs], ["TR-a", "TR-b"])
        self.assertEqual(calls, [2, 1, 1])

    def test_redact(self):
        self.assertNotIn("sk-abcdef123456", dp.redact("hata sk-abcdef123456 Bearer xyz"))
        self.assertNotIn("xyz", dp.redact("Bearer xyz"))

    def test_choose_translator_is_free_by_default(self):
        self.assertEqual(dp.choose_translator({}), "local")
        # Depodaki ücretli OpenAI anahtarı çeviriyi API'ye yöneltmemeli.
        self.assertEqual(dp.choose_translator({"OPENAI_API_KEY": "sk-x"}), "local")
        self.assertEqual(dp.choose_translator({"DUB_LLM_API_KEY": "gsk-x"}), "llm")
        self.assertEqual(dp.choose_translator({"DUB_LLM_API_KEY": "x", "DUB_TRANSLATOR": "local"}),
                         "local")
        with self.assertRaises(ValueError):
            dp.choose_translator({"DUB_TRANSLATOR": "paid"})

    def test_llm_config_never_uses_openai_key(self):
        old = {k: os.environ.pop(k, None) for k in ("DUB_LLM_API_KEY", "OPENAI_API_KEY")}
        try:
            os.environ["OPENAI_API_KEY"] = "sk-test"
            with self.assertRaises(RuntimeError):
                dp.llm_config()
        finally:
            os.environ.pop("OPENAI_API_KEY", None)
            for k, v in old.items():
                if v is not None:
                    os.environ[k] = v

    def test_local_translation_rejects_unknown_language(self):
        with self.assertRaises(RuntimeError):
            dp.translate_local([dp.Segment(0, 1, "x")], "xx")
        self.assertEqual(dp.NLLB_CODES["en"], "eng_Latn")

    def test_retry_wait(self):
        self.assertEqual(dp.retry_wait(429, "7", 0), 7.0)
        self.assertEqual(dp.retry_wait(429, None, 1), 10.0)
        self.assertEqual(dp.retry_wait(503, "999", 0), 60.0)
        self.assertIsNone(dp.retry_wait(401, None, 0))
        self.assertIsNone(dp.retry_wait(200, None, 0))

    def test_translate_any_falls_back_to_local(self):
        segs = [dp.Segment(0, 1, "hi")]
        old = os.environ.get("DUB_LLM_API_KEY")
        os.environ["DUB_LLM_API_KEY"] = "gsk-test"
        try:
            def bad(*_):
                raise RuntimeError("HTTP 429")

            def local(ss, _):
                ss[0].tr = "merhaba"
                return ss
            dp.translate_any(segs, "en", llm_fn=bad, local_fn=local)
            self.assertEqual(segs[0].tr, "merhaba")
        finally:
            if old is None:
                os.environ.pop("DUB_LLM_API_KEY", None)
            else:
                os.environ["DUB_LLM_API_KEY"] = old

    def test_offline_translation_prefers_qwen_then_nllb(self):
        def ok(ss, _):
            ss[0].tr = "merhaba"

        def boom(*_):
            raise RuntimeError("CUDA out of memory")
        old = os.environ.pop("DUB_LOCAL_TRANSLATOR", None)
        try:
            segs = [dp.Segment(0, 1, "hi")]
            dp.translate_offline(segs, "en", qwen_fn=ok, nllb_fn=boom)
            self.assertEqual((segs[0].tr, dp.TRANSLATOR_USED), ("merhaba", "qwen"))
            segs = [dp.Segment(0, 1, "hi")]
            dp.translate_offline(segs, "en", qwen_fn=boom, nllb_fn=ok)
            self.assertEqual((segs[0].tr, dp.TRANSLATOR_USED), ("merhaba", "nllb"))
            self.assertIn("ticari değil", dp.TRANSLATOR_NAMES["nllb"])
            os.environ["DUB_LOCAL_TRANSLATOR"] = "nllb"
            segs = [dp.Segment(0, 1, "hi")]
            dp.translate_offline(segs, "en", qwen_fn=boom, nllb_fn=ok)
            self.assertEqual(dp.TRANSLATOR_USED, "nllb")
            os.environ["DUB_LOCAL_TRANSLATOR"] = "bark"
            with self.assertRaises(ValueError):
                dp.local_translator()
        finally:
            os.environ.pop("DUB_LOCAL_TRANSLATOR", None)
            if old is not None:
                os.environ["DUB_LOCAL_TRANSLATOR"] = old

    def test_translate_qwen_uses_dubbing_prompt_and_frees_model(self):
        seen = []

        class FakeChat:
            closed = False

            def __call__(self, messages):
                seen.append(messages)
                return '<think></think>{"items":[{"i":0,"tr":"merhaba"},{"i":1,"tr":"dünya"}]}'

            def close(self):
                FakeChat.closed = True
        segs = [dp.Segment(0, 1, "hello"), dp.Segment(1, 2.5, "world")]
        dp.translate_qwen(segs, "en", chat_factory=FakeChat)
        self.assertEqual([s.tr for s in segs], ["merhaba", "dünya"])
        self.assertTrue(FakeChat.closed)
        self.assertIn("dublaj", seen[0][0]["content"])
        self.assertIn('"sn": 1.5', seen[0][1]["content"])

    def test_stamp(self):
        self.assertEqual(dp.stamp(3725.5), "01:02:05,500")


@unittest.skipUnless(HAS_FFMPEG, "ffmpeg yok")
class FfmpegSmokeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        self.old_out = dp.OUT
        dp.OUT = self.tmp

    def tearDown(self):
        dp.OUT = self.old_out
        shutil.rmtree(self.tmp, ignore_errors=True)

    def fake_tts(self, text, dst, voice):
        # Metin uzunluğuna göre sinüs: uzun satır yuvayı aşar ve hızlandırmayı tetikler.
        secs = 0.08 * len(text)
        subprocess.run(["ffmpeg", "-y", "-f", "lavfi", "-i", "sine=f=440:d=%.2f" % secs,
                        "-c:a", "libmp3lame", str(dst)], check=True, capture_output=True)

    def test_voice_track_and_mix(self):
        video = self.tmp / "in.mp4"
        subprocess.run(["ffmpeg", "-y", "-f", "lavfi", "-i", "color=c=black:s=320x240:r=25:d=6",
                        "-f", "lavfi", "-i", "sine=f=200:d=6", "-shortest", "-c:v", "libx264",
                        "-pix_fmt", "yuv420p", "-c:a", "aac", str(video)],
                       check=True, capture_output=True)
        segs = [dp.Segment(0.5, 2.0, "x", "Kısa satır."),
                dp.Segment(2.0, 3.0, "y", "Bu satır yuvasına sığmayacak kadar uzun."),
                dp.Segment(4.5, 5.5, "z", "Son.")]
        track, places, durs = dp.voice_track(segs, 6.0, self.fake_tts, "v", self.tmp / "parts")
        self.assertAlmostEqual(dp.media_duration(track), max(6.0, places[-1] + durs[-1]),
                               delta=0.15)
        self.assertEqual(places[0], 0.5)
        self.assertGreaterEqual(places[2], places[1] + durs[1] - 0.01)
        # Uzun satır hızlandırıldı: ham 3.2 sn, kap 1.45 → ~2.2 sn.
        self.assertLess(durs[1], 0.08 * len(segs[1].tr) - 0.5)
        srt = dp.write_srt(segs, places, durs, self.tmp / "tr.srt")
        self.assertIn("Kısa satır.", srt.read_text(encoding="utf-8"))
        for burn in (False, True):
            out = dp.mix(video, track, srt, self.tmp / ("out_%s.mp4" % burn), 0.12, burn)
            self.assertTrue(dp.has_audio(out))
            self.assertAlmostEqual(dp.media_duration(out), 6.0, delta=0.3)
        streams = subprocess.check_output(
            ["ffprobe", "-v", "error", "-show_entries", "stream=codec_type",
             "-of", "csv=p=0", str(self.tmp / "out_False.mp4")], text=True).split()
        self.assertIn("subtitle", streams)


if __name__ == "__main__":
    unittest.main()


class FetchPageTests(unittest.TestCase):
    def test_is_page_url(self):
        import dub_pipeline as dp
        for u in ("https://youtu.be/SWUKRViCHn4?si=x", "https://www.youtube.com/watch?v=a",
                  "https://m.tiktok.com/@a/video/1", "https://www.instagram.com/reel/x/"):
            self.assertTrue(dp.is_page_url(u), u)
        for u in ("https://example.com/v.mp4", "https://notyoutube.com/x", "https://cdn.x.org/a.mp4"):
            self.assertFalse(dp.is_page_url(u), u)

    def test_ytdlp_command_and_errors(self):
        import subprocess, tempfile
        from pathlib import Path
        import dub_pipeline as dp
        with tempfile.TemporaryDirectory() as d:
            dst = Path(d) / "source.mp4"
            seen = {}

            def ok(cmd, **kw):
                seen["cmd"] = cmd
                dst.write_bytes(b"v")
                return subprocess.CompletedProcess(cmd, 0, "", "")
            self.assertEqual(dp.fetch_with_ytdlp("https://youtu.be/a", dst, runner=ok), dst)
            self.assertIn("yt_dlp", seen["cmd"])
            self.assertIn("--no-playlist", seen["cmd"])
            self.assertEqual(seen["cmd"][-1], "https://youtu.be/a")
            self.assertEqual(seen["cmd"][seen["cmd"].index("-o") + 1], str(Path(d) / "source") + ".%(ext)s")
            dst.unlink()

            def bad(cmd, **kw):
                return subprocess.CompletedProcess(cmd, 1, "", "ERROR: Sign in to confirm you're not a bot key=abc")
            with self.assertRaises(RuntimeError) as e:
                dp.fetch_with_ytdlp("https://youtu.be/a", dst, runner=bad)
            self.assertIn("not a bot", str(e.exception))
            self.assertNotIn("abc", str(e.exception))


class ReadWavTests(unittest.TestCase):
    def test_read_wav16k(self):
        import tempfile, wave
        import numpy as np
        import dub_pipeline as dp
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "a.wav"
            with wave.open(str(p), "wb") as w:
                w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000)
                w.writeframes(np.array([0, 16384, -32768], dtype="<i2").tobytes())
            a = dp.read_wav16k(p)
            self.assertEqual(a.dtype, np.float32)
            self.assertEqual(a.tolist(), [0.0, 0.5, -1.0])
            with wave.open(str(p), "wb") as w:
                w.setnchannels(2); w.setsampwidth(2); w.setframerate(44100); w.writeframes(b"\0" * 8)
            self.assertIsNone(dp.read_wav16k(p))
            self.assertIsNone(dp.read_wav16k(Path(d) / "yok.wav"))


@unittest.skipUnless(shutil.which("ffmpeg"), "ffmpeg yok")
class VoiceTrackWavTests(unittest.TestCase):
    def test_wav_engine_does_not_overwrite_its_input(self):
        import tempfile
        with tempfile.TemporaryDirectory() as d:
            def tts(text, dst, voice):
                subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
                                "sine=frequency=300:duration=1", "-ar", "24000", str(dst)], check=True)
            segs = [dp.Segment(0.0, 1.5, "a"), dp.Segment(2.0, 3.0, "b")]
            for s in segs:
                s.tr = s.text
            from unittest import mock
            with mock.patch.object(dp, "OUT", Path(d)):
                track, places, durs = dp.voice_track(segs, 4.0, tts, "v", Path(d) / "tts", ext="wav")
            self.assertTrue(track.exists())
            self.assertEqual(len(durs), 2)
            self.assertTrue((Path(d) / "tts" / "raw_0000.wav").exists())
