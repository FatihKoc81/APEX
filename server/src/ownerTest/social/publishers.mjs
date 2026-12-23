// Official publisher adapters for APEX Social Test. Tokens supplied only by trusted server vault.
const safeId=v=>typeof v==='string'&&/^[A-Za-z0-9_.:-]{1,120}$/.test(v);
const fail=(code,definite=false)=>Object.assign(Error(code),{code,definite});
const auth=t=>({Authorization:'Bearer '+t});
const localTime=t=>new Date(t+10800000).toISOString().slice(0,19);
async function request(fetchImpl,url,opts={}){
 const r=await fetchImpl(url,{redirect:'error',signal:AbortSignal.timeout(90000),...opts});
 if(!r.ok)throw fail('provider_http_'+r.status,r.status>=400&&r.status<500&&![408,429].includes(r.status));
 return r.json();
}
const checkedMedia=(url,host)=>{const u=new URL(url);if(u.protocol!=='https:'||u.hostname!==host||u.search||u.username||u.password||u.port||!/^\/social-media\/[a-f0-9]{64}\.mp4$/.test(u.pathname))throw fail('media_url_invalid',true);return u.href;};
export function createYouTubeAdapter({getToken,fetchImpl=fetch}){
 const call=(path,t)=>request(fetchImpl,'https://www.googleapis.com/youtube/v3/'+path,{headers:auth(t)});
 return {needsPublicMedia:false,
 async verify(b){const r=await call('channels?part=id&mine=true&maxResults=50',await getToken());return Array.isArray(r.items)&&r.items.length===1&&r.items[0].id===b.accountId;},
 async submit({binding,media,title,caption,canPublish}){
 const t=await getToken();const own=await call('channels?part=id&mine=true&maxResults=50',t);if(own.items?.length!==1||own.items[0].id!==binding.accountId)throw fail('youtube_account_mismatch',true);if(!await canPublish())throw fail('paused',true);
 const r=await fetchImpl('https://www.googleapis.com/upload/youtube/v3/videos?uploadType=resumable&part=snippet,status&notifySubscribers=false',{method:'POST',redirect:'error',signal:AbortSignal.timeout(25000),headers:{...auth(t),'Content-Type':'application/json','X-Upload-Content-Type':'video/mp4','X-Upload-Content-Length':String(media.bytes.length)},body:JSON.stringify({snippet:{title:title.slice(0,100),description:caption,categoryId:'28',defaultLanguage:'tr'},status:{privacyStatus:'public',selfDeclaredMadeForKids:false,containsSyntheticMedia:true}})});
 if(!r.ok)throw fail('youtube_init_'+r.status,r.status>=400&&r.status<500&&!([408,429].includes(r.status)));
 const loc=new URL(r.headers.get('location')||'');if(loc.protocol!=='https:'||!['www.googleapis.com','youtube.googleapis.com'].includes(loc.hostname)||loc.username||loc.password||loc.port||!loc.pathname.startsWith('/upload/youtube/v3/videos'))throw fail('youtube_session_invalid');
 if(!await canPublish())throw fail('paused',true);const v=await request(fetchImpl,loc,{method:'PUT',headers:{...auth(t),'Content-Type':'video/mp4','Content-Length':String(media.bytes.length)},body:media.bytes});
 if(v.snippet?.channelId!==binding.accountId||!safeId(v.id))throw fail('youtube_receipt_mismatch');return {state:'submitted',id:v.id};},
 async poll(id,b){const v=(await call('videos?part=status,snippet&id='+encodeURIComponent(id),await getToken())).items?.[0];if(!v||v.snippet?.channelId!==b.accountId)return {state:'submitted'};if(['failed','rejected','deleted'].includes(v.status?.uploadStatus))return {state:'failed'};return v.status?.privacyStatus==='public'&&v.status?.uploadStatus==='processed'?{state:'published',publicUrl:'https://www.youtube.com/watch?v='+encodeURIComponent(id)}:{state:'submitted'};}
 };
}
export function createInstagramAdapter({getToken,apiVersion,mediaHost,fetchImpl=fetch,wait=ms=>new Promise(r=>setTimeout(r,ms))}){
 if(!/^v\d{2}\.\d+$/.test(apiVersion)||typeof mediaHost!=='string')throw Error('instagram_configuration');
 const base='https://graph.instagram.com/'+apiVersion+'/';
 const call=(p,t,body)=>request(fetchImpl,base+p,{...(body?{method:'POST',body:new URLSearchParams(body)}:{}),headers:{...auth(t),...(body?{'Content-Type':'application/x-www-form-urlencoded'}:{})}});
 return {needsPublicMedia:true,
 async verify(b){const r=await call('me?fields=user_id,username,account_type',await getToken());return String(r.user_id??r.id)===b.accountId&&r.username===b.display&&['BUSINESS','MEDIA_CREATOR','CREATOR'].includes(r.account_type);},
 async submit({binding,publicUrl,caption,canPublish}){const t=await getToken();const own=await call('me?fields=user_id,username,account_type',t);if(String(own.user_id??own.id)!==binding.accountId||own.username!==binding.display||!['BUSINESS','MEDIA_CREATOR','CREATOR'].includes(own.account_type))throw fail('ig_account_mismatch',true);if(!await canPublish())throw fail('paused',true);const c=await call(encodeURIComponent(binding.accountId)+'/media',t,{media_type:'REELS',video_url:checkedMedia(publicUrl,mediaHost),caption,share_to_feed:'true'});if(!safeId(c.id))throw fail('ig_container_invalid');
 let ready=false;for(let i=0;i<8;i++){const r=await call(encodeURIComponent(c.id)+'?fields=status_code',t);if(r.status_code==='FINISHED'){ready=true;break;}if(['ERROR','EXPIRED'].includes(r.status_code))throw fail('ig_container_failed',true);await wait(5000);}
 if(!ready)throw fail('ig_container_pending',true);if(!await canPublish())throw fail('paused',true);const r=await call(encodeURIComponent(binding.accountId)+'/media_publish',t,{creation_id:c.id});if(!safeId(r.id))throw fail('ig_receipt_invalid');return {state:'submitted',id:r.id};},
 async poll(id,b){const r=await call(encodeURIComponent(id)+'?fields=id,permalink,username',await getToken());return r.username===b.display&&r.id===id&&typeof r.permalink==='string'&&/^https:\/\/www\.instagram\.com\//.test(r.permalink)?{state:'published',publicUrl:r.permalink}:{state:'submitted'};}
 };
}
// Only already-authorized paid plan with zero incremental cost attestation. No upgrade or direct TikTok app API.
export function createMetricoolTikTokAdapter({getToken,userId,blogId,mediaHost,verifyBrand,fetchImpl=fetch,now=Date.now}){
 if(!/^\d+$/.test(String(userId))||!/^\d+$/.test(String(blogId))||typeof verifyBrand!=='function')throw Error('metricool_configuration');
 const call=async(path,method='GET',body)=>{const token=await getToken();return request(fetchImpl,'https://app.metricool.com/api'+path+'?'+new URLSearchParams({userId:String(userId),blogId:String(blogId)}),{method,headers:{'X-Mc-Auth':token,'Content-Type':'application/json'},...(body?{body:JSON.stringify(body)}:{})});};
 return {needsPublicMedia:true,
 async verify(b){return b.network==='tiktok'&&await verifyBrand({call,blogId:String(blogId),userId:String(userId),expectedAccount:b.accountId});},
 async submit({binding,publicUrl,caption,canPublish}){if(binding.network!=='tiktok')throw fail('metricool_network_guard',true);if(!await canPublish())throw fail('paused',true);
 const r=await call('/v2/scheduler/posts','POST',{publicationDate:{dateTime:localTime(now()+120000),timezone:'Europe/Istanbul'},text:caption+' Yapay zekâ destekli anlatım.',providers:[{network:'tiktok'}],media:[checkedMedia(publicUrl,mediaHost)],saveExternalMediaFiles:true,autoPublish:true,draft:false,tiktokData:{privacyOption:'PUBLIC_TO_EVERYONE'}});
 const id=String(r.id??r.data?.id??'');if(!safeId(id))throw fail('metricool_receipt_invalid');return {state:'submitted',id};},
 async poll(id,b){const r=await call('/v2/scheduler/posts/'+encodeURIComponent(id));const p=r.providers?.find(x=>x.network==='tiktok');if(p?.status==='ERROR')return {state:'failed'};return p?.status==='PUBLISHED'&&typeof p.publicUrl==='string'&&/^https:\/\/(www\.)?tiktok\.com\//.test(p.publicUrl)?{state:'published',publicUrl:p.publicUrl}:{state:'submitted'};}
 };
}
// X is deliberately not invoked without explicit API cost approval. Its adapter can be
// plugged in only after verified account, spend ceiling, and owner consent are installed.
