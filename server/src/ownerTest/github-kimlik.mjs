// GitHub Actions'ın imzalı iş kimliği (OIDC). Gizli anahtar taşımadan "bu istek F_TV deposunun main dalındaki gece işinden
// geliyor" kanıtı. Aynı dosya iki yerde durur: F_TV tools/gece/ (ftv-rapor Worker'ı) ve APEX server/src/ownerTest/ (sunucu).
// Node 22 ve Cloudflare Workers'ta ortak: yalnız WebCrypto ve fetch kullanır (Workers redirect:'error' bilmez; 'manual' yönlendirmeyi ok saymaz).
const YAYINCI='https://token.actions.githubusercontent.com', ANAHTARLAR=YAYINCI+'/.well-known/jwks';
export const GECE={kitle:'apex-ftv-gece',depo:'FatihKoc81/F_TV',depoNo:'1477236508',dal:'refs/heads/main',is:'FatihKoc81/F_TV/.github/workflows/apex-gece.yml@refs/heads/main',olaylar:['schedule','workflow_dispatch']};
const coz=s=>{const b=atob(s.replace(/-/g,'+').replace(/_/g,'/'));return Uint8Array.from(b,c=>c.charCodeAt(0));};
const json=s=>JSON.parse(new TextDecoder().decode(coz(s)));
export function githubKimlik({beklenen=GECE,fetchImpl=fetch,now=Date.now}={}){
 let kayit=null,alindi=0;
 async function anahtar(kid){
  // Bilinmeyen anahtar numarası listeyi en çok dakikada bir yeniler; yabancı jetonla sürekli istek yaptırılamaz.
  if(!kayit||now()-alindi>3600000||(!kayit.some(k=>k.kid===kid)&&now()-alindi>60000)){
   const r=await fetchImpl(ANAHTARLAR,{redirect:'manual',signal:AbortSignal.timeout(10000)});
   if(!r.ok)throw Error('kimlik_anahtari');
   const v=await r.json();if(!Array.isArray(v?.keys))throw Error('kimlik_anahtari');kayit=v.keys;alindi=now();
  }
  return kayit.find(k=>k.kid===kid&&k.kty==='RSA')??null;
 }
 /** Geçerliyse işin kimliği (çalışma no ve olay), değilse null. */
 return async function dogrula(baslik){
  const jeton=/^Bearer ([A-Za-z0-9_-]{10,4000}\.[A-Za-z0-9_-]{10,8000}\.[A-Za-z0-9_-]{100,2000})$/.exec(baslik??'')?.[1];if(!jeton)return null;
  try{
   const [a,b,c]=jeton.split('.'),h=json(a),v=json(b),t=now()/1000;
   if(h.alg!=='RS256'||typeof h.kid!=='string')return null;
   if(v.iss!==YAYINCI||v.aud!==beklenen.kitle||v.repository!==beklenen.depo||String(v.repository_id)!==beklenen.depoNo||v.ref!==beklenen.dal||v.workflow_ref!==beklenen.is||!beklenen.olaylar.includes(v.event_name))return null;
   if(!Number.isFinite(v.exp)||v.exp<t-30||!Number.isFinite(v.nbf??v.iat)||(v.nbf??v.iat)>t+60)return null;
   const k=await anahtar(h.kid);if(!k)return null;
   const pub=await crypto.subtle.importKey('jwk',{kty:'RSA',n:k.n,e:k.e,alg:'RS256',ext:true},{name:'RSASSA-PKCS1-v1_5',hash:'SHA-256'},false,['verify']);
   if(!await crypto.subtle.verify('RSASSA-PKCS1-v1_5',pub,coz(c),new TextEncoder().encode(a+'.'+b)))return null;
   return {calisma:String(v.run_id??'').slice(0,20),olay:v.event_name};
  }catch(e){if(e?.message==='kimlik_anahtari')throw e;return null;}
 };
}
