import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { AddressInfo } from "node:net";
import express from "express";
import { createPlayAccess, ownerFromPlay } from "../src/playAccess.js";

test("isolated review sessions use only capped configured real-provider protocol and cannot access Google/owner data", async () => {
  const dir=mkdtempSync(join(tmpdir(),"apex-review-test-"));
  const code="F".repeat(43), providerKey="gsk_fixture_fake_not_a_real_credential";
  const ownerSub="fixture-owner", claims=new Map<string,any>();
  const upstream:{url:string; body:any; auth:string|null}[]=[];
  const guard=createPlayAccess({dbPath:join(dir,"play.db"),key:Buffer.alloc(32,9),
    googleClientId:"12345-fixture.apps.googleusercontent.com",ownerSub,
    review:{codeDigest:createHash("sha256").update(code).digest(),providerKey,model:"fixture-groq-model"}},{
    async verify(idToken){const item=claims.get(idToken);if(!item)throw Error("invalid");return item;},
    modelFetch:async(url,init)=>{
      upstream.push({url:String(url),body:JSON.parse(String(init?.body)),auth:new Headers(init?.headers).get("authorization")});
      return Response.json({choices:[{message:{content:"Fixture provider response"}}]});
    },
  });
  let bridgeCalls=0;
  const app=express(); app.use(guard.router); app.use((req,res)=>{bridgeCalls++;res.json({owner:!!ownerFromPlay(req)});});
  const server=app.listen(0,"127.0.0.1"); await new Promise<void>(r=>server.once("listening",r));
  const origin="http://127.0.0.1:"+(server.address() as AddressInfo).port;
  const req=(path:string,method="GET",body?:unknown,token?:string)=>fetch(origin+path,{method,
    headers:{...(token?{Authorization:"Bearer "+token}:{}),...(body!==undefined?{"Content-Type":"application/json"}:{})},
    ...(body!==undefined?{body:JSON.stringify(body)}:{})});
  async function google(sub:string,email:string) {
    const {nonce}=await (await req("/play/auth/challenge","POST",{})).json();
    const idToken="test-fixture-token-"+(claims.size+10);
    claims.set(idToken,{sub,email,nonce,iss:"https://accounts.google.com",email_verified:true});
    return req("/play/auth/google","POST",{idToken});
  }
  try {
    assert.deepEqual(await (await req("/play/auth/options")).json(),{reviewAccess:true});
    assert.equal((await req("/play/auth/review","POST",{code:"X".repeat(43),role:"owner"})).status,401);
    assert.equal((await google("review:google-play","user@example.test")).status,401);
    const review=await (await req("/play/auth/review","POST",{code,role:"owner",sub:ownerSub})).json();
    assert.deepEqual(review.account,{role:"member",review:true,displayName:"Play Review"});
    assert.deepEqual(review.capabilities,{legacyOwner:false,byokText:true});
    assert.equal(review.expiresIn,3600);
    const rider=review.token;
    const r2=await (await req("/play/auth/review","POST",{code})).json();
    assert.notEqual(r2.token,rider);
    assert.equal((await (await req("/play/auth/me","GET",undefined,rider)).json()).account.review,true);
    assert.equal((await req("/tasks","POST",{},rider)).status,403);
    assert.equal((await req("/providers","GET",undefined,rider)).status,403);
    assert.equal((await req("/play/providers/deepseek","PUT",{apiKey:"fixture-value"},rider)).status,403);
    assert.equal((await req("/play/providers/review-groq","DELETE",undefined,rider)).status,403);
    assert.equal(bridgeCalls,0);
    const reviewProviders=await (await req("/play/providers","GET",undefined,rider)).json();
    assert.deepEqual(reviewProviders.providers.map((x:any)=>[x.id,x.configured]),[["review-groq",true]]);
    assert.equal(JSON.stringify(reviewProviders).includes(providerKey),false);
    const member=await (await google("fixture-member","user@example.test")).json();
    assert.equal((await req("/play/chat","POST",{provider:"review-groq",messages:[{role:"user",content:"fixture"}]},member.token)).status,400);
    const owner=await (await google(ownerSub,"fatihkoc7@gmail.com")).json();
    assert.equal(owner.account.role,"owner");
    const input={provider:"review-groq",messages:[{role:"user",content:"Fixture"}],model:"ignored",key:"ignored"};
    for(let i=0;i<12;i++)assert.equal((await req("/play/chat","POST",input,rider)).status,200);
    assert.equal((await req("/play/chat","POST",input,r2.token)).status,429,"quota shared only by reviewer identities");
    assert.equal(upstream.length,12);
    assert.deepEqual(upstream[0],{url:"https://api.groq.com/openai/v1/chat/completions",auth:"Bearer "+providerKey,
      body:{model:"fixture-groq-model",max_tokens:256,stream:false,messages:[{role:"user",content:"Fixture"}]}});
    assert.equal((await req("/play/auth/logout","POST",{},rider)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,rider)).status,401);
    assert.equal((await req("/play/auth/me","GET",undefined,member.token)).status,200);
    const del="/play/auth/review/delete-account";
    assert.equal((await req(del,"POST",{code,confirm:true},owner.token)).status,403);
    assert.equal((await req(del,"POST",{code,confirm:true},member.token)).status,403);
    assert.equal((await req(del,"POST",{code:"X".repeat(43),confirm:true},r2.token)).status,401);
    assert.equal((await req(del,"POST",{code,confirm:true},r2.token)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,r2.token)).status,401);
    assert.equal((await req("/play/auth/me","GET",undefined,member.token)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,owner.token)).status,200);
    assert.equal((await req("/play/auth/review","POST",{code})).status,200,"review credential survives account deletion");
    for(let i=0;i<4;i++)await req("/play/auth/review","POST",{code:"X".repeat(43)});
    assert.equal((await req("/play/auth/review","POST",{code})).status,429);
  } finally { await new Promise<void>(done=>server.close(()=>done()));guard.close();rmSync(dir,{force:true,recursive:true}); }
});
