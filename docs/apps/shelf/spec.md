# Shelf: specification

What Shelf does, screen by screen, what it stores, how it takes and
keeps photos, what happens when something goes wrong, and what goes
into its backup. Where Water, Tasks, Notes, Budget or Meals already
decided a part, this page links to
[Water's specification](../water/spec.md),
[Tasks' specification](../tasks/spec.md),
[Notes' specification](../notes/spec.md),
[Budget's specification](../budget/spec.md) or
[Meals' specification](../meals/spec.md) and says only what differs.
Shelf keeps its photos exactly as Meals does, with the same code. If
this page is wrong, or silent on something that is not small, the fix
is a change to this page first, agreed with the owner.

- Package `app.shkriuss.shelf`. App name in keys and backups: `shelf`.
  Modules `android/feature/shelf` and `android/app/shelf`.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Shelf is for

Shelf keeps a list of the things you own and where each one is, with
photos if you want them, and finds them again with search. It keeps
everything on your phone, with no account and no network, and encrypts
every photo.

## At a glance

| Part | Choice |
|---|---|
| Screens | Items with search, Places with one place open, Settings; the item form and the photo view |
| Stored | Places, items and the records of their photos, in three tables, `place`, `item` and `photo`. Each photo in a file of its own, encrypted with its own key. |
| An item | A name, and if you want, a place, the exact spot in it, how many you have, a note and up to 4 photos |
| Places | A flat list that you make. A place is not inside another place. |
| No place | A fixed group for items in no place. Not a record. |
| Photos | From the system camera or Android's photo picker, stored as in Meals: a JPEG at most 2,048 pixels on its long side, with no place, time or camera details. At most 2 GB in all. |
| Leaving Shelf | **Save a copy** of a photo, through the system picker. Nothing else. |
| Deleting | With **Undo**. Then the content is wiped, as in Notes. |
| Reminders | None. Shelf shows no notifications. |
| Backup | Data version 1. Three record types and the photos. A progress bar, and the screen stays on. |
| Sync | Off at first. Every place, item and photo, through the Sync app, as Meals ([Sync](#sync)) |
| Permissions | The two of `core/security`. No camera, no notifications, no network, no storage. |

## As in the other apps

| Part | What differs in Shelf |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `ShelfActivity`. Three destinations: **Items** (the start), **Places** and **Settings**. Back from an open place goes to Places. |
| [Settings screen](../water/spec.md#settings-screen) | The section [Photos](#settings), then Backup, Sync, Security and About, as in [Meals](../meals/spec.md#settings). |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Shelf": "It holds 240 items and 310 photos." Places are not named. The file: `shelf-2026-12-24.shkbackup`. A progress bar, as in [Notes](../notes/spec.md#writing). |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Shelf keeps its own list and texts, as Tasks does. |
| [The database](../water/spec.md#the-database) | `shelf.db`, version 1, the tables [`place`](#table-place), [`item`](#table-item), [`photo`](#table-photo), `change_counter` and the seven `sync_` tables of `core/sync-client` from the start ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)). No repair of record times: no version of Shelf stamped a time outside the limits. |
| [A damaged file](../water/spec.md#a-damaged-file) | As in [Meals](../meals/spec.md#as-in-water-tasks-and-notes), for `shelf.db`, with "Shelf" for "Meals" and "items" for "meals". The folder of the [streams](#photos) goes aside with it, and `shelf.db` also counts as damaged if it is empty or gone while a stream is still on the phone. "Start empty?" says "Shelf starts with no items, no places and no photos". |
| [Files](../water/spec.md#files) | Replaced by [Photos](#photos). Shelf stores files, so it never finishes a pending file key move at once. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Shelf shows no notifications. |
| [Permissions](../water/spec.md#permissions) | See [Permissions](#permissions). |

## Words used on this page

- **Item.** One thing you own, or several of the same kind, with its
  name. A **shown** item is not deleted.
- **Place.** A name you make for where things are, such as "Storage
  room". **No place** holds the items that name no place, or a place
  that is deleted or not stored. It is not a record.
- **Spot.** A short line that says where in the place the item is, such
  as "Box 3, top shelf".
- **Photo**, **stream**, **new photo** and **capture file**, as in
  [Meals](../meals/spec.md#words-used-on-this-page), with "item" for
  "meal".
- **Wipe**, as in [Notes](../notes/spec.md#words-used-on-this-page)
  ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
  **Characters** are Unicode code points.

## Screens

### Items

1. Top bar: "Items". Under it a field, **Search items**
   ([Search](#search)).
2. Every shown item, by name in the phone's language order. Ties:
   `createdAt`, then `id`.
3. A row is a `ShkListItem`. At its start, the item's first photo, in
   [photo order](#table-photo), decoded at the size of the row; with no
   photo, or one that cannot be shown, no image. The title is the name.
   Under it, where the item is and how many there are: "Storage room ·
   Box 3, top shelf · 3 pieces". Parts that are empty are left out. The
   number shows only from 2. An item in no place says "No place", and
   its spot after it if it has one. The note does not show. A tap opens
   [the form](#the-item-form).
4. With no item: `ShkEmptyState`, "No items yet", "Tap Add an item to
   add one."
5. A floating button, **Add an item**: the form, in No place. At 10,000
   shown items, the snackbar "Shelf keeps 10,000 items. Delete some to
   add more."
6. One list at every width. The form opens over it.

### Search

1. What you type filters the list, 300 ms after you stop. An item
   matches when its name, its spot, its note or the name of its place
   holds what you typed. Case is ignored as in
   [Notes](../notes/spec.md#search), point 1, and nothing else is
   folded. "No place" is not a name, so it matches nothing.
2. The field is one line: a pasted line break becomes a space. Spaces
   at both ends do not count. A field with only spaces is empty, and
   the list is whole.
3. The rows keep their order and their words, so each still says where
   the item is. When only the note matches, the line under the name
   ends with "In the note": "Storage room · Box 3, top shelf · In the
   note".
4. With no match: "No items match “drill”.", announced by TalkBack.
5. Back with text in the field clears it. The field asks the keyboard
   not to learn. Nothing of a search is stored.
6. A save, a delete, a restore or sync changes the result at once, with
   the text as it is.

### Places

1. Top bar: "Places". Each shown place by name, in the phone's language
   order. Ties: `createdAt`, then `id`. Then **No place**, if a shown
   item is in it. A row has the name, and at its end the number of its
   shown items: "12 items", "1 item" or "No items".
2. With no place, and no item in No place: `ShkEmptyState`, "No places
   yet", "Tap New place to make one."
3. A floating button, **New place**: [the place dialog](#the-place-dialog).
4. A tap opens [the place](#a-place): under 840dp in place, with Back.
   From 840dp, `ShkListDetailScaffold`: the places, 360dp wide, and the
   open place beside them, or "Choose a place."

### A place

1. Top bar: the place's name, or "No place". A menu with **Rename** and
   **Delete place**, except on No place.
2. Its shown items, in the order and with the rows of
   [Items](#items), but the line under the name leaves out the place:
   "Box 3, top shelf · 3 pieces". With neither, no line.
3. With none: "No items in this place."
4. A floating button, **Add an item**: the form, in this place. The
   limit of 10,000 is as on Items.
5. **Rename** opens the place dialog with the name.
6. **Delete place** asks "Delete the place Storage room?", with "Its 12
   items stay, under No place.", "Its 1 item stays, under No place." or
   "It has no items.", and **Delete** and **Cancel**. The count is of
   the shown items that name the place. It deletes the place only. Its
   items are not changed ([Table `item`](#table-item), point 2). The
   place closes, with the snackbar "Place deleted" and **Undo**.
7. If the place is deleted elsewhere while it is open, as by a restore
   or sync, it closes. No place stays open when its last item goes.

### The place dialog

"New place" or "Rename place":

1. **Name**: one line. It asks the keyboard not to learn what is typed.
2. **Save** and **Cancel**.

A name has 1 to 60 characters, without spaces at either end. Line breaks
and control characters become spaces. "Enter a name." or "A name has at
most 60 characters." At most 500 shown places: "Shelf keeps 500 places.
Delete one to add another.", under the field. Two places may have the
same name. Save of a name that did not change writes nothing. If the
place is deleted elsewhere while **Rename** is open, the dialog closes.

### The item form

A bottom sheet at every width, "New item" or "Edit item":

1. **Name**: one line. The keyboard does not open by itself, so a photo
   can come first.
2. **Place**: the name, or "No place". A tap opens a dialog, "Place",
   with No place and each shown place, by name, as a `ShkRadioGroup`. A
   tap on one chooses it and closes the dialog. Its buttons are **New
   place**, which opens the place dialog and chooses the new place once
   it is saved, and **Cancel**. A place made there stays, also when the
   form is cancelled.
3. **Exact spot**: one line, optional. Under it "Such as Box 3, top
   shelf"; an error takes the place of these words. Choosing another
   place keeps the spot as it is typed.
4. **How many**: a number, with the number keyboard. 1 for a new item.
5. **Photos**, with **Take a photo** and **Choose photos**, as point 4
   of [Meals' form](../meals/spec.md#the-meal-form): a heading, squares
   of 96dp with a **Remove** button of 48dp, at most 4, one made at a
   time.
6. **Note**: as many lines as it needs, optional.
7. **Save** and **Cancel**, and **Delete** when editing. The name, the
   spot and the note ask the keyboard not to learn what is typed.

Rules:

1. A name has 1 to 100 characters and a spot 0 to 100, on one line:
   line breaks and control characters become spaces. A note has 0 to
   1,000 characters: `\r\n` and `\r` become `\n`, other control
   characters go. Spaces, and in a note line breaks, at both ends go at
   Save. "Enter a name.", "A name has at most 100 characters.", "A spot
   has at most 100 characters." and "A note has at most 1,000
   characters."
2. How many is a whole number from 1 to 9,999, typed in the digits 0 to
   9, with no grouping, sign or other character. Anything else, also an
   empty field, says "Enter a number from 1 to 9,999." Spaces at both
   ends go. Zeros in front count for nothing: "03" is 3.
3. A wrong field shows its words under it, and Save does nothing. Save
   is off while a photo is being made. Save of an edited item with no
   change writes nothing. A new item shows the snackbar "Item added".
   At 10,000 shown items at that moment, as when sync brought some
   while the form was open, Save of a new item writes nothing, and the
   form says above its buttons: "Shelf keeps 10,000 items. Delete some
   to add more."
4. A save writes only what changed in the form, in one transaction. The
   name, the number and the note count each on its own. The place and
   the spot count as one field: if either differs from what the form
   opened with, Save writes both, as the form holds them. So Save never
   joins a spot to a place that the form did not show with it.
5. The form holds the item's `placeId` as it is stored, also when it
   names a place that is deleted or not stored and the form shows No
   place. Only choosing in the dialog changes it, No place too. So a new
   spot alone does not cut the item from a place that comes back. If
   the chosen place is deleted elsewhere while the form is open, Save
   still names it, and the item shows under No place.
6. Photos are written with the save as in
   [Meals](../meals/spec.md#the-meal-form), rule 4: new ones created,
   each with its `position` and the item's very `updatedAt`, removed
   ones marked deleted, the item's `photoChanges` raised. Right after
   it, the removed photos are wiped and their streams removed.
7. **Cancel**, Back, a swipe down and a tap outside are as in
   [Meals](../meals/spec.md#the-meal-form), rule 5: **Cancel** writes
   nothing and drops the new photos; the others ask "Discard your
   changes?" when something changed.
8. **Delete** closes the form, with the snackbar "Item deleted" and
   **Undo**. The new photos' streams go at once.
9. If the item is deleted elsewhere, the form closes, and its new
   photos' streams go. A photo that sync adds or deletes while the form
   is open shows or goes at once. The other fields keep what the form
   shows.

### The photo view

As [Meals' photo view](../meals/spec.md#the-photo-view): over the form,
"Photo 2 of 3", zoom from 1× to 5×, and a menu with **Save a copy**.

### Settings

As in Meals, with the section **Photos**: one line that is not a button,
"310 photos, 160 MB of 2 GB", or "No photos", for the shown photos.
Shelf has no settings of its own.

## Photos

Shelf takes, makes, keeps, shows, wipes and moves photos as
[Meals](../meals/spec.md#photos), with the code of
[`core/photos`](#changes-to-shared-modules). Each part of Meals' section
holds, with "Shelf" for "Meals" and "item" for "meal", and with this:

| Part | In Shelf |
|---|---|
| [Taking a photo](../meals/spec.md#taking-a-photo) | The camera provider has the authority `app.shkriuss.shelf.camera`. The capture file is `camera/capture.jpg` in Shelf's no-backup files folder. |
| [Choosing photos](../meals/spec.md#choosing-photos) | "An item holds at most 4 photos. 2 photos were not added." and "Shelf keeps 2 GB of photos. Delete some to add more." |
| [Making the stored photo](../meals/spec.md#making-the-stored-photo) | "Shelf cannot read this photo." The JPEG and its limits are the same. The streams are in `photos/` in Shelf's no-backup files folder. |
| [Saving a copy](../meals/spec.md#saving-a-copy) | The suggested name: `shelf-Folding chair-2.jpg`. The item's name as the form shows it, its first 40 characters, with each control character and each of `" * / : < > ? \ \|` as `_`, and the photo's number, as in "Photo 2 of 3". With no name typed: `shelf-2.jpg`. The start `shelf-` keeps a name with a dot in front from making a hidden file. |
| [Photos that cannot be opened](../meals/spec.md#photos-that-cannot-be-opened) | "Shelf cannot open its photos now. Open Recovery key in Settings." The other states have the same words. |
| [The file key move](../meals/spec.md#before-the-recovery-key-the-file-key-move) | The words for a refused backup name Shelf. |

### Deleting and the wipe

As in [Meals](../meals/spec.md#deleting-and-the-wipe), and for places:

1. **Delete** marks the item and its shown photos deleted, in one
   transaction. **Undo** brings both back.
2. **Delete place** marks only the place deleted. **Undo** brings it
   back, and with it every item that still names it.
3. When the **Undo** ends, as in Notes, Shelf wipes the records of that
   action that are still deleted, in one transaction, then removes the
   streams of those photos.
4. At every start, before a backup and after a restore, Shelf sweeps as
   Meals does: it wipes every deleted place, item and photo not wiped
   yet, but those of an open **Undo**; deletes and wipes with its item's
   time each photo of a deleted and wiped item that is older than the
   item
   ([ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md));
   and removes every stream that no unwiped photo names, but those of
   the new photos of an open form.
5. Shelf never writes an item because its place is deleted or missing
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 10).

## Data

### Table `place`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | The place's name | 1 to 60 characters, one line, no space at either end, no control character |

### Table `item`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | What the item is | 1 to 100 characters, one line, no space at either end, no control character |
| `placeId` | `TEXT NOT NULL` | The `id` of its place, or `""` for none | `""`, or 36 characters, lower case, a version 4 UUID |
| `spot` | `TEXT NOT NULL` | Where in the place it is | 0 to 100 characters, one line, no space at either end, no control character |
| `pieces` | `INTEGER NOT NULL` | How many there are | 1 to 9,999 |
| `note` | `TEXT NOT NULL` | The note | 0 to 1,000 characters. No control character but `\n`. No space or line break at either end. |
| `photoChanges` | `INTEGER NOT NULL` | How many times a photo of the item was added, removed or brought back | 0 to 2,147,483,647 |

1. Index on `placeId`, for a place's items and its count.
2. An item whose `placeId` names a place that is deleted or not stored
   shows under No place, and its form shows No place. Its `placeId`
   stays as it is, so the item goes back if the place comes back. Only
   **Delete place**, a restore, [sync](#sync), or a save of a form
   whose place was deleted meanwhile can make such an item.
3. An item with no place can have a spot.
4. `photoChanges` works as in
   [Meals](../meals/spec.md#table-meal), point 3: each Save that adds or
   removes photos raises it by one, so the item's `updatedAt` moves with
   its photos. After 2,147,483,647 it goes back to 0.

### Table `photo`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `itemId` | `TEXT NOT NULL` | The `id` of its item | 36 characters, lower case, a version 4 UUID |
| `position` | `INTEGER NOT NULL` | Its position among the new photos of its Save, in the order they were made, from 0 | 0 to 3 |
| `size` | `INTEGER NOT NULL` | The JPEG's length in bytes, before encryption | 1 to 10,000,000 |
| `wrappedKey` | `BLOB NOT NULL` | Its file key, wrapped (blob kind 4 of [crypto-design.md](../../security/crypto-design.md#kind-4-wrapped-file-key)) | 50 to 1,024 bytes, starting with `53 48 4B 01 04` |

Index on `itemId`. The points of
[Meals' table `photo`](../meals/spec.md#table-photo) hold: a photo is
never edited, the length of its stream follows its `size`, and **photo
order** is by `createdAt`, then `position`, then `id`.

### The wiped form

| Table | Wiped content |
|---|---|
| `place` | `name` `""` |
| `item` | `name` `""`, `placeId` `""`, `spot` `""`, `pieces` 0, `note` `""`, `photoChanges` 0 |
| `photo` | `itemId` kept, `position` 0, `size` 0, `wrappedKey` empty |

1. Each wiped form is outside its table's limits: an empty name, or a
   photo of 0 bytes. So a record that is not deleted is never in it.
2. A deleted record holds content within the limits above, or exactly
   the wiped form. One that is partly wiped is refused.
3. The wipe keeps the four record fields, `updatedAt` too, and gives a
   new change number.

### On this phone only

As in [Meals](../meals/spec.md#on-this-phone-only), in Shelf's own
folders: `photos/`, `camera/capture.jpg`, which is not encrypted,
`shk-sync-fetch/`, and the seven `sync_` tables in `shelf.db`. Shelf has
no preferences file of its own.

## Limits, defaults and units

| What | Limit or default |
|---|---|
| Items | At most 10,000 shown items made in Shelf |
| Places | At most 500 shown places made in Shelf. None at the start. |
| Photos per item | At most 4 |
| An image to add, a stored photo | As in [Meals](../meals/spec.md#limits-defaults-and-units) |
| All photos | At most 2 GB: 2,000,000,000 bytes, of shown and new photos |
| How many of a new item | 1 |
| Place of a new item | No place from Items; the open place from a place |

1. A count is not a limit of a value. A restore or sync can bring more
   items, more places, more photos in an item, or more than 2 GB. The
   counts stop only **Add an item**, **New place** and adding a photo.
   **Undo** always brings back what its delete took.
2. Units: sizes in bytes, shown as Android shows them, in steps of
   1,000: "160 MB". How many is a plain number with no unit, shown in
   the phone's number format: "1,200 pieces".

## Reminders

None. Shelf uses no alarm and shows no notification.

## When things go wrong

### Every stored value has limits

Every column above has its limits, also the rules that join two values:
a photo's stream length follows its `size`, and a deleted record holds
its content or exactly its wiped form. In a backup, each photo's
`itemId` names an item of the backup. An item may name a place that is
not there ([Table `item`](#table-item), point 2). Shelf never writes a
value outside the limits. A restore refuses a record with any value
outside them, and rolls back ([Backup contents](#backup-contents)).

### Stopped between two writes

The database is the truth. A stream is written before its record and
removed after its record is wiped, so a stop leaves at most a stream
that no record names, and the next start removes it.

| Action | Writes, in order | If Shelf stops in between |
|---|---|---|
| Add a photo | The capture file (camera only); the part; the rename | Not added. The next start removes what is left. A form that Android brings back has its fields, but no new photo, as in [Meals](../meals/spec.md#stopped-between-two-writes): "Shelf was stopped, so the new photos were not kept. Add them again." |
| Save an item | One transaction; then the wipe of removed photos, their streams, the checkpoint | After the transaction it is saved. The next start does the rest. |
| **New place** from the form, then Save | One transaction each | The place is saved. The item is not, until its own Save. |
| **New place**, **Rename** | One transaction | Done. |
| **Delete**, **Delete place**, **Undo** | One transaction | Done. After a delete, **Undo** is gone, and the next start wipes. |
| The wipe | One transaction; the streams; the checkpoint | The next start removes the streams and checkpoints. |
| The file key move | One transaction per photo | The next start goes on. |
| Save a copy | The document only | A copy cut short stays where you chose. |
| A restore | One transaction; the streams move in; the sweep | A photo whose stream did not move shows "Not on this phone". Restoring the same backup again brings it. |

### A write fails

| What fails | What follows |
|---|---|
| Saving the form | Nothing changes. The form stays with what was typed and its new photos, and says above its buttons: "Could not save the item. Try again." |
| Saving the place dialog | Nothing changes. The dialog stays open with the name, and says under the field: "Could not save the place. Try again." |
| Making the capture file, adding a photo | As in [Meals](../meals/spec.md#a-write-fails): "Could not start the camera. The phone may be full." and "Could not add the photo. The phone may be full." |
| **Delete**, **Delete place**, **Undo** | Nothing changes: "Could not change your items. Try again." A failed **Undo** keeps its **Undo**, as in Notes. |
| The wipe, removing a stream or the capture file, the checkpoint | Tried again at the next start. Before a backup, the backup stops. A capture file that cannot be deleted was cut to zero first. |
| Reading a stream | The photo's [state](#photos). |
| Writing a copy | As in [Notes](../notes/spec.md#a-write-fails): the document is never deleted. |
| Reading the database for a screen | `ShkErrorState`: "Could not open your items." |
| A backup or a restore | As in Meals. A restore rolls back. A photo not moved in: "Some photos could not be moved in. Restore the same backup again to bring them." |

### A press twice or late

| Press | What follows |
|---|---|
| **Add an item**, **New place**, **Save**, **Delete**, a dialog's button, twice | One press at a time: one form or dialog, one save, one delete. |
| **Take a photo**, **Choose photos**, **Save a copy** twice | One camera or picker, and both are off until its photos are made. One copy at a time. |
| **Remove** on a photo twice, **Undo** twice | Once. |
| **Undo** after the records changed again | As in [Tasks](../tasks/spec.md#a-press-twice-or-late): only on its records whose change number is still the one the delete gave them. An item edited or moved after **Delete place** does not stop the **Undo** of the place, and keeps its edit. |
| A photo made after its form closed, or its item was deleted | Not added. Its stream is deleted. |
| **Save** in the form after its place was deleted | The item is saved, and shows under No place ([The item form](#the-item-form), rule 5). |
| A tap on an item or a place deleted in that moment | Nothing opens. The row goes. |

### The clock or the time zone changes

Shelf keeps no day and no time of its own, so no screen of items or
places changes with the clock, the date, the time zone or midnight.

| Change | What follows |
|---|---|
| Another time zone, summer time | Nothing: record times are in UTC. The dates of a backup, of sync and of a damaged file show in the new zone. |
| The clock is set back | `updatedAt` still moves forward for each record. A new item with the name of an older one can stand before it. A photo added then still comes after the item's older photos: it takes the item's `updatedAt`, which only moves forward. |
| The clock is set forward | Nothing shows it. Once the clock is right again, the next edit of a record still moves its `updatedAt` past the last one. |
| An edit made under a clock far behind | A restore keeps the newest edit by `updatedAt`, so it can lose to an older one, as in every app. Sync does not run while the clock is more than 5 minutes off ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules), point 12). |
| The clock before 1970 or after 9999 | Record times are held to their limits ([data.md](../../architecture/data.md#record-fields)). |

## The recovery key

As in [Meals](../meals/spec.md#the-recovery-key): only a backup, a
restore, the app lock or sync needs it. Photos use the random key until
then, and the file key move follows the setup.

## Backup contents

Shelf follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).
Three types, named after their tables. The record fields travel in the
container. Deleted records are there only wiped. Numbers are
big-endian. Each stream is a File entry under its photo's `id`, byte
for byte; its key is only in the record, wrapped.

`place`, 2 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 2 | n, the name's length in bytes, unsigned, 1 to 240, or 0 when wiped |
| 2 | n | The name, in UTF-8 |

`item`, 28 + n + s + m bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `placeId`: the 16 bytes of the place's ID, as the [container writes an ID](../../architecture/backup-format.md#record), or 16 zero bytes for none |
| 16 | 2 | `pieces`, unsigned, 1 to 9,999, or 0 when wiped |
| 18 | 4 | `photoChanges`, int32 |
| 22 | 2 | n, the name's length in bytes, unsigned, 1 to 400, or 0 when wiped |
| 24 | n | The name, in UTF-8 |
| 24 + n | 2 | s, the spot's length in bytes, unsigned, 0 to 400 |
| 26 + n | s | The spot, in UTF-8 |
| 26 + n + s | 2 | m, the note's length in bytes, unsigned, 0 to 4,000 |
| 28 + n + s | m | The note, in UTF-8 |

`photo`, 23 + k bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `itemId` |
| 16 | 1 | `position`, `00` to `03` |
| 17 | 4 | `size`, int32 |
| 21 | 2 | k, the wrapped key's length, unsigned, 0 to 1,024 |
| 23 | k | `wrappedKey`, exactly as in the row |

The place "Storage room" with the ID
`6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b`. In it the item "Folding chair",
spot "Box 3, top shelf", 2 pieces, note "Lent to Nino", one photo added.
Then its photo of 512,000 bytes (the wrapped key, 173 bytes, cut short):

```text
000c 53746f7261676520726f6f6d
6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 0002 00000001 000d 466f6c64696e67206368616972 0010 426f7820332c20746f70207368656c66 000c 4c656e7420746f204e696e6f
7c9e6679742540de944be07fc1f90ae7 00 0007d000 00ad 53484b010401…
```

Wiped: `0000`, then
`00000000000000000000000000000000 0000 00000000 0000 0000 0000`, then
`7c9e6679742540de944be07fc1f90ae7 00 00000000 0000`.

1. Writing is as in [Meals](../meals/spec.md#backup-contents), point 1:
   the wipe first, and if it fails, no backup: "Shelf could not finish
   deleting some items first. Try again." A photo whose stream is not on
   the phone, or has the wrong length, goes in without its stream, and
   is counted: "2 photos are not on this phone or are damaged, and are
   not in this backup." A photo whose item is not on this phone is left
   out, record and stream. An item whose place is not on this phone goes
   in as it is stored. New photos have no record and are not in it.
2. The restore takes the records in one transaction, through
   `RecordWriter.takeFromBackup`. It rolls back at any of these:
   - another type name, or a length other than its fields give;
   - a name, spot or note that is not UTF-8;
   - any value outside the limits of [the tables](#data), except in a
     deleted record that is exactly in its
     [wiped form](#the-wiped-form). These include a `placeId` that is
     neither zero nor a version 4 UUID, and an `itemId` that is not a
     version 4 UUID;
   - a record in the wiped form that is not deleted, or a deleted one
     that is partly wiped;
   - a record ID that is not a version 4 UUID, which `takeFromBackup`
     does not check, or an ID that is there twice in one type;
   - a record time outside its limits
     ([data.md](../../architecture/data.md#records-from-a-backup));
   - a `photo` whose `itemId` is not an `item` of the backup, deleted or
     not;
   - a File entry whose ID is not a `photo` of the backup, is a wiped
     one's, comes twice, or whose length is not that of a stream of its
     `size`.
3. Then the streams move in and Shelf sweeps, as in
   [Notes](../notes/spec.md#after-a-restore). The screens show the
   restored records at once. A form, dialog or open place whose record
   the restore deleted closes.
4. An item with a name of 10 bytes, a spot of 10 and a note of 20 takes
   39 + 4 + 68 = 111 bytes. A photo's record takes about 240, and its
   File entry 25 bytes and the stream: the JPEG, 45, and 16 for each
   segment. 2 GB of photos make a backup of about 2 GB.

## Sync

Shelf syncs through the Sync app as [Meals does](../meals/spec.md#sync),
with "item" for "meal". Each part of Meals' section holds, also what it
takes from Notes, except what this section says. Sync is off at first.

1. Every place, item and photo record goes, deleted ones only wiped once
   their **Undo** is over, and the stream of every photo that is not
   deleted. New photos do not go: they have no record.
2. A sealed record holds the record as a backup does, in data version 1;
   a photo's also holds its stream's length and SHA-256. An item at its
   limits takes about 4,900 bytes, far inside 524,288. Its length gives
   away the lengths of the name, the spot and the note together, and a
   place's the length of its name
   ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1).
3. The later edit of a record wins as a whole. An item moved on one
   phone and renamed on another at the same time keeps one of the two
   edits.
4. Records may arrive in any order. An item whose place has not come, or
   is deleted, shows under No place, and goes to its place when the
   place comes. Shelf never changes an item because its place is
   deleted. So a place deleted on one phone while an item is put into it
   on another leaves that item under No place on every phone.
5. A photo whose item is not here, or is deleted, shows nowhere, and is
   not fetched until the item is. Once an item is deleted and wiped,
   each of its photos that is older is deleted and wiped with the item's
   `updatedAt`.
6. Streams are fetched only within 2 GB, counted as in Meals. A photo
   past it shows "Not on this phone".
7. Items, a search, Places, an open place and the photos of an open form
   show what came at once. A save of a form open meanwhile writes only
   what changed in it ([The item form](#the-item-form), rule 4).
8. Settings gets the section **Sync** of `core/sync-client`, between
   Backup and Security: "Install the Sync app to sync Shelf.", and
   "Files wait for Wi-Fi." as in [Notes](../notes/spec.md#settings-1).
9. Pokes: after each write of its own: a Save, **New place**,
   **Rename**, **Delete**, **Delete place**, **Undo**, a wipe, a
   restore, a sweep that wrote, and the end of the file key move; and
   when sync is turned on. Adding a photo to the form writes no record,
   so it pokes nothing. What sync writes is not poked.
10. The courier provider is as
    [Water's](../water/spec.md#the-courier-provider), authority
    `app.shkriuss.shelf.courier`. Fetched streams move into `photos/` as
    in [Notes](../notes/spec.md#streams).

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no camera, no notifications, no alarms, no
   network (hard rule 4), no storage, no location. Photos come in
   through the system camera and the photo picker, and leave through
   "create document".
2. The manifest rules of Water: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
   and the receiver of `androidx.profileinstaller` removed, Android's
   own backup and device transfer off.
3. Exported: `ShelfActivity`, the handover screen and status provider of
   `core/security`, authority `app.shkriuss.shelf.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)), and the
   courier provider, which answers only the Sync app. `<queries>` names
   the Sync app's two courier authorities, and nothing for the camera.
4. Not exported: the camera provider, with `grantUriPermissions`. No
   intent filter but the launcher's. One receiver, the screen-off
   receiver of the app lock, registered at runtime. The app lock screen
   leaves out "Show the text in notifications", as in Notes.

## TalkBack

As in Water and Meals, and:

1. An item row is one item: "Folding chair, Storage room, Box 3, top
   shelf, 2 pieces". In a place, without the place's name. In a search
   that only the note matches, it ends with "in the note". Its action:
   "Edit". Its photo has no label.
2. A place row is one item: "Storage room, 12 items".
3. In the form, **Place** reads its name and its value: "Place, Storage
   room". The photos are as in
   [Meals](../meals/spec.md#talkback), points 4 and 5: "Photo 1 of 2",
   with "Open", and "Remove photo 1". Photos is a heading.
4. Errors under a field, the line of a failed save, "No items match" and
   the snackbars are announced, the snackbars with **Undo**.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/photos`, new | The code for photos that `feature/meals` holds moves into a shared module, before the first part of Shelf. Meals and Shelf both use it, and an app that comes later can. |
| The APK rules check | Shelf's allow list of the two permissions, with the owner's sentence, in the part that builds the app |

What `core/photos` holds, and what stays in each app:

1. It holds the camera provider and the capture file, the starts of the
   camera and the photo picker and the checks of their answers, the
   making of the stored photo, the folder of the streams, the reading
   and decoding of a photo with its states, **Save a copy**, the file
   key move, and the photo view.
2. Each app keeps its own `photo` table and every write to it, its form,
   its counts, its words, its backup and sync contents, and the
   authority of its camera provider.
3. Nothing that Meals stores or shows changes: the same folders, file
   names, streams, records, authority, words and backup. Meals' tests
   and screenshots prove it: none of them changes, but for where the
   code is.
4. It adds no permission and no dependency from outside. It is a `core`
   module, so it knows no app
   ([modules.md](../../architecture/modules.md)).
5. If the build of another app needs this code first, that build moves
   it, and Shelf uses it as it is.

The rest exists, as Meals uses it: the writes of `core/data`, the
streams of `core/sync-client`, the progress of `core/backup`,
`FileCrypto`, and
`ShkListItem`, `ShkBottomSheet` with its snackbar, `ShkProgressCircle`,
`ShkRadioGroup`, `ShkListDetailScaffold` and `ShkTextField` in
`core/design`.

## Out of scope for version 1

- Places inside places, a photo or a note of a place, an order of
  places by hand, a floor plan, a map.
- What an item cost, when you got it, its warranty, a value in all.
  Money in months is for Budget.
- Reminders, a date for something lent. A place such as "Lent to Nino",
  or the note, can say it.
- Categories, tags, colours, filters, other orders of the list.
- Moving or deleting many items at once, a copy of an item.
- Barcodes, QR codes, printed labels, looking up a product.
- The original photo, editing a photo, choosing which photo is first,
  video, swiping between photos.
- **Open with**, sharing, taking shares from other apps, export or
  import of a list.
- Widgets, tiles, shortcuts, Wear OS, Georgian, "restore as it was".

## Decided by the owner

The app: what I own and where it is, with a photo. Its rule: photos as
encrypted files, no camera permission, the system camera or picker. The
owner asked this page to give every value its limits, and to say what
happens when Shelf stops between two writes, when a write fails, when a
press comes twice or late, and when the clock or the time zone changes
([When things go wrong](#when-things-go-wrong)). And four answers:

1. **Places are a flat list** that you make. An item names one place,
   and has an optional line for the exact spot. Not places inside
   places, and not only a line of text.
2. **An item keeps** its name, place, spot and photos, a note, and how
   many there are. No date, price or warranty. No reminders, so only the
   two permissions of `core/security`.
3. **Up to 4 photos an item, shrunk as in Meals**: a JPEG at most 2,048
   pixels on its long side, without place, time or camera details, and
   2 GB in all. The original is not kept.
4. **The code for photos is shared**: it moves from Meals into
   `core/photos` before Shelf is built, and is not copied into Shelf
   ([Changes to shared modules](#changes-to-shared-modules)).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. A deleted item, photo or place is wiped when its **Undo** ends, as in
   Notes, Budget and Meals.
   [ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)
   leaves this to each app.
2. Three destinations: Items, which opens first, Places and Settings.
   A tap on an item opens its form. There is no screen that only shows
   an item.
3. **Delete place** keeps its items, under No place, as Budget's
   **Delete category**.
4. Shelf makes no places at the start. If it made them, each phone would
   make its own under sync, and they would come twice.
5. An item needs a name. Everything else is optional.
6. The place and the spot save as one field. Choosing another place
   keeps the spot as typed.
7. Items and places are sorted by name. Two of them may have the same
   name.
8. Search looks in the name, the spot, the note and the place's name,
   and does not fold accents, as in Notes.
9. Limits: 10,000 items, 500 places, a name of 1 to 100 characters, a
   place's name of 1 to 60, a spot of 0 to 100, a note of 0 to 1,000,
   and 1 to 9,999 pieces. How many cannot be 0: an item that is gone is
   deleted.
10. What Meals assumed for its photos and its form: new photos wait in
    the form until Save, a removed photo has no **Undo**, one capture
    file, no stored thumbnail, a changed form asks before it closes, and
    the keyboard does not open by itself.
11. The suggested name of a saved copy holds the start of the item's
    name.
12. No settings of its own, so no settings record.
13. The words of every screen and dialog. A fixed binary content, with
    the table names as type names.

## Open

1. **One ID in two record types**, as Tasks' open item 6
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
2. **Backups made before a wipe** still hold the deleted items, places
   and photos. The user guide says so, as Notes' does.
3. **Speed of the rows.** Each row with a photo decrypts and decodes
   about 0.5 MB, as in [Meals](../meals/spec.md#open), point 5. Items is
   one long list, so this counts more here. Scrolling thousands of items
   with photos is not measured. A stored thumbnail would change
   `core/photos`, Meals and this page.
4. **Many items that move together**, such as a box carried to another
   room, are changed one by one, unless the box is a place. Places
   inside places, or moving many items at once, would come with a later
   version. Places inside places would raise the data version.
5. **What Meals leaves open for its photos** holds here too: photos lost
   when Android stops the app while the form or the camera is open,
   which camera apps work, and wide colours
   ([Meals](../meals/spec.md#open), points 3, 4 and 6).
6. **A damaged stream of the right length**, **a new recovery key** and
   **a backup that Android stops**, as Notes' open items 7, 9 and 3.
7. **The Place dialog with many places.** It builds a row for every
   place each time it opens, and it opens at the top, where the chosen
   place can be out of view. Tasks and Budget do the same, with at most
   100 rows. 500 rows are not measured. The build settles it, for
   example with a list that builds only the rows in view. No format
   depends on it.
