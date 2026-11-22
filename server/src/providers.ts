import dotenv from "dotenv";
import { executeGithubTool } from "./github.js";
dotenv.config();

export type ProviderName = "freellmapi" | "openai" | "openrouter" | "gemini" | "kimi" | "deepseek";
export type ProviderReply = { provider: ProviderName; text: string };

const freeLlmApiKey = process.env.FREELLMAPI_API_KEY?.trim() || "";
const freeLlmApiBase = (process.env.FREELLMAPI_BASE_URL || "").trim().replace(/\/+$/, "");
const freeLlmApiModel = process.env.FREELLMAPI_MODEL?.trim() || "auto";
const openrouterKey = process.env.OPENROUTER_API_KEY?.trim() || "";
const openrouterModel = process.env.OPENROUTER_MODEL?.trim() || "openrouter/free";
const openrouterIsFree = openrouterModel === "openrouter/free" || openrouterModel.endsWith(":free");
const freeLlmApiUrl = freeLlmApiBase
  ? (freeLlmApiBase.endsWith("/v1") ? freeLlmApiBase : freeLlmApiBase + "/v1") + "/chat/completions"
  : "";

export function providerStatus() {
  return [
    { provider: "freellmapi", configured: Boolean(freeLlmApiKey && freeLlmApiUrl), sourceEnv: freeLlmApiKey && freeLlmApiUrl ? "FREELLMAPI_BASE_URL + FREELLMAPI_API_KEY" : null, model: freeLlmApiModel },
    { provider: "openrouter", configured: Boolean(openrouterKey && openrouterIsFree), sourceEnv: openrouterKey && openrouterIsFree ? "OPENROUTER_API_KEY" : null, model: openrouterModel },
    { provider: "openai", configured: false, sourceEnv: null, model: "disabled in zero-cost mode" },
    { provider: "gemini", configured: false, sourceEnv: null, model: "disabled in zero-cost mode" },
    { provider: "kimi", configured: false, sourceEnv: null, model: "disabled in zero-cost mode" },
    { provider: "deepseek", configured: false, sourceEnv: null, model: "disabled in zero-cost mode" },
    { provider: "omniroute", configured: false, sourceEnv: null, model: "disabled in zero-cost mode" }
  ];
}

const githubTools = [
 {type:"function",function:{name:"read_file",description:"Read a text file from the configured GitHub repository. Only approved project paths are allowed.",parameters:{type:"object",properties:{path:{type:"string"}},required:["path"],additionalProperties:false}}},
 {type:"function",function:{name:"write_file",description:"Create or update a text file in the configured GitHub repository. Provide the complete new file content. Changes are committed to the configured branch.",parameters:{type:"object",properties:{path:{type:"string"},content:{type:"string"},message:{type:"string"}},required:["path","content","message"],additionalProperties:false}}},
 {type:"function",function:{name:"dispatch_workflow",description:"Dispatch an existing GitHub Actions workflow file on the configured branch.",parameters:{type:"object",properties:{workflow:{type:"string"},inputs:{type:"object"}},required:["workflow"],additionalProperties:false}}}
] as const;

const targets = [
  ...(freeLlmApiKey && freeLlmApiUrl ? [{url:freeLlmApiUrl,key:freeLlmApiKey,model:freeLlmApiModel,name:"FreeLLMAPI"}] : []),
  ...(openrouterKey && openrouterIsFree ? [{url:"https://openrouter.ai/api/v1/chat/completions",key:openrouterKey,model:openrouterModel,name:"OpenRouter Free"}] : [])
];

