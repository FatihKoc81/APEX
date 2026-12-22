import { test } from "node:test";
import assert from "node:assert/strict";
import express from "express";
import { AddressInfo } from "node:net";
import { createPlayAccess } from "../src/playAccess.js";
import { firestorePlayStore, restFirestore, type FirestoreTransport, type StoreTransaction } from "../src/playStore.js";

const AUD="1234-synthetic.apps.googleusercontent.com";
function fixture(){
  let ending=Promise.resolve();
  const docs=new Map<string,object>();
  const copies = <T>(v:T):T=>structuredClone(v);
  const mock:FirestoreTransport={
    async get<T>(p:string){ return copies(docs.get(p) as T|undefined)??null; },
    transaction<T>(fn:(x:StoreTransaction)=>Promise<T>){
      const run=ending.then(async()=>{
        const staged=new Map(docs);
        const returned=await fn({
          async get<T>(p:string){return copies(staged.get(p) as T|undefined)??null;},
          set(p,value){staged.set(p,copies(value));},
          remove(p){staged.delete(p);}
        });
        docs.clear();for(const [p,v] of staged)docs.set(p,v);
        return returned;
      });
      ending=run.then(()=>undefined,()=>undefined);
      return run;
    }
  };
  return {docs,mock};
}

test("Firestore accounts: durable routes, encrypted keys, exact subjects, fresh delete-scoped nonces and revocation",async ()=>{
  const {docs,mock}=fixture();
  const claims=new Map<string,any>();
  const modelKeys:string[]=[];
  const make=()=>createPlayAccess({store:firestorePlayStore(mock),key:Buffer.alloc(32,15),publicGroq:{providerKey:"gsk_fixture_public_firestore_key",model:"fixture-free"},googleClientId:AUD,ownerSub:"owner-verified"},
  {verify:async(token,aud)=>{assert.equal(aud,AUD);const row=claims.get(token);if(!row)throw Error("invalid");return row;},
   modelFetch:async(_u,opts)=>{modelKeys.push(new Headers(opts?.headers).get("Authorization")!);return new Response(JSON.stringify({choices:[{message:{content:"Synthetic answer"}}]}));}});
  const router=make(), app=express();
  app.set("trust proxy",1);
  app.use(router.router);
  app.get("/providers",(_req,res)=>res.json({private:true}));
  const server=app.listen(0,"127.0.0.1");
  await new Promise<void>(r=>server.once("listening",r));
  const origin="http://127.0.0.1:"+(server.address() as AddressInfo).port;
  const req=(url:string, method="GET", token?:string, body?:object)=>fetch(origin+url,{method,
    headers:{"X-Forwarded-For":token?"192.0.2.1":"192.0.2.2",...(token?{Authorization:"Bearer "+token}:{}),...(body?{"Content-Type":"application/json"}:{})},...(body?{body:JSON.stringify(body)}:{})});
  let next=0;
  async function id(sub:string,purpose:"signin"|"delete",email="member@example.test"){
    const c=await req("/play/auth/challenge","POST",undefined,{purpose});
    assert.equal(c.status,200);const {nonce}=await c.json();
    const token="synthetic-identity-"+(++next);
    claims.set(token,{sub,nonce,email,email_verified:true,iss:"https://accounts.google.com"});
    return token;
  }
  async function login(sub:string,email?:string){
    const idToken=await id(sub,"signin",email);
    const r=await req("/play/auth/google","POST",undefined,{idToken});assert.equal(r.status,200);
    return (await r.json()).token as string;
  }
  try{
    const a=await login("member-alpha"), otherA=await login("member-alpha"), b=await login("member-beta");
    const owner=await login("owner-verified","fatihkoc7@gmail.com"), spoof=await login("member-spoof","fatihkoc7@gmail.com");
    assert.equal((await req("/providers","GET",owner)).status,200);
    assert.equal((await req("/providers","GET",spoof)).status,403);
    assert.equal((await req("/play/providers/deepseek","PUT",a,{apiKey:"synthetic-member-alpha"})).status,404);
    assert.equal((await req("/play/providers/deepseek","PUT",b,{apiKey:"synthetic-member-beta"})).status,404);
    assert.equal((await req("/play/providers/deepseek","PUT",owner,{apiKey:"synthetic-owner-key"})).status,200);
    assert(!JSON.stringify([...docs]).includes("synthetic-owner-key"));
    const anotherStorage=firestorePlayStore(mock);
    assert.ok(await anotherStorage.provider("owner-verified","deepseek"));
    // Old closed-test builds supported member BYOK. Seed a prior stored value at
    // the storage boundary to verify the migration hides it and deletion erases it.
    const record = [...docs.entries()].find(([path,value]) =>
      path.startsWith("apexPlayAccounts/") && (value as {sub?:string}).sub === "member-alpha");
    assert.ok(record);
    const [path,value]=record;
    docs.set(path,{...(value as object),keys:{deepseek:"sealed-fixture"}});
    assert.equal(await anotherStorage.provider("member-alpha","deepseek"),"sealed-fixture");
    const legacy={provider:"deepseek",messages:[{role:"user",content:"test"}]};
    assert.equal((await req("/play/chat","POST",a,legacy)).status,400);
    assert.equal((await req("/play/chat","POST",b,legacy)).status,400);
    assert.equal((await req("/play/chat","POST",owner,legacy)).status,200);
    const chat={...legacy,provider:"groq",messages:[{role:"user",content:"Synthetic prompt must not be reported"}]};
    const answerA=await req("/play/chat","POST",a,chat);
    assert.equal(answerA.status,200);
    const {reportId}=await answerA.json();
    assert.match(reportId,/^[A-Za-z0-9_-]{43}$/);
    assert.equal(docs.has("apexPlayModeration/content-reports-v1"),false,"no report before opt-in");
    assert.equal((await req("/play/report","POST",b,{reportId,confirm:true})).status,404);
    assert.equal((await req("/play/report","POST",a,{reportId,confirm:false})).status,400);
    assert.equal((await req("/play/report","POST",a,{reportId,confirm:true,text:"client substitution"})).status,200);
    const queue=docs.get("apexPlayModeration/content-reports-v1") as {reports:{text:string}[]};
    assert.deepEqual(queue.reports.map(r=>r.text),["Synthetic answer"]);
    assert.equal((await req("/play/report","POST",a,{reportId,confirm:true})).status,404);
    assert.equal((await req("/play/chat","POST",b,chat)).status,200);
    assert.deepEqual(modelKeys,["Bearer synthetic-owner-key","Bearer gsk_fixture_public_firestore_key","Bearer gsk_fixture_public_firestore_key"]);
    const wrong=await id("member-beta","delete");
    assert.equal((await req("/play/auth/delete-account","POST",a,{confirm:true,idToken:wrong})).status,403);
    const loginNonce=await id("member-alpha","signin");
    assert.equal((await req("/play/auth/delete-account","POST",a,{confirm:true,idToken:loginNonce})).status,401);
    const ok=await id("member-alpha","delete");
    assert.equal((await req("/play/auth/google","POST",undefined,{idToken:ok})).status,401);
    assert.equal((await req("/play/auth/delete-account","POST",a,{confirm:false,idToken:ok})).status,400);
    assert.equal((await req("/play/auth/delete-account","POST",a,{confirm:true,idToken:ok})).status,200);
    assert.equal((await req("/play/auth/delete-account","POST",undefined,{confirm:true,idToken:ok})).status,401);
    assert.equal((await req("/play/auth/me","GET",a)).status,401);
    assert.equal((await req("/play/auth/me","GET",otherA)).status,401);
    assert.equal((await req("/play/auth/me","GET",b)).status,200);
    assert.equal(await anotherStorage.provider("member-alpha","deepseek"),null);
    assert.equal(docs.has("apexPlayModeration/content-reports-v1"),false,"deletion removes submitted response");
    assert.equal([...docs].filter(([_,v])=>JSON.stringify(v).includes("member-alpha")).length,0);
    const reuse=await id("member-replay","signin");
    const tries=await Promise.all([1,2].map(()=>req("/play/auth/google","POST",undefined,{idToken:reuse})));
    assert.deepEqual(tries.map(r=>r.status).sort(),[200,401]);
    const web=await id("member-beta","delete");
    assert.equal((await req("/play/auth/delete-account","POST",undefined,{confirm:true,idToken:web})).status,200);
    assert.equal((await req("/play/auth/me","GET",b)).status,401);
  }finally{server.closeAllConnections();await new Promise<void>(r=>server.close(()=>r()));}
});

