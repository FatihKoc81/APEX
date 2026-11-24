import dotenv from "dotenv";
import { executeGithubTool } from "./github.js";
import { sanitizeError } from "./logger.js";
import { chat, discoverModel, MODEL_GONE_RE, providerConfigs, providerHealth, type Attachment, type ProviderId } from "./llm.js";
dotenv.config();

export type ProviderName = ProviderId;
export type ProviderReply = { provider: ProviderName; text: string };

/** Public provider status. Never includes key values. `provider`/`configured` are kept for older app builds. */
export function providerStatus() {
  return providerConfigs().map(c => ({
    provider: c.id,
    label: c.label,
    configured: c.configured,
    sourceEnv: c.keyEnv,
    missing: c.missing,
    model: c.model,
    ...providerHealth(c.id),
  }));
}

const githubTools = [
 {type:"function",function:{name:"read_file",description:"Read a text file from the configured GitHub repository. Only approved project paths are allowed.",parameters:{type:"object",properties:{path:{type:"string"}},required:["path"],additionalProperties:false}}},
 {type:"function",function:{name:"write_file",description:"Create or update a text file in the configured GitHub repository. Provide the complete new file content. Changes are committed to the configured branch.",parameters:{type:"object",properties:{path:{type:"string"},content:{type:"string"},message:{type:"string"}},required:["path","content","message"],additionalProperties:false}}},
 {type:"function",function:{name:"dispatch_workflow",description:"Dispatch an existing GitHub Actions workflow file on the configured branch.",parameters:{type:"object",properties:{workflow:{type:"string"},inputs:{type:"object"}},required:["workflow"],additionalProperties:false}}}
] as const;

/** Thrown by the tool loop; `toolsExecuted` tells callers whether a fallback would repeat writes. */
export class ToolLoopError extends Error {
 constructor(public provider:ProviderName,public toolsExecuted:boolean,message:string){ super(message); }
}

/** Tool-calling loop (GitHub tools) on any OpenAI-compatible provider. */
export async function askWithTools(system:string,prompt:string,provider:ProviderName="openai"):Promise<string> {
 const cfg=providerConfigs().find(c=>c.id===provider)!;
 if(!cfg || cfg.kind!=="openai" || !cfg.configured) throw new ToolLoopError(provider,false,`${provider} araç çağrısı için yapılandırılmamış`);
 const messages:any[]=[{role:"system",content:system},{role:"user",content:prompt}];
 let finalText="", toolsExecuted=false;
 for(let round=0;round<8;round++) {
   let data:any;
   try {
     const send=()=>fetch(`${cfg.baseUrl}/chat/completions`,{method:"POST",signal:AbortSignal.timeout(120_000),headers:{authorization:`Bearer ${cfg.key}`,"content-type":"application/json"},body:JSON.stringify({model:cfg.model,temperature:0.1,messages,tools:githubTools,tool_choice:"auto"})});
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
     try { const args=JSON.parse(call.function.arguments||"{}"); result=await executeGithubTool(call.function.name,args); }
     catch(e:any) { result=JSON.stringify({success:false,error:e.message||String(e)}); }
     toolsExecuted=true;
     messages.push({role:"tool",tool_call_id:call.id,content:result});
   }
 }
 return finalText+"\nAraç çağrısı tur sınırına ulaşıldı; kalan işlem bir sonraki görev turunda sürdürülecek.";
}
/** Backwards-compatible name. */
export const askOpenAIWithTools=(system:string,prompt:string)=>askWithTools(system,prompt,"openai");

/** Single-provider call (no fallback) used by the task worker's specialist/reviewer lanes. */
export async function askProvider(provider:ProviderName,system:string,prompt:string,attachments:Attachment[]=[]):Promise<ProviderReply> {
 const r=await chat({provider,strict:true,system,messages:[{role:"user",content:prompt}],attachments,timeoutMs:90_000,budgetMs:95_000});
 return {provider,text:r.reply};
}

/** Any-provider call with automatic fallback. */
export async function askAny(system:string,prompt:string,attachments:Attachment[]=[]):Promise<ProviderReply> {
 const r=await chat({system,messages:[{role:"user",content:prompt}],attachments,timeoutMs:90_000,budgetMs:180_000});
 return {provider:r.provider,text:r.reply};
}
