import { ensureSelfVoice } from "./selfvoice.js";
import dotenv from "dotenv";
dotenv.config();
import { createApp, VERSION } from "./app.js";
import { workerLoop } from "./worker.js";
import { providerConfigs } from "./llm.js";
import { log } from "./logger.js";
import { startKeepAlive } from "./keepalive.js";

const port = Number(process.env.PORT || 8787);
// Keep a copy of the owner's ElevenLabs voice recording (R2) once at start; best effort.
if (process.env.NODE_ENV !== "test" && process.env.ELEVENLABS_API_KEY) setTimeout(() => { void ensureSelfVoice(); }, 15_000);
createApp().listen(port, () => {
  const configured = providerConfigs().filter(c => c.configured).map(c => c.id);
  log.info("server.started", { port, version: VERSION, providers: configured, enrollmentConfigured: Boolean(process.env.APEX_ENROLLMENT_CODE?.trim()) });
  if (!configured.length) log.warn("server.no_providers", { hint: "Render ortamına en az bir sağlayıcı API anahtarı ekleyin" });
});
startKeepAlive();
workerLoop().catch(e => log.error("worker.stopped", { error: String(e?.message || e) }));
