"""Ses klonu hattının GPU gerektirmeyen kısımlarının testleri."""
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import dub_clone as dc  # noqa: E402
import dub_pipeline as dp  # noqa: E402
import chatterbox_worker as cw  # noqa: E402

HAS_FFMPEG = shutil.which("ffmpeg") and shutil.which("ffprobe")


class PureTests(unittest.TestCase):
    def test_split_text_respects_limit(self):
        text = "Bu birinci cümle. " * 30
        parts = dc.split_text(text, limit=60)
        self.assertTrue(all(0 < len(p) <= 60 for p in parts))
        self.assertEqual(" ".join(parts).split(), text.split())

    def test_split_text_long_sentence_without_punctuation(self):
        text = "kelime " * 80
        parts = dc.split_text(text, limit=50)
        self.assertTrue(all(len(p) <= 50 for p in parts))
        self.assertEqual(" ".join(parts).split(), text.split())
        self.assertEqual(dc.split_text("Kısa."), ["Kısa."])
        self.assertEqual(dc.split_text("   "), [])

    def test_self_voice_makes_one_speaker(self):
        class V:
            latents = {}
            def embed(self, paths):
                self.paths = paths
                return "ref"
        segs = [dp.Segment(0, 1, "a", speaker=3), dp.Segment(1, 2, "b", speaker=5)]
        runs = []
        old = dp.run
        dp.run = lambda cmd, **kw: runs.append(cmd)
        try:
            with tempfile.TemporaryDirectory() as d:
                v = V()
                self.assertEqual(dc.assign_self_voice(segs, "/x/voice.bin", v, Path(d) / "refs"), 1)
        finally:
            dp.run = old
        self.assertEqual({s.speaker for s in segs}, {0})
        self.assertEqual(v.latents[0], "ref")
        self.assertIn("/x/voice.bin", runs[0])

    def test_self_voice_picks_the_matching_recording(self):
        segs = [dp.Segment(0, 1, "a", speaker=3)]
        runs = []
        old_run, old_match = dp.run, dc.match_voice
        dp.run = lambda cmd, **kw: runs.append(cmd)
        dc.match_voice = lambda cands, w, s, d: 2
        try:
            with tempfile.TemporaryDirectory() as d:
                ex = [Path(d) / "1.bin", Path(d) / "3.bin"]
                for p in ex:
                    p.write_bytes(b"x")
                v = dc.RemoteVoices("https://x/dub/voice/k")
                dc.assign_self_voice(segs, "/x/voice.bin", v, Path(d) / "refs", extra=ex, match_wav=Path(d) / "v.wav")
                self.assertIn(str(ex[1]), runs[0])     # timbre prompt = matched recording
                self.assertEqual(v.prompt, 3)          # GPU gets the server's index from the file name
        finally:
            dp.run, dc.match_voice = old_run, old_match

    def test_voice_match_prefers_similar_delivery(self):
        import numpy as np
        import voice_match as vm
        t = np.arange(16000 * 6) / 16000

        def voice(f0, var, amp):
            f = f0 * 2 ** (var * np.sin(2 * np.pi * 0.7 * t) / 12)
            ph = 2 * np.pi * np.cumsum(f) / 16000
            return (amp * (0.6 + 0.4 * np.sin(2 * np.pi * 1.3 * t)) * (np.sin(ph) + 0.5 * np.sin(2 * ph))).astype(np.float32)
        calm, lively = vm.features(voice(120, 0.5, 0.2)), vm.features(voice(120, 4, 0.3))
        self.assertEqual(vm.pick(vm.features(voice(210, 4, 0.3)), [calm, lively]), 1)
        self.assertEqual(vm.pick(vm.features(voice(210, 0.4, 0.1)), [calm, lively]), 0)
        self.assertEqual(vm.pick(None, [calm, lively]), 0)
        self.assertIsNone(vm.features(np.zeros(1000, dtype=np.float32)))

    def test_load_turns(self):
        import dub_clone as dc
        with tempfile.TemporaryDirectory() as d:
            p = Path(d) / "dublaj.json"
            p.write_text('{"main_turns": [[1, 2.5], [4, 6]]}', encoding="utf-8")
            self.assertEqual(dc.load_turns(p), [(1.0, 2.5), (4.0, 6.0)])
            p.write_text('{"main_turns": []}', encoding="utf-8")
            self.assertIsNone(dc.load_turns(p))
        self.assertIsNone(dc.load_turns(""))
        self.assertIsNone(dc.load_turns("/yok/dublaj.json"))

    def test_swap_face_prefers_modal_then_cpu(self):
        import os
        calls = []

        class FS:
            fail = False

            @staticmethod
            def swap_remote(video, face, dst, turns=None):
                calls.append("gpu")
                if FS.fail:
                    raise RuntimeError("modal yok")
                return dst

            @staticmethod
            def swap_video(video, face, dst, work, turns=None):
                calls.append("cpu")
                return dst

        work = Path(tempfile.mkdtemp())
        old = os.environ.get("MODAL_TOKEN_ID")
        try:
            os.environ["MODAL_TOKEN_ID"] = "x"
            dc.swap_face(FS, "v.mp4", "f.jpg", work, None)
            FS.fail = True
            dc.swap_face(FS, "v.mp4", "f.jpg", work, None)
            del os.environ["MODAL_TOKEN_ID"]
            dc.swap_face(FS, "v.mp4", "f.jpg", work, None)
        finally:
            if old is not None:
                os.environ["MODAL_TOKEN_ID"] = old
        self.assertEqual(calls, ["gpu", "gpu", "cpu", "cpu"])

    def test_face_swap_helpers(self):
        import face_swap as fs

        class F:
            def __init__(self, b): self.bbox = b
        small, big = F([0, 0, 10, 10]), F([0, 0, 50, 40])
        self.assertIs(fs.pick_face([small, big]), big)
        self.assertIsNone(fs.pick_face([]))
        self.assertEqual(fs.fit_size(1080, 1920), (720, 1280))
        self.assertEqual(fs.fit_size(3840, 2160), (1280, 720))
        self.assertEqual(fs.fit_size(640, 360), (640, 360))
        # Örnek anlar yalnız baş karakterin konuştuğu aralıklardan
        ts = fs.sample_times([(10, 12), (20, 22)], 60, n=4)
        self.assertEqual(len(ts), 4)
        self.assertTrue(all(10 <= t <= 12 or 20 <= t <= 22 for t in ts))
        self.assertEqual(len(fs.sample_times(None, 30, n=6)), 6)
        # En çok karede görülen kimlik baş karakter
        import numpy as np
        hero, other = np.eye(4)[0], np.eye(4)[1]
        target = fs.main_identity([[hero, other], [hero], [hero + 0.05], [other]])
        self.assertGreater(float(np.dot(target, hero)), 0.95)
        self.assertIsNone(fs.main_identity([[], []]))

        class G:
            def __init__(self, e): self.normed_embedding = e
        a, b = G(other), G(hero * 0.9 + other * 0.1)
        self.assertIs(fs.pick_target([a, b], target), b)
        self.assertIsNone(fs.pick_target([a], target))
        self.assertAlmostEqual(fs.iou([0, 0, 10, 10], [0, 0, 10, 10]), 1.0)
        self.assertEqual(fs.iou([0, 0, 10, 10], [20, 20, 30, 30]), 0.0)
        try:
            import cv2  # noqa: F401
        except ImportError:
            return
        m = fs.blend_mask(64)
        self.assertEqual(m.shape, (64, 64))
        self.assertGreater(m[32, 32], 0.99)
        self.assertLess(m[0, 0], 0.01)
        self.assertTrue(fs.ENHANCER_URL.endswith(".onnx"))
        with tempfile.TemporaryDirectory() as d:
            got = []
            fs.ensure_model(Path(d) / "m.onnx", url="u", fetch=lambda u, dst: (got.append(u), Path(dst).write_bytes(b"0" * 2_000_000)))
            fs.ensure_model(Path(d) / "m.onnx", url="u", fetch=lambda u, dst: got.append("again"))
            self.assertEqual(got, ["u"])

    def test_cluster_speakers(self):
        a, b = [1.0, 0.0, 0.1], [0.0, 1.0, 0.1]
        labels = dc.cluster_speakers([None, a, [0.95, 0.05, 0.1], b, None, a], threshold=0.8)
        self.assertEqual(labels, [0, 0, 0, 1, 1, 0])

    def test_pick_references(self):
        segs = [dp.Segment(0, 1, "", speaker=0), dp.Segment(1, 9, "", speaker=0),
                dp.Segment(9, 12, "", speaker=1), dp.Segment(12, 30, "", speaker=0),
                dp.Segment(30, 31, "", speaker=1)]
        self.assertEqual(dc.pick_references(segs, 0, max_total=20), [1, 3])
        self.assertEqual(dc.pick_references(segs, 1), [2])
        only_short = [dp.Segment(0, 0.5, "", speaker=2)]
        self.assertEqual(dc.pick_references(only_short, 2), [0])

    def test_consent_required(self):
        with self.assertRaises(SystemExit):
            dc.require_consent(False)
        dc.require_consent(True)

    def test_main_refuses_without_consent(self):
        with self.assertRaises(SystemExit):
            dc.main(["video.mp4"])


