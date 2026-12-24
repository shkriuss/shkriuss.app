# Trades: specification

What Trades does, screen by screen, what it stores, how it works out a
result, what happens when something goes wrong, and what goes into its
backup. Where Water, Tasks, Notes, Budget or Meals already decided a
part, this page links to [Water's specification](../water/spec.md),
[Tasks' specification](../tasks/spec.md),
[Notes' specification](../notes/spec.md),
[Budget's specification](../budget/spec.md) or
[Meals' specification](../meals/spec.md) and says only what differs. If
this page is wrong, or silent on something that is not small, the fix is
a change to this page first, agreed with the owner.

- Package `app.shkriuss.trades`. App name in keys and backups: `trades`.
  Modules `android/feature/trades` and `android/app/trades`.
- One decision record comes from this page:
  [0052](../../adr/0052-prices-and-quantities-as-hundred-millionths.md),
  prices and quantities as whole hundred-millionths. Money follows
  [0048](../../adr/0048-money-as-whole-minor-units.md).
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Trades is for

Trades is a journal of your trades: what you bought and sold, at the
prices and fees you type, why you did it, what came of it and what you
learned. It keeps everything on your phone, with no account and no
network, so it never looks up a price.

## At a glance

| Part | Choice |
|---|---|
| Screens | Trades with one trade open, Results, Settings; the forms for a new trade, for its texts, and for a buy or sell |
| Stored | Trades, their buys and sells, and the settings, in three tables: `trade`, `fill`, `settings` |
| A trade | One asset in one currency, any number of buys and sells, a reason and a lesson |
| A buy or sell | Its day and time, a quantity, a price and a fee |
| Result | Sells minus buys minus fees, once everything is closed ([The result](#the-result)). An open trade has none. |
| Prices and quantities | Up to 8 decimal places, as whole hundred-millionths, never floating point ([Prices and quantities](#prices-and-quantities)) |
| Currencies | Each trade has its own. Totals are per currency. Nothing is converted. |
| Reminders | None. Trades shows no notifications. |
| Deleting | With **Undo**. Then the content is wiped, as in Notes. |
| Backup | Data version 1. Three record types. No files. |
| Sync | Off at first. Every record, through the Sync app. A deleted record goes only once wiped ([Sync](#sync)). |
| Permissions | The two of `core/security`. No notifications, no network, no storage. |

## As in Water, Tasks and Budget

| Part | What differs in Trades |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `TradesActivity`. The destinations are **Trades** (the start), **Results** and **Settings**. Back from an open trade goes to the list. |
| [Settings screen](../water/spec.md#settings-screen) | The section **Money** with [Currency](#settings), then Backup, Sync, Security and About, as in Budget. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Trades", "drinks" becomes "trades": "It holds 420 trades." The file: `trades-2026-12-24.shkbackup`. |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Trades keeps its own list and texts, as Tasks does. |
| [The database](../water/spec.md#the-database) | `trades.db`, version 1, the tables [`trade`](#table-trade), [`fill`](#table-fill), [`settings`](#table-settings), `change_counter` and the seven `sync_` tables of `core/sync-client` from the start ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)). No repair of record times: no version of Trades stamped a time outside the limits. |
| [When the database cannot be read](../water/spec.md#when-the-database-cannot-be-read) | The same, with "Could not open your trades." In Settings it stands in place of Money. |
| [A damaged file](../water/spec.md#a-damaged-file) | The same, for `trades.db`. "Water" becomes "Trades", "drinks" becomes "trades", with no words about reminders. "Start empty?" says "Trades starts with no trades". |
| [Files](../water/spec.md#files) | Nothing: no files. The pending file key move is finished at once, with the same warning. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Trades shows no notifications. |

## Words used on this page

- **Asset.** What is traded, under a name you type: "AAPL", "BTC",
  "EUR/USD". Trades knows nothing else about it.
- **Buy or sell.** One time you bought or sold some of the asset, with
  its day, time, quantity, price and fee. In the code it is a `fill`
  record. Its **side** is buy or sell.
- **Trade.** One asset in one currency, with its buys and sells, a
  **reason** and a **lesson**.
- **Shown.** A trade that is not deleted. A buy or sell that is not
  deleted, and whose trade is shown. Everything on the screens, and
  every number, counts shown records only.
- **Closed.** A trade with at least one buy or sell, whose bought and
  sold quantities are equal. Any other trade is **open**.
- **Value.** Quantity times price, rounded to the currency's minor unit
  ([The result](#the-result), point 1).
- **Minor unit** and **decimal places** of a currency, as in
  [Budget](../budget/spec.md#words-used-on-this-page).
- **Wipe**, as in [Notes](../notes/spec.md#words-used-on-this-page)
  ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
  **Characters** are Unicode code points.

## Screens

### Trades

1. Top bar: "Trades". One list, with two parts. A part with no trade is
   left out, heading and all.
2. **Open**: the open trades, by their last buy or sell in
   [the order of a trade](#the-result), the newest first. A trade with
   no buy or sell comes before them. Ties: the latest `createdAt`, then
   `id`. A row has the asset's name, and under it:
   - more bought than sold: "Holds 10 · since Thu, 12 Nov 2026";
   - more sold than bought: "Short 10 · since Thu, 12 Nov 2026";
   - no buy or sell: "No buys or sells yet".

   "Since" is the day of the first buy or sell.
3. **Closed**: the closed trades, by their last buy or sell, the newest
   first, with the same ties. Each month has a heading, "December 2026".
   A row has the asset's name, under it "Closed Wed, 16 Dec 2026", and
   at the end the result, "+120.50 USD".
4. With no trade: "No trades yet. Tap New trade to start."
5. A floating button, **New trade**: [the form](#the-new-trade-form). At
   10,000 shown trades, or at 50,000 shown buys and sells, no form
   opens, and a snackbar says why ([Counts](#counts)).
6. A tap on a row opens [the trade](#a-trade). Under 840dp it opens in
   place, with Back. From 840dp, `ShkListDetailScaffold`: the list,
   360dp wide, and the open trade beside it, or "Choose a trade."
7. An open trade stays open when a new buy or sell moves its row.

### A trade

1. Top bar: the asset's name, with a menu: **Edit** and **Delete
   trade**.
2. A card. Its first line is the result, or what is open:

   | Trade | Lines |
   |---|---|
   | Closed | "Result +120.50 USD", and under it "Closed Wed, 16 Dec 2026" |
   | Open, more bought | "Holds 10", and under it "The result shows once the trade is closed." |
   | Open, more sold | "Short 10", and the same line under it |
   | No buy or sell | "No buys or sells yet" |

   With a buy or sell, three lines follow: "Bought 10 for 1,000.00 USD"
   or "Nothing bought"; "Sold 10 for 1,122.50 USD" or "Nothing sold";
   "Fees 2.00 USD" or "No fees". Each is a sum over the trade.
3. **Reason** and **Lesson**, two headings with their texts, or "No
   reason written." and "No lesson written." A tap on either text opens
   [the trade form](#the-trade-form).
4. The heading **Buys and sells**, with one row for each, in the order
   of the trade, the earliest first. The row says "Bought 10 at 100.00
   USD" or "Sold 10 at 112.25 USD", under it "Thu, 12 Nov 2026, 14:05 ·
   Fee 1.00 USD", and at the end the value, "1,000.00 USD". With no fee
   the second line ends at the time. A tap opens
   [its form](#the-form-for-a-buy-or-sell).
5. A floating button, **Add a buy or sell**: the same form, empty. At
   50,000 shown buys and sells it opens no form, as on Trades.
6. **Delete trade** asks "Delete the trade AAPL?", with "Its 2 buys and
   sells are deleted too." or "It has no buys or sells.", and **Delete**
   and **Cancel**. The trade closes, with the snackbar "Trade deleted"
   and **Undo**.
7. If a restore or sync deletes the open trade, it closes.

### The new trade form

A bottom sheet at every width, "New trade":

1. **Asset**: one line. The keyboard opens in it.
2. **Currency**: "US dollar (USD)". A tap opens
   [the currency dialog](#the-currency-dialog). It starts in the
   [settings](#settings) currency.
3. The fields of the first buy or sell, as in
   [its form](#the-form-for-a-buy-or-sell), points 1 to 6.
4. **Reason**: as many lines as it needs. It may stay empty.
5. **Save** and **Cancel**.

Save writes the trade and its first buy or sell in one transaction. The
snackbar says "Trade added". The lesson is not here: it comes later, in
[the trade form](#the-trade-form).

### The trade form

A bottom sheet at every width, "Edit trade": **Asset**, **Currency**,
**Reason** and **Lesson**, then **Save** and **Cancel**. The keyboard
does not open by itself.

**The currency can change only to one with as many decimal places.** USD
can become EUR, not JPY. A fee is stored in minor units
([ADR 0048](../../adr/0048-money-as-whole-minor-units.md)), so a fee of
1.25 USD would turn into 125 JPY. The currency dialog then lists only
such currencies, also for a trade with no buy or sell: another phone
could hold one. For any other change, delete the trade and add it again.

### The form for a buy or sell

A bottom sheet at every width, "Add a buy or sell", "Edit buy" or "Edit
sell":

1. **Buy** and **Sell**, two `ShkFilterChip`s, one of them chosen. A
   form that adds starts on **Sell** when the trade holds some, else on
   **Buy**. A new trade starts on **Buy**; **Sell** opens a short trade.
2. **Quantity**: one line, with the decimal keyboard. Under it, for a
   trade that exists, what is open without this buy or sell: "Holds 10
   now.", "Short 10 now." or "Nothing is open now."
3. **Price**: one line, with the decimal keyboard, and the currency's
   code after the text. It is the price of one: one share, one coin, one
   unit of the first currency of a pair.
4. While the quantity and the price can both be read, a line under them:
   "Value 1,000.00 USD". So a rounded value is seen before Save.
5. **Fee**: one line, with the decimal keyboard and the code. Empty
   means no fee.
6. **Date**, "Thu, 12 Nov 2026", opens `ShkDatePicker`, from 1 Jan 1970
   to today. **Time**, "14:05", opens `ShkTimePicker`. A form that adds
   starts today, at the current minute.
7. **Save** and **Cancel**, and **Delete** when editing.

When editing, each field holds the number as it is typed: the digits, the
phone's decimal mark and no grouping. A quantity has no zeros at its
end. A price has at least the currency's decimal places. A fee has
exactly those, and a fee of 0 is empty. So a field that is not touched
always passes the checks.

**Nothing stops you from selling more than you hold.** The trade is then
short, and says so. To close a trade, the quantities must be exactly
equal.

**Delete** closes the form, with the snackbar "Buy deleted" or "Sell
deleted" and **Undo**. A trade can lose its last buy or sell this way. It
stays, under Open, until you delete it.

### Rules of the three forms

1. The numbers are read as [Typing a number](#typing-a-number) says. The
   words under a wrong field:

   | Field | Words |
   |---|---|
   | Quantity | "Enter a quantity.", "Enter the quantity in digits, such as 12.5.", "Enter a quantity above zero.", "A quantity has at most 8 decimal places.", "A quantity is at most 9,999,999,999.99999999." |
   | Price | "Enter a price.", "Enter the price in digits, such as 12.50.", "A price has at most 8 decimal places.", "A price is at most 9,999,999,999.99999999 USD.", "Quantity times price is at most 999,999,999,999 USD." |
   | Fee | "Enter the fee in digits, such as 1.50.", "USD has 2 decimal places.", "JPY has no decimal places.", "A fee is at most 9,999,999,999.99 USD." |

2. An asset has 1 to 40 characters on one line: line breaks and control
   characters become spaces. "Enter the asset, such as AAPL." "An asset
   has at most 40 characters." Two trades may have the same asset.
3. A reason and a lesson have 0 to 2,000 characters each. `\r\n` and
   `\r` become `\n`, and other control characters go. "A reason has at
   most 2,000 characters." "A lesson has at most 2,000 characters."
4. Spaces at both ends of a text go at Save, and in a reason or a lesson
   line breaks too.
5. The date and time may not be later than the current minute: "That
   time has not come yet.", in the time picker and at Save. It is
   checked only when the date or the time changed.
6. A wrong field shows its words under it, and Save does nothing. Save
   with no change writes nothing.
7. A save writes only what changed in the form. The asset, the currency,
   the reason and the lesson count each on its own, and so does the fee.
   **Side, quantity and price count as one**, and the date and the time
   as one: if one of them changed, Save writes them all, as the form
   shows them. So Save never brings back a value that sync changed
   meanwhile. It never joins a quantity to a price that the form did not
   show with it.
8. **Cancel** writes nothing. Back, a swipe down or a tap outside does
   the same when nothing changed. With a change they ask "Discard your
   changes?", with **Discard** and **Keep editing**, as in
   [Meals](../meals/spec.md#the-meal-form).
9. If the trade, or the buy or sell, is deleted elsewhere while its form
   is open, as by a restore or sync, the form closes.
10. Every field asks the keyboard not to learn what is typed.

### The currency dialog

As [Budget's](../budget/spec.md#the-currency-dialog), with its search and
its two lists. **In use** holds the settings currency and each currency
of a shown trade. From [the trade form](#the-trade-form) both lists hold
only the currencies that the trade can take, and a line above them says
so: "Only currencies with 2 decimal places, as USD has, so that the fees
stay right." or "Only currencies with no decimal places, as JPY has, so
that the fees stay right."

### Results

1. The top bar's title is the shown year, "2026". Its actions are
   **Previous year** and **Next year**. Under it, while another year
   shows, a text button: **This year**. Trades starts on this year. The
   years run from 1970 to 2100, and at either end its button is off.
2. A card for each currency that a closed trade of the shown year has.
   The settings currency comes first, then the others by code. The card
   says:
   - "Result +1,240.50 USD";
   - "12 closed trades: 7 won, 4 lost, 1 even";
   - "Fees 35.00 USD", or "No fees". They are in the result already.
3. The heading **Months**, and a row for each month of the shown year
   with a closed trade, the latest first: "December 2026", under it "5
   closed trades", and under that the result of each currency, in the
   order of the cards: "+320.00 USD · −12.00 EUR". A row opens nothing.
   [Trades](#trades) lists the closed trades under the same months.
4. With no closed trade in the shown year: "No closed trades in 2026."
5. At the end, while a trade is open: "2 open trades are not counted."
   This count is of every open trade, whatever year shows.
6. A closed trade counts as a whole in the year and the month of its
   last buy or sell, also its fees of earlier months. If a later buy or
   sell opens it again, it goes from Results until it is closed again,
   and then counts in the month it closed last.
7. One column at every width.

### Settings

Section **Money**, one row: **Currency**, "US dollar (USD)", and under it
"New trades start in this currency." A tap opens the currency dialog.
Choosing writes [the settings record](#table-settings). Choosing the
currency in use writes nothing. Then Backup, Sync, Security and About, as
in [Budget](../budget/spec.md#settings).

## Prices, quantities and money

### Prices and quantities

The rules of
[ADR 0052](../../adr/0052-prices-and-quantities-as-hundred-millionths.md):

1. **A price and a quantity are each a whole number of
   hundred-millionths**, stored as a 64-bit integer. 10 shares are
   1,000,000,000. A price of 1.08345 is 108,345,000. A quantity of
   0.00000001 BTC is 1.
2. So each has up to 8 decimal places, in every currency and for every
   asset. More cannot be typed.
3. A quantity is from 0.00000001 to 9,999,999,999.99999999. A price is
   from 0 to 9,999,999,999.99999999.
4. **Quantity times price is at most 999,999,999,999** whole units of
   the currency, before it is rounded. So a value always fits in a
   64-bit integer.
5. A quantity shows with no zeros at its end: "10", "0.25". A price
   shows with at least the currency's decimal places, and more only as
   needed: "100.00 USD", "1.08345 USD", "1,250 JPY". Both in the phone's
   number format, with grouping.
6. **Sums of quantities are exact at any size too**: "Holds 10", "Bought
   10", and whether a trade is closed. Ten of the largest quantities
   already pass 64 bits. So they are added up in code as a `BigInteger`,
   never with SQL's `SUM` and never in a 64-bit integer.

### Money

1. Fees, values, sums and results are amounts as in
   [Budget](../budget/spec.md#money), points 1 to 4 and 7 to 10: whole
   minor units, the fixed table of currencies, "1,240.50 USD", totals
   that are exact at any size.
2. The table is the same one in every app of the suite. A new code in it
   raises Trades' data version
   ([What syncs](#what-syncs), point 7).
3. A fee is 0 to 999,999,999,999 minor units, so at most
   9,999,999,999.99 USD.
4. **Nothing is converted.** Trades has no exchange rates and no price
   data. It has no network (hard rule 4).

### The result

1. **The value** of a buy or sell is its quantity times its price,
   worked out exactly and then rounded once to the currency's minor
   unit. A half goes up. 0.00012345 at 43,210.55 USD is 5.334…, so 5.33
   USD. 3 at 0.335 USD is 1.005, so 1.01 USD. A very small one can be
   0.00.
2. **The result** of a closed trade is the values of its sells, minus the
   values of its buys, minus all its fees. That is the same for a trade
   that began with a buy and for one that began with a sell. The buy of
   10 at 100.00 with a fee of 1.00, and the sell of 10 at 112.25 with a
   fee of 1.00, give 1,122.50 − 1,000.00 − 2.00 = +120.50 USD.
3. After the rounding of point 1 only whole numbers are added, so the
   rows of a trade always add up to its result.
4. A result shows its sign: "+120.50 USD", "−35.00 USD", "0.00 USD". A
   trade is **won** above zero, **lost** below it, and **even** at zero.
5. Nothing that is worked out is stored: not the value, the result, nor
   whether a trade is closed. Each comes from the buys and sells, every
   time they show.
6. **The order of a trade** is by day, then time, then `createdAt`, then
   `id`. It gives the first and the last buy or sell, so "since", the
   day a trade closed, and its month. It never changes a result.
7. No floating-point number holds a price, a quantity or an amount
   anywhere: in what was typed, a product, a sum, a comparison or what a
   screen shows.

### Typing a number

1. As [Budget reads an amount](../budget/spec.md#money), point 5: the
   digits 0 to 9 with at most one decimal mark, no grouping, no sign and
   no space.
2. A price and a quantity take up to 8 digits after the mark, and a fee
   as many as its currency has.
3. In the form of a new trade, a change of the currency can make a typed
   fee wrong: "1.25" is no fee in JPY. Save then says so.

### What to type for special cases

The user guide says this too.

| Case | What to type |
|---|---|
| A fee taken in the coin you bought | The quantity you received, and the fee's worth in the trade's currency |
| Shares or a coin that became worthless | A sell of all of them at price 0 |
| A small rest that cannot be sold | A sell of the rest at price 0 |
| A share split: 10 become 20 | A buy of 10 at price 0 |
| Shares merged: 10 become 1 | A sell of 9 at price 0 |
| Shares or coins you were given | A buy at price 0, or at their price that day |
| A currency pair, EUR/USD | The asset "EUR/USD", the quantity in euros, the price in USD |
| Your broker's amount differs by a cent | The fee, one cent higher or lower. It cannot go below 0. |
| A price with more than 8 decimal places, as of a very cheap coin | For a buy the price rounded down, for a sell the price rounded up, and the difference added to the fee |

An example of the last row: 100,000,000 coins at 0.000008123 USD are
812.30 USD. A buy at 0.00000812 with a fee of 0.30 counts as 812.00 +
0.30, and a sell at 0.00000813 with a fee of 0.70 as 813.00 − 0.70. Both
are 812.30.

In a short trade the zero-price rows are the other way round: a split is
a sell at price 0, and worthless shares are a buy at price 0.

## Data

### Table `trade`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `asset` | `TEXT NOT NULL` | The asset's name | 1 to 40 characters, one line, no space at either end, no control character |
| `currency` | `TEXT NOT NULL` | The ISO 4217 code of the currency of its prices and fees | A code of [the table](#money): three letters A to Z |
| `reason` | `TEXT NOT NULL` | Why you opened it | 0 to 2,000 characters. No control character but `\n`. No space or line break at either end. |
| `lesson` | `TEXT NOT NULL` | What you learned | As `reason` |
| `fillChanges` | `INTEGER NOT NULL` | How many times a buy or sell of the trade was added, changed, deleted or brought back | 0 to 2,147,483,647 |

`fillChanges` works as Meals' [`photoChanges`](../meals/spec.md#table-meal).
Each write of a buy or sell raises it by one in the same transaction, so
the trade's `updatedAt` moves with its buys and sells
([Writing a buy or sell](#writing-a-buy-or-sell)). When **Undo** brings
back a deleted trade, the trade's own restore is that write. After
2,147,483,647 it goes back to 0.

### Table `fill`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `tradeId` | `TEXT NOT NULL` | The `id` of its trade | 36 characters, lower case, a version 4 UUID |
| `side` | `INTEGER NOT NULL` | 0 buy, 1 sell | 0 or 1 |
| `day` | `INTEGER NOT NULL` | The day, in days since 1970-01-01 | 0 to 47,846: 1 January 1970 to 31 December 2100 |
| `minuteOfDay` | `INTEGER NOT NULL` | The time, in minutes after midnight | 0 to 1439 |
| `quantity` | `INTEGER NOT NULL` | The quantity, in hundred-millionths | 1 to 999,999,999,999,999,999 |
| `price` | `INTEGER NOT NULL` | The price of one, in hundred-millionths of the trade's currency | 0 to 999,999,999,999,999,999 |
| `feeMinor` | `INTEGER NOT NULL` | The fee, in minor units of the trade's currency | 0 to 999,999,999,999 |

1. **The rule that joins two values**: `quantity` times `price` is at
   most 999,999,999,999 × 10^16. The product can pass 64 bits, so it is
   worked out as a `BigInteger`.
2. Index on `tradeId`.
3. The currency is in the trade only. No rule of this table needs it, so
   a buy or sell can be checked before its trade has come through sync.
   Trades never gives a trade a currency with other decimal places
   ([The trade form](#the-trade-form)), so a stored fee keeps its
   meaning.
4. Its trade never changes. A buy or sell cannot move to another trade.
5. Day and time are the clock as it showed them, or as you set them, not
   a moment in UTC, as for Water's drinks.
6. A buy or sell whose trade is deleted or not stored shows nowhere and
   counts nowhere. Only [sync](#what-syncs), or a backup made outside
   Trades, can make one.

### Table `settings`

As [Budget's](../budget/spec.md#table-settings), with one column,
`currency`, "the currency that new trades start in". The settings in use,
the default (the currency of the phone's region if the table has it, else
USD) and the first change that creates the record are the same. Trades
never deletes a settings record: its `deletedAt` is always null. A
restore refuses a deleted one, and sync skips it as "not valid".

### Writing a buy or sell

A buy or sell belongs to its trade as a photo to its meal
([ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
Every write of one is one transaction, in this order:

1. The trade: `fillChanges` goes up by one. Its new `updatedAt` is later
   than the last time of the buy or sell. A new trade is created with
   `fillChanges` 1.
2. The buy or sell: added, changed, deleted or brought back, with the
   very `updatedAt` that the trade got.

So a trade is never older than one of its buys and sells, and it goes to
other phones before them.

Trades looks at both stored records before the first write. It writes
nothing, not to the trade either, if in that moment:

- the trade is deleted or gone;
- the buy or sell to change or delete is deleted or gone, or the one to
  bring back is no longer as its delete left it;
- the save would change nothing in the buy or sell.

Else a trade could move forward with no change of its own, and win over a
text edit from another phone.

### Counts

At most 10,000 shown trades and 50,000 shown buys and sells, made in
Trades. The two snackbars: "Trades keeps 10,000 trades. Delete some to
add more." and "Trades keeps 50,000 buys and sells. Delete some to add
more." The count is checked when a form opens. A count is not a limit of
a value: a restore or sync can bring more. **Undo** always brings back
what its action deleted.

### The wiped form

A deleted record keeps its content only until it is
[wiped](#deleting-and-the-wipe). Then its content is:

| Table | Wiped content |
|---|---|
| `trade` | `asset` `""`, `currency` `""`, `reason` `""`, `lesson` `""`, `fillChanges` 0 |
| `fill` | `tradeId` kept, `side` 0, `day` 0, `minuteOfDay` 0, `quantity` 0, `price` 0, `feeMinor` 0 |

1. Each wiped form is outside its table's limits: an empty asset, a
   quantity of 0. So a record that is not deleted is never in it.
2. A deleted record holds content within the limits above, or exactly
   the wiped form. One that is partly wiped is refused.
3. The wipe keeps the four record fields, `updatedAt` too, and gives a
   new change number.
4. A settings record is never deleted, so it has no wiped form.

### On this phone only

Trades has no preferences file of its own. The files of `core/security`
and `core/crypto` are as in Water. The state of sync on this phone is in
the seven `sync_` tables in `trades.db`.

While a form is open and Trades waits in the background, Android keeps
what the form holds, so that Trades can open it again as it was, as in
[Meals](../meals/spec.md#stopped-between-two-writes). Of a typed text it
keeps at most the first 10,000 characters. A form that closes takes all
of it out.

## Defaults and units

| What | Default |
|---|---|
| The settings currency | The currency of the phone's region, else USD |
| A new trade | The settings currency, **Buy**, no fee, now |
| Another buy or sell | **Sell** if the trade holds some, else **Buy**; no fee; now |
| Results | This year |

Units: a quantity is in whole and parts of the asset, with no unit after
it. Prices and amounts carry the currency's ISO code. Dates and times
follow the phone's language and its 12- or 24-hour setting, through
Android's patterns, as in Budget. The dates on this page are examples in
UK English.

## Reminders

None. Trades uses no alarm and shows no notification.

## Deleting and the wipe

As in [Notes](../notes/spec.md#removing-a-file-and-the-wipe), without
files, with "trade" for "note" and "buy or sell" for "file":

1. **Delete** in the form marks one buy or sell deleted, as
   [Writing a buy or sell](#writing-a-buy-or-sell) says.
2. **Delete trade** marks the trade and its shown buys and sells deleted,
   in one transaction: the trade first, later than each one's last time,
   then the buys and sells with the trade's time.
3. **Undo** brings back the records of its action, in the same order: the
   trade first, then its buys and sells with the trade's time. If sync
   deleted the trade meanwhile, the **Undo** of one buy or sell brings
   nothing back.
4. The **Undo** ends when its snackbar goes: its time runs out, another
   snackbar takes its place, Trades leaves the screen, the destination
   changes, or Trades stops. Then Trades wipes, in one transaction, the
   records of that action that are still deleted. The snackbar that says
   a pressed **Undo** could not be written carries the same **Undo**.
5. At every start, before a backup lists its records, and after a
   restore, Trades sweeps. It wipes every deleted record that is not
   wiped yet, but those of an open **Undo**. Then it deletes and wipes,
   with the trade's time, each buy or sell of a deleted and wiped trade
   that is older than the trade ([What syncs](#what-syncs), point 5). So
   a stop before a wipe is mended at the next start.
6. Trades opens `trades.db` with SQLite's `secure_delete` on. After a
   wipe, and at every start, it checkpoints the write-ahead file and
   cuts it to zero.
7. What a wipe cannot reach is as in Notes: a backup made before it, and
   old blocks that the flash storage may keep, under Android's file-based
   encryption.

## When things go wrong

### Every stored value has limits

Every column above has its limits in its table, also the rule that joins
a quantity and a price. A deleted record holds its content or exactly its
[wiped form](#the-wiped-form). The forms never write a value outside
them. A restore refuses a record with any value outside them, and rolls
back ([Backup contents](#backup-contents)). Sync skips one as "not
valid".

### Stopped between two writes

Trades writes only to its database, one transaction for each action. It
has no alarms, no files and no phone-only file, so nothing has to follow
the database.

| Action | Writes, in order | If Trades stops |
|---|---|---|
| Fill in a form | Nothing until Save | Nothing is saved. A form that Android brings back has its fields ([On this phone only](#on-this-phone-only)). |
| Save a new trade | One transaction: the trade, then its buy or sell | Both are saved, or neither. |
| Save, change or delete a buy or sell | One transaction: the trade, then the buy or sell | Both writes are there, or neither. |
| Save a trade's texts, or the currency in Settings | One transaction | It is saved, or not. |
| **Delete trade** | One transaction marks the trade and its buys and sells | They are deleted. **Undo** is gone, and the next start wipes them. |
| **Undo** | One transaction | They are back. |
| The wipe when **Undo** ends | One transaction; then the checkpoint | Before the end of the transaction, the next start wipes. Before the checkpoint, the next start checkpoints. |
| A restore | One transaction; then the sweep and the checkpoint | The next start sweeps and checkpoints. |

### A write fails

| What fails | What follows |
|---|---|
| Saving a form | Nothing changes. The form stays open with what was typed, and says above its buttons: "Could not save the trade. Try again.", "Could not save the buy. Try again." or "Could not save the sell. Try again." The words stay until the next Save. |
| Choosing the currency in Settings | Nothing changes. A snackbar: "Could not save the currency. Try again." |
| A delete or an **Undo** | Nothing changes. A snackbar: "Could not change your trades. Try again." After a failed **Undo** it carries the **Undo**. |
| The wipe | The records stay deleted and not wiped. The next end of an **Undo** or the next start tries again. A wipe that fails before a backup stops the backup. Sync holds the records back until then. |
| Reading the database for a screen | `ShkErrorState`: "Could not open your trades." |
| A restore | It rolls back, as in [Water](../water/spec.md#reading-data-version-1). |

### A press twice or late

| Press | What follows |
|---|---|
| **New trade** or **Add a buy or sell** twice | One form opens. |
| **Save** or **Delete** twice in a form | Each takes one press at a time, and the form closes after it: one trade, one buy or sell, one delete. |
| The dialog's **Delete** twice | One delete. The dialog closes at the first. |
| **Undo** twice | Once. The snackbar goes at the first. |
| **Undo** after the records changed again | As in [Tasks](../tasks/spec.md#a-press-twice-or-late): only on the records of its own snackbar whose change number is still the one the delete gave them. Each record counts on its own, as in Meals: if sync brought the trade back meanwhile, **Undo** still brings back its buys and sells. If the trade stays deleted, they stay deleted too. |
| **Previous year** or **Next year** pressed fast | Each press moves one year. At either end the button is off. |
| **Save** when the trade was deleted in that moment, in its own form or in the form for a buy or sell | Nothing is written. The form closes, with the snackbar "The trade was deleted. Nothing was saved." |
| **Save** of a buy or sell that was itself deleted in that moment | Nothing is written, not to the trade either. The form closes, with the snackbar "The buy was deleted. Nothing was saved." or "The sell was deleted. Nothing was saved." |
| **Delete** or **Delete trade** on what was deleted in that moment | Nothing is written. The form or the dialog closes, with no snackbar and no **Undo**. |
| A tap on a trade, or a buy or sell, deleted in that moment | Nothing opens. The row goes. |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| Another time zone | Buys and sells keep their day and time, so no order and no month changes. Today is the date in the new zone. |
| Midnight, or a change of time, date or zone, while a screen is open | A shown year that was this year follows: on 1 January Results shows the new year. A year that was chosen stays. |
| The clock is set back | A buy or sell saved before can be later than now. It keeps its time. `updatedAt` still moves forward. |
| The clock is set forward | A buy or sell can get a time that has not come by the right clock. Changing its time puts it right. |
| A form open across a change | Rule 5 of [the forms](#rules-of-the-three-forms) uses the clock at Save. The date picker ends at today when it opens. |
| A day when the clock jumps | Day and time are kept as typed, also a time that does not exist or happens twice. |
| The clock is before 1970 or after 2100 | Today is held to the days Trades keeps, 1 January 1970 to 31 December 2100. A new buy or sell starts on that day, the date picker ends at it, and Results starts on its year. |

## The recovery key

As in [Tasks](../tasks/spec.md#the-recovery-key): only a backup, a
restore, the app lock or turning on sync needs it.

## Backup contents

Trades follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version)
and for a new currency ([Money](#money), point 2). There are three types,
named after their tables. The record fields travel in the container.
Deleted records are in the backup only in their wiped form. Numbers are
big-endian. A currency's code is three bytes of ASCII.

`trade`, 13 + n + m + k bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 3 | `currency`, or three zero bytes when wiped |
| 3 | 4 | `fillChanges`, int32 |
| 7 | 2 | n, the asset's length in bytes, unsigned, 1 to 160, or 0 when wiped |
| 9 | n | The asset, in UTF-8 |
| 9 + n | 2 | m, the reason's length in bytes, unsigned, 0 to 8,000 |
| 11 + n | m | The reason, in UTF-8 |
| 11 + n + m | 2 | k, the lesson's length in bytes, unsigned, 0 to 8,000 |
| 13 + n + m | k | The lesson, in UTF-8 |

`fill`, 47 bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `tradeId`, as the [container writes an ID](../../architecture/backup-format.md#record) |
| 16 | 1 | `side`, `00` buy or `01` sell |
| 17 | 4 | `day`, int32 |
| 21 | 2 | `minuteOfDay`, unsigned |
| 23 | 8 | `quantity`, int64 |
| 31 | 8 | `price`, int64 |
| 39 | 8 | `feeMinor`, int64 |

`settings`, 3 bytes: `currency`.

Here is the trade "AAPL" in USD, with the ID
`3e8b1f5c-7a2d-4c61-9b0e-5d4f6a7c8b92`, the reason "Strong quarter" and
no lesson. Then its buy of 10 at 100.00 on 2026-11-12 at 14:05, its sell
of 10 at 112.25 on 2026-12-16 at 10:30, each with a fee of 1.00, and the
settings with USD:

```text
555344 00000002 0004 4141504c 000e 5374726f6e672071756172746572 0000
3e8b1f5c7a2d4c619b0e5d4f6a7c8b92 00 00005121 034d 000000003b9aca00 00000002540be400 0000000000000064
3e8b1f5c7a2d4c619b0e5d4f6a7c8b92 01 00005143 0276 000000003b9aca00 000000029d0fe840 0000000000000064
555344
```

Wiped, the trade is 13 zero bytes, and a buy or sell is its `tradeId` and
31 zero bytes.

1. Writing is as in [Water](../water/spec.md#writing): every record once,
   after the [sweep](#deleting-and-the-wipe), no files. If the sweep
   fails, there is no backup: "Trades could not finish deleting some
   trades first. Try again."
2. The restore takes the records in one transaction, through
   `RecordWriter.takeFromBackup`. It rolls back at any of these:
   - another type name, or a length other than its fields give;
   - an asset, a reason or a lesson that is not UTF-8;
   - any value outside the limits of [the tables](#data), a text too,
     and a quantity and a price whose product is too large, except in a
     deleted record that is exactly in its
     [wiped form](#the-wiped-form);
   - a record that is not deleted in the wiped form, a deleted one that
     is partly wiped, or a deleted settings record;
   - a record ID that is not a version 4 UUID, which `takeFromBackup`
     does not check;
   - a record time outside its limits
     ([data.md](../../architecture/data.md#records-from-a-backup)), or an
     ID that is there twice in one type;
   - a File entry.
3. A buy or sell whose trade is not in the backup is taken. Sync can
   bring one before its trade, and a backup made then holds it. It shows
   once its trade comes.
4. After a restore, Trades sweeps and checkpoints. The screens show the
   restored records at once: they read the database through flows. A form
   whose record the restore deleted closes.
5. A trade with an asset of 4 bytes and a reason of 100 takes 39 + 5 +
   117 = 161 bytes in the body, and a buy or sell 39 + 4 + 47 = 90.
   10,000 such trades with 50,000 buys and sells take about 6.1 MB.

## Sync

Trades syncs through the Sync app, as
[Water does](../water/spec.md#sync). Each part of Water's section holds
for Trades, with "Trades" for "Water", except what this section says.
Sync is off at first.

### What syncs

1. Every trade, every buy and sell, and every settings record. A deleted
   record goes only in its [wiped form](#the-wiped-form). It waits on
   this phone while its **Undo** is open, and goes once it is wiped
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 9; `SyncContent.wipes`).
2. A sealed record holds the record as a backup holds it, in data version
   1 ([Backup contents](#backup-contents)). A record that breaks a limit
   of a backup is skipped as "not valid". A trade's length gives away the
   length of its asset, reason and lesson together, in bytes. Every buy
   and sell has the same length, and 8 bytes more once it is deleted, so
   the server can tell that it was. Nothing pads a trade
   ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1). A trade at its limits takes about 16,200 bytes, far inside
   524,288.
3. Two versions of one record follow the protocol's
   [conflict rules](../../architecture/sync-protocol.md#conflict-rules):
   the later edit wins as a whole. Two buys typed on two phones are two
   records, so both stay. Of two settings records with the same
   `updatedAt`, the larger `id` counts (that page's point 13).
4. **A known limit, as in Notes and Meals.** Adding, changing or deleting
   a buy or sell also writes its trade
   ([Writing a buy or sell](#writing-a-buy-or-sell)). So if you change
   a text or the currency of a trade on one phone, and add a buy to it on
   another before the two sync, the later of the two writes wins. If that
   is the buy, the trade keeps the old text or currency. The buy stays in
   both cases.
5. **A buy or sell of a deleted trade.** Once a trade is deleted and
   wiped, each of its buys and sells that is not deleted, and whose
   `updatedAt` is before the trade's, is deleted and wiped in one write,
   with the trade's `updatedAt` (`RecordWriter.deleteAndWipeAt`), as a
   file [in Notes](../notes/spec.md#a-file-of-a-deleted-note). Trades
   does it in the sweep, when the **Undo** of a deleted trade ends, and
   in the transaction of each page of sync that takes the trade or the
   buy or sell. Never while an **Undo** may still bring the trade back.
   Notes' known limit on the order of arrival holds here too.
6. **A known limit: a change after the deletion.** If one phone deletes a
   trade, and another, which has not seen that, changes the trade later,
   the trade comes back on every phone, with its texts. The buys and
   sells that were deleted with it stay deleted, but for one that the
   other phone also changed later:
   - after a buy or sell is added or changed there, the trade comes back
     with only that one;
   - after a change of only a text, the asset or the currency, or the
     delete of a buy or sell, it comes back with none, and stands under
     Open with "No buys or sells yet".

   Every phone shows the same. The user keeps the trade or deletes it
   again. A restore of a backup that holds such a later change ends the
   same.
7. A new currency in the table raises Trades' data version, with what
   that costs in sync
   ([Budget](../budget/spec.md#what-syncs), point 5).
8. Records may arrive in any order. A buy or sell whose trade has not
   come shows nowhere, and shows once the trade comes. A trade whose buys
   and sells have not all come shows what is here, so for a moment a
   closed trade can show as open.
9. Trades stores no files. It holds a record back only while it is
   deleted and not wiped.
10. Sync can bring more than 10,000 trades or 50,000 buys and sells, as a
    restore can ([Counts](#counts)).
11. The list, an open trade and Results show what came at once. A form
    whose record came deleted closes. A save of a form that was open
    meanwhile writes only what changed in it
    ([Rules of the three forms](#rules-of-the-three-forms), rule 7).

### In Settings

Settings gets the section **Sync** of `core/sync-client`, between Backup
and Security, as in [Tasks](../tasks/spec.md#settings), with the app's
name in its words: "Install the Sync app to sync Trades."

### Pokes

As in [Water](../water/spec.md#pokes): while sync is on, Trades pokes the
Sync app after each write of its own. These are a save of a form,
**Delete**, **Delete trade**, **Undo**, the currency, a wipe, a sweep
that wrote and a restore. It also pokes when sync is turned on. What sync
writes is not poked.

### The courier provider

As [Water's](../water/spec.md#the-courier-provider), with the authority
`app.shkriuss.trades.courier`.

### If something goes wrong

As in [Water](../water/spec.md#if-something-goes-wrong), and:

1. **A wipe that has not run** keeps its deleted records on this phone,
   and the line says "Has changes to send." until the next end of an
   **Undo** or the next start.
2. **Trades stopped between a page and the checkpoint after it.** The
   deletions of [What syncs](#what-syncs), point 5, are in the page's
   transaction. The next start checkpoints.
3. **A restore while sync is on**: as in Water, and then the sweep.

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no notifications, no alarms, no network (hard
   rule 4), no storage, no camera.
2. The manifest rules of Water apply.
   `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` and the receiver of
   `androidx.profileinstaller` are removed. Android's own backup and
   device transfer are off.
3. Exported: `TradesActivity`, the handover screen and status provider of
   `core/security`, authority `app.shkriuss.trades.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)), and the
   courier provider of `core/sync-client`, authority
   `app.shkriuss.trades.courier`, which answers only the Sync app.
   `<queries>` names the Sync app's two courier authorities. One
   receiver: the screen-off receiver of the app lock, registered at
   runtime.
4. The app lock screen leaves out "Show the text in notifications", as in
   Notes.

## TalkBack

As in Water and Budget, and:

1. Amounts and prices are read with the currency's full name, from
   Android's plural currency format: "1,240.50 US dollars". When Android
   has no name, the code is read.
2. A result is read in words, never by its sign alone: "gain of 120.50 US
   dollars", "loss of 35.00 US dollars", "even, 0.00 US dollars".
3. A trade's row is one item: "AAPL, closed Wednesday, 16 December 2026,
   gain of 120.50 US dollars" or "AAPL, holds 10 since Thursday, 12
   November 2026". Its action is "Open".
4. A buy or sell is one item: "Bought 10 at 100.00 US dollars, Thursday,
   12 November 2026, 14:05, fee 1.00 US dollars, value 1,000.00 US
   dollars". Its action is "Edit".
5. The card of a trade is one item, and so is each card and each month of
   Results: "US dollar, gain of 1,240.50 US dollars, 12 closed trades, 7
   won, 4 lost, 1 even, fees 35.00 US dollars".
6. Open, Closed, each month's heading, Reason, Lesson, Buys and sells and
   Months are headings. The texts of Reason and Lesson have the action
   "Edit".
7. **Previous year**, **Next year** and **This year** have their names.
   After a move the new year is announced: the title is a polite live
   region (`ShkTopBar`'s `announceTitle`), as Budget's month.
8. The price and the fee fields read the currency's name after the text,
   not its code (`ShkTextField`'s `suffixDescription`). The line "Value"
   is read when it is reached. It is not announced at each digit.
9. Gain and loss are a sign and a word, never colour alone.
10. Errors under a field, the line of a failed save and the snackbars are
    announced, the snackbars with **Undo**.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/money`, a new module | Budget's table of currencies, the typing and showing of amounts, the names of currencies and the currency dialog move there from `feature/budget`, as [ADR 0048](../../adr/0048-money-as-whole-minor-units.md), Decision 7, says. Nothing that Budget stores, shows or refuses changes. The move is a pull request of its own, before the part that uses it. The first app after Budget that needs the module makes the move, and Trades only uses it if that was another app. The line in `android/settings.gradle.kts` needs the owner's sentence. |
| The currency dialog of `core/money` | An optional set of currencies that it may offer, and an optional line above its lists, for [the trade form](#the-trade-form). With neither, it stays as it is. |
| `core/data` | `RecordWriter.update` gets an optional `at`: the exact time to write, which is another record's, as `markDeleted` and `restore` have it. It must move `updatedAt` forward. With none, every update stays as it is. With tests, and [data.md](../../architecture/data.md#writing-records), point 8. |
| The APK rules check | Trades' allow list of the two permissions, with the owner's sentence, in the part that builds the app |

The rest exists already: the wipe and `deleteAndWipeAt` of `core/data`,
`SyncContent.wipes` of `core/sync-client`, `ShkTopBar`'s `announceTitle`,
and the app lock screen without the setting for notifications. The code
for prices, quantities and results lives in `feature/trades`.

## Out of scope for version 1

- A result while a trade is open, today's price, and prices from a
  network, which no data app can have.
- Futures and options with a contract size, and prices in USDT, BTC or
  another coin.
- Exchange rates, conversion, and a total in one currency.
- The average price, a result in per cent, and a result for each asset.
- A planned stop and target, strategies, tags, ratings and pictures.
- Dividends, interest, financing costs as entries of their own, and a fee
  below zero, such as a rebate.
- Brokers, accounts, cash balances, and one list of all you hold.
- Tax reports, and the rules that match sells to buys for them.
- Search, filters, charts, and a list of assets to choose from.
- CSV export or import, and import from a broker.
- Reminders, widgets, tiles, shortcuts, Wear OS, Georgian, and "restore
  as it was".

## Decided by the owner

The app's three rules: money as whole minor units, never floating point;
currencies; no network price data. Its aim: a journal of trades, with
prices typed by hand, fees, reasons and results. And five answers:

1. **A trade holds any number of buys and sells**, each with its day,
   time, quantity, price and fee. Its result shows once everything is
   closed. An open trade shows what is open, and no result
   ([The result](#the-result)).
2. **Shares, funds, crypto and forex**, under a name you type, priced in
   an ordinary currency. Prices and quantities have up to 8 decimal
   places, stored as whole numbers. No contract sizes, and no prices in
   coins.
3. **Nothing is converted.** Results and fees are added up for each
   currency on its own.
4. **Two free texts for each trade**: the reason and the lesson. No stop
   and target, no strategies, no pictures.
5. The owner accepted
   [ADR 0052](../../adr/0052-prices-and-quantities-as-hundred-millionths.md).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. A deleted trade, buy or sell is wiped when its **Undo** ends, as in
   Notes, Budget and Meals.
   [ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)
   leaves this to each app.
2. No reminders and no notifications.
3. Three destinations: Trades, which opens first, Results and Settings.
   Results shows a year with its months.
4. A closed trade counts as a whole in the month of its last buy or sell.
5. The value of each buy or sell is rounded on its own, a half up. So the
   rows add up, and a result can differ from a broker's by a cent or two,
   and by more with a rounded price ([Open](#open), point 7).
6. A price can be 0, for worthless shares, a split and a small rest. A
   quantity and a fee cannot be below 0.
7. Selling more than you hold is allowed, and makes the trade short.
8. A trade's currency can change only to one with as many decimal places.
9. A new trade is saved with its first buy or sell. A trade can lose its
   last one, and stays.
10. Each buy or sell has a time, not only a day, and it cannot be in the
    future.
11. Limits: 10,000 trades, 50,000 buys and sells, 40 characters for an
    asset, 2,000 for a reason and for a lesson, a fee of at most
    999,999,999,999 minor units, and quantity times price of at most
    999,999,999,999.
12. The settings currency, with its default, as in Budget.
13. A changed form asks before Back or a tap outside discards it, and
    comes back after Android stopped Trades, as in Meals.
14. A buy or sell without its trade stays in a backup, and a restore
    takes it.
15. The words of every screen and dialog. A fixed binary content, with
    the table names as type names.

## Open

1. **One ID in two record types**, as Tasks' open item 6
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
2. **A changed text or currency lost** when the same trade changes on two
   phones before they sync ([What syncs](#what-syncs), point 4). Notes
   and Meals have the same limit.
3. **A deleted trade that comes back without its buys and sells**, when
   another phone changed it before it saw the deletion
   ([What syncs](#what-syncs), point 6).
4. **Backups made before a wipe** still hold the deleted trades. The user
   guide says so, as Notes' does.
5. **Names of currencies**, as Budget's open item 2: Android may have no
   name, or no plural, for some codes.
6. **Speed at the limits.** The list and Results work out every trade
   from its buys and sells. 50,000 of them are not measured.
7. **More than 8 decimal places.** Some coins have up to 18. A smaller
   part of one cannot be typed, and neither can a price such as
   0.000008123 USD. A value from a rounded price is off by up to 0.01 USD
   for each million coins, unless the fee takes the difference
   ([What to type for special cases](#what-to-type-for-special-cases)).
