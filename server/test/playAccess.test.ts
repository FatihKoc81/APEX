import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { AddressInfo } from "node:net";
import express from "express";
import Database from "better-sqlite3";
import { createPlayAccess, ownerFromPlay } from "../src/playAccess.js";

test("Play auth blocks all legacy, paid and connector paths for members; BYOK remains isolated", async () => {
  const dir=mkdtempSync(join(tmpdir(),"apex-play-test-"));
  const dbPath=join(dir,"play.db");
  const aud="123456-synthetic.apps.googleusercontent.com";
  const ownerSub="synthetic-owner";
  type Claim={nonce:string;sub:string;email:string;iss:string;email_verified:boolean;name?:string};
  const claims=new Map<string,Claim>();
  const calls:{url:string;key:string|null;redirect:unknown;body:any}[]=[];
  const guard=createPlayAccess({dbPath,key:Buffer.alloc(32,99),googleClientId:aud,ownerSub},{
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
    assert.deepEqual(a.body.account,{role:"member",displayName:"Verified User"});
    assert.deepEqual((await (await request("/play/auth/me","GET",A)).json()).account,a.body.account);
    assert.equal(spoof.body.account.role,"member");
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
    assert.deepEqual(providers.map((p:any)=>[p.id,p.configured]),[["deepseek",false],["kimi",false]]);
    const input={provider:"deepseek",messages:[{role:"user",content:"Fixture",ignored:"do not pass"}],origin:"https://evil.invalid/"};
    assert.equal((await request("/play/chat","POST",A,input)).status,409);
    assert.equal(calls.length,0);
    assert.equal((await request("/play/providers/deepseek","PUT",A,{apiKey:"synthetic-key-tenant-a"})).status,200);
    assert.equal((await request("/play/providers/deepseek","PUT",B,{apiKey:"synthetic-key-tenant-b"})).status,200);
    assert.equal((await request("/play/providers/kimi","PUT",B,{apiKey:"synthetic-key-tenant-kimi"})).status,200);
    assert.equal((await request("/play/providers/custom","PUT",B,{apiKey:"synthetic-key"})).status,400);
    assert.equal((await request("/play/chat","POST",A,input)).status,200);
    assert.equal((await request("/play/chat","POST",B,input)).status,200);
    assert.equal((await request("/play/chat","POST",A,{...input,provider:"kimi"})).status,409);
    assert.equal((await request("/play/chat","POST",B,{...input,provider:"kimi"})).status,200);
    assert.deepEqual(calls.map(x=>[x.url,x.key,x.redirect]),[
      ["https://api.deepseek.com/v1/chat/completions","Bearer synthetic-key-tenant-a","error"],
      ["https://api.deepseek.com/v1/chat/completions","Bearer synthetic-key-tenant-b","error"],
      ["https://api.moonshot.ai/v1/chat/completions","Bearer synthetic-key-tenant-kimi","error"],
    ]);
    assert.deepEqual(calls[0].body.messages,[{role:"user",content:"Fixture"}]);
    const db=new Database(dbPath);
    assert.doesNotMatch(JSON.stringify(db.prepare("SELECT * FROM play_provider_keys").all()),/synthetic-key-tenant/);
    db.prepare("UPDATE play_provider_keys SET sealed=(SELECT sealed FROM play_provider_keys WHERE sub=? AND provider=?) WHERE sub=? AND provider=?")
      .run("tenant-second","deepseek","tenant-first","deepseek");
    db.close();
    assert.equal((await request("/play/chat","POST",A,input)).status,502);
    assert.equal(calls.length,3);
    assert.equal((await request("/play/providers/deepseek","DELETE",A)).status,200);
    assert.equal((await request("/play/chat","POST",A,input)).status,409);
    assert.equal((await request("/play/auth/logout","POST",B)).status,200);
    assert.equal((await request("/play/providers","GET",B)).status,401);
  }finally{
    await new Promise<void>(r=>srv.close(()=>r()));
    guard.close();
    rmSync(dir,{recursive:true,force:true});
  }
});
