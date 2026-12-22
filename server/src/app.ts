import { DATA_DELETION_PATH, dataDeletionPage, PLAY_DELETION_SCRIPT_PATH, playDataDeletionPage, playDeletionScript } from "./dataDeletionPage.js";
import { playMode, playRouterFromEnv } from "./playAccess.js";
import express, { type NextFunction, type Request, type Response } from "express";
import compression from "compression";
import cors from "cors";
import { randomUUID } from "node:crypto";
import { z } from "zod";
import { createTask, getTask, mergeTask, setTaskControl } from "./worker.js";
import { issueStatus } from "./issuejobs.js";
import { restoreTask } from "./taskstore.js";
import { providerStatus } from "./providers.js";
import { orgChart, parseLaneOrder } from "./hierarchy.js";
import { apkStream } from "./apkbuild.js";
import { deviceFromRequest, enrollDevice, listDevices, requireAdmin, requireDevice, revokeDevice } from "./auth.js";
import { listSkills, skillFor } from "./skills.js";
import { applyLinksHeader, finishLink, LinkError } from "./oauthLinks.js";
import { cancelPending, chatWithConnectors, confirmPending, listPending, wantsConnectors } from "./connectorTools.js";
import { ConnectorError, connectorConnectUrl, disconnectConnector, listConnectors } from "./connectors.js";
import { applyLinkHeader, finishGithubOAuth, githubAuthorizeUrl, githubLinkStatus, githubOAuthConfigured, GithubLinkError, unlinkGithub } from "./githubAuth.js";
import { expandAttachments } from "./files.js";
import { extractFiles, FILE_PROMPT } from "./outputs.js";
import { generateImage, imagePlan, wantsOpenAI, IMAGE_REPLY_MARK, ImageBlockedError } from "./images.js";
import { transcribe, TranscribeError } from "./transcribe.js";
import { liveDubSegment } from "./livedub.js";
import { FilmError, getJob, startPrepare } from "./filmscript.js";
import { getLibraryScript, listLibrary } from "./filmlib.js";
import { activeModels, AllProvidersFailedError, chat, EXPLICIT_ONLY_PROVIDERS, PROVIDER_IDS, SYSTEM_PROMPT, providerConfigs, providerHealth, testProviders, type ProviderId } from "./llm.js";
import { rateLimit } from "./rateLimit.js";
import { log, sanitizeError } from "./logger.js";
import { UploadError, openUpload, saveUpload } from "./dubUploads.js";
import { DUB_ID_RE, DubError, dubConfigured, dubStatus, cancelDub, dropDubVideo, dubVideoStream, startDub } from "./dubbing.js";
import { POEM_FILE_MAX_MB, PoemFileError, parsePoemFile } from "./poemfile.js";
import { OwnVoiceError, ownVoiceConfigured, speakOwn, syncOwnVoice, warmOwnVoice } from "./ownvoice.js";
import { CloneError, cloneConfigured, cloneStatus, convertWithClone, cancelCover, coverResult, coverStyle, startCover, syncProClone } from "./proclone.js";
import { addSample, deleteSample, generateToneSamples, importAllVoices, listSamples, markSample, materialAudio, materialList, pushToEleven } from "./voicelib.js";
import { listVoiceStyles, speakStyled, styleOf, voiceStylesConfigured } from "./voicestyles.js";
import { addVoiceRef, ensureSelfVoice, issueVoiceLink, listVoiceRefs, peekVoiceLink, voiceRefAudio, ownerFace, selfVoiceAudio, selfVoiceKey, selfVoiceMeta, syncSelfVoice, useVoiceLink } from "./selfvoice.js";
import { DubTtsError, dubTts, voiceTts } from "./dubtts.js";
import { PHONE_ACTIONS, PHONE_HELP, formatLatest, PHONE_WORKSPACES, PhoneError, formatPhoneReply, phoneLatest, phoneOrder, phoneResult, runPhoneTask, sendPhoneTask } from "./phone.js";
import { extractPhoneAction, isPhoneActionIntent } from "./messageorder.js";
import { VIDEO_ID_RE, autopilotStatus, setAutopilot, startVideo, videoFile, videoStatus } from "./video.js";

const TASK_POLL_EVENTS = 30; // GET /tasks/:id while running: the app shows the last 10

export const VERSION = "0.2.0";
const startedAt = Date.now();

const attachmentSchema = z.object({
  name: z.string().max(200).default("ek-dosya"),
  mimeType: z.string().max(120).default("application/octet-stream"),
  data: z.string().max(70_000_000).default(""), // base64 of up to 50 MB files (owner 2026-12-15)
});
const chatSchema = z.object({
  messages: z.array(z.object({
    role: z.enum(["user", "assistant"]),
    content: z.string().max(32_000),
  })).min(1).max(80),
  provider: z.union([z.literal("auto"), z.enum(PROVIDER_IDS as [ProviderId, ...ProviderId[]])]).optional(),
  strict: z.boolean().optional(),
  attachments: z.array(attachmentSchema).max(40).optional(),
  conversationId: z.string().max(100).optional(),
  voice: z.boolean().optional(),
  // Live screen sharing: the attachment is the current screen frame of a voice turn.
  screen: z.boolean().optional(),
});

const dubSchema = z.object({
  sourceUrl: z.string().max(2000).url().refine(u => u.startsWith("https://"), "https:// gerekli"),
  sourceLang: z.string().regex(/^([a-z]{2,3})?$/).optional(),
  // "Benim sesim ve yüzümle yeniden oluştur" (owner 2026-12-03): uploaded voice sample / face photo.
  voiceUrl: z.string().max(2000).url().refine(u => u.startsWith("https://"), "https:// gerekli").optional(),
  // The owner's own voice from ElevenLabs (owner 2026-12-03): ElevenLabs first, Kaggle with that recording when credit ends.
  selfVoice: z.boolean().default(false),
  selfFace: z.boolean().default(false),
  // Anlatım tarzı with his own voice (owner 2026-12-19): only used with selfVoice.
  voiceStyle: z.enum(["fikret", "kiper"]).optional(),
  faceUrl: z.string().max(2000).url().refine(u => u.startsWith("https://"), "https:// gerekli").optional(),
  // Owner confirms rights/consent for voice cloning and XTTS-v2's non-commercial licence.
  consent: z.literal(true),
});

const videoSchema = z.object({
  prompt: z.string().trim().max(1500).default(""),
  aspect: z.enum(["9:16", "16:9"]).default("9:16"),
  durationSeconds: z.number().int().min(15).max(180).default(60),
  voice: z.enum(["erkek", "kadın"]).default("erkek"),
  // Upload the finished video to the owner's TikTok, Reels and Shorts (media/scripts/publish.py, public by default).
  publish: z.boolean().default(false),
  // explainer = 3D "nasıl çalışır" anlatımı; prompt "… nasıl çalışır/kurulur" ise pipeline bunu kendisi de seçer.
  style: z.enum(["story", "shorts", "explainer", "kinetic", "happywan"]).optional(),
  // Photo → video (owner 2026-12-03): the app uploads a gallery photo via /dub/upload and sends its https link.
  imageUrl: z.string().url().startsWith("https://").max(500).optional(),
});
const autopilotSchema = z.object({ enabled: z.boolean() });

// Live voice mode: short spoken answers from a fast provider.
export const VOICE_SYSTEM_PROMPT =
  "Sen APEX'sin ve kullanıcıyla sesli, canlı bir sohbettesin. Yanıtın yüksek sesle okunacak: " +
  "doğal, samimi, konuşma dilinde Türkçe yaz; çoğu zaman bir-üç kısa cümle yeterli. Madde işareti, başlık, " +
  "tablo, kod bloğu, emoji, yıldız veya diğer biçimlendirme kullanma; sayıları ve kısaltmaları okunacak gibi yaz. " +
  "Kullanıcı ayrıntı isterse daha uzun anlat. Bilmediğin şeyi uydurma. " +
  "APEX sahibinin telefonunda çalışır: mesaj, WhatsApp, arama, uygulama açma, alarm, video ve dublaj emirlerini telefon kendisi yapar; " +
  "'yapamıyorum' ya da 'gönderemiyorum' deme, emri anlamadıysan kısaca tekrar söylemesini iste.";
/**
 * True for orders that need the agent and GitHub: build an app/site/repo, push to GitHub,
 * "kendini güncelle" (update APEX itself), or a change to APEX's own screens or one of the
 * owner's projects ("Apex ana sayfa, sağ üstteki V ile D'nin yerini değiştir").
 * Questions ("GitHub nedir?") and plain text requests ("Bu metni düzelt") stay chat.
 */
// APEX's own UI words and the owner's projects.
const OWN_RE = /(\bapex|ana ?sayfa|arayüz|buton|düğme|menü|başlık|header|logo|simge|ikon|\btema\b|çekmece|video-otomasyon|reset[ -]?night|\barena\b|f-?speed|f-?trade|\bnova\b|\bkatip\b|omniroute|\bderbi\b|iptv|\boyun)/;
// Owner 2026-12-12: "Emrimi yerine getir. Geliştir tankı." after an order that went to chat → run the earlier order as a task.
const FOLLOW_RE = /(yerine getir|(yap|geliştir|düzelt|uygula|yaz)(sana)? dedim|kodu (sen )?yaz|sen yap|^(hadi |haydi )?(yap|uygula|başla|devam et|geliştir|düzelt|güncelle|tamamla|bitir|güzelleştir)\b)/;
/** A short "do it" follow-up to an earlier project order: returns the combined order, or null. */
export function followUpOrder(messages: { role: string; content: string }[]): string | null {
  const last = String(messages[messages.length - 1]?.content ?? "").trim();
  const t = last.toLocaleLowerCase("tr");
  if (!last || last.length > 240 || /\?\s*$/.test(t) || !FOLLOW_RE.test(t)) return null;
  const prev = messages.slice(0, -1).filter(m => m.role === "user").slice(-3).reverse()
    .find(m => isTaskOrder(m.content) || OWN_RE.test(String(m.content).toLocaleLowerCase("tr")));
  return prev ? `${prev.content}\n\n${last}` : null;
}

