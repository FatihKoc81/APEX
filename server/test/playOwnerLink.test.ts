import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { AddressInfo } from "node:net";
import express from "express";
import Database from "better-sqlite3";
import { createPlayAccess } from "../src/playAccess.js";

test("exact Play owner link admission/read uses verified subject only; no legacy privilege; expiry and revocation fail closed", async()=>{
 const dir=mkdtempSync(join(tmpdir(),"apex-owner-link-fixture-")),dbPath=join(dir,"play.db"),code="Q".repeat(43);
 const ownerSub="fixture-owner",claims=new Map<string,any>();
 const guard=createPlayAccess({dbPath,googleClientId:"123-fixture.apps.googleusercontent.com",ownerSub,publicOnly:true,
   publicGroq:{model:"fixture-public-model",visionModel:"qwen/qwen3.8-27b",providerKey:"gsk_fixture_public_not_a_real_credential"},
   review:{model:"fixture-public-model",visionModel:"qwen/qwen3.8-27b",providerKey:"gsk_fixture_review_not_a_real_credential",codeDigest:createHash("sha256").update(code).digest()}},
  {verify:async token=>claims.get(token),modelFetch:async()=>{throw Error("no provider request in auth fixture");}});
 const app=express();app.use(guard.router);
 const server=app.listen(0,"127.0.0.1");await new Promise<void>(r=>server.once("listening",r));
 const origin="http://127.0.0.1:"+(server.address() as AddressInfo).port;
 const req=async(path:string,method="GET",body?:unknown,token?:string)=>{const r=await fetch(origin+path,{method,headers:{...(token?{Authorization:"Bearer "+token}:{}),...(body!==undefined?{"Content-Type":"application/json"}:{})},...(body!==undefined?{body:JSON.stringify(body)}:{})});return {status:r.status,cache:r.headers.get("cache-control"),body:await r.json() as any};};
 const login=async(sub:string,email:string)=>{
  const nonce=(await req("/play/auth/challenge","POST",{})).body.nonce,idToken="synthetic-"+sub+"-"+nonce;
  claims.set(idToken,{sub,email,nonce,iss:"https://accounts.google.com",email_verified:true,name:"Fixture"});
  const r=await req("/play/auth/google","POST",{idToken,googleSubject:ownerSub,role:"owner",ownerLinkEligible:true});assert.equal(r.status,200);return r.body;
 };
 try{
  const owner=await login(ownerSub,"owner@example.test"),member=await login("fixture-member","member@example.test"),lookalike=await login("fixture-other","fatihkoc7@gmail.com");
  const review=(await req("/play/auth/review","POST",{code})).body;
  for(const a of [member,lookalike,review]){
    assert.equal(a.account.role,"member");assert.equal(a.account.googleSubject,undefined);assert.equal(a.capabilities.ownerLinkEligible,undefined);
    assert.equal((await req("/play/owner-link/eligibility","GET",undefined,a.token)).status,404);
    assert.equal((await req("/play/owner-link/read","POST",{scope:"profile.read",googleSubject:ownerSub},a.token)).status,404);
    assert.equal((await req("/tasks","POST",{},a.token)).status,403);
  }
  assert.equal(owner.account.role,"member");assert.equal(owner.account.googleSubject,ownerSub);assert.equal(owner.capabilities.ownerLinkEligible,true);
  assert.equal(owner.capabilities.legacyOwner,false);assert.equal(owner.capabilities.byokText,false);
  assert.equal((await req("/tasks","POST",{},owner.token)).status,403);
  assert.equal((await req("/play/providers/deepseek","PUT",{apiKey:"fixture-not-a-key"},owner.token)).status,404);
  const current=await req("/play/auth/me","GET",undefined,owner.token);assert.equal(current.body.account.googleSubject,ownerSub);
  const eligible=await req("/play/owner-link/eligibility","GET",undefined,owner.token);
  assert.equal(eligible.status,200);assert.equal(eligible.cache,"no-store");assert.deepEqual(eligible.body,{eligible:true,googleSubject:ownerSub,privatePairingRequiresTestConsent:true});
  const profile=await req("/play/owner-link/read","POST",{scope:"profile.read"},owner.token);
  assert.equal(profile.status,200);assert.deepEqual(profile.body,{scope:"profile.read",displayName:"Fixture",playOwnerVerified:true,ftvNightOwner:true,privateWorkspaceConnected:false});
  for(const scope of ["team.read","connections.status.read","github.write","/owner-test/tasks"]){assert.equal((await req("/play/owner-link/read","POST",{scope},owner.token)).status,403);}
  assert.equal((await req("/play/owner-link/eligibility")).status,401);
  assert.equal((await req("/play/auth/logout","POST",{},owner.token)).status,200);
  assert.equal((await req("/play/owner-link/eligibility","GET",undefined,owner.token)).status,401);
  assert.equal((await req("/play/owner-link/read","POST",{scope:"profile.read"},owner.token)).status,401);
  const expired=await login(ownerSub,"owner@example.test");
  const db=new Database(dbPath);try{db.prepare("UPDATE play_sessions SET expires=1 WHERE hash=?").run(createHash("sha256").update(expired.token).digest("hex"));}finally{db.close();}
  assert.equal((await req("/play/owner-link/eligibility","GET",undefined,expired.token)).status,401);
  assert.equal((await req("/play/owner-link/read","POST",{scope:"profile.read"},expired.token)).status,401);
 }finally{guard.close();server.close();rmSync(dir,{recursive:true,force:true});}
});