@unittest.skipUnless(HAS_FFMPEG, "ffmpeg yok")
class MixWithBackgroundTest(unittest.TestCase):
    def test_background_and_label(self):
        tmp = Path(tempfile.mkdtemp())
        try:
            def gen(args, name):
                subprocess.run(["ffmpeg", "-y", *args, str(tmp / name)], check=True,
                               capture_output=True)
                return tmp / name
            video = gen(["-f", "lavfi", "-i", "color=c=gray:s=320x240:r=25:d=4", "-f", "lavfi",
                         "-i", "sine=f=300:d=4", "-shortest", "-c:v", "libx264",
                         "-pix_fmt", "yuv420p", "-c:a", "aac"], "v.mp4")
            track = gen(["-f", "lavfi", "-i", "sine=f=500:d=4", "-ar", "24000", "-ac", "1"], "t.wav")
            bg = gen(["-f", "lavfi", "-i", "sine=f=100:d=4", "-ac", "2"], "bg.wav")
            srt = tmp / "s.srt"
            srt.write_text("1\n00:00:00,000 --> 00:00:01,000\nMerhaba\n", encoding="utf-8")
            for i, (burn, label) in enumerate([(False, None), (False, dp.AI_LABEL),
                                               (True, dp.AI_LABEL)]):
                out = dp.mix(video, track, srt, tmp / ("o%d.mp4" % i), background=bg,
                             burn=burn, label=label)
                self.assertTrue(dp.has_audio(out))
                self.assertAlmostEqual(dp.media_duration(out), 4.0, delta=0.3)
            tags = subprocess.check_output(["ffprobe", "-v", "error", "-show_entries",
                                            "format_tags=comment", "-of", "csv=p=0",
                                            str(tmp / "o1.mp4")], text=True)
            self.assertIn("Yapay zek", tags)
        finally:
            shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    unittest.main()


