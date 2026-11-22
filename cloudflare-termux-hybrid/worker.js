const CORS={"Access-Control-Allow-Origin":"*","Access-Control-Allow-Methods":"GET,POST,OPTIONS","Access-Control-Allow-Headers":"Authorization,Content-Type","Access-Control-Max-Age":"86400"};
const j=(x,s=200)=>new Response(JSON.stringify(x),{status:s,headers:{"Content-Type":"application/json; charset=utf-8",...CORS}});
const sleep=ms=>new Promise(r=>setTimeout(r,ms));
const id=()=>crypto.randomUUID();
function bearer(req){return (req.headers.get("Authorization")||"").replace(/^Bearer\s+/i,"").trim();}
function eq(a,b){if(!a||!b||a.length!==b.length)return false;let n=0;for(let i=0;i<a.length;i++)n|=a.charCodeAt(i)^b.charCodeAt(i);return n===0;}
function auth(req,env,kind="main"){return eq(bearer(req),kind==="agent"?env.TERMUX_DEVICE_TOKEN:env.APEX_ACCESS_TOKEN);}
function providers(env,localOnline){
 const p=[];
 if(env.OPENAI_API_KEY)p.push({name:"OpenAI",role:"Ana yürütücü",url:"https://api.openai.com/v1/chat/completions",key:env.OPENAI_API_KEY,model:env.OPENAI_MODEL||"gpt-4o-mini"});
 if(env.GEMINI_API_KEY)p.push({name:"Gemini",role:"Uzman ve denetçi",url:"https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",key:env.GEMINI_API_KEY,model:env.GEMINI_MODEL||"gemini-2.5-flash"});
 if(localOnline)p.push({name:"OmniRoute",role:"Termux yerel model havuzu",local:true});
 else if(env.OMNIROUTE_API_KEY&&env.OMNIROUTE_BASE_URL)p.push({name:"OmniRoute",role:"Model havuzu",url:env.OMNIROUTE_BASE_URL.replace(/\/$/,"")+"/chat/completions",key:env.OMNIROUTE_API_KEY,model:env.OMNIROUTE_MODEL||"auto"});
 if(env.FREELLM_API_KEY&&env.FREELLM_BASE_URL)p.push({name:"FreeLLMAPI",role:"Alternatif modeller",url:env.FREELLM_BASE_URL.replace(/\/$/,"")+"/chat/completions",key:env.FREELLM_API_KEY,model:env.FREELLM_MODEL||"auto"});
 if(env.ROUTER9_API_KEY&&env.ROUTER9_BASE_URL)p.push({name:"9Router",role:"Alternatif yönlendirme",url:env.ROUTER9_BASE_URL.replace(/\/$/,"")+"/chat/completions",key:env.ROUTER9_API_KEY,model:env.ROUTER9_MODEL||"auto"});
 return p;
}
async function localCall(env,messages,model){
 const taskId=id(), key="task:queued:"+taskId;
 await env.APEX_QUEUE.put(key,JSON.stringify({id:taskId,type:"omniroute_chat",messages,model:model||"auto",created:Date.now()}),{expirationTtl:120});
 const until=Date.now()+22000;
 while(Date.now()<until){
  const raw=await env.APEX_QUEUE.get("task:result:"+taskId);
  if(raw){await env.APEX_QUEUE.delete("task:result:"+taskId);return JSON.parse(raw);}
  await sleep(650);
 }
 await env.APEX_QUEUE.delete(key);
 throw new Error("Termux OmniRoute yanıt zaman aşımına uğradı");
}
async function call(p,messages,env){
 if(p.local){const r=await localCall(env,messages,env.OMNIROUTE_MODEL);if(!r.ok)throw new Error(r.error||"Termux OmniRoute hatası");return {content:r.content,model:r.model||"local-omniroute"};}
 const ctrl=new AbortController(),timer=setTimeout(()=>ctrl.abort(),25000);
 try{
  const r=await fetch(p.url,{method:"POST",headers:{"Content-Type":"application/json","Authorization":"Bearer "+p.key},body:JSON.stringify({model:p.model,messages,stream:false}),signal:ctrl.signal});
  const d=await r.json().catch(()=>({}));
  if(!r.ok)throw new Error(p.name+" HTTP "+r.status+": "+(d.error?.message||"upstream error"));
  const content=d.choices?.[0]?.message?.content;
  if(typeof content!=="string"||!content.trim())throw new Error(p.name+" boş yanıt döndürdü");
  return {content,model:p.model};
 }finally{clearTimeout(timer);}
}
async function agentPoll(env){
 const listed=await env.APEX_QUEUE.list({prefix:"task:queued:",limit:10});
 for(const item of listed.keys){
  const raw=await env.APEX_QUEUE.get(item.name);if(!raw)continue;
  const task=JSON.parse(raw);
  await env.APEX_QUEUE.delete(item.name);
  await env.APEX_QUEUE.put("task:running:"+task.id,JSON.stringify(task),{expirationTtl:120});
  return task;
 }
 return null;
}
export default {async fetch(req,env){
 const u=new URL(req.url),p=u.pathname;
 if(req.method==="OPTIONS")return new Response(null,{status:204,headers:CORS});
 if(req.method==="GET"&&p==="/health")return j({status:"ok",service:"APEX MERKEZI",version:"2.0.0-hybrid"});
 if(p==="/v1/chat/completions"&&req.method==="POST"){
  if(!auth(req,env))return j({error:{message:"Unauthorized"}},401);
  if(!env.APEX_QUEUE)return j({error:{message:"APEX_QUEUE KV binding eksik"}},503);
  let b;try{b=await req.json();}catch{return j({error:{message:"Geçersiz JSON"}},400);}
  if(!Array.isArray(b.messages)||!b.messages.length||b.messages.some(m=>!m||!["system","user","assistant"].includes(m.role)||typeof m.content!=="string"))return j({error:{message:"messages geçersiz"}},400);
  const state=JSON.parse(await env.APEX_QUEUE.get("agent:state")||'{"online":false}');
  let list=providers(env,state.online===true&&state.omniroute===true);
  if(!list.length)return j({error:{message:"Hiçbir sağlayıcı yapılandırılmamış"}},503);
  if(b.provider){const i=list.findIndex(x=>x.name.toLowerCase()===String(b.provider).toLowerCase());if(i>0)list=[list[i],...list.slice(0,i),...list.slice(i+1)];}
  const failures=[];
  for(const item of list){try{
   const out=await call(item,b.messages,env);
   return j({id:"apex-"+id(),object:"chat.completion",created:Math.floor(Date.now()/1000),model:out.model,choices:[{index:0,message:{role:"assistant",content:out.content},finish_reason:"stop"}],apex:{provider:item.name,role:item.role,local_power_module:state.online===true,fallback_used:failures.length>0,failed_providers:failures}});
  }catch(e){failures.push({provider:item.name,error:String(e.message||e)});}}
  return j({error:{message:"Tüm sağlayıcılar başarısız oldu"},apex:{failed_providers:failures}},502);
 }
 if(p==="/agent/heartbeat"&&req.method==="POST"){
  if(!auth(req,env,"agent"))return j({error:"Unauthorized"},401);
  const b=await req.json().catch(()=>({}));
  await env.APEX_QUEUE.put("agent:state",JSON.stringify({online:true,omniroute:b.omniroute===true,device:b.device||"Termux",lastSeen:Date.now()}),{expirationTtl:45});
  return j({ok:true});
 }
 if(p==="/agent/poll"&&req.method==="POST"){
  if(!auth(req,env,"agent"))return j({error:"Unauthorized"},401);
  const task=await agentPoll(env);return j({task});
 }
 if(p==="/agent/result"&&req.method==="POST"){
  if(!auth(req,env,"agent"))return j({error:"Unauthorized"},401);
  const b=await req.json().catch(()=>({}));
  if(typeof b.id!=="string"||!b.id.startsWith("task-")&&b.id.length<20)return j({error:"Geçersiz görev kimliği"},400);
  await env.APEX_QUEUE.put("task:result:"+b.id,JSON.stringify({ok:b.ok===true,content:String(b.content||""),model:String(b.model||""),error:String(b.error||"")}),{expirationTtl:90});
  await env.APEX_QUEUE.delete("task:running:"+b.id);
  return j({ok:true});
 }
 if(p==="/agent/command"&&req.method==="POST"){
  if(!auth(req,env))return j({error:"Unauthorized"},401);
  const b=await req.json().catch(()=>({}));
  const allowed=["device_status","battery_status","storage_status","wifi_status","termux_info"];
  if(!allowed.includes(b.command))return j({error:"Komut izin listesinde değil"},400);
  const taskId=id();await env.APEX_QUEUE.put("task:queued:"+taskId,JSON.stringify({id:taskId,type:"local_command",command:b.command,created:Date.now()}),{expirationTtl:120});
  return j({id:taskId,status:"queued"},202);
 }
 if(p.startsWith("/agent/command/")&&req.method==="GET"){
  if(!auth(req,env))return j({error:"Unauthorized"},401);
  const taskId=p.slice("/agent/command/".length);
  if(!/^[a-f0-9-]{36}$/i.test(taskId))return j({error:"Geçersiz görev kimliği"},400);
  const result=await env.APEX_QUEUE.get("task:result:"+taskId);
  if(result)return j({id:taskId,status:"completed",result:JSON.parse(result)});
  const running=await env.APEX_QUEUE.get("task:running:"+taskId);
  if(running)return j({id:taskId,status:"running"});
  const queued=await env.APEX_QUEUE.get("task:queued:"+taskId);
  if(queued)return j({id:taskId,status:"queued"});
  return j({id:taskId,status:"not_found"},404);
 }
 if(p==="/agent/status"&&req.method==="GET"){
  if(!auth(req,env))return j({error:"Unauthorized"},401);
  const state=JSON.parse(await env.APEX_QUEUE.get("agent:state")||'{"online":false}');
  return j({online:state.online===true,omniroute:state.omniroute===true,lastSeen:state.lastSeen||null,device:state.device||null});
 }
 return j({error:{message:"Not found"}},404);
}};
