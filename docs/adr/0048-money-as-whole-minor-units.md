# 0048 Money as whole minor units

- Status: Accepted
- Date: 2026-12-12
- Source: the specification of Budget
  ([spec.md](../apps/budget/spec.md#money)). The owner's rules for
  Budget and Trades are in "Notes for each app" of
  [PROMPTS.md](../development/PROMPTS.md#notes-for-each-app): money as
  whole minor units, never floating point; currencies; no network price
  data. The owner decided on 2026-12-11 that each entry of Budget has
  its own currency, and that nothing is converted. Claude proposed the
  details in
  [pull request 201](https://github.com/shkriuss/shkriuss.app/pull/201).
  In its review the owner chose, on 2026-12-12, that a new currency
  raises the data version, over decimal places stored in each record.
  The owner accepted this record as it stands, with Decision 4, in the
  review of that pull request, on 2026-12-12.

## Context

- Budget, and later Trades, store amounts of money. A floating-point
  number cannot hold 0.10 exactly, and sums of such numbers drift.
- Currencies differ in their minor units. ISO 4217 gives each currency
  its number of decimal places: 2 for GEL, 0 for JPY, 3 for KWD.
- Android takes its currency data from Unicode CLDR, through ICU. For
  some codes its decimal places differ from ISO 4217's: IQD and RSD
  have 0 there, and 3 and 2 in ISO 4217. That data can also change with
  an update of Android.
- A stored amount means nothing without its decimal places. If they
  changed under a stored amount, 12.50 could become 1,250.
- Data apps have no network
  ([0005](0005-no-network-permission-in-data-apps.md)).
- An app's records go into backups and through sync in the app's data
  version. An older app refuses a backup of a newer data version, and
  sync skips such a record as "newer" until the app is updated
  ([backup-format.md](../architecture/backup-format.md#the-data-version),
  [sync-protocol.md](../architecture/sync-protocol.md#records-that-are-skipped)).
  Every record an app seals carries the app's data version, whatever
  it holds
  ([The sealed record](../architecture/sync-protocol.md#the-sealed-record)).
- ISO 4217 adds currencies from time to time, about one a year: VED,
  SLE, ZWG and XCG are recent ones.

## Decision

1. An amount is a whole number of minor units, stored as a signed
   64-bit integer: `INTEGER` in SQLite, int64 in a backup and in sync.
   Each app sets the limits of its amounts in its specification.
2. A currency is stored as its ISO 4217 code, three letters A to Z.
3. The decimal places of each currency come from a table in the app's
   code, made from ISO 4217's list of current currencies. Funds codes,
   precious metals, the units of the bond markets, XDR, XSU, XUA, XTS
   and XXX are left out. The app never takes decimal places from
   Android.
4. A code is never taken out of the table, and its decimal places never
   change once the app ships it. If ISO 4217 changes them, the table
   keeps the old number, so a stored amount always means what it meant.
   Only a new code changes the table, and it raises the app's data
   version.
5. No floating-point number holds an amount anywhere: in what was typed,
   a sum, a comparison or what a screen shows. A typed amount is read
   digit by digit into minor units. Sums are exact at any size. An
   amount is shown from its exact value (`BigDecimal`) through ICU's
   `NumberFormatter`, with exactly the table's decimal places.
6. No app of the suite takes prices or exchange rates from a network.
   Budget converts nothing. Whether Trades converts, with rates that the
   user types, is for its specification.
7. The table and the code for money live in `feature/budget` while
   Budget is the only app with money. When a second app needs them,
   they move into a module in `core`, with no change to what is stored.

## Options rejected

- **A floating-point number**, such as a `Double`. It is not exact, and
  the owner ruled it out.
- **An amount stored as decimal text.** It is exact, but SQLite could
  not add or compare it, and every reader would have to parse it.
- **Decimal places from Android**, as `Currency.getDefaultFractionDigits`
  gives them. They differ from ISO 4217 for some codes, and an update
  of Android could change what stored amounts mean.
- **Decimal places stored in each record.** A new code would then reach
  an older app without a new data version, and sync would not wait for
  it. But every amount, and the settings, would carry one more value,
  every reader would check it against the table, and an older app would
  need rules for a code it does not know. The owner chose the fixed
  table and the new data version, which is the format's own way to
  bring a change.
- **Exchange rates or prices from a network.** The owner ruled out
  network price data, and data apps have no network.

## Consequences

- Budget's specification says how an amount is typed and shown, and
  what its limits are ([Money](../apps/budget/spec.md#money)).
- Tests check the table against ISO 4217's list, as the app ships it;
  typing, with each decimal mark and each limit; sums past 64 bits; and
  showing in several languages.
- A new currency in the table needs a new data version and a reader for
  the older one. Every record that the newer app seals carries the new
  data version, not only the records in the new currency. So an older
  app skips every record from that phone as "newer" and stops sending.
  Sync between phones on the two versions waits until all are updated,
  about once a year.
- A code whose decimal places ISO 4217 changes keeps its old number in
  the app. Amounts typed after the change still use it, so the app may
  show more or fewer decimal places than ISO 4217 then gives. No stored
  amount changes its meaning.
- An amount is a fixed 8 bytes in a backup and in sync, so a sealed
  record's length gives nothing away about it.
- Trades follows this record. Its specification says what it adds.
