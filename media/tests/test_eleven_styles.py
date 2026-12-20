"""eleven_styles.py: kendi sesinden tarz üretimi (remix, yoksa ayar) ve dublajda tarz seçimi."""
import io
import json
import sys
import tempfile
import unittest
import urllib.error
from contextlib import contextmanager
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import eleven_self as es  # noqa: E402
import eleven_styles as st  # noqa: E402

VOICES = {"voices": [{"voice_id": "lib1", "category": "premade", "name": "Adam"},
                     {"voice_id": "me", "category": "cloned", "name": "Fatih"}]}


def fake(calls, remix_ok=True, extra=None):
    voices = {"voices": VOICES["voices"] + (extra or [])}

    @contextmanager
    def req(method, path, key, data=None, headers=None, timeout=120):
        calls.append((method, path, json.loads(data) if data and path != "/voices" else None))
        if path == "/voices":
            yield io.BytesIO(json.dumps(voices).encode()); return
        if "/remix" in path:
            if not remix_ok:
                raise urllib.error.HTTPError(path, 403, "no", {}, io.BytesIO(b"forbidden"))
            yield io.BytesIO(json.dumps({"previews": [{"generated_voice_id": "g1", "audio_base_64": ""}]}).encode()); return
        if path == "/text-to-voice":
            yield io.BytesIO(json.dumps({"voice_id": "new-" + json.loads(data)["voice_name"][-6:]}).encode()); return
        yield io.BytesIO(b"ID3" + b"a" * 100)
    return req


class StylesTest(unittest.TestCase):
    def test_remix_then_sample(self):
        calls = []
        with tempfile.TemporaryDirectory() as d:
            res = st.create(d, k="x", req=fake(calls), remix=True)
            self.assertEqual([r["key"] for r in res], ["fikret", "kiper"])
            self.assertTrue(all(r["remix"] and r["voice_id"].startswith("new-") for r in res))
            self.assertTrue((Path(d) / "kiper.mp3").exists())
            self.assertEqual(json.loads((Path(d) / "styles.json").read_text())["styles"][0]["base_voice_id"], "me")
        remix = [c for c in calls if "/remix" in c[1]]
        self.assertEqual(remix[0][1], "/text-to-voice/me/remix")  # always the owner's own voice
        tts = [c for c in calls if c[1].startswith("/text-to-speech/")]
        self.assertEqual(tts[1][2]["voice_settings"]["speed"], 0.85)

    def test_default_no_remix_own_voice(self):
        calls = []
        with tempfile.TemporaryDirectory() as d:
            res = st.create(d, k="x", req=fake(calls, extra=[{"voice_id": "k1", "name": "Fatih · Kiper tarzı"}]))
        self.assertTrue(all(r["voice_id"] == "me" and not r["remix"] for r in res))
        self.assertFalse([c for c in calls if "/remix" in c[1]])

    def test_remix_fails_uses_own_voice(self):
        calls = []
        with tempfile.TemporaryDirectory() as d:
            res = st.create(d, k="x", req=fake(calls, remix_ok=False), remix=True)
        self.assertTrue(all(not r["remix"] and r["voice_id"] == "me" and r.get("sample") for r in res))

    def test_existing_style_voice_reused(self):
        calls = []
        with tempfile.TemporaryDirectory() as d:
            res = st.create(d, k="x", req=fake(calls, extra=[{"voice_id": "k1", "name": "Fatih · Kiper tarzı", "category": "generated"}]), remix=True)
        self.assertEqual(res[1]["voice_id"], "k1")
        self.assertEqual(len([c for c in calls if "/remix" in c[1]]), 1)

    def test_dub_style_voice(self):
        calls = []
        base = {"voice_id": "me", "name": "Fatih"}
        self.assertIs(es.style_voice("x", base, fake(calls), style=""), base)
        v = es.style_voice("x", base, fake(calls, extra=[{"voice_id": "f1", "name": "Fatih · Fikret tarzı"}]), style="fikret")
        self.assertIs(v, base)  # remix sesi kullanılmaz, hep kendi klonu
        self.assertEqual(es.STS_SETTINGS["style"], 0.3)
        self.assertIs(es.style_voice("x", base, fake(calls), style="kiper"), base)
        es.STS_SETTINGS.update(stability=0.6, style=0.0)


    def test_quota_uses_history(self):
        calls = []
        base = fake(calls, extra=[{"voice_id": "f1", "name": "Fatih · Fikret tarzı"}, {"voice_id": "k1", "name": "Fatih · Kiper tarzı"}])

        @contextmanager
        def req(method, path, key, data=None, headers=None, timeout=120):
            if path.startswith("/text-to-speech/"):
                raise urllib.error.HTTPError(path, 401, "quota", {}, io.BytesIO(b"quota_exceeded"))
            if path.startswith("/history?"):
                calls.append(("GET", path, None))
                yield io.BytesIO(json.dumps({"history": [{"history_item_id": "h1", "voice_id": path.rsplit("=", 1)[1]}]}).encode()); return
            with base(method, path, key, data, headers, timeout) as r:
                yield r
        with tempfile.TemporaryDirectory() as d:
            res = st.create(d, k="x", req=req, remix=True)
            self.assertTrue(all(r.get("sample") for r in res))
            self.assertTrue((Path(d) / "fikret.mp3").read_bytes().startswith(b"ID3"))
        self.assertIn(("GET", "/history/h1/audio", None), calls)


    def test_short_text_within_budget(self):
        calls = []
        base = fake(calls)

        @contextmanager
        def req(method, path, key, data=None, headers=None, timeout=120):
            if path == "/user/subscription":
                yield io.BytesIO(json.dumps({"character_limit": 100, "character_count": 87}).encode()); return
            with base(method, path, key, data, headers, timeout) as r:
                yield r
        old, st.TTS_MODEL = st.TTS_MODEL, "eleven_flash_v2_5"
        try:
            with tempfile.TemporaryDirectory() as d:
                res = st.create(d, k="x", req=req, text="Gece iner, umut susmaz.")  # 23 karakter x 0.5, 13 kredi: tek örnek
        finally:
            st.TTS_MODEL = old
        self.assertEqual([r["key"] for r in res if r.get("sample")], ["kiper"])
        tts = [c for c in calls if c[1].startswith("/text-to-speech/")]
        self.assertEqual((tts[0][1].split("?")[0], tts[0][2]["text"]), ("/text-to-speech/me", "Gece iner, umut susmaz."))


if __name__ == "__main__":
    unittest.main()
