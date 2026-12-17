"""eleven_self.py: sahibinin ElevenLabs sesini seçme ve kayıt örneğini indirme."""
import io
import json
import os
import sys
import tempfile
import unittest
from unittest import mock
try:
    import numpy  # noqa: F401  (önce yüklenmeli; testler sys.modules ile oynuyor)
except ImportError:
    numpy = None
from contextlib import contextmanager
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import eleven_self as es  # noqa: E402
import kaggle_job as kj  # noqa: E402

VOICES = {"voices": [{"voice_id": "lib1", "category": "premade", "name": "Adam"},
                     {"voice_id": "me", "category": "cloned", "name": "Fatih", "samples": [{"sample_id": "s1"}]}]}


def fake_req(paths):
    @contextmanager
    def req(method, path, key, data=None, headers=None, timeout=120):
        paths.append(path)
        yield io.BytesIO(json.dumps(VOICES).encode() if path == "/voices" else b"RIFF" + b"a" * 2000)
    return req


class ElevenSelfTests(unittest.TestCase):
    def test_pick_voice(self):
        self.assertEqual(es.pick_voice(VOICES["voices"])["voice_id"], "me")
        self.assertEqual(es.pick_voice(VOICES["voices"], "lib1")["voice_id"], "lib1")
        self.assertIsNone(es.pick_voice([{"voice_id": "j", "category": "professional", "is_owner": False}]))
        self.assertIsNone(es.pick_voice([{"voice_id": "x", "category": "premade"}]))

    def test_download_sample(self):
        paths = []
        os.environ.pop("ELEVENLABS_VOICE_ID", None)
        with tempfile.TemporaryDirectory() as d:
            p = es.download_sample(Path(d) / "voice.bin", k="k", req=fake_req(paths))
            self.assertEqual(p.read_bytes()[:4], b"RIFF")
        self.assertEqual(paths, ["/voices", "/voices/me", "/voices/me/samples/s1/audio"])

    def test_missing_sample_falls_back_to_tts(self):
        import urllib.error
        paths = []

        @contextmanager
        def req(method, path, key, data=None, headers=None, timeout=120):
            paths.append(path)
            if path == "/voices":
                yield io.BytesIO(json.dumps(VOICES).encode()); return
            if path == "/voices/me":
                yield io.BytesIO(json.dumps({"samples": [{"sample_id": "gone"}]}).encode()); return
            if "/samples/" in path:
                raise urllib.error.HTTPError(path, 400, "does not exist", {}, io.BytesIO(b""))
            yield io.BytesIO(b"T" * 4000)
        with tempfile.TemporaryDirectory() as d:
            p = es.download_sample(Path(d) / "v.bin", k="k", req=req)
            self.assertEqual(len(p.read_bytes()), 4000)
        self.assertTrue(paths[-1].startswith("/text-to-speech/me"))

    def test_turkish_video_skips_dubbing(self):
        from unittest import mock
        stt = []

        @contextmanager
        def req(method, path, key, data=None, headers=None, timeout=120):
            stt.append(path)
            yield io.BytesIO(json.dumps({"language_code": "tur"}).encode())
        with mock.patch.object(es, "run"), mock.patch.object(es.ed, "multipart", return_value=(b"x", "multipart/form-data")):
            self.assertEqual(es.detect_language("v.mp4", "k", req), "tr")
        self.assertEqual(stt, ["/speech-to-text"])
        with tempfile.TemporaryDirectory() as d, mock.patch.object(es, "own_voice", return_value={"voice_id": "me"}), \
                mock.patch.object(es, "detect_language", return_value="tr"), mock.patch.object(es.ed, "dub") as dub, \
                mock.patch.object(es, "download_sample", side_effect=RuntimeError("ağ yok")), \
                mock.patch.object(es, "run"), mock.patch.object(es, "speech_to_speech"):
            Path(d, "v.mp4").write_bytes(b"x")
            with mock.patch.object(es.Path, "glob", return_value=[Path(d, "in_000.mp3")]):
                es.convert(Path(d, "v.mp4"), Path(d, "out"), "", k="k")
            dub.assert_not_called()

    def test_dubbing_without_permission_dubs_on_the_runner(self):
        from unittest import mock
        with tempfile.TemporaryDirectory() as d:
            def fake_run(cmd, env=None):
                Path(env["DUB_OUTPUT_DIR"]).mkdir(parents=True, exist_ok=True)
                (Path(env["DUB_OUTPUT_DIR"]) / "video_dublaj.mp4").write_bytes(b"v")
                return mock.Mock(returncode=0)
            got = es.runner_dub("v.mp4", Path(d) / "tr", "en", runner=fake_run)
            self.assertEqual(got.name, "video_dublaj.mp4")
            self.assertIsNone(es.runner_dub("v.mp4", Path(d) / "x", runner=lambda c, env=None: mock.Mock(returncode=1)))
            Path(d, "v.mp4").write_bytes(b"x")
            with mock.patch.object(es, "own_voice", return_value={"voice_id": "me"}), \
                    mock.patch.object(es.ed, "dub", return_value=False), \
                    mock.patch.object(es, "runner_dub", return_value=None) as rd:
                self.assertFalse(es.convert(Path(d, "v.mp4"), Path(d, "out"), "en", k="k"))
                rd.assert_called_once()

    def test_original_sound_is_muted_by_default(self):
        cmd = " ".join(es.mix_cmd("v.mp4", "s.mp3", "o.mp4"))
        self.assertNotIn("[0:a]", cmd)
        self.assertIn("[0:a]volume=0.12", " ".join(es.mix_cmd("v.mp4", "s.mp3", "o.mp4", 0.12)))

    def test_runner_dub_mutes_original_and_limits_speed(self):
        from unittest import mock
        seen = {}
        def fake_run(cmd, env=None):
            seen.update(env); return mock.Mock(returncode=1)
        with tempfile.TemporaryDirectory() as d:
            es.runner_dub("v.mp4", Path(d) / "x", "en", runner=fake_run)
        self.assertEqual(float(seen["DUB_ORIGINAL_VOLUME"]), 0.0)
        self.assertEqual(seen["DUB_MAX_SPEEDUP"], "1.2")

    def test_local_language_passes_samples_not_a_path(self):
        import sys as _sys, types, wave
        from unittest import mock
        seen = {}
        class Model:
            def __init__(self, *a, **k): pass
            def transcribe(self, audio):
                seen["audio"] = audio; return [], types.SimpleNamespace(language="tr")
        def fake_run(cmd):
            with wave.open(cmd[-1], "wb") as w:
                w.setnchannels(1); w.setsampwidth(2); w.setframerate(16000); w.writeframes(b"\0\0" * 1600)
        with mock.patch.dict(_sys.modules, {"faster_whisper": types.SimpleNamespace(WhisperModel=Model)}), \
                mock.patch.object(es, "run", side_effect=fake_run):
            self.assertEqual(es.local_language("v.mp4"), "tr")
        self.assertNotIsInstance(seen["audio"], str)

    def test_runner_language_reads_dublaj_json(self):
        with tempfile.TemporaryDirectory() as d:
            Path(d, "dublaj.json").write_text('{"source_language": "tr"}')
            self.assertEqual(es.runner_language(Path(d, "video_dublaj.mp4")), "tr")
            self.assertEqual(es.runner_language(Path(d, "yok", "v.mp4")), "")

    def test_isolate_vocals(self):
        with tempfile.TemporaryDirectory() as d:
            def ok(cmd):
                if "demucs" in cmd:
                    out = Path(d, "htdemucs", "mix44k"); out.mkdir(parents=True); (out / "vocals.wav").write_bytes(b"v")
            self.assertEqual(es.isolate_vocals("v.mp4", d, runner=ok).name, "vocals.wav")
        with tempfile.TemporaryDirectory() as d:
            def bad(cmd):
                if "demucs" in cmd: raise RuntimeError("yok")
            self.assertIsNone(es.isolate_vocals("v.mp4", d, runner=bad))

    def test_music_stays_under_the_voice(self):
        cmd = " ".join(es.mix_cmd("v.mp4", "s.mp3", "o.mp4", music="no_vocals.wav"))
        self.assertIn("-i no_vocals.wav", cmd)
        self.assertIn("[2:a]", cmd)
        self.assertNotIn("[0:a]", cmd)
        with tempfile.TemporaryDirectory() as d:
            Path(d, "vocals.wav").write_bytes(b"v")
            self.assertIsNone(es.music_of(Path(d, "vocals.wav")))
            Path(d, "no_vocals.wav").write_bytes(b"m")
            self.assertEqual(es.music_of(Path(d, "vocals.wav")).name, "no_vocals.wav")
        self.assertIsNone(es.music_of(None))

    def test_no_key_falls_back(self):
        os.environ.pop("ELEVENLABS_API_KEY", None)
        self.assertFalse(es.convert("x.mp4", "out", k=""))

    def test_kaggle_uses_eleven_recording_and_face_only(self):
        with tempfile.TemporaryDirectory() as d:
            vf = Path(d) / "voice.bin"
            vf.write_bytes(b"x")
            ds = kj.stage(Path(d) / "src", "fatih", "0123456789ab", "https://example.com/v.mp4", voice_file=str(vf))
            self.assertTrue((Path(d) / "src" / "voice.bin").exists())
            kj.build(Path(d) / "k", "fatih", "0123456789ab", "https://example.com/v.mp4", "", "true",
                     source_dataset=ds, voice_url="dataset", face_url="https://x.example/f", face_only=True)
            run = (Path(d) / "k" / "run.py").read_text()
            self.assertIn('"--face-only"', run)
            kj.build(Path(d) / "k2", "fatih", "0123456789ab", "https://example.com/v.mp4", "", "true",
                     self_dataset="fatih/apex-ses-klonu")
            meta = json.loads((Path(d) / "k2" / "kernel-metadata.json").read_text())
            self.assertEqual(meta["dataset_sources"], ["fatih/apex-ses-klonu"])
            self.assertIn('"--voice-ref"', (Path(d) / "k2" / "run.py").read_text())


