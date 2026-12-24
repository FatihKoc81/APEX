import test from 'node:test';import assert from 'node:assert/strict';import express from 'express';
import {createScreenGuide,mountScreenGuide,SCREEN_DAILY,SCREEN_MAX_IMAGE,SCREEN_SYSTEM} from './screen-guide.mjs';
const image=Buffer.concat([Buffer.from([0xff,0xd8,0xff,0xe0]),Buffer.alloc(400,7)]).toString('base64');
const ok=text=>new Response(JSON.stringify({choices:[{message:{content:text}}]}),{status:200,headers:{'content-type':'application/json'}});
const make=(answer,extra={})=>{const calls=[],logs=[];return {calls,logs,guide:createScreenGuide({freeGeminiKey:()=>'k'.repeat(40),diagnostic:v=>logs.push(v),fetchImpl:async(url,init)=>{const body=JSON.parse(init.body);calls.push({url,body,auth:init.headers.Authorization});return answer(body,calls.length);},...extra})};};
test('picture and question go only to the free Gemini route; the spoken answer has no markup',async()=>{
 const f=make(()=>ok('**Sağ üst köşedeki** üç noktaya bas.\n\nMenü açılır.'));
 const r=await f.guide.answer({image,question:'nereye basıyorduk',history:[{role:'assistant',content:'eski'},{role:'user',content:'çek'},{role:'system',content:'kötü'}]});
 assert.equal(r.status,200);assert.equal(r.body.text,'Sağ üst köşedeki üç noktaya bas. Menü açılır.');
 const {url,body}=f.calls[0];assert.equal(url,'https://generativelanguage.googleapis.com/v1beta/openai/chat/completions');
 assert.deepEqual(body.messages.map(m=>m.role),['system','user','user']);assert.equal(body.messages[0].content,SCREEN_SYSTEM);
 assert.equal(body.messages.at(-1).content[0].image_url.url,'data:image/jpeg;base64,'+image);assert.equal(body.messages.at(-1).content[1].text,'nereye basıyorduk');assert.equal(body.tools,undefined);
});
test('second free model is tried once; failures report a code, never content',async()=>{
 const f=make((b,n)=>n===1?new Response('x',{status:503}):ok('Alttaki mavi düğme.'));assert.equal((await f.guide.answer({image,question:'gizli soru'})).status,200);assert.equal(f.calls.length,2);
 const g=make(()=>new Response('x',{status:429}));const r=await g.guide.answer({image,question:'gizli soru'});assert.equal(r.status,429);assert.equal(r.body.error,'provider_rate_limit');assert.ok(!JSON.stringify([f.logs,g.logs]).match(/gizli|base64|kkkk/));
});
test('bad picture, missing key, daily limit and parallel use are refused before any call',async()=>{
 const f=make(()=>ok('a'));for(const b of [{},{image,question:' '},{image:'aGVsbG8=',question:'x'},{image:'iVBOR'+'A'.repeat(300),question:'x'},{image:image+'A'.repeat(SCREEN_MAX_IMAGE),question:'x'}])assert.equal((await f.guide.answer(b)).status,400);assert.equal(f.calls.length,0);
 assert.equal((await make(()=>ok('a'),{freeGeminiKey:()=>''}).guide.answer({image,question:'x'})).status,503);
 let t=Date.UTC(2026,11,25,9);const d=make(()=>ok('a'),{now:()=>t});for(let i=0;i<SCREEN_DAILY;i++)assert.equal((await d.guide.answer({image,question:'x'})).status,200);assert.equal((await d.guide.answer({image,question:'x'})).status,429);t+=86400000;assert.equal((await d.guide.answer({image,question:'x'})).status,200);
 let free;const slow=make(()=>new Promise(r=>{free=()=>r(ok('a'))}));const first=slow.guide.answer({image,question:'x'});await new Promise(r=>setImmediate(r));assert.equal((await slow.guide.answer({image,question:'x'})).status,429);free();assert.equal((await first).status,200);
});
test('route needs the owner session before it reads the picture and accepts a full-size one',async()=>{
 const good='apxownertest1.'+'A'.repeat(43);let seen=0;const app=express();mountScreenGuide({router:app,parser:express.json({limit:'1mb'}),ownerStore:{auth:async t=>t===good},guide:{answer:async b=>{seen=b.image.length;return {status:200,body:{text:'tamam'}};}}});
 const server=app.listen(0);await new Promise(r=>server.once('listening',r));const url='http://127.0.0.1:'+server.address().port+'/owner-test/screen',post=(auth)=>fetch(url,{method:'POST',headers:{'content-type':'application/json',authorization:auth},body:JSON.stringify({image:'A'.repeat(SCREEN_MAX_IMAGE),question:'x'})});
 try{assert.equal((await post('Bearer x')).status,401);assert.equal(seen,0);const r=await post('Bearer '+good);assert.equal(r.status,200);assert.deepEqual(await r.json(),{text:'tamam'});assert.equal(seen,SCREEN_MAX_IMAGE);}finally{server.close();}
});