test("Firestore transport reuses transaction selector, commits atomically and fails closed",async()=>{
  const urls:string[]=[], payloads:object[]=[];
  let refuse=false;
  const transport=restFirestore({project:"apex-play-test",accessToken:async()=>"test-credential",fetch:async(u,opts)=>{
    const url=String(u);urls.push(url); assert.equal(new Headers(opts?.headers).get("Authorization"),"Bearer test-credential");
    assert.equal(opts?.redirect,"error");
    if(opts?.body)payloads.push(JSON.parse(String(opts.body)));
    if(refuse)return new Response('{"error":{"status":"PERMISSION_DENIED"}}',{status:403});
    if(url.endsWith(":beginTransaction"))return Response.json({transaction:"transaction_test"});
    if(url.includes("?transaction="))return Response.json({fields:{payload:{stringValue:'{"purpose":"delete"}'}}});
    if(url.endsWith("/apexPlayModeration/content-reports-v1"))return Response.json({fields:{payload:{stringValue:'{"reports":[]}'}}});
    return Response.json({});
  }});
  const p="apexPlayChallenges/"+"a".repeat(64);
  await transport.transaction(async t=>{
    assert.deepEqual(await t.get(p),{purpose:"delete"});t.remove(p);
  });
  assert.deepEqual(urls.map(v=>v.split("/documents")[1]),[":beginTransaction","/"+p+"?transaction=transaction_test",":commit"]);
  assert.deepEqual(payloads[1],{transaction:"transaction_test",writes:[{delete:"projects/apex-play-test/databases/(default)/documents/"+p}]});
  assert.ok(await transport.get("apexPlayModeration/content-reports-v1"));
  await assert.rejects(()=>transport.get("apexPlayModeration/other"),/Invalid APEX Play storage document/);
  refuse=true;await assert.rejects(()=>transport.get(p),/account store unavailable/);
});

