import test from 'node:test';import assert from 'node:assert/strict';
import {createGithubSource} from './github-source.mjs';
const row=(name,more={})=>({fullName:'FatihKoc81/'+name,defaultBranch:'main',private:false,canWrite:false,branchAccess:false,...more});
function world({linked=true,offered=true,rows=[row('F_TV',{canWrite:true}),row('Gizli',{canWrite:true})],slow=false}={}){
 const w={linked,offered,asked:[],at:0},say=name=>async(...a)=>{w.asked.push(name);if(slow)await new Promise(()=>{});if(w.broken)throw Object.assign(Error('bridge_unreachable'),{code:'bridge_unreachable'});return name==='catalog'?rows:name==='resolveTarget'?{kind:'matched',repo:w.target??'FatihKoc81/F_TV',sourceRef:{sourceBranch:'main'}}:{name,first:a[0]};};
 const own=async()=>{if(!w.linked)throw Error('github_device_not_connected');return [row('F_TV'),row('Hiz')];};
 const bridge={enabled:true,githubOffered:()=>w.offered,github:()=>null,repo:Object.fromEntries(['catalog','listBranches','resolveTarget','list','read','write','review','resumeWrite','integrate'].map(n=>[n,say(n)]))};
 return Object.assign(w,createGithubSource({direct:true,catalog:{catalog:own,listBranches:async()=>['yerel']},repo:{catalog:own,resolveTarget:async()=>{await own();return {kind:'readonly'};}},bridge,now:()=>w.at,patience:30}));
}
test('GitHub izni verilince yazma eski sunucudan yürür, yalnız izinde görünen depolarda',async()=>{
 const w=world(),list=await w.catalog.catalog();assert.deepEqual(list.map(r=>[r.fullName,r.canWrite,r.branchAccess]),[['FatihKoc81/F_TV',true,true],['FatihKoc81/Hiz',false,false]]);
 assert.equal((await w.repo.resolveTarget('F TV düzelt')).kind,'matched');assert.equal((await w.repo.write({repo:'FatihKoc81/F_TV'})).name,'write');assert.equal((await w.repo.list('FatihKoc81/F_TV','main')).name,'list');
 w.target='FatihKoc81/Gizli';assert.equal((await w.repo.resolveTarget('gizli düzelt')).kind,'readonly');await assert.rejects(()=>w.repo.write({repo:'FatihKoc81/Gizli'}),e=>e.code==='github_repository_not_consented');assert.equal(w.asked.filter(a=>a==='write').length,1);
});
test('izin yokken ya da ayrılınca eski sunucuya hiç sorulmaz',async()=>{
 const w=world({linked:false});for(const f of [()=>w.catalog.catalog(),()=>w.catalog.listBranches('FatihKoc81/F_TV'),()=>w.repo.resolveTarget('F TV düzelt'),()=>w.repo.write({repo:'FatihKoc81/F_TV'}),()=>w.repo.read('FatihKoc81/F_TV')])await assert.rejects(f,/github_device_not_connected/);
 assert.deepEqual(w.asked,[]);
});
test('eski sunucu uyuyor ya da bozuksa depolar yine listelenir, yazma açılmaz, ekran beklemez',async()=>{
 const slow=world({slow:true}),t=Date.now();assert.deepEqual((await slow.catalog.catalog()).map(r=>r.canWrite),[false,false]);assert(Date.now()-t<2000);
 const w=world();w.broken=true;await w.catalog.catalog();await w.catalog.catalog();assert.equal(w.asked.length,1,'no storm of questions');w.broken=false;w.at=31000;assert.equal((await w.catalog.catalog())[0].canWrite,true);
 w.broken=true;w.at=31000+600001;assert.equal((await w.catalog.catalog())[0].canWrite,true,'the last answer counts for a moment of trouble');
 const none=world({offered:false});assert.equal((await none.catalog.catalog())[0].canWrite,false);assert.equal((await none.repo.resolveTarget('x')).kind,'readonly');await assert.rejects(()=>none.repo.write({repo:'FatihKoc81/F_TV'}),e=>e.code==='owner_multi_github_unconfigured');
});
