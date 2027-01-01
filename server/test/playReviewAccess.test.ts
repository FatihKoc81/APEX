import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { AddressInfo } from "node:net";
import express from "express";
import Database from "better-sqlite3";
import { createPlayAccess, ownerFromPlay } from "../src/playAccess.js";

test("public and isolated review get identical free Groq, independent credentials and quota", async () => {
  const dir=mkdtempSync(join(tmpdir(),"apex-review-test-"));
  const code="F".repeat(43), providerKey="gsk_fixture_fake_not_a_real_credential";
  const publicKey="gsk_fixture_public_distinct_fake_secret";
  const ownerSub="fixture-owner", claims=new Map<string,any>();
  const upstream:{url:string; body:any; auth:string|null}[]=[];
  const guard=createPlayAccess({dbPath:join(dir,"play.db"),key:Buffer.alloc(32,9),
    googleClientId:"12345-fixture.apps.googleusercontent.com",ownerSub,publicGroq:{providerKey:publicKey,model:"fixture-groq-model"},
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
    assert.equal(review.account.googleSubject,undefined);
    assert.deepEqual(review.capabilities,{legacyOwner:false,byokText:false,groqText:true});
    assert.equal(review.expiresIn,3600);
    const rider=review.token;
    const r2=await (await req("/play/auth/review","POST",{code})).json();
    assert.notEqual(r2.token,rider);
    assert.equal((await (await req("/play/auth/me","GET",undefined,rider)).json()).account.review,true);
    assert.equal((await req("/tasks","POST",{},rider)).status,403);
    assert.equal((await req("/providers","GET",undefined,rider)).status,403);
    assert.equal((await req("/play/providers/groq","DELETE",undefined,rider)).status,404);
    assert.equal(bridgeCalls,0);
    const reviewProviders=await (await req("/play/providers","GET",undefined,rider)).json();
    assert.deepEqual(reviewProviders.providers.map((x:any)=>[x.id,x.configured]),[["groq",true]]);
    assert.equal(JSON.stringify(reviewProviders).includes(providerKey),false);
    const member=await (await google("fixture-member","user@example.test")).json();
    assert.deepEqual(await (await req("/play/providers","GET",undefined,member.token)).json(),reviewProviders);
    const owner=await (await google(ownerSub,"fatihkoc7@gmail.com")).json();
    assert.equal(owner.account.role,"owner");
    const input={provider:"groq",messages:[{role:"user",content:"Fixture"}],model:"ignored",key:"ignored"};
    assert.equal((await req("/play/providers/deepseek","PUT",{apiKey:"fixture-not-a-key"},rider)).status,404);
    assert.equal((await req("/play/providers/deepseek","PUT",{apiKey:"fixture-not-a-key"},member.token)).status,404);
    assert.equal((await req("/play/chat","POST",{...input,provider:"deepseek"},rider)).status,400);
    assert.equal((await req("/play/chat","POST",{...input,provider:"kimi"},member.token)).status,400);
    const chat=(token:string)=>req("/play/chat","POST",input,token);
    for(let i=0;i<4;i++)assert.equal((await chat(member.token)).status,200);
    assert.equal((await chat(member.token)).status,429,"public global minute cap");
    for(let i=0;i<6;i++)assert.equal((await chat(rider)).status,200);
    assert.equal((await chat(rider)).status,429,"per-reviewer account cap");
    const firstReviewReply=await chat(r2.token);
    assert.equal(firstReviewReply.status,200);
    const {reportId}=await firstReviewReply.json();
    assert.equal((await req("/play/report","POST",{reportId,confirm:true},rider)).status,404);
    assert.equal((await req("/play/report","POST",{reportId,confirm:true},r2.token)).status,200);
    for(let i=1;i<6;i++)assert.equal((await chat(r2.token)).status,200);
    const r3=await (await req("/play/auth/review","POST",{code})).json();
    assert.equal((await chat(r3.token)).status,429,"global review quota separate from public");
    assert.equal(upstream.length,16);
    assert.deepEqual(upstream[0],{url:"https://api.groq.com/openai/v1/chat/completions",auth:"Bearer "+publicKey,
      body:{model:"fixture-groq-model",max_tokens:256,stream:false,messages:[{role:"user",content:"Fixture"}]}});
    assert.deepEqual(upstream[4],{...upstream[0],auth:"Bearer "+providerKey});
    assert.equal((await req("/play/auth/logout","POST",{},rider)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,rider)).status,401);
    assert.equal((await req("/play/auth/me","GET",undefined,member.token)).status,200);
    const del="/play/auth/review/delete-account";
    assert.equal((await req(del,"POST",{code,confirm:true},owner.token)).status,403);
    assert.equal((await req(del,"POST",{code,confirm:true},member.token)).status,403);
    assert.equal((await req(del,"POST",{code:"X".repeat(43),confirm:true},r2.token)).status,401);
    const reports=new Database(join(dir,"play.db"),{readonly:true});
    assert.deepEqual(reports.prepare("SELECT text FROM play_content_reports").all(),[{text:"Fixture provider response"}]);
    assert.equal((await req(del,"POST",{code,confirm:true},r2.token)).status,200);
    assert.deepEqual(reports.prepare("SELECT text FROM play_content_reports").all(),[]);
    reports.close();
    assert.equal((await req("/play/auth/me","GET",undefined,r2.token)).status,401);
    assert.equal((await req("/play/auth/me","GET",undefined,member.token)).status,200);
    assert.equal((await req("/play/auth/me","GET",undefined,owner.token)).status,200);
    const freshResponse=await req("/play/auth/review","POST",{code});
    assert.equal(freshResponse.status,200,"review credential survives account deletion");
    const fresh=await freshResponse.json();
    assert.deepEqual(await (await req("/play/providers","GET",undefined,fresh.token)).json(),reviewProviders);
    assert.equal((await chat(r2.token)).status,401);
    for(let i=0;i<4;i++)await req("/play/auth/review","POST",{code:"X".repeat(43)});
    assert.equal((await req("/play/auth/review","POST",{code})).status,429);
  } finally { await new Promise<void>(done=>server.close(()=>done()));guard.close();rmSync(dir,{force:true,recursive:true}); }
});