if __name__ == "__main__":
    unittest.main()


class SaveReferenceTest(__import__("unittest").TestCase):
    def test_reference_cut_from_voice_track(self):
        import eleven_self as es
        calls = []
        out = es.save_reference("voice.mp3", "/tmp/x/ses_referansi.mp3", runner=calls.append)
        self.assertEqual(out.name, "ses_referansi.mp3")
        self.assertIn("voice.mp3", calls[0])
        self.assertIn("%g" % es.REF_SECONDS, calls[0])

    def test_reference_failure_is_harmless(self):
        import eleven_self as es

        def boom(cmd):
            raise RuntimeError("ffmpeg yok")
        self.assertIsNone(es.save_reference("voice.mp3", "/tmp/x/r.mp3", runner=boom))


class GatedMixTest(unittest.TestCase):
    """Sahip 2026-12-08: yalnız konuşma değişir; konuşma dışında orijinal ses aynen kalır."""

    def test_gate_and_mix(self):
        import numpy as np, subprocess, tempfile, wave
        from pathlib import Path
        d = Path(tempfile.mkdtemp())
        def tone(name, f):
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=f=%d:d=4:sample_rate=48000" % f,
                            "-ac", "2", str(d / name)], check=True)
            return d / name
        orig, music, voice = tone("o.wav", 300), tone("m.wav", 500), tone("v.wav", 900)
        out = es.gated_mix(orig, music, voice, [(1.5, 2.5)], d / "x.wav")
        with wave.open(str(out)) as w:
            y = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").reshape(-1, 2)[:, 0] / 32767.0
        a = es._pcm(orig)[:, 0]
        self.assertTrue(np.allclose(y[:48000], a[:48000] / max(1.0, 1.0), atol=2e-3))  # 0-1 sn: orijinal aynen
        mid = slice(int(1.8 * 48000), int(2.2 * 48000))
        self.assertGreater(float(np.abs(y[mid] - a[mid]).max()), 0.2)  # konuşmada değişmiş
        g = es.speech_gate([(1.0, 2.0)], 4 * 48000)
        self.assertEqual(float(g[0]), 0.0)
        self.assertAlmostEqual(float(g[int(1.5 * 48000)]), 1.0, places=3)

    def test_quiet_voice_is_raised(self):
        """Sahip 2026-12-10: sahibinin sesi kısıktı → orijinal konuşma seviyesine + boost; tepeler yumuşak sınırlanır."""
        import numpy as np
        n = 48000
        t = np.arange(n) / 48000.0
        orig = np.stack([0.5 * np.sin(2 * np.pi * 300 * t)] * 2, axis=1)
        voice = orig * 0.05
        g = np.ones(n, dtype=np.float32)
        k = es.voice_gain(orig, voice, g)
        self.assertAlmostEqual(k, 8.0)  # 20× gerekirdi, üst sınır 8
        self.assertAlmostEqual(es.voice_gain(orig, orig * 0.5, g), 2 * es.VOICE_BOOST, delta=0.05)
        self.assertEqual(es.voice_gain(orig, orig * 4, g), 1.0)  # zaten yüksek ses kısılmaz
        y = es.soft_limit(np.array([0.5, 1.5, -3.0]))
        self.assertEqual(float(y[0]), 0.5)
        self.assertLess(float(abs(y).max()), 0.991)

    def test_loud_voice_is_limited_cleanly(self):
        """Sahip 2026-12-17 ("bir yerlerde kısılıyor"): yüksek yerler tanh ile ezilmez; kazanç tepeye göre sınırlı."""
        import numpy as np
        sr = 48000
        t = np.arange(sr) / sr
        v = 1.8 * np.sin(2 * np.pi * 200 * t) * (0.5 + 0.5 * np.sin(2 * np.pi * 2 * t) ** 2)
        y = es.limit(v, rate=sr)
        self.assertLessEqual(float(np.abs(y).max()), 0.97 + 1e-6)
        quiet = np.array([0.1, -0.5, 0.9], dtype=np.float32)
        self.assertTrue(np.allclose(es.limit(quiet), quiet))  # sınırın altı aynen
        spec = lambda x: np.abs(np.fft.rfft(x)) ** 2
        f = np.fft.rfftfreq(sr, 1 / sr)
        hf = lambda x: float(spec(x)[f > 2000].sum() / spec(x).sum())
        self.assertLess(hf(y), hf(es.soft_limit(v)) / 100)  # tanh'tan en az 20 dB daha az bozulma
        n = sr
        orig = np.stack([0.95 * np.sin(2 * np.pi * 300 * t)] * 2, axis=1)
        voice = orig * (0.3 / 0.95)  # tepe 0.3; RMS'e göre 5.07× gerekirdi
        self.assertAlmostEqual(es.voice_gain(orig, voice, np.ones(n, dtype=np.float32)),
                               es.VOICE_PEAK_ROOM / 0.3, delta=0.05)  # tepe payı kadar

    def test_clone_input_gate_covers_mix_gate(self):
        """Kelimenin ucu klona da gider: gate_audio'nun payı karışımınkiyle aynı."""
        import numpy as np, subprocess, wave
        d = Path(tempfile.mkdtemp())
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=f=300:d=3:sample_rate=44100",
                        str(d / "s.wav")], check=True)
        out = es.gate_audio(d / "s.wav", [(1.0, 2.0)], d / "g.wav")
        with wave.open(str(out)) as w:
            y = np.abs(np.frombuffer(w.readframes(w.getnframes()), dtype="<i2") / 32767.0)
        at = lambda sec: float(y[int(sec * 44100) - 200:int(sec * 44100) + 200].max())
        self.assertGreater(at(2.12), 0.05)  # bitişten 0.12 sn sonra hâlâ ses var
        self.assertGreater(at(0.88), 0.05)
        self.assertLess(at(2.5), 1e-3)
        g = es.speech_gate([(1.0, 2.0)], 3 * 44100, 44100)
        m = es.speech_gate([(1.0, 2.0)], 3 * 44100, 44100, pad=es.GATE_PAD)
        self.assertTrue(np.all(g >= m - 1e-6))

    def test_no_speech_keeps_original(self):
        import numpy as np
        g = es.speech_gate([], 1000)
        self.assertEqual(float(g.max()), 0.0)


