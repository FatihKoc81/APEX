import test from 'node:test';
import assert from 'node:assert/strict';
import {open} from './fixture-655.mjs';
const delay=ms=>new Promise(resolve=>setTimeout(resolve,ms));
const path='/owner-test/extensions';
async function fixture(slowId){
 const f=await open({extensionReadBudgetMs:80});
 await f.req(path,'GET',null,f.token); // initialized, no real accounts configured
 let release,started=false,calls=[];
 const blocked=new Promise(resolve=>{release=resolve;});
 const check=async(id,value)=>{calls.push(id);if(id===slowId){started=true;await blocked;}return value;};
 f.w.githubConnectionStatus=()=>check('github',{catalog:{available:true,connected:true},writer:{available:true,connected:true}});
 f.w.filesOAuth={verifyStatus:id=>check(id,{connected:true})};
 f.w.personalOAuth={verifyStatus:scope=>check(scope.includes('gmail')?'gmail':'calendar',{connected:false}),grant:async()=>null};
 return {f,calls,release,started:()=>started};
}
for(const slowId of ['search_console','github'])test('extension readback isolates deterministic slow '+slowId+' from independent verified cards',async()=>{
 const c=await fixture(slowId),{f}=c;
 // Authentication remains before any provider check.
 assert.equal((await f.req(path)).status,401);assert.deepEqual(c.calls,[]);
 const running=f.req(path,'GET',null,f.token);
 let response;
 try{
  response=await Promise.race([running,delay(700).then(()=>null)]);
  assert.ok(response,'aggregate extension readback exceeded its deadline while a single provider was blocked');
  assert.equal(response.status,200);assert.equal(c.started(),true);
  const rows=Object.fromEntries(response.body.extensions.map(x=>[x.id,x]));
  assert.equal(rows[slowId].connected,false);assert.equal(rows[slowId].status,'connection_check_failed');
  const fast=slowId==='github'?'search_console':'github';
  assert.equal(rows[fast].connected,true);assert.equal(rows[fast].status,'connected');
  assert.equal(rows.gmail.connected,false);assert.equal(rows.gmail.status,'authorization_required'); // confirmed not linked
  assert.equal(rows.calendar.connected,false);assert.equal(rows.calendar.status,'authorization_required');
  assert.equal(rows.drive.enabled,false);assert.equal(rows.drive.connected,false);
 }finally{c.release();await running;}
 // A new, successful read can update the card; the earlier response cannot be overwritten by the late result.
 assert.equal(response.body.extensions.find(x=>x.id===slowId).connected,false);
 const next=await f.req(path,'GET',null,f.token);assert.equal(next.status,200);
 assert.equal(next.body.extensions.find(x=>x.id===slowId).connected,true);
});
