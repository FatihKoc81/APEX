import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { AddressInfo } from "node:net";
import express from "express";
import Database from "better-sqlite3";
import { createPlayAccess, ownerFromPlay } from "../src/playAccess.js";

test("Public Play sees only free Groq; verified owner BYOK and private routes stay isolated", async () => {
  const dir=mkdtempSync(join(tmpdir(),"apex-play-test-"));
  const dbPath=join(dir,"play.db");
  const aud="123456-synthetic.apps.googleusercontent.com";
  const ownerSub="synthetic-owner";
  type Claim={nonce:string;sub:string;email:string;iss:string;email_verified:boolean;name?:string};
  const claims=new Map<string,Claim>();
  const calls:{url:string;key:string|null;redirect:unknown;body:any}[]=[];
  const publicKey="gsk_fixture_public_never_real_secret";
  const guard=createPlayAccess({dbPath,key:Buffer.alloc(32,99),publicGroq:{providerKey:publicKey,model:"fixture-free-model"},googleClientId:aud,ownerSub},{
    verify:async(token, audience)=>{
      assert.equal(audience,aud);
      const payload=claims.get(token);
      if(!payload) throw Error("rejected by issuer");
      return payload;
    },
    modelFetch:async(url, init)=>{
      calls.push({url:String(url),key:new Headers(init?.headers).get("Authorization"),redirect:init?.redirect,body:JSON.parse(String(init?.body))});
      return new Response(JSON.stringify({choices:[{message:{content:"Fixture answer"}}]}));
    },
  });
  const app=express();
  let legacyCalls=0;
  app.use(guard.router);
  app.use((req,res)=>{++legacyCalls;res.json({owner:!!ownerFromPlay(req)});});
  const srv=app.listen(0,"127.0.0.1");
  await new Promise<void>(r=>srv.once("listening",r));
  const origin="http://127.0.0.1:"+(srv.address() as AddressInfo).port;
  const request=(route:string,method="GET",token?:string,body?:unknown)=>fetch(origin+route,{
    method,headers:{...(token?{Authorization:"Bearer "+token}:{}),...(body===undefined?{}:{"Content-Type":"application/json"})},
    body:body===undefined?undefined:JSON.stringify(body),
  });
  async function login(sub:string,email="member@example.test",extra:Partial<Claim>={}){
    const {nonce}=await (await request("/play/auth/challenge","POST")).json();
    const idToken="synthetic-token-"+claims.size;
    claims.set(idToken,{sub,email,nonce,iss:"https://accounts.google.com",email_verified:true,...extra});
    const response=await request("/play/auth/google","POST",undefined,{idToken,email:"fatihkoc7@gmail.com",role:"owner",displayName:"spoofed"});
    return {idToken,response,body:await response.json()};
  }
  try{
    assert.deepEqual(await (await request("/health")).json(),{ok:true,service:"APEX Play"});
    assert.equal((await request("/providers","GET","apx1.legacyToken")).status,401);
    assert.equal((await request("/play/auth/google","POST",undefined,{idToken:"bad-signature-token"})).status,401);
    assert.equal((await login("tenant-bad","bad@example.test",{iss:"https://bad.invalid"})).response.status,401);
    assert.equal((await login(ownerSub,"fatihkoc7@gmail.com",{email_verified:false})).response.status,401);
    const a=await login("tenant-first","one@example.test",{name:"Verified User"});
    const b=await login("tenant-second");
    const spoof=await login("wrong-google-sub","fatihkoc7@gmail.com");
    const owner=await login(ownerSub,"fatihkoc7@gmail.com");
    const A=a.body.token,B=b.body.token,O=owner.body.token;
    assert.deepEqual(a.body.account,{role:"member",googleSubject:"tenant-first",displayName:"Verified User"});
    assert.deepEqual((await (await request("/play/auth/me","GET",A)).json()).account,a.body.account);
    assert.equal(spoof.body.account.role,"member");
    assert.equal(spoof.body.account.googleSubject,"wrong-google-sub");
    assert.equal(b.body.account.googleSubject,"tenant-second");
    assert.equal((await (await request("/play/auth/me","GET",B)).json()).account.googleSubject,"tenant-second");
    assert.equal(owner.body.account.googleSubject,undefined);
    assert.equal(owner.body.account.role,"owner");
    assert.equal((await request("/play/auth/google","POST",undefined,{idToken:a.idToken})).status,401);
    const privatePaths=[["/providers","GET"],["/providers/test","POST"],["/chat","POST"],["/transcribe","POST"],["/voice/tts","POST"],["/voice/clone/train","POST"],["/livedub/segment","POST"],["/dub/voice/key/speak","POST"],["/video","POST"],["/video/autopilot","POST"],["/tasks","POST"],["/tasks/some","GET"],["/tasks/some/merge","POST"],["/actions","GET"],["/connectors","GET"],["/auth/github/callback","GET"],["/auth/enroll","POST"],["/apk/key","GET"],["/phone/latest","GET"],["/admin/providers/test","POST"],["/%63hat","POST"]];
    for(const [path,method] of privatePaths){
      assert.equal((await request(path,method,A)).status,403,path);
      assert.equal((await request(path,method)).status,401,path);
    }
    assert.equal(legacyCalls,0);
    assert.equal((await request("/auth/enroll","POST",O)).status,404);
    assert.equal((await request("/auth/github/callback","GET",O)).status,404);
    assert.equal((await request("/admin/providers/test","POST",O)).status,404);
    assert.deepEqual(await (await request("/providers","GET",O)).json(),{owner:true});
    const providers=(await (await request("/play/providers","GET",A)).json()).providers;
    assert.deepEqual(providers.map((p:any)=>[p.id,p.configured]),[["groq",true]]);
    assert.equal(JSON.stringify(providers).includes(publicKey),false);
    const input={provider:"groq",messages:[{role:"user",content:"Fixture",ignored:"do not pass"}],origin:"https://unused.invalid/"};
    assert.equal((await request("/play/chat","POST",A,{...input,provider:"deepseek"})).status,400);
    assert.equal((await request("/play/chat","POST",B,{...input,provider:"kimi"})).status,400);
    assert.equal((await request("/play/providers/deepseek","PUT",A,{apiKey:"synthetic-key-tenant-a"})).status,404);
    assert.equal((await request("/play/providers/deepseek","DELETE",B)).status,404);
    assert.equal((await request("/play/chat","POST",A,input)).status,200);
    assert.equal((await request("/play/chat","POST",B,input)).status,200);
    const ownerProviders=(await (await request("/play/providers","GET",O)).json()).providers;
    assert.deepEqual(ownerProviders.map((p:any)=>[p.id,p.configured]),[["groq",true],["deepseek",false],["kimi",false]]);
    assert.equal((await request("/play/providers/deepseek","PUT",O,{apiKey:"synthetic-key-owner-extension"})).status,200);
    assert.equal((await request("/play/chat","POST",O,{...input,provider:"deepseek"})).status,200);
    assert.deepEqual(calls.map(x=>[x.url,x.key,x.redirect]),[
      ["https://api.groq.com/openai/v1/chat/completions", "Bearer "+publicKey, "error"],
      ["https://api.groq.com/openai/v1/chat/completions", "Bearer "+publicKey, "error"],
      ["https://api.deepseek.com/v1/chat/completions","Bearer synthetic-key-owner-extension","error"],
    ]);
    assert.deepEqual(calls[0].body.messages,[{role:"user",content:"Fixture"}]);
    const db=new Database(dbPath);
    assert.doesNotMatch(JSON.stringify(db.prepare("SELECT * FROM play_provider_keys").all()),/synthetic-key-owner/);
    db.close();
    assert.equal((await request("/play/providers/deepseek","DELETE",O)).status,200);
    assert.equal((await request("/play/chat","POST",O,{...input,provider:"deepseek"})).status,409);
    assert.equal((await request("/play/auth/logout","POST",B)).status,200);
    assert.equal((await request("/play/providers","GET",B)).status,401);
  }finally{
    await new Promise<void>(r=>srv.close(()=>r()));
    guard.close();
    rmSync(dir,{recursive:true,force:true});
  }
});

