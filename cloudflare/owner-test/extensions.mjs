// Private Test connector registry. Adding a catalog card never creates an OAuth
// grant or sends data to a provider. Only implemented connectors may be enabled.
const defs=Object.freeze({
 github:{title:'GitHub',description:'Depolar ve dallar · yetkili aday değişiklikleri',implemented:true,defaultInstalled:true,defaultEnabled:true},
 gmail:{title:'Gmail',description:'Gelen kutusu konu ve tarih bilgisi · yalnız okuma',implemented:true,defaultInstalled:true,defaultEnabled:true},
 calendar:{title:'Google Takvim',description:'Yaklaşan etkinlikler · yalnız okuma',implemented:true,defaultInstalled:true,defaultEnabled:true},
 antigravity:{title:'Google Antigravity',description:'Doğrulanmış ücretsiz kişisel çalışma ortamı',implemented:true,defaultInstalled:true,defaultEnabled:true},
 drive:{title:'Google Drive',description:'Dosya adıyla arama ve metadata · yalnız okuma',implemented:true},
 docs:{title:'Google Dokümanlar',description:'Seçilen belgenin metin önizlemesi · yalnız okuma',implemented:true},
 sheets:{title:'Google E-Tablolar',description:'Seçilen hücre aralığı · yalnız okuma',implemented:true},
 search_console:{title:'Google Search Console',description:'Yetkili site mülkleri ve izin düzeyi · yalnız okuma',implemented:true,defaultInstalled:true,defaultEnabled:true},
 slides:{title:'Google Slaytlar',description:'Seçilen sunum metni · yalnız okuma',implemented:true},
 web:{title:'Web araştırması',description:'Güvenli arama bağlantısı · henüz yapılandırılmadı',implemented:false}
});
const actions=new Set(['install','remove','enable','disable']);
const seed=()=>({revision:0,rows:Object.fromEntries(Object.entries(defs).map(([id,d])=>[id,{installed:!!d.defaultInstalled,enabled:!!d.defaultEnabled}]))});
function normalized(value){if(value==null)return seed();if(!Number.isSafeInteger(value.revision)||value.revision<0||!value.rows)throw Error('extension_registry_invalid');const state=seed();state.revision=value.revision;for(const [id,d] of Object.entries(defs)){const r=value.rows[id];if(r&&typeof r.installed==='boolean'&&typeof r.enabled==='boolean')state.rows[id]={installed:r.installed,enabled:r.installed&&d.implemented&&r.enabled};}return state;}
export function createExtensionRegistry({storage}){
 if(!storage?.read||!storage?.tx)throw Error('extensions_store_required');let state=null;
 async function initialize(){state=normalized((await storage.read()).extensionRegistry);}
 const enabled=id=>state?.rows[id]?.installed===true&&state.rows[id].enabled===true;
 async function guard(id){await initialize();if(!enabled(id))throw Error('extension_disabled');}
 async function control(id,{action,revision,approved}={}){if(!defs[id]||!actions.has(action)||approved!==true||!Number.isSafeInteger(revision))return null;
  const result=await storage.tx(s=>{const current=normalized(s.extensionRegistry);if(current.revision!==revision)return null;const d=defs[id],r=current.rows[id];if(action==='install')r.installed=true;else if(action==='remove'){r.installed=false;r.enabled=false;}else if(action==='enable'){if(!r.installed||!d.implemented)return null;r.enabled=true;}else if(action==='disable')r.enabled=false;current.revision++;s.extensionRegistry=current;return current;});
  if(result)state=result;else await initialize();return result?{ok:true,revision:result.revision}:null;
 }
 async function list(status={}){await initialize();return {revision:state.revision,extensions:Object.entries(defs).map(([id,d])=>{const pref=state.rows[id],actual=status[id]??{},connected=pref.enabled&&d.implemented&&actual.connected===true,partial=pref.enabled&&d.implemented&&actual.partial===true&&!connected,available=d.implemented&&actual.available===true;return {id,title:d.title,description:d.description,installed:pref.installed,enabled:pref.enabled,implemented:d.implemented,available,connected,partial,status:!pref.installed?'catalog':!d.implemented?'integration_required':!pref.enabled?'disabled':connected?'connected':partial?'partial':actual.checkFailed?'connection_check_failed':actual.authorizationPending?'authorization_pending':actual.reauthorizationRequired?'reauthorization_required':available?'authorization_required':'configuration_required'};})};}
 function guardedFetch(id,fetchImpl=fetch){return async(...args)=>{await guard(id);return fetchImpl(...args);};}
 return {initialize,enabled,guard,control,list,guardedFetch};
}