/** Why a picked model did not answer, in plain Turkish. */
export function fallbackNote(label: string, id: string, kind?: string): string {
  const why = kind === "quota" ? "kotası ya da bakiyesi bitti"
    : kind === "timeout" ? "zamanında cevap vermedi" : kind === "auth" ? "anahtarı geçersiz" : kind === "rate_limit" ? "şu an çok yoğun"
    : kind ? "şu an hata veriyor" : "şu an kullanılamıyor";
  return `${label} şu an cevap veremedi (${why}).`;
}

export function isTaskOrder(text: string): boolean {
  // Skiller (owner 2026-12-20): "/apk ARENA" runs as a task; chat skills ("/ozetle …") stay a normal answer.
  const skill = skillFor(text);
  if (skill) return skill.task;
  const t = text.toLocaleLowerCase("tr").trim();
  if (!t || /\?\s*$/.test(t) || /^(\/görev)/.test(t)) return false;
  // Owner 2026-12-12: "Görevi Kimi yönetsin. Ergoya yazdırsın kodu" — naming who leads / who writes the code is an order.
  const lanes = parseLaneOrder(t);
  if ((lanes.ceo || lanes.exec) && /(kod|yaz|görev|yönet|yap|güncelle|apk|uygulama|oyun)/.test(t)) return true;
  if (/\bkendi(ni|n)?\s+(güncelle|geliştir|düzelt|iyileştir)|\bapex'?[iı]?\s+(güncelle|geliştir|düzelt)/.test(t)) return true;
  const verb = /(yap|oluştur|geliştir|güzelleştir|iyileştir|tamamla|kur|yaz|yükle|güncelle|ekle|düzelt|aç|hazırla|push|commit|deploy|yayınla|değiştir|degistir|kaldır|sil|taşı|yerleştir|büyüt|küçült|ortala|düzenle|yenile|çevir|koy|getir|gizle|göster)/;
  const target = /(github|\bdepo(su|ya|da|yu)?\b|\brepo|uygulama|\bapp\b|\bapk\b|web ?site)/;
  // APEX's own UI and the owner's other projects: an imperative about them is a code change.
  // A narrower, word-initial verb list here, so "Ekran görüntüsünü açıkla" or "APEX'e şiir yaz" stay chat.
  const own = OWN_RE;
  const ownVerb = /(^|[\s,.;:'’])(değiştir|degistir|kaldır|sil|taşı|yerleştir|büyüt|küçült|ortala|düzenle|ekle|düzelt|güncelle|geliştir|güzelleştir|iyileştir|tamamla|bitir|yap|oluştur|gizle)/;
  return (target.test(t) && verb.test(t)) || (own.test(t) && ownVerb.test(t));
}

export const SCREEN_VOICE_PROMPT = VOICE_SYSTEM_PROMPT +
  " Kullanıcı ekranını seninle canlı paylaşıyor; ekteki görüntü şu anki ekranı. Ekranda gördüklerine dayanarak " +
  "yanıt ver, gerekirse neye dokunacağını veya nereye bakacağını söyle. Ekranda görmediğin bir şeyi görmüş gibi anlatma; " +
  "görüntü okunmuyorsa bunu söyle. Şifre, kart numarası gibi hassas bilgileri yüksek sesle okuma.";
/** First healthy provider that can see images, for screen-sharing voice turns. */
function visionProvider(): ProviderId | undefined {
  const order = (process.env.APEX_VISION_PROVIDER_ORDER || "openai,kimi").split(",").map(s => s.trim().toLowerCase());
  const configured = new Set(providerConfigs().filter(c => c.configured).map(c => c.id));
  const usable = order.filter((p): p is ProviderId => configured.has(p as ProviderId));
  return usable.find(p => providerHealth(p).healthy) ?? usable[0];
}
function voiceProvider(): ProviderId | undefined {
  const order = (process.env.APEX_VOICE_PROVIDER_ORDER || "openai,deepseek_v41,muse_ember").split(",").map(s => s.trim().toLowerCase());
  const configured = new Set(providerConfigs().filter(c => c.configured).map(c => c.id));
  const usable = order.filter((p): p is ProviderId => configured.has(p as ProviderId));
  // Skip lanes in cooldown (empty balance, retired model, outage) so voice does not wait on them.
  return usable.find(p => providerHealth(p).healthy) ?? usable[0];
}

/** Fastest healthy free lane for live dubbing translations (Groq first, like voice mode). */
function liveDubProvider(): ProviderId | undefined {
  const order = (process.env.LIVEDUB_PROVIDER_ORDER || process.env.APEX_VOICE_PROVIDER_ORDER || "openai,deepseek_v41,muse_ember").split(",").map(s => s.trim().toLowerCase());
  const configured = new Set(providerConfigs().filter(c => c.configured).map(c => c.id));
  const usable = order.filter((p): p is ProviderId => configured.has(p as ProviderId));
  return usable.find(p => providerHealth(p).healthy) ?? usable[0];
}

const deviceKey = (req: Request) => (req as any).device?.id ?? req.ip ?? "unknown";

export function createApp() {
  const app = express();
  app.disable("x-powered-by");
  app.set("trust proxy", 1); // Render / Cloudflare sit in front of the service.
  app.use(cors({ origin: false }));
  const isPlay = playMode();
  if (isPlay) app.get(PLAY_DELETION_SCRIPT_PATH, (_req, res) => {
    res.set({ "cache-control": "no-store", "x-content-type-options": "nosniff" })
      .type("application/javascript").send(playDeletionScript);
  });
  const ownerSetupPath = "/privacy/owner-setup";
  const enableOwnerSetup = isPlay && process.env.APEX_PLAY_OWNER_BOOTSTRAP === "true";
  app.get(enableOwnerSetup ? [DATA_DELETION_PATH, ownerSetupPath] : DATA_DELETION_PATH, (req, res) => {
    if (isPlay) {
      return res.set({
        "cache-control": "no-store",
        "content-security-policy": "default-src 'none'; script-src 'self' https://accounts.google.com/gsi/client; connect-src 'self' https://accounts.google.com/gsi/; frame-src https://accounts.google.com/gsi/; style-src https://accounts.google.com/gsi/style; base-uri 'none'; frame-ancestors 'none'; form-action 'none'",
        "cross-origin-opener-policy": "same-origin-allow-popups",
        "referrer-policy": "strict-origin-when-cross-origin",
        "x-content-type-options": "nosniff",
      }).type("html").send(playDataDeletionPage(process.env.APEX_PLAY_GOOGLE_CLIENT_ID?.trim() || "", req.path === ownerSetupPath));
    }
    res.set({
      "cache-control": "no-store",
      "content-security-policy": "default-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'none'",
      "referrer-policy": "no-referrer",
      "x-content-type-options": "nosniff",
    }).type("html").send(dataDeletionPage);
  });
  if (isPlay) app.use(playRouterFromEnv()); // must precede legacy auth, credentials and callbacks
  app.use((req, res, next) => {
    const id = String(req.header("x-request-id") || randomUUID()).slice(0, 64);
    (req as any).requestId = id;
    res.setHeader("x-request-id", id);
    res.setHeader("x-content-type-options", "nosniff");
    const t0 = Date.now();
    res.on("finish", () => {
      if (req.path === "/health") return;
      log.info("http", { requestId: id, method: req.method, path: req.route?.path ?? req.path, status: res.statusCode, ms: Date.now() - t0 });
    });
    next();
  });
  // Render's free plan counts every byte sent out (5 GB/month, used up 2026-12-17): gzip JSON and text.
  app.use(compression({ threshold: 1024 }));
  app.use(express.json({ limit: "75mb" })); // 50 MB of attachments in total, as base64
  // The app's sealed GitHub link (see githubAuth.ts) rides on every authenticated request.
  app.use((req, _res, next) => {
    const blob = req.header("x-apex-github");
    const links = req.header("x-apex-links");
    if ((blob || links) && deviceFromRequest(req)) {
      if (blob) applyLinkHeader(blob);
      // Eklentiler (Google, Slack): the app sends every sealed link it holds; a missing one means it was disconnected.
      if (links) applyLinksHeader(links);
    }
    next();
  });

  app.get("/health", (_req, res) => {
    const configured = providerConfigs().filter(c => c.configured).map(c => c.id);
    res.json({
      ok: true, service: "APEX", version: VERSION,
      commit: process.env.RENDER_GIT_COMMIT?.slice(0, 7) ?? null,
      issueJobs: issueStatus,
      uptimeSec: Math.round((Date.now() - startedAt) / 1000),
      providersConfigured: configured.length, providers: configured,
      enrollmentConfigured: Boolean(process.env.APEX_ENROLLMENT_CODE?.trim()),
    });
  });

  app.get("/auth/status", (_req, res) => res.json({ enrollmentConfigured: Boolean(process.env.APEX_ENROLLMENT_CODE?.trim()) }));
  app.post("/auth/enroll", rateLimit({ name: "enroll", windowMs: 15 * 60_000, max: Number(process.env.APEX_ENROLL_RATE_PER_15MIN || 10) }), (req, res) => {
    const invite = String(req.body?.inviteCode || ""), name = String(req.body?.deviceName || "Android cihaz");
    if (!invite) return res.status(400).json({ error: "Davet kodu gerekli" });
    const enrolled = enrollDevice(invite, name);
    if (!enrolled) return res.status(403).json({ error: "Davet kodu geçersiz veya sunucuda tanımlı değil" });
    log.info("auth.enrolled", { deviceId: enrolled.id });
    return res.status(201).json(enrolled);
  });
  // Eklentiler (owner 2026-12-20): one list of services APEX can use, GitHub first.
  app.get("/skills", requireDevice, (_req, res) => res.json({ skills: listSkills() }));
  app.get("/connectors", requireDevice, (_req, res) => res.json({ connectors: listConnectors() }));
  app.post("/connectors/:id/connect", requireDevice, rateLimit({ name: "connector-connect", windowMs: 10 * 60_000, max: 10, key: deviceKey }), (req, res) => {
    try { res.json({ url: connectorConnectUrl(String(req.params.id)) }); }
    catch (e: any) { if (e instanceof ConnectorError) return res.status(e.status).json({ error: e.message, code: e.code }); throw e; }
  });
  app.post("/connectors/:id/disconnect", requireDevice, (req, res) => {
    try { res.json(disconnectConnector(String(req.params.id))); }
    catch (e: any) { if (e instanceof ConnectorError) return res.status(e.status).json({ error: e.message, code: e.code }); throw e; }
  });
  // Owner confirms what a model may not do alone: send mail, add an event, post to Slack.
  app.get("/actions", requireDevice, (_req, res) => res.json({ actions: listPending() }));
  app.post("/actions/:id/confirm", requireDevice, rateLimit({ name: "action-confirm", windowMs: 60_000, max: 20, key: deviceKey }), async (req, res) => {
    const r = await confirmPending(String(req.params.id));
    res.status(r.ok ? 200 : 409).json(r.ok ? { ok: true, message: r.message } : { error: r.message, code: "action_failed" });
  });
  app.post("/actions/:id/cancel", requireDevice, (req, res) => res.json({ ok: cancelPending(String(req.params.id)) }));
  for (const kind of ["google", "slack"] as const) {
    app.get(`/auth/${kind}/callback`, rateLimit({ name: `${kind}-callback`, windowMs: 10 * 60_000, max: 20 }), async (req, res) => {
      res.setHeader("content-type", "text/html; charset=utf-8"); res.setHeader("cache-control", "no-store"); res.setHeader("referrer-policy", "no-referrer");
      const esc = (t: string) => t.replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" } as any)[c]);
      const page = (title: string, body: string, link?: string) => res.send(`<!doctype html><html lang="tr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>APEX</title></head>`
        + `<body style="background:#000;color:#fff;font-family:sans-serif;text-align:center;padding:48px 20px"><h1 style="font-size:28px">${esc(title)}</h1><p style="color:#bbb">${esc(body)}</p>`
        + (link ? `<p><a href="${esc(link)}" style="display:inline-block;margin-top:24px;padding:14px 28px;border-radius:24px;background:#fff;color:#000;text-decoration:none;font-weight:600">APEX'e dön</a></p><script>location.href=${JSON.stringify(link)}</script>` : "")
        + `</body></html>`);
      if (req.query.error) return page("Bağlanmadı", "İzin verilmedi. İstersen APEX'ten tekrar dene.");
      try {
        const { id, blob, account } = await finishLink(kind, String(req.query.code || ""), String(req.query.state || ""));
        log.info("link_connected", { id });
        return page("Bağlandı ✓", account ? `Hesap: ${account}` : "", `apex://link?c=${encodeURIComponent(id)}&t=${encodeURIComponent(blob)}`);
      } catch (e: any) {
        if (!(e instanceof LinkError)) log.warn("link_failed", { kind, error: sanitizeError(e) });
        return page("Bağlanamadı", e instanceof LinkError ? e.message : "Servise ulaşılamadı, tekrar dene.");
      }
    });
  }
  app.get("/auth/github/status", requireDevice, (_req, res) => res.json({ ...githubLinkStatus(), oauthConfigured: githubOAuthConfigured() }));
  app.post("/auth/github/link", requireDevice, rateLimit({ name: "github-link", windowMs: 10 * 60_000, max: 10, key: deviceKey }), (_req, res) => {
    if (!githubOAuthConfigured()) return res.status(503).json({ error: "Render ortamına GITHUB_OAUTH_CLIENT_ID ve GITHUB_OAUTH_CLIENT_SECRET eklenmeli.", code: "github_oauth_not_configured" });
    res.json({ url: githubAuthorizeUrl() });
  });
  app.post("/auth/github/unlink", requireDevice, (_req, res) => { unlinkGithub(); res.json(githubLinkStatus()); });
  app.get("/auth/github/callback", rateLimit({ name: "github-callback", windowMs: 10 * 60_000, max: 20 }), async (req, res) => {
    const page = (title: string, body: string, link?: string) => {
      res.setHeader("content-type", "text/html; charset=utf-8");
      res.setHeader("cache-control", "no-store");
      res.setHeader("referrer-policy", "no-referrer");
      const esc = (t: string) => t.replace(/[&<>"]/g, c => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;" } as any)[c]);
      return res.send(`<!doctype html><html lang="tr"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>APEX</title></head>`
        + `<body style="background:#000;color:#fff;font-family:sans-serif;text-align:center;padding:48px 20px"><h1 style="font-size:28px">${esc(title)}</h1><p style="color:#bbb">${esc(body)}</p>`
        + (link ? `<p><a href="${esc(link)}" style="display:inline-block;margin-top:24px;padding:14px 28px;border-radius:24px;background:#fff;color:#000;text-decoration:none;font-weight:600">APEX'e dön</a></p><script>location.href=${JSON.stringify(link)}</script>` : "")
        + `</body></html>`);
    };
    try {
      const { blob, login } = await finishGithubOAuth(String(req.query.code || ""), String(req.query.state || ""));
      log.info("github_linked", { login });
      return page("GitHub bağlandı ✓", login ? `Hesap: ${login}` : "", `apex://github?t=${encodeURIComponent(blob)}`);
    } catch (e: any) {
      if (!(e instanceof GithubLinkError)) log.warn("github_link_failed", { error: sanitizeError(e) });
      return page("Bağlanamadı", e instanceof GithubLinkError ? e.message : "GitHub'a ulaşılamadı, tekrar dene.");
    }
  });
  app.get("/auth/me", requireDevice, (req, res) => res.json({ ok: true, device: (req as any).device }));

  app.get("/providers", requireDevice, (_req, res) => res.json(providerStatus()));
  app.post("/providers/test", requireDevice, rateLimit({ name: "provider-test", windowMs: 10 * 60_000, max: 5, key: deviceKey }), async (_req, res) => {
    res.json({ results: await testProviders() });
  });

  // Synchronous chat: the client sends the recent conversation, the server answers
  // with the first provider that succeeds. No server-side state is required, so a
  // restart on an ephemeral disk never loses a reply.
  app.post("/chat", requireDevice, rateLimit({ name: "chat", windowMs: 60_000, max: Number(process.env.APEX_CHAT_RATE_PER_MIN || 30), key: deviceKey }), async (req, res) => {
    const parsed = chatSchema.safeParse(req.body);
    if (!parsed.success) {
      return res.status(400).json({ error: "Geçersiz sohbet isteği", code: "invalid_request", details: parsed.error.issues.slice(0, 5).map(i => `${i.path.join(".")}: ${i.message}`) });
    }
    const body = parsed.data;
    if (body.messages[body.messages.length - 1].role !== "user") return res.status(400).json({ error: "Son mesaj kullanıcıdan olmalı", code: "invalid_request" });
    if (!body.messages[body.messages.length - 1].content.trim() && !body.attachments?.length) return res.status(400).json({ error: "Mesaj boş olamaz", code: "invalid_request" });
    // Keep the most recent context within a sane size.
    if (body.voice) warmOwnVoice();   // the owner's GPU voice wakes while the reply is written
    let messages = body.voice ? body.messages.slice(-12) : body.messages;
    let total = 0;
    const kept: typeof messages = [];
    for (let i = messages.length - 1; i >= 0; i--) {
      total += messages[i].content.length;
      if (total > 60_000 && kept.length) break;
      kept.unshift(messages[i]);
    }
    messages = kept;
    try {
      // ZIP / PDF / text files become text in the last user message; images stay attachments.
      const expanded = await expandAttachments(body.attachments ?? []);
      if (expanded.text) {
        const last = messages[messages.length - 1];
        messages = [...messages.slice(0, -1), { ...last, content: `${last.content}\n\n${expanded.text}`.trim() }];
      }
      const images = expanded.attachments;
      const voice = body.voice && !images.length;
      const screen = Boolean(body.voice && body.screen && images.length);
      // An order to build an app or to update APEX itself becomes an agent task ("emir vermek yeterli").
      const order = body.messages[body.messages.length - 1].content;
      // "bir araba çiz" → a real picture (Pollinations, free); "Open yapsın" → OpenAI's paid image model.
      // "telefon durumu", "telefon servislerini yeniden başlat" → Termux bridge on the owner's Samsung (phone.ts).
      const phone = !images.length ? phoneOrder(order) : null;
      if (phone) {
        const t0 = Date.now();
        const out = (reply: string) => res.json({ reply, provider: "telefon", providerLabel: "Telefon (Termux)", model: "termux-bridge",
          latencyMs: Date.now() - t0, fallbackUsed: false, attempts: [] });
        if (phone === "help") return out(PHONE_HELP);
        if (phone === "latest") { try { return out(formatLatest(await phoneLatest())); } catch { return out("📱 Telefon köprüsüne ulaşılamadı."); } }
        try {
          const { id, result } = await runPhoneTask(phone);
          log.info("phone.order", { requestId: (req as any).requestId, deviceId: (req as any).device?.id, action: phone.action, id, answered: !!result, ok: result?.ok });
          return out(formatPhoneReply(phone, result));
        } catch (e: any) {
          if (e instanceof PhoneError) return out(`📱 ${e.message}`);
          log.error("phone.unexpected", { requestId: (req as any).requestId, error: sanitizeError(e?.message) });
          return out("📱 Telefon köprüsüne ulaşılamadı. Biraz sonra tekrar dene.");
        }
      }
      // "Aşkıma WhatsApp'tan … yaz": the phone sends it (app runs `action`); never "mesaj gönderemiyorum".
      if (!images.length && isPhoneActionIntent(order)) {
        const t0 = Date.now();
        const action = await extractPhoneAction(order, (req as any).requestId);
        if (action) {
          log.info("phone.action", { requestId: (req as any).requestId, type: action.type });
          return res.json({ reply: "", action, provider: "telefon", providerLabel: "Telefon", model: "message-order",
            latencyMs: Date.now() - t0, fallbackUsed: false, attempts: [] });
        }
      }
      const followUp = !voice && !isTaskOrder(order) ? followUpOrder(body.messages) : null;
      const taskOrder = isTaskOrder(order) || !!followUp;
      // Skill "Görsel oluştur" (owner 2026-12-20: "emir verdiğim zaman görüntü de oluşacak"): "/gorsel <tarif>" always draws.
      const drawAsked = skillFor(order)?.id === "gorsel" ? order.trim().replace(/^\/gorsel\s*/i, "") : "";
      const plan = !body.voice && !images.length && !taskOrder
        ? (drawAsked ? { request: drawAsked, requests: [drawAsked], engine: wantsOpenAI(drawAsked) ? "openai" as const : "free" as const } : imagePlan(body.messages))
        : null;
      if (plan) {
        const t0 = Date.now();
        try {
          // Pictures always go through the normal filtered engines (owner 2026-12-21: every uncensored path removed).
          const img = await generateImage(plan.requests, plan.engine, (req as any).requestId);
          const ext = img.mimeType === "image/png" ? "png" : img.mimeType === "image/webp" ? "webp" : "jpg";
          const hint = img.engine !== "openai" ? " Beğenmezsen “Open yapsın” yaz, OpenAI ile yeniden çizerim (ücretli)." : "";
          return res.json({ reply: `${IMAGE_REPLY_MARK} (${img.label}).${hint}`, provider: img.engine, providerLabel: img.label,
            model: img.model, latencyMs: Date.now() - t0, fallbackUsed: false, attempts: [],
            files: [{ name: `apex-gorsel-${Date.now()}.${ext}`, mimeType: img.mimeType, data: img.data, size: img.size }] });
        } catch (e) {
          if (e instanceof ImageBlockedError) return res.status(422).json({ error: "Bu görsel ücretsiz görsel servislerinin içerik filtresine takıldı. “Open yapsın” yazarsan OpenAI ile denerim (ücretli; o da reddedebilir).", code: "image_blocked" });
          return res.status(502).json({ error: plan.engine === "openai" ? "OpenAI görseli oluşturamadı. Biraz sonra tekrar dene." : "Görsel oluşturulamadı (ücretsiz görsel servisleri yanıt vermedi). Biraz sonra tekrar dene ya da “Open yapsın” yaz.", code: "image_failed" });
        }
      }
      if (taskOrder) {
        const uploads = (body.attachments ?? []).filter(a => !a.mimeType.startsWith("image/") && a.data);
        // A follow-up that only names the lanes ("Görevi Kimi yönetsin. Ergoya yazdırsın kodu") carries the previous order with it.
        const last = messages[messages.length - 1].content;
        const prev = [...body.messages].slice(0, -1).reverse().find(m => m.role === "user")?.content;
        const lanesOnly = !!prev && last.length < 240 && (() => { const l = parseLaneOrder(last); return !!(l.ceo || l.exec); })()
          && !/(github|repo|depo|uygulama|\bapp\b|reset|arena|nova|katip|derbi|f-?speed|f-?trade|iptv)/i.test(last);
        const id = createTask(followUp ?? (lanesOnly ? `${prev}\n\n${last}` : last), images, uploads);
        log.info("chat.task_started", { requestId: (req as any).requestId, taskId: id, uploads: uploads.length });
        return res.json({ reply: "Emrini aldım, görev olarak başlattım. İlerlemeyi burada göreceksin; bitince sonucu ve bağlantıları yazacağım.",
          provider: "apex", providerLabel: "APEX Görev", model: "", latencyMs: 0, fallbackUsed: false, attempts: [], files: [], taskId: id });
      }
      // Eklentiler in chat: mail, calendar, Drive, Slack, web search — when connected and the message is about them.
      if (!voice && !screen && !images.length && (wantsConnectors(order) || skillFor(order)?.id === "ara")) {
        try {
          const t = await chatWithConnectors(messages, SYSTEM_PROMPT + FILE_PROMPT, body.provider);
          log.info("chat.connectors", { requestId: (req as any).requestId, provider: t.provider, tools: t.toolsUsed.length, pending: t.pendingActions.length });
          const out = extractFiles(t.reply);
          return res.json({ reply: out.text || "Tamam.", provider: t.provider, providerLabel: t.providerLabel, model: t.model, latencyMs: 0, fallbackUsed: false,
            attempts: [], files: out.files, pendingActions: t.pendingActions });
        } catch (e: any) { log.warn("chat.connectors_failed", { error: sanitizeError(e) }); /* falls back to a plain answer */ }
      }
      const auto = !body.provider || body.provider === "auto";
      const provider = voice && auto ? voiceProvider() : screen && auto ? visionProvider() : body.provider;
      const result = await chat({
        messages, attachments: images, provider, strict: body.strict, requestId: (req as any).requestId,
        ...(voice ? { system: VOICE_SYSTEM_PROMPT, maxTokens: 400, timeoutMs: 20_000 }
          : screen ? { system: SCREEN_VOICE_PROMPT, maxTokens: 400, timeoutMs: 25_000 }
          : { system: SYSTEM_PROMPT + FILE_PROMPT + (skillFor(order) ? " " + skillFor(order)!.instructions : "") }),
      });
      // Owner 2026-12-21: a picked model that could not answer
      // is never swapped silently: the reply says which model failed, why, and which one answered instead.
      const picked = body.provider && body.provider !== "auto" ? body.provider : null;
      if (picked && result.provider !== picked && !voice && !screen) {
        const failed = result.attempts.find(a => a.provider === picked && !a.ok);
        const pickedLabel = providerConfigs().find(c => c.id === picked)?.label ?? picked;
        result.reply = `_${fallbackNote(pickedLabel, picked, failed?.errorKind)} Bu cevabı ${result.providerLabel} verdi._\n\n${result.reply}`;
      }
      if (voice || screen) return res.json({ ...result, files: [] });
      // Files the model wrote as ```dosya:name blocks become downloadable files.
      const out = extractFiles(result.reply);
      return res.json({ ...result, reply: out.text || "Dosya hazır.", files: out.files });
    } catch (e: any) {
      if (e instanceof AllProvidersFailedError) {
        const noProvider = e.attempts.length === 0;
        return res.status(noProvider ? 503 : 502).json({ error: e.message, code: noProvider ? "no_provider" : "all_providers_failed", attempts: e.attempts });
      }
      log.error("chat.unexpected", { requestId: (req as any).requestId, error: sanitizeError(e?.message) });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });

  // APEX command structure (CEO → managers → specialists → workers) with live provider assignment.
  // Dictation: the app sends the recorded audio, Whisper (Groq, free) returns the text.
  const transcribeSchema = z.object({ audio: z.string().min(100).max(14_000_000), mimeType: z.string().max(60).default("audio/mp4") });
  app.post("/transcribe", requireDevice, rateLimit({ name: "transcribe", windowMs: 60_000, max: Number(process.env.APEX_TRANSCRIBE_RATE_PER_MIN || 30), key: deviceKey }), async (req, res) => {
    const parsed = transcribeSchema.safeParse(req.body);
    if (!parsed.success) return res.status(400).json({ error: "Geçersiz ses kaydı", code: "invalid_request" });
    try {
      const out = await transcribe(parsed.data.audio, parsed.data.mimeType, (req as any).requestId);
      return res.json(out);
    } catch (e: any) {
      if (e instanceof TranscribeError) return res.status(e.status).json({ error: e.message, code: e.code });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });

  // Live dubbing (livedub/ app): one spoken piece of a film → Turkish line to speak. ~4–8 s pieces, so a movie
  // sends roughly 10 a minute; Groq's free Whisper allows 20 requests a minute.
  const liveDubSchema = z.object({
    audio: z.string().min(100).max(3_000_000), // ≤ ~30 s of 16 kHz mono WAV
    mimeType: z.string().max(60).default("audio/wav"),
    context: z.array(z.string().max(400)).max(6).default([]),
    sourceLang: z.string().regex(/^([a-z]{2,3})?$/).optional(),
  });
  app.post("/livedub/segment", requireDevice, rateLimit({ name: "livedub", windowMs: 60_000, max: Number(process.env.LIVEDUB_RATE_PER_MIN || 40), key: deviceKey }), async (req, res) => {
    const parsed = liveDubSchema.safeParse(req.body);
    if (!parsed.success) return res.status(400).json({ error: "Geçersiz ses parçası", code: "invalid_request" });
    try {
      const out = await liveDubSegment({ ...parsed.data, provider: liveDubProvider(), requestId: (req as any).requestId });
      return res.json(out);
    } catch (e: any) {
      if (e instanceof TranscribeError) return res.status(e.status).json({ error: e.message, code: e.code });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });

  // Prepared film dub: link/name (or an .srt) → Turkish dub script with speakers; the app plays it in sync on the TV.
  const prepareSchema = z.object({
    link: z.string().trim().max(2000).optional(),
    title: z.string().trim().max(200).optional(),
    year: z.number().int().min(1900).max(2100).optional(),
    subtitle: z.string().max(3_000_000).optional(),
    subtitleName: z.string().max(200).optional(),
  }).refine(b => b.link || b.title || b.subtitle, "link, title veya subtitle gerekli");
  app.post("/livedub/prepare", requireDevice, rateLimit({ name: "film-prepare", windowMs: 3600_000, max: Number(process.env.FILMSCRIPT_RATE_PER_HOUR || 10), key: deviceKey }), (req, res) => {
    const parsed = prepareSchema.safeParse(req.body);
    if (!parsed.success) return res.status(400).json({ error: "Film linki, adı veya altyazı dosyası gerekli", code: "invalid_request" });
    try {
      const job = startPrepare(parsed.data, deviceKey(req), liveDubProvider(), (req as any).requestId);
      return res.status(202).json({ id: job.id, state: job.state, step: job.step });
    } catch (e: any) {
      if (e instanceof FilmError) return res.status(e.status).json({ error: e.message, code: e.code });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });
  app.get("/livedub/prepare/:id", requireDevice, (req, res) => {
    const job = getJob(String(req.params.id), deviceKey(req));
    if (!job) return res.status(404).json({ error: "Hazırlık bulunamadı (sunucu yeniden başlamış olabilir). Tekrar hazırlayın.", code: "job_not_found" });
    const { device: _d, created: _c, ...rest } = job;
    return res.json(rest);
  });

  // DublajTR satır sesi (OpenAI, ücretli; sahip onayı 2026-11-29). Film başına ~1500 satır; cihaz başına dakikada 120.
  const ttsSchema = z.object({ text: z.string().trim().min(1).max(600), gender: z.enum(["m", "f", "?"]).default("?"), rank: z.number().int().min(0).max(50).default(0), emotion: z.string().max(40).optional(), speed: z.number().min(0.5).max(2).optional() });
  app.post("/livedub/tts", requireDevice, rateLimit({ name: "dublaj-tts", windowMs: 60_000, max: Number(process.env.DUBLAJ_TTS_RATE_PER_MIN || 120), key: deviceKey }), async (req, res) => {
    const p = ttsSchema.safeParse(req.body);
    if (!p.success) return res.status(400).json({ error: "Geçersiz ses isteği", code: "invalid_request" });
    try {
      const out = await dubTts({ ...p.data, requestId: (req as any).requestId });
      res.setHeader("content-type", out.contentType); res.setHeader("cache-control", "no-store"); res.setHeader("x-dublaj-cache", out.cached ? "hit" : "miss");
      return res.send(out.audio);
    } catch (e: any) {
      if (e instanceof DubTtsError) return res.status(e.status).json({ error: e.message, code: e.code });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });

  // Live voice replies in a natural cloud voice (owner 2026-12-04); the app falls back to the phone's TTS on any error.
  app.post("/voice/tts", requireDevice, rateLimit({ name: "voice-tts", windowMs: 60_000, max: 40, key: deviceKey }), async (req, res) => {
    const text = typeof req.body?.text === "string" ? req.body.text.trim() : "";
    if (!text || text.length > 1500) return res.status(400).json({ error: "Geçersiz ses isteği", code: "invalid_request" });
    // Anlatım tarzı (owner 2026-12-19): his own ElevenLabs voice in the chosen style; any failure → the usual voices below.
    const ttsStyle = styleOf(req.body?.voiceStyle);
    if (ttsStyle && voiceStylesConfigured()) {
      try {
        const audio = await speakStyled(text, ttsStyle, { timeoutMs: 20_000 });
        res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store"); res.setHeader("x-apex-voice", "style:" + ttsStyle.key);
        return res.send(audio);
      } catch (e: any) { log.info("voicetts.style_skipped", { code: e?.code || "error" }); }
    }
    // Owner 2026-12-08: replies in the owner's own cloned voice (APEX Ses on Modal GPU); a cold or failed GPU never makes the
    // reply wait longer than APEX_VOICE_OWN_TIMEOUT_MS: then the OpenAI voice answers as before.
    if (ownVoiceConfigured()) {
      try {
        const own = await speakOwn(text, { timeoutMs: Number(process.env.APEX_VOICE_OWN_TIMEOUT_MS) || 7000 });
        res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store"); res.setHeader("x-apex-voice", "own");
        return res.send(own);
      } catch (e: any) { log.info("voicetts.own_skipped", { code: e?.code || "error" }); warmOwnVoice(); }
    }
    try {
      const audio = await voiceTts(text, (req as any).requestId);
      res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store");
      return res.send(audio);
    } catch (e: any) {
      if (e instanceof DubTtsError) return res.status(e.status).json({ error: e.message, code: e.code });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });

  // Şiir dosyası (owner 2026-12-13): a poem book/list the owner holds (.txt/.pdf/.docx) → separate poems for the Ş list.
  app.post("/poems/parse", requireDevice, rateLimit({ name: "poems-parse", windowMs: 60 * 60_000, max: 30, key: deviceKey }),
    express.raw({ type: () => true, limit: `${POEM_FILE_MAX_MB}mb` }), async (req, res) => {
      const body = Buffer.isBuffer(req.body) ? req.body : Buffer.alloc(0);
      const mimeType = String(req.headers["content-type"] || "").split(";")[0].trim();
      let name = "";
      try { name = decodeURIComponent(String(req.headers["x-apex-name"] || "")); } catch { /* plain */ }
      try { return res.json({ poems: await parsePoemFile(body, name, mimeType) }); }
      catch (e: any) {
        if (e instanceof PoemFileError) return res.status(e.status).json({ error: e.message, code: e.code });
        return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
      }
    });

  // Şiir oku (owner 2026-12-13, header "Ş"): the poem is read ONLY in the owner's own cloned voice (APEX Ses on Modal GPU);
  // no OpenAI fallback, because the point is his voice. Long wait allowed (cold GPU ~1-2 min). The app joins the MP3 pieces.
  app.post("/voice/read", requireDevice, rateLimit({ name: "voice-read", windowMs: 60_000, max: 30, key: deviceKey }), async (req, res) => {
    const text = typeof req.body?.text === "string" ? req.body.text.trim() : "";
    if (!text || text.length > 1500) return res.status(400).json({ error: "Geçersiz okuma isteği", code: "invalid_request" });
    const readStyle = styleOf(req.body?.voiceStyle);
    if (readStyle && voiceStylesConfigured()) {
      try {
        const audio = await speakStyled(text, readStyle, { poem: req.body?.style !== "duz", timeoutMs: 180_000 });
        res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store"); res.setHeader("x-apex-voice", "style:" + readStyle.key);
        return res.send(audio);
      } catch (e: any) { log.info("voiceread.style_skipped", { code: e?.code || "error" }); }
    }
    if (!ownVoiceConfigured()) return res.status(503).json({ error: "Kendi ses klonun ayarlı değil", code: "own_voice_off" });
    try {
      const audio = await speakOwn(text, { timeoutMs: Number(process.env.APEX_VOICE_READ_TIMEOUT_MS) || 240_000, style: "siir" });
      res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store"); res.setHeader("x-apex-voice", "own");
      return res.send(audio);
    } catch (e: any) {
      warmOwnVoice();
      if (e instanceof OwnVoiceError) return res.status(e.status).json({ error: "Ses klonun şu an yanıt vermiyor, biraz sonra tekrar dene", code: e.code });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });

  // Ortak film kütüphanesi: bir kez hazırlanmış filmler herkese açık, ücretsiz (sesleri de depoda).
  app.get("/livedub/library", requireDevice, async (_req, res) => {
    try { return res.json({ films: await listLibrary() }); }
    catch { return res.status(502).json({ error: "Film kütüphanesine ulaşılamadı", code: "library_unavailable" }); }
  });
  app.get("/livedub/library/:id", requireDevice, async (req, res) => {
    try {
      const script = await getLibraryScript(String(req.params.id));
      return script ? res.json({ id: req.params.id, script }) : res.status(404).json({ error: "Film kütüphanede yok", code: "not_found" });
    } catch { return res.status(502).json({ error: "Film kütüphanesine ulaşılamadı", code: "library_unavailable" }); }
  });

  app.get("/agents", requireDevice, (_req, res) => res.json(orgChart()));

  // Long-running agent tasks (GitHub tools, multi-agent review).
  app.post("/tasks", requireDevice, rateLimit({ name: "tasks", windowMs: 60_000, max: 10, key: deviceKey }), async (req, res) => {
    const instruction = String(req.body?.instruction || "").trim();
    if (!instruction) return res.status(400).json({ error: "instruction zorunlu" });
    const parsed = z.array(attachmentSchema).max(40).safeParse(Array.isArray(req.body?.attachments) ? req.body.attachments : []);
    if (!parsed.success) return res.status(400).json({ error: "Geçersiz ek dosya", code: "invalid_request" });
    const expanded = await expandAttachments(parsed.data);
    const uploads = parsed.data.filter(a => !a.mimeType.startsWith("image/") && a.data);
    const id = createTask(expanded.text ? `${instruction}\n\n${expanded.text}` : instruction, expanded.attachments, uploads);
    return res.status(202).json({ id, status: "queued" });
  });
  // Sunucu yeniden başladıysa görev kalıcı depodan geri yüklenir (taskstore.ts).
  app.use("/tasks/:id", requireDevice, async (req, _res, next) => { try { if (req.params.id) await restoreTask(String(req.params.id)); } catch {} next(); });
  app.get("/tasks/:id", requireDevice, (req, res) => {
    const t = getTask(String(req.params.id));
    if (!t) return res.status(404).json({ error: "Görev bulunamadı: sunucu yeniden başladığı için görev kaydı silinmiş olabilir.", code: "task_not_found" });
    // The app polls this every 2.5 s while a task runs (up to 18 h) and shows only the last 10 events; the transcript is read
    // once the task ends. Send the short form while it runs so the poll stays small (Render bandwidth, 2026-12-18). ?full=1: everything.
    if (req.query.full === "1" || !["queued", "running"].includes(String(t.status))) return res.json(t);
    return res.json({ ...t, result: "", workingNotes: undefined, events: t.events.slice(-TASK_POLL_EVENTS) });
  });
  // The owner's explicit "birleştir" in the app: merge the PRs this task opened (green checks only).
  app.post("/tasks/:id/merge", requireDevice, rateLimit({ name: "merge", windowMs: 60_000, max: 6, key: deviceKey }), async (req, res) => {
    if (req.body?.confirm !== true) return res.status(400).json({ error: "Birleştirme için açık onay gerekli", code: "confirm_required" });
    const results = await mergeTask(String(req.params.id), req.body?.force === true);
    if (!results) return res.status(404).json({ error: "Görev bulunamadı", code: "not_found" });
    if (!results.length) return res.status(409).json({ error: "Bu görevin açtığı bir PR yok", code: "no_pull_requests" });
    return res.json({ results });
  });
  app.post("/tasks/:id/:action", requireDevice, (req, res) => {
    const action = String(req.params.action);
    if (!["pause", "resume", "cancel"].includes(action)) return res.status(400).json({ error: "invalid action" });
    return setTaskControl(String(req.params.id), action as any) ? res.json({ ok: true }) : res.status(404).json({ error: "not found" });
  });

  // Dubbing (APEX dub-kaggle.yml, media/, on the owner's free Kaggle GPU). Stateless: GitHub holds the job.
  const dubFail = (res: Response, e: any, requestId: string) => {
    if (e instanceof DubError) return res.status(e.status).json({ error: e.message, code: e.code });
    log.error("dub.unexpected", { requestId, error: sanitizeError(e?.message) });
    return res.status(502).json({ error: "Dublaj servisine ulaşılamadı", code: "dub_unavailable" });
  };
  // The app can send the video file itself (YouTube blocks GitHub/Kaggle IPs): raw body, streamed to disk.
  app.post("/dub/upload", requireDevice, rateLimit({ name: "dub-upload", windowMs: 60 * 60_000, max: Number(process.env.APEX_DUB_UPLOAD_PARTS_PER_HOUR || 200), key: deviceKey }), async (req, res) => {
    const type = String(req.header("content-type") || "").toLowerCase();
    if (!/^(video|audio|image)\//.test(type) && !type.startsWith("application/octet-stream")) {
      return res.status(415).json({ error: "Video, ses ya da fotoğraf dosyası gönderin", code: "invalid_request" });
    }
    try {
      const part = req.header("x-apex-upload") || undefined;   // later parts of the same video
      const offset = Number(req.header("x-apex-offset") || 0);
      if (!Number.isSafeInteger(offset) || offset < 0) return res.status(400).json({ error: "Geçersiz parça", code: "invalid_request" });
      const { name, bytes } = await saveUpload(req, Number(req.header("content-length")) || undefined, part, offset);
      const base = (process.env.RENDER_EXTERNAL_URL || `${String(req.header("x-forwarded-proto") || req.protocol).split(",")[0].trim()}://${req.get("host")}`).replace(/\/+$/, "");
      log.info("dub.uploaded", { requestId: (req as any).requestId, deviceId: (req as any).device?.id, bytes });
      return res.status(part ? 200 : 201).json({ name, sourceUrl: `${base}/dub/source/${name}`, bytes });
    } catch (e: any) {
      if (e instanceof UploadError) {
        if (!req.complete) res.setHeader("connection", "close");
        return res.status(e.status).json({ error: e.message, code: e.code, ...((e as any).stored !== undefined ? { stored: (e as any).stored } : {}) });
      }
      log.error("dub.upload_failed", { requestId: (req as any).requestId, error: sanitizeError(e?.message) });
      return res.status(500).json({ error: "Video yüklenemedi", code: "upload_failed" });
    }
  });
  // Read by the workflow; the 128-bit random name is the credential (no device token on GitHub's runner).
  app.get("/dub/source/:name", rateLimit({ name: "dub-source", windowMs: 60_000, max: 20, key: req => String(req.ip) }), (req, res) => {
    const file = openUpload(String(req.params.name));
    if (!file) return res.status(404).json({ error: "Dosya bulunamadı ya da süresi doldu", code: "not_found" });
    res.setHeader("content-type", "video/mp4");
    res.setHeader("content-length", String(file.bytes));
    file.stream.pipe(res);
  });
  // APK built for a task (artifact, no release): random short-lived link, so the phone's download manager needs no token.
  app.get("/apk/:key", rateLimit({ name: "apk", windowMs: 60_000, max: 10, key: req => String(req.ip) }), async (req, res) => {
    const key = String(req.params.key).replace(/\.apk$/, "");
    if (!/^[0-9a-f]{32}$/.test(key)) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    try {
      const apk = await apkStream(key);
      if (!apk) return res.status(404).json({ error: "APK bağlantısının süresi doldu", code: "not_found" });
      res.setHeader("content-type", "application/vnd.android.package-archive");
      res.setHeader("content-length", String(apk.size));
      apk.stream.pipe(res);
    } catch (e: any) {
      return res.status(e?.status || 502).json({ error: e?.message || "APK indirilemedi", code: e?.code || "apk_failed" });
    }
  });
  // The owner's ElevenLabs voice recording kept by APEX (owner 2026-12-03).
  // Anlatım tarzları (owner 2026-12-19): his own voice in "Fikret" / "Kiper" style; `remix` = his remixed voice exists.
  app.get("/voice/styles", requireDevice, async (_req, res) => res.json({ styles: await listVoiceStyles() }));
  app.get("/voice/self", requireDevice, async (_req, res) => res.json({ saved: await selfVoiceMeta(), refs: (await listVoiceRefs()).length }));
  app.post("/voice/self/sync", requireDevice, rateLimit({ name: "voice-sync", windowMs: 60 * 60_000, max: 6, key: deviceKey }), async (_req, res) => {
    try { return res.json({ saved: await syncSelfVoice() }); }
    catch (e: any) { return res.status(e?.status || 502).json({ error: e?.message || "Ses kaydı alınamadı", code: e?.code || "voice_sync_failed" }); }
  });
  // The owner's voice library (owner 2026-12-08): recordings from the app, his own file and every ElevenLabs sample.
  app.get("/voice/samples", requireDevice, async (_req, res) => {
    try { return res.json({ samples: await listSamples(), used: (await materialList()).length }); }
    catch { return res.status(502).json({ error: "Ses kayıtları okunamadı", code: "voice_lib_failed" }); }
  });
  app.post("/voice/samples", requireDevice, rateLimit({ name: "voice-samples", windowMs: 60 * 60_000, max: 30, key: deviceKey }),
    express.raw({ type: () => true, limit: "26mb" }), async (req, res) => {
      const body = Buffer.isBuffer(req.body) ? req.body : Buffer.alloc(0);
      const mimeType = String(req.headers["content-type"] || "audio/mpeg").split(";")[0].trim();
      let name = "";
      try { name = decodeURIComponent(String(req.headers["x-apex-name"] || "")); } catch { /* plain */ }
      try {
        const { sample, added } = await addSample(body, { name, mimeType, source: "app" });
        if (added) {
          void syncOwnVoice(); void syncProClone();
          void pushToEleven(body, mimeType, sample.name).then(ok => ok ? markSample(sample.id, { eleven: true }) : undefined).catch(() => undefined);
        }
        return res.status(added ? 201 : 200).json({ sample, added });
      } catch (e: any) {
        return res.status(e?.status || 507).json({ error: e?.status ? e.message : "Ses kaydı saklanamadı", code: e?.code || "voice_lib_failed" });
      }
    });
  app.delete("/voice/samples/:id", requireDevice, async (req, res) => {
    const ok = await deleteSample(String(req.params.id)).catch(() => false);
    if (!ok) return res.status(404).json({ error: "Kayıt bulunamadı", code: "not_found" });
    void syncOwnVoice();
    return res.json({ ok: true });
  });
  app.post("/voice/samples/import", requireDevice, rateLimit({ name: "voice-import", windowMs: 60 * 60_000, max: 6, key: deviceKey }), async (_req, res) => {
    try {
      // Owner 2026-12-08: "ElevenLabs'ten al" also makes the tone samples once (older apps have no separate button).
      const r = await importAllVoices();
      const tones = await generateToneSamples().catch(() => null);
      void syncOwnVoice();
      return res.json({ ...r, added: r.added + (tones?.added || 0), total: tones?.total ?? r.total });
    }
    catch { return res.status(502).json({ error: "Sesler alınamadı", code: "voice_import_failed" }); }
  });
  app.post("/voice/samples/generate", requireDevice, rateLimit({ name: "voice-generate", windowMs: 60 * 60_000, max: 4, key: deviceKey }), async (_req, res) => {
    try { const r = await generateToneSamples(); void syncOwnVoice(); return res.json(r); }
    catch (e: any) { return res.status(e?.status || 502).json({ error: e?.status ? e.message : "Sesler üretilemedi", code: e?.code || "voice_generate_failed" }); }
  });
  // APEX Klon (owner 2026-12-10): professional clone trained on all his real recordings (proclone.ts, modal/clone_app.py).
  // Şarkı / şiir senin sesinle (owner 2026-12-15): raw song audio from the phone → Modal job id; the app polls and saves the MP3.
  app.post("/voice/cover", requireDevice, rateLimit({ name: "voice-cover", windowMs: 60 * 60_000, max: 40, key: deviceKey }),
    express.raw({ type: () => true, limit: "60mb" }), async (req, res) => {
      const body = Buffer.isBuffer(req.body) ? req.body : Buffer.alloc(0);
      if (body.length < 4096) return res.status(400).json({ error: "Ses dosyası boş", code: "invalid_request" });
      try { return res.status(202).json({ id: await startCover(body, coverStyle(req.query.style)) }); }
      catch (e: any) {
        if (e instanceof CloneError) return res.status(e.status).json({ error: e.message, code: e.code });
        return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
      }
    });
  app.post("/voice/cover/:id/cancel", requireDevice, async (req, res) => {
    const id = String(req.params.id);
    if (!/^fc-[A-Za-z0-9]{1,64}$/.test(id)) return res.status(404).json({ error: "İş bulunamadı", code: "not_found" });
    return res.json({ ok: await cancelCover(id) });
  });
  app.get("/voice/cover/:id", requireDevice, async (req, res) => {
    const id = String(req.params.id);
    if (!/^fc-[A-Za-z0-9]{1,64}$/.test(id)) return res.status(404).json({ error: "İş bulunamadı", code: "not_found" });
    try {
      const out = await coverResult(id);
      if (!out) return res.status(202).json({ state: "running" });
      res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store");
      if (out.style) { res.setHeader("x-apex-style", out.style); res.setHeader("x-apex-style-auto", out.auto ? "1" : "0"); }
      return res.send(out.mp3);
    } catch (e: any) {
      if (e instanceof CloneError) return res.status(e.status).json({ error: e.message, code: e.code });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });
  app.get("/voice/clone", requireDevice, async (_req, res) => {
    if (!cloneConfigured()) return res.json({ configured: false, ready: false });
    try { return res.json({ configured: true, ...(await cloneStatus(30_000)) }); }
    catch { return res.status(502).json({ error: "Klon servisine ulaşılamadı", code: "clone_unreachable" }); }
  });
  app.post("/voice/clone/train", requireDevice, rateLimit({ name: "voice-clone-train", windowMs: 60 * 60_000, max: 3, key: deviceKey }), async (req, res) => {
    if (!cloneConfigured()) return res.status(503).json({ error: "Profesyonel klon ayarlı değil", code: "clone_off" });
    return res.json({ result: await syncProClone(req.body?.force === true) });
  });
  app.get("/dub/voice/:key/clone", rateLimit({ name: "dub-voice-clone", windowMs: 60_000, max: 30, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    if (!/^[a-f0-9]{32}$/.test(id) || !peekVoiceLink(id) || !cloneConfigured()) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    try { const st = await cloneStatus(); return res.json({ ready: st.ready, version: st.version }); }
    catch { return res.json({ ready: false }); }
  });
  app.post("/dub/voice/:key/convert", rateLimit({ name: "dub-voice-convert", windowMs: 60_000, max: 120, key: req => String(req.ip) }),
    express.raw({ type: () => true, limit: "40mb" }), async (req, res) => {
      const id = String(req.params.key);
      const body = Buffer.isBuffer(req.body) ? req.body : Buffer.alloc(0);
      if (!/^[a-f0-9]{32}$/.test(id) || !peekVoiceLink(id)) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
      if (body.length < 1024) return res.status(400).json({ error: "Ses yok", code: "invalid_request" });
      try {
        const wav = await convertWithClone(body, { pitch: Number(req.query.pitch) });
        res.setHeader("content-type", "audio/wav"); res.setHeader("cache-control", "no-store");
        return res.send(wav);
      } catch (e: any) {
        const err = e instanceof CloneError ? e : new CloneError(502, "clone_failed", "Profesyonel klon çalışmadı");
        return res.status(err.status).json({ error: err.message, code: err.code });
      }
    });
  // The same list for the dub runner (index 0 = voice.bin); it picks the sample that suits the video (media/voice_match.py).
  app.get("/dub/voice/:key/samples", rateLimit({ name: "dub-voice-refs", windowMs: 60_000, max: 60, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    if (!/^[a-f0-9]{32}$/.test(id) || !peekVoiceLink(id)) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    return res.json({ items: (await materialList()).map((m, i) => ({ i, kind: m.kind })) });
  });
  app.get("/dub/voice/:key/sample/:i", rateLimit({ name: "dub-voice-refs", windowMs: 60_000, max: 60, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    const item = /^[a-f0-9]{32}$/.test(id) && peekVoiceLink(id) ? (await materialList())[Number(req.params.i)] : undefined;
    const audio = item ? await materialAudio(item) : null;
    if (!audio) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    res.setHeader("content-type", "application/octet-stream"); res.setHeader("cache-control", "no-store");
    return res.end(audio);
  });
  // Voice references from ElevenLabs results (owner 2026-12-08): the runner posts one, APEX's own clone reads them all.
  app.post("/dub/voice/:key/ref", rateLimit({ name: "dub-voice-ref", windowMs: 60_000, max: 10, key: req => String(req.ip) }),
    express.raw({ type: () => true, limit: "8mb" }), async (req, res) => {
      const id = String(req.params.key);
      const body = Buffer.isBuffer(req.body) ? req.body : Buffer.alloc(0);
      if (!/^[a-f0-9]{32}$/.test(id) || !peekVoiceLink(id, true)) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
      if (body.length < 4096) return res.status(400).json({ error: "Ses örneği boş", code: "empty_ref" });
      try { const ref = await addVoiceRef(body); void syncOwnVoice(); return res.status(201).json({ ref }); }
      catch { return res.status(507).json({ error: "Ses örneği saklanamadı", code: "ref_store_failed" }); }
    });
  // Dub lines in the owner's voice from the GPU (APEX Ses) for the runner; GET wakes it and says whether it is ready.
  app.get("/dub/voice/:key/speak", rateLimit({ name: "dub-voice-speak", windowMs: 60_000, max: 60, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    if (!/^[a-f0-9]{32}$/.test(id) || !peekVoiceLink(id) || !ownVoiceConfigured()) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    return res.json({ ready: await syncOwnVoice() });
  });
  app.post("/dub/voice/:key/speak", rateLimit({ name: "dub-voice-speak-post", windowMs: 60_000, max: 600, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    const ref = Number.isInteger(req.body?.ref) && req.body.ref >= 0 && req.body.ref < 16 ? Number(req.body.ref) : undefined;
    const text = typeof req.body?.text === "string" ? req.body.text.trim() : "";
    if (!/^[a-f0-9]{32}$/.test(id) || !peekVoiceLink(id)) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    if (!text || text.length > 1500) return res.status(400).json({ error: "Geçersiz metin", code: "invalid_request" });
    try {
      const wav = await speakOwn(text, { format: "wav", timeoutMs: 170_000, ref });
      res.setHeader("content-type", "audio/wav"); res.setHeader("cache-control", "no-store");
      return res.send(wav);
    } catch (e: any) {
      const err = e instanceof OwnVoiceError ? e : new OwnVoiceError(502, "own_voice_failed", "Kendi ses üretilemedi");
      return res.status(err.status).json({ error: err.message, code: err.code });
    }
  });
  app.get("/dub/voice/:key/refs", rateLimit({ name: "dub-voice-refs", windowMs: 60_000, max: 60, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    if (!/^[a-f0-9]{32}$/.test(id) || !peekVoiceLink(id)) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    return res.json({ refs: (await listVoiceRefs()).map(r => ({ slot: r.slot, bytes: r.bytes, savedAt: r.savedAt })) });
  });
  app.get("/dub/voice/:key/ref/:slot", rateLimit({ name: "dub-voice-refs", windowMs: 60_000, max: 60, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    const audio = /^[a-f0-9]{32}$/.test(id) && peekVoiceLink(id) ? await voiceRefAudio(Number(req.params.slot)) : null;
    if (!audio) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store");
    return res.end(audio);
  });
  app.get("/dub/voice/:key", rateLimit({ name: "dub-voice", windowMs: 60_000, max: 20, key: req => String(req.ip) }), async (req, res) => {
    const id = String(req.params.key);
    if (!/^[a-f0-9]{32}$/.test(id) || !useVoiceLink(id)) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    const audio = await selfVoiceAudio();
    if (!audio) return res.status(404).json({ error: "Ses kaydı yok", code: "not_found" });
    res.setHeader("content-type", "audio/mpeg"); res.setHeader("cache-control", "no-store");
    return res.end(audio);
  });
  app.get("/dub/face/:key", rateLimit({ name: "dub-face", windowMs: 60_000, max: 20, key: req => String(req.ip) }), (req, res) => {
    const id = String(req.params.key);
    const face = /^[a-f0-9]{32}$/.test(id) && useVoiceLink(id, "face") ? ownerFace() : null;
    if (!face) return res.status(404).json({ error: "Bulunamadı", code: "not_found" });
    res.setHeader("content-type", "image/jpeg"); res.setHeader("cache-control", "no-store");
    return res.end(face);
  });
  app.get("/dub/status", requireDevice, (_req, res) => res.json({ configured: dubConfigured() }));
  app.post("/dub", requireDevice, rateLimit({ name: "dub", windowMs: 60 * 60_000, max: Number(process.env.APEX_DUB_RATE_PER_HOUR || 6), key: deviceKey }), async (req, res) => {
    const parsed = dubSchema.safeParse(req.body);
    if (!parsed.success) {
      const consent = parsed.error.issues.some(i => i.path[0] === "consent");
      return res.status(400).json({
        error: consent ? "Hak/izin ve lisans onayı gerekli" : "Geçersiz dublaj isteği: https:// ile başlayan bir video bağlantısı gerekli",
        code: consent ? "consent_required" : "invalid_request",
      });
    }
    try {
      const { selfFace, ...job } = parsed.data;
      const base = (process.env.RENDER_EXTERNAL_URL || `${String(req.header("x-forwarded-proto") || req.protocol).split(",")[0].trim()}://${req.get("host")}`).replace(/\/+$/, "");
      // Own voice without a phone sample: APEX's saved ElevenLabs recording is the Kaggle fallback's reference.
      if (job.selfVoice && !job.voiceUrl && selfVoiceKey() && await ensureSelfVoice()) {
        if (base.startsWith("https://")) job.voiceUrl = issueVoiceLink(base);
      }
      // Own face without a phone photo: the owner's photo kept by APEX (assets/yuz.enc).
      if (selfFace && !job.faceUrl && base.startsWith("https://") && ownerFace()) job.faceUrl = issueVoiceLink(base, 6 * 3600_000, 3, "face");
      const { id } = await startDub(job);
      log.info("dub.started", { requestId: (req as any).requestId, deviceId: (req as any).device?.id, dubId: id, selfVoice: parsed.data.selfVoice || Boolean(parsed.data.voiceUrl), selfFace: Boolean(job.faceUrl) });
      return res.status(202).json({ id, status: "pending" });
    } catch (e) { return dubFail(res, e, (req as any).requestId); }
  });
  app.get("/dub/:id", requireDevice, rateLimit({ name: "dub-status", windowMs: 60_000, max: 60, key: deviceKey }), async (req, res) => {
    const id = String(req.params.id);
    if (!DUB_ID_RE.test(id)) return res.status(400).json({ error: "Geçersiz iş kimliği", code: "invalid_request" });
    try { return res.json(await dubStatus(id)); } catch (e) { return dubFail(res, e, (req as any).requestId); }
  });
  app.post("/dub/:id/cancel", requireDevice, rateLimit({ name: "dub-cancel", windowMs: 60_000, max: 20, key: deviceKey }), async (req, res) => {
    const id = String(req.params.id);
    if (!DUB_ID_RE.test(id)) return res.status(400).json({ error: "Geçersiz iş kimliği", code: "invalid_request" });
    try { return res.json(await cancelDub(id)); } catch (e) { return dubFail(res, e, (req as any).requestId); }
  });
  // The phone saved the video: delete the server copy (owner 2026-12-18), so it is not downloaded again.
  app.post("/dub/:id/saved", requireDevice, rateLimit({ name: "dub-saved", windowMs: 60_000, max: 30, key: deviceKey }), async (req, res) => {
    const id = String(req.params.id);
    if (!DUB_ID_RE.test(id)) return res.status(400).json({ error: "Geçersiz iş kimliği", code: "invalid_request" });
    try { return res.json(await dropDubVideo(id)); } catch (e) { return dubFail(res, e, (req as any).requestId); }
  });
  app.get("/dub/:id/video", requireDevice, rateLimit({ name: "dub-video", windowMs: 10 * 60_000, max: 10, key: deviceKey }), async (req, res) => {
    const id = String(req.params.id);
    if (!DUB_ID_RE.test(id)) return res.status(400).json({ error: "Geçersiz iş kimliği", code: "invalid_request" });
    try {
      const video = await dubVideoStream(id, req.query.full === "1");
      res.setHeader("content-type", "video/mp4");
      res.setHeader("content-disposition", `attachment; filename="dublaj-${id}.mp4"`);
      res.setHeader("content-length", String(video.size));
      video.stream.on("error", () => res.destroy());
      res.on("close", () => video.stream.destroy());
      video.stream.pipe(res);
      return;
    } catch (e) { return dubFail(res, e, (req as any).requestId); }
  });

  // Video generation (formerly NEXORA): APEX generate-video.yml (media/), stateless like dubbing.
  const videoFail = (res: Response, e: any, requestId: string) => {
    if (e instanceof DubError) return res.status(e.status).json({ error: e.message, code: e.code });
    log.error("video.unexpected", { requestId, error: sanitizeError(e?.message) });
    return res.status(502).json({ error: "Video servisine ulaşılamadı", code: "video_unavailable" });
  };
  app.post("/video", requireDevice, rateLimit({ name: "video", windowMs: 60 * 60_000, max: Number(process.env.APEX_VIDEO_RATE_PER_HOUR || 10), key: deviceKey }), async (req, res) => {
    const parsed = videoSchema.safeParse(req.body ?? {});
    if (!parsed.success) return res.status(400).json({ error: "Geçersiz video isteği", code: "invalid_request" });
    try {
      const { id } = await startVideo(parsed.data);
      log.info("video.started", { requestId: (req as any).requestId, deviceId: (req as any).device?.id, videoId: id, aspect: parsed.data.aspect, seconds: parsed.data.durationSeconds, publish: parsed.data.publish });
      return res.status(202).json({ id, status: "pending" });
    } catch (e) { return videoFail(res, e, (req as any).requestId); }
  });
  // Registered before /video/:id so "autopilot" is not read as a job id.
  app.get("/video/autopilot", requireDevice, rateLimit({ name: "video-autopilot", windowMs: 60_000, max: 30, key: deviceKey }), async (req, res) => {
    try { return res.json(await autopilotStatus()); } catch (e) { return videoFail(res, e, (req as any).requestId); }
  });
  app.post("/video/autopilot", requireDevice, rateLimit({ name: "video-autopilot-set", windowMs: 60_000, max: 10, key: deviceKey }), async (req, res) => {
    const parsed = autopilotSchema.safeParse(req.body ?? {});
    if (!parsed.success) return res.status(400).json({ error: "Geçersiz istek: enabled true/false olmalı", code: "invalid_request" });
    try {
      const status = await setAutopilot(parsed.data.enabled);
      log.info("video.autopilot", { requestId: (req as any).requestId, deviceId: (req as any).device?.id, enabled: parsed.data.enabled });
      return res.json(status);
    } catch (e) { return videoFail(res, e, (req as any).requestId); }
  });
  app.get("/video/:id", requireDevice, rateLimit({ name: "video-status", windowMs: 60_000, max: 60, key: deviceKey }), async (req, res) => {
    const id = String(req.params.id);
    if (!VIDEO_ID_RE.test(id)) return res.status(400).json({ error: "Geçersiz iş kimliği", code: "invalid_request" });
    try { return res.json(await videoStatus(id)); } catch (e) { return videoFail(res, e, (req as any).requestId); }
  });
  app.get("/video/:id/file", requireDevice, rateLimit({ name: "video-file", windowMs: 10 * 60_000, max: 10, key: deviceKey }), async (req, res) => {
    const id = String(req.params.id);
    if (!VIDEO_ID_RE.test(id)) return res.status(400).json({ error: "Geçersiz iş kimliği", code: "invalid_request" });
    try {
      const video = await videoFile(id);
      res.setHeader("content-type", "video/mp4");
      res.setHeader("content-disposition", `attachment; filename="video-${id}.mp4"`);
      if (video.size > 0) res.setHeader("content-length", String(video.size));
      video.stream.on("error", () => res.destroy());
      res.on("close", () => video.stream.destroy());
      video.stream.pipe(res);
      return;
    } catch (e) { return videoFail(res, e, (req as any).requestId); }
  });

  // Phone management (Termux Command Bridge on the owner's Samsung): one allow-listed action at a time.
  const phoneSchema = z.object({ action: z.enum(PHONE_ACTIONS), workspace: z.enum(PHONE_WORKSPACES).optional(), path: z.string().max(200).optional(),
    command: z.string().max(4000).optional(), timeout: z.number().int().min(5).max(1800).optional() }).strict();
  const phoneFail = (res: Response, e: any, requestId: string) => {
    if (e instanceof PhoneError) return res.status(e.status).json({ error: e.message, code: e.code });
    log.error("phone.unexpected", { requestId, error: sanitizeError(e?.message) });
    return res.status(502).json({ error: "Telefon köprüsüne ulaşılamadı", code: "phone_unavailable" });
  };
  app.post("/phone", requireDevice, rateLimit({ name: "phone", windowMs: 60_000, max: 6, key: deviceKey }), async (req, res) => {
    const parsed = phoneSchema.safeParse(req.body ?? {});
    if (!parsed.success) return res.status(400).json({ error: "Geçersiz telefon komutu", code: "invalid_request" });
    try { return res.status(202).json({ id: await sendPhoneTask(parsed.data), status: "queued" }); } catch (e) { return phoneFail(res, e, (req as any).requestId); }
  });
  app.get("/phone/latest", requireDevice, rateLimit({ name: "phone-status", windowMs: 60_000, max: 30, key: deviceKey }), async (req, res) => {
    try { return res.json({ latest: await phoneLatest() }); } catch (e) { return phoneFail(res, e, (req as any).requestId); }
  });
  app.get("/phone/:id", requireDevice, rateLimit({ name: "phone-status", windowMs: 60_000, max: 30, key: deviceKey }), async (req, res) => {
    try { const r = await phoneResult(String(req.params.id)); return res.json(r ? { status: "done", ...r } : { id: req.params.id, status: "queued" }); }
    catch (e) { return phoneFail(res, e, (req as any).requestId); }
  });

  app.get("/admin/devices", requireAdmin, (_req, res) => res.json(listDevices()));
  app.post("/admin/devices/:id/revoke", requireAdmin, (req, res) => revokeDevice(String(req.params.id)) ? res.json({ ok: true }) : res.status(404).json({ error: "device not found or already revoked" }));
  app.post("/admin/providers/test", requireAdmin, async (_req, res) => res.json({ results: await testProviders() }));

  app.use((_req, res) => res.status(404).json({ error: "Bulunamadı", code: "not_found" }));
  app.use((err: any, req: Request, res: Response, _next: NextFunction) => {
    if (err?.type === "entity.too.large") return res.status(413).json({ error: "İstek çok büyük (ekler toplam en fazla 50 MB)", code: "too_large" });
    if (err?.type === "entity.parse.failed") return res.status(400).json({ error: "Geçersiz JSON", code: "invalid_json" });
    log.error("http.unhandled", { requestId: (req as any).requestId, error: sanitizeError(err?.message) });
    res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
  });
  return app;
}