class PitchMatchTest(unittest.TestCase):
    """Sahip 2026-12-10: kaynak konuşma sahibinin perdesine kaydırılır, sonra STS."""

    def test_median_f0_and_shift(self):
        import subprocess, tempfile
        from pathlib import Path
        d = Path(tempfile.mkdtemp())
        def tone(name, f):
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "sine=f=%d:d=2:sample_rate=16000" % f,
                            str(d / name)], check=True)
            return d / name
        hi, lo = tone("hi.wav", 220), tone("lo.wav", 110)
        self.assertAlmostEqual(es.median_f0(hi), 220, delta=6)
        self.assertAlmostEqual(es.pitch_semitones(220, 110), -6.0, places=3)
        self.assertEqual(es.pitch_semitones(220, 55), -es.PITCH_MAX_ST)
        self.assertEqual(es.pitch_semitones(110, 112), 0.0)
        self.assertEqual(es.pitch_semitones(None, 110), 0.0)
        out = es.match_pitch(hi, lo, d / "o.wav")
        self.assertEqual(out, d / "o.wav")
        self.assertAlmostEqual(es.median_f0(out), 220 * 2 ** -0.5, delta=6)  # en çok 6 yarım ton
        self.assertEqual(es.match_pitch(hi, d / "yok.wav", d / "x.wav"), hi)  # hata → kaynak aynen


