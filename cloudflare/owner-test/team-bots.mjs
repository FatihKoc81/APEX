// Kimi'nin altındaki botlar (sahip 2026-12-26: "Ve botlar kur"). Az ve gerçek: her birinin tek işi var, kendi saatinde çalışır,
// sonucunu yazar. Okuyanlar ücretsizdir, model çağırmaz ve açık gelir; para harcatabilecek olan kapalı gelir, sahibi açar.
// Zamanlama, kilit ve hata bekleme standing-orders.mjs'te; burada yalnız ne yaptıkları var.
import {sade} from './ftv-gece.mjs';
import {teamOrder} from './providers.mjs';
/** Standing orders kept in this Worker's own encrypted store when no shared coordinator is set up. */
export const localOrderStore=storage=>({tx:fn=>storage.tx(s=>{const r=fn(s.standing??null);s.standing=r.state;return r.value??null;})});
const HOUR=60;
export const TEAM=Object.freeze({
 repo_health:{title:'Depo Nöbetçisi',job:'Depolarının son derlemesine bakar, bozulanı söyler.',every:6*HOUR,on:true,money:false},
 credit_watch:{title:'Kredi Nöbetçisi',job:'Bağlı modellerin kredisine ve aylık sınıra bakar, azalınca söyler.',every:24*HOUR,on:true,money:false},
 task_finisher:{title:'İş Toparlayıcı',job:'Yarıda kalan işi yeniden başlatır. Aylık sınırının içinde para harcayabilir.',every:HOUR,on:false,money:true}
});
const LOW_USD=1,hours=ms=>{const h=Math.round(ms/3600000);return h<1?'az önce':h<48?h+' saat önce':Math.round(h/24)+' gün önce';};
export function createTeamBots({bridge,vault,engine,wake,adapter,gece,storage,now=Date.now}){
 let orders=null;
 const bots={
  repo_health:{ready:()=>bridge?.enabled===true,async read(){
   await wake({force:!bridge.isReady()});if(!bridge.github())throw Error('read_connector_unavailable');
   const rows=await bridge.repo.health(),bad=rows.filter(r=>!r.ok);
   return {count:bad.length,summary:(bad.length?'Son derlemesi bozuk: '+bad.map(r=>r.repo+' ('+r.run+', '+hours(now()-Date.parse(r.at))+')').join(', ')+'.':rows.length+' depoya bakıldı, son derlemelerin hepsi sağlam.').slice(0,700)};}},
  credit_watch:{ready:()=>vault.view().accounts.some(a=>a.state!=='disconnected'),async read(){
   const low=[],seen=[];for(const a of await vault.refreshCredit()){if(a.state==='no_credit')low.push(a.title+' kredisi bitti');else if(a.state==='invalid_key')low.push(a.title+' anahtarı artık geçmiyor');else if(a.balance){seen.push(a.title+' '+a.balance.amount+' '+a.balance.currency);if(a.balance.currency==='USD'&&Number(a.balance.amount)<LOW_USD)low.push(a.title+' kredisi '+a.balance.amount+' dolara indi');}}
   const s=await engine.settings(),spent=(s.monthlySpentUsd??0),cap=s.monthlyBudgetUsd??0;if(cap>0&&spent>=cap*.8)low.push('bu ayki harcama '+spent.toFixed(2)+' dolar, sınırın '+cap.toFixed(2)+' dolar');
   return {count:low.length,summary:(low.length?low.join('. ')+'.':'Krediler yeterli.'+(seen.length?' '+seen.join(', ')+'.':'')).slice(0,700)};}},
  task_finisher:{ready:()=>true,async read(){
   const tried=(await storage.read()).finisher??{},list=(await engine.list()).tasks.filter(t=>t.status==='failed'&&now()-t.updated<86400000&&(tried[t.id]??0)<2&&!/onay|izin|bütçe|sınır|bağlayabilirsin|Görsel yapılamadı|3D model yapılamadı|Antigravity|Codex/iu.test(t.error??'')).slice(0,2),names=[];
   for(const t of list){await storage.tx(s=>{s.finisher??={};s.finisher[t.id]=(s.finisher[t.id]??0)+1;const k=Object.keys(s.finisher);for(const old of k.slice(0,-50))delete s.finisher[old];return null;});if(await engine.control(t.id,{action:'retry'}))names.push(t.prompt.replace(/\s+/g,' ').slice(0,80));}
   return {count:names.length,summary:names.length?'Yeniden başlatıldı: '+names.join(' · '):'Yarıda kalan iş yok.'};}}
 };
 const request=id=>'team_'+id+'_v1',find=async()=>{const rows=await orders.list();return Object.fromEntries(Object.keys(TEAM).map(id=>[id,rows.find(r=>r.kind===id&&r.status!=='cancelled')??null]));};
 async function seed(rows){for(const [id,d] of Object.entries(TEAM))if(d.on&&!rows[id]&&bots[id].ready())rows[id]=await orders.create({requestId:request(id),kind:id,title:d.title,everyMinutes:d.every,approvedReadOnly:true});return rows;}
 async function view(){
  const rows=await seed(await find()),all=(await engine.list()).tasks,live=t=>['queued','running','waiting_approval'].includes(t.status),shown=[...all.filter(live).slice(0,4),...all.filter(t=>['completed','failed'].includes(t.status)&&now()-t.updated<21600000).slice(0,2)];
  const night=gece?await gece.detail().catch(()=>null):null;
  return {bots:[...Object.entries(TEAM).map(([id,d])=>{const r=rows[id];return {id,title:d.title,job:d.job,money:d.money,ready:bots[id].ready(),on:r?.status==='active',state:r?.status==='blocked'?'blocked':r?.status==='active'?'on':'off',everyMinutes:r?.everyMinutes??d.every,nextAt:r?.status==='active'?r.nextAt:null,last:r?.last?{at:r.last.at,ok:r.last.status==='completed',count:r.last.count??0,text:r.last.summary??'Bakılamadı, kendisi yeniden deneyecek.'}:null};}),
   ...(night?[{id:'ftv_gece',title:'F TV Gece Bakımı',job:'Her gece 03:00’te F TV hatalarını düzeltir, denemelerden geçerse yayınlar.',money:false,ready:true,on:night.status!=='paused',state:night.status==='paused'?'off':'on',everyMinutes:1440,nextAt:null,last:{at:night.updated||null,ok:true,count:0,text:night.result.split('\n\n')[0]}}]:[])],
   // Who does what right now: the first connected model of every role, and the running steps.
   lanes:{...Object.fromEntries(['manager','writer','test_writer','review','research','image','model3d'].map(role=>[role,teamOrder[role].find(p=>adapter.configured(p))??null])),hard:adapter.configured('claude_opus')?'claude_opus':null},
   // Connected and answering, even while no monthly limit is chosen: the screen then says what is missing.
   linked:vault.view().accounts.flatMap(a=>a.models).filter(m=>m.state==='ready').map(m=>m.id),
   work:shown.map(t=>({id:t.id,prompt:t.prompt.slice(0,160),status:t.status,progress:t.progress,spentUsd:t.spentUsd,steps:t.steps.map(({id,role,provider,status,gap,waiting})=>({id,role,provider,status:waiting&&live(t)?'running':status,...(gap?{gap}:{})})),events:(t.events??[]).slice(-3),...(live(t)?{}:{result:(t.result??t.error??'').slice(0,700)})}))};
 }
 async function control({id,on,approved}={}){
  if(approved!==true||typeof on!=='boolean')return null;
  if(id==='ftv_gece'){if(!gece||!await gece.control({action:on?'resume':'pause'}))return null;return view();}
  if(!Object.hasOwn(TEAM,id))return null;const r=(await find())[id];
  if(!r){if(!on)return view();if(!bots[id].ready()||!await orders.create({requestId:request(id)+'_'+now().toString(36),kind:id,title:TEAM[id].title,everyMinutes:TEAM[id].every,approvedReadOnly:true}))return null;return view();}
  if(on!==(r.status==='active')&&!await orders.control(r.id,{revision:r.revision,action:on?'resume':'pause'}))return null;return view();
 }
 /** "Botlar ne yaptı?" in chat: their last written results, no model. */
 async function sohbet(metin){
  const s=typeof metin==='string'&&metin.length<70?sade(metin):'';
  if(!/^(?:(?:hey )?apex )?bot(?:lar|larim|larin)?(?: (?:ne yapti|ne yapiyor|ne durumda|ne buldu|durumu|sonucu|raporu|goster))$/.test(s))return null;
  const v=await view();return v.bots.map(b=>b.title+' ('+(b.on?'açık':'kapalı')+'): '+(b.last?.text??'Henüz çalışmadı.')).join('\n\n');
 }
 // Candidate snapshot: never call view() (it seeds orders), read(), control(), or wake().
 function candidateReadOnlyStatus(){
  const roles={manager:'Yönetici',writer:'Kodlama',test_writer:'Test',review:'İnceleme',research:'Araştırma',image:'Görsel',model3d:'3B'};
  const members=Object.entries(roles).map(([id,role])=>{
   const provider=(teamOrder[id]??[]).find(p=>{try{return adapter.configured(p)===true;}catch{return false;}});
   return {name:provider??'Bağlı değil',role,available:Boolean(provider)};
  });
  for(const [id,d] of Object.entries(TEAM)){
   let available=false;try{available=bots[id].ready()===true;}catch{}
   members.push({name:d.title,role:'Otomatik görev',available});
  }
  return {members};
 }
 return {bots,view,control,sohbet,candidateReadOnlyStatus,use:o=>{orders=o;}};
}
