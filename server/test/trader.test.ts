import { test } from "node:test";
import assert from "node:assert/strict";
import { analyzeCandles, ema, isTraderSymbol, rsi, type Candle } from "../src/trader.js";

function candles(values: number[]): Candle[] {
  return values.map((close, i) => ({ openTime: i * 300_000, close, volume: 100 }));
}

test("trader symbol allowlist rejects arbitrary symbols", () => {
  assert.equal(isTraderSymbol("BTCUSDT"), true);
  assert.equal(isTraderSymbol("SCAMUSDT"), false);
  assert.equal(isTraderSymbol("BTC/USDT"), false);
});

test("EMA returns the last smoothed value", () => {
  assert.equal(ema([10, 10, 10, 10], 3), 10);
  assert.ok(ema([1, 2, 3, 4, 5], 3) > 4);
});

test("RSI handles rising and flat markets", () => {
  assert.equal(rsi(Array.from({ length: 20 }, (_, i) => 100 + i)), 100);
  assert.equal(rsi(Array.from({ length: 20 }, () => 100)), 50);
});

test("analysis rejects insufficient or invalid candle data", () => {
  assert.throws(() => analyzeCandles("BTCUSDT", candles([1, 2, 3])));
  assert.throws(() => analyzeCandles("BTCUSDT", candles(Array.from({ length: 40 }, () => 0))));
});

test("analysis returns a HOLD/BUY/SELL signal with transparent metrics", () => {
  const series = Array.from({ length: 60 }, (_, i) => 100 - i * 0.2).concat(
    Array.from({ length: 40 }, (_, i) => 88 + i * 0.5)
  );
  const result = analyzeCandles("BTCUSDT", candles(series));
  assert.equal(result.symbol, "BTCUSDT");
  assert.equal(result.interval, "5m");
  assert.ok(["BUY", "SELL", "HOLD"].includes(result.signal));
  assert.ok(result.ema9 > 0 && result.ema21 > 0);
  assert.ok(result.rsi14 >= 0 && result.rsi14 <= 100);
  assert.equal(result.candles, 100);
});
