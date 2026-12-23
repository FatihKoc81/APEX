import express from 'express';
const idPattern=/^job_[A-Za-z0-9_-]{43}$/;const mimeTypes=new Set(['audio/mpeg','audio/wav','audio/mp4','audio/x-wav','video/mp4']);
export function ownerMediaJobsRouter({store,dubbing,video}){
 const r=express.Router(),json=express.json({limit:'12kb'});const token=req=>/^Bearer (apxownertest1\.[A-Za-z0-9_-]{43})$/.exec(req.header('authorization')||'')?.[1];
 const secure=(res)=>res.set({'Cache-Control':'private, no-store','X-Content-Type-Options':'nosniff'});
 async function auth(req,res,next){try{if(!token(req)||!await store.auth(token(req)))return secure(res).status(401).json({error:'owner_auth_required'});next();}catch{return secure(res).status(503).json({error:'owner_test_unavailable'});}}
 const fail=(res,status,error)=>secure(res).status(status).json({error});
 r.get('/owner-test/media/jobs',auth,async(req,res)=>{try{return secure(res).json({jobs:await store.listMediaJobs(token(req))});}catch{return fail(res,503,'media_job_unavailable');}});
 async function start(req,res,kind,validate,execute){let id;const t=token(req);try{if(!await validate())return fail(res,400,'media_input_or_consent_invalid');id=await store.createMediaJob(t,kind);if(!id)return fail(res,429,'quota_or_concurrency_limit');if(!await store.auth(t))return fail(res,401,'owner_auth_required');const provider=await execute();if(!await store.attachMediaJob(t,id,provider))return fail(res,503,'media_job_unconfirmed');return secure(res).status(202).json({id,status:'queued'});}catch{return fail(res,503,'media_job_unavailable');}finally{if(id)await store.release(t,id).catch(()=>{});}}
 r.post('/owner-test/dubbing',auth,express.raw({type:req=>mimeTypes.has((req.headers['content-type']||'').split(';')[0]),limit:'8mb'}),async(req,res)=>{const mime=(req.headers['content-type']||'').split(';')[0];await start(req,res,'dubbing',()=>req.header('x-apex-rights-consent')==='true'&&req.header('x-apex-cost-consent')==='true'&&dubbing.configured()&&dubbing.validate(req.body,mime),()=>dubbing.start(req.body,mime));});
 r.post('/owner-test/video',auth,json,async(req,res)=>{await start(req,res,'video',()=>video.configured()&&req.body?.approvePaid===true&&typeof req.body.prompt==='string'&&req.body.prompt.trim().length>0&&req.body.prompt.length<=1000,()=>video.start(req.body.prompt));});
 for(const [kind,provider,mime]of [['dubbing',dubbing,'audio/flac'],['video',video,'video/mp4']]){
  r.get('/owner-test/'+kind+'/:id',auth,async(req,res)=>{try{if(!idPattern.test(req.params.id))return fail(res,404,'job_not_found');const row=await store.readMediaJob(token(req),req.params.id,kind);if(!row)return fail(res,404,'job_not_found');const status=await provider.status(row.payload);return secure(res).json({id:req.params.id,status});}catch{return fail(res,503,'media_job_unavailable');}});
  r.get('/owner-test/'+kind+'/:id/file',auth,async(req,res)=>{try{if(!idPattern.test(req.params.id))return fail(res,404,'job_not_found');const row=await store.readMediaJob(token(req),req.params.id,kind);if(!row)return fail(res,404,'job_not_found');const bytes=await provider.download(row.payload);if(!await store.auth(token(req)))return fail(res,401,'owner_auth_required');return secure(res).type(mime).send(bytes);}catch{return fail(res,503,'media_output_unavailable');}});
 }
 return r;
}