class ProCloneTest(unittest.TestCase):
    """Sahip 2026-12-10: eğitilmiş profesyonel klon hazırsa konuşma ona gider, değilse ElevenLabs."""

    def test_clone_url_and_convert(self):
        from contextlib import contextmanager
        seen = []

        def opener(ready=True, body=b"RIFF" + b"x" * 2000, fail=0):
            n = {"fail": fail}

            @contextmanager
            def op(req, timeout=0):
                url = req if isinstance(req, str) else req.full_url
                seen.append(url)
                if url.endswith("/clone"):
                    yield io.BytesIO(json.dumps({"ready": ready}).encode())
                    return
                if n["fail"]:
                    n["fail"] -= 1
                    raise OSError("ağ")
                yield io.BytesIO(body)
            return op
        link = "https://apex.example/dub/voice/" + "a" * 32
        self.assertEqual(es.clone_url(link, opener()), link + "/convert")
        self.assertEqual(es.clone_url(link, opener(ready=False)), "")
        self.assertEqual(es.clone_url("https://x.example/v.mp3", opener()), "")  # telefondan örnek: klon yok
        with tempfile.TemporaryDirectory() as d:
            Path(d, "in.mp3").write_bytes(b"ses")
            with mock.patch.object(es.time, "sleep"):
                self.assertTrue(es.clone_convert(Path(d, "in.mp3"), Path(d, "o.wav"), link + "/convert", -3, opener(fail=1)))
                self.assertTrue(Path(d, "o.wav").read_bytes().startswith(b"RIFF"))
                self.assertIn("pitch=-3", seen[-1])
                self.assertFalse(es.clone_convert(Path(d, "in.mp3"), Path(d, "x.wav"), link + "/convert", 0, opener(fail=9)))


