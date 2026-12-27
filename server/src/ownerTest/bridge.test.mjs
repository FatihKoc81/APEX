import test from 'node:test';import assert from 'node:assert/strict';import express from 'express';
import {mountOwnerBridge} from './bridge.mjs';import {createBridgeAuth} from './bridge-core.mjs';
// Loaded by address: a plain import would pull a file from outside server/ into the build and move dist/index.js.
const {createRenderBridge}=await import(new URL('../../../cloudflare/owner-test/render-bridge.mjs',import.meta.url).href);
test('gerçek HTTP üzerinden köprü: imzalı istek çalışır, imzasız istek gövdesi okunmadan reddedilir, dosya ve büyük resim geçer',async()=>{
 const kv={read:async()=>({}),tx:async f=>f({})},calls=[];let key;const app=express();
 mountOwnerBridge({router:app,auth:createBridgeAuth({fetchImpl:async()=>Response.json(key)}),run:async(m,a)=>{calls.push(m);if(m==='file')return {file:Buffer.from('PK\u0003\u0004'+'x'.repeat(40))};if(m==='boom')throw Object.assign(Error('gizli ayrıntı'),{code:'provider_balance',cost:0});return {m,n:a.image?.length??0};}});
 const srv=await new Promise(r=>{const s=app.listen(0,()=>r(s));}),base='http://127.0.0.1:'+srv.address().port+'/owner-test/bridge/rpc';
 try{const b=createRenderBridge({key:Buffer.alloc(32,9),storage:kv,enabled:true,fetchImpl:(u,o)=>fetch(base,o)});key=await b.publicKey();
  assert.deepEqual(await b.rpc('screen',{image:'a'.repeat(900000)}),{m:'screen',n:900000});assert.equal(Buffer.from(await (await b.raw('file')).arrayBuffer()).readUInt16BE(0),0x504b);
  await assert.rejects(()=>b.rpc('boom'),e=>e.code==='provider_balance'&&e.cost===0&&!e.message.includes('gizli'));const n=calls.length;
  assert.equal((await fetch(base,{method:'POST',body:'{"method":"x"}'})).status,401);const evil=createRenderBridge({key:Buffer.alloc(32,8),storage:kv,enabled:true,fetchImpl:(u,o)=>fetch(base,o)});await assert.rejects(()=>evil.rpc('x'),e=>e.code==='bridge_rejected');assert.equal(calls.length,n);
 }finally{srv.close();}
});
