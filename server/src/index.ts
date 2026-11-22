import express from "express";
import cors from "cors";
import dotenv from "dotenv";
import { createTask,getTask,setTaskControl,workerLoop } from "./worker.js";
import { providerStatus } from "./providers.js";
import { enrollFirstDevice,listDevices,requireAdmin,requireDevice,revokeDevice } from "./auth.js";
dotenv.config();
const app=express(); app.use(cors()); app.use(express.json({limit:"12mb"}));
app.get("/health",(_req,res)=>res.json({ok:true,service:"APEX"}));
app.post("/auth/claim",(req,res)=>{
 const claimed=enrollFirstDevice(String(req.body?.deviceName||"APEX kişisel telefon"));
 if(!claimed)return res.status(409).json({error:"APEX başka bir cihaza zaten bağlanmış"});
 return res.status(201).json(claimed);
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
