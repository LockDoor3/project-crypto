# Справочник команд

[English](COMMANDS.md) · [Главная](../README_RU.md)

В таблицах указан полный синтаксис Brigadier. Квадратные скобки выделяют необязательный блок. В консоли сервера команды вводятся без начального `/`.

| Доступ | Одиночный мир | Выделенный сервер | Консоль |
| --- | --- | --- | --- |
| M · Рыночные данные | Любой игрок | Любой игрок | Да |
| P · Игрок | Игрок мира | Подключённый игрок, действия со своим счётом | Нет |
| A · Администратор | Игрок с разрешёнными читами, уровень от 2 | Оператор с уровнем от 1 | Серверная консоль и RCON, уровень 4 |

Административные изменения проверяются на сервере. Обычный игрок не может выполнить `give`, `set`, `take` или `limit`.

## Рынок

| Синтаксис | Назначение | Пример | Доступ |
| --- | --- | --- | --- |
| `/projecte_crypto market <asset>` | Цена спота, статистика за 24 часа и доступные данные CoinGecko. | `/projecte_crypto market BTC` | M |
| `/projecte_crypto market futures <asset>` | Фьючерсные Last Price и Mark Price. | `/projecte_crypto market futures ETH` | M |
| `/projecte_crypto market candles <asset> <interval> [<before>]` | Сводка страницы спотовых свечей с количеством, старейшим временем и последней ценой закрытия. | `/projecte_crypto market candles BTC 15m` | M |
| `/projecte_crypto market futures candles <asset> <interval> [<before>]` | Сводка страницы фьючерсных свечей до указанной метки. | `/projecte_crypto market futures candles ETH 1h 1764547200000` | M |

## EMC и спот

| Синтаксис | Назначение | Пример | Доступ |
| --- | --- | --- | --- |
| `/projecte_crypto exchange buy <amount>` | Списать EMC из ProjectE и получить указанную сумму USDT. | `/projecte_crypto exchange buy 25` | P |
| `/projecte_crypto exchange sell <amount>` | Списать USDT и получить EMC за вычетом комиссии вывода. | `/projecte_crypto exchange sell 10` | P |
| `/projecte_crypto spot buy <asset> <amount>` | Купить указанное количество монет по актуальной спотовой цене. | `/projecte_crypto spot buy BTC 0.001` | P |
| `/projecte_crypto spot sell <asset> <amount>` | Продать указанное количество свободных монет по актуальной цене. | `/projecte_crypto spot sell BTC 0.001` | P |
| `/projecte_crypto spot balance <asset>` | Показать свои доступные и общие остатки монеты и USDT. | `/projecte_crypto spot balance BTC` | P |
| `/projecte_crypto order create <asset> <type> buy <quantity> <trigger>` | Разместить ордер покупки. Допустим тип `limit`. | `/projecte_crypto order create BTC limit buy 0.001 50000` | P |
| `/projecte_crypto order create <asset> <type> sell <quantity> <trigger>` | Разместить ордер продажи одного из пяти разрешённых типов. | `/projecte_crypto order create BTC trailing_percent sell 0.001 5` | P |
| `/projecte_crypto order edit <id> <quantity> <trigger>` | Заменить количество и порог своего ордера. Актив, направление и тип сохраняются. | `/projecte_crypto order edit 4cae6830-026d-46f2-b3c5-d433981b094e 0.001 55000` | P |
| `/projecte_crypto order cancel <id>` | Отменить свой спотовый ордер и освободить резерв. | `/projecte_crypto order cancel 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto order list` | Показать свои спотовые ордера и их идентификаторы. | `/projecte_crypto order list` | P |

## Переводы

| Синтаксис | Назначение | Пример | Доступ |
| --- | --- | --- | --- |
| `/projecte_crypto transfer <recipient> <amount>` | Подготовить перевод указанной полной суммы USDT. | `/projecte_crypto transfer Alex 3` | P |
| `/projecte_crypto transfer_asset <recipient> <asset> <amount>` | Подготовить перевод полного количества монет. При исполнении нужна свежая спотовая котировка. | `/projecte_crypto transfer_asset Alex ETH 0.01` | P |
| `/projecte_crypto transfer_confirm <request>` | Подтвердить свой действующий перевод выданным одноразовым UUID. | `/projecte_crypto transfer_confirm 4cae6830-026d-46f2-b3c5-d433981b094e` | P |

## Фьючерсы

