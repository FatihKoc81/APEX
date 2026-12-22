import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { AddressInfo } from "node:net";
import express from "express";
import { createPlayAccess, ownerFromPlay } from "../src/playAccess.js";

test("review sessions isolate BYOK, cap the free provider, and cannot access Google/owner data", async () => {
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
    assert.equal((await req("/play/providers/review-groq","DELETE",undefined,rider)).status,403);
    assert.equal(bridgeCalls,0);
    const reviewProviders=await (await req("/play/providers","GET",undefined,rider)).json();
    assert.deepEqual(reviewProviders.providers.map((x:any)=>[x.id,x.configured]),[["review-groq",true],["deepseek",false],["kimi",false]]);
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
    const deepseek="/play/providers/deepseek", kimi="/play/providers/kimi";
    const byokChat=(provider:string,token:string)=>req("/play/chat","POST",{...input,provider},token);
    assert.equal((await req(deepseek,"PUT",{apiKey:"fixture-review-key-one"},rider)).status,200);
    assert.equal((await req(deepseek,"PUT",{apiKey:"fixture-review-key-two"},rider)).status,200);
    assert.equal((await req(kimi,"PUT",{apiKey:"fixture-review-key-three"},r2.token)).status,200);
    const list1=await (await req("/play/providers","GET",undefined,rider)).json();
    const list2=await (await req("/play/providers","GET",undefined,r2.token)).json();
    assert.deepEqual(list1.providers.map((x:any)=>[x.id,x.configured]),[["review-groq",true],["deepseek",true],["kimi",false]]);
    assert.deepEqual(list2.providers.map((x:any)=>[x.id,x.configured]),[["review-groq",true],["deepseek",false],["kimi",true]]);
    assert.equal(JSON.stringify([list1,list2]).includes("fixture-review-key"),false);
    assert.equal((await byokChat("deepseek",r2.token)).status,409);
    assert.equal((await byokChat("deepseek",member.token)).status,409);
    assert.equal((await byokChat("deepseek",rider)).status,200);
    assert.equal(upstream.at(-1)?.auth,"Bearer fixture-review-key-two");
    assert.equal(upstream.at(-1)?.url,"https://api.deepseek.com/v1/chat/completions");
    assert.equal((await byokChat("kimi",r2.token)).status,200);
    assert.equal(upstream.at(-1)?.auth,"Bearer fixture-review-key-three");
    assert.equal(upstream.at(-1)?.url,"https://api.moonshot.ai/v1/chat/completions");
    assert.equal((await req(deepseek,"DELETE",undefined,rider)).status,200);
    assert.equal((await byokChat("deepseek",rider)).status,409);
    assert.equal((await req(deepseek,"PUT",{apiKey:"fixture-key-before-logout"},rider)).status,200);
    assert.equal((await req("/play/auth/logout","POST",{},rider)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,rider)).status,401);
    assert.equal((await byokChat("deepseek",rider)).status,401);
    assert.equal((await byokChat("kimi",r2.token)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,member.token)).status,200);
    const del="/play/auth/review/delete-account";
    assert.equal((await req(del,"POST",{code,confirm:true},owner.token)).status,403);
    assert.equal((await req(del,"POST",{code,confirm:true},member.token)).status,403);
    assert.equal((await req(del,"POST",{code:"X".repeat(43),confirm:true},r2.token)).status,401);
    assert.equal((await req(del,"POST",{code,confirm:true},r2.token)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,r2.token)).status,401);
    assert.equal((await req("/play/auth/me","GET",undefined,member.token)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,owner.token)).status,200);
    const freshResponse=await req("/play/auth/review","POST",{code});
    assert.equal(freshResponse.status,200,"review credential survives account deletion");
    const fresh=await freshResponse.json();
    assert.equal((await byokChat("kimi",fresh.token)).status,409);
    assert.equal((await byokChat("deepseek",fresh.token)).status,409);
    assert.equal((await byokChat("kimi",r2.token)).status,401);
    for(let i=0;i<4;i++)await req("/play/auth/review","POST",{code:"X".repeat(43)});
    assert.equal((await req("/play/auth/review","POST",{code})).status,429);
  } finally { await new Promise<void>(done=>server.close(()=>done()));guard.close();rmSync(dir,{force:true,recursive:true}); }
});
