import express, { type NextFunction, type Request, type Response } from "express";
import cors from "cors";
import { randomUUID } from "node:crypto";
import { z } from "zod";
import { createTask, getTask, setTaskControl } from "./worker.js";
import { providerStatus } from "./providers.js";
import { enrollDevice, listDevices, requireAdmin, requireDevice, revokeDevice } from "./auth.js";
import { AllProvidersFailedError, chat, PROVIDER_IDS, providerConfigs, testProviders, type ProviderId } from "./llm.js";
import { rateLimit } from "./rateLimit.js";
import { log, sanitizeError } from "./logger.js";
import { fetchMarketAnalysis, isTraderSymbol, TRADER_SYMBOLS } from "./trader.js";

export const VERSION = "0.2.0";
const startedAt = Date.now();

const attachmentSchema = z.object({
  name: z.string().max(200).default("ek-dosya"),
  mimeType: z.string().max(120).default("application/octet-stream"),
  data: z.string().max(11_500_000).default(""),
});
const chatSchema = z.object({
  messages: z.array(z.object({
    role: z.enum(["user", "assistant"]),
    content: z.string().max(32_000),
  })).min(1).max(80),
  provider: z.union([z.literal("auto"), z.enum(PROVIDER_IDS as [ProviderId, ...ProviderId[]])]).optional(),
  strict: z.boolean().optional(),
  attachments: z.array(attachmentSchema).max(4).optional(),
  conversationId: z.string().max(100).optional(),
});

const deviceKey = (req: Request) => (req as any).device?.id ?? req.ip ?? "unknown";

export function createApp() {
  const app = express();
  app.disable("x-powered-by");
  app.set("trust proxy", 1); // Render / Cloudflare sit in front of the service.
  app.use(cors({ origin: false }));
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
  app.use(express.json({ limit: "12mb" }));

  app.get("/health", (_req, res) => {
    const configured = providerConfigs().filter(c => c.configured).map(c => c.id);
    res.json({
      ok: true, service: "APEX", version: VERSION,
      commit: process.env.RENDER_GIT_COMMIT?.slice(0, 7) ?? null,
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
    let messages = body.messages;
    let total = 0;
    const kept: typeof messages = [];
    for (let i = messages.length - 1; i >= 0; i--) {
      total += messages[i].content.length;
      if (total > 60_000 && kept.length) break;
      kept.unshift(messages[i]);
    }
    messages = kept;
    try {
      const result = await chat({ messages, attachments: body.attachments, provider: body.provider, strict: body.strict, requestId: (req as any).requestId });
      return res.json(result);
    } catch (e: any) {
      if (e instanceof AllProvidersFailedError) {
        const noProvider = e.attempts.length === 0;
        return res.status(noProvider ? 503 : 502).json({ error: e.message, code: noProvider ? "no_provider" : "all_providers_failed", attempts: e.attempts });
      }
      log.error("chat.unexpected", { requestId: (req as any).requestId, error: sanitizeError(e?.message) });
      return res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
    }
  });

  // APEX AI Trader: read-only public market analysis. No exchange credentials or orders.
  app.get("/trader/config", requireDevice, (_req, res) => res.json({
    mode: "paper",
    liveTradingEnabled: false,
    automaticOrdersEnabled: false,
    virtualStartingBalance: 10_000,
    quoteAsset: "USDT",
    symbols: TRADER_SYMBOLS,
    interval: "5m",
    indicators: ["EMA 9", "EMA 21", "RSI 14"],
    riskPerTradePct: 0.5,
    dailyLossLimitPct: 2,
    leverage: 0,
    status: "analysis_only",
  }));
  app.post("/trader/analyze", requireDevice, rateLimit({ name: "trader-analysis", windowMs: 60_000, max: 20, key: deviceKey }), async (req, res) => {
    const symbol = req.body?.symbol;
    if (!isTraderSymbol(symbol)) return res.status(400).json({
      error: "Desteklenmeyen işlem çifti",
      code: "invalid_symbol",
      allowed: TRADER_SYMBOLS,
    });
    try {
      const analysis = await fetchMarketAnalysis(symbol);
      return res.json(analysis);
    } catch (e: any) {
      log.warn("trader.market_unavailable", { requestId: (req as any).requestId, symbol, error: sanitizeError(e?.message) });
      return res.status(502).json({ error: "Canlı piyasa verisi şu anda alınamadı", code: "market_unavailable" });
    }
  });

  // Long-running agent tasks (GitHub tools, multi-agent review).
  app.post("/tasks", requireDevice, rateLimit({ name: "tasks", windowMs: 60_000, max: 10, key: deviceKey }), (req, res) => {
    const instruction = String(req.body?.instruction || "").trim();
    if (!instruction) return res.status(400).json({ error: "instruction zorunlu" });
    const attachments = Array.isArray(req.body?.attachments) ? req.body.attachments : [];
    const id = createTask(instruction, attachments);
    return res.status(202).json({ id, status: "queued" });
  });
  app.get("/tasks/:id", requireDevice, (req, res) => { const t = getTask(String(req.params.id)); return t ? res.json(t) : res.status(404).json({ error: "not found" }); });
  app.post("/tasks/:id/:action", requireDevice, (req, res) => {
    const action = String(req.params.action);
    if (!["pause", "resume", "cancel"].includes(action)) return res.status(400).json({ error: "invalid action" });
    return setTaskControl(String(req.params.id), action as any) ? res.json({ ok: true }) : res.status(404).json({ error: "not found" });
  });

  app.get("/admin/devices", requireAdmin, (_req, res) => res.json(listDevices()));
  app.post("/admin/devices/:id/revoke", requireAdmin, (req, res) => revokeDevice(String(req.params.id)) ? res.json({ ok: true }) : res.status(404).json({ error: "device not found or already revoked" }));
  app.post("/admin/providers/test", requireAdmin, async (_req, res) => res.json({ results: await testProviders() }));

  app.use((_req, res) => res.status(404).json({ error: "Bulunamadı", code: "not_found" }));
  app.use((err: any, req: Request, res: Response, _next: NextFunction) => {
    if (err?.type === "entity.too.large") return res.status(413).json({ error: "İstek çok büyük (en fazla 12 MB)", code: "too_large" });
    if (err?.type === "entity.parse.failed") return res.status(400).json({ error: "Geçersiz JSON", code: "invalid_json" });
    log.error("http.unhandled", { requestId: (req as any).requestId, error: sanitizeError(err?.message) });
    res.status(500).json({ error: "Beklenmeyen sunucu hatası", code: "internal" });
  });
  return app;
}
