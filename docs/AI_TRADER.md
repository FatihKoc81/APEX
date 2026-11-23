# APEX AI Trader — first implementation milestone

## Safety boundary
- The first milestone is **read-only market analysis**.
- It reads public Binance spot candles; no exchange account keys are accepted.
- It cannot place, amend, or cancel real exchange orders.
- `/trader/config` explicitly reports `liveTradingEnabled: false` and `automaticOrdersEnabled: false`.
- The configured 10,000 USDT is a proposed virtual starting balance only; no virtual ledger or automated paper execution is active yet.

## Initial market scope
- BTCUSDT, ETHUSDT, SOLUSDT, BNBUSDT, XRPUSDT
- Binance public spot klines, 5-minute interval, up to 100 candles
- EMA 9, EMA 21, RSI 14
- BUY requires an EMA 9 upward cross and RSI between 45 and 68.
- SELL reports a downward EMA cross; it is not an order.
- HOLD is the default. Indicators are educational signals, not financial advice.

## API
All endpoints require an enrolled APEX device token.
- `GET /trader/config` — supported symbols, strategy settings and safety flags.
- `POST /trader/analyze` with `{"symbol":"BTCUSDT"}` — fetches public candles and returns indicators plus BUY/SELL/HOLD.

## Next milestones
1. Add deterministic paper wallet and persisted virtual trade ledger.
2. Add simulated fills, fees, spread/slippage, stop-loss/take-profit and daily loss guard.
3. Add scheduled market polling with pause/resume and crash-safe recovery.
4. Add mobile dashboard and agent activity view.
5. Run historical backtests and a forward paper-trading observation period before considering any real exchange integration.

Do not enable live trading as part of these milestones. Any future live execution must be a separate opt-in feature with independent credentials, hard risk limits, and explicit user confirmation.