import json,os,pathlib,tempfile,unittest,subprocess
from unittest.mock import patch
import runner as r

def raw(**kwargs):
    x={"id":"runner_"+"a"*64,"lease":"L"*43,"engine":"codex_cli","role":"writer","repo":"FatihKoc81/APEX",
       "sourceRef":{"sourceSha":"f"*40,"sourceBranch":"candidate/apex-test-656"},
       "files":[{"path":"app/src/main/Test.kt","content":"old\n"}],"prompt":"Fix one issue","instruction":"Only selected file",
       "evidence":None,"timeoutMs":600000,"approvedScope":{"files":["app/src/main/Test.kt"],"mode":"proposal_only"},
       "subscriptionOnly":True,"noApiFallback":True}
    x.update(kwargs);return x
def review(**kwargs):
    return raw(engine="claude_code",role="review",files=[],evidence=[{"sha":"e"*40,"branch":"apex/multi-fixture","files":[{"path":"app/src/main/Test.kt","status":"modified","patch":"-old\n+new"}]}],**kwargs)
class MockProvider:
    def __init__(self,action=None,ready=True):self.action=action;self.calls=0;self.up=ready
    def ready(self,e):return self.up
    def execute(self,j,root,prompt):
        self.calls+=1
        if self.action:return self.action(j,root,prompt)
        (root/"app/src/main/Test.kt").write_text("new\n")
        return 0,b"mock result"
class MockWorker:
    def __init__(self,job):self.job=job;self.calls=[]
    def post(self,route,payload):
        self.calls.append((route,payload))
        if route=="poll":return {"job":self.job}
        return {"ok":True}

