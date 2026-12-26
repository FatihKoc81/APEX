// HTTP side of the owner bridge; what it allows and how a caller is recognised is in bridge-core.mjs.
import express from 'express';
import {createHash} from 'node:crypto';
import {createBridgeAuth,createBridgeRpc} from './bridge-core.mjs';
export {createBridgeRpc};
const b64=/^[A-Za-z0-9_-]+$/;
export function mountOwnerBridge({router,run,auth=createBridgeAuth()}){
 const send=(res,status,body)=>res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff'}).status(status).json(body);
 router.post('/owner-test/bridge/rpc',async(req,res,next)=>{
  // The signature is checked before the body is read, so nobody else can make this server buffer or run anything.
  try{const h={time:req.header('x-apex-time'),nonce:req.header('x-apex-nonce'),digest:req.header('x-apex-digest'),signature:req.header('x-apex-signature')};if(!await auth(h))return send(res,401,{error:'owner_auth_required'});res.locals.digest=h.digest;return next();}
  catch{return send(res,503,{error:'owner_test_unavailable'});}
 },express.raw({type:()=>true,limit:'1500kb'}),async(req,res)=>{
  const body=Buffer.isBuffer(req.body)?req.body:Buffer.alloc(0);
  if(createHash('sha256').update(body).digest('base64url')!==res.locals.digest)return send(res,401,{error:'owner_auth_required'});
  let j;try{j=JSON.parse(body.toString('utf8'));}catch{return send(res,400,{error:'invalid_request'});}
  try{const r=await run(j?.method,j?.args&&typeof j.args==='object'?j.args:{});
   if(r?.file)return res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Content-Type':r.type??'application/zip'}).status(200).send(r.file);
   return send(res,200,{ok:true,result:r??null});}
  catch(e){const code=String(e?.code??'');console.warn('[owner-test/bridge]',{method:String(j?.method).slice(0,40),code:b64.test(code)?code.slice(0,60):'failed'});return send(res,200,{ok:false,error:{code:/^[a-z0-9_:-]{1,80}$/.test(code)?code:'bridge_failed',...(Number.isSafeInteger(e?.cost)?{cost:e.cost}:{})}});}
 });
}
