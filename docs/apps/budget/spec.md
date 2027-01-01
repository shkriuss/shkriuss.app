# Budget: specification

What Budget does, screen by screen, what it stores, how it keeps money
exact, what happens when something goes wrong, and what goes into its
backup. Where Water, Tasks or Notes already decided a part, this page
links to [Water's specification](../water/spec.md),
[Tasks' specification](../tasks/spec.md) or
[Notes' specification](../notes/spec.md) and says only what differs. If
this page is wrong, or silent on something that is not small, the fix is
a change to this page first, agreed with the owner.

- Package `app.shkriuss.budget`. App name in keys and backups: `budget`.
  Modules `android/feature/budget` and `android/app/budget`.
- One decision record comes from this page:
  [0048](../../adr/0048-money-as-whole-minor-units.md), money as whole
  minor units, for Budget and later for Trades.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Budget is for

Budget keeps what you spend and what you receive, each in a category
and in its own currency, and shows each month against the limits you
plan. It keeps everything on your phone, with no account and no
network, and never converts one currency into another.

## At a glance

| Part | Choice |
|---|---|
| Screens | Month with one category open, Entries, Settings, and the entry form |
| Stored | Categories, entries, monthly limits and the settings, in four tables: `category`, `entry`, `month_limit`, `settings`. The first change of the currency makes a settings record. A restore or sync can bring another, and the newest counts ([Table `settings`](#table-settings)). |
| No category | A fixed group for entries in no category. Not a record. |
| Money | Whole minor units in 64-bit integers, never floating point ([Money](#money)) |
| Currencies | Each entry has its own. Totals and limits are per currency. Nothing is converted. |
| Limits | Optional: one per spending category for each month, counted from the month it is set |
| Repeats | None. An entry's form has **Add again**. |
| Reminders | None. Budget shows no notifications. |
| Deleting | With **Undo**. Then the content is wiped, as in Notes. A limit that another phone set goes with its category if it is older than the deletion ([A limit of a deleted category](#a-limit-of-a-deleted-category)). |
| Backup | Data version 1. Four record types. No files. |
| Sync | Off at first. Every record, through the Sync app. A deleted record goes only once wiped ([Sync](#sync)). |
| Permissions | The two of `core/security`. No notifications, no network, no storage. |

## As in Water, Tasks and Notes

| Part | What differs in Budget |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `BudgetActivity`. The destinations are **Month** (the start), **Entries** and **Settings**. Back from an open category goes to Month. |
| [Settings screen](../water/spec.md#settings-screen) | The section **Money** with [Currency](#settings), then Backup, Sync, Security and About, as in Tasks. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Budget", "drinks" becomes "entries": "It holds 420 entries." The file: `budget-2026-12-16.shkbackup`. |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Budget keeps its own list and texts, as Tasks does. |
| [The database](../water/spec.md#the-database) | `budget.db`, version 1, the tables [`category`](#table-category), [`entry`](#table-entry), [`month_limit`](#table-month_limit), [`settings`](#table-settings), `change_counter` and the seven `sync_` tables of `core/sync-client` from the start ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)). |
| [A damaged file](../water/spec.md#a-damaged-file) | The same, for `budget.db`. "Water" becomes "Budget", "drinks" becomes "budget", with no words about reminders. "Start empty?" says "Budget starts with no categories and no entries". |
| [Files](../water/spec.md#files) | Nothing: no files. The pending file key move is finished at once, with the same warning. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Budget shows no notifications. |
| [Permissions](../water/spec.md#permissions) | See [Permissions](#permissions). |

## Words used on this page

- **Entry.** One amount you spent or received, with its day, currency,
  category and note. Its **kind** is spending or income.
- **Category.** A name you make for spending or for income. **No
  category** holds the entries that name no category, or a category
  that is deleted or not stored. It is not a record.
- **Limit.** The most you plan to spend in one spending category in one
  month, in one currency.
- **Month.** A calendar month of the phone's clock, from midnight on the
  1st. **The shown month** is the one that Month and Entries show.
  **This month** is the phone's month now.
- **Minor unit.** The smallest unit of a currency: a tetri is a
  hundredth of a lari. **Decimal places** of a currency: 2 for GEL, 0
  for JPY, 3 for KWD.
- **Wipe.** Clearing the content of a deleted record, as in
  [Notes](../notes/spec.md#words-used-on-this-page)
  ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
- **Characters** are Unicode code points.

## Screens

### The month bar

Month and Entries show the same month. A move on one moves the other.
Budget starts on this month.

1. The top bar's title is the shown month with its year: "December
   2026". Its actions are **Previous month** and **Next month**.
2. Under the top bar, while another month shows, a text button: **This
   month**.
3. The months run from January 1970 to December 2100. At either end its
   button is off.

### Month

1. The month bar. The top bar's menu has **New category**.
2. A card for each currency that an entry of the shown month has. The
   card says "Spent 1,240.50 GEL" and "Income 3,000.00 GEL", or
   "Nothing spent" and "Nothing received". The settings currency comes
   first, then the others by code.
3. Section **Spending**: each spending category, by name in the phone's
   language order. Ties: `createdAt`, then `id`. Then **No category**,
   if it has spending in the shown month. A row has the category's
   name, and under it:
   - with a limit in the shown month, its spending in the limit's
     currency against the limit, "320.50 of 500.00 GEL · 179.50 left",
     or "540.50 of 500.00 GEL · 40.50 over", and a progress bar, full
     when over;
   - without one, what it spent in each currency, "85.00 GEL · 12.00
     USD", or "Nothing spent";
   - spending in a currency other than the limit's after it: "· Also
     40.00 USD".
4. Section **Income**: each income category in the same order, then
   **No category** if it has income. Under the name: what it received
   in each currency, "3,000.00 GEL", or "Nothing received". A section
   with no row is left out, heading and all
   ([Decided by the owner](#decided-by-the-owner), point 7).
5. With no category and no entry in the shown month: "Nothing in
   December 2026. Tap Add an entry to start."
6. A floating button, **Add an entry**: [the form](#the-entry-form), as
   spending, in No category. Its date is today in this month, or the
   1st of the shown month in any other. A tap before the month is read,
   as right after a start, opens the form once it is. While the month
   cannot be read, a tap opens nothing.
7. A tap on a row opens [the category](#a-category). Under 840dp it
   opens in place, with Back. From 840dp, `ShkListDetailScaffold`: Month
   360dp wide, and the open category beside it, or "Choose a category."

### A category

1. Top bar: the category's name, or "No category". The menu has
   **Rename** and **Delete category**, except on No category.
2. The same line and bar as its row on Month.
3. For a spending category, the row **Limit**: "500.00 GEL a month",
   and under it "From December 2026", or "No limit". In this month or a
   later one, a tap opens [the limit dialog](#the-limit-dialog). In an
   earlier month the row opens nothing and says, under its value:
   "Past months keep their limit."
4. Its entries of the shown month, the latest day first. A row has the
   date, "Wed 16 Dec", with the note under it and the amount at the
   end, as on [Entries](#entries).
5. With none: "No entries in December 2026."
6. A floating button, **Add an entry**: the form, of the category's
   kind, in the category, dated as on Month.
7. **Delete category** asks "Delete the category Food?", with "Its 23
   entries stay, under No category." or "It has no entries.", and
   **Delete** and **Cancel**. The count is of the entries that are not
   deleted and name the category, in every month. It deletes the
   category and all its limits, of every month. Its entries are not
   changed. The category closes, with the snackbar "Category deleted"
   and **Undo**.
8. **Rename** opens [the category dialog](#the-category-dialog) with
   the name.

### Entries

1. The month bar.
2. The entries of the shown month, the latest day first. Each day has a
   heading: "Wednesday 16 December", with the year when it is not this
   year. Within a day: the latest `createdAt` first, then `id`.
3. A row: the category's name or "No category", with the note under it,
   and the amount at the end. Spending shows as "12.50 GEL". Income
   shows with a plus: "+3,000.00 GEL". A tap opens the form.
4. With none: "No entries in December 2026."
5. A floating button, **Add an entry**, as on Month.
6. One list at every width. The form opens over it.

### The entry form

A bottom sheet at every width. "New entry" or "Edit entry":

1. **Spending** and **Income**, two `ShkFilterChip`s, one of them
   chosen. Choosing the other kind sets the category to No category if
   the category is of the old kind.
2. **Amount**: one line, with the decimal keyboard, and the currency's
   code after the text (`ShkTextField`'s `suffix`). Empty for a new
   entry. When editing, it holds the amount as it is typed: the digits
   0 to 9, the phone's decimal mark and exactly the currency's decimal
   places, with no grouping, "1240.50". So an amount that is not
   touched always passes [Money](#money), point 5. The keyboard opens
   for a new entry only. The field asks the keyboard not to learn what
   is typed.
3. **Currency**: "Georgian lari (GEL)". A tap opens
   [the currency dialog](#the-currency-dialog). A new entry starts in
   the [settings](#settings) currency.
4. **Category**: the name, or "No category". A tap opens a dialog,
   "Category", with No category and each category of the entry's kind,
   as a `ShkRadioGroup`. A tap on one chooses it and closes the dialog.
   Its buttons are **New category**, which opens the category dialog
   for that kind and chooses the new category once it is saved, and
   **Cancel**.
5. **Date**: "Wed 16 Dec 2026". A tap opens `ShkDatePicker`, from 1 Jan
   1970 to 31 Dec 2100.
6. **Note**: one line, empty at first. It asks the keyboard not to
   learn what is typed.
7. **Save** and **Cancel**. When editing, also **Delete** and **Add
   again**.

Rules:

1. The amount is read as [Money](#money) says. Its words: "Enter an
   amount.", "Enter the amount in digits, such as 12.50." (in the
   currency's decimal places and the phone's decimal mark), "Enter an
   amount above zero.", "GEL has 2 decimal places.", "JPY has no decimal
   places.", or "An amount is at most 9,999,999,999.99 GEL."
2. A note has 0 to 100 characters, without spaces at either end, as
   [Reminders' title](../reminders/spec.md#the-reminder-form): "A note
   has at most 100 characters."
3. At most 100,000 entries that are not deleted: "Budget keeps 100,000
   entries. Delete some to add more." The form checks the count when it
   adds. A restore or sync can bring more.
4. A wrong field shows its words under it, and Save does nothing. Save
   with no change writes nothing. A new entry: the snackbar "Entry
   added".
5. A save writes only what changed in the form. Amount and Currency
   count as one field: if the currency, or the amount in minor units,
   differs from what the form opened with, Save writes both, as the form
   shows them. Kind and Category count as one field in the same way.
   The date and the note each count on their own. So Save never brings
   back a value that sync changed while the form was open, and never
   joins an amount to a currency, or a category to a kind, that the
   form did not show together. If the chosen category is deleted
   elsewhere while the form is open, Save still names it, and the entry
   shows under No category.
6. **Delete** closes the form, with the snackbar "Entry deleted" and
   **Undo**. If a form opens while a snackbar shows, the snackbar moves
   into the sheet, under the buttons, and goes back to the screen with
   the sheet.
7. **Add again** shows only while the form has no change. It closes the
   form and opens a new one with the entry as it is stored: the same
   kind, amount, currency, category and note, and today's date. Nothing
   is written until its Save.
8. If the entry is deleted elsewhere while its form is open, the form
   closes.
9. **Cancel** writes nothing. Back, a swipe down or a tap outside does
   the same when nothing changed. With a change, or while the form says
   that its save was refused (rule 3 and [A write fails](#a-write-fails)),
   they ask "Discard your changes?", with **Discard** and **Keep
   editing**, as in [Meals](../meals/spec.md#the-meal-form). An amount
   typed in another way, as 12.5 for 12.50, is no change, as in Save.
   While Save writes, they close the form at once, and the save goes on.
   If it is refused, the form opens again with what was typed and shows
   why, unless another form opened meanwhile.

### The category dialog

"New category" or "Rename category":

1. **Name**: one line. It asks the keyboard not to learn what is typed.
2. For a new category from Month, **Spending** and **Income**, as in
   the form. Spending is chosen at first. From the form, the kind is the
   entry's, and the chips do not show. A category's kind never changes.
3. **Save** and **Cancel**.

A name has 1 to 40 characters, as a note: "Enter a name." or "A name
has at most 40 characters." At most 100 categories that are not
deleted: "Budget keeps 100 categories. Delete one to add another." Two
categories may have the same name. If the category is deleted
elsewhere while Rename is open, the dialog closes.

### The limit dialog

"Limit for Food":

1. **Amount**, as in the form, filled as the form fills it with the
   limit that counts in the shown month, or empty.
2. **Currency**: that limit's currency, or the settings currency. A tap
   opens the currency dialog.
3. A line: "The limit counts from December 2026. Earlier months keep
   theirs."
4. **Save** and **Cancel**, and **No limit** while a limit counts in the
   shown month.

Save checks the amount as the form does. It sets the limit as
[Limits](#limits) says. Save with the limit that already counts writes
nothing. If the dialog's month is before this month at Save, as after
midnight on the 1st, Save writes nothing, the dialog closes, and a
snackbar says "December 2026 has ended. Nothing was changed." **No
limit** does the same. If the category is deleted elsewhere while the
dialog is open, the dialog closes.

### The currency dialog

1. "Currency", with a field, **Search currencies**, which asks the
   keyboard not to learn what is typed.
2. Under the heading **In use**: the settings currency and each
   currency of an entry or a limit that is not deleted. Under **All
   currencies**: every currency of [Budget's table](#money). Each list
   is by name in the phone's language order. A row reads "Georgian lari
   (GEL)".
3. The search keeps the rows whose code or name holds what is typed,
   with case and accents ignored. With none: "No currency matches."
4. A tap on a row chooses it and closes the dialog. Its one button is
   **Cancel**.

### Settings

Section **Money**, one row: **Currency**, "Georgian lari (GEL)", and
under it "New entries and limits start in this currency." A tap opens
the currency dialog. Choosing writes [the settings record](#table-settings).
Choosing the currency in use writes nothing. Then Backup, Sync, Security
and About, as in [Tasks](../tasks/spec.md#settings).

## Money

The rules of [ADR 0048](../../adr/0048-money-as-whole-minor-units.md):

1. **An amount is a whole number of minor units**, stored as a 64-bit
   integer: 12.50 GEL is 1250, 1,250 JPY is 1250, 1.250 KWD is 1250.
   Nothing in Budget turns an amount into a floating-point number:
   reading what was typed, a sum, a comparison with a limit, and what a
   screen shows.
2. **Budget's table** holds each currency of ISO 4217's list of current
   currencies with its decimal places, as Budget ships it. It leaves
   out the funds codes, such as BOV and USN, the precious metals, the
   units of the bond markets, XDR, XSU, XUA, XAD, the test code XTS and
   "no currency", XXX. So every currency in it has 0, 2 or 3 decimal
   places.
3. The decimal places come from the table, never from Android. For some
   codes, such as IQD and RSD, Android's own data gives a number other
   than ISO 4217's.
4. A code is never taken out of the table, so an old entry stays
   readable after its currency is replaced. A code's decimal places
   never change once Budget ships it: if ISO 4217 changes them, the
   table keeps the old number, so a stored amount always means what it
   meant. Only a new code changes the table, and it raises Budget's
   data version
   ([The data version](../../architecture/backup-format.md#the-data-version)).
   [Sync](#what-syncs), point 5, says what that costs.
5. **Typing.** An amount is the digits 0 to 9 with at most one decimal
   mark. That mark is the phone's decimal separator. A full stop or a
   comma is also taken when the phone's format does not use it for
   grouping. No grouping, sign, space or other character. After the
   mark come at most as many digits as the currency has decimal places.
   The digits before the mark are whole units, and those after it are
   minor units, filled with zeros to the currency's decimal places. In
   GEL, "12.5" is 1250 and "12" is 1200. Only integer arithmetic does
   this.
6. **Limits of a value.** 1 to 999,999,999,999 minor units, so
   9,999,999,999.99 GEL, 999,999,999,999 JPY or 999,999,999.999 KWD.
7. **Showing.** In the phone's number format, with grouping and exactly
   the currency's decimal places, then a space and the code: "1,240.50
   GEL", "12,500 JPY". The number comes from the exact value
   (`BigDecimal`) through ICU's `NumberFormatter`.
8. **Names.** The currency's name comes from Android, in the phone's
   language: "Georgian lari". When Android has none, the code stands in
   its place.
9. **Totals** are sums of minor units for each currency. They are exact
   at any size: never floating point, and never cut at 64 bits.
10. **Nothing is converted.** Budget has no exchange rates and no price
    data. It has no network (hard rule 4).

## Data

### Table `category`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | The category's name | 1 to 40 code points, one line, no space at either end, as Reminders' title |
| `kind` | `INTEGER NOT NULL` | 0 spending, 1 income | 0 or 1 |

### Table `entry`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `kind` | `INTEGER NOT NULL` | 0 spending, 1 income | 0 or 1 |
| `amountMinor` | `INTEGER NOT NULL` | The amount, in minor units | 1 to 999,999,999,999 |
| `currency` | `TEXT NOT NULL` | The currency's ISO 4217 code | A code of Budget's table: three letters A to Z |
| `categoryId` | `TEXT NOT NULL` | The `id` of its category, or `""` for none | `""`, or 36 characters, lower case, a version 4 UUID |
| `day` | `INTEGER NOT NULL` | The day, in days since 1970-01-01 | 0 to 47,846: 1 January 1970 to 31 December 2100, the dates the form can choose |
| `note` | `TEXT NOT NULL` | The note | 0 to 100 code points, one line, no space at either end |

1. Indexes on `day`, for a month's entries, and on `categoryId`, for
   the count of **Delete category**.
2. An entry whose `categoryId` names a category that is deleted or not
   stored shows under No category, and its form shows No category. Its
   `categoryId` stays as it is, so the entry goes back if the category
   comes back. Only **Delete category**, a restore or
   [sync](#what-syncs) can make such an entry.
3. An entry counts in the section of its own kind. One that names a
   category of the other kind, which only a backup made outside Budget
   can bring, counts under No category.

### Table `month_limit`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `categoryId` | `TEXT NOT NULL` | The `id` of its category | 36 characters, lower case, a version 4 UUID |
| `fromMonth` | `INTEGER NOT NULL` | The first month it counts for, in months since January 1970 | 0 to 1,571: January 1970 to December 2100, the months the month bar shows |
| `amountMinor` | `INTEGER` | The limit, in minor units, or null for "no limit" | Null, or 1 to 999,999,999,999 |
| `currency` | `TEXT NOT NULL` | The limit's currency | A code of Budget's table when `amountMinor` is not null, else `""` |

Index on `categoryId`. December 2026 is month 683.

### Table `settings`

The settings that belong to your data, as in
[Water](../water/spec.md#table-settings)
([ADR 0036](../../adr/0036-app-settings-as-records.md)).

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `currency` | `TEXT NOT NULL` | The currency that new entries and limits start in | A code of Budget's table |

The settings in use are found as in
[Water](../water/spec.md#the-settings-in-use): the newest record, and of
two with the same `updatedAt`, the larger `id`. With none, the default
is the currency of the phone's region, if Budget's table has it, or
else USD. The first change creates the record. Budget never deletes a
settings record: its `deletedAt` is always null. A restore refuses a
deleted settings record, and sync skips one as "not valid". So no
deleted record waits for a wipe that cannot come.

### Counts

At most 100 categories and 100,000 entries that are not deleted, made
in Budget. A count is not a limit of a value: a restore or sync can
bring more. **Undo** always brings back what its action deleted, also
when a count then passes its limit.

### The wiped form

A deleted record keeps its content only until it is
[wiped](#deleting-and-the-wipe). Then its content is:

| Table | Wiped content |
|---|---|
| `category` | `name` `""`, `kind` 0 |
| `entry` | `kind` 0, `amountMinor` 0, `currency` `""`, `categoryId` `""`, `day` 0, `note` `""` |
| `month_limit` | `categoryId` `""`, `fromMonth` 0, `amountMinor` 0, `currency` `""` |

1. Each wiped form is outside its table's limits: an empty name, an
   amount of 0, a limit with no category. So a record that is not
   deleted is never in it.
2. A deleted record holds content within the limits above, or exactly
   the wiped form. A deleted record that is partly wiped is refused.
3. The wipe keeps the four record fields, `updatedAt` too, and gives a
   new change number.
4. A settings record is never deleted, so it has no wiped form.

### On this phone only

Budget has no preferences file of its own. The files of `core/security`
and `core/crypto` are as in Water. The state of sync on this phone is in
the seven `sync_` tables in `budget.db`.

## Limits

1. **The limit of a month**, for a spending category, is found as
   [Water's goal of a day](../water/spec.md#the-goal-of-a-day). Take
   the category's limits that are not deleted and whose `fromMonth` is
   that month or earlier. The latest `fromMonth` counts. Of two with the
   same `fromMonth`, the later `updatedAt` counts, then the larger `id`,
   on every device. With none, or when the one that counts has no
   amount, the category has no limit that month.
2. **Setting a limit** in the dialog counts from the shown month. If the
   limit that counts has that `fromMonth`, it is updated. Otherwise a
   new limit is created with that `fromMonth`. **No limit** does the
   same with no amount. A limit of a later month stays, so a change
   counts until that month.
3. A limit counts only for a spending category that is stored and not
   deleted. The limit of an income category, which only a backup made
   outside Budget can bring, is not shown.
4. "Left" is the limit minus the spending of the month in the limit's
   currency. "Over" is that spending minus the limit, when it is more.
   The bar is the spending divided by the limit, at most full. Each is
   worked out in minor units.

## Deleting and the wipe

As in [Notes](../notes/spec.md#removing-a-file-and-the-wipe), without
files:

1. **Delete** in the form marks the entry deleted. **Delete category**
   marks the category and all its limits deleted, in one transaction.
   Each shows its snackbar with **Undo**.
2. **Undo** brings back the records of its action, as in
   [Tasks](../tasks/spec.md#a-press-twice-or-late).
3. The **Undo** ends when its snackbar goes: its time runs out, another
   snackbar takes its place, Budget leaves the screen, the destination
   changes, or Budget stops. Then Budget wipes, in one transaction, the
   records of that action that are still deleted. The snackbar that
   says a pressed **Undo** could not be written carries the same
   **Undo**, as in Notes.
4. At every start, before a backup lists its records, and after a
   restore, Budget wipes every deleted record that is not wiped yet. So
   a stop before a wipe is mended at the next start.
5. Budget opens `budget.db` with SQLite's `secure_delete` on. After a
   wipe, and at every start, it checkpoints the write-ahead file and
   cuts it to zero, as Notes does.
6. What a wipe cannot reach is as in Notes: a backup made before it,
   and old blocks that the flash storage may keep, under Android's
   file-based encryption. The exception for an old copy in the database
   file is the same
   ([Notes](../notes/spec.md#removing-a-file-and-the-wipe), point 5).
7. **Delete category** does not delete or change its entries. Budget
   writes no record because another one is deleted or missing
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 10), with one exception: a limit whose category is deleted, as
   the next section says.

### A limit of a deleted category

The owner decided it ([Decided by the owner](#decided-by-the-owner),
point 9). Another phone can set or change a limit of a category that
this phone deletes before it sees that limit, and a restore can bring
such a limit from another phone's backup. No screen shows a limit whose
category is gone, so nobody could remove it.

1. Once a category is deleted and [wiped](#the-wiped-form), each of its
   limits that is not deleted, and whose `updatedAt` is before the
   category's, is deleted and wiped in one write. The write gives the
   limit the category's `updatedAt` as its `updatedAt` and its
   `deletedAt`, not the time of now (`RecordWriter.deleteAndWipeAt`,
   [ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
2. Every phone that has both records writes the very same record. So
   the write never wins over a change of the limit that was made after
   the deletion.
3. A limit whose `updatedAt` is the category's or later stays as it is,
   because a newer change always wins in sync. It shows nowhere until a
   later version of its category comes. Until then it stays stored,
   syncs, goes into backups, and its currency stays under **In use**
   ([The currency dialog](#the-currency-dialog)).
4. Budget does it in the sweep only: at every start, before a backup
   lists its records and after a restore (point 4 above). Not in the
   page of sync that brings the limit: a new name of the category, which
   brings the category back, can still come behind it. Never while an
   **Undo** may still bring the category back: such a category is not
   wiped yet. Then the write-ahead file is checkpointed, as after every
   wipe.
5. A limit whose category is not stored stays: the category can still
   come.
6. **A known limit**, kept by the owner: a sweep can come between a limit
   and the new name of its category. Phone A sets a limit, and phone B
   deletes the category before it sees that limit. Then the category is
   renamed on A, or on another phone, before that phone sees the
   deletion. So the category comes back everywhere, and the limit with
   it. But if any phone sweeps while it has the deletion and the limit,
   and not yet the new name, the limit goes on every phone, as the limits
   that B deleted with the category do.
   - Nobody has to open Budget for that. A run of sync starts Budget if
     it is not running
     ([What a data app answers](../../architecture/sync-protocol.md#what-a-data-app-answers),
     point 5), and a backup and a restore sweep too. So the limit can go
     whenever it and the new name come in two different runs of sync. If
     both come in one run, it stays.
   - All phones always end the same. A sync server that holds the new
     name back can use this when it happens, but cannot cause it, and it
     touches only such a limit.

## When things go wrong

### Every stored value has limits

Every column above has its limits in its table, also the rules that
join two columns. The form and the dialogs never write a value outside
them. A restore refuses a record with any value outside them, and rolls
back ([Backup contents](#backup-contents)). The one exception is a
deleted record in exactly its [wiped form](#the-wiped-form). A record
that is only partly wiped is refused. Only a name or a note that an
older version stored with a space at an end, or an empty name, is
cleaned instead ([Backup contents](#backup-contents), point 5).

### Stopped between two writes

Budget writes only to its database, one transaction per action. Budget
has no alarms and no phone-only file, so nothing has to follow the
database.

| Action | Writes, in order | If Budget stops after the database write |
|---|---|---|
| Save an entry, a name, a limit or the currency | One transaction | It is saved. Nothing is left to do. |
| A delete: an entry, or a category with its limits | One transaction marks them all deleted | They are deleted. **Undo** is gone with the snackbar, and the next start wipes them. |
| **Undo** | One transaction brings them back | They are back. |
| The wipe when **Undo** ends | One transaction; then the checkpoint | If it stops before the transaction ends, the next start wipes. If it stops before the checkpoint, the next start checkpoints. |
| A restore | One transaction; then the wipe and the checkpoint | The next start wipes and checkpoints. |

### A write fails

| What fails | What follows |
|---|---|
| Saving the form | Nothing changes. The form stays open with what was typed, and says above its buttons: "Could not save the entry. Try again." The form scrolls to the words, and they stay until the next Save. |
| Saving the category dialog or the limit dialog | Nothing changes. The dialog stays open, and says under the field: "Could not save the category. Try again." or "Could not save the limit. Try again." |
| Choosing the currency in Settings | Nothing changes. A snackbar: "Could not save the currency. Try again." |
| A delete or an **Undo** | Nothing changes. A snackbar: "Could not change your budget. Try again." |
| The wipe | The records stay deleted and not wiped. The next end of an **Undo** or the next start tries again. A wipe that fails before a backup stops the backup. Sync holds them back until then. |
| Reading the database for a screen | `ShkErrorState`: "Could not open your budget." |
| A restore | It rolls back, as in [Water](../water/spec.md#reading-data-version-1). |

### A press twice or late

| Press | What follows |
|---|---|
| **Save**, **Delete** or **Add again** twice in the form, or **Save** twice in a dialog | Each takes one press at a time and closes after it. One entry is saved or deleted, or one new form opens. |
| A dialog's **Delete** twice | One delete. The dialog closes at the first. |
| **Delete** in the form or in a dialog, and Budget's screen closes while the delete waits for another change that is being written | It is still written. Its **Undo** has ended, so it is wiped too. If Android ends Budget before that, nothing is deleted. |
| **Undo** twice | Once. The snackbar goes at the first. |
| **Undo** after the records changed again | As in [Tasks](../tasks/spec.md#a-press-twice-or-late): it acts only on the records of its own snackbar whose `changeNumber` is still the one the delete gave them. |
| **Previous month** or **Next month** pressed fast | Each press moves one month. At either end the button is off. |
| A tap on a category deleted in that moment | Nothing opens. The row goes. An open category closes. |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| The phone moves to another time zone | Entries keep their day. Today and this month are the date in the new zone. |
| Midnight, or a change of time, date or zone, while a screen is open | A shown month that was this month follows: on the 1st it shows the new month. A month that was chosen stays. **This month** shows or goes. |
| The clock is set back or forward | A new entry is dated by the phone's clock, and the date can be changed. `updatedAt` still moves forward. |
| The form or a dialog open across a change | The form keeps its date. The limit dialog keeps the month it names, and writes nothing once that month has ended ([The limit dialog](#the-limit-dialog)). |
| The clock is set before 1970 or after 2100 | Today is outside the dates Budget keeps. A new entry's date and the shown month start at the nearer end: 1 January 1970 or 31 December 2100. |

## The recovery key

As in [Tasks](../tasks/spec.md#the-recovery-key): only a backup, a
restore, the app lock or turning on sync needs it.

## Backup contents

Budget follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version)
and as [Money](#money), point 4, adds. There are four types, named after
their tables. The record fields travel in the container. Deleted
records are in the backup only in their wiped form. Numbers are
big-endian. A code is three bytes of ASCII.

`category`, 3 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `kind`, `00` or `01` |
| 1 | 2 | n, the name's length in bytes, unsigned, 1 to 160, or 0 when wiped |
| 3 | n | The name, in UTF-8 |

`entry`, 34 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `categoryId`: the 16 bytes of the category's ID, as the [container writes an ID](../../architecture/backup-format.md#record), or 16 zero bytes for none |
| 16 | 1 | `kind`, `00` or `01` |
| 17 | 8 | `amountMinor`, int64 |
| 25 | 3 | `currency`, or three zero bytes when wiped |
| 28 | 4 | `day`, int32 |
| 32 | 2 | n, the note's length in bytes, unsigned, 0 to 400 |
| 34 | n | The note, in UTF-8 |

`month_limit`, 31 bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `categoryId`, or 16 zero bytes when wiped |
| 16 | 4 | `fromMonth`, int32 |
| 20 | 8 | `amountMinor`, int64: -1 for no limit, 0 when wiped |
| 28 | 3 | `currency`, or three zero bytes for no limit and when wiped |

`settings`, 3 bytes: `currency`.

Here are the category "Food", spending, with the ID
`6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b`, and in it "Lunch", 12.50 GEL on
2026-12-16. Then the limit 500.00 GEL from December 2026, and the
settings with GEL:

```text
00 0004 466f6f64
6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 00 00000000000004e2 47454c 00005143 0005 4c756e6368
6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 000002ab 000000000000c350 47454c
47454c
```

1. Writing is as in [Water](../water/spec.md#writing): every record
   once, after the wipe, no files.
2. The restore takes the records in one transaction, through
   `RecordWriter.takeFromBackup`. It rolls back at any of these:
   - another type name, or a length other than its type's;
   - a name or a note that is not UTF-8;
   - any value outside the limits of [the tables](#data), a name and a
     note too, except in a deleted record that is exactly in its
     [wiped form](#the-wiped-form), and but for point 5. These include a code that is not in
     Budget's table, a day or a month after 2100, a limit with an amount
     and no currency or a currency and no amount, and a `categoryId`
     that is neither zero nor a version 4 UUID in an entry, or not a
     version 4 UUID in a limit;
   - an entry or a limit that is not deleted in the wiped form, a
     deleted record that is partly wiped, or a deleted settings record;
   - a record ID that is not a version 4 UUID, which `takeFromBackup`
     does not check;
   - a record time outside its limits
     ([data.md](../../architecture/data.md#records-from-a-backup)), or
     an ID that is there twice in one type;
   - a File entry.
3. After a restore, Budget wipes and checkpoints, as
   [Deleting and the wipe](#deleting-and-the-wipe), point 4, says. A
   restored limit that is older than the deletion of its category goes
   then ([A limit of a deleted category](#a-limit-of-a-deleted-category)).
   The screens show the restored records at once: they read the database
   through flows. A form or dialog whose record the restore deleted
   closes.
4. An entry with a 10-byte note takes 39 + 5 + 44 = 88 bytes in the
   body. 100,000 entries take about 8.8 MB.
5. Budget 1.1.2 and older could store a name or a note that starts with
   an invisible character in another form: with a space at its start, or
   empty. A backup that holds one failed its check, and other phones skip
   it in sync. So at every start, before a backup and after a restore,
   the sweep cleans such a text as a typed one, and a name that is left
   empty becomes "?". The record keeps its `updatedAt` and gets a new
   change number, so sync sends it. A record of the **Undo** that is open
   waits for the next sweep. A restore takes such a text from a backup,
   without the spaces at its ends, and an empty name of a category that
   is not deleted as "?"
   ([ADR 0061](../../adr/0061-texts-that-sqlite-stored-in-another-form.md)).

## Sync

Budget syncs through the Sync app, as
[Water does](../water/spec.md#sync). Each part of Water's section holds
for Budget, with "Budget" for "Water", except what this section says.
Sync is off at first.

### What syncs

1. Every category, entry and limit, and every settings record. A deleted
   record goes only in its [wiped form](#the-wiped-form). It waits on
   this phone while its **Undo** is open, and goes once it is wiped
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 9; `SyncContent.wipes`). So a deletion holds no amount, name or
   note.
2. A sealed record holds the record as a backup holds it, in data
   version 1 ([Backup contents](#backup-contents)). A record that breaks
   a limit of a backup is skipped as "not valid". Its length gives away
   the length of a name or a note in bytes. The rest is fixed, the
   amount too, and nothing pads it
   ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1).
3. Two versions of one record follow the protocol's
   [conflict rules](../../architecture/sync-protocol.md#conflict-rules):
   the later edit wins as a whole. Of two limits of one category with
   the same `fromMonth`, or two settings records, with the same
   `updatedAt`, the larger `id` counts (that page's point 13).
4. Records may arrive in any order. An entry whose category has not
   come yet, or is deleted, shows under No category
   ([Table `entry`](#table-entry), point 2), and goes back when the
   category comes. A limit whose category has not come shows nowhere.
   One whose category is deleted shows nowhere either, and goes at the
   next start if it is older than the deletion
   ([A limit of a deleted category](#a-limit-of-a-deleted-category)).
   So a category deleted on one phone while an entry is added to it on
   another leaves that entry under No category on every phone.
5. A new currency in Budget's table raises the data version
   ([Money](#money), point 4). Every record that the newer Budget seals
   carries that data version, not only the records in the new currency
   ([The sealed record](../../architecture/sync-protocol.md#the-sealed-record),
   byte 4). So an older Budget skips every record from that phone as
   "newer", and stops sending, until it is updated
   ([Records that are skipped](../../architecture/sync-protocol.md#records-that-are-skipped)).
   Sync between the two waits for that update. ISO 4217 has added about
   one code a year, such as VED, SLE, ZWG and XCG. The owner chose this
   over storing the decimal places in each record
   ([Decided by the owner](#decided-by-the-owner), point 5).
6. Budget stores no files. It holds a record back only while it is
   deleted and not wiped.
7. Sync can bring more than 100 categories or 100,000 entries, as a
   restore can ([Counts](#counts)).
8. Month, Entries and an open category show what came at once. A form
   or dialog whose record came deleted closes. A save of a form that was
   open while a new version came writes only what changed in the form
   ([The entry form](#the-entry-form), rule 5).

### In Settings

Settings gets the section **Sync** of `core/sync-client`, between Backup
and Security, as in [Tasks](../tasks/spec.md#settings), with the app's
name in its words: "Install the Sync app to sync Budget."

### Pokes

As in [Water](../water/spec.md#pokes): while sync is on, Budget pokes
the Sync app after each write of its own. These are a save of the form,
**Delete**, **Undo**, **New category**, **Rename**, **Delete category**,
a limit, the currency, a wipe and a restore. It also pokes when sync is
turned on. A wipe pokes because it lets a deleted record go.

### The courier provider

As [Water's](../water/spec.md#the-courier-provider), with the authority
`app.shkriuss.budget.courier`.

### If something goes wrong

As in [Water](../water/spec.md#if-something-goes-wrong), and:

1. **A wipe that has not run** keeps its deleted records on this phone,
   and the line says "Has changes to send." until the next end of an
   **Undo** or the next start.
2. **A restore while sync is on**: as in Water, and then the wipe.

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
3. Exported: `BudgetActivity`, and the handover screen and status
   provider of `core/security`, authority `app.shkriuss.budget.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)). Also the
   courier provider of `core/sync-client`, authority
   `app.shkriuss.budget.courier`, which answers only the Sync app.
   `<queries>` names the Sync app's two courier authorities. One
   receiver: the screen-off receiver of the app lock, registered at
   runtime.
4. The app lock screen leaves out "Show the text in notifications", as
   in Notes.

## TalkBack

As in Water and Tasks, and:

1. Amounts are read with the currency's full name, from Android's
   plural currency format: "1,240.50 Georgian laris". When Android has
   no name, the code is read.
2. A month's card is one item: "Georgian lari, spent 1,240.50 Georgian
   laris, received 3,000.00 Georgian laris".
3. A category row is one item: "Food, spent 320.50 of 500.00 Georgian
   laris, 179.50 left", or "…, 40.50 over the limit". The bar is not a
   second item.
4. An entry row is one item: "Food, Lunch, spent 12.50 Georgian laris".
   Income reads "received". Its action is "Edit".
5. Spending, Income, In use, All currencies and each day's heading are
   headings.
6. **Previous month**, **Next month** and **This month** have their
   names. After a move, the new month is announced: "January 2027". The
   top bar's title is a polite live region
   ([Decided by the owner](#decided-by-the-owner), point 6).
7. The amount field reads the currency's name after the text, not its
   code (`ShkTextField`'s `suffixDescription`).
8. "Over" is text, never colour alone. Income has a plus and the word
   "received".
9. Errors under a field, the line of a failed save and the snackbars
   are announced, the snackbars with **Undo**.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/design` | `ShkListItem` gets an optional `progress`, from 0 to 1, shown as a `ShkProgressBar` under its text. TalkBack still reads the row as one item, and the bar is not a second one. With none, every row stays as it is. A sample in Catalog, tests and screenshots. |
| `core/design` | `ShkTopBar` gets an optional `announceTitle`. With it, the title is a polite live region as well as a heading, so TalkBack announces a new title, such as the month after a move. Without it, every top bar stays as it is. A sample in Catalog and a test. |

The rest exists already: the wipe of `core/data`, `SyncContent.wipes`
of `core/sync-client`, and the app lock screen without the setting for
notifications in `core/security`.

## Out of scope for version 1

- Accounts, balances, transfers between accounts.
- Repeating entries and reminders.
- Exchange rates, conversion, and a total in one currency.
- A limit for all spending, a limit for income, unspent limits that
  carry over, and a month that starts on a day other than the 1st.
- Charts, trends, reports over more than one month, and search.
- An entry split over several categories, payees, tags, a time of day,
  receipts and photos.
- Currencies of your own, crypto-currencies, prices of assets (these
  are for Trades).
- Changing a category's kind, archived categories, an order by hand.
- CSV export or import, and import from a bank.
- Widgets, tiles, shortcuts, Wear OS, Georgian, and "restore as it
  was".

## Decided by the owner

The app's three rules: money as whole minor units, never floating
point; currencies; no network price data
([Money](#money)). And ten answers:

1. Budget keeps spending and income in categories, with an optional
   monthly limit for each spending category. No accounts, balances or
   transfers.
2. Each entry has its own currency. Totals and limits are per currency,
   and nothing is converted.
3. No repeating entries and no reminders. The form has **Add again**.
   So Budget shows no notifications, and has only the two permissions
   of `core/security`.
4. A deleted entry, category or limit is wiped when its **Undo** ends,
   as in Notes ([Deleting and the wipe](#deleting-and-the-wipe)).
5. Budget has its own fixed table of currencies, and a new currency
   raises the data version. A code's decimal places in the table never
   change once Budget ships it. Sync between phones on two versions of
   Budget waits until both are updated. Storing the decimal places in
   each record was the other way ([Money](#money), point 4;
   [What syncs](#what-syncs), point 5). The owner accepted
   [ADR 0048](../../adr/0048-money-as-whole-minor-units.md) as it
   stands.
6. The new month after a move is announced by the top bar itself: its
   title is a polite live region ([TalkBack](#talkback), point 6).
7. A section of Month with no row, such as Income before any income
   category or income, is left out, heading and all
   ([Month](#month), point 4).
8. Dates follow the phone's language through Android's patterns, as in
   the other apps. The dates on this page are examples: in UK English
   a date with its year is "Wed, 16 Dec 2026".
9. A limit whose category is deleted: Budget deletes it when it is older
   than the deletion. A newer one stays, because a newer change always
   wins in sync, and [the privacy page](../../user/privacy.md#budget)
   and [the user guide](../../user/budget.md#your-data) name that
   exception. It is the one case in which Budget writes a record because
   another one is deleted. It does so at its next start, not during
   sync, so that a category that comes back with a new name from another
   phone keeps such a limit. A start in between can still take it, and
   the owner keeps that as a known limit
   ([A limit of a deleted category](#a-limit-of-a-deleted-category)).
10. Back, a swipe down or a tap outside a form with a change, or one
    whose save was refused, asks "Discard your changes?" first, as in
    Meals. **Cancel** never asks ([The entry form](#the-entry-form),
    rule 9).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. Three destinations: Month, which opens first, Entries and Settings.
   Month and Entries share the shown month.
2. Budget makes no categories at the start. If it made them, each phone
   would make its own under sync, and they would come twice.
3. A category has a kind, spending or income, that never changes.
   Choosing the other kind in the form clears the category.
4. A limit counts from the month it is set, and earlier months keep
   theirs, as Water's goal of a day. It can be set for this month or a
   later one only.
5. **Delete category** keeps its entries, under No category, and
   deletes its limits.
6. The settings currency, which new entries and limits start in.
   Without a settings record, it is the region's currency or USD.
7. Limits: 100 categories, 100,000 entries, a name of 1 to 40
   characters, a note of 0 to 100, and an amount of 1 to
   999,999,999,999 minor units.
8. An entry has a day, and no time. Within a day, the newest first.
9. Amounts show with the ISO code after the number, not a symbol, so
   that "$" never means two currencies.
10. A full stop or a comma is taken as the decimal mark when the phone
    does not group with it. A typed amount never has grouping.
11. A new entry from Month or Entries is dated today in this month, and
    on the 1st of the shown month in any other.
12. A shown month that is this month follows the clock across midnight
    on the 1st.
13. The form is a bottom sheet at every width, as in Tasks.
14. The code for money lives in `core/money`, for every app with money.
15. The words of every screen and dialog.
16. A fixed binary content. The type names are the table names.

## Open

1. **One ID in two record types**, as Tasks' open item 6: a category,
   an entry and a limit with one ID would not all sync
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
2. **Names of currencies.** Android may have no name, or no plural, for
   some codes in some languages. The code then stands in its place.
3. **A month that starts on payday**, such as the 25th, is left out. It
   would change every total, and the settings record.
