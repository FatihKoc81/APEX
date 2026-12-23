// Native Android one-time owner recruitment; no browser origin or public enrollment web page.
import express from 'express';import {OAuth2Client} from 'google-auth-library';import {createOwnerEnrollment} from './enrollment-core.mjs';
export function ownerEnrollmentFallback({db,clientId,approvedEmail,adminChallengeHash,enabled,now=Date.now,verifyGoogle,publicChallenge,onNativeEnrollment}){
 if(enabled!==true)return null;
 const google=new OAuth2Client();const verify=verifyGoogle??(async token=>(await google.verifyIdToken({idToken:token,audience:clientId})).getPayload());
 const core=createOwnerEnrollment({db,clientId,approvedEmail,adminChallengeHash,now,verifyGoogle:verify,publicChallenge});
 const r=express.Router(),json=express.json({limit:'12kb'}),secure=res=>res.set({'Cache-Control':'no-store','X-Content-Type-Options':'nosniff','Referrer-Policy':'no-referrer'});
 r.post('/owner-test/enroll/challenge',json,async(req,res)=>{try{const nonce=await core.challenge(req.body?.challenge);return secure(res).status(nonce?200:403).json(nonce?{nonce}:{error:'enrollment_denied'});}catch{return secure(res).status(503).json({error:'enrollment_unavailable'});}});
 r.post('/owner-test/enroll/native-verify',json,async(req,res)=>{try{const record=await core.finish(req.body?.idToken,req.body?.nonce);if(!record)return secure(res).status(403).json({error:'enrollment_denied'});if(typeof onNativeEnrollment!=='function')return secure(res).status(200).json({ok:true,routingMarker:record.routingMarker});const session=await onNativeEnrollment({record,idToken:req.body.idToken,nonce:req.body.nonce,ip:req.ip||'unknown'});return secure(res).status(200).json({ok:true,routingMarker:record.routingMarker,...session});}catch{return secure(res).status(503).json({error:'enrollment_unavailable'});}});
 r.use('/owner-test/enroll',(_req,res)=>secure(res).status(404).json({error:'unavailable'}));
 return r;
}
