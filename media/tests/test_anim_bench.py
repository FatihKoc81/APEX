import base64, json, os, re, sys, tempfile, unittest
from pathlib import Path
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
import anim_bench as ab


class AnimBenchTest(unittest.TestCase):
    def test_build_kernel(self):
        with tempfile.TemporaryDirectory() as d:
            kid = ab.build(d, "fatih", "0123456789ab", "", ["wan"], 20)
            self.assertEqual(kid, "fatih/anim-0123456789ab")
            meta = json.loads((Path(d) / "kernel-metadata.json").read_text())
            self.assertTrue(meta["is_private"] and meta["enable_gpu"])
            src = (Path(d) / "run.py").read_text()
            compile(src, "run.py", "exec")
            enc = re.search(r'b64decode\("([A-Za-z0-9+/=]+)"\)', src).group(1)
            p = json.loads(base64.b64decode(enc))
            self.assertEqual((p["models"], p["steps"]), (["wan"], 20))
            self.assertIn("Pixar", p["prompt"])
        with self.assertRaises(ValueError):
            ab.build(d, "fatih", "../x", "")


if __name__ == "__main__":
    unittest.main()
