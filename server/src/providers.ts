import dotenv from "dotenv";
import { executeGithubTool, githubToolDefs, type ToolContext } from "./github.js";
import { connectorToolDefs, executeConnectorTool, isConnectorTool } from "./connectorTools.js";
import { executePhoneTool, phoneToolDef } from "./phone.js";
import { log, sanitizeError } from "./logger.js";
import { activeModels, chat, discoverModel, effortStatus, MODEL_GONE_RE, providerConfigs, providerHealth, type Attachment, type ProviderId } from "./llm.js";
dotenv.config();

export type ProviderName = ProviderId;
export type ProviderReply = { provider: ProviderName; text: string };

/** Public provider status. Never includes key values. `provider`/`configured` are kept for older app builds. */
export function providerStatus() {
  // Owner 2026-12-20: removed models are gone from the app's list too, not shown as "Anahtar yok".
  const active = activeModels();
  return providerConfigs().filter(c => active.includes(c.id)).map(c => ({
    provider: c.id,
    label: c.label,
    configured: c.configured,
    sourceEnv: c.keyEnv,
    missing: c.missing,
    model: c.model,
    ...effortStatus(c.id, c.baseUrl),
    ...providerHealth(c.id),
  }));
}

const githubTools = [...githubToolDefs, phoneToolDef];
// Eklentiler (owner 2026-12-20): Kimi's lanes also get the connected services; send/post/add-event become in-app confirmations.
const taskTools = () => [...githubTools, ...connectorToolDefs({ writes: true })];

/** Thrown by the tool loop; `toolsExecuted` tells callers whether a fallback would repeat writes. */
export class ToolLoopError extends Error {
 constructor(public provider:ProviderName,public toolsExecuted:boolean,message:string){ super(message); }
}

/** Tool-calling loop (GitHub tools) on any OpenAI-compatible provider. */
export async function askWithTools(system:string,prompt:string,provider:ProviderName="openai",ctx:ToolContext={}):Promise<string> {
 const cfg=providerConfigs().find(c=>c.id===provider)!;
 if(!cfg || cfg.kind!=="openai" || !cfg.configured) throw new ToolLoopError(provider,false,`${provider} araç çağrısı için yapılandırılmamış`);
 const messages:any[]=[{role:"system",content:system},{role:"user",content:prompt}];
 let finalText="", toolsExecuted=false;
 // Building an app takes several rounds (create repo, write files, check, fix).
 for(let round=0;round<16;round++) {
   let data:any;
   try {
     const send=()=>fetch(`${cfg.baseUrl}/chat/completions`,{method:"POST",signal:AbortSignal.timeout(cfg.id==="kimi"?providerTimeoutMs("kimi"):120_000),headers:{authorization:`Bearer ${cfg.key}`,"content-type":"application/json"},body:JSON.stringify({model:cfg.model,temperature:cfg.id==="kimi"?1:0.1,messages,tools:taskTools(),tool_choice:"auto",...(cfg.id==="amazon_ergo"?{reasoning_effort:"medium",max_tokens:8192}:{})})});
     let response=await send();
     data=await response.json().catch(()=>({}));
     // Retired model (e.g. Groq dropped llama-3.3-70b-versatile): switch to an available one; safe because nothing ran yet in this round.
     if(response.status===404 && MODEL_GONE_RE.test(data.error?.message||"HTTP 404")){
       const next=await discoverModel(cfg,AbortSignal.timeout(15_000),cfg.model);
       if(next && next!==cfg.model){ cfg.model=next; response=await send(); data=await response.json().catch(()=>({})); }
     }
     if(!response.ok) throw new Error(sanitizeError(data.error?.message||`${cfg.label} HTTP ${response.status}`));
   } catch(e:any) { throw new ToolLoopError(provider,toolsExecuted,e?.message||String(e)); }
   const message=data.choices?.[0]?.message; if(!message) throw new ToolLoopError(provider,toolsExecuted,`${cfg.label} boş yanıt verdi`);
   messages.push(message); if(message.content) finalText+=message.content;
   const calls=message.tool_calls||[]; if(!calls.length) return finalText||"(Yürütücü metin yanıtı üretmedi)";
   for(const call of calls) {
     let result:string;
     try { const args=JSON.parse(call.function.arguments||"{}"); result=call.function.name==="phone_command"?await executePhoneTool(args):isConnectorTool(call.function.name)?await executeConnectorTool(call.function.name,args):await executeGithubTool(call.function.name,args,ctx); }
     catch(e:any) { result=JSON.stringify({success:false,error:e.message||String(e)}); }
     toolsExecuted=true;
     // Which tool ran and whether it worked (no arguments or file contents).
     let ok=true; try { ok=JSON.parse(result)?.success!==false; } catch {}
     log.info("executor.tool",{provider,round,tool:call.function.name,ok,bytes:result.length,...(ok?{}:{error:sanitizeError(result,200)})});
     messages.push({role:"tool",tool_call_id:call.id,content:result});
   }
 }
 return finalText+"\nAraç çağrısı tur sınırına ulaşıldı; kalan işlem bir sonraki görev turunda sürdürülecek.";
}
/** Backwards-compatible name. */
export const askOpenAIWithTools=(system:string,prompt:string)=>askWithTools(system,prompt,"openai");

export const providerTimeoutMs=(p:ProviderName)=>p==="kimi"?Number(process.env.KIMI_TIMEOUT_MS||300_000):90_000;

/** Single-provider call (no fallback) used by the task worker's specialist/reviewer lanes. */
export async function askProvider(provider:ProviderName,system:string,prompt:string,attachments:Attachment[]=[]):Promise<ProviderReply> {
 // Owner 2026-12-12: "kimi: Zaman aşımı → openai devraldı". K3.1 Pro thinks at max effort and needs minutes, not 90 s.
 const ms=providerTimeoutMs(provider);
 const r=await chat({provider,strict:true,system,messages:[{role:"user",content:prompt}],attachments,timeoutMs:ms,budgetMs:ms+5_000});
 return {provider,text:r.reply};
}

/** Any-provider call with automatic fallback. */
export async function askAny(system:string,prompt:string,attachments:Attachment[]=[]):Promise<ProviderReply> {
 const r=await chat({system,messages:[{role:"user",content:prompt}],attachments,timeoutMs:90_000,budgetMs:180_000});
 return {provider:r.provider,text:r.reply};
}
