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
test("reviewer-only consented screenshot uses the dedicated vision route, never owner or external tools", async () => {
    const dir=mkdtempSync(join(tmpdir(),"apex-review-vision-test-"));
    const code="V".repeat(43), providerKey="gsk_fixture_review_not_a_real_credential";
    const claims=new Map<string,any>(), calls:{url:string; auth:string|null; body:any}[]=[];
    const guard=createPlayAccess({dbPath:join(dir,"play.db"),googleClientId:"123-fixture.apps.googleusercontent.com",ownerSub:"fixture-owner",
        review:{codeDigest:createHash("sha256").update(code).digest(),providerKey,model:"fixture-text",visionModel:"qwen/qwen3.8-27b"}},{
        async verify(token){return claims.get(token);},
        async modelFetch(url,init){calls.push({url:String(url),auth:new Headers(init?.headers).get("Authorization"),body:JSON.parse(String(init?.body))});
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
        const login=await req("/play/auth/review","POST",{code,role:"owner"}); assert.equal(login.status,200);
        const review=await login.json(); assert.match(review.token,/^apxreview1\./);
        assert.deepEqual(review.capabilities,{legacyOwner:false,byokText:false,groqText:true,reviewVision:true});
        assert.equal(review.account.role,"member");
        assert.equal((await (await req("/play/auth/me","GET",undefined,review.token)).json()).capabilities.reviewVision,true);
        const member=await signIn("fixture-member","member@example.test");
        const owner=await signIn("fixture-owner","fatihkoc7@gmail.com");
        assert.match(member.token,/^apxplay1\./); assert.match(owner.token,/^apxplay1\./);
        assert.equal(member.capabilities.reviewVision,undefined);assert.equal(owner.capabilities.reviewVision,undefined);
        assert.equal((await req("/play/auth/me","GET",undefined,review.token.replace("apxreview1","apxplay1"))).status,401);
        assert.equal((await req("/play/auth/me","GET",undefined,owner.token.replace("apxplay1","apxreview1"))).status,401);
        assert.equal((await req("/play/auth/me","GET",undefined,review.token.replace("apxreview1","APXREVIEW1"))).status,401);
        const body={consent:true,spoken:"Describe the screen.",image};
        assert.equal((await req("/play/review/vision","POST",body)).status,401);
        for(const t of [member.token,owner.token])assert.equal((await req("/play/review/vision","POST",body,t)).status,403);
        for(const invalid of [{...body,consent:false},{...body,image:"https://example.test/a.jpg"},{...body,image:"AAAA"},{...body,spoken:" "},{...body,spoken:"x".repeat(1201)}])
            assert.equal((await req("/play/review/vision","POST",invalid,review.token)).status,400);
        assert.equal(calls.length,0);
        const result=await req("/play/review/vision","POST",body,review.token); assert.equal(result.status,200);
        const report=await result.json(); assert.equal(report.reply,"Synthetic provider response"); assert.match(report.reportId,/^[A-Za-z0-9_-]{43}$/);
        assert.equal(calls.length,1); assert.equal(calls[0].url,"https://api.groq.com/openai/v1/chat/completions");
        assert.equal(calls[0].auth,"Bearer "+providerKey); assert.equal(calls[0].body.model,"qwen/qwen3.8-27b");
        assert.equal(calls[0].body.messages[1].content[1].image_url.url,"data:image/jpeg;base64,"+image);
        assert.equal(calls[0].body.tools,undefined);
        assert.equal((await req("/play/report","POST",{reportId:report.reportId,confirm:true},member.token)).status,404);
        assert.equal((await req("/play/report","POST",{reportId:report.reportId,confirm:true},owner.token)).status,404);
        assert.equal((await req("/play/report","POST",{reportId:report.reportId,confirm:false},review.token)).status,400);
        const db=new Database(join(dir,"play.db"),{readonly:true});
        assert.deepEqual(db.prepare("SELECT text FROM play_content_reports").all(),[]);
        assert.equal((await req("/play/report","POST",{reportId:report.reportId,confirm:true},review.token)).status,200);
        assert.deepEqual(db.prepare("SELECT text FROM play_content_reports").all(),[{text:"Synthetic provider response"}]);
        db.close();
        assert.equal((await req("/play/report","POST",{reportId:report.reportId,confirm:true},review.token)).status,404);
        assert.equal((await req("/tasks","POST",{},review.token)).status,403); assert.equal(legacy,0);
        assert.equal((await req("/play/auth/logout","POST",{},review.token)).status,200);
        assert.equal((await req("/play/review/vision","POST",body,review.token)).status,401); assert.equal(calls.length,1);
    } finally {
        server.closeAllConnections(); await new Promise<void>(done=>server.close(()=>done())); guard.close(); rmSync(dir,{recursive:true,force:true});
    }
});