class FakeTensor:
    def __init__(self, data):
        self.data = data

    def squeeze(self, _):
        return self

    def cpu(self):
        return self

    def numpy(self):
        import numpy as np
        return np.asarray(self.data, dtype=np.float32)


class FakeModel:
    sr = 100

    def __init__(self):
        self.conds, self.prepared, self.spoken = None, [], []
        model = self

        class VE:
            def embeds_from_wavs(self, wavs, sample_rate):
                model.sig_rate = sample_rate
                return [[float(len(wavs[0])), 1.0]]
        self.ve = VE()

    def prepare_conditionals(self, path):
        import wave as _w
        with _w.open(path) as w:
            self.prepared.append((path, w.getnframes(), w.getframerate()))
        self.conds = "conds:%s" % path

    def generate(self, text, language_id):
        self.spoken.append((text, language_id, self.conds))
        return FakeTensor([0.5] * 50)


def fake_load(path, rate):
    import numpy as np
    return np.full(int(rate * float(Path(path).stem.split("_")[-1])), 0.1, dtype=np.float32)


class ChatterboxWorkerTests(unittest.TestCase):
    def test_join_refs_caps_ten_seconds(self):
        x = cw.join_refs(["a_4", "b_4", "c_4", "d_4"], 100, fake_load)
        self.assertEqual(len(x), 1000)
        with self.assertRaises(ValueError):
            cw.join_refs([], 100, fake_load)

    def test_handle_sig_ref_speak(self):
        import io
        import wave as _w
        with tempfile.TemporaryDirectory() as d:
            m = FakeModel()
            w = cw.Worker(m, fake_load, lambda t: dc.split_text(t, 25), d)
            self.assertEqual(w.handle({"op": "sig", "wav": "x_2"})["vec"], [32000.0, 1.0])
            self.assertEqual(m.sig_rate, 16000)
            w.handle({"op": "ref", "id": "0", "wavs": ["a_3", "b_3"]})
            w.handle({"op": "ref", "id": "1", "wavs": ["c_1"]})
            self.assertEqual([(n, r) for _, n, r in m.prepared], [(600, 100), (100, 100)])
            dst = str(Path(d) / "line.wav")
            r = w.handle({"op": "speak", "id": "0", "text": "Merhaba dünya. Bugün hava çok güzel.", "dst": dst})
            self.assertTrue(all(lang == "tr" and c.endswith("ref_0.wav") for _, lang, c in m.spoken))
            self.assertEqual(len(m.spoken), 2)  # split into two chunks
            with _w.open(dst) as f:
                self.assertEqual((f.getframerate(), f.getnframes()), (100, 2 * (50 + 12)))
            self.assertAlmostEqual(r["seconds"], 1.24)
            # Poem mode (owner 2026-12-13 "hızlı okuyor, duygusuz"): one generate per line, own pause after each line.
            n0 = len(m.spoken)
            r2 = w.handle({"op": "speak", "id": "0", "text": "x", "dst": dst, "lines": [["Bir dize", 1.0], ["İki dize", 2.0]],
                           "style": {"exaggeration": 0.8, "cfg_weight": 0.3, "bogus": 9}})
            self.assertEqual(len(m.spoken) - n0, 2)
            self.assertAlmostEqual(r2["seconds"], 2 * 0.5 + 3.0)
            out = io.StringIO()
            cw.serve(w, ['{"op":"nope"}', "", '{"op":"sig","wav":"x_1"}'], out)
            lines = out.getvalue().splitlines()
            self.assertTrue(lines[0].startswith('@@{"ok": false') and "Bilinmeyen" in lines[0])
            self.assertTrue(lines[1].startswith('@@{"ok": true'))


