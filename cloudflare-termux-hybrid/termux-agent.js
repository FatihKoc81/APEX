#!/data/data/com.termux/files/usr/bin/node
// APEX Termux Local Power Module — safe allow-listed commands only.
const BASE=(process.env.APEX_WORKER_URL||"").replace(/\/$/,"");
const TOKEN=process.env.APEX_DEVICE_TOKEN||"";
const OMNI=(process.env.OMNIROUTE_URL||"http://127.0.0.1:8080").replace(/\/$/,"");
const INTERVAL=Number(process.env.APEX_POLL_MS||4000);
if(!BASE||!TOKEN){console.error("APEX_WORKER_URL ve APEX_DEVICE_TOKEN ayarlanmalı.");process.exit(1);}
const headers={"Authorization":"Bearer "+TOKEN,"Content-Type":"application/json"};
async function request(path,body){const r=await fetch(BASE+path,{method:"POST",headers,body:JSON.stringify(body||{})});if(!r.ok)throw new Error("Worker HTTP "+r.status);return r.json();}
async function omniHealth(){try{const r=await fetch(OMNI+"/health",{signal:AbortSignal.timeout(1200)});return r.ok;}catch{return false;}}
async function runCommand(command){
 const {execFile}=await import("node:child_process");
 const {promisify}=await import("node:util");const run=promisify(execFile);
 const table={
  device_status:["uname",["-a"]],
  battery_status:["termux-battery-status",[]],
  storage_status:["df",["-h","/data"]],
  wifi_status:["termux-wifi-connectioninfo",[]],
  termux_info:["termux-info",[]]
 };
 if(!table[command])throw new Error("Komut izin listesinde değil");
 const [bin,args]=table[command];const out=await run(bin,args,{timeout:8000,maxBuffer:12000});
 return (out.stdout||out.stderr||"Komut tamamlandı").slice(0,10000);
}
async function runOmni(task){
 const r=await fetch(OMNI+"/v1/chat/completions",{method:"POST",headers:{"Content-Type":"application/json","Authorization":"Bearer "+(process.env.OMNIROUTE_API_KEY||"local-omniroute")},body:JSON.stringify({model:task.model||"auto",messages:task.messages,stream:false}),signal:AbortSignal.timeout(20000)});
 const d=await r.json().catch(()=>({}));if(!r.ok)throw new Error(d.error?.message||"OmniRoute HTTP "+r.status);
 const content=d.choices?.[0]?.message?.content;if(typeof content!=="string")throw new Error("OmniRoute yanıtı boş");
 return {content,model:d.model||task.model||"local-omniroute"};
}
async function loop(){
 while(true){
  try{
   const omni=await omniHealth();
   await request("/agent/heartbeat",{device:"Android Termux",omniroute:omni});
   const {task}=await request("/agent/poll",{});
   if(task){
    try{
     const result=task.type==="omniroute_chat"?await runOmni(task):await runCommand(task.command);
     await request("/agent/result",{id:task.id,ok:true,content:typeof result==="string"?result:result.content,model:result.model||""});
    }catch(e){await request("/agent/result",{id:task.id,ok:false,error:String(e.message||e)});}
   }
  }catch(e){console.error(new Date().toISOString(),e.message||e);}
  await new Promise(r=>setTimeout(r,INTERVAL));
 }
}
console.log("APEX yerel güç modülü başladı:",BASE);
loop();
