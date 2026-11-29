# Command reference

[Русский](COMMANDS_RU.md) · [Overview](../README.md)

The tables show the full Brigadier syntax. Square brackets enclose an optional block. Omit the leading slash in the server console.

| Access | Singleplayer | Dedicated server | Console |
| --- | --- | --- | --- |
| M · Market information | Any player | Any player | Yes |
| P · Player | Local player | Connected player operating on their own account | No |
| A · Administrator | Player with cheats enabled and permission level 2 or higher | Operator with permission level 1 or higher | Server console and RCON, level 4 |

Administrative economy changes are gated by the server. A regular player cannot run `give`, `set`, `take`, or `limit`.

## Market data

| Syntax | Purpose | Example | Access |
| --- | --- | --- | --- |
| `/projecte_crypto market <asset>` | Spot quote, 24-hour statistics and CoinGecko data when available. | `/projecte_crypto market BTC` | M |
| `/projecte_crypto market futures <asset>` | Futures Last Price and Mark Price. | `/projecte_crypto market futures ETH` | M |
| `/projecte_crypto market candles <asset> <interval> [<before>]` | Summary of one spot candle page, including count, oldest timestamp and last close. | `/projecte_crypto market candles BTC 15m` | M |
| `/projecte_crypto market futures candles <asset> <interval> [<before>]` | Summary of a futures candle page preceding the given timestamp. | `/projecte_crypto market futures candles ETH 1h 1764547200000` | M |

## EMC and spot

| Syntax | Purpose | Example | Access |
| --- | --- | --- | --- |
| `/projecte_crypto exchange buy <amount>` | Debit ProjectE EMC and credit the specified USDT amount. | `/projecte_crypto exchange buy 25` | P |
| `/projecte_crypto exchange sell <amount>` | Debit USDT and credit EMC after the configured withdrawal fee. | `/projecte_crypto exchange sell 10` | P |
| `/projecte_crypto spot buy <asset> <amount>` | Buy the given number of coins at the current fresh spot price. | `/projecte_crypto spot buy BTC 0.001` | P |
| `/projecte_crypto spot sell <asset> <amount>` | Sell the given number of free coins at the current fresh spot price. | `/projecte_crypto spot sell BTC 0.001` | P |
| `/projecte_crypto spot balance <asset>` | Show own available and total amounts for the asset and USDT. | `/projecte_crypto spot balance BTC` | P |
| `/projecte_crypto order create <asset> <type> buy <quantity> <trigger>` | Place a buy order; only the `limit` type is accepted. | `/projecte_crypto order create BTC limit buy 0.001 50000` | P |
| `/projecte_crypto order create <asset> <type> sell <quantity> <trigger>` | Create a sell order using one of the five supported order types. | `/projecte_crypto order create BTC trailing_percent sell 0.001 5` | P |
| `/projecte_crypto order edit <id> <quantity> <trigger>` | Replace quantity and threshold of an owned spot order. Side, asset and type are retained. | `/projecte_crypto order edit 4cae6830-026d-46f2-b3c5-d433981b094e 0.001 55000` | P |
| `/projecte_crypto order cancel <id>` | Cancel an owned spot order and release its reserve. | `/projecte_crypto order cancel 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto order list` | List owned spot orders and their IDs. | `/projecte_crypto order list` | P |

## Transfers

| Syntax | Purpose | Example | Access |
| --- | --- | --- | --- |
| `/projecte_crypto transfer <recipient> <amount>` | Prepare a transfer of the specified gross USDT amount. | `/projecte_crypto transfer Alex 3` | P |
| `/projecte_crypto transfer_asset <recipient> <asset> <amount>` | Prepare a transfer of the specified gross coin quantity. Execution requires a fresh spot quote. | `/projecte_crypto transfer_asset Alex ETH 0.01` | P |
| `/projecte_crypto transfer_confirm <request>` | Confirm the sender’s current transfer draft using the generated one-time request UUID. | `/projecte_crypto transfer_confirm 4cae6830-026d-46f2-b3c5-d433981b094e` | P |

## Futures