export async function askOpenRouterWithTools(system: string, prompt: string): Promise<string> {
  if (!targets.length) throw new Error("Ücretsiz sağlayıcı yapılandırılmamış. Ücretli sağlayıcıya geçiş güvenlik nedeniyle kapalı.");
  const messages: any[] = [{role:"system",content:system},{role:"user",content:prompt}];
  let finalText = "";
  let targetIndex = 0;
  let lastError = "";
  for (let round=0; round<8; round++) {
    let data: any = null;
    let selected = false;
    for (let attempt=0; attempt<targets.length; attempt++) {
      const target = targets[targetIndex];
      const headers: Record<string,string> = {authorization:"Bearer " + target.key,"content-type":"application/json"};
      if (target.name.startsWith("OpenRouter")) {
        headers["HTTP-Referer"]=process.env.APP_URL || "https://github.com/FatihKoc81/APEX";
        headers["X-Title"]="APEX";
      }
      try {
        const candidate = await fetch(target.url, {method:"POST",headers,body:JSON.stringify({model:target.model,temperature:0.1,messages,tools:githubTools,tool_choice:"auto"})});
        const candidateData: any = await candidate.json();
        if (!candidate.ok) {
          lastError = target.name + ": " + (candidateData.error?.message || ("HTTP " + candidate.status));
          targetIndex = (targetIndex + 1) % targets.length;
          continue;
        }
        data = candidateData;
        selected = true;
        break;
      } catch (error: any) {
        lastError = target.name + ": " + (error?.message || String(error));
        targetIndex = (targetIndex + 1) % targets.length;
      }
    }
    if (!selected || !data) throw new Error("Ücretsiz sağlayıcılar yanıt vermedi; ücretli geçiş yapılmadı. Son hata: " + lastError);
    const target = targets[targetIndex];
    const message=data.choices?.[0]?.message;
    if (!message) {
      lastError = target.name + " boş yanıt verdi";
      targetIndex = (targetIndex + 1) % targets.length;
      continue;
    }
    messages.push(message);
    if (message.content) finalText += message.content;
    const calls=message.tool_calls || [];
    if (!calls.length) return finalText || "(" + target.name + " metin yanıtı üretmedi)";
    for (const call of calls) {
      let result: string;
      try {
        const args=JSON.parse(call.function.arguments || "{}");
        result=await executeGithubTool(call.function.name,args);
      } catch(e: any) { result=JSON.stringify({success:false,error:e.message || String(e)}); }
      messages.push({role:"tool",tool_call_id:call.id,content:result});
    }
  }
  return finalText + "\nAraç çağrısı tur sınırına ulaşıldı; kalan işlem sonraki görev turunda sürdürülecek.";
}

export async function askProvider(provider: ProviderName, system: string, prompt: string, attachments:{name:string;mimeType:string;data:string}[]=[]): Promise<ProviderReply> {
  let url: string;
  let key: string;
  let model: string;
  if (provider === "freellmapi") {
    if (!freeLlmApiKey || !freeLlmApiUrl) throw new Error("FreeLLMAPI BASE_URL veya API_KEY eksik");
    url = freeLlmApiUrl; key = freeLlmApiKey; model = freeLlmApiModel;
  } else if (provider === "openrouter" && openrouterKey && openrouterIsFree) {
    url = "https://openrouter.ai/api/v1/chat/completions"; key = openrouterKey; model = openrouterModel;
  } else {
    throw new Error(provider + " doğrudan sağlayıcısı sıfır ücret modunda devre dışı. Ücretli servise geçiş yapılmadı.");
  }
  const headers: Record<string,string>={authorization:"Bearer " + key,"content-type":"application/json"};
  if (provider === "openrouter") {
    headers["HTTP-Referer"]=process.env.APP_URL || "https://github.com/FatihKoc81/APEX";
    headers["X-Title"]="APEX";
  }
  const content:any[]=[{type:"text",text:prompt}];
  for (const attachment of attachments) {
    if (!attachment.mimeType.startsWith("image/")) {
      content.push({type:"text",text:`Ek dosya: ${attachment.name} (${attachment.mimeType}); bu dosya türü henüz görsel analizine dönüştürülemiyor.`});
      continue;
    }
    content.push({type:"image_url",image_url:{url:`data:${attachment.mimeType};base64,${attachment.data}`}});
  }
  const userContent=attachments.length?content:prompt;
  const response=await fetch(url,{method:"POST",headers,body:JSON.stringify({model,temperature:0.2,messages:[{role:"system",content:system},{role:"user",content:userContent}]})});
  const data: any=await response.json();
  if (!response.ok) throw new Error(data.error?.message || `${provider} HTTP ${response.status}`);
  return {provider,text:data.choices?.[0]?.message?.content || ""};
}
