<p align="center"><strong>English</strong> · <a href="README_RU.md">Русский</a></p>

<p align="center">
  <img src="src/main/resources/logo.png" alt="Project Crypto Exchange logo" width="160" height="160">
</p>

<h1 align="center">Project Crypto Exchange</h1>

<p align="center">A virtual crypto exchange inside Minecraft, powered by ProjectE EMC and public market data.</p>

<p align="center">
  <img src="https://img.shields.io/badge/Minecraft-1.20.1-4D7C36?style=flat-square" alt="Minecraft 1.20.1">
  <img src="https://img.shields.io/badge/Forge-47.x-E09542?style=flat-square" alt="Forge 47.x">
  <img src="https://img.shields.io/badge/Java-17-C55530?style=flat-square" alt="Java 17">
  <img src="https://img.shields.io/badge/Version-1.0.1-8652C7?style=flat-square" alt="Version 1.0.1">
  <img src="https://img.shields.io/badge/License-MIT-238357?style=flat-square" alt="MIT License">
  <img src="https://img.shields.io/badge/Requires-ProjectE-008C8C?style=flat-square" alt="Requires ProjectE">
</p>

<p align="center">
  <strong><a href="https://www.curseforge.com/minecraft/mc-mods/project-crypto-exchange">Download on CurseForge</a></strong>
</p>

> [!IMPORTANT]
> **All assets are virtual and belong to the Minecraft world.** The mod performs no real financial transactions, connects to no personal Binance accounts, uses no exchange API keys, and offers no withdrawal of real money or cryptocurrency.

From a ProjectE Transmutation Table or Tablet, exchange EMC for in-game USDT, trade simulated spot or isolated futures positions, and follow your portfolio without leaving the game. Binance provides the trade prices and charts. CoinGecko supplies circulation and market-cap data.

## Contents