class ProCloneConvertTest(unittest.TestCase):
    def test_convert_uses_trained_clone(self):
        with tempfile.TemporaryDirectory() as d, mock.patch.object(es, "own_voice", return_value={"voice_id": "me"}), \
                mock.patch.object(es, "run") as run, mock.patch.object(es, "speech_to_speech") as sts, \
                mock.patch.object(es, "isolate_vocals", return_value=Path(d, "vocals.wav")), \
                mock.patch.object(es, "music_of", return_value=None), \
                mock.patch.object(es, "main_speaker_segments", return_value=[(1.0, 2.0)]), \
                mock.patch.object(es, "gate_audio", return_value=Path(d, "bas.wav")), \
                mock.patch.object(es, "gated_mix", return_value=Path(d, "m.wav")), \
                mock.patch.object(es, "download_sample", return_value=Path(d, "ref.bin")), \
                mock.patch.object(es, "median_f0", side_effect=[200.0, 110.0]), \
                mock.patch.object(es, "match_pitch") as mp, \
                mock.patch.object(es, "clone_url", return_value="https://a/convert"), \
                mock.patch.object(es, "clone_convert", return_value=True) as cc:
            Path(d, "v.mp4").write_bytes(b"x")
            with mock.patch.object(es.Path, "glob", return_value=[Path(d, "in_000.mp3")]):
                es.convert(Path(d, "v.mp4"), Path(d, "out"), "tr", k="k")
            sts.assert_not_called()
            seg = [c[0][0] for c in run.call_args_list if "segment" in c[0][0]][0]
            self.assertIn(es.CLONE_INPUT_FILTER, seg)  # klona giden konuşma önce sabit seviyeye
            mp.assert_not_called()  # perdeyi klon taşır
            self.assertEqual(cc.call_args[0][3], -6)
            self.assertEqual(json.loads(Path(d, "out", "dublaj.json").read_text())["voice_engine"], "apex-klon")