test("150 parallel test identities sign in and never see owner models", async () => {
  const dir = mkdtempSync(join(tmpdir(), "apex-play-load-"));
  const dbPath = join(dir, "play.db");
  const aud = "123456-synthetic.apps.googleusercontent.com";
  const ownerSub = "synthetic-owner";
  const claims = new Map<string, { sub:string; nonce:string; email:string; email_verified:boolean; iss:string }>();
  let paidCalls = 0;
  const guard = createPlayAccess({dbPath,key:Buffer.alloc(32,99),googleClientId:aud,ownerSub},{
    verify: async (token, audience) => {
      assert.equal(audience,aud);
      return claims.get(token) ?? null;
    },
    modelFetch: async () => {
      paidCalls++;
      throw Error("External calls disabled for this test");
    },
  });
  const app = express();
  app.set("trust proxy",1);
  app.use(guard.router);
  app.get("/providers", (req,res) => res.json({owner:!!ownerFromPlay(req)}));
  const srv=app.listen(0,"127.0.0.1");
  await new Promise<void>(resolve=>srv.once("listening",resolve));
  const origin="http://127.0.0.1:"+(srv.address() as AddressInfo).port;
  async function account(i:number, owner=false) {
    const ip = "192.0.2."+(i+1);
    const headers={"X-Forwarded-For":ip,"Content-Type":"application/json"};
    const challenge=await fetch(origin+"/play/auth/challenge",{method:"POST",headers});
    assert.equal(challenge.status,200);
    const idToken="synthetic-load-token-"+i;
    claims.set(idToken,{nonce:(await challenge.json()).nonce,sub:owner?ownerSub:"load-member-"+i,
      email:owner?"fatihkoc7@gmail.com":"test-"+i+"@example.test",email_verified:true,iss:"https://accounts.google.com"});
    const signin=await fetch(origin+"/play/auth/google",{method:"POST",headers,body:JSON.stringify({idToken})});
    assert.equal(signin.status,200);
    const {account,token,capabilities}=await signin.json();
    assert.equal(account.role,owner?"owner":"member");
    assert.equal(capabilities.byokText,owner);
    assert.equal(capabilities.groqText,true);
    const authenticated={...headers,Authorization:"Bearer "+token};
    const ready=await fetch(origin+"/play/providers",{headers:authenticated});
    assert.equal(ready.status,200);
    assert.equal((await ready.json()).providers.filter((p:{configured:boolean})=>p.configured).length,0);
    const ownerApi=await fetch(origin+"/providers",{headers:authenticated});
    assert.equal(ownerApi.status,owner?200:403);
  }
  try {
    await Promise.all(Array.from({length:150},(_,i)=>account(i)));
    await account(150,true);
    assert.equal(paidCalls,0);
  } finally {
    srv.closeAllConnections();
    await new Promise<void>(resolve=>srv.close(()=>resolve()));
    guard.close();
    rmSync(dir,{recursive:true,force:true});
  }
});

