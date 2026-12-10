import base64
import json
import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import kaggle_job as kj  # noqa: E402

OK = dict(job_id="0123456789ab", source_url="https://example.com/v.mp4", source_lang="en",
          consent="true")


class KaggleJobTests(unittest.TestCase):
    def test_validate(self):
        kj.validate(**OK)
        for bad in (dict(job_id="../x"), dict(source_url="http://example.com/v.mp4"),
                    dict(source_url="file:///etc/passwd"), dict(source_lang="en;rm"),
                    dict(consent="false")):
            with self.assertRaises(ValueError):
                kj.validate(**{**OK, **bad})

    def test_build_embeds_params_safely(self):
        with tempfile.TemporaryDirectory() as d:
            url = 'https://example.com/v.mp4?a="1"\'\n__import__("os")'
            kid = kj.build(d, "fatih", OK["job_id"], url, "", "true")
            self.assertEqual(kid, "fatih/dublaj-0123456789ab")
            meta = json.loads((Path(d) / "kernel-metadata.json").read_text())
            self.assertTrue(meta["is_private"] and meta["enable_gpu"] and meta["enable_internet"])
            self.assertEqual(meta["title"], "dublaj-0123456789ab")
            src = (Path(d) / "run.py").read_text()
            self.assertNotIn("example.com", src)  # yalnızca base64 içinde
            enc = re.search(r'b64decode\("([A-Za-z0-9+/=]+)"\)', src).group(1)
            params = json.loads(base64.b64decode(enc))
            self.assertEqual(params["source_url"], url)
            self.assertNotIn("lipsync", params)
            self.assertEqual(params["repo"], "https://github.com/FatihKoc81/APEX")
            self.assertEqual(params["subdir"], "media")
            self.assertIn('cwd=W + "/repo/" + P["subdir"]', src)
            compile(src, "run.py", "exec")
            self.assertNotIn("API_KEY", src.replace('env.pop("DUB_LLM_API_KEY", None)', ""))

    def test_build_voice_engine(self):
        def params(d):
            src = (Path(d) / "run.py").read_text()
            return src, json.loads(base64.b64decode(re.search(r'b64decode\("([A-Za-z0-9+/=]+)"\)', src).group(1)))
        with tempfile.TemporaryDirectory() as d:
            kj.build(d, "fatih", OK["job_id"], OK["source_url"], "", "true")
            src, p = params(d)
            self.assertEqual(p["voice_engine"], "chatterbox")  # MIT engine by default
            self.assertIn('"chatterbox-tts==0.1.7"', src)
            self.assertIn('"setuptools<81"', src)  # perth needs pkg_resources
            self.assertIn('"--voice-engine", P["voice_engine"]', src)
            kj.build(d, "fatih", OK["job_id"], OK["source_url"], "", "true", voice_engine="XTTS")
            self.assertEqual(params(d)[1]["voice_engine"], "xtts")
            with self.assertRaises(ValueError):
                kj.build(d, "fatih", OK["job_id"], OK["source_url"], "", "true", voice_engine="bark")

    def _run_kernel(self, d, uv_fails):
        """Çekirdeği sahte subprocess ile çalıştırır; dublaj komutunu döndürür."""
        import subprocess
        from unittest import mock
        kj.build(d, "fatih", OK["job_id"], OK["source_url"], "", "true")
        work, out = Path(d) / "w", Path(d) / "o"
        src = (Path(d) / "run.py").read_text().replace("/tmp/dub", str(work)).replace(
            "/kaggle/working/output", str(out))
        calls = []

        def fake_run(cmd, check=True, **kw):
            calls.append(cmd)
            if cmd[:3] == ["uv", "pip", "install"] and uv_fails:
                return subprocess.CompletedProcess(cmd, 1, "", "x\nNo solution found: mediapipe")
            if "dub_clone.py" in cmd:
                (work / "output").mkdir(parents=True, exist_ok=True)
                for n in ("video_dublaj.mp4", "dublaj_tr.srt", "dublaj.json"):
                    (work / "output" / n).write_text("x")
            return subprocess.CompletedProcess(cmd, 0, "", "")
        with mock.patch("subprocess.run", fake_run):
            exec(compile(src, "run.py", "exec"), {"__name__": "__main__"})
        return calls, out

    def test_kernel_dubs_without_lip_sync(self):
        with tempfile.TemporaryDirectory() as d:
            calls, out = self._run_kernel(d, uv_fails=False)
            dub = next(c for c in calls if "dub_clone.py" in c)
            self.assertNotIn("--lipsync", dub)
            self.assertFalse(any("LatentSync" in str(c) for c in calls))
            self.assertTrue((out / "video_dublaj.mp4").exists())

    def test_stage_page_url_makes_private_dataset(self):
        with tempfile.TemporaryDirectory() as d:
            got = []
            ds = kj.stage(d, "fatih", OK["job_id"], "https://youtu.be/abc?si=x",
                          fetch=lambda url, dst: (got.append(url), Path(dst).write_bytes(b"v")))
            self.assertEqual(ds, "fatih/dublaj-kaynak-0123456789ab")
            meta = json.loads((Path(d) / "dataset-metadata.json").read_text())
            self.assertEqual(meta["id"], ds)
            self.assertTrue((Path(d) / "source.mp4").exists())
            self.assertEqual(kj.stage(d, "fatih", OK["job_id"], "https://example.com/v.mp4"), "")

            def boom(url, dst):
                raise RuntimeError("Sign in to confirm you're not a bot")
            with self.assertRaises(SystemExit) as e:
                kj.stage(d, "fatih", OK["job_id"], "https://youtu.be/abc", fetch=boom)
            self.assertIn("not a bot", str(e.exception))
            kid = kj.build(d, "fatih", OK["job_id"], "https://youtu.be/abc", "", "true", source_dataset=ds)
            meta = json.loads((Path(d) / "kernel-metadata.json").read_text())
            self.assertEqual(meta["dataset_sources"], [ds])
            self.assertIn('glob.glob("/kaggle/input/**/source.mp4", recursive=True)',
                          (Path(d) / "run.py").read_text())

    def test_stage_uploaded_video_goes_to_dataset(self):
        up = "https://apex-oknl.onrender.com/dub/source/" + "a" * 32 + ".mp4"
        self.assertTrue(kj.is_upload_url(up))
        self.assertFalse(kj.is_upload_url("https://example.com/dub/source/x.mp4"))
        self.assertFalse(kj.is_upload_url("https://example.com/v.mp4"))
        with tempfile.TemporaryDirectory() as d:
            got = []
            ds = kj.stage(d, "fatih", OK["job_id"], up, fetch=lambda url, dst: (got.append(url), Path(dst).write_bytes(b"v")))
            self.assertEqual(ds, "fatih/dublaj-kaynak-0123456789ab")
            self.assertEqual(got, [up])
            self.assertTrue((Path(d) / "source.mp4").exists())
        # Sırada beklerken Render videoyu silse de iş başında GitHub'a kopyalanan dosya kullanılır.
        with tempfile.TemporaryDirectory() as d:
            staged = Path(d) / "kaynak.mp4"
            staged.write_bytes(b"x" * 4096)

            def gone(url, dst):
                raise RuntimeError("404")
            ds = kj.stage(Path(d) / "src", "fatih", OK["job_id"], up, fetch=gone, staged=str(staged))
            self.assertEqual(ds, "fatih/dublaj-kaynak-0123456789ab")
            self.assertEqual((Path(d) / "src" / "source.mp4").read_bytes(), b"x" * 4096)

    def test_stage_self_voice_and_face(self):
        v = "https://apex-oknl.onrender.com/dub/source/" + "b" * 32 + ".mp4"
        f = "https://apex-oknl.onrender.com/dub/source/" + "c" * 32 + ".mp4"
        with tempfile.TemporaryDirectory() as d:
            got = []
            ds = kj.stage(d, "fatih", OK["job_id"], "https://example.com/v.mp4", voice_url=v, face_url=f,
                          fetch_extra=lambda url, dst: (got.append(url), Path(dst).write_bytes(b"x")))
            self.assertEqual(ds, "fatih/dublaj-kaynak-0123456789ab")
            self.assertEqual(got, [v, f])
            self.assertTrue((Path(d) / "voice.bin").exists() and (Path(d) / "face.img").exists())
            self.assertFalse((Path(d) / "source.mp4").exists())
            kj.build(d, "fatih", OK["job_id"], "https://example.com/v.mp4", "", "true", source_dataset=ds,
                     voice_url=v, face_url=f)
            run = (Path(d) / "run.py").read_text()
            self.assertIn('"--voice-ref"', run)
            self.assertIn("insightface", run)
            with self.assertRaises(ValueError):
                kj.build(d, "fatih", OK["job_id"], "https://example.com/v.mp4", "", "true", face_url="http://x/y")

    def test_wait_dataset(self):
        seq = iter(["Dataset is pending", "ready"])
        self.assertTrue(kj.wait_dataset("a/b", sleep=lambda s: None, status_fn=lambda: next(seq)))
        self.assertFalse(kj.wait_dataset("a/b", sleep=lambda s: None, status_fn=lambda: "error"))

    def test_build_rejects_bad_username(self):
        with tempfile.TemporaryDirectory() as d, self.assertRaises(ValueError):
            kj.build(d, "", OK["job_id"], OK["source_url"], "", "true")

    def test_parse_status(self):
        self.assertEqual(kj.parse_status('x has status "KernelWorkerStatus.COMPLETE"'), "complete")
        self.assertEqual(kj.parse_status('has status "running"'), "running")
        self.assertEqual(kj.parse_status('has status "error"'), "error")
        self.assertEqual(kj.parse_status('cancelAcknowledged'), "cancelled")
        self.assertEqual(kj.parse_status(''), "unknown")

    def test_wait(self):
        seq = iter(["queued", "running", "complete"])
        self.assertEqual(kj.wait("u/k", interval=1, sleep=lambda _: None,
                                 status_fn=lambda: next(seq)), "complete")
        self.assertEqual(kj.wait("u/k", interval=60, limit_minutes=2, sleep=lambda _: None,
                                 status_fn=lambda: "running"), "timeout")
        self.assertEqual(kj.wait("u/k", interval=60, sleep=lambda _: None, queue_minutes=45,
                                 status_fn=lambda: "queued"), "queued")   # GPU sırası açılmadı


if __name__ == "__main__":
    unittest.main()
