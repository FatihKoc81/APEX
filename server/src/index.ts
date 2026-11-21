import express from "express";
import cors from "cors";
import dotenv from "dotenv";
import { createTask,getTask,setTaskControl,workerLoop } from "./worker.js";
import { providerStatus } from "./providers.js";
import { enrollDevice,listDevices,requireAdmin,requireDevice,requireStudioOwner,revokeDevice } from "./auth.js";
import { createStudioJob,getStudioJob,listStudioJobs,recordStudioRenderWebhook,studioConfig,studioWebhookAuthorized } from "./studio.js";
dotenv.config();
const app=express(); app.use(cors({origin:false})); app.use(express.json({limit:"12mb"}));
app.get("/health",(_req,res)=>res.json({ok:true,service:"APEX"}));
app.get("/auth/status",(_req,res)=>res.json({enrollmentConfigured:Boolean(process.env.APEX_ENROLLMENT_CODE?.trim())}));
app.post("/studio/trigger/hourly",(req,res)=>{
 const secret=String(req.header("x-studio-hook")||"");
 if(!studioWebhookAuthorized(secret))return res.status(403).json({error:"Studio webhook yetkisi geçersiz"});
 const id=createStudioJob({mode:"hourly",durationSeconds:60});
 return res.status(202).json({id,status:"queued",message:"Saatlik video görevi kuyruğa alındı"});
});
app.post("/studio/webhooks/creatomate",(req,res)=>{
 const secret=String(req.header("x-studio-hook")||"");
 if(!studioWebhookAuthorized(secret))return res.status(403).json({error:"Studio webhook yetkisi geçersiz"});
 return recordStudioRenderWebhook(req.body)?res.status(200).json({ok:true}):res.status(400).json({error:"jobId metadata gerekli"});
});
app.post("/auth/enroll",(req,res)=>{
 const invite=String(req.body?.inviteCode||""),name=String(req.body?.deviceName||"Android cihaz");
 if(!invite)return res.status(400).json({error:"Davet kodu gerekli"});
 const enrolled=enrollDevice(invite,name);
 if(!enrolled)return res.status(403).json({error:"Davet kodu geçersiz veya sunucuda tanımlı değil"});
 return res.status(201).json(enrolled);
});
app.use("/studio",requireStudioOwner);
app.get("/providers",requireDevice,(_req,res)=>res.json(providerStatus()));
app.get("/studio/config",(_req,res)=>res.json(studioConfig()));
app.get("/studio/jobs",(req,res)=>res.json(listStudioJobs(Number(req.query.limit)||30)));
app.post("/studio/jobs",(req,res)=>{
 const topic=String(req.body?.topic||"").trim();
 const id=createStudioJob({mode:"custom",topic,durationSeconds:Number(req.body?.durationSeconds)||60,aspectRatio:String(req.body?.aspectRatio||"9:16"),platforms:Array.isArray(req.body?.platforms)?req.body.platforms.map(String):undefined,referenceUri:String(req.body?.referenceUri||"")});
 return res.status(202).json({id,status:"queued"});
});
app.get("/studio/jobs/:id",(req,res)=>{
 const job=getStudioJob(String(req.params.id));
 return job?res.json(job):res.status(404).json({error:"studio job not found"});
});
app.post("/tasks",requireDevice,(req,res)=>{
 const instruction=String(req.body?.instruction||"").trim();
 if(!instruction)return res.status(400).json({error:"instruction zorunlu"});
 const attachments=Array.isArray(req.body?.attachments)?req.body.attachments:[];
 const id=createTask(instruction,attachments); return res.status(202).json({id,status:"queued"});
});
app.get("/tasks/:id",requireDevice,(req,res)=>{const t=getTask(String(req.params.id));return t?res.json(t):res.status(404).json({error:"not found"});});
app.post("/tasks/:id/:action",requireDevice,(req,res)=>{
 const action=String(req.params.action);
 if(!["pause","resume","cancel"].includes(action))return res.status(400).json({error:"invalid action"});
 return setTaskControl(String(req.params.id),action as any)?res.json({ok:true}):res.status(404).json({error:"not found"});
});
app.get("/admin/devices",requireAdmin,(_req,res)=>res.json(listDevices()));
app.post("/admin/devices/:id/revoke",requireAdmin,(req,res)=>revokeDevice(String(req.params.id))?res.json({ok:true}):res.status(404).json({error:"device not found or already revoked"}));
const port=Number(process.env.PORT||8787); app.listen(port,()=>console.log(`APEX API listening on ${port}`));
workerLoop().catch(e=>console.error("worker stopped",e));
