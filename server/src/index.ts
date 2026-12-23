import { saveSelfVoiceToKaggle, ensureSelfVoice } from "./selfvoice.js";
import { ownVoiceConfigured, syncOwnVoice } from "./ownvoice.js";
import { syncProClone } from "./proclone.js";
import { generateToneSamples, importAllVoices, listSamples } from "./voicelib.js";
import dotenv from "dotenv";
dotenv.config();
import { createApp, VERSION } from "./app.js";
import { attachOwnerRealtimeUpgrade } from "./ownerTest/realtime.mjs";
import { workerLoop } from "./worker.js";
import { providerConfigs } from "./llm.js";
import { log } from "./logger.js";
import { startKeepAlive } from "./keepalive.js";
import { restoreActiveTasks, startTaskBackups } from "./taskstore.js";
import { startIssueJobs } from "./issuejobs.js";

const port = Number(process.env.PORT || 8787);
// Keep a copy of the owner's ElevenLabs voice recording (R2) once at start; best effort.
// …and hand it once to ses-klonu-kaggle.yml, which keeps it as the private Kaggle dataset <user>/apex-ses-klonu.
if (process.env.NODE_ENV !== "test" && (process.env.ELEVENLABS_API_KEY || process.env.SES_KLONU_KEY)) setTimeout(() => { void saveSelfVoiceToKaggle(); }, 15_000);
// APEX Ses (Modal GPU): the owner's recording + saved pieces are sent once per version.
// Owner 2026-12-08: every recording of his voice (own file, ElevenLabs samples) goes into the library once; then APEX Ses gets them.
if (process.env.NODE_ENV !== "test" && (process.env.ELEVENLABS_API_KEY || process.env.SES_KLONU_KEY)) setTimeout(() => {
  void ensureSelfVoice()
    .then(() => importAllVoices())   // same audio is kept once, so a restart only adds what is new
    .then(async () => { if (process.env.ELEVENLABS_API_KEY && !(await listSamples()).some(s => s.source === "eleven-tts")) await generateToneSamples(); })
    .catch(() => undefined)
    .then(() => { if (ownVoiceConfigured()) void syncOwnVoice(); })
    // APEX Klon (owner 2026-12-10): trains the professional clone once per set of real recordings.
    .then(() => syncProClone());
}, 20_000);
// The clone service may come up after this server (first deploy) and training sets change: check again every 6 hours (no GPU for /health).
if (process.env.NODE_ENV !== "test") setInterval(() => { void syncProClone(); }, 6 * 3600_000).unref();
const httpServer = createApp().listen(port, () => {
  const configured = providerConfigs().filter(c => c.configured).map(c => c.id);
  log.info("server.started", { port, version: VERSION, providers: configured, enrollmentConfigured: Boolean(process.env.APEX_ENROLLMENT_CODE?.trim()) });
  if (!configured.length) log.warn("server.no_providers", { hint: "Render ortamına en az bir sağlayıcı API anahtarı ekleyin" });
});
attachOwnerRealtimeUpgrade(httpServer);
startKeepAlive();
// Bitmemiş görevler önce kalıcı depodan geri yüklenir, sonra işçi başlar (kaldıkları turdan devam ederler).
void restoreActiveTasks().finally(() => {
  startTaskBackups();
  workerLoop().catch(e => log.error("worker.stopped", { error: String(e?.message || e) }));
});
// Owner 2026-12-17: F-SPEED jobs from GitHub issues labelled "apex" (issuejobs.ts). Not tied to the restore above,
// which can take long on R2; the first pass runs 30 s after start.
if (process.env.NODE_ENV !== "test") startIssueJobs();