| Syntax | Purpose | Example | Access |
| --- | --- | --- | --- |
| `/projecte_crypto futures open <asset> long <amount> <leverage> [protection <stop> <take>]` | Preview an isolated market long. | `/projecte_crypto futures open BTC long 25 5 protection r-0.05 r0.25` | P |
| `/projecte_crypto futures open <asset> short <amount> <leverage> [protection <stop> <take>]` | Preview an isolated market short. | `/projecte_crypto futures open ETH short 25 3` | P |
| `/projecte_crypto futures close <id>` | Preview full closure of an owned position. | `/projecte_crypto futures close 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto futures confirm <token>` | Execute the current opening, limit placement or closing draft. | `/projecte_crypto futures confirm 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto futures decline <token>` | Discard the current futures draft. | `/projecte_crypto futures decline 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto futures increase <id> <amount>` | Add USDT margin and increase position size at the original leverage and current price. | `/projecte_crypto futures increase 4cae6830-026d-46f2-b3c5-d433981b094e 10` | P |
| `/projecte_crypto futures margin <id> <amount>` | Add isolated margin while retaining position quantity. | `/projecte_crypto futures margin 4cae6830-026d-46f2-b3c5-d433981b094e 10` | P |
| `/projecte_crypto futures protect <id> <rule> <price>` | Set a protection rule on an owned position. `0` disables that rule. | `/projecte_crypto futures protect 4cae6830-026d-46f2-b3c5-d433981b094e trailing_percent 5` | P |
| `/projecte_crypto futures list` | List owned positions and active futures limit orders with their IDs. | `/projecte_crypto futures list` | P |
| `/projecte_crypto futures limit create <asset> long <amount> <leverage> <price> [protection <stop> <take>]` | Preview a limit long. Confirmation reserves margin. | `/projecte_crypto futures limit create BTC long 25 5 50000` | P |
| `/projecte_crypto futures limit create <asset> short <amount> <leverage> <price> [protection <stop> <take>]` | Preview a limit short with optional protection. | `/projecte_crypto futures limit create ETH short 25 3 4000 protection 4400 3500` | P |
| `/projecte_crypto futures limit edit <id> <amount> <price>` | Change margin and limit price of an owned futures order; retain asset, side, leverage and protection parameters. | `/projecte_crypto futures limit edit 4cae6830-026d-46f2-b3c5-d433981b094e 30 49000` | P |
| `/projecte_crypto futures limit cancel <id>` | Cancel an owned futures limit order and release its reserved margin. | `/projecte_crypto futures limit cancel 4cae6830-026d-46f2-b3c5-d433981b094e` | P |

## Administrator commands

| Syntax | Purpose | Example | Access |
| --- | --- | --- | --- |
| `/projecte_crypto inspect <player>` | Read an online player’s USDT balance and pending payout. | `/projecte_crypto inspect Alex` | A |
| `/projecte_crypto set <player> <amount>` | Set an online player’s available USDT balance subject to reserves and pending payouts. | `/projecte_crypto set Alex 100` | A |
| `/projecte_crypto give <player> USDT <amount>` | Credit USDT to an online player. `USDT` is a required literal. | `/projecte_crypto give Alex USDT 100` | A |
| `/projecte_crypto take <player> USDT <amount>` | Debit free USDT from an online player. `USDT` is a required literal. | `/projecte_crypto take Alex USDT 10` | A |
| `/projecte_crypto limit <asset> <amount>` | Override the world’s total spot supply ceiling for the asset; zero suspends new buys. | `/projecte_crypto limit BTC 10000` | A |

## Arguments

| Argument | Meaning |
| --- | --- |
| `<asset>` | Supported ticker such as `BTC` or `PEPE`. USDT is the quote currency, so use `transfer` for USDT transfers. |
| `<amount>` / `<quantity>` | Decimal with a dot. USDT for EMC exchange, USDT transfers, futures margin and balance administration. Coins for spot, asset transfers and the administrative supply limit. Enter spot and USDT amounts with up to eight fractional digits. |
| `<interval>`, `<before>` | `1m`, `5m`, `15m`, `30m`, `1h`, `4h`, `1d`, `1w` or `1M`. Optional positive Unix milliseconds for the opening time of the oldest candle already received. |
| `<type>`, `<trigger>` | Spot types are `limit`, `stop_loss`, `take_profit`, `trailing_absolute`, `trailing_percent`. Trigger is an absolute USDT price for the first three, a USDT distance for `trailing_absolute`, or a percentage below 100 for `trailing_percent`. Editing a trailing spot order restarts its reference at the current price. |
| `<price>`, `<leverage>` | Futures limit price in USDT per coin. With `protect`, the value is interpreted by the rule. Leverage is an integer from 1 to 125. The opening margin starts at 5 USDT. |
| `<stop>`, `<take>`, `<rule>` | Use absolute prices, `0` to disable, or margin returns for fixed protections, such as `r-0.05` (−5% SL) and `r0.25` (+25% TP). `protect` accepts `stop_loss`, `take_profit`, `trailing_absolute`, `trailing_percent`. Trailing values are a positive USDT distance or percentage below 100; `0` disables the rule. |
| `<player>`, `<recipient>` | `player` selects one online player. `recipient` is a Minecraft nickname; a known offline profile with a save in the world is also supported. |
| `<id>`, `<token>`, `<request>` | Use an actual order or position UUID from the relevant list. Confirmation UUIDs are generated for the current player and draft and expire after 30 seconds. UUIDs in the examples illustrate syntax. |