- [Installation](#installation)
- [Quick start](#quick-start)
- [Trading and features](#trading-and-features)
- [Supported assets](#supported-assets)
- [Interface and languages](#interface-and-languages)
- [Server operation](#server-operation)
- [Project documentation](#project-documentation)
- [License and artwork](#license-and-artwork)

---

## Installation

| Requirement | Version |
| --- | --- |
| Minecraft Java Edition | **1.20.1** |
| Forge | **47.0.47 or newer in the 47.x series**. The project builds against **47.4.28**. |
| Java | **17** |
| ProjectE | A Forge build for Minecraft 1.20.1 with mod version **1.0.1 or newer, below 2**. The development dependency is **PE1.0.1**. |
| Project Crypto Exchange | **1.0.1** · `projecte_crypto-1.0.1.jar` |

Download dependencies from [Forge for Minecraft 1.20.1][forge] and [ProjectE on CurseForge][projecte]. Select files for **Minecraft 1.20.1**. Install ProjectE separately.

### Client and singleplayer

1. Use a Minecraft 1.20.1 Forge profile.
2. Place the ProjectE JAR and `projecte_crypto-1.0.1.jar` in the profile’s `mods/` directory.
3. Start the profile and load a world. The integrated server manages the balances and receives market data for that world.
4. Open a **Transmutation Table** or **Transmutation Tablet**. Click **Exchange** below the lower-left edge of the ProjectE window.

### Dedicated server

1. Prepare a Minecraft 1.20.1 Forge server running Java 17.
2. Place ProjectE and Project Crypto Exchange in the server’s `mods/` directory.
3. Install the same mod build and compatible ProjectE on each connecting client. The release uses exchange protocol **7**.
4. Start the server and connect. The server needs outbound HTTPS access to Binance for live prices and CoinGecko for supply refreshes. The client renders the GUI and local coin artwork.

## Quick start

| Goal | Example |
| --- | --- |
| Fund your account | Open **Portfolio → EMC Exchange**, choose **EMC → USDT**, and enter **25 USDT**. At the default rate, this uses **2,500 EMC**. |
| Buy your first coin | Choose **Spot**, select **BTC**, enter a quantity or total, and review the preview and available maximum. Buy at market, or enter a price and place a limit order. |
| Open your first futures position | Choose **Futures**, select **BTC**, enter **20 USDT** margin and **5×** leverage, select **Long**, then review and confirm. The indicated position size is **100 USDT**. |
| Send funds to another player | Choose **Portfolio → Transfer**, select USDT, enter the recipient’s Minecraft name and **3 USDT**, then confirm. The recipient receives **2.94 USDT** after the **0.06 USDT** fee. |
| Check a balance via chat | Use `/projecte_crypto spot balance BTC` to see your BTC and USDT balances and available amounts. |

Prices, available supply and account reserves determine whether an order can execute. The spot minimum is **5 USDT**. The default EMC exchange minimum and the minimum margin to open a futures position are also **5 USDT**.

## Trading and features

### ⚡ EMC and USDT

EMC is read from the ProjectE knowledge capability. Deposits debit whole EMC and credit in-game USDT. Withdrawals debit USDT and return whole EMC after the server’s withdrawal fee. The default rate is **100 EMC per USDT** and the default USDT-to-EMC fee is **0.5%**. At those settings, withdrawing **10 USDT** yields **995 EMC**. The server rounds EMC purchase cost up and EMC withdrawal proceeds down.

### Spot market

- **Market orders** execute against a fresh Binance spot quote. The spot trading fee is **0%**.
- **Limit orders** execute when the current quote meets the limit. A buy reserves USDT and a sell reserves coins. The server rechecks balances and supply at execution. Orders can trigger while their owner is offline.
- **Stop Loss**, **Take Profit**, and **Trailing Stop** are available for spot sells. A trailing rule follows an observed high and triggers on a configured absolute or percentage drop.
- **MAX** and percentage buttons use the allowed quantity. The buy limit accounts for free USDT and the world’s remaining supply, while the sell limit uses free coins. Hover over the displayed maximum to see its full value.

For example, placing a BTC limit buy below spot price reserves the necessary funds. Open the order row to manage it, or use its **Close** button to cancel and release the reserve.

### 📈 Isolated futures

Choose **Long** for positive exposure or **Short** for negative exposure. Opening requires at least **5 USDT** of isolated margin. Leverage ranges from **1× to 125×**. The initial notional is margin multiplied by leverage, and entry price determines the quantity.

- **Market and limit entries** use a confirmation step. Limit entries reserve margin and may fill while you are offline.
- **PnL** tracks the change from the stored entry basis, with the sign reversed for shorts. The position panel uses Binance **Mark Price** for unrealized PnL. Voluntary closing uses the eligible trade quote unless Mark Price has already caused liquidation.
- **Liquidation** uses fresh Mark Price. It occurs when the position’s loss reaches its isolated margin. The position’s payout has a floor of zero.
- **Stop Loss and Take Profit** can use absolute prices or presets based on return on isolated margin. Open positions also support trailing protection. Add margin to change liquidation exposure while retaining quantity, or increase the position using its original leverage.
- **Management** opens from the position row. The row’s **Close** button requests confirmation of a full close.

Ignoring display rounding, a **100 USDT** long gains about **2 USDT** on a 2% rise from entry. At the same entry and size, a short loses about **2 USDT** on that rise. These are virtual changes to the isolated position.

### 📊 Charts and market availability

Select a market, browse or search the market drawer, and mark favorites. Switch between **candlestick** and **line** charts. Pan and zoom, inspect candles with the crosshair, toggle volume, reset the view, or open the chart in fullscreen mode. The time axis uses the client language and local time zone.

**Intervals:** `1m` · `5m` · `15m` · `30m` · `1h` · `4h` · `1d` · `1w` · `1M`.

Binance supplies spot and USD-M futures data, including separate Last Price and Mark Price feeds. CoinGecko supplies circulation and market cap and is never a trade-price fallback. When a necessary price becomes stale, affected transactions wait or are rejected. A stale Mark Price does not trigger liquidation. The mod can use the last stored supply snapshot until CoinGecko data is available again.

### Portfolio, statistics and history

- **Assets** shows free and reserved balances, spot value, futures exposure, unrealized PnL, pending payouts, and allocation. The history chart uses recorded portfolio snapshots. An incomplete valuation is marked unavailable when a required price is missing.
- **Statistics** reports turnover, realized and unrealized PnL, trade counts, wins and losses, win rate, liquidations, deposits, withdrawals and recorded fees.
- **History** keeps up to 1,000 recent operations per player. Filter between transfers, spot, futures and EMC exchange. Rows distinguish the traded asset from the settlement currency. Hover over a trade to see the recorded quantity and the settlement amount. Older entries can omit details that were never stored.

### 🤝 Player transfers

Send in-game USDT or a supported spot coin to another Minecraft player. The sender pays the gross amount, and the recipient receives the amount after the **2%** fee. USDT fees round down to two fractional digits, and coin fees round down to the ledger’s eight fractional digits. Fees leave the world economy and appear in the sender’s statistics. Coin transfers require a fresh spot quote for the transfer valuation.

Offline recipients can receive funds if the server knows their profile and has their save in the world. USDT transfer chat is private and delivered at the next login when needed. It is independent of notification and sound preferences.

## Supported assets

| | | | |
| --- | --- | --- | --- |
| AAVE · Aave | ADA · Cardano | ATOM · Cosmos | AVAX · Avalanche |
| BNB · BNB | BTC · Bitcoin | DOGE · Dogecoin | DOT · Polkadot |
| ETH · Ethereum | GRAM · Gram | LINK · Chainlink | LTC · Litecoin |
| PEPE · Pepe | SHIB · Shiba Inu | SOL · Solana | SUI · Sui |
| TRX · TRON | UNI · Uniswap | XLM · Stellar | XRP · XRP |

**USDT** is the in-game settlement currency. Pair availability is determined by the provider and freshness at runtime. SHIB and PEPE futures contract prices are normalized to a per-coin price in the mod.

## Interface and languages

The appearance mode and font are independently selectable. Use the built-in modern SansSerif rendering or the Minecraft font. The exchange uses pixel-edged panels, fade transitions, optional interface sounds, adjustable volume, notification duration, animation speed and chart refresh interval. Volume bars are off by default.

| Language | Locale | Language | Locale | Language | Locale |
| --- | --- | --- | --- | --- | --- |
| English | `en_us` | Russian | `ru_ru` | German | `de_de` |
| Spanish | `es_es` | French | `fr_fr` | Italian | `it_it` |
| Japanese | `ja_jp` | Korean | `ko_kr` | Dutch | `nl_nl` |
| Polish | `pl_pl` | Portuguese (Brazil) | `pt_br` | Turkish | `tr_tr` |
| Ukrainian | `uk_ua` | Chinese (Simplified) | `zh_cn` | Chinese (Traditional) | `zh_tw` |

## Server operation

The server owns all financial changes. It checks ownership, balances, reserves, applicable price freshness, supply and position limits. Financial changes use decimal or whole-EMC arithmetic rather than displayed values. A per-world journal serializes updates and stores transfer fees with both sides of the transfer. The EMC bridge records a pending exchange and a player checkpoint so it can recover from an interrupted exchange.

Polling runs per world on server workers. Market snapshots and candle pages are cached. Clients reuse a bundled 21-icon atlas and draw visible portions of lists. Back up the complete world with the server stopped so the journal and ProjectE balances can be restored together.

For example, admins can inspect a player with `/projecte_crypto inspect Alex`. An administrative grant such as `/projecte_crypto give Alex USDT 100` is checked against the server’s operator and console permissions.

## Project documentation

| Document | Coverage |
| --- | --- |
| [Command reference](docs/COMMANDS.md) | All registered commands, syntax, examples, permissions and argument rules |
| [Architecture and configuration](docs/ARCHITECTURE.md) | Market services, protocol, journal, recovery, data paths and build layout |
| [Release notes](docs/releases/1.0.1.md) | Version 1.0.1 notes in English and Russian |
| [Version 1.0.0 archive](docs/releases/1.0.0.md) | Notes for the original release |
| [Changelog](CHANGELOG.md) | Released changes |
| [Contributing](CONTRIBUTING.md) | Development setup and verification tasks |
| [Security](SECURITY.md) | Private reporting and server data handling |

## License and artwork

Project code and documentation are licensed under the [MIT License](LICENSE), © 2026 SSS_Loc. Third-party artwork retains its own terms and brand rights. Details are in the [coin artwork notices](src/main/resources/META-INF/third-party/coin-artwork.md). Project Crypto Exchange is an independent, unofficial add-on for ProjectE, developed separately from the ProjectE team.

[forge]: https://files.minecraftforge.net/net/minecraftforge/forge/index_1.20.1.html
[projecte]: https://www.curseforge.com/minecraft/mc-mods/projecte
