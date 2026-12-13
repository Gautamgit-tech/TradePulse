# TradePulse — Real-Time Algorithmic & Institutional Trading Engine

![Java 25 runtime](https://img.shields.io/badge/Java-25%20runtime-ED8B00?logo=openjdk&logoColor=white)
![Spring Boot 4.1.2](https://img.shields.io/badge/Spring%20Boot-4.1.2-6DB33F?logo=springboot&logoColor=white)
![MongoDB 7](https://img.shields.io/badge/MongoDB-7-47A248?logo=mongodb&logoColor=white)
![STOMP WebSockets](https://img.shields.io/badge/Realtime-STOMP%20WebSockets-5B6ABF)
![Lightweight Charts](https://img.shields.io/badge/Charts-Lightweight%20Charts-2962FF)
![Docker Compose](https://img.shields.io/badge/Container-Docker%20Compose-2496ED?logo=docker&logoColor=white)

TradePulse is a demo trading platform built around real-time market streams, guarded order execution, portfolio tracking, and an interactive browser trading terminal. It combines Spring MVC REST APIs, MongoDB persistence, stateless JWT authentication, a tick-driven matching engine, STOMP over SockJS, and Lightweight Charts.

> **Version note:** The repository's `pom.xml` targets Java 22 and declares Spring Boot 4.1.2. The Docker images use Java 25 for both the build and runtime. The new backend code was also validated with `-Djava.version=21`; the existing Maven and Docker targets were left unchanged.

## Architecture & system design

```mermaid
flowchart LR
    SIM["MarketDataSimulator (1s)"] -->|ticks & OHLCV| TICKS["STOMP: /topic/ticks/{symbol}"]
    SIM -->|top-5 depth| DEPTH["STOMP: /topic/depth/{symbol}"]
    TICKS --> UI["Trading Terminal (Lightweight Charts)"]
    DEPTH --> UI
    UI -->|place / cancel| API["TradingController (REST API)"]
    API --> TRADING["TradingService"]
    TRADING -->|balance lock/unlock| WALLET[("MongoDB: Wallets")]
    TRADING -->|persist orders| ORDERS[("MongoDB: Orders")]
    SIM --> MATCH["OrderMatchingService"]
    ORDERS --> MATCH
    MATCH -->|fills / events| EVENTS["STOMP: /topic/orders/{userId}"]
    MATCH --> HOLDING["HoldingService"]
    MATCH --> LEDGER[("MongoDB: Ledger")]
    HOLDING --> POSITIONS[("MongoDB: Holdings")]
    EVENTS --> UI
    UI -->|wallet, orders, holdings| API
```

### Core engineering highlights

- **Multi-instrument market simulation:** Six US equities, six Indian equities, NIFTY/SENSEX/BANKNIFTY, and three crypto pairs use geometric Brownian motion ticks every second when no fresh Finnhub tick is available.
- **Seeded OHLCV history:** Each supported instrument starts with a 200-candle in-memory history for `1m`, `5m`, and `1D` chart intervals. Live ticks update all active bars.
- **Real-time market feed:** Symbol ticks, simulated depth, and index snapshots are broadcast over STOMP. Incoming ticks also drive limit-order matching.
- **Atomic cash and share reservation:** MongoDB conditional updates guard available cash and unreserved share quantities, preventing competing requests from spending or reserving the same balance.
- **Product-separated positions:** DELIVERY and INTRADAY holdings are stored separately. Startup migrates legacy holdings to DELIVERY and replaces the old user/symbol-only uniqueness index.
- **Tick-driven limit matching:** Pending limit orders are checked against the matching symbol's incoming market price. MARKET orders are submitted to immediate execution and settlement.
- **Full trade lifecycle:** BUY orders reserve cash and add filled shares to holdings; holdings are valued against live prices; SELL/exit orders settle proceeds and realized P&L; cancelling a pending order unlocks cash or releases reserved shares.
- **Auditable money movement:** Wallet locks, cancellation unlocks, and equity sale credits are recorded as ledger entries.
- **Multi-user authentication:** Email/password accounts use BCrypt and 24-hour HMAC-SHA256 JWTs; independent guest sessions receive their own paper wallets. Holdings, orders, and saved watchlists are scoped to the authenticated principal.
- **Protective exits:** BUY orders can attach stop-loss and target prices. Tick-triggered exits reserve shares, cancel conflicting open sell orders, settle through the existing execution engine, and publish user-private alerts.
- **Portfolio analytics:** The authenticated analytics summary includes return, realized/unrealized P&L, executed trade count, win rate, and allocation. The leaderboard combines registered traders with explicitly labeled demo entries.
- **Live trading UI:** Symbol-aware STOMP subscriptions feed per-user watchlists, charts, depth ladders, order status, and protective alerts. The chart offers SMA (20) and EMA (50) overlays and chart-ready 1m/5m/1D history.

## API reference

The application listens on port `8081`. Trading and account endpoints require `Authorization: Bearer <token>`. Any user ID in a legacy path or order body is ignored in favor of the identity in the validated JWT.

| Method | Path | Payload / parameters | Description |
|---|---|---|---|
| `GET` | `/api/wallet/{userId}` | Path: `userId` (ignored; identity comes from the JWT) | Returns the authenticated user's INR wallet, initializing it with ₹1,00,000 if needed. |
| `POST` | `/api/auth/register` | `{ "fullName", "email", "password" }` | Creates an account, initializes its independent INR wallet with ₹1,00,000, and returns a JWT and profile. |
| `POST` | `/api/auth/login` | `{ "email", "password" }` | Authenticates credentials and returns a JWT and profile. |
| `POST` | `/api/v1/auth/register` | `{ "fullName", "email", "password" }` | Versioned registration route; returns a JWT and isolated INR wallet profile. |
| `POST` | `/api/v1/auth/login` | `{ "email", "password" }` | Versioned login route; returns a JWT and profile. |
| `POST` | `/api/v1/auth/guest` | — | Creates an independent guest account, JWT, and ₹1,00,000 demo wallet without credentials. |
| `GET` | `/api/auth/me` | Bearer token | Returns the authenticated profile and current available cash. |
| `POST` | `/api/orders` | JSON below | Places a BUY or SELL LIMIT/MARKET order. Returns `order`, updated `wallet`, and `holdings`. |
| `GET` | `/api/orders/{userId}` | Path: `userId` (ignored; identity comes from the JWT) | Returns up to 100 recent orders for the authenticated user, newest first. |
| `DELETE` | `/api/orders/{orderId}` | Path: `orderId` | Cancels the authenticated user's PENDING order and returns the cancelled `order` and updated `wallet`. |
| `GET` | `/api/holdings/{userId}` | Path: `userId` (ignored; identity comes from the JWT) | Returns the authenticated user's active holdings. |
| `GET` | `/api/v1/market/quotes` | — | Returns latest price, previous close, 1D change, exchange, name, and tradability metadata. |
| `GET` | `/api/v1/market/candles/{symbol}?timeframe=1m` | `timeframe`: `1m`, `5m`, or `1D` | Returns up to 200 chart-ready OHLCV candles (`time`, `open`, `high`, `low`, `close`, `volume`). |
| `POST` | `/api/v1/orders` | JSON below | Places a MARKET or LIMIT order; MARKET orders use the latest server-side price. |
| `GET` | `/api/v1/orders` | — | Returns up to 100 recent orders with versioned `OPEN`/`EXECUTED` statuses. |
| `GET` | `/api/v1/portfolio` | — | Returns cash balance, invested/current value, returns, delivery holdings, and intraday positions. |
| `POST` | `/api/v1/account/add-funds` | `{ "amount": 2500.00 }` | Adds virtual funds to the authenticated paper-trading wallet. |
| `POST` | `/api/v1/account/reset` | — | Cancels open orders and resets available paper cash to ₹1,00,000 when no funds remain reserved. |
| `GET` | `/api/v1/watchlist` | Bearer token | Returns the authenticated user's saved symbols (first access initializes the supported market catalog). |
| `PUT` | `/api/v1/watchlist` | `{ "symbols": ["INFY", "AAPL"] }` | Replaces the authenticated user's watchlist with supported symbols. |
| `GET` | `/api/v1/analytics/summary` | Bearer token | Returns personal return, realized/unrealized P&L, win rate, trade count, and allocation. |
| `GET` | `/api/v1/analytics/leaderboard` | Bearer token | Returns ranked registered traders and seeded demo profiles using non-identifying trader labels. |

Example order request:

```json
{
  "symbol": "AAPL",
  "side": "BUY",
  "orderType": "LIMIT",
  "price": 2475.00,
  "quantity": 1,
  "productType": "DELIVERY",
  "stopLossPrice": 2200.00,
  "targetPrice": 2800.00
}
```

`userId` is assigned by the authenticated principal. `side` is `BUY` or `SELL`; `orderType` is `LIMIT` or `MARKET`; `productType` is `DELIVERY` or `INTRADAY`. LIMIT orders require a positive `price`; MARKET orders resolve price from the live server-side quote. Optional stop-loss/target prices may only be attached to a BUY and must bracket its order price; when crossed, the full available position is exited at market and its protection is cleared. Indices are quote-only and cannot be traded. Legacy endpoints retain `PENDING`/`FILLED`; `/api/v1/orders` maps these to `OPEN`/`EXECUTED`. Invalid order input and insufficient shares return `400`; insufficient wallet funds return `409`.

## STOMP topic schema

Connect through the SockJS endpoint `/ws-market`. Send `Authorization: Bearer <token>` as a STOMP CONNECT header to subscribe to the authenticated user's private orders and alerts topics. Tick and depth subscriptions are public.

| Topic | Message shape | Description |
|---|---|---|
| `/topic/ticks/{symbol}` | `{ "symbol", "price", "open", "high", "low", "close", "volume", "tickVolume", "barTime", "timestamp" }` | Live price and active 1m OHLCV candle for a watchlist symbol. |
| `/topic/depth/{symbol}` | `{ "symbol", "bids", "asks", "totalBuyQuantity", "totalSellQuantity", "buyPercentage", "sellPercentage", "timestamp" }` | Simulated five-level bid and ask snapshot, with quantities, order counts, and ratio. |
| `/topic/indices` | Array of quote metadata objects | Current simulated NIFTY, SENSEX, and BANKNIFTY quotes. |
| `/topic/orders/{userId}` | Order object | User-specific order status notifications, including fills, rejections, and cancellations. |
| `/topic/alerts/{userId}` | `{ "type", "symbol", "price", "orderId", "timestamp" }` | Private `STOP_LOSS` or `TARGET` notification after an automatic market exit. |

## Local development

### Prerequisites

- JDK 22+ for the existing Maven target (the Docker image uses Java 25)
- MongoDB 7 listening on `localhost:27017`, or Docker with Compose
- Git
- A base64-encoded JWT HMAC key containing at least 32 bytes

Start the application with a local MongoDB instance:

```powershell
$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
$env:TRADEPULSE_JWT_SECRET = [Convert]::ToBase64String($bytes)
.\mvnw.cmd spring-boot:run
```

On macOS/Linux:

```bash
export TRADEPULSE_JWT_SECRET="$(openssl rand -base64 32)"
./mvnw spring-boot:run
```

Run the test suite:

```powershell
.\mvnw.cmd clean test
```

```bash
./mvnw clean test
```

The browser UI is served by Spring Boot at [http://localhost:8081/](http://localhost:8081/). The default MongoDB connection is `mongodb://localhost:27017/tradepulse_db`; configure `SPRING_DATA_MONGODB_URI` to override it.

## Mobile and PWA

The static trading UI includes a web app manifest, a responsive mobile navigation layout, and a service worker that caches the application shell only. Authenticated API responses and market WebSocket traffic are never cached. Installable PWA deployments must use HTTPS (localhost is allowed for development).

The manifest and mobile metadata are a PWA foundation, not a packaged Android application. A Play Store Trusted Web Activity additionally requires a hosted `/.well-known/assetlinks.json` matching the production origin and the signed Android package certificate. Capacitor/TWA packaging, signing keys, and the production domain are deployment-specific and are not included in this repository.

Market prices and seeded historical candles are simulated when no fresh Finnhub tick is available; they are paper-trading data, not exchange prices. The versioned candle endpoint supports `1m`, `5m`, and `1D`. Virtual funds and account resets affect the authenticated demo wallet only.

## Docker deployment

Build the multi-stage image and start MongoDB and the backend:

Generate a signing key once per deployment environment, then export it in the shell where Compose will run:

```powershell
$bytes = New-Object byte[] 32
[Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
$env:TRADEPULSE_JWT_SECRET = [Convert]::ToBase64String($bytes)
docker compose up --build
```

```bash
export TRADEPULSE_JWT_SECRET="$(openssl rand -base64 32)"
docker compose up --build
```

Compose starts `tradepulse-backend` after MongoDB's health check succeeds. MongoDB data persists in the named `mongodb_data` volume; both services communicate over the isolated `tradepulse-network` bridge.

- Trading terminal and REST API: [http://localhost:8081/](http://localhost:8081/)
- MongoDB: `mongodb://localhost:27017/tradepulse_db`

Stop the containers while retaining database data:

```bash
docker compose down
```

To delete the persisted demo database as well, run `docker compose down --volumes`. MongoDB is configured without authentication for local demo use; configure credentials, network restrictions, secrets, and production-grade operational controls before exposing this stack outside a trusted development environment.
