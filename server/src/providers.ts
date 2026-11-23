import dotenv from "dotenv";
import { executeGithubTool } from "./github.js";
import { chat, providerConfigs, providerHealth, type Attachment, type ProviderId } from "./llm.js";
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

/** OpenAI tool-calling loop used by the long-running task worker (GitHub tools). */
export async function askOpenAIWithTools(system:string,prompt:string):Promise<string> {
 const cfg=providerConfigs().find(c=>c.id==="openai")!;
 if(!cfg.configured) throw new Error("OpenAI API anahtarı yapılandırılmamış");
 const messages:any[]=[{role:"system",content:system},{role:"user",content:prompt}];
 let finalText="";
 for(let round=0;round<8;round++) {
   const response=await fetch(`${cfg.baseUrl}/chat/completions`,{method:"POST",signal:AbortSignal.timeout(120_000),headers:{authorization:`Bearer ${cfg.key}`,"content-type":"application/json"},body:JSON.stringify({model:cfg.model,temperature:0.1,messages,tools:githubTools,tool_choice:"auto"})});
   const data:any=await response.json().catch(()=>({})); if(!response.ok) throw new Error(data.error?.message||`OpenAI HTTP ${response.status}`);
   const message=data.choices?.[0]?.message; if(!message) throw new Error("OpenAI boş yanıt verdi");
   messages.push(message); if(message.content) finalText+=message.content;
   const calls=message.tool_calls||[]; if(!calls.length) return finalText||"(GPT metin yanıtı üretmedi)";
   for(const call of calls) {
     let result:string;
     try { const args=JSON.parse(call.function.arguments||"{}"); result=await executeGithubTool(call.function.name,args); }
     catch(e:any) { result=JSON.stringify({success:false,error:e.message||String(e)}); }
     messages.push({role:"tool",tool_call_id:call.id,content:result});
   }
 }
 return finalText+"\nAraç çağrısı tur sınırına ulaşıldı; kalan işlem bir sonraki görev turunda sürdürülecek.";
}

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
