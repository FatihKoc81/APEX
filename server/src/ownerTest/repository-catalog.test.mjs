import test from 'node:test';
import assert from 'node:assert/strict';
import {matchOwnerRepository,normalizeOwnerRepoRows,validSourceBranch} from './repository-catalog.mjs';
import {explicitRepo} from './multi-adapter.mjs';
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