| Синтаксис | Назначение | Пример | Доступ |
| --- | --- | --- | --- |
| `/projecte_crypto futures open <asset> long <amount> <leverage> [protection <stop> <take>]` | Подготовить изолированный рыночный Long. | `/projecte_crypto futures open BTC long 25 5 protection r-0.05 r0.25` | P |
| `/projecte_crypto futures open <asset> short <amount> <leverage> [protection <stop> <take>]` | Подготовить изолированный рыночный Short. | `/projecte_crypto futures open ETH short 25 3` | P |
| `/projecte_crypto futures close <id>` | Открыть подтверждение полного закрытия своей позиции. | `/projecte_crypto futures close 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto futures confirm <token>` | Исполнить действующее подтверждение открытия, размещения лимитного ордера или закрытия. | `/projecte_crypto futures confirm 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto futures decline <token>` | Отказаться от текущего подтверждения по фьючерсам. | `/projecte_crypto futures decline 4cae6830-026d-46f2-b3c5-d433981b094e` | P |
| `/projecte_crypto futures increase <id> <amount>` | Добавить маржу и увеличить размер позиции по текущей цене с исходным плечом. | `/projecte_crypto futures increase 4cae6830-026d-46f2-b3c5-d433981b094e 10` | P |
| `/projecte_crypto futures margin <id> <amount>` | Пополнить изолированную маржу при прежнем количестве монет. | `/projecte_crypto futures margin 4cae6830-026d-46f2-b3c5-d433981b094e 10` | P |
| `/projecte_crypto futures protect <id> <rule> <price>` | Установить защитное правило своей позиции. `0` отключает правило. | `/projecte_crypto futures protect 4cae6830-026d-46f2-b3c5-d433981b094e trailing_percent 5` | P |
| `/projecte_crypto futures list` | Показать свои позиции и активные фьючерсные лимитные ордера с UUID. | `/projecte_crypto futures list` | P |
| `/projecte_crypto futures limit create <asset> long <amount> <leverage> <price> [protection <stop> <take>]` | Подготовить лимитный Long. Подтверждение резервирует маржу. | `/projecte_crypto futures limit create BTC long 25 5 50000` | P |
| `/projecte_crypto futures limit create <asset> short <amount> <leverage> <price> [protection <stop> <take>]` | Подготовить лимитный Short с необязательной защитой. | `/projecte_crypto futures limit create ETH short 25 3 4000 protection 4400 3500` | P |
| `/projecte_crypto futures limit edit <id> <amount> <price>` | Изменить маржу и цену своего фьючерсного ордера. Актив, направление, плечо и параметры защиты сохраняются. | `/projecte_crypto futures limit edit 4cae6830-026d-46f2-b3c5-d433981b094e 30 49000` | P |
| `/projecte_crypto futures limit cancel <id>` | Отменить свой лимитный ордер и освободить маржу. | `/projecte_crypto futures limit cancel 4cae6830-026d-46f2-b3c5-d433981b094e` | P |

## Команды администратора

| Синтаксис | Назначение | Пример | Доступ |
| --- | --- | --- | --- |
| `/projecte_crypto inspect <player>` | Посмотреть баланс USDT и ожидающую выплату игрока в сети. | `/projecte_crypto inspect Alex` | A |
| `/projecte_crypto set <player> <amount>` | Задать баланс USDT игрока в сети с учётом резервов и ожидающих выплат. | `/projecte_crypto set Alex 100` | A |
| `/projecte_crypto give <player> USDT <amount>` | Зачислить USDT игроку в сети. `USDT` указывается буквально. | `/projecte_crypto give Alex USDT 100` | A |
| `/projecte_crypto take <player> USDT <amount>` | Списать свободные USDT игрока в сети. `USDT` указывается буквально. | `/projecte_crypto take Alex USDT 10` | A |
| `/projecte_crypto limit <asset> <amount>` | Задать предел общего спотового предложения актива в мире. Ноль блокирует новые покупки. | `/projecte_crypto limit BTC 10000` | A |

## Аргументы

| Аргумент | Значение |
| --- | --- |
| `<asset>` | Поддерживаемый тикер, например `BTC` или `PEPE`. Для перевода USDT используется `transfer`. |
| `<amount>` / `<quantity>` | Десятичное число с точкой. USDT для EMC-обмена, перевода USDT, маржи и управления балансом. Монеты для спота, перевода криптовалюты и лимита предложения. Для USDT и монет допустимо до восьми дробных знаков. |
| `<interval>`, `<before>` | `1m`, `5m`, `15m`, `30m`, `1h`, `4h`, `1d`, `1w` или `1M`. Необязательная положительная метка Unix в миллисекундах для времени открытия самой старой уже полученной свечи. |
| `<type>`, `<trigger>` | Типы спота — `limit`, `stop_loss`, `take_profit`, `trailing_absolute`, `trailing_percent`. Порог первых трёх — цена USDT. Для `trailing_absolute` это расстояние в USDT, для `trailing_percent` — процент меньше 100. При изменении трейлинга отсчёт начинается с текущей цены. |
| `<price>`, `<leverage>` | Фьючерсная лимитная цена в USDT за монету. В `protect` смысл порога зависит от правила. Плечо — целое число от 1 до 125. Минимальная маржа открытия — 5 USDT. |
| `<stop>`, `<take>`, `<rule>` | Укажи абсолютную цену, `0` для отключения или доходность относительно маржи для фиксированной защиты. `r-0.05` означает SL −5%, `r0.25` — TP +25%. В `protect` доступны `stop_loss`, `take_profit`, `trailing_absolute`, `trailing_percent`. Для трейлинга укажи положительное расстояние в USDT или процент меньше 100. `0` отключает правило. |
| `<player>`, `<recipient>` | `player` выбирает одного игрока в сети. `recipient` — ник Minecraft. Для офлайн-получателя серверу нужны известный профиль и сохранение в этом мире. |
| `<id>`, `<token>`, `<request>` | Укажи фактический UUID ордера или позиции из списка. UUID подтверждения выдаётся для текущего игрока и операции и истекает через 30 секунд. UUID в примерах иллюстрируют синтаксис. |
