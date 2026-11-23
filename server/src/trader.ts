export const TRADER_SYMBOLS = ["BTCUSDT", "ETHUSDT", "SOLUSDT", "BNBUSDT", "XRPUSDT"] as const;
export type TraderSymbol = typeof TRADER_SYMBOLS[number];
export type Candle = { openTime: number; close: number; volume: number };
export type TraderSignal = "BUY" | "SELL" | "HOLD";

export type Analysis = {
  symbol: TraderSymbol;
  interval: "5m";
  price: number;
  ema9: number;
  ema21: number;
  rsi14: number;
  signal: TraderSignal;
  reason: string;
  candles: number;
  source: "Binance public market data";
};

export function isTraderSymbol(value: unknown): value is TraderSymbol {
  return typeof value === "string" && (TRADER_SYMBOLS as readonly string[]).includes(value);
}

export function ema(values: number[], period: number): number {
  if (!values.length || period < 1) throw new Error("EMA için geçerli veri gerekli");
  const alpha = 2 / (period + 1);
  let result = values[0];
  for (let i = 1; i < values.length; i++) result = values[i] * alpha + result * (1 - alpha);
  return result;
}

export function rsi(values: number[], period = 14): number {
  if (values.length <= period) throw new Error("RSI için yeterli mum verisi yok");
  let gains = 0, losses = 0;
  for (let i = 1; i <= period; i++) {
    const change = values[i] - values[i - 1];
    if (change > 0) gains += change;
    else losses -= change;
  }
  let avgGain = gains / period, avgLoss = losses / period;
  for (let i = period + 1; i < values.length; i++) {
    const change = values[i] - values[i - 1];
    avgGain = (avgGain * (period - 1) + Math.max(0, change)) / period;
    avgLoss = (avgLoss * (period - 1) + Math.max(0, -change)) / period;
  }
  if (avgLoss === 0) return avgGain === 0 ? 50 : 100;
  return 100 - 100 / (1 + avgGain / avgLoss);
}

export function analyzeCandles(symbol: TraderSymbol, candles: Candle[]): Analysis {
  if (candles.length < 30) throw new Error("Analiz için en az 30 adet 5 dakikalık mum gerekli");
  const closes = candles.map(c => c.close);
  if (closes.some(v => !Number.isFinite(v) || v <= 0)) throw new Error("Piyasa verisi geçersiz");
  const previous9 = ema(closes.slice(0, -1), 9);
  const previous21 = ema(closes.slice(0, -1), 21);
  const ema9 = ema(closes, 9);
  const ema21 = ema(closes, 21);
  const rsi14 = rsi(closes, 14);
  let signal: TraderSignal = "HOLD";
  let reason = "Doğrulanmış kesişim yok; işlem açma.";
  if (previous9 <= previous21 && ema9 > ema21 && rsi14 >= 45 && rsi14 <= 68) {
    signal = "BUY";
    reason = "EMA 9, EMA 21 üzerine çıktı ve RSI alım filtresinden geçti.";
  } else if (previous9 >= previous21 && ema9 < ema21) {
    signal = "SELL";
    reason = "EMA 9, EMA 21 altına indi; açık pozisyon varsa kapatma sinyali.";
  } else if (rsi14 > 75) {
    reason = "RSI aşırı alım bölgesinde; yeni pozisyon açılmadı.";
  }
  return {
    symbol, interval: "5m", price: closes[closes.length - 1],
    ema9, ema21, rsi14, signal, reason, candles: candles.length,
    source: "Binance public market data",
  };
}

export async function fetchMarketAnalysis(symbol: TraderSymbol, fetcher: typeof fetch = fetch): Promise<Analysis> {
  const url = new URL("https://api.binance.com/api/v3/klines");
  url.searchParams.set("symbol", symbol);
  url.searchParams.set("interval", "5m");
  url.searchParams.set("limit", "100");
  const response = await fetcher(url, { headers: { accept: "application/json" }, signal: AbortSignal.timeout(10_000) });
  if (!response.ok) throw new Error(`Piyasa sağlayıcısı HTTP ${response.status}`);
  const raw: unknown = await response.json();
  if (!Array.isArray(raw) || raw.length < 30) throw new Error("Piyasa sağlayıcısından yeterli mum verisi alınamadı");
  const candles = raw.map((row: any) => ({
    openTime: Number(row[0]), close: Number(row[4]), volume: Number(row[5]),
  }));
  return analyzeCandles(symbol, candles);
}