test("startup and transactions use only the exact owner erase marker REST path", async()=>{
  const marker="apexPlayMaintenance/owner-erase-v1";
  const docPrefix="projects/apex-play-test/databases/(default)/documents";
  const base="https://firestore.googleapis.com/v1/"+docPrefix;
  const requested:{url:string; method:string; body?:any}[]=[];
  let pending=false;
  const transport=restFirestore({project:"apex-play-test",accessToken:async()=>"fixture-token",fetch:async(input,opts)=>{
    const url=String(input), method=opts?.method??"GET", body=opts?.body ? JSON.parse(String(opts.body)):undefined;
    requested.push({url,method,body});
    if(url===base+":beginTransaction" && method==="POST")return Response.json({transaction:"marker_tx"});
    if(url===base+":commit" && method==="POST") {
      assert.equal(body.transaction,"marker_tx");
      for(const w of body.writes) {
        if(w.update?.name===docPrefix+"/"+marker) {
          assert.deepEqual(JSON.parse(w.update.fields.payload.stringValue),{pending:true});
          pending=true;
        }
        if(w.delete===docPrefix+"/"+marker)pending=false;
      }
      return Response.json({});
    }
    assert.ok(url===base+"/"+marker || url===base+"/"+marker+"?transaction=marker_tx",url);
    assert.equal(method,"GET");
    return pending ? Response.json({fields:{payload:{stringValue:'{"pending":true}'}}}) : new Response(null,{status:404});
  }});
  const store=firestorePlayStore(transport);
  assert.equal(await store.ownerErasePending!(),false);
  await transport.transaction(async tx=>{assert.equal(await tx.get(marker),null);tx.set(marker,{pending:true});});
  assert.equal(await store.ownerErasePending!(),true);
  await store.finishOwnerErase!();
  assert.equal(await store.ownerErasePending!(),false);
  assert.deepEqual(requested.map(r=>r.url.slice(base.length)),[
    "/"+marker,":beginTransaction","/"+marker+"?transaction=marker_tx",":commit",
    "/"+marker,":beginTransaction",":commit","/"+marker
  ]);
  assert.deepEqual(requested[6].body.writes,[{delete:docPrefix+"/"+marker}]);
  const count=requested.length;
  for(const p of ["apexPlayMaintenance/owner-erase-v2","apexPlayMaintenance/"+"a".repeat(64),marker+"/nested","apexPlayAccounts/synthetic"]) {
    await assert.rejects(()=>transport.get(p),/Invalid APEX Play storage document/);
  }
  assert.equal(requested.length,count,"bad document names never reach the REST transport");
});

