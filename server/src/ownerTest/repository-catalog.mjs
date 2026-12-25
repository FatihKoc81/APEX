// All names come from the authenticated owner's inventory, never model output.
const ownerName=/^FatihKoc81\/[A-Za-z0-9._-]{1,90}$/i;
export const validOwnerRepo=name=>typeof name==='string'&&ownerName.test(name);
export const validSourceBranch=value=>typeof value==='string'&&value.length<=150&&/^[A-Za-z0-9._/-]+$/.test(value)&&!value.includes('..')&&!value.includes('//')&&value.split('/').every(x=>x&&!x.startsWith('.')&&!x.endsWith('.lock'));
const normalized=v=>String(v??'').toLocaleLowerCase('tr').normalize('NFKD').replace(/\p{M}/gu,'').replace(/ı/g,'i').replace(/[-_]+/g,' ').replace(/\s+/g,' ').trim();
const escape=s=>s.replace(/[.*+?^${}()|[\]\\]/g,'\\$&');
export function normalizeOwnerRepoRows(rows){
 return (Array.isArray(rows)?rows:[]).filter(r=>r&&validOwnerRepo(r.full_name)&&String(r.owner?.login??'').toLowerCase()==='fatihkoc81'&&validSourceBranch(r.default_branch)&&!r.disabled)
  .map(r=>({fullName:r.full_name,defaultBranch:r.default_branch,private:r.private===true,canWrite:r.permissions?.push===true&&!r.archived}));
}
/** @param {string} prompt @param {any[]} rows @param {string|null|undefined} explicit */
export function matchOwnerRepository(prompt,rows,explicit=null){
 if(!Array.isArray(rows))return {kind:'unavailable'};
 const byName=name=>rows.find(r=>r.fullName.toLowerCase()===String(name).toLowerCase());
 const fulls=[...String(prompt).matchAll(/(?<![A-Za-z0-9._-])([A-Za-z0-9._-]+\/[A-Za-z0-9._-]{1,90})(?![A-Za-z0-9._-])/g)].map(m=>m[1]).filter(n=>n.toLowerCase().startsWith('fatihkoc81/')).map(n=>byName(n)?n:n.replace(/\.+$/,''));
 if(explicit){const row=validOwnerRepo(explicit)?byName(explicit):null;if(!row||fulls.some(n=>n.toLowerCase()!==row.fullName.toLowerCase()))return {kind:'invalid'};return {kind:'matched',row};}
 if(fulls.length){const unique=[...new Set(fulls.map(n=>n.toLowerCase()))];if(unique.length!==1)return {kind:'ambiguous'};const row=byName(unique[0]);return row?{kind:'matched',row}:{kind:'invalid'};}
 const text=normalized(prompt);
 const matched=rows.filter(r=>{
   const short=normalized(r.fullName.split('/')[1]);if(!short)return false;
   const aliases=[short,short.replace(/ /g,'')];if(short==='akinci')aliases.push('world of empires');
   if(short==='f tv')aliases.push('f tv','ftv');
   return aliases.some(alias=>new RegExp('(?<![\\p{L}\\p{N}_])'+escape(alias)+'(?![\\p{L}\\p{N}_])','u').test(text));
 });
 if(matched.length>1){
   // "hız" is also an ordinary Turkish word: a named application such as ARENA takes
   // precedence over an incidental performance noun unless Hız is itself explicitly tagged.
   const serious=matched.filter(x=>normalized(x.fullName.split('/')[1])!=='hiz');
   if(serious.length===1&&!/\bhiz\s+(?:uygulama|depo|repo|apk)/u.test(text))return {kind:'matched',row:serious[0]};
   return {kind:'ambiguous'};
 }
 return matched.length?{kind:'matched',row:matched[0]}:{kind:'none'};
}