test("explicit bootstrap reveals only the verified owner's own subject and grants no privileges", async () => {
  const dir=mkdtempSync(join(tmpdir(),"apex-play-owner-"));
  const config={dbPath:join(dir,"play.db"),key:Buffer.alloc(32,37),googleClientId:"123-synthetic.apps.googleusercontent.com"};
  assert.throws(()=>createPlayAccess({...config,ownerSub:""}),/configuration incomplete/);
  assert.throws(()=>createPlayAccess({...config,ownerSub:"owner-verified",ownerBootstrap:true}),/configuration incomplete/);
  let claims={iss:"https://accounts.google.com",nonce:"",sub:"owner-verified",email:"fatihkoc7@gmail.com",email_verified:true};
  const access=createPlayAccess({...config,ownerSub:"",ownerBootstrap:true},{
    verify:async ()=>claims,modelFetch:async()=>{throw Error("unexpected model request");},
  });
  const app=express();
  app.use(access.router);
  app.use((_req,res)=>res.sendStatus(500));
  const srv=app.listen(0,"127.0.0.1");
  await new Promise<void>(r=>srv.once("listening",r));
  const base="http://127.0.0.1:"+(srv.address() as AddressInfo).port;
  const post=(path:string,body:unknown)=>fetch(base+path,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});
  async function signIn(email:string, verified:boolean) {
    const {nonce}=await (await post("/play/auth/challenge",{})).json();
    claims={...claims,nonce,email,email_verified:verified};
    return post("/play/auth/google",{idToken:"synthetic-proof",role:"owner",email:"fatihkoc7@gmail.com"});
  }
  try {
    const owner=await (await signIn("fatihkoc7@gmail.com",true)).json();
    assert.equal(owner.ownerEnrollmentSubject,"owner-verified");
    assert.equal(owner.account.role,"member");
    assert.equal((await fetch(base+"/providers",{headers:{Authorization:"Bearer "+owner.token}})).status,403);
    const member=await (await signIn("member@example.test",true)).json();
    assert.equal(member.ownerEnrollmentSubject,undefined);
    assert.equal((await signIn("fatihkoc7@gmail.com",false)).status,401);
  } finally {
    await new Promise<void>(r=>srv.close(()=>r()));
    rmSync(dir,{recursive:true,force:true});
  }
});
