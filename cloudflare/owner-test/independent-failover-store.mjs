import {createHash,createCipheriv,createDecipheriv,randomBytes,hkdfSync} from 'node:crypto';
// Control-plane state must NOT live in the Cloudflare task DO, whose quota failure motivates failover.
// Use a separately scoped canonical transactional DB, e.g. isolated Spark Firestore. Shared key must be new and authorized.
export function createIndependentFailoverStore({db,key,ownerSub}){
 if(!db||typeof db.transaction!=='function'||!Buffer.isBuffer(key)||key.length!==32||typeof ownerSub!=='string'||!ownerSub)throw Error('failover_configuration_invalid');const sha=s=>createHash('sha256').update(s).digest('hex'),owner=sha('failover-owner:'+ownerSub),path='apexOwnerTestTasks/'+sha('apex-independent-failover-v1:'+ownerSub),secret=Buffer.from(hkdfSync('sha256',key,Buffer.from('apex-failover-coordinator'),Buffer.from(ownerSub),32));
 const encrypt=state=>{const iv=randomBytes(12),c=createCipheriv('aes-256-gcm',secret,iv);c.setAAD(Buffer.from(path));const body=Buffer.concat([c.update(JSON.stringify(state),'utf8'),c.final()]);const row={owner,payload:Buffer.concat([iv,c.getAuthTag(),body]).toString('base64url')};if(Buffer.byteLength(JSON.stringify(row))>600000)throw Error('failover_ledger_capacity');return row;};
 const decrypt=row=>{if(!row)return null;if(row.owner!==owner||typeof row.payload!=='string')throw Error('failover_storage_identity_mismatch');const b=Buffer.from(row.payload,'base64url'),d=createDecipheriv('aes-256-gcm',secret,b.subarray(0,12));d.setAAD(Buffer.from(path));d.setAuthTag(b.subarray(12,28));return JSON.parse(Buffer.concat([d.update(b.subarray(28)),d.final()]));};
 return {tx:fn=>db.transaction(async tx=>{const before=decrypt(await tx.get(path)),r=fn(before);tx.set(path,encrypt(r.state));return r.value;})};
}
