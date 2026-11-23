import type { NextFunction, Request, Response } from "express";

// In-memory fixed-window limiter. Good enough for a single Render instance;
// move to Redis if APEX ever runs on multiple instances.
type Bucket = { count: number; resetAt: number };

export function rateLimit(opts: { name: string; windowMs: number; max: number; key?: (req: Request) => string }) {
  const buckets = new Map<string, Bucket>();
  return (req: Request, res: Response, next: NextFunction) => {
    const now = Date.now();
    if (buckets.size > 5000) for (const [k, b] of buckets) if (b.resetAt <= now) buckets.delete(k);
    const id = `${opts.name}:${opts.key ? opts.key(req) : req.ip}`;
    let bucket = buckets.get(id);
    if (!bucket || bucket.resetAt <= now) {
      bucket = { count: 0, resetAt: now + opts.windowMs };
      buckets.set(id, bucket);
    }
    bucket.count++;
    res.setHeader("RateLimit-Limit", String(opts.max));
    res.setHeader("RateLimit-Remaining", String(Math.max(0, opts.max - bucket.count)));
    if (bucket.count > opts.max) {
      const retryAfter = Math.ceil((bucket.resetAt - now) / 1000);
      res.setHeader("Retry-After", String(retryAfter));
      return res.status(429).json({ error: `Çok fazla istek. ${retryAfter} saniye sonra tekrar deneyin.`, code: "rate_limited" });
    }
    next();
  };
}
