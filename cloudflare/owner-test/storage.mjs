// SQLite-backed Durable Object storage only; no ephemeral fallback.
export function createDurableDb(storage){
 if(!storage||typeof storage.transaction!=='function'||typeof storage.get!=='function')throw Error('durable_storage_required');
 const path=p=>{if(p!=='apexOwnerTest/state-v1'&&p!=='apexOwnerTest/enrollment-v1'&&p!=='apexPlayOwnerCandidate/v1/state-v1'&&!/^apexOwnerTestTasks\/[a-f0-9]{64}$/.test(p))throw Error('isolated_durable_path');return p;};
 return {get:async p=>(await storage.get(path(p)))??null,transaction:fn=>storage.transaction(async t=>{const writes=new Map();const r=await fn({get:async p=>writes.has(path(p))?writes.get(p):(await t.get(p))??null,set:(p,v)=>{if(JSON.stringify(v).length>700000)throw Error('isolated_durable_limit');writes.set(path(p),v);},remove:p=>writes.set(path(p),null)});for(const [p,v] of writes){if(v===null)await t.delete(p);else await t.put(p,v);}return r;})};
}
