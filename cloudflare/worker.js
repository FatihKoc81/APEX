/**
 * APEX MERKEZI — Cloudflare Worker
 * OpenAI-compatible endpoint for Custom GPT Actions.
 * Secrets required: APEX_ACCESS_TOKEN; provider API keys are optional.
 */
const corsHeaders = {
  "Access-Control-Allow-Origin": "*",
  "Access-Control-Allow-Methods": "GET, POST, OPTIONS",
  "Access-Control-Allow-Headers": "Authorization, Content-Type",
  "Access-Control-Max-Age": "86400"
};

function json(data, status = 200, extra = {}) {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", ...corsHeaders, ...extra }
  });
}

function unauthorized() {
  return json({ error: { message: "Unauthorized", type: "authentication_error" } }, 401);
}

function isAuthorized(request, env) {
  const expected = env.APEX_ACCESS_TOKEN;
  if (!expected) return false;
  const header = request.headers.get("Authorization") || "";
  const token = header.startsWith("Bearer ") ? header.slice(7).trim() : "";
  if (!token || token.length !== expected.length) return false;
  // Avoid an early-exit character comparison.
  let diff = 0;
  for (let i = 0; i < token.length; i++) diff |= token.charCodeAt(i) ^ expected.charCodeAt(i);
  return diff === 0;
}

function providerList(env) {
  const list = [];
  if (env.GEMINI_API_KEY) list.push({
    name: "Gemini", model: env.GEMINI_MODEL || "gemini-2.5-flash",
    url: "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions",
    key: env.GEMINI_API_KEY
  });
  if (env.OMNIROUTE_API_KEY && env.OMNIROUTE_BASE_URL) list.push({
    name: "OmniRoute", model: env.OMNIROUTE_MODEL || "auto",
    url: env.OMNIROUTE_BASE_URL.replace(/\/$/, "") + "/chat/completions", key: env.OMNIROUTE_API_KEY
  });
  if (env.OPENAI_API_KEY) list.push({
    name: "OpenAI", model: env.OPENAI_MODEL || "gpt-4o-mini",
    url: "https://api.openai.com/v1/chat/completions", key: env.OPENAI_API_KEY
  });
  if (env.FREELLM_API_KEY && env.FREELLM_BASE_URL) list.push({
    name: "FreeLLMAPI", model: env.FREELLM_MODEL || "auto",
    url: env.FREELLM_BASE_URL.replace(/\/$/, "") + "/chat/completions", key: env.FREELLM_API_KEY
  });
  if (env.ROUTER9_API_KEY && env.ROUTER9_BASE_URL) list.push({
    name: "9Router", model: env.ROUTER9_MODEL || "auto",
    url: env.ROUTER9_BASE_URL.replace(/\/$/, "") + "/chat/completions", key: env.ROUTER9_API_KEY
  });
  return list;
}

function errorResponse(message, status = 502) {
  return json({ error: { message, type: "apex_upstream_error" } }, status);
}

async function callProvider(provider, messages, options) {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), 55000);
  try {
    const response = await fetch(provider.url, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "Authorization": "Bearer " + provider.key
      },
      body: JSON.stringify({
        model: provider.model,
        messages,
        temperature: options.temperature,
        max_tokens: options.max_tokens,
        stream: false
      }),
      signal: controller.signal
    });
    if (!response.ok) {
      // Client/configuration errors should not be hidden by fallback.
      const retryable = response.status === 408 || response.status === 429 || response.status >= 500;
      const err = new Error("Provider returned HTTP " + response.status);
      err.retryable = retryable;
      throw err;
    }
    const data = await response.json();
    const content = data?.choices?.[0]?.message?.content;
    if (typeof content !== "string" || !content.trim()) {
      const err = new Error("Provider returned an empty or unsupported response");
      err.retryable = true;
      throw err;
    }
    return { data, content };
  } finally {
    clearTimeout(timer);
  }
}

export default {
  async fetch(request, env) {
    const url = new URL(request.url);
    if (request.method === "OPTIONS") return new Response(null, { status: 204, headers: corsHeaders });

    if (request.method === "GET" && url.pathname === "/health") {
      return json({ status: "ok", service: "APEX MERKEZI", version: "1.0.0" });
    }

    if (url.pathname !== "/v1/chat/completions" || request.method !== "POST") {
      return json({ error: { message: "Not found", type: "not_found" } }, 404);
    }
    if (!isAuthorized(request, env)) return unauthorized();

    let body;
    try { body = await request.json(); }
    catch { return json({ error: { message: "Request body must be valid JSON", type: "invalid_request_error" } }, 400); }

    if (!Array.isArray(body.messages) || body.messages.length === 0) {
      return json({ error: { message: "messages must be a non-empty array", type: "invalid_request_error" } }, 400);
    }
    const messages = body.messages.filter(m =>
      m && ["system", "user", "assistant"].includes(m.role) &&
      typeof m.content === "string"
    );
    if (messages.length !== body.messages.length) {
      return json({ error: { message: "Each message needs a supported role and string content", type: "invalid_request_error" } }, 400);
    }

    const providers = providerList(env);
    if (!providers.length) return errorResponse("No provider is configured. Add at least GEMINI_API_KEY or OPENAI_API_KEY.", 503);

    const requested = typeof body.provider === "string" ? body.provider.toLowerCase() : "";
    const queue = requested
      ? [...providers.filter(p => p.name.toLowerCase() === requested), ...providers.filter(p => p.name.toLowerCase() !== requested)]
      : providers;

    const failures = [];
    for (const provider of queue) {
      try {
        const result = await callProvider(provider, messages, {
          temperature: typeof body.temperature === "number" ? body.temperature : undefined,
          max_tokens: Number.isInteger(body.max_tokens) ? body.max_tokens : undefined
        });
        return json({
          id: result.data.id || "apex-" + crypto.randomUUID(),
          object: "chat.completion",
          created: result.data.created || Math.floor(Date.now() / 1000),
          model: provider.model,
          choices: [{
            index: 0,
            message: { role: "assistant", content: result.content },
            finish_reason: result.data.choices?.[0]?.finish_reason || "stop"
          }],
          apex: { provider: provider.name, model: provider.model, fallback_used: failures.length > 0, failed_providers: failures }
        });
      } catch (error) {
        failures.push({ provider: provider.name, reason: String(error.message || "Provider error") });
        if (error.retryable === false) {
          return errorResponse(provider.name + " rejected the request. Check its model and API configuration.", 502);
        }
      }
    }
    return json({
      error: { message: "All configured providers failed.", type: "apex_all_providers_failed" },
      apex: { failed_providers: failures }
    }, 502);
  }
};
