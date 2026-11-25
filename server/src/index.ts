import dotenv from "dotenv";
dotenv.config();
import { createApp, VERSION } from "./app.js";
import { workerLoop } from "./worker.js";
import { providerConfigs } from "./llm.js";
import { log } from "./logger.js";
import { startKeepAlive } from "./keepalive.js";

const port = Number(process.env.PORT || 8787);
createApp().listen(port, () => {
  const configured = providerConfigs().filter(c => c.configured).map(c => c.id);
  log.info("server.started", { port, version: VERSION, providers: configured, enrollmentConfigured: Boolean(process.env.APEX_ENROLLMENT_CODE?.trim()) });
  if (!configured.length) log.warn("server.no_providers", { hint: "Render ortamına en az bir sağlayıcı API anahtarı ekleyin" });
});
startKeepAlive();
workerLoop().catch(e => log.error("worker.stopped", { error: String(e?.message || e) }));
