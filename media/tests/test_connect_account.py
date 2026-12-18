import os, sys, unittest
sys.path.insert(0, os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "scripts"))
import connect_account as ca


class Resp:
    def __init__(self, d): self.d = d
    def json(self): return self.d


class Http:
    def __init__(self, d): self.d, self.calls = d, []
    def post(self, url, **kw): self.calls.append((url, kw)); return Resp(self.d)
    def get(self, url, **kw): self.calls.append((url, kw)); return Resp(self.d)


class Run:
    def __init__(self, code=0): self.code, self.calls = code, []
    def __call__(self, args, **kw):
        self.calls.append((args, kw))
        return type("P", (), {"returncode": self.code})()


ENV = {"TIKTOK_CLIENT_KEY": "k", "TIKTOK_CLIENT_SECRET": "s", "IG_ACCESS_TOKEN": "old"}


class ConnectTests(unittest.TestCase):
    def test_code_from_url_and_bare(self):
        self.assertEqual(ca.code_from("https://github.com/FatihKoc81/APEX?code=abc%2A1&scopes=x&state=apex"), "abc*1")
        self.assertEqual(ca.code_from(" abc "), "abc")
        with self.assertRaises(ca.ConnectError):
            ca.code_from("https://github.com/FatihKoc81/APEX?error=access_denied")
        with self.assertRaises(ca.ConnectError):
            ca.code_from("")

    def test_tiktok_exchange(self):
        h = Http({"refresh_token": "rft.x", "access_token": "act.y"})
        self.assertEqual(ca.tiktok_refresh_token("c1", ENV, h), "rft.x")
        data = h.calls[0][1]["data"]
        self.assertEqual((data["code"], data["grant_type"], data["redirect_uri"]), ("c1", "authorization_code", ca.REDIRECT))
        with self.assertRaises(ca.ConnectError):
            ca.tiktok_refresh_token("c1", ENV, Http({"error": "invalid_grant"}))

    def test_instagram_refresh(self):
        h = Http({"access_token": "new", "expires_in": 5183944})
        self.assertEqual(ca.instagram_refresh(ENV, h), "new")
        self.assertEqual(h.calls[0][1]["params"]["grant_type"], "ig_refresh_token")
        with self.assertRaises(ca.ConnectError):
            ca.instagram_refresh(ENV, Http({"error": {"message": "expired"}}))

    def test_save_secret_uses_stdin_not_args(self):
        run = Run()
        ca.save_secret("X_TOKEN", "gizli", run)
        args, kw = run.calls[0]
        self.assertNotIn("gizli", " ".join(args))
        self.assertEqual(kw["input"], "gizli")
        with self.assertRaises(ca.ConnectError):
            ca.save_secret("X_TOKEN", "gizli", Run(1))


if __name__ == "__main__":
    unittest.main()