class Tests(unittest.TestCase):
    def invalid(self,**kw):
        with self.assertRaises(r.Reject):r.Job.read(raw(**kw))
    def test_valid_job(self):
        j=r.Job.read(raw());self.assertEqual(j.ref["sourceSha"],"f"*40);self.assertEqual(len(j.files),1)
    def test_exact_commit(self):
        self.invalid(sourceRef={"sourceSha":"main","sourceBranch":"main"})
    def test_paid_fallback_denied(self):self.invalid(noApiFallback=False)
    def test_api_usage_denied(self):self.invalid(subscriptionOnly=False)
    def test_owner_repo(self):self.invalid(repo="Other/APEX")
    def test_protected_paths(self):
        for p in ("../bad","/tmp/bad","app/../x",".github/workflows/release.yml","x/signing.env","app/key.jks","app/google-services.json","app/.env","app/foo.apk"):
            with self.subTest(p=p):self.invalid(files=[{"path":p,"content":"x"}],approvedScope={"files":[p],"mode":"proposal_only"})
    def test_secret_input_rejected(self):
        self.invalid(files=[{"path":"app/src/main/Test.kt","content":"-----BEGIN PRIVATE KEY-----"}])
    def test_no_scope_widening(self):
        self.invalid(files=[{"path":"app/x","content":"x"}])
    def test_duplicate_file(self):
        a=raw()["files"];self.invalid(files=a+a)
    def test_timeout(self):self.invalid(timeoutMs=600001)
    def test_bound_total(self):self.invalid(files=[{"path":"app/src/main/Test.kt","content":"x"*40001}])
    def test_job_bytes(self):self.invalid(evidence={"x":"x"*60001})
    def test_review_scope(self):
        j=r.Job.read(review());self.assertEqual(j.role,"review");self.assertEqual(j.files,{})
        x=review();x["evidence"][0]["files"][0]["path"]="outside.kt"
        with self.assertRaises(r.Reject):r.Job.read(x)
    def test_analysis_scope(self):
        j=r.Job.read(raw(engine="claude_code",role="analysis",repo=None,sourceRef=None,files=[],evidence=None,approvedScope={"mode":"proposal_only","files":[]}))
        p=MockProvider(lambda j,w,t:(0,b'{"summary":"analysis"}'))
        self.assertEqual(r.execute_job(j,p)["result"],{"summary":"analysis"})
    def test_claude_writer_rejected(self):self.invalid(engine="claude_code")
    def test_writer_patch_exact(self):
        out=r.execute_job(r.Job.read(raw()),MockProvider())
        self.assertEqual(out["result"]["patch"],[{"path":"app/src/main/Test.kt","old":"old\n","new":"new\n"}])
    def test_approved_missing(self):
        j=r.Job.read(raw(files=[{"path":"app/src/main/Test.kt","content":None}]))
        def make(j,w,t):
            p=w/"app/src/main/Test.kt";p.parent.mkdir(parents=True);p.write_text("new");return 0,b"ok"
        out=r.execute_job(j,MockProvider(make));self.assertIsNone(out["result"]["patch"][0]["old"])
    def test_external_change(self):
        def make(j,w,t):(w/"extra.txt").write_text("bad");return 0,b"ok"
        with self.assertRaises(r.Reject):r.execute_job(r.Job.read(raw()),MockProvider(make))
    def test_delete_denied(self):
        def delete(j,w,t):(w/"app/src/main/Test.kt").unlink();return 0,b"ok"
        with self.assertRaises(r.Reject):r.execute_job(r.Job.read(raw()),MockProvider(delete))
    def test_symlink_denied(self):
        def link(j,w,t):(w/"outside").symlink_to("/etc/passwd");return 0,b"ok"
        with self.assertRaises(r.Reject):r.execute_job(r.Job.read(raw()),MockProvider(link))
    def test_review_json(self):
        p=MockProvider(lambda j,w,t:(0,b'{"approved":true,"summary":"checked"}'))
        self.assertEqual(r.execute_job(r.Job.read(review()),p)["result"],{"approved":True,"summary":"checked"})
    def test_review_cannot_write(self):
        def write(j,w,t):(w/"new.txt").write_text("bad");return 0,b'{"approved":true,"summary":"bad"}'
        with self.assertRaises(r.Reject):r.execute_job(r.Job.read(review()),MockProvider(write))
    def test_review_no_raw_log(self):
        p=MockProvider(lambda j,w,t:(2,b"private output that must not be forwarded"))
        self.assertEqual(r.execute_job(r.Job.read(review()),p),{"status":"failed","result":{"summary":"provider_failed"}})
    def test_quota_no_fallback(self):
        p=MockProvider(lambda j,w,t:(2,b"usage limit reached"))
        self.assertEqual(r.execute_job(r.Job.read(raw()),p)["status"],"quota")
        self.assertEqual(p.calls,1)
    def test_no_ready_no_poll(self):
        with tempfile.TemporaryDirectory() as d:
            l=r.Ledger(pathlib.Path(d)/"ledger");w=MockWorker(raw())
            self.assertEqual(r.run_once(w,MockProvider(ready=False),l,"runner-owner",lambda j:True),"official_direct_login_required")
            self.assertEqual(w.calls,[])
    def test_owner_declines(self):
        with tempfile.TemporaryDirectory() as d:
            l=r.Ledger(pathlib.Path(d)/"ledger");w=MockWorker(raw());p=MockProvider()
            self.assertEqual(r.run_once(w,p,l,"runner-owner",lambda j:False),"owner_declined");self.assertEqual(p.calls,0)
    def test_replay_exact_once(self):
        with tempfile.TemporaryDirectory() as d:
            l=r.Ledger(pathlib.Path(d)/"ledger");w=MockWorker(raw());p=MockProvider()
            self.assertEqual(r.run_once(w,p,l,"runner-owner",lambda j:True),"succeeded")
            self.assertEqual(r.run_once(w,p,l,"runner-owner",lambda j:True),"succeeded")
            self.assertEqual(p.calls,1);self.assertEqual(w.calls[1],w.calls[3])
            w.job=raw(lease="X"*43)
            with self.assertRaises(r.Reject):r.run_once(w,p,l,"runner-owner",lambda j:True)
    def test_runner_bearer_owner_bearer_rejected(self):
        with self.assertRaises(r.Reject):r.Worker("apxownertest1."+"X"*43)
    def test_secrets_not_passed_to_cli(self):
        with patch.dict(os.environ,{"OPENAI_API_KEY":"dummy","ANTHROPIC_API_KEY":"dummy","GITHUB_TOKEN":"dummy","APEX_RUNNER_TOKEN":"dummy","HTTP_PROXY":"dummy"}):
            self.assertFalse(any(k in r.subprocess_env() for k in ("OPENAI_API_KEY","ANTHROPIC_API_KEY","GITHUB_TOKEN","APEX_RUNNER_TOKEN","HTTP_PROXY")))
    def test_official_auth_gating(self):
        calls=[]
        def run(argv,*args):
            calls.append(argv);return 0,b"Logged in using ChatGPT\n"
        with patch("runner.shutil.which",return_value="/usr/bin/codex"):
            p=r.OfficialProvider({},run);self.assertFalse(p.ready("codex_cli"));self.assertEqual(calls,[])
            p=r.OfficialProvider({"ownerEligibilityConfirmed":True,"codexDirectLoginConfirmed":True},run)
            self.assertTrue(p.ready("codex_cli"));self.assertFalse(p.ready("claude_code"))
    def test_api_auth_denied(self):
        with patch("runner.shutil.which",return_value="/usr/bin/codex"):
            p=r.OfficialProvider({"ownerEligibilityConfirmed":True,"codexDirectLoginConfirmed":True},lambda *a:(0,b"Logged in using an API key"))
            self.assertFalse(p.ready("codex_cli"))
    def test_official_cli_flags(self):
        calls=[]
        def run(argv,cwd,inp,timeout):
            calls.append(argv)
            if argv[-2:]==["login","status"]:return 0,b"Logged in using ChatGPT"
            return 0,b'{"type":"item.completed","item":{"type":"agent_message","text":"done"}}\n'
        with patch("runner.shutil.which",return_value="/usr/bin/codex"):
            p=r.OfficialProvider({"ownerEligibilityConfirmed":True,"codexDirectLoginConfirmed":True},run)
            rc,msg=p.execute(r.Job.read(raw()),None,"mock")
            self.assertEqual(msg,b"done")
            self.assertIn("--sandbox",calls[-1]);self.assertIn("workspace-write",calls[-1]);self.assertIn("--ignore-user-config",calls[-1]);self.assertNotIn("--dangerously-bypass-approvals-and-sandbox",calls[-1])
    def test_exact_opus_model_and_receipt(self):
        cfg={"ownerEligibilityConfirmed":True,"claudeCommercialEligibilityConfirmed":True,"claudeDirectLoginConfirmed":True,"claudeModel":"claude-opus-5-6"}
        calls=[]
        def run(argv,*args):
            calls.append(argv)
            if argv[-2:]==["auth","status"]:return 0,b'{"loggedIn":true,"authMethod":"claude.ai"}'
            return 0,b'{"result":"{\"approved\":true,\"summary\":\"ok\"}","modelUsage":{"claude-opus-5-6":{}}}'
        with patch("runner.shutil.which",return_value="/usr/bin/claude"):
            p=r.OfficialProvider(cfg,run);self.assertTrue(p.ready("claude_code"))
            self.assertFalse(r.OfficialProvider({**cfg,"claudeModel":"claude-opus-5-5"},run).ready("claude_code"))
            # Native model receipt must match chosen exact Opus, no fallback.
            def receipt(argv,*a):
                if argv[-2:]==["auth","status"]:return 0,b'{"loggedIn":true,"authMethod":"claude.ai"}'
                return 0,json.dumps({"result":"{}","modelUsage":{"claude-sonnet-5-6":{}}}).encode()
            with self.assertRaises(r.Reject):r.OfficialProvider(cfg,receipt).execute(r.Job.read(review()),None,"fixture")
            def correct(argv,*a):
                if argv[-2:]==["auth","status"]:return 0,b'{"loggedIn":true,"authMethod":"claude.ai"}'
                self.assertEqual(argv[-1],"claude-opus-5-6")
                return 0,json.dumps({"result":"{}","modelUsage":{"claude-opus-5-6":{}}}).encode()
            self.assertEqual(r.OfficialProvider(cfg,correct).execute(r.Job.read(review()),None,"fixture"),(0,b"{}"))
    def test_real_process_timeout(self):
        rc,out=r.run_bounded(["/bin/sh","-c","sleep 5"],None,"",1000);self.assertEqual(rc,124)
    def test_duplicate_json(self):
        with self.assertRaises(r.Reject):r.parse_json(b'{"a":1,"a":2}')
    def test_private_config(self):
        with tempfile.TemporaryDirectory() as d:
            f=pathlib.Path(d)/"config";f.write_text("{}");f.chmod(0o644)
            with self.assertRaises(r.Reject):r.secure_local_file(f)
if __name__=="__main__":unittest.main(verbosity=2)