FAKE_WORKER = r"""
import json, sys
print("model loading noise")
print("@@" + json.dumps({"ok": True, "ready": True}), flush=True)
for line in sys.stdin:
    m = json.loads(line)
    print("library chatter", flush=True)
    if m["op"] == "sig":
        r = {"ok": True, "vec": [0.5, len(m["wav"])]}
    elif m["op"] == "ref":
        r = {"ok": True}
    elif m["op"] == "speak":
        open(m["dst"], "w").write(m["id"] + ":" + m["text"])
        r = {"ok": True, "seconds": 1.0}
    else:
        r = {"ok": False, "error": "bad"}
    print("@@" + json.dumps(r), flush=True)
"""


class ChatterboxVoicesTests(unittest.TestCase):
    def test_protocol_over_a_real_subprocess(self):
        with tempfile.TemporaryDirectory() as d:
            worker = Path(d) / "fake_worker.py"
            worker.write_text(FAKE_WORKER)
            v = dc.ChatterboxVoices(sys.executable, Path(d) / "w", worker=str(worker))
            self.assertEqual(list(v.signature("abc")), [0.5, 3.0])
            v.latents[0] = v.embed(["r1.wav"])
            v.latents[1] = v.embed(["r2.wav"])
            self.assertEqual(v.latents, {0: "0", 1: "1"})
            v.speak("Merhaba", Path(d) / "o.wav", 1)
            self.assertEqual((Path(d) / "o.wav").read_text(), "1:Merhaba")
            with self.assertRaises(RuntimeError):
                v.ask(op="boom")
            v.close()

    def test_worker_that_dies_is_an_error(self):
        with tempfile.TemporaryDirectory() as d:
            worker = Path(d) / "dead.py"
            worker.write_text("import sys; sys.exit(3)")
            with self.assertRaises(RuntimeError):
                dc.ChatterboxVoices(sys.executable, Path(d) / "w", worker=str(worker))

    def test_voice_engine(self):
        self.assertEqual(dc.voice_engine("", {}), "chatterbox")
        self.assertEqual(dc.voice_engine("", {"DUB_VOICE_ENGINE": "XTTS"}), "xtts")
        with self.assertRaises(ValueError):
            dc.voice_engine("bark", {})


