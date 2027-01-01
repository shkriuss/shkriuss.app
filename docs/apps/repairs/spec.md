# Repairs: specification

What Repairs does, screen by screen, what it stores, when it reminds of
the next repair or service, what happens when something goes wrong, and
what goes into its backup. Most parts were decided for another app
first. This page links to them and says only what differs:

- [Water](../water/spec.md): the settings, backup screens, permissions
  and sync that every app shares.
- [Tasks](../tasks/spec.md) and [Reminders](../reminders/spec.md): how a
  reminder shows.
- [Budget](../budget/spec.md): money.
- [Meals](../meals/spec.md) and [Notes](../notes/spec.md): photos, the
  wipe, and the sync of files.

If this page is wrong, or silent on something that is not small, the fix
is a change to this page first, agreed with the owner.

- Package `app.shkriuss.repairs`. App name in keys and backups:
  `repairs`. Modules `android/feature/repairs` and
  `android/app/repairs`.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Repairs is for

Repairs keeps a log of the repairs and services of your things, each
with its day, and if you want its cost, a note and photos, and reminds
you when the next one is due. It keeps everything on your phone, with no
account and no network, and encrypts every photo.

## At a glance

| Part | Choice |
|---|---|
| Screens | Things with one thing open, Next, Settings; the entry form and the photo view |
| Stored | Things, their entries, and the records of the photos, in three tables: `thing`, `entry`, `photo`. Each photo in a file of its own, encrypted with its own key. |
| A thing | Only a name, such as "Car" or "Boiler" |
| An entry | What was done, repair or service, and the day. If you want: a cost, a note, up to 8 photos and the next one. |
| No thing | A fixed group, **Other**, for entries of no thing. Not a record. |
| The next one | A day and a time on the entry. Repairs reminds you then, once. **Log it** makes the next entry from it. |
| Money | Whole minor units, never floating point. Each entry has its own currency. Nothing is converted. |
| Photos | As in Meals: a JPEG at most 2,048 pixels on its long side, with no place, time or camera details. At most 2 GB in all. |
| Notification button | **Remind me tomorrow** |
| Missed reminders | Shown late, once |
| Deleting | With **Undo**. Then the content is wiped, as in Notes. |
| Backup | Data version 1. Three record types and the photos. |
| Sync | Off at first. Every thing, entry and photo, through the Sync app. Every phone reminds ([Sync](#sync)). |
| Permissions | The five of Water. No camera, no network, no storage. |

## As in the other apps

| Part | What differs in Repairs |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `RepairsActivity`. Three destinations: **Things** (the start), **Next** and **Settings**. Back from an open thing goes to Things. |
| [Asking for notifications](../reminders/spec.md#as-in-water) | As Reminders, after a Save that sets a next one. The text: "Repairs reminds you of the next repair or service with a notification. Android asks next whether Repairs may show notifications." The entry is saved either way. |
| [Settings screen](../water/spec.md#settings-screen) | The section [Photos](#settings), then Backup, Sync, Security and About. No settings of its own. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Repairs": "It holds 120 entries and 85 photos." The file: `repairs-2026-12-24.shkbackup`. A progress bar, and the screen stays on, as in [Notes](../notes/spec.md#writing). |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Repairs keeps its own list and texts, as Tasks does. |
| [The database](../water/spec.md#the-database) | `repairs.db`, version 1, the tables [`thing`](#table-thing), [`entry`](#table-entry), [`photo`](#table-photo), `change_counter` and the seven `sync_` tables of `core/sync-client` from the start ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)). No repair of record times: no version of Repairs stamped a time outside the limits. |
| [A damaged file](../meals/spec.md#as-in-water-tasks-and-notes) | As in Meals, for `repairs.db`, with the folder of the photos. "Meals" becomes "Repairs" and "meals" becomes "repairs": "The file with your repairs is damaged". "Start empty?" says "Repairs starts with no things, no entries and no photos". The words about reminders that may not come stay, as in Water. |
| [On this phone only](../water/spec.md#on-this-phone-only) | Its first row is [Repairs' own file](#on-this-phone-only). The `sync_` tables are in `repairs.db`. |
| [Files](../water/spec.md#files) | Replaced by [Photos](#photos). Repairs stores files, so it never finishes a pending file key move at once. |
| [Limits of Android](../../architecture/notifications.md#limits-of-android) | As for Reminders: a missed reminder shows late, once. |

## Words used on this page

- **Thing.** Something of yours that gets repaired or serviced. It has
  only a name. A **shown** record is one that is not deleted.
- **Entry.** One repair or service. Its **kind** is one of the two.
- **Other.** The group of entries that name no thing, or a thing that is
  deleted or not stored. It is not a record.
- **The next one.** The day and time of an entry on which the same work
  is due again. An entry has one or none. Its **moment** is that day at
  that time, in the phone's time zone now. **Overdue**: its day is
  before today.
- **The mark** and **late**, as in
  [Reminders](../reminders/spec.md#words-used-on-this-page).
- **Photo**, its **stream**, **new photo** and **capture file**, as in
  [Meals](../meals/spec.md#words-used-on-this-page), with "entry" for
  "meal".
- **Wipe**, as in [Notes](../notes/spec.md#words-used-on-this-page)
  ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
- **Minor unit** and **decimal places**, as in
  [Budget](../budget/spec.md#words-used-on-this-page).
- **Characters** are Unicode code points. **Today** is the phone's date
  now, held to the days Repairs keeps
  ([The clock or the time zone changes](#the-clock-or-the-time-zone-changes)).

## Screens

### Things

1. Top bar: "Things".
2. The notification line, as [Reminders' Upcoming](../reminders/spec.md#upcoming),
   while a next one is still to remind and notifications cannot show:
   "Repairs may not show notifications yet." with **Allow**;
   "Notifications are off for Repairs. Your reminders are silent." or,
   for `ChannelOff`, "Next repairs and services are turned off in
   Android's settings. Your reminders are silent.", with **Open
   settings**.
3. One row per thing, by name, in the phone's language order. Ties:
   `createdAt`, then `id`. Under the name, the count of its entries and
   its earliest next one: "12 entries · Next: Oil change, Fri, 24 Dec
   2027". When that one is overdue: "12 entries · Overdue: Oil change,
   Sat, 12 Dec". With no next one, only the count. With no entry: "No
   entries". A date has its year only when it is not this year.
4. Last, the row **Other**, in the same form, only while it has an
   entry.
5. With no thing and no entry: "No things yet. Tap New thing to add one,
   such as a car or a boiler."
6. A floating button, **New thing**: [the thing dialog](#the-thing-dialog).
   Once it is saved, the new thing opens.
7. A tap opens [the thing](#a-thing). Under 840dp it opens in place, with
   Back. From 840dp, `ShkListDetailScaffold`: the things, 360dp wide, and
   the open thing beside them, or "Choose a thing."

### A thing

1. Top bar: the thing's name, or "Other". A menu with **Rename** and
   **Delete thing**, except on Other.
2. A card, "Total", with one line for each currency that a shown entry
   of the thing has a cost in, by code: "540.50 GEL". With no cost, no
   card. The total is of every entry, of every year.
3. Its entries, the latest day first. Within a day: the latest
   `createdAt` first, then `id`.
4. A row is a `ShkListItem`. At its start, the entry's first photo, as in
   [Meals' rows](../meals/spec.md#today). The title is what was done.
   Under it, the parts it has: "Thu, 24 Dec · Service · 180.00 GEL · 2
   photos · Next: Fri, 24 Dec 2027". The note does not show. A tap opens
   [the form](#the-entry-form).
5. With none: "No entries yet. Tap Add an entry to log a repair or a
   service."
6. A floating button, **Add an entry**: the form, in this thing, dated
   today. At 20,000 shown entries, the snackbar "Repairs keeps 20,000
   entries. Delete some to add more."
7. **Delete thing** asks "Delete the thing Car?", with "This deletes its
   23 entries and their 40 photos.", "This deletes its 23 entries." or
   "It has no entries.", and **Delete** and **Cancel**. It deletes the
   thing, the entries it counted that are still in the thing, and their
   shown photos. An entry that sync brought into the thing while it asked
   stays, and shows in Other. The thing closes, with the snackbar "Thing
   deleted" and **Undo**.
8. If the open thing is deleted elsewhere, as by a restore or sync, it
   closes, and an open question about it closes too. If the last entry of
   an open Other goes, Other stays open and says point 5's words.

### The thing dialog

"New thing" or "Rename thing": one field, **Name**, with **Save** and
**Cancel**. It asks the keyboard not to learn what is typed.

1. A name has 1 to 60 characters, on one line, without spaces at either
   end, as [Reminders' title](../reminders/spec.md#the-reminder-form):
   "Enter a name." or "A name has at most 60 characters."
2. At most 200 shown things: "Repairs keeps 200 things. Delete one to add
   another." Two things may have the same name.
3. Save of an unchanged name writes nothing. If the thing is deleted
   elsewhere while **Rename** is open, the dialog closes.

### Next

1. Top bar: "Next". The notification line of [Things](#things).
2. Every entry with a next one, soonest first. Ties: `createdAt`, then
   `id`. Section **Overdue**: days before today. Section **To come**:
   today and later. A section with no entry is left out, with its
   heading.
3. A row: what was done, and under it the thing, the day and the time:
   "Car · Fri, 24 Dec 2027, 09:00", "Boiler · Today, 09:00". An entry in
   Other has no name before the day. A tap opens the entry's form, where
   **Log it** is.
4. With none: "Nothing to come. Add a next one to an entry, and it shows
   here."
5. One list at every width. The form opens over it. An overdue next one
   stays until you log it, move it or remove it.

### The entry form

A bottom sheet at every width, "New entry" or "Edit entry":

1. **What was done**: one line, such as "Oil change". The keyboard opens
   for a new entry with an empty field only.
2. **Repair** and **Service**, two `ShkFilterChip`s, one chosen. A new
   entry starts as a repair.
3. **Thing**: its name, or "Other". A tap opens a dialog, "Thing", with
   Other and every thing, as [Tasks' list dialog](../tasks/spec.md#the-task-form).
4. **Date**: "Thu, 24 Dec 2026". A tap opens `ShkDatePicker`, from 1 Jan
   1970 to today.
5. **Cost**: optional, one line, as [Budget's Amount](../budget/spec.md#the-entry-form),
   but the keyboard does not open on it. **Currency** under it: "Georgian
   lari (GEL)". A tap opens [Budget's currency dialog](../budget/spec.md#the-currency-dialog).
   Under **In use** it lists the currency the form shows and that of each
   shown entry with a cost.
6. **Photos**: as in [Meals' form](../meals/spec.md#the-meal-form), point
   4, for up to 8.
7. **Note**: as many lines as it needs.
8. **Next one**: "No next one" and **Add a next one**; or its day, "Fri,
   24 Dec 2027", its time, "09:00", and **Remove**. A tap on the day opens
   `ShkDatePicker`, from today to 31 Dec 2100; on the time,
   `ShkTimePicker`. An earlier day that is stored stays until it is
   changed.
9. **Log it**, only when editing an entry that has a next one, and while
   the form has no change.
10. **Save** and **Cancel**, and **Delete** when editing.

What was done, the cost and the note ask the keyboard not to learn what
is typed.

Rules:

1. What was done has 1 to 100 characters on one line, and a note 0 to
   2,000. Line breaks, control characters and spaces at the ends are
   treated as [Meals' name and note](../meals/spec.md#the-meal-form),
   rule 1. "Enter what was done." "Use at most 100 characters." "A note
   has at most 2,000 characters."
2. The date may not be later than today: "That day has not come yet." It
   is checked at Save, only when the date changed.
3. The cost is read as [Money](#money) says, with Budget's words, such as
   "Enter an amount above zero." An empty field is no cost.
4. A next one's moment must be later than the current minute: "That time
   has passed.", in the time picker and at Save. The moment decides, as
   in [Tasks](../tasks/spec.md#the-task-form), rule 3. It is checked only
   when its day or time changed. No rule joins the entry's date and the
   next one: a clock set back can leave a next one before the date.
5. A wrong field shows its words under it, and Save does nothing. Save is
   off while a photo is being made. Save of an edited entry with no
   change writes nothing. A new entry: the snackbar "Entry added".
6. A save writes only what changed, in one transaction. What was done,
   the kind, the thing, the date and the note count each on its own. Cost
   and Currency count as one, and so do the day and the time of the next
   one, so Save never joins two halves that the form did not show
   together. With no cost, another currency alone is no change. Photos
   are written as in [Meals](../meals/spec.md#the-meal-form), rule 4,
   with the entry's `photoChanges`.
7. **Cancel**, Back, a swipe down, a tap outside, and "Discard your
   changes?" are as in Meals, rule 5.
8. **Delete** closes the form, with the snackbar "Entry deleted" and
   **Undo**. The new photos' streams go at once.
9. If the entry is deleted elsewhere while its form is open, the form
   closes, and its new photos' streams go. If the chosen thing is deleted
   elsewhere, Save still names it, and the entry shows in Other.
10. A tap on a notification closes an open form with no question, and its
    new photos go: it starts the screens anew, as in every app
    ([notifications.md](../../architecture/notifications.md#how-alarms-are-kept-right)).

### The photo view

As [Meals' photo view](../meals/spec.md#the-photo-view): "Photo 2 of 3",
zoom, and **Save a copy**.

### Settings

The section **Photos**: one line that is not a button, "85 photos, 42 MB
of 2 GB", or "No photos". Then Backup, Sync, Security and About, as in
[Meals](../meals/spec.md#settings).

## The next one

### Setting it

1. **Add a next one** fills in the day one year after the form's date, at
   09:00. If that day is not later than today, it is one year after
   today. 29 February becomes 28 February. The day is at most 31 Dec
   2100. Only Save writes it.
2. When today is later than 31 Dec 2100, **Add a next one** is off.
3. **Remove** takes the day and the time away. Only Save writes it.
4. The next one has no words of its own: it is the same work again.

### Log it

1. **Log it** closes the form and opens a new one, "New entry", with the
   same thing, kind and words, and the old entry's currency if it has a
   cost. Its date is today. Its cost, note, photos and next one are
   empty. The keyboard does not open. At 20,000 shown entries, **Log it**
   only shows the snackbar of **Add an entry**.
2. Its Save, in one transaction, adds the new entry and takes the next
   one from the old entry. It takes it only if the old entry is still
   shown and still has the very day and time that **Log it** started
   from. Otherwise it only adds the new entry.
3. **Cancel** leaves the old entry and its reminder as they were.
4. An entry made with **Add an entry** takes no next one from another
   entry: Repairs does not guess from the words that they belong
   together.

### When it reminds

1. An entry reminds while it is shown and has a next one. There is no
   next one without a reminder. The reminder follows
   [Reminders of a task](../tasks/spec.md#reminders-of-a-task), points 1
   to 3, with the next one as the due day and the reminder time: it shows
   once, at its moment, or late, once, if it was missed.
2. Its **reminder number** is the day × 1440 + the time in minutes: 21176
   × 1440 + 540 = 30493980 for Fri 24 Dec 2027 at 09:00. An entry with no
   next one has none. The phone-only values written for another number
   count as missing.
3. **Remind me tomorrow** is Tasks' **Snooze 10 min** with another end:
   the day after the press, at the time of the next one, in the phone's
   time zone at the press. It does not change the entry, so the day on
   Next stays, and turns overdue. It can be pressed again on the
   reminder it brings.
4. The end of a snooze is at most the last millisecond of the year 9999,
   the limit of its value.

| Change | What follows |
|---|---|
| A new next one, or a new day or time | The mark is now. The snooze ends. Its notification goes. |
| Another change of the entry, or a new name of its thing | Nothing more. A notification on screen keeps the old words. |
| The next one removed, or taken by **Log it** | No alarm. The snooze, the values on this phone and the notification go. |
| The entry deleted, on its own or with its thing | The same. **Undo** counts from now. |
| **Remind me tomorrow**, a press that is current | As a snooze in [Reminders](../reminders/spec.md#the-rule). |
| A restore, or sync, brings an entry new, back after a delete, or with a new next one | It counts from that moment, so a moment that passed before then does not show. The entry is under Overdue all the same once its day has passed. |

| Case | What follows |
|---|---|
| "Oil change", next Fri 24 Dec 2027 at 09:00 | It reminds then, once. From Sat 25 Dec it is under Overdue, with no second reminder. |
| **Remind me tomorrow** at 09:20 on that Friday | Again on Sat 25 Dec at 09:00: "It was due on Fri, 24 Dec." |
| The phone is off from Thu 23 Dec to Sun 26 Dec, on at 11:00 | At 11:00, after the unlock: "Missed: Fri, 24 Dec, 09:00" |
| Logged early, on Mon 20 Dec, with **Log it** | No reminder on Friday |
| Logged on Mon 20 Dec with **Add an entry** | It still reminds on Friday, until the old next one is removed |

### The notification

As [Tasks' notification](../tasks/spec.md#the-notification): one per
entry, with the entry's `id` as its key, no end, and the same rules for
who sees the text. Differences:

1. **Title**: what was done. **Text**: the thing's name, but for Other,
   and then "Due today"; late, "Missed: 09:00", or "Missed: Fri, 24 Dec,
   09:00" when not today; after a snooze, "It was due on Fri, 24 Dec."
   So: "Oil change" and "Car · Due today".
2. **One button**, **Remind me tomorrow** (action `tomorrow`, value 1,
   the number of days), by
   [ADR 0034](../../adr/0034-notification-buttons.md). A press is current
   when its time is `showing`. No **Done**: logging needs the form.
3. **A tap** opens Repairs, after the app lock, on the entry's thing with
   the entry's form open, where **Log it** is. If the entry is deleted or
   not stored, Things. While a dialog of a backup or a restore shows, the
   entry opens only once that is closed.
4. The review at every start removes a notification when its entry is
   deleted, not stored or has no next one, and when its time is not the
   entry's `showing`. With no mark for its reminder number on this phone,
   a time that is the moment of its next one counts as `showing`: the
   storage may have refused what was written as it showed.

| Channel | Value |
|---|---|
| Id | `next`. It never changes. |
| Name | "Next repairs and services" |
| Description | "Shows when the next repair or service of a thing is due." |
| Importance at the start | Normal: with sound, not over the screen |

`core/notify` is used as
[Reminders does](../reminders/spec.md#how-reminders-uses-corenotify): one
alarm per entry with a next one, its `id` as the alarm's id, and
`notify.sync()` after every write that can move one.

## Money

1. [ADR 0048](../../adr/0048-money-as-whole-minor-units.md) and
   [Budget's Money](../budget/spec.md#money), points 1 to 10, hold for a
   cost: whole minor units, the same table of currencies, the same typing
   and showing, exact totals, and nothing converted.
2. A cost is 1 to 999,999,999,999 minor units. A repair that cost nothing
   has no cost.
3. The form of a new entry, and of an entry with no cost, starts in the
   currency of the shown entry with a cost that was made last: the latest
   `createdAt`, then the larger `id`. With none, in the currency of the
   phone's region, if the table has it, or else USD. So Repairs has no
   setting for it.
4. The table is one for both apps
   ([Changes to shared modules](#changes-to-shared-modules)). A new
   currency in it raises Repairs' data version as it raises Budget's, with
   the same cost: sync between two versions of Repairs waits until both
   are updated ([Budget](../budget/spec.md#what-syncs), point 5).

## Photos

As [Meals' photos](../meals/spec.md#photos), each part, with "entry" for
"meal" and "Repairs" for "Meals". What differs:

1. An entry holds at most 8 photos: "An entry holds at most 8 photos. 2
   photos were not added." The photo picker is asked for at most the free
   places, from two to eight.
2. Repairs' camera provider has the authority
   `app.shkriuss.repairs.camera`. Repairs must never declare the camera
   permission, as Meals must not.
3. A copy is named `repair-2026-12-24-2.jpg`: the entry's date, and the
   photo's number.
4. The words of a refused backup: "Repairs cannot move some photos to
   your recovery key yet. Remove the photos that are damaged or can no
   longer be opened, or open Recovery key in Settings."

### Deleting and the wipe

As in [Meals](../meals/spec.md#deleting-and-the-wipe), and:

1. **Delete** in the form marks the entry and its shown photos deleted, in
   one transaction. **Delete thing** marks the thing, its entries and
   their photos deleted, in one transaction: each entry not before its
   photos' last time, and its photos with the entry's time.
2. **Undo** brings back what its action deleted, each entry before its
   photos, and its photos with the entry's new time.
3. When the **Undo** ends, Repairs wipes the records of that action that
   are still deleted, in one transaction, and then removes their streams.
4. The sweep at every start, before a backup and after a restore is
   Meals': it wipes every deleted record not wiped yet, but those of an
   open **Undo**; deletes and wipes, with its entry's time, each photo of
   a deleted and wiped entry that is older than the entry; and removes
   every stream that no unwiped photo names, but those of new photos of an
   open form. At start it also deletes every `.part` file and every
   capture file.
5. Repairs never writes an entry because its thing is deleted or missing
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 10). Such an entry shows in Other.
6. `secure_delete`, the checkpoint, and what a wipe cannot reach: a
   backup made before it, and old blocks of the flash storage.

## Data

### Table `thing`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | The thing's name | 1 to 60 characters, one line, no space at either end, no control character |

### Table `entry`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `thingId` | `TEXT NOT NULL` | The `id` of its thing, or `""` for Other | `""`, or 36 characters, lower case, a version 4 UUID |
| `kind` | `INTEGER NOT NULL` | 0 repair, 1 service | 0 or 1 |
| `title` | `TEXT NOT NULL` | What was done | 1 to 100 characters, one line, no space at either end, no control character |
| `day` | `INTEGER NOT NULL` | The day, in days since 1970-01-01 | 0 to 2,932,896: 1970-01-01 to 9999-12-31 |
| `costMinor` | `INTEGER` | The cost, in minor units, or null for none | Null, or 1 to 999,999,999,999 |
| `currency` | `TEXT NOT NULL` | The cost's ISO 4217 code | A code of the table of currencies when `costMinor` is not null, else `""` |
| `note` | `TEXT NOT NULL` | The note | 0 to 2,000 characters. No control character but `\n`. No space or line break at either end. |
| `photoChanges` | `INTEGER NOT NULL` | How many times a photo of the entry was added, removed or brought back, as [Meals' `photoChanges`](../meals/spec.md#table-meal) | 0 to 2,147,483,647 |
| `nextDay` | `INTEGER` | The day of the next one, or null for none | Null, or 0 to 2,932,896 |
| `nextMinute` | `INTEGER` | The time of the next one, in minutes after midnight, or null | 0 to 1439 when `nextDay` is not null, else null |

1. Indexes on `thingId` and on `nextDay`.
2. An entry whose `thingId` names a thing that is deleted or not stored
   shows in Other, and its form shows Other. Its `thingId` stays as it
   is, so the entry goes back if the thing comes back. Only a restore,
   sync, **Delete thing** ([A thing](#a-thing), point 7) or a Save after
   the thing was deleted elsewhere can make such an entry.
3. Days and times are the clock as it showed them, or as you set them,
   not a moment in UTC. No time zone is stored.

### Table `photo`

As [Meals' `photo`](../meals/spec.md#table-photo), with its index, stream
length and photo order, but:

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `entryId` | `TEXT NOT NULL` | The `id` of its entry, in place of `mealId` | 36 characters, lower case, a version 4 UUID |
| `position` | `INTEGER NOT NULL` | As in Meals | 0 to 7 |
| `size` | `INTEGER NOT NULL` | As in Meals | 1 to 10,000,000 |
| `wrappedKey` | `BLOB NOT NULL` | As in Meals | 50 to 1,024 bytes, starting with `53 48 4B 01 04` |

### The wiped form

| Table | Wiped content |
|---|---|
| `thing` | `name` `""` |
| `entry` | `thingId` `""`, `kind` 0, `title` `""`, `day` 0, `costMinor` null, `currency` `""`, `note` `""`, `photoChanges` 0, `nextDay` null, `nextMinute` null |
| `photo` | `entryId` kept, `position` 0, `size` 0, `wrappedKey` empty |

1. Each wiped form is outside its table's limits: an empty name, an empty
   title, a size of 0. So a record that is not deleted is never in it,
   and a deleted record holds content within the limits, or exactly the
   wiped form. One that is partly wiped is refused.
2. The wipe keeps the four record fields, `updatedAt` too, and gives a
   new change number.

### On this phone only

| What | Where |
|---|---|
| For each entry with a next one, by its `id`: the mark, the end of its snooze, the time of its notification on screen, and the [reminder number](#when-it-reminds) they were written for (`mark.<id>`, `snooze.<id>`, `showing.<id>` and `for.<id>`), with the limits and rules of [Tasks' own file](../tasks/spec.md#on-this-phone-only). `for.<id>` is 0 to 4,223,371,679. | One preferences file, `app.shkriuss.repairs`, in Repairs' private storage. IDs, times and numbers only, never a name or a title. |
| The stream of each photo, named by its `id`, and `<id>.part` while one is written | `photos/` in Repairs' no-backup files folder |
| The capture file of each open camera, until its photo is made | `camera/<random UUID>.jpg` in the same folder. Not encrypted. |
| A stream while the Sync app fetches it | `shk-sync-fetch/`, as in [Notes](../notes/spec.md#streams) |
| The state of sync on this phone | The seven `sync_` tables in `repairs.db` |

The files of `core/notify`, `core/security` and `core/crypto` are as in
Water.

## Limits, defaults and units

| What | Limit or default |
|---|---|
| Things | At most 200 shown things made in Repairs |
| Entries | At most 20,000 shown entries made in Repairs |
| Photos per entry | At most 8 |
| All photos | At most 2 GB: 2,000,000,000 bytes, of shown and new photos |
| A stored photo, an image to add | As in [Meals](../meals/spec.md#limits-defaults-and-units) |
| A new entry | A repair, today, with no cost, note, photo or next one |
| A next one | One year after the entry's date, at 09:00 ([Setting it](#setting-it)) |
| **Remind me tomorrow** | The next day, at the time of the next one. Fixed. |

1. A count is not a limit of a value. A restore or sync can bring more.
   The counts stop only **New thing**, **Add an entry**, **Log it** and
   adding a photo. **Undo** always brings back what its delete took.
2. Units: money as [Budget](../budget/spec.md#money) shows it. Sizes in
   steps of 1,000, as Android shows them: "2.4 MB". Dates and times
   follow the phone's language and its 12- or 24-hour setting, through
   Android's patterns. The dates on this page are examples in UK English.

## When things go wrong

### Every stored value has limits

Every column above, and every value of the phone-only file, has its
limits in its table, also the rules that join two values:

- a cost has a currency, and no cost has none;
- `nextDay` and `nextMinute` are both there, or neither is;
- a photo's stream length follows its `size`;
- a deleted record holds its content, or exactly its wiped form.

The form and the dialogs never write a value outside them. A restore
refuses a record with any value outside them, and rolls back
([Backup contents](#backup-contents)). Sync skips such a record as "not
valid".

### Stopped between two writes

The database is the truth. As in [Tasks](../tasks/spec.md#stopped-between-two-writes),
it is written before the phone-only file, the notification and the
alarms, but for **Undo**, which writes the phone-only values first. As in
[Meals](../meals/spec.md#stopped-between-two-writes), a stream is written
before its record, and removed after its record is wiped. So the next
start mends every stop: it removes what is left over, and sets the
alarms from the database.

| Action | Writes, in order | If Repairs stops in between |
|---|---|---|
| Add a photo | As in Meals | Not added. The next start removes what is left. A form that Android brings back has its fields, but no new photos, and says so, as in Meals. It is still the form of **Log it**, if it was. |
| Save an entry, also from **Log it** | One transaction, with the photos' records and the old entry's next one; then the phone-only values; the notification goes; `notify.sync()`; the wipe of removed photos, their streams, the checkpoint | After the transaction it is saved, and the old next one is gone with it. Old phone-only values count as missing, since the reminder number changed. The next start does the rest. |
| Save a thing's name | One transaction | Nothing is left to do. |
| Delete an entry or a thing | One transaction; then the phone-only values and the notifications go | Deleted. **Undo** is gone, and the next start wipes and removes the notifications. |
| **Undo** | The phone-only values, mark now; then one transaction | Before the transaction, the records are still deleted and the values count for nothing. After it, nothing is left to do. |
| The wipe | One transaction; the streams; the checkpoint | The next start removes the streams and checkpoints. |
| **Remind me tomorrow** | One write of the phone-only file | Nothing is half done. |
| The alarm handler | As [Reminders' handler](../reminders/spec.md#the-rule) | As there: a reminder is never lost, and can show once more. |
| The file key move, Save a copy | As in Meals | As in Meals. |
| A restore | One transaction; the phone-only values, mark now; the notifications of what moved go; `notify.sync()`; the streams move in; the sweep | The records are restored. A photo whose stream did not move shows "Not on this phone", or keeps its damaged stream. Restoring the same backup again brings it, a damaged one only once a read found the damage again. An entry with the same next one as before keeps the mark it had on this phone, so it can remind late, once. |

### A write fails

| What fails | What follows |
|---|---|
| Saving the form, also from **Log it** | Nothing changes, and the old next one stays. The form stays with what was typed and its new photos, and says above its buttons: "Could not save the entry. Try again." |
| Saving a thing's name | Nothing changes. The dialog stays open, and says under the field: "Could not save the thing. Try again." |
| A delete or an **Undo** | Nothing changes: "Could not change your repairs. Try again." A failed **Undo** keeps its **Undo**, as in Notes. |
| The phone-only file, after the database | The change of the database stays. Values of an old reminder number count as missing: the mark is the current minute, with no snooze. At a start it is one minute earlier, because Android may have started Repairs for that very reminder. |
| **Remind me tomorrow** | Nothing changes. The notification stays with its button, so the press can come again. |
| The alarm handler | The notice of `core/notify` takes its place. |
| Making the capture file, adding a photo, reading a stream, writing a copy | As in [Meals](../meals/spec.md#a-write-fails). |
| The wipe, removing a stream or a capture file, the checkpoint | Tried again at the next start. Before a backup, the backup stops. |
| Reading the database for a screen | `ShkErrorState`: "Could not open your repairs." |
| A backup or a restore | As in Meals. A restore rolls back. |

### A press twice or late

| Press | What follows |
|---|---|
| **New thing**, **Add an entry**, **Log it**, **Save**, **Delete**, a dialog's button, twice | One press at a time: one form, one save, one delete. |
| **Log it** on two phones, or in one form after the next one was logged elsewhere | Each Save adds its entry. The old next one is taken once. |
| **Take a photo**, **Choose photos**, **Save a copy**, **Remove** on a photo, twice | As in [Meals](../meals/spec.md#a-press-twice-or-late). |
| A photo made after its form closed | Not added. Its stream is deleted. |
| **Undo** twice, or after the records changed again | Once, and only on its records whose change number is still the one the delete gave them, as in [Tasks](../tasks/spec.md#a-press-twice-or-late). |
| **Remind me tomorrow** twice | The snooze stays at its first end. |
| **Remind me tomorrow** on an old notification, or after the next one was moved, removed or logged | Not current: it only removes its own notification, never a newer one. |
| A tap on a thing or an entry deleted in that moment | Nothing opens. The row goes. |
| A tap on the notification of an entry that was logged meanwhile | Its form opens, with no next one and no **Log it**. |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| Another time zone | Entries keep their day, and a next one its day and time: 09:00 there. One that showed can show again further west, as in Reminders. A snooze keeps its moment. |
| Summer time starts or ends | As in [Reminders](../reminders/spec.md#occurrences): a time that does not exist moves later by the jump; of a time that happens twice, the first. |
| Midnight, or a change of time, date or zone, on screen | Things, a thing and Next take the new date: a next one of yesterday is under Overdue. |
| The clock is set forward past a next one | It shows at once, late. |
| The clock is set back | A reminder can show again: the mark is never later than now. An entry saved before can be later than today, and keeps its day. `updatedAt` still moves forward. |
| The form open across a change | Its checks use the clock at Save. The date pickers use today when they open. |
| **Remind me tomorrow** while the clock is wrong | The day after the day the phone showed at the press. |
| The clock before 1970 or after 9999 | Today is held to 1 January 1970 to 31 December 9999, as in [Meals](../meals/spec.md#the-clock-or-the-time-zone-changes). |

## The recovery key

As in [Notes](../notes/spec.md#the-recovery-key): only a backup, a
restore, the app lock or sync needs it. Photos use the random key until
then, and the
[file key move](../meals/spec.md#before-the-recovery-key-the-file-key-move)
follows the setup.

## Backup contents

Repairs follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version)
and for a new currency ([Money](#money), point 4). Three types, named
after their tables. The record fields travel in the container. Deleted
records are there only wiped. Numbers are big-endian. Each stream is a
File entry under its photo's `id`, byte for byte; its key is only in the
record, wrapped.

`thing`, 2 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 2 | n, the name's length in bytes, unsigned, 1 to 240, or 0 when wiped |
| 2 | n | The name, in UTF-8 |

`entry`, 48 + n + m bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `thingId`, as the [container writes an ID](../../architecture/backup-format.md#record), or 16 zero bytes for `""` |
| 16 | 1 | `kind`, `00` or `01` |
| 17 | 4 | `day`, int32 |
| 21 | 8 | `costMinor`, int64, -1 for none |
| 29 | 3 | `currency`, three bytes of ASCII, or three zero bytes for none |
| 32 | 4 | `photoChanges`, int32 |
| 36 | 4 | `nextDay`, int32, -1 for none |
| 40 | 4 | `nextMinute`, int32, -1 for none |
| 44 | 2 | n, the title's length in bytes, unsigned, 1 to 400, or 0 when wiped |
| 46 | n | The title, in UTF-8 |
| 46 + n | 2 | m, the note's length in bytes, unsigned, 0 to 8,000 |
| 48 + n | m | The note, in UTF-8 |

`photo`, 23 + k bytes: as [Meals' `photo`](../meals/spec.md#backup-contents),
with `entryId` in the place of `mealId`, and `position` `00` to `07`.

The thing "Car", with the ID `6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b`. Its
service "Oil change" on 2026-12-24, 180.00 GEL, note "5W-30", one photo
added, the next one on 2027-12-24 at 09:00. And the entry's photo of
512,000 bytes (the wrapped key, 173 bytes, cut short):

```text
0003 436172
6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 01 0000514b 0000000000004650 47454c 00000001 000052b8 0000021c 000a 4f696c206368616e6765 0005 35572d3330
7c9e6679742540de944be07fc1f90ae7 00 0007d000 00ad 53484b010401…
```

Wiped, in the same order:

```text
0000
00000000000000000000000000000000 00 00000000 ffffffffffffffff 000000 00000000 ffffffff ffffffff 0000 0000
7c9e6679742540de944be07fc1f90ae7 00 00000000 0000
```

1. Writing is as in [Meals](../meals/spec.md#backup-contents), point 1:
   the wipe first, and if it fails, no backup: "Repairs could not finish
   deleting some entries first. Try again." Then Repairs reads every photo
   to its end and checks it, as Meals does: "Checking your photos · 40%".
   The stream of a photo that is not on the phone, has the wrong length, is
   damaged, or could not be read is left out, and counted: "2 photos are
   missing or damaged on this phone, or cannot be read, and are not in this
   backup. Keep your older backups: they may still hold them." A photo whose
   entry is not on this phone is left out, record and stream. An entry whose
   thing is not here goes in.
2. The restore takes the records in one transaction, through
   `RecordWriter.takeFromBackup`. It rolls back at any of these:
   - another type name, or a length other than its fields give;
   - a name, title or note that is not UTF-8;
   - any value outside the limits of [the tables](#data), with the rules
     that join two values. These include a code that is not in the table
     of currencies, a cost with no currency or a currency with no cost, a
     day of a next one with no time or a time with no day, and a
     `thingId` that is neither zero nor a version 4 UUID;
   - a record that is not deleted in the [wiped form](#the-wiped-form),
     or a deleted one that is partly wiped;
   - a record ID that is not a version 4 UUID, which `takeFromBackup`
     does not check, or an ID that is there twice in one type;
   - a record time outside its limits
     ([data.md](../../architecture/data.md#records-from-a-backup));
   - a `photo` whose `entryId` is not an `entry` of the backup, deleted or
     not;
   - a File entry whose ID is not a `photo` of the backup, is a wiped
     one's, comes twice, or whose length is not that of a stream of its
     `size`.
3. An entry whose thing is not in the backup is taken, and shows in Other.
4. Then the reminders are set, the streams move in and Repairs sweeps, as
   in [Notes](../notes/spec.md#after-a-restore). A stream also moves in for
   a photo that Repairs found damaged since it started. Each entry it took
   with a next one counts from the restore
   ([When it reminds](#when-it-reminds)).
   A form, a dialog or an open thing whose record the restore deleted
   closes.
5. An entry with a title of 10 bytes and a note of 40 takes 39 + 5 + 98 =
   142 bytes in the body. 20,000 entries take about 2.8 MB. A photo's
   record takes about 240, and its File entry the stream. 2 GB of photos
   make a backup of about 2 GB.

## Sync

Repairs syncs through the Sync app. Its records and photos go as
[Meals'](../meals/spec.md#sync) do, with "entry" for "meal", and its
reminders follow as [Tasks'](../tasks/spec.md#every-phone-reminds) do.
Each part of those sections holds, except what this section says. Sync is
off at first.

### What syncs

1. Every thing, entry and photo record, deleted ones only wiped once
   their **Undo** is over, and the stream of every shown photo. New photos
   do not go: they have no record.
2. A sealed record holds the record as a backup does, in data version 1; a
   photo's also holds its stream's length and SHA-256. An entry at its
   limits takes about 8,500 bytes, far inside 524,288. Its length gives
   away the length of the title and the note together, and a thing's that
   of its name. The cost and the next one have a fixed length, so the
   length says nothing about them
   ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1).
3. The later edit of a record wins as a whole. **Log it** edits the old
   entry. If the old entry was also edited on another phone that had not
   seen this, and that edit is later, it wins with its next one, which
   then shows and reminds again until it is removed or logged.
4. Records may arrive in any order. An entry whose thing has not come yet,
   or is deleted, shows in Other, and goes to its thing when the thing
   comes. So a thing deleted on one phone while an entry is added to it on
   another leaves that entry in Other on every phone.
5. A photo whose entry is not here, or is deleted, shows nowhere, and is
   not fetched until the entry is here. Once an entry is deleted and
   wiped, each of its photos that is older is deleted and wiped with the
   entry's `updatedAt`
   ([ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
6. Streams are fetched only within 2 GB, counted as in Meals.
7. The screens show what came at once. A save of a form open meanwhile
   writes only what changed in it.

### Every phone reminds

As in [Tasks](../tasks/spec.md#every-phone-reminds). **Remind me
tomorrow** on one phone does nothing on another. **Log it** changes the
old entry, so once another phone takes it, its notification there goes
too. Once a page of a fetch is written, the phone-only values follow what
it brought:

| What came for an entry | What follows on this phone |
|---|---|
| It is new here with a next one, or comes back after a delete with one | It counts from now: its mark is the current minute, with no snooze. |
| A new next one, or a new day or time of it | The mark is now, the snooze ends, and its notification goes. |
| Its next one is gone, or it is deleted | Its notification, snooze and values go. |
| Anything else, or a version that loses | Nothing. |

The step runs, counts "now", and leaves alone an entry changed here
meanwhile, as Tasks' points 1, 2 and 4 say, with the day and the time of
the next one and the delete as what it compares. A thing has no
phone-only values, so nothing follows a thing.

### Settings, pokes and the courier provider

1. Settings gets the section **Sync** of `core/sync-client`, between
   Backup and Security: "Install the Sync app to sync Repairs.", and
   "Files wait for Wi-Fi." as in [Notes](../notes/spec.md#settings-1).
2. While sync is on, Repairs pokes the Sync app after each write of its
   own that changed a record: a Save of the form or of a thing's name, a
   delete, **Undo**, a wipe, a restore, a sweep that wrote, and the end of
   the file key move. Also when sync is turned on. **Remind me tomorrow**,
   the handler, and a photo added to an open form change no record, so
   they poke nothing. What sync writes is not poked.
3. The courier provider is as [Water's](../water/spec.md#the-courier-provider),
   authority `app.shkriuss.repairs.courier`. Fetched streams move into
   `photos/` as in [Notes](../notes/spec.md#streams).

### If something goes wrong

As in [Notes](../notes/spec.md#if-something-goes-wrong), and: if
Repairs stops between a page and the step after it, the step no longer
knows what came. The phone-only values count only for their reminder
number, which holds the whole next one. So an entry that came with
another next one gets the current minute as its mark when Repairs next
sets its alarms, or one minute earlier at its next start, and one that
lost its next one or was deleted loses its values. The review removes the
notifications that no longer fit.

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.POST_NOTIFICATIONS` | `core/notify` | To show reminders. The user allows it or not. |
| `android.permission.USE_EXACT_ALARM` | `core/notify` | To remind at the exact minute ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md)) |
| `android.permission.RECEIVE_BOOT_COMPLETED` | `core/notify` | To set the alarms again after a restart |
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no camera, no network (hard rule 4), no storage.
   Photos come in through the system camera and the photo picker, and
   leave through "create document".
2. The manifest rules of Water: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
   and the receiver of `androidx.profileinstaller` removed, Android's own
   backup and device transfer off.
3. Exported: `RepairsActivity`, the handover screen and status provider of
   `core/security`, authority `app.shkriuss.repairs.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)), and the
   courier provider, which answers only the Sync app. `<queries>` names
   the Sync app's two courier authorities, and nothing for the camera, as
   in Meals.
4. Not exported: the camera provider, with `grantUriPermissions`, the
   three receivers of `core/notify`, and the screen-off receiver of the
   app lock, registered at runtime.
5. The app lock screen has "Show the text in notifications", as in Water.

## TalkBack

As in Water, Tasks and Meals, and:

1. A thing row is one item: "Car, 12 entries, next: oil change on Friday
   24 December 2027", or "overdue: oil change since Saturday 12 December".
2. An entry row is one item: "Oil change, service, Thursday 24 December,
   180.00 Georgian laris, 2 photos, next on Friday 24 December 2027". Its
   action: "Edit". Its photo has no label.
3. A row of Next is one item: "Oil change, Car, Friday 24 December 2027 at
   09:00", with "overdue" after it under Overdue.
4. The total is one item: "Total, 540.50 Georgian laris, 40.00 US
   dollars". Amounts are read as in
   [Budget](../budget/spec.md#talkback), points 1 and 7.
5. Overdue, To come, Photos and Next one are headings. "Overdue" is text,
   never colour alone.
6. In the form: "Remove photo 1" for a photo, and "Remove the next one"
   for the next one. The day and the time of the next one read "Next day"
   and "Next time" before their value, so they are not taken for the
   entry's date. The chips read their names and whether they are chosen.
7. Errors under a field, the line of a failed save, "Adding a photo" and
   the snackbars, with **Undo**, are announced. The notification button
   has only its visible text.

## Changes to shared modules

Code that two apps need is in `core`, since features never depend on
each other. Both modules that Repairs shares with other apps exist
already:

1. `core/money`, with the table of currencies, the typing and showing of
   amounts, the names of currencies and the currency dialog.
2. `core/photos`, with the making of the stored photo, the photos of an
   open form until its Save writes them, with their part of the form, the
   folder of streams, the capture files and the camera provider, the photo
   picker, the reading and the states of a photo, the file key move,
   **Save a copy** and the photo view. The most photos, the 2 GB and the
   words are given by the app. The `photo` table stays in each app: Room
   needs it in the app's database.

| Module | Change |
|---|---|
| The APK rules check | Repairs' allow list of the five permissions, with the owner's sentence, in the part that builds the app |

`core/notify` and `core/design` lack nothing this page needs: a button
carries a whole number, and the row with an image, the snackbar on a
sheet and `ShkProgressCircle` exist.

## Out of scope for version 1

- Mileage, hours of use, and a next one that comes by them. A note can
  hold them.
- A next one that repeats by itself, an interval kept with a thing,
  several next ones on one entry, words of its own for a next one, a day
  without a reminder, another length of the snooze.
- Details of a thing: a photo, when it was bought, a warranty, a serial
  number, a category. Archived things.
- Parts and labour apart, the workshop as a field, a budget, charts,
  totals for a year, a total in one currency.
- Search, filters, tags, an order by hand.
- PDF files and other documents, the original photo, editing a photo,
  swiping between photos, sharing, taking shares, export.
- Reminders before the first unlock after a restart
  ([ADR 0010](../../adr/0010-exact-alarms-and-reminder-storage.md),
  point 5).
- Widgets, tiles, shortcuts, Wear OS, Georgian, "restore as it was".

## Decided by the owner

The app: a log of repairs and services of your things, with cost, photos
and a reminder for the next one. Its rule: photos as encrypted files, no
camera permission, the system camera or picker. The owner asked this page
to give every value its limits, and to say what happens when Repairs
stops between two writes, when a write fails, when a press comes twice or
late, and when the clock or the time zone changes
([When things go wrong](#when-things-go-wrong)). And four answers:

1. **Things, each with a log.** A thing is only a name. Each repair or
   service is an entry of that thing. Not a thing with details, and not
   one list with the thing typed into each entry.
2. **The next one is on each entry**, with its reminder, by date and not
   by mileage. So one thing can wait for several at once. Logging the next
   one from it fills in the form and ends the old reminder
   ([The next one](#the-next-one)). Not one for each thing, and not a plan
   with an interval.
3. **Each entry has its own currency**, as in Budget. The cost is
   optional, a thing shows its total for each currency, and nothing is
   converted. Budget's code for money moves into a shared module
   ([Money](#money)).
4. **Photos as in Meals**, at most 2,048 pixels on the long side, without
   place, time or camera details. Meals' code for photos moves into a
   shared module, not copied
   ([Changes to shared modules](#changes-to-shared-modules)).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. **Delete thing** deletes its entries and their photos, after a
   question, with **Undo**, as Tasks does with a list. Budget keeps the
   entries of a deleted category instead.
2. A deleted thing, entry or photo is wiped when its **Undo** ends, as in
   Notes, Budget and Meals.
   [ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)
   leaves this to each app.
3. The fixed group **Other**, for entries of no thing. It also takes what
   sync leaves without a thing.
4. Three destinations, with Things first. The form is a bottom sheet at
   every width.
5. A next one always reminds, once. It has a day and a time, starts one
   year after the entry's date at 09:00, and has no words of its own.
6. **Log it** copies the thing, the kind, the words and the currency, but
   no cost, note, photo or next one.
7. The one button **Remind me tomorrow**, in place of **Snooze 10 min**.
   No **Done**. The channel starts at Normal, not Urgent: a service is
   rarely due to the minute.
8. A kind, repair or service, is only shown. Nothing depends on it.
9. An entry has a day and no time, and the day may not be later than
   today. A next one is not an entry of the future.
10. The form of a new entry, and of an entry with no cost, starts in the
    currency of the entry with a cost that was made last. So Repairs has
    no settings record.
11. Limits: 200 things, 20,000 entries, a name of 60 characters, what was
    done of 100, a note of 2,000, 8 photos an entry, 2 GB, and a cost of 1
    to 999,999,999,999 minor units.
12. An entry that sync brings back after a delete counts from then, and
    the step after a page follows an entry as Tasks' assumptions 13 to 15
    say for a task.
13. What is in `core/photos`, and its name.
14. The words of every screen, dialog and notification.
15. A fixed binary content. The type names are the table names.

## Open

1. **One ID in two record types**, as Tasks' open item 6
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
2. **Backups made before a wipe** still hold the deleted entries and
   photos. The user guide says so, as Notes' does.
3. **A logged next one that comes back**, when the old entry was edited
   later on another phone ([What syncs](#what-syncs), point 3).
4. **Small print.** At 2,048 pixels, a photo of a whole A4 page has about
   175 dots per inch. Very small print, or a long receipt in one photo,
   may not be readable. Take such a page in parts, or keep the original.
   The user guide says so.
5. **Photos lost when Android stops Repairs** while the form or the camera
   is open, **which camera apps work**, **the speed of rows with photos**,
   **wide colours**, and **a damaged stream of the right length**, as
   [Meals' open items](../meals/spec.md#open) 3 to 7.
6. **Speed of a large delete.** A thing with thousands of entries is
   deleted, brought back and wiped in one transaction each. It is not
   measured.
7. **Many missed reminders at once**, **"local only" for a watch** and
   **how TalkBack reads the button**, as
   [Reminders' open items](../reminders/spec.md#open) 5, 1 and 2.
