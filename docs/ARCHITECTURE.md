# Architecture and configuration

[Overview](../README.md) · [Русское описание](../README_RU.md) · [Command reference](COMMANDS.md)

## Runtime components

| Package | Responsibility |
| --- | --- |
| `projectecrypto.client` | ProjectE screen entry, exchange UI, charts, portfolio view, preferences, coin atlas, fonts, sounds and transitions |
| `projectecrypto.network` | NeoForge play payloads, query/action messages, reply and activity packets |
| `projectecrypto.market` | Public market clients, price freshness and pair status, candle cache, supply snapshots |
| `projectecrypto.economy` | Commands, balances, journal, order books, futures math, recovery, statistics and portfolio snapshots |
| `projectecrypto` | NeoForge mod entry, network registration and server configuration |

The client displays snapshots and submits requests. The integrated or dedicated server owns the economy, performs checks, and serializes financial changes. Client-side limits and previews improve feedback. They cannot authorize a trade or set a settlement price.

## Market data

The world starts one shared `MarketData` service. It uses scheduled workers and Java HTTP requests to collect public data:

| Service | Endpoint host | Use |
| --- | --- | --- |
| Binance public spot | `data-api.binance.vision` | Spot prices, pair metadata, 24-hour statistics and candles |
| Binance USD-M futures | `fapi.binance.com` | Futures Last Price, Mark Price, pair metadata, statistics and candles |
| CoinGecko | `api.coingecko.com` | CoinGecko market data for circulating supply and capitalization |

The client requests snapshots through the server. The market service batches price refreshes, limits work, retries after failures, and caches candle pages by market, interval and the optional historical boundary. Concurrent requests for the same page share work. A supply snapshot is stored in the world and used when CoinGecko updates become unavailable. An administrator may override the spot ceiling for a specific asset with the `limit` command.

Trades use fresh quotes, and risk calculations use their designated feed. Binance Mark Price drives liquidation and fixed futures protection. The spot supply ceiling is enforced during buy-order admission and execution. Futures use margin and do not issue spot coins. When a required Binance feed is unavailable, its dependent actions wait for valid data or are rejected. The price source remains Binance.

Client rendering keeps a local icon atlas and reuses chart geometry, text resources and candles. It draws the visible part of scrolling lists. Client chart refresh settings influence how often that view asks for candles. Server market polling has its own configuration.

## Network and command authority

Protocol **8** uses NeoForge play payloads under the `projecte_crypto` namespace. The server validates the open ProjectE container for UI requests and checks again before asynchronous replies. Trade actions run under the originating player, and financial handlers validate current server state. Requests and actions are throttled. The client and dedicated server should use the same JAR.

Brigadier commands are registered in `EconomyCommands`, `SpotCommands` and `FuturesCommands`. The administrative branch explicitly verifies the console or operator/cheat-authorized player on the server. Position, order and draft IDs are checked against the player who owns them.

## Storage and recovery

| Path | Purpose |
| --- | --- |
| `<world>/projecte_crypto-usdt.journal` | Locked, checksummed per-world journal for money, holdings, orders, positions, transfers, fees and EMC transaction records |
| `<world>/projecte_crypto-market-supply.json` | Last stored CoinGecko supply snapshot |
| `<world>/projecte_crypto-portfolio/` | Per-player portfolio value samples |
| `<world>/playerdata/` and `<world>/level.dat` | ProjectE EMC and player state that must match the journal during restore |
| `<world>/serverconfig/projecte_crypto-server.toml` | NeoForge per-world server settings |
| `<instance>/config/projecte_crypto-client-ui.json` | Client appearance, chart, sound and notification preferences |

A bounded single-worker executor serves the economy. A financial record is evaluated before append, written with a checksum, and flushed before the resulting state is published. The journal replays records in order, and operation IDs distinguish retries from fresh mutations. Reserves prevent overlapping spending. Online and offline positions share the same world state. Portfolio samples are display history and are separate from balances.

An EMC exchange spans two stores. The journal first records a pending change. ProjectE EMC and the operation marker are saved together in the player checkpoint. Once that step completes, the USDT change is committed. On the next eligible player load, the marker lets the server finish or abort the pending record. The data filesystem must support atomic file replacement for player checkpoints. Stop the server for a backup or restore, and use the **entire world from the same snapshot**, including player files, level data and the journal.

A player transfer stores gross amount, fee and participant details together. A coin transfer also stores the fresh price used for valuation. Replaying this entry reproduces both balance changes and fee accounting. USDT chat delivery has a separate acknowledgement. An interruption between dispatch and acknowledgement can repeat the message, while the financial entry remains unchanged.

## Financial rules

- USDT and spot token quantities use `BigDecimal` with up to eight fractional digits for settlement. EMC conversions use whole integers. Futures position quantities are calculated at higher precision and payouts settle to eight fractional digits.
- A spot buy rounds the USDT debit up and a sell rounds the payout down. The minimum spot value is **5 USDT**. Price and balance checks run at execution.
- Futures opening margin starts at **5 USDT**, with **1×–125×** leverage. PnL is quantity times price minus the stored basis for a long, with sign reversed for a short. Liquidation is reached when Mark Price PnL is at or below negative isolated margin. Payout is floored at zero.
- The server allows up to **20 open futures positions per player** and **20 active orders** shared between spot orders, futures limit orders and futures protection rules. A futures limit can wait for a free position slot.
- The normal USDT balance cap is **10²⁴ USDT**. Eligible proceeds above the available balance cap can be carried as a pending payout and released as room becomes available.
- Transfer fees are **2%**. USDT fees round down to two digits and coin fees to eight. The fee leaves the economy. USDT-to-EMC withdrawals have a separate configurable fee.
- Display abbreviations, two-decimal USDT presentation and adaptive quote formatting leave balances and comparisons at their original precision.

## Server configuration

NeoForge writes the configuration per world. The bracketed headings below are TOML sections. The economy decimal values are quoted strings.

| Key | Default | Accepted values or meaning |
| --- | --- | --- |
| `[economy] emc_per_usdt` | `"100"` | From 1 to 10²⁴ EMC per USDT |
| `[economy] withdrawal_fee_percent` | `"0.5"` | From 0 to 100 percent for USDT → EMC |
| `[economy] minimum_exchange_usdt` | `"5"` | From 0.00000001 to 10²⁴ USDT |
| `[market_data] quote_update_interval_ms` | `1000` | 1,000 to 10,000 ms |
| `[market_data] quote_stale_timeout_ms` | `10000` | This build accepts only 10,000 ms |
| `[market_data] supply_update_interval_seconds` | `3600` | 900 to 86,400 seconds |
| `[market_data] initial_candle_count` | `300` | 1 to 500 candles |

Use a stopped server when editing world settings. Startup creates the market service with the current market settings. The spot supply override is recorded through a command in the world journal.

## Repository and dependencies

```text
gradle/wrapper/             Gradle 8.8 wrapper and distribution settings
src/main/java/              NeoForge mod, UI, networking, storage and market service
src/main/resources/         Mod metadata, resources, shaders and artwork notices
src/test/                   Verification sources and fixtures
docs/                       Command reference, architecture and release notes
```

The project uses Java 21, ModDevGradle, official Minecraft 1.21.1 mappings, NeoForge 21.1.148, and ProjectE PE1.1.0 for development. NeoForge supplies Brigadier, Gson and the Minecraft runtime APIs used by the mod. The Java HTTP client reads public market endpoints. The distribution JAR requires a separately installed ProjectE mod. See [Contributing](../CONTRIBUTING.md) for the development build.
