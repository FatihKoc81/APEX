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
  const make=()=>createPlayAccess({store:firestorePlayStore(mock),key:Buffer.alloc(32,15),googleClientId:AUD,ownerSub:"owner-verified"},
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
    assert.equal((await req("/play/providers/deepseek","PUT",a,{apiKey:"synthetic-member-alpha"})).status,200);
    assert.equal((await req("/play/providers/deepseek","PUT",b,{apiKey:"synthetic-member-beta"})).status,200);
    assert(!JSON.stringify([...docs]).includes("synthetic-member-alpha"));
    const anotherStorage=firestorePlayStore(mock);
    assert.ok(await anotherStorage.provider("member-alpha","deepseek"));
    const chat={provider:"deepseek",messages:[{role:"user",content:"test"}]};
    assert.equal((await req("/play/chat","POST",a,chat)).status,200);
    assert.equal((await req("/play/chat","POST",b,chat)).status,200);
    assert.deepEqual(modelKeys,["Bearer synthetic-member-alpha","Bearer synthetic-member-beta"]);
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
    return Response.json({});
  }});
  const p="apexPlayChallenges/"+"a".repeat(64);
  await transport.transaction(async t=>{
    assert.deepEqual(await t.get(p),{purpose:"delete"});t.remove(p);
  });
  assert.deepEqual(urls.map(v=>v.split("/documents")[1]),[":beginTransaction","/"+p+"?transaction=transaction_test",":commit"]);
  assert.deepEqual(payloads[1],{transaction:"transaction_test",writes:[{delete:"projects/apex-play-test/databases/(default)/documents/"+p}]});
  refuse=true;await assert.rejects(()=>transport.get(p),/account store unavailable/);
});