test("owner erase marker is atomic with identity deletion and blocks owner, but not member sign-in",async()=>{
  const {mock} = fixture();
  const store=firestorePlayStore(mock);
  const owner={sub:"owner-test",owner:true,expires:900};
  const member={sub:"member-test",owner:false,expires:900};
  await store.issue("o",900,"signin",1);
  assert.equal(await store.signIn("o",1,"owner-session",owner),true);
  await store.issue("m",900,"signin",1);
  assert.equal(await store.signIn("m",1,"member-session",member),true);
  assert.equal(await store.deleteAccount("missing",owner.sub,1,true),false);
  assert.equal(await store.ownerErasePending!(),false);
  await store.issue("d",900,"delete",1);
  assert.equal(await store.deleteAccount("d",owner.sub,1,true),true);
  assert.equal(await store.ownerErasePending!(),true);
  assert.equal(await store.find("owner-session",1),null);
  assert.equal((await store.find("member-session",1))?.sub,member.sub);
  await store.issue("o2",900,"signin",1);
  assert.equal(await store.signIn("o2",1,"new-owner",owner),false);
  await store.finishOwnerErase!();
  assert.equal(await store.signIn("o2",1,"new-owner",owner),true);
});

test("owner deletion over HTTP acknowledges pending purge, revokes old routes and gates re-entry", async()=>{
  const {mock}=fixture();
  const store=firestorePlayStore(mock);
  let held=false, restart=false, nonce="", purpose="signin";
  const app=express();
  const router=createPlayAccess({store,key:Buffer.alloc(32,12),googleClientId:AUD,ownerSub:"owner-test"},{
    verify:async()=>({iss:"https://accounts.google.com",sub:"owner-test",email:"fatihkoc7@gmail.com",email_verified:true,nonce}),
    modelFetch:async()=>{throw Error("network forbidden");},
    ownerLifecycle:{enabled:()=>true,quiescing:()=>held,hold:()=>!held&&(held=true),release:()=>{held=false;},restart:()=>{restart=true;}}
  });
  app.use(router.router);app.get("/owner-synthetic",(_req,res)=>res.json({ok:true}));
  const server=app.listen(0,"127.0.0.1");
  await new Promise<void>(r=>server.once("listening",r));
  const origin="http://127.0.0.1:"+(server.address() as AddressInfo).port;
  const post=(p:string,body:object)=>fetch(origin+p,{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(body)});
  async function challenge(){nonce=(await (await post("/play/auth/challenge",{purpose})).json()).nonce;}
  const idToken="only-synthetic-proof";
  try {
    await challenge();
    const token=(await (await post("/play/auth/google",{idToken})).json()).token;
    const owner=()=>fetch(origin+"/owner-synthetic",{headers:{Authorization:"Bearer "+token}});
    assert.equal((await owner()).status,200);
    purpose="delete";await challenge();
    const deletion=await post("/play/auth/delete-account",{confirm:true,idToken});
    assert.equal(deletion.status,202);assert.deepEqual(await deletion.json(),{ok:true,deletionPending:true});
    assert.equal(restart,true);assert.equal(await store.ownerErasePending!(),true);
    assert.equal((await owner()).status,401);
    purpose="signin";await challenge();
    assert.equal((await post("/play/auth/google",{idToken})).status,503);
  } finally {server.closeAllConnections();await new Promise<void>(r=>server.close(()=>r()));}
});
