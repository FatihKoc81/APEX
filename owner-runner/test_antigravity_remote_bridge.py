import json,pathlib,subprocess,tempfile,unittest,os
import runner
import antigravity_remote_bridge as b
class BridgeTests(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory();self.root=pathlib.Path(self.tmp.name);self.repo=self.root/"repo";self.repo.mkdir()
        self.git("init","-b","candidate/source");self.git("config","user.name","Fixture");self.git("config","user.email","fixture@example.invalid")
        (self.repo/"app").mkdir();(self.repo/"app/game.txt").write_text("old\n");(self.repo/"app/other.txt").write_text("unchanged")
        self.git("add",".");self.git("commit","-m","fixture")
        self.sha=self.git("rev-parse","HEAD").strip()
        self.raw={"id":"runner_"+"a"*64,"lease":"L"*43,"engine":"antigravity_remote","role":"writer","repo":"FatihKoc81/APEX",
           "sourceRef":{"sourceSha":self.sha,"sourceBranch":"candidate/source"},"files":[{"path":"app/game.txt","content":"old\n"}],
           "prompt":"Improve game","instruction":"Only selected file","evidence":None,"timeoutMs":600000,
           "approvedScope":{"files":["app/game.txt"],"mode":"proposal_only"},"subscriptionOnly":True,"noApiFallback":True}
    def tearDown(self):self.tmp.cleanup()
    def git(self,*a):return subprocess.check_output(["git","-C",str(self.repo),*a],stderr=subprocess.DEVNULL,text=True)
    def data(self):return json.dumps(self.raw).encode()
    def test_prepare_owner_handoff(self):
        p=b.prepare(self.data(),self.repo);self.assertEqual(p["officialWeb"],"https://antigravity.google.com/");self.assertEqual(p["status"],"owner_remote_session_required");self.assertEqual(p["permissionPreset"],"Request review")
    def test_real_patch_no_commit(self):
        b.prepare(self.data(),self.repo);(self.repo/"app/game.txt").write_text("new\n")
        p=b.collect(self.data(),self.repo);self.assertEqual(p["result"]["patch"],[{"path":"app/game.txt","old":"old\n","new":"new\n"}]);self.assertEqual(self.git("rev-parse","HEAD").strip(),self.sha)
    def test_scope_violation(self):
        (self.repo/"app/other.txt").write_text("bad")
        with self.assertRaises(runner.Reject):b.collect(self.data(),self.repo)
    def test_staged_denied(self):
        (self.repo/"app/game.txt").write_text("new\n");self.git("add","app/game.txt")
        with self.assertRaises(runner.Reject):b.collect(self.data(),self.repo)
    def test_wrong_branch(self):
        self.git("switch","-c","other")
        with self.assertRaises(runner.Reject):b.prepare(self.data(),self.repo)
    def test_changed_sha(self):
        (self.repo/"app/game.txt").write_text("new\n");self.git("add",".");self.git("commit","-m","unexpected")
        with self.assertRaises(runner.Reject):b.collect(self.data(),self.repo)
    def test_symlink_denied(self):
        (self.repo/"app/game.txt").unlink();(self.repo/"app/game.txt").symlink_to("/etc/passwd")
        with self.assertRaises(runner.Reject):b.collect(self.data(),self.repo)
    def test_new_in_approved_scope(self):
        self.raw["files"].append({"path":"app/new.txt","content":None});self.raw["approvedScope"]["files"].append("app/new.txt")
        b.prepare(self.data(),self.repo);(self.repo/"app/new.txt").write_text("created")
        p=b.collect(self.data(),self.repo);self.assertEqual(p["result"]["patch"][0]["old"],None)
    def test_baseline_mismatch(self):
        self.raw["files"][0]["content"]="fake"
        with self.assertRaises(runner.Reject):b.prepare(self.data(),self.repo)
    def test_secret_in_result_denied(self):
        (self.repo/"app/game.txt").write_text("-----BEGIN PRIVATE KEY-----")
        with self.assertRaises(runner.Reject):b.collect(self.data(),self.repo)
    def test_mode_change_denied(self):
        (self.repo/"app/game.txt").chmod(0o755)
        with self.assertRaises(runner.Reject):b.collect(self.data(),self.repo)
    def test_dirty_prepare_denied(self):
        (self.repo/"app/game.txt").write_text("dirty")
        with self.assertRaises(runner.Reject):b.prepare(self.data(),self.repo)
    def test_protected_output_no_overwrite(self):
        p=self.root/"result.json";b.save_private(p,{"ok":True});self.assertEqual(p.stat().st_mode&0o777,0o600)
        with self.assertRaises(FileExistsError):b.save_private(p,{"ok":False})
    def test_no_fallback(self):
        self.raw["noApiFallback"]=False
        with self.assertRaises(runner.Reject):b.prepare(self.data(),self.repo)
if __name__=="__main__":unittest.main(verbosity=2)
