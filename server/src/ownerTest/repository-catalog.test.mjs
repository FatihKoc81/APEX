import test from 'node:test';
import assert from 'node:assert/strict';
import {matchOwnerRepository,normalizeOwnerRepoRows,validSourceBranch} from './repository-catalog.mjs';
import {explicitRepo} from './multi-adapter.mjs';
import {createOwnerMultiEngine,createEncryptedMultiStore} from './multi-engine.mjs';
const names=['Hiz','ARENA','F-SPEED','F_TV','APEX','repo.name'];
const raw=names.map(name=>({full_name:'FatihKoc81/'+name,owner:{login:'fatihkoc81'},default_branch:'main',private:false,permissions:{push:true}}));
const rows=normalizeOwnerRepoRows([...raw,{full_name:'evil/Hiz',owner:{login:'evil'},default_branch:'main'}]);
test('verified inventory normalizes Turkish names and rejects ambiguity, foreign and stale targets',()=>{
 assert.equal(rows.length,names.length);
 assert.equal(matchOwnerRepository('Github daki Hız uygulamamız geliştir',rows).row.fullName,'FatihKoc81/Hiz');
 assert.equal(explicitRepo('Github daki Hız uygulamamız geliştir'),'FatihKoc81/Hiz');
 assert.equal(matchOwnerRepository('GitHub deposu: FatihKoc81/Hiz. Uygulamayı geliştir',rows).row.fullName,'FatihKoc81/Hiz');
 assert.equal(matchOwnerRepository('ARENA hız geliştir',rows).row.fullName,'FatihKoc81/ARENA');
 assert.equal(matchOwnerRepository('F TV güncelle',rows).row.fullName,'FatihKoc81/F_TV');
 assert.equal(matchOwnerRepository('APEX ARENA geliştir',rows).kind,'ambiguous');
 assert.equal(matchOwnerRepository('geliştir',rows,'evil/Hiz').kind,'invalid');
 assert.equal(matchOwnerRepository('GitHub: FatihKoc81/ARENA',rows,'FatihKoc81/Hiz').kind,'invalid');
 assert.equal(matchOwnerRepository('GitHub: FatihKoc81/missing',rows).kind,'invalid');
 assert.equal(matchOwnerRepository('repo.name düzelt',rows).row.fullName,'FatihKoc81/repo.name');
 assert.equal(validSourceBranch('test/apex-android'),true);assert.equal(validSourceBranch('../main'),false);
});
function database(){let rows={},q=Promise.resolve();return {get:async p=>rows[p]??null,transaction:fn=>{const next=q.then(()=>fn({get:async p=>rows[p]??null,set:(p,v)=>{rows[p]=JSON.parse(JSON.stringify(v));}}));q=next.catch(()=>{});return next;}};}
test('one exact command UUID retains verified repository/source even while inventory offline; no new spend',async()=>{
 const storage=createEncryptedMultiStore({db:database(),key:Buffer.alloc(32,3),ownerSub:'fixture'}),sourceRef={sourceBranch:'test/apk',sourceSha:'a'.repeat(40)};let lookups=0;
 const engine=createOwnerMultiEngine({storage,adapter:{repo:explicitRepo,configured:()=>true,estimate:()=>2},repoAdapter:{
   resolveTarget:async (prompt,selected,branch)=>{lookups++;assert.equal(selected,'FatihKoc81/Hiz');assert.equal(branch,'test/apk');return {kind:'matched',repo:'FatihKoc81/Hiz',sourceRef};},
   catalog:async()=>rows
 }});
 try{
   const order={text:'Github daki Hız uygulamamız geliştir',requestId:'same_request_1',source:'text',repository:'FatihKoc81/Hiz',sourceBranch:'test/apk'};
   const a=await engine.ingress(order);assert.equal(a.status,202);assert.equal((await engine.ingress(order)).body.id,a.body.id);assert.equal(lookups,1);
   const saved=(await storage.read()).tasks[0];assert.equal(saved.repo,'FatihKoc81/Hiz');assert.deepEqual(saved.sourceRef,sourceRef);assert.equal(saved.spent,0);
   const inventory=await engine.ingress({text:'Bütün GitHub depolarımı ve dallarımı bağla',source:'text',requestId:'catalog_read_1'});
   assert.equal(inventory.body.kind,'chat');assert.match(inventory.body.text,/6 erişilebilir/);assert.equal((await storage.read()).tasks.length,1);
 }finally{engine.close();}
});
