// One picture from Nano Banana 3 through OpenRouter's Image API, with the same key and credit as Ergo, Muse and Opus.
// https://openrouter.ai/docs/guides/overview/multimodal/image-generation (read 2026-12-30): POST /api/v1/images, inline base64 by
// default, usage.cost is what the call was billed; a failed generation is not billed.
export const IMAGE_MODEL='google/gemini-nano-banana-3',IMAGE_URL='https://openrouter.ai/api/v1/images';
// 1K picture: about 1,120 output tokens at 30 USD a million, 0.034 USD; the rest is room for a long description and thinking.
export const IMAGE_CEILING=120000;
const fail=(code,cost)=>Object.assign(Error(code),{code,cost}),statusCode=s=>s===401||s===403?'provider_auth':s===402?'provider_balance':s===429?'provider_rate_limit':s===404?'provider_model_unavailable':s>=500?'provider_upstream':'provider_request_rejected';
export const secretText=/\b(?:sk-[A-Za-z0-9_-]{18,}|gh[pousr]_[A-Za-z0-9]{20,}|AKIA[A-Z0-9]{16}|AIza[0-9A-Za-z_-]{30,}|-----BEGIN [A-Z ]*PRIVATE KEY-----)/;
export async function openrouterImage({key,prompt,fetchImpl=fetch}){
 if(typeof key!=='string'||!key)throw fail('provider_not_configured',0);
 if(typeof prompt!=='string'||!prompt.trim()||Buffer.byteLength(prompt)>6000||secretText.test(prompt))throw fail('input_too_large_or_secret',0);
 let r;try{r=await fetchImpl(IMAGE_URL,{method:'POST',redirect:'error',signal:AbortSignal.timeout(170000),headers:{'content-type':'application/json',Authorization:'Bearer '+key},body:JSON.stringify({model:IMAGE_MODEL,prompt,n:1,resolution:'1K',output_format:'png'})});}catch{throw fail('provider_network');}
 if(!r.ok){await r.body?.cancel?.().catch?.(()=>{});throw fail(statusCode(r.status),0);}
 let j;try{j=await r.json();}catch{throw fail('provider_response_invalid');}
 const cost=typeof j?.usage?.cost==='number'&&Number.isFinite(j.usage.cost)&&j.usage.cost>=0?Math.ceil(j.usage.cost*1e6):undefined,row=j?.data?.[0];
 if(typeof row?.b64_json!=='string'||row.b64_json.length>8*1024*1024)throw fail('provider_response_invalid',cost);
 return {b64:row.b64_json,cost,estimated:cost===undefined,model:IMAGE_MODEL};
}