@unittest.skipUnless(shutil.which("ffmpeg"), "ffmpeg yok")
class AssignSpeakersDirTests(unittest.TestCase):
    def test_creates_missing_refs_dir(self):
        class FakeVoices:
            latents = {}

            def signature(self, wav):
                return [1.0, 0.0]

            def embed(self, refs):
                assert all(Path(r).exists() for r in refs)
                return "lat"
        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / "v.wav"
            subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-f", "lavfi", "-i",
                            "sine=frequency=220:duration=6", str(src)], check=True)
            segs = [dp.Segment(0.0, 5.0, "hello there")]
            refs = Path(d) / "work" / "refs"  # does not exist yet
            n = dc.assign_speakers(segs, src, FakeVoices(), refs)
            self.assertEqual(n, 1)
            self.assertTrue(any(refs.glob("sig_*.wav")))


class BlendSpeakerTests(unittest.TestCase):
    def test_extra_refs_average_speaker_embedding(self):
        import numpy as np

        class T3:
            speaker_emb = np.array([[3.0, 4.0]], dtype=np.float32)   # norm 5

        class Conds:
            t3 = T3()

        class M(FakeModel):
            def prepare_conditionals(self, path):
                super().prepare_conditionals(path)
                self.conds = Conds()

        m = M()

        class VE:
            def embeds_from_wavs(self, wavs, sample_rate):
                return np.array([[0.0, 5.0]] * len(wavs), dtype=np.float32)
        m.ve = VE()
        with tempfile.TemporaryDirectory() as d:
            w = cw.Worker(m, fake_load, lambda t: [t], d)
            r = w.handle({"op": "ref", "id": "0", "wavs": ["a_3"], "extra": ["e_2", "f_0.5", "g_3"]})
            self.assertEqual(r["extra"], 2)   # the 0.5 s piece is too short
            emb = Conds.t3.speaker_emb
            self.assertEqual(emb.shape, (1, 2))
            self.assertAlmostEqual(float(np.linalg.norm(emb)), 5.0, places=4)
            self.assertGreater(emb[0, 1], 4.0)   # moved towards the extra pieces
            self.assertEqual(w.handle({"op": "ref", "id": "1", "wavs": ["a_3"]})["extra"], 0)


