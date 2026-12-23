// Isolated Cloudflare Cron Worker template. Never deploy without explicit owner review.
// One trigger: 0,15 3,9,15,21 * * * (UTC) -> Istanbul 06/12/18/00 plus reconciliation.
export default {
 async fetch(){return new Response('Not found',{status:404});},
 async scheduled(_controller,env,ctx){
  const origin=new URL(env.SOCIAL_GATEWAY_ORIGIN||'');
  if(origin.protocol!=='https:'||origin.hostname!==env.SOCIAL_GATEWAY_HOST||origin.port||origin.pathname!=='/'||origin.search||origin.hash||origin.username||origin.password||!env.SOCIAL_GATEWAY_HOST||!/^[A-Za-z0-9_-]{43,120}$/.test(env.SOCIAL_TICK_SECRET||''))throw Error('social_cron_invalid_configuration');
  const request=new URL('/owner-test/social/tick',origin);
  ctx.waitUntil((async()=>{const r=await fetch(request,{method:'POST',headers:{Authorization:'Bearer '+env.SOCIAL_TICK_SECRET,'Content-Type':'application/json'},body:'{}',redirect:'error',signal:AbortSignal.timeout(780000)});if(!r.ok)throw Error('social_cron_http_'+r.status);await r.text();})());
 }
};
