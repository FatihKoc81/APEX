// Mount only in reviewed, isolated owner gateway. Do NOT mount in personal or public Play by default.
import express from 'express';
import {createSocialStore,createSocialScheduler,createSocialHandler} from './core.mjs';
export function mountSocialStudio({
 db, ownerStore, ownerHash, secretKey, bindings={}, adapters={}, putPublicMedia,
 savePreview, getPreview, env=process.env
}){
 if(env.APEX_SOCIAL_TEST_ENABLED!=='true')return null;
 if(env.APEX_OWNER_TEST_GATEWAY_ENABLED!=='true')throw Error('social_owner_gateway_required');
 const store=createSocialStore({db,secretKey,ownerHash});
 const scheduler=createSocialScheduler({store,bindings,adapters,putPublicMedia,savePreview,
 liveAllowed:env.APEX_SOCIAL_TEST_LIVE_ENABLED==='true'});
 const handler=createSocialHandler({scheduler,authorizeOwner:token=>ownerStore.auth(token),tickSecret:env.APEX_SOCIAL_TICK_SECRET});
 const router=express.Router(),parse=express.json({limit:'12kb'}),token=req=>/^Bearer ([A-Za-z0-9_.-]{1,160})$/.exec(req.header('authorization')||'')?.[1];
 async function route(req,res){try{
 const v=await handler({method:req.method,path:req.path,token:token(req),body:req.body??{}});
 res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}).status(v.status).json(v.body);
 }catch{res.set('Cache-Control','no-store').status(503).json({error:'social_service_unavailable'});}}
 router.get('/status',route);router.post('/configure',parse,route);router.post('/preview',parse,route);
 router.post('/tick',parse,route);
 router.get('/preview/:id',async(req,res)=>{try{
 const t=token(req),id=req.params.id;if(!t||!/^apxownertest1\.[A-Za-z0-9_-]{43}$/.test(t)||!await ownerStore.auth(t))return res.status(401).end();
 if(!getPreview||!/^preview-\d{4}-\d{2}-\d{2}T\d{2}$/.test(id))return res.status(404).end();
 const r=(await store.snapshot()).slots[id];if(r?.phase!=='dry_run_complete')return res.status(404).end();
 const blob=await getPreview(id);if(!Buffer.isBuffer(blob)||blob.length>28*1024*1024||blob.length<16)return res.status(404).end();
 return res.set({'Cache-Control':'private, no-store','Content-Type':'video/mp4','X-Content-Type-Options':'nosniff'}).send(blob);
 }catch{return res.status(503).end();}});
 router.use((_req,res)=>res.status(404).json({error:'unavailable'}));
 return router;
}