class RemoteVoicesTests(unittest.TestCase):
    def test_lines_come_from_the_link_with_retries(self):
        class R:
            def __init__(self, code, content=b""):
                self.status_code, self.content = code, content
        answers = [R(502), R(200, b"RIFF" + b"\0" * 100)]
        calls = []

        def post(url, body):
            calls.append((url, body))
            return answers.pop(0)
        v = dc.RemoteVoices("https://apex.example/dub/voice/abc/", post=post)
        self.assertEqual(v.embed(["x.wav"], extra=["y.mp3"]), "self")
        with tempfile.TemporaryDirectory() as d:
            dst = Path(d) / "l.wav"
            v.speak("Merhaba.", dst, 0)
            self.assertEqual(dst.read_bytes()[:4], b"RIFF")
        self.assertEqual(calls[0], ("https://apex.example/dub/voice/abc/speak", {"text": "Merhaba."}))
        v2 = dc.RemoteVoices("https://x/dub/voice/k", post=lambda u, b: (_ for _ in ()).throw(OSError("ağ")), attempts=2)
        with self.assertRaises(RuntimeError):
            v2.speak("a", "/tmp/none.wav", 0)


class MainSpeakerLinesTest(unittest.TestCase):
    def segs(self):
        return [dp.Segment(0.0, 2.0, "a"), dp.Segment(2.5, 3.0, "b"), dp.Segment(3.5, 8.0, "c"),
                dp.Segment(9.0, 10.0, "d")]

    def test_eleven_diarization_picks_most_talkative(self):
        from unittest import mock
        sys.path.insert(0, str(Path(dc.__file__).resolve().parent / "scripts"))
        import eleven_self as es
        turns = [("s0", 0.0, 2.0), ("s1", 2.4, 3.1), ("s1", 3.5, 8.0), ("s0", 9.0, 10.0)]
        with tempfile.TemporaryDirectory() as d, mock.patch.object(es, "diarize_eleven", return_value=turns):
            self.assertEqual(dc.main_speaker_lines(self.segs(), "v.wav", object(), Path(d), key="k"), {1, 2})

    def test_local_signatures_when_no_key(self):
        class V:
            def signature(self, wav):
                return [1.0, 0.0] if "0000" in str(wav) or "0003" in str(wav) else [0.0, 1.0]
        from unittest import mock
        with tempfile.TemporaryDirectory() as d, mock.patch.object(dc, "cut", side_effect=lambda v, dst, a, b: dst):
            got = dc.main_speaker_lines(self.segs(), "v.wav", V(), Path(d), key="")
        self.assertEqual(got, {2})   # 0.5 sn'lik satır imzasız, öncekine katılır; 2. kişi 4.5 sn ile en çok konuşan

    def test_failure_falls_back_to_all_lines(self):
        class V:
            def signature(self, wav):
                raise RuntimeError("model yok")
        from unittest import mock
        with tempfile.TemporaryDirectory() as d, mock.patch.object(dc, "cut", side_effect=lambda v, dst, a, b: dst):
            self.assertIsNone(dc.main_speaker_lines(self.segs(), "v.wav", V(), Path(d), key=""))

    def test_spectral_signature_tells_voices_apart(self):
        import numpy as np
        t = np.arange(16000) / 16000
        low = np.sin(2 * np.pi * 120 * t) + 0.5 * np.sin(2 * np.pi * 240 * t)
        high = np.sin(2 * np.pi * 900 * t) + 0.5 * np.sin(2 * np.pi * 2000 * t)
        self.assertIsNone(dc.spectral_signature(low[:4000]))
        labels = dc.cluster_speakers([dc.spectral_signature(low), dc.spectral_signature(high),
                                      dc.spectral_signature(low * 0.5)], threshold=0.9)
        self.assertEqual(labels[0], labels[2])
        self.assertNotEqual(labels[0], labels[1])
