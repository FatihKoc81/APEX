import { test } from "node:test";
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import type { AddressInfo } from "node:net";
import express from "express";
import Database from "better-sqlite3";
import { createPlayAccess, ownerFromPlay } from "../src/playAccess.js";

// Actual synthetic 2x2 JPEG; never uses a user's screenshot. Provider call injected for reproducible local testing.
const image="/9j/4AAQSkZJRgABAQAAAQABAAD/2wBDAAoHBwgHBgoICAgLCgoLDhgQDg0NDh0VFhEYIx8lJCIfIiEmKzcvJik0KSEiMEExNDk7Pj4+JS5ESUM8SDc9Pjv/2wBDAQoLCw4NDhwQEBw7KCIoOzs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozs7Ozv/wAARCAACAAIDASIAAhEBAxEB/8QAFQABAQAAAAAAAAAAAAAAAAAAAAf/xAAUEAEAAAAAAAAAAAAAAAAAAAAA/8QAFAEBAAAAAAAAAAAAAAAAAAAAA//EABQRAQAAAAAAAAAAAAAAAAAAAAD/2gAMAwEAAhEDEQA/AJOAYT//2Q==";
test("public Play and reviewer have equal real request capabilities, without any legacy owner bridge", async () => {
    const dir=mkdtempSync(join(tmpdir(),"apex-public-scope-test-"));
    const code="V".repeat(43), reviewKey="gsk_fixture_review_not_a_real_credential", publicKey="gsk_fixture_public_not_a_real_credential";
    const claims=new Map<string,any>(), calls:{auth:string|null; body:any}[]=[];
    const guard=createPlayAccess({dbPath:join(dir,"play.db"),googleClientId:"123-fixture.apps.googleusercontent.com",ownerSub:"fixture-owner",publicOnly:true,key:Buffer.alloc(32),
        publicGroq:{providerKey:publicKey,model:"fixture-text",visionModel:"qwen/qwen3.8-27b"},
        review:{codeDigest:createHash("sha256").update(code).digest(),providerKey:reviewKey,model:"fixture-text",visionModel:"qwen/qwen3.8-27b"}},{
        async verify(token){return claims.get(token);},
        async modelFetch(_url,init){calls.push({auth:new Headers(init?.headers).get("Authorization"),body:JSON.parse(String(init?.body))});
            return Response.json({choices:[{message:{content:"Synthetic provider response"}}]});},
    });
    let legacy=0;
    const app=express(); app.use(guard.router); app.use((req,res)=>{legacy++;res.json({owner:!!ownerFromPlay(req)});});
    const server=app.listen(0,"127.0.0.1"); await new Promise<void>(r=>server.once("listening",r));
    const origin="http://127.0.0.1:"+(server.address() as AddressInfo).port;
    const req=(url:string,method="GET",body?:unknown,token?:string)=>fetch(origin+url,{method,headers:{...(token?{Authorization:"Bearer "+token}:{}),...(body!==undefined?{"Content-Type":"application/json"}:{})},...(body!==undefined?{body:JSON.stringify(body)}:{})});
    const signIn=async(sub:string,email:string)=>{
        const {nonce}=await (await req("/play/auth/challenge","POST",{})).json();
        const idToken="fixture-google-token-"+sub;
        claims.set(idToken,{sub,email,nonce,iss:"https://accounts.google.com",email_verified:true});
        const response=await req("/play/auth/google","POST",{idToken});assert.equal(response.status,200);return response.json();
    };
    try {
        const review=await (await req("/play/auth/review","POST",{code})).json();
        const owner=await signIn("fixture-owner","fatihkoc7@gmail.com");
        const member=await signIn("fixture-member","member@example.test");
        assert.deepEqual(review.capabilities,member.capabilities); assert.deepEqual(owner.capabilities,{...member.capabilities,ownerLinkEligible:true});
        assert.equal(owner.account.googleSubject,"fixture-owner");assert.equal(review.account.googleSubject,undefined);assert.equal(member.account.googleSubject,undefined);
        assert.deepEqual(member.capabilities,{legacyOwner:false,byokText:false,groqText:true,reviewVision:true});
        for (const a of [review,owner,member]) {
            assert.equal(a.account.role,"member");
            assert.deepEqual((await (await req("/play/auth/me","GET",undefined,a.token)).json()).capabilities,a.capabilities);
            assert.equal((await req("/tasks","POST",{},a.token)).status,403);
            assert.equal((await req("/play/providers/deepseek","PUT",{apiKey:"fixture-not-a-key"},a.token)).status,404);
        }
        assert.equal(legacy,0);
        const body={consent:true,spoken:"Describe the screen.",image};
        assert.equal((await req("/play/review/vision","POST",body)).status,401);
        assert.equal((await req("/play/review/vision","POST",{...body,consent:false},member.token)).status,400);
        const r=await req("/play/review/vision","POST",body,member.token), rr=await req("/play/review/vision","POST",body,review.token);
        assert.equal(r.status,200);assert.equal(rr.status,200); 
        const m=await r.json(), d=await rr.json();
        assert.equal(m.reply,d.reply);
        assert.equal(calls[0].auth,"Bearer "+publicKey);assert.equal(calls[1].auth,"Bearer "+reviewKey);
        assert.deepEqual(calls[0].body,calls[1].body);assert.equal(calls[0].body.tools,undefined);
        assert.equal((await req("/play/report","POST",{reportId:m.reportId,confirm:true},review.token)).status,404);
        assert.equal((await req("/play/report","POST",{reportId: m.reportId,confirm:true},member.token)).status,200);
        const text={provider:"groq",messages:[{role:"user",content:"Hello"}]};
        assert.equal((await req("/play/chat","POST",text,member.token)).status,200);
        assert.equal((await req("/play/chat","POST",text,review.token)).status,200);
        assert.equal(calls[2].auth,"Bearer "+publicKey);assert.equal(calls[3].auth,"Bearer "+reviewKey);
        assert.equal((await req("/play/auth/review/delete-account","POST",{confirm:true,code},review.token)).status,200);
        assert.equal((await req("/play/auth/me","GET",undefined,review.token)).status,401);
        const again=await (await req("/play/auth/review","POST",{code})).json();assert.notEqual(again.token,review.token);
        const nonce=(await (await req("/play/auth/challenge","POST",{purpose:"delete"})).json()).nonce;
        const deleteToken="fixture-google-token-for-delete";
        claims.set(deleteToken,{sub:"fixture-owner",email:"fatihkoc7@gmail.com",nonce,iss:"https://accounts.google.com",email_verified:true});
        assert.equal((await req("/play/auth/delete-account","POST",{confirm:true,idToken:deleteToken},owner.token)).status,200);
        assert.equal((await req("/play/auth/me","GET",undefined,owner.token)).status,401);
    } finally {
        server.closeAllConnections(); await new Promise<void>(done=>server.close(()=>done())); guard.close(); rmSync(dir,{recursive:true,force:true});
    }
});
