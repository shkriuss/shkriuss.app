# 0052 Prices and quantities as whole hundred-millionths

- Status: Accepted
- Date: 2026-12-24
- Source: the specification of Trades
  ([spec.md](../apps/trades/spec.md#prices-and-quantities)). The owner's
  rules for Budget and Trades are in "Notes for each app" of
  [PROMPTS.md](../development/PROMPTS.md#notes-for-each-app). On
  2026-12-24 the owner decided that Trades is for shares, funds, crypto
  and forex priced in ordinary currencies, with up to 8 decimal places,
  and that nothing is converted. Claude proposed the details, and the
  owner accepted them the same day, with the plan for the specification.

## Context

- [0048](0048-money-as-whole-minor-units.md) stores an amount of money as
  a whole number of minor units, never as a floating-point number. It
  leaves to Trades' specification what Trades adds.
- The price of one share, coin or unit often has more decimal places than
  its currency: 1.08345 USD for a euro, 0.00001234 USD for a coin. In
  whole cents the first would be 1.08 and the second 0.
- A quantity can be a part of one: 0.25 of a share, 0.00000001 BTC.
- A floating-point number holds neither exactly, and their products and
  sums drift.
- A quantity times a price is money. It can have more decimal places
  than the currency, so it must be rounded somewhere.
- A signed 64-bit integer holds numbers of up to 18 digits without
  exception.
- What a stored number means cannot change later without a new data
  version and a reader for the old one
  ([backup-format.md](../architecture/backup-format.md#the-data-version)).

## Decision

1. A price and a quantity are each a whole number of
   **hundred-millionths** (10^-8), stored as a signed 64-bit integer:
   `INTEGER` in SQLite, int64 in a backup and in sync. 10 shares are
   1,000,000,000. A price of 1.08345 is 108,345,000.
2. The 8 decimal places are the same for every asset and every currency.
   They are not stored in a record. Another number would need a new data
   version.
3. A price is a price of one, in the currency of its trade. It is not an
   amount in the sense of 0048. A fee is one, in whole minor units.
4. **The value** of a buy or sell is its quantity times its price, worked
   out exactly with whole numbers of any size, and rounded once, a half
   up, to the currency's minor unit. From there it is an amount as in
   0048, and only whole minor units are added.
5. A value is never stored. It is worked out from the quantity and the
   price each time.
6. No floating-point number holds a price or a quantity anywhere: in what
   was typed, a product, a comparison or what a screen shows.
7. Currencies come from the table of 0048. A coin can be what is traded,
   not the currency of a price.
8. The specification of the app sets the limits, also the largest product
   of a quantity and a price.

## Options rejected

- **A floating-point number.** It is not exact, and the owner ruled it
  out for money.
- **A price in minor units**, as an amount. It cannot hold 1.08345 USD or
  the price of a cheap coin.
- **Decimal places stored in each record.** Every reader would have to
  check one more value, and two records could hold one price in two ways.
  Nothing the owner trades needs it.
- **More decimal places for all.** Some coins have 18. A 64-bit integer
  would then hold no quantity above 9.
- **Decimal text.** It is exact, but every reader would have to parse it,
  and one number has many spellings.
- **The value typed or stored beside the price.** It would match a
  broker's statement to the cent. But the three numbers could contradict
  each other after an edit, a restore or sync.
- **One rounding at the end**, over the exact sum of a trade. The rows on
  the screen would then not always add up to the result below them.

## Consequences

- Trades can hold a quantity of 0.00000001 up to 9,999,999,999.99999999,
  and a price up to the same. A part of a coin below 8 decimal places
  cannot be typed.
- The product of two such numbers can pass 64 bits. It is worked out as a
  `BigInteger`, also in the check of a limit.
- A sum of quantities can pass 64 bits too: ten of the largest do. It is
  worked out as a `BigInteger`, also to tell whether a trade is closed.
- SQLite cannot add up values: a sum of products needs the rounding of
  each. Nor can it add up quantities: its `SUM` stops with an error past
  64 bits. The app works out both in code.
- A price with more than 8 decimal places cannot be typed either, and
  very cheap coins have such prices. A value from a rounded price is off by up to
  0.01 of the currency for each million coins, unless the user adds the
  difference to the fee.
- A result can differ from a broker's by a cent or two, where the broker
  rounds in another way. The user can put the difference into the fee.
- A price and a quantity are a fixed 8 bytes each in a backup and in
  sync, so a sealed record's length gives nothing away about them.
- Tests cover typing and showing at each limit, the rounding on both
  sides of a half for currencies with 0, 2 and 3 decimal places, and
  products and sums of quantities past 64 bits.
- A later app with prices of its own follows this record, or says in a
  new one why not.
