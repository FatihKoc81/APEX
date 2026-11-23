import express from "express";
import cors from "cors";
import dotenv from "dotenv";
import { createTask,getTask,setTaskControl,workerLoop } from "./worker.js";
import { providerStatus } from "./providers.js";
import { enrollDevice,listDevices,requireAdmin,requireDevice,revokeDevice } from "./auth.js";
dotenv.config();
const app=express(); app.set("trust proxy",1); app.use(cors()); app.use(express.json({limit:"12mb"}));
app.get("/health",(_req,res)=>res.json({ok:true,service:"APEX"}));
// Device enrollment requires the server-side invite code (APEX_ENROLLMENT_CODE).
// The former unauthenticated /auth/claim handed a token to any caller and was removed.
const enrollAttempts=new Map<string,{count:number;resetAt:number}>();
app.get("/auth/status",(_req,res)=>res.json({enrollmentConfigured:Boolean(process.env.APEX_ENROLLMENT_CODE?.trim())}));
app.post("/auth/enroll",(req,res)=>{
 const key=String(req.ip||"unknown"),now=Date.now();
 const bucket=enrollAttempts.get(key);
 if(!bucket||bucket.resetAt<=now) enrollAttempts.set(key,{count:1,resetAt:now+15*60_000});
 else if(++bucket.count>10) return res.status(429).json({error:"Çok fazla deneme. Daha sonra tekrar deneyin."});
 const invite=String(req.body?.inviteCode||"");
 if(!invite) return res.status(400).json({error:"Davet kodu gerekli"});
 const enrolled=enrollDevice(invite,String(req.body?.deviceName||"Android cihaz"));
 if(!enrolled) return res.status(403).json({error:"Davet kodu geçersiz veya sunucuda tanımlı değil"});
 return res.status(201).json(enrolled);
});
app.get("/providers",requireDevice,(_req,res)=>res.json(providerStatus()));
app.post("/tasks",requireDevice,(req,res)=>{
 const instruction=String(req.body?.instruction||"").trim();
 if(!instruction) return res.status(400).json({error:"instruction zorunlu"});
 const attachments=Array.isArray(req.body?.attachments)?req.body.attachments:[];
 const id=createTask(instruction,attachments); return res.status(202).json({id,status:"queued"});
});
app.get("/tasks/:id",requireDevice,(req,res)=>{const t=getTask(String(req.params.id)); return t?res.json(t):res.status(404).json({error:"not found"});});
app.post("/tasks/:id/:action",requireDevice,(req,res)=>{
 const action=String(req.params.action);
 if(!["pause","resume","cancel"].includes(action)) return res.status(400).json({error:"invalid action"});
 return setTaskControl(String(req.params.id),action as any)?res.json({ok:true}):res.status(404).json({error:"not found"});
});
app.get("/admin/devices",requireAdmin,(_req,res)=>res.json(listDevices()));
app.post("/admin/devices/:id/revoke",requireAdmin,(req,res)=>revokeDevice(String(req.params.id))?res.json({ok:true}):res.status(404).json({error:"device not found or already revoked"}));
const port=Number(process.env.PORT||8787);
app.listen(port,()=>console.log(`NEXORA API listening on ${port}`));
workerLoop().catch(e=>console.error("worker stopped",e));
