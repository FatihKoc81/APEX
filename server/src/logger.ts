// Minimal structured JSON logger. Never pass API keys, tokens or raw user
// content to these functions; log identifiers, sizes and timings instead.
type Level = "debug" | "info" | "warn" | "error";
const order: Record<Level, number> = { debug: 10, info: 20, warn: 30, error: 40 };

function threshold(): number {
  const raw = (process.env.LOG_LEVEL || (process.env.NODE_ENV === "test" ? "error" : "info")).toLowerCase();
  return order[(raw as Level)] ?? order.info;
}

function write(level: Level, msg: string, fields: Record<string, unknown> = {}) {
  if (order[level] < threshold()) return;
  const line = JSON.stringify({ ts: new Date().toISOString(), level, msg, ...fields });
  if (level === "error" || level === "warn") console.error(line);
  else console.log(line);
}

export const log = {
  debug: (msg: string, fields?: Record<string, unknown>) => write("debug", msg, fields),
  info: (msg: string, fields?: Record<string, unknown>) => write("info", msg, fields),
  warn: (msg: string, fields?: Record<string, unknown>) => write("warn", msg, fields),
  error: (msg: string, fields?: Record<string, unknown>) => write("error", msg, fields),
};

/** Remove anything that looks like a credential and cap the length. */
export function sanitizeError(message: unknown, max = 240): string {
  const text = String(message ?? "Bilinmeyen hata")
    .replace(/(sk|pk|rk|gsk|xai|AIza)[-_A-Za-z0-9]{12,}/g, "[gizli]")
    .replace(/Bearer\s+[A-Za-z0-9._\-]+/gi, "Bearer [gizli]")
    .replace(/key=[^&\s]+/gi, "key=[gizli]");
  return text.length > max ? text.slice(0, max) + "…" : text;
}