class MainSpeakerTest(unittest.TestCase):
    WORDS = [
        {"type": "word", "start": 0.0, "end": 0.4, "speaker_id": "speaker_0"},
        {"type": "spacing", "start": 0.4, "end": 0.5, "speaker_id": "speaker_0"},
        {"type": "word", "start": 0.5, "end": 1.0, "speaker_id": "speaker_0"},
        {"type": "word", "start": 1.2, "end": 1.6, "speaker_id": "speaker_1"},
        {"type": "word", "start": 3.0, "end": 6.0, "speaker_id": "speaker_1"},
        {"type": "word", "start": 6.2, "end": 6.5, "speaker_id": "speaker_0"},
    ]

    def test_turns_and_main_speaker(self):
        turns = es.turns_from_words(self.WORDS)
        self.assertEqual(turns, [("speaker_0", 0.0, 1.0), ("speaker_1", 1.2, 1.6), ("speaker_1", 3.0, 6.0),
                                 ("speaker_0", 6.2, 6.5)])
        main, segs, talk = es.main_speaker(turns)
        self.assertEqual(main, "speaker_1")
        self.assertEqual(segs, [(1.2, 1.6), (3.0, 6.0)])
        self.assertAlmostEqual(talk["speaker_0"], 1.3)
        self.assertEqual(es.main_speaker([]), (None, [], {}))

    def test_diarize_eleven_asks_for_speakers(self):
        from unittest import mock
        seen = {}

        @contextmanager
        def req(method, path, key, data=None, headers=None, timeout=120):
            seen["path"] = path
            yield io.BytesIO(json.dumps({"words": self.WORDS}).encode())

        def mp(fields, field, path):
            seen["fields"] = fields
            return b"x", "multipart/form-data"
        with mock.patch.object(es, "run"), mock.patch.object(es.ed, "multipart", side_effect=mp):
            segs = es.main_speaker_segments("v.wav", "k", "tr", req=req)
        self.assertEqual(seen["path"], "/speech-to-text")
        self.assertEqual(seen["fields"]["diarize"], "true")
        self.assertEqual(segs, [(1.2, 1.6), (3.0, 6.0)])

    def test_no_diarization_returns_none(self):
        from unittest import mock
        with mock.patch.object(es, "diarize_eleven", side_effect=RuntimeError("401")), \
                mock.patch.object(es, "diarize_local", side_effect=ImportError("yok")):
            self.assertIsNone(es.main_speaker_segments("v.wav", "k"))

    def test_convert_sends_only_main_speaker_to_sts(self):
        from unittest import mock
        with tempfile.TemporaryDirectory() as d, mock.patch.object(es, "own_voice", return_value={"voice_id": "me"}), \
                mock.patch.object(es, "run"), mock.patch.object(es, "speech_to_speech"), \
                mock.patch.object(es, "isolate_vocals", return_value=Path(d, "vocals.wav")), \
                mock.patch.object(es, "music_of", return_value=Path(d, "no_vocals.wav")), \
                mock.patch.object(es, "main_speaker_segments", return_value=[(1.0, 2.0)]), \
                mock.patch.object(es, "gate_audio", return_value=Path(d, "bas.wav")) as gate, \
                mock.patch.object(es, "gated_mix", return_value=Path(d, "m.wav")) as gm, \
                mock.patch.object(es, "download_sample", return_value=Path(d, "ref.bin")), \
                mock.patch.object(es, "match_pitch", return_value=Path(d, "perde.wav")) as mp, \
                mock.patch.object(es, "speech_segments") as ss:
            Path(d, "v.mp4").write_bytes(b"x")
            with mock.patch.object(es.Path, "glob", return_value=[Path(d, "in_000.mp3")]):
                es.convert(Path(d, "v.mp4"), Path(d, "out"), "tr", k="k")
            gate.assert_called_once()
            self.assertEqual(mp.call_args[0][0], Path(d, "bas.wav"))  # yalnız baş karakter perdelenir
            self.assertEqual(gm.call_args[0][3], [(1.0, 2.0)])
            ss.assert_not_called()
            info = json.loads(Path(d, "out", "dublaj.json").read_text())
            self.assertTrue(info["only_main_speaker"])
            self.assertTrue(info["main_turns"])
