import hashlib,hmac,json,threading,time,unittest
from runner import Runner,verify,parse_job,configured_cli
def request(n='a',prompt='Türkçe araştırma',role='analysis'):
    return json.dumps({'operation':'multi_'+n*32+':step','prompt':prompt,'role':role},separators=(',',':'),ensure_ascii=False).encode()
def wait(r,raw):
    for _ in range(100):
        result=r.submit(raw)
        if result['state'] not in ('queued','running'): return result
        time.sleep(.01)
    raise AssertionError('job unfinished')
class TestRunner(unittest.TestCase):
    def test_auth(self):
        raw=request(); key=bytes.fromhex('ab'*32); stamp='1777777777'; path='/v1/jobs'
        sig=hmac.new(key,('POST\n'+path+'\n'+stamp+'\n'+hashlib.sha256(raw).hexdigest()).encode(),hashlib.sha256).hexdigest()
        self.assertTrue(verify(key,path,stamp,sig,raw,int(stamp)))
        self.assertFalse(verify(key,path,stamp,sig,raw+b' ',int(stamp)))
        self.assertFalse(verify(key,path,stamp,sig,raw,int(stamp)+61))
        self.assertFalse(verify(key,'/v1/cancel',stamp,sig,raw,int(stamp)))
    def test_idempotent(self):
        calls=[]; r=Runner(':memory:',lambda job:calls.append(job) or 'yanıt')
        try:
            raw=request(); self.assertEqual(r.submit(raw)['state'],'queued')
            self.assertEqual(wait(r,raw)['text'],'yanıt');self.assertEqual(wait(r,raw)['text'],'yanıt')
            self.assertEqual(len(calls),1)
            with self.assertRaisesRegex(RuntimeError,'operation_conflict'):r.submit(request(prompt='another'))
        finally:r.close()
    def test_quota(self):
        calls=[]
        def run(job):calls.append(job);raise RuntimeError('quota_exhausted')
        r=Runner(':memory:',run)
        try:
            first=request();r.submit(first);self.assertEqual(wait(r,first)['code'],'quota_exhausted')
            self.assertEqual(r.submit(request('b'))['state'],'blocked');self.assertEqual(len(calls),1)
        finally:r.close()
    def test_cancel_queued(self):
        event=threading.Event(); started=threading.Event()
        def run(job):started.set();event.wait(2);return 'ok'
        r=Runner(':memory:',run)
        try:
            a=request(); b=request('b');r.submit(a);self.assertTrue(started.wait(1));r.submit(b)
            self.assertEqual(r.cancel(parse_job(b)['operation'])['state'],'cancelled')
            self.assertEqual(r.cancel(parse_job(a)['operation'])['state'],'running')
            event.set();self.assertEqual(wait(r,a)['state'],'completed')
        finally:event.set();r.close()
    def test_scope_and_policy(self):
        with self.assertRaises(RuntimeError):parse_job(request(role='writer'))
        with self.assertRaises(RuntimeError):parse_job(request(prompt='sk-'+'a'*30))
        with self.assertRaisesRegex(RuntimeError,'policy_unverified'):configured_cli({})
        with self.assertRaisesRegex(RuntimeError,'quota_unknown'):configured_cli({'freePersonalConfirmed':True,'isolatedHostConfirmed':True})
if __name__=='__main__':unittest.main()
