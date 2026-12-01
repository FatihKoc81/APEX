import io
import json
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import eleven_dub as ed  # noqa: E402


class _Resp(io.BytesIO):
    def __enter__(self):
        return self

    def __exit__(self, *a):
        return False


class ElevenDubTests(unittest.TestCase):
    def test_no_key_falls_back(self):
        with tempfile.TemporaryDirectory() as d, mock.patch.dict("os.environ", {"ELEVENLABS_API_KEY": ""}):
            self.assertFalse(ed.dub(Path(d) / "v.mp4", Path(d) / "out"))

    def test_dubbed_writes_outputs(self):
        calls = []

        def fake(method, path, key, data=None, headers=None, timeout=120):
            calls.append((method, path))
            if method == "POST":
                return _Resp(json.dumps({"dubbing_id": "abc", "expected_duration_sec": 5}).encode())
            if path == "/dubbing/abc":
                return _Resp(json.dumps({"status": "dubbed"}).encode())
            if path.startswith("/dubbing/abc/audio/tr"):
                return _Resp(b"MP4")
            return _Resp(b"1\n00:00:00,000 --> 00:00:01,000\nMerhaba\n")

        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / "v.mp4"
            src.write_bytes(b"video")
            with mock.patch.object(ed, "_req", fake):
                self.assertTrue(ed.dub(src, Path(d) / "out", "en", key="k", sleep=lambda s: None))
            out = Path(d) / "out"
            self.assertEqual((out / "video_dublaj.mp4").read_bytes(), b"MP4")
            self.assertTrue((out / "dublaj_tr.srt").exists())
            self.assertEqual(json.loads((out / "dublaj.json").read_text())["voice_clone"], "elevenlabs_dubbing")
            self.assertEqual(calls[0], ("POST", "/dubbing"))

    def test_failed_status_falls_back(self):
        def fake(method, path, key, data=None, headers=None, timeout=120):
            if method == "POST":
                return _Resp(json.dumps({"dubbing_id": "x"}).encode())
            return _Resp(json.dumps({"status": "failed", "error": "quota"}).encode())

        with tempfile.TemporaryDirectory() as d:
            src = Path(d) / "v.mp4"
            src.write_bytes(b"v")
            with mock.patch.object(ed, "_req", fake):
                self.assertFalse(ed.dub(src, Path(d) / "out", key="k", sleep=lambda s: None))


if __name__ == "__main__":
    unittest.main()
