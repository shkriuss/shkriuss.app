# Meals: specification

What Meals does, screen by screen, what it stores, how it takes and
keeps photos, what happens when something goes wrong, and what goes
into its backup. Where Water, Tasks or Notes already decided a part,
this page links to [Water's specification](../water/spec.md),
[Tasks' specification](../tasks/spec.md) or
[Notes' specification](../notes/spec.md) and says only what differs.
Meals keeps its photos as Notes keeps its files: each one encrypted
with its own key, wiped after a delete, and synced as a stream. If this
page is wrong, or silent on something that is not small, the fix is a
change to this page first, agreed with the owner.

- Package `app.shkriuss.meals`. App name in keys and backups: `meals`.
  Modules `android/feature/meals` and `android/app/meals`. The code for
  its photos is in `android/core/photos`.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Meals is for

Meals keeps a log of what you eat, meal by meal, with photos if you
want them, and shows each day's meals. It keeps everything on your
phone, with no account and no network, and encrypts every photo.

## At a glance

| Part | Choice |
|---|---|
| Screens | Today, History with one day open, Settings; the meal form and the photo view |
| Stored | Meals and the records of their photos, in two tables, `meal` and `photo`. Each photo in a file of its own, encrypted with its own key. |
| A meal | Breakfast, lunch, dinner or snack, a day and a time, and if you want, what you ate, a note and up to 4 photos |
| Photos | From the system camera or Android's photo picker. Stored shrunk, as a JPEG at most 2,048 pixels on its long side, with no place, time or camera details. At most 2 GB in all. |
| Leaving Meals | **Save a copy** of a photo, through the system picker. Nothing else. |
| Deleting | With **Undo**. Then the meal and its photos are wiped, as in Notes. |
| Reminders | None. Meals shows no notifications. |
| Backup | Data version 1. Two record types and the photos. A progress bar, and the screen stays on. |
| Sync | Off at first. Every meal and photo, through the Sync app, as Notes' notes and files ([Sync](#sync)) |
| Permissions | The two of `core/security`. No camera, no notifications, no network, no storage. |

## As in Water, Tasks and Notes

| Part | What differs in Meals |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `MealsActivity`. Three destinations: **Today** (the start), **History** and **Settings**. Back from an open day goes to History. |
| [Settings screen](../water/spec.md#settings-screen) | The section [Photos](#settings), then Backup, Sync, Security and About, as in Notes. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Meals": "It holds 420 meals and 310 photos." The file: `meals-2026-12-19.shkbackup`. "Checking your photos" first, and a progress bar, as in [Notes](../notes/spec.md#writing). |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Meals keeps its own list and texts, as Tasks does. |
| [The database](../water/spec.md#the-database) | `meals.db`, version 1, the tables [`meal`](#table-meal), [`photo`](#table-photo), `change_counter` and the seven `sync_` tables of `core/sync-client` from the start ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)). No repair of record times: no version of Meals stamped a time outside the limits. |
| [A damaged file](../water/spec.md#a-damaged-file) | The same, for `meals.db`. "Water" becomes "Meals", "drinks" becomes "meals", with no words about reminders. The folder of the [streams](#photos) goes aside with `meals.db`, as in [Notes](../notes/spec.md#as-in-water-and-tasks): "Meals starts with no meals and no photos", "The damaged file and your photos stay on this phone until you delete them in Settings." and "It holds the meals and the photos you had until ...". `meals.db` also counts as damaged if it is empty or gone while a stream is still on the phone, as in Notes: "The file with your meals is empty or gone", "Your photos are still on this phone. Meals deleted nothing.", "Your photos stay on this phone until you delete them in Settings." and "It holds the photos you had until 22 December 2026, and can also hold your latest meals. Meals cannot open them. ...". With no stream on the phone, it is as in Water. |
| [Files](../water/spec.md#files) | Replaced by [Photos](#photos). Meals stores files, so it never finishes a pending file key move at once. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Meals shows no notifications. |

## Words used on this page

- **Meal.** One time you ate, with its kind, day and time. Its **kind**
  is breakfast, lunch, dinner or snack. A **shown** meal is not deleted.
- **Photo.** One picture of a meal: its `photo` record and its
  **stream**, the encrypted bytes on the phone (blob kind 2 of
  [crypto-design.md](../../security/crypto-design.md#kind-2-file-stream)).
  A shown photo is not deleted, and its meal is shown.
- **New photo.** A photo added in the open form and not saved yet. Its
  stream is stored, its record is not.
- **Capture file.** The file that one start of the system camera writes
  its photo into. It is not encrypted.
- **Wipe**, as in [Notes](../notes/spec.md#words-used-on-this-page)
  ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
  **Characters** are Unicode code points.

## Screens

### Today

1. Top bar: "Today". The meals of today, in the order of the day: by
   time, earliest first. Ties: `createdAt`, then `id`.
2. A row is a `ShkListItem`. At its start, the meal's first photo, in
   [photo order](#table-photo), decoded at the size of the row; with no
   photo, or one that cannot be shown, no image. The title is what you
   ate, or the kind when there is no name. Under it: "Lunch · 13:05 · 2
   photos". With no name the line is "13:05 · 2 photos"; with no photo
   it ends at the time. The note does not show. A tap opens
   [the form](#the-meal-form).
3. With no meal: "No meals yet today."
4. A floating button, **Add a meal**: the form, today, at the current
   minute. At 50,000 shown meals, the snackbar "Meals keeps 50,000
   meals. Delete some to add more."
5. One list at every width. The form opens over it. At midnight Today
   moves to the new day, as in Water: every screen takes today's date
   from one place (`MealsToday`), held to the days Meals keeps
   ([The clock or the time zone changes](#the-clock-or-the-time-zone-changes)).

### History

1. Top bar: "History". One row per day that has a shown meal, newest
   first. Days with no meal are left out.
2. A row: at its start, the first photo of the day's first meal that has
   one; the day, "Today", "Yesterday" or "Thu, 12 Nov", with its year
   when it is not this year; under it, "3 meals · 2 photos", or "1
   meal".
3. A tap opens [the day](#a-day): under 840dp in place, with Back. From
   840dp, `ShkListDetailScaffold`: the list, 360dp wide, and the open
   day beside it, or "Choose a day."
4. With no meal ever: "No meals yet. The meals you log show here."

### A day

1. Top bar: the full date, "Thursday, 12 November 2026", or "Today".
   Its meals as on Today, or "No meals on this day."
2. A floating button, **Add a meal**: the form for that day at 12:00.
   On today, at the current minute. On a day later than today, which
   only a clock set back can show, on today at the current minute.
3. An open day keeps its day. After midnight its title is the date.

### The meal form

A bottom sheet at every width, "New meal" or "Edit meal":

1. **Breakfast**, **Lunch**, **Dinner** and **Snack**, four
   `ShkFilterChip`s, one chosen. A new meal takes the kind of its start
   time ([Limits, defaults and units](#limits-defaults-and-units)). A
   later change of the time does not change it.
2. **What you ate**: one line, optional. The keyboard does not open by
   itself, so a photo can come first.
3. **Date**, "Wed, 16 Dec 2026", opens `ShkDatePicker`, from 1 Jan 1970
   to today. **Time**, "13:05", opens `ShkTimePicker`.
4. **Photos**: a heading, then the photos as squares of 96dp, in
   [photo order](#table-photo), new photos last in the order they were
   made, in rows that wrap, each with a **Remove** button of 48dp at its
   corner. A tap on one opens [the photo view](#the-photo-view). Then
   **Take a photo** and **Choose photos**, while the meal has fewer than
   4, a photo being made counted. Both are off while a photo is being
   made: one at a time. A photo being made is a square with a progress
   circle, and "Adding a photo" shows under the buttons.
5. **Note**: as many lines as it needs.
6. **Save** and **Cancel**, and **Delete** when editing. The name and
   the note ask the keyboard not to learn what is typed.

Rules:

1. A name has 0 to 100 characters on one line: line breaks and control
   characters become spaces. A note has 0 to 500 characters: `\r\n` and
   `\r` become `\n`, other control characters go. Spaces, and in a note
   line breaks, at both ends go at Save. "A name has at most 100
   characters." "A note has at most 500 characters."
2. The date and time may not be later than the current minute: "That
   time has not come yet.", in the time picker and at Save. It is
   checked only when the date or the time changed.
3. A wrong field shows its words under it, and Save does nothing. Save
   is off while a photo is being made. Save of an edited meal with no
   change writes nothing. A new meal is written also with only its
   kind, day and time, with the snackbar "Meal added".
4. A save writes only what changed, in one transaction. The kind, the
   name and the note count each on its own; the date and the time as
   one. New photos are created, each with its `position`, and removed
   ones marked deleted. A photo that sync added meanwhile stays. When
   photos changed, the transaction raises the meal's `photoChanges`,
   and new photos take the meal's very `updatedAt`, as files take their
   note's in Notes. Right after it, the removed photos are wiped and
   their streams removed.
5. **Cancel** writes nothing and deletes the new photos' streams at
   once. Back, a swipe down or a tap outside does the same when nothing
   changed. With a change they ask "Discard your changes?", with
   **Discard** and **Keep editing**. They ask it too for a new meal
   whose Save failed, also with nothing typed.
6. **Delete** closes the form, with the snackbar "Meal deleted" and
   **Undo**. The new photos' streams go at once.
7. If the meal is deleted elsewhere, as by a restore or sync, the form
   closes, and its new photos' streams go. A photo that sync adds or
   deletes while the form is open shows or goes at once. The other
   fields keep what the form shows.

### The photo view

1. It covers the window, over the form. Top bar: Back, "Photo 2 of 3",
   and a menu with **Save a copy**. Back returns to the form.
2. Fit, pinch to zoom from 1× to 5×, drag, double tap for 1× or 2.5×,
   as [Notes' image view](../notes/spec.md#the-image-view).
3. While it is decoded: `ShkLoadingState`. When it cannot be shown: the
   words of [Photos that cannot be opened](#photos-that-cannot-be-opened),
   or, when only the read failed, those of [A write fails](#a-write-fails).
   Decoded photos are dropped when the form closes and when Meals locks.

### Settings

As in Notes, with the section **Photos** in place of Files: one line
that is not a button, "310 photos, 160 MB of 2 GB", or "No photos", for
the shown photos.

## Photos

### Taking a photo

1. **Take a photo** makes an empty capture file and starts Android's
   camera, `MediaStore.ACTION_IMAGE_CAPTURE`, with `EXTRA_OUTPUT` set to
   a `content:` URI for that file, with read and write access granted for
   that one URI and that one start. Each camera that Meals starts writes
   into a file of its own, with a random name, in the folder `camera/` of
   the no-backup files folder. Two open cameras never share one. A form
   has one at a time.
2. Meals' camera provider, authority `app.shkriuss.meals.camera`, serves
   it. It is not exported. It opens nothing but a capture file, and only
   while this run of Meals waits for the camera of that file: for
   writing, or for reading and writing ("rw"), which some camera apps use
   to add details after the photo. It answers no query and no read alone.
   When the camera returns, Meals revokes the grant.
3. Meals declares no camera permission. The camera app takes the photo
   with its own. Android refuses this start to an app that declares the
   camera permission without holding it, so Meals must never declare it.
4. With no camera app: "No camera app can take a photo. Choose a photo
   instead."
5. When the camera returns, its capture file decides, not its
   answer: Android also says "cancelled" when the camera app crashes.
   If the file holds something, Meals makes the stored photo from it,
   whatever the answer, then cuts the file to zero and deletes it. The
   photo shows in the form, and **Remove** takes it out again. An empty
   file goes, and nothing is added. If the camera said that it took a
   photo, a snackbar says "The camera gave no photo. Take it again."
   After "cancelled", nothing is said. Until the file is gone, no photo
   can be added to that form.
6. The camera locks Meals as the file picker does
   ([security-screens.md](../../architecture/security-screens.md#pickers-and-the-share-sheet)).
   Its answer waits for the system prompt, and the capture file waits
   on the phone until the gate opens.
7. A capture file also goes when its form closes, and any that is left
   goes at every start of Meals and before a backup. A turn of the
   phone, also in the camera, is not a start. A stop while the camera is
   open loses that photo: the next start removes the file, and the
   provider of the new run refuses the camera.

### Choosing photos

1. **Choose photos** opens Android's photo picker,
   `MediaStore.ACTION_PICK_IMAGES`, for images. With two to four free
   places, `EXTRA_PICK_IMAGES_MAX` asks for at most that many. With one,
   Meals leaves the extra out and the picker takes one photo: Android
   refuses a maximum of 1. Meals starts this system action itself, never
   the picker of Google Play services (hard rule 3), and keeps no
   lasting permission. It takes a picked photo only as a `content:`
   address of another app's provider, as every backup does
   ([backup-format.md](../../architecture/backup-format.md#the-system-file-picker),
   point 4). Any other answer counts as leaving the picker.
2. The photos are made one at a time, in the picked order. Each checks
   the counts when it starts: "A meal holds at most 4 photos. 2 photos
   were not added." or "Meals keeps 2 GB of photos. Delete some to add
   more." The 2 GB counts every shown photo, less those removed in the
   form, and its new photos.
3. The photo picker is a window over Meals, so Meals has not left the
   screen and does not lock behind it
   ([security-screens.md](../../architecture/security-screens.md#pickers-and-the-share-sheet),
   point 1). If the user went to another app from it, or the phone's
   screen turned off, Meals can be locked when the photos come. They
   then wait in the view model until the gate opens. If Android stopped
   Meals meanwhile, the read can fail: "Could not read the photo. Pick
   it again."

### Making the stored photo

1. Meals reads the image with Android's `ImageDecoder`, which turns it
   upright by its orientation. From the header: more than 210 million
   pixels is refused, "This photo is too large." An image Android
   cannot decode: "Meals cannot read this photo."
2. It decodes at a size whose longer side is at most 2,048 pixels,
   keeping the shape, never enlarging, in sRGB. Transparent parts become
   white. Of an animation, the first frame.
3. It writes a JPEG at quality 85, with `Bitmap.compress`, into memory.
   Nothing of the original but its pixels is kept: no place, time,
   camera, comment or thumbnail. A JPEG over 10,000,000 bytes is
   refused as too large; at 2,048 pixels that does not happen.
4. It reserves the photo's `id`, makes and wraps a file key for it, and
   encrypts the JPEG into `photos/<id>.part`. It closes and flushes the
   file, renames it to `photos/<id>` and flushes the folder. The image
   and the JPEG in memory are dropped. The photo is a new photo of the
   form: Save writes its record. A Save with new photos then checkpoints
   the write-ahead file, because the user may delete the originals next:
   only then are their records flushed to storage. A checkpoint that
   cannot finish is tried again in the background, and the Save does not
   wait for it.
5. A file key is made only while Meals is on the screen and its gate is
   open, as in [Notes](../notes/spec.md#adding-a-file), point 5. Once
   made, the stream is finished also if Meals locks.

### Saving a copy

As [Notes' Save a copy](../notes/spec.md#showing-an-image-and-saving-a-copy):
Android's "create document" screen, type `image/jpeg`, the name
`meal-2026-12-16-1305-2.jpg` (the meal's date and time, and the
photo's number, as in "Photo 2 of 3"), the stored JPEG written
decrypted under "Saving a copy", then "Copy saved". Meals writes only
to a `content:` address of another app's provider, as in
[Choosing photos](#choosing-photos), point 1: an app that poses as the
picker cannot make it write over its own files. It is the one way a
photo leaves Meals, and it has no place or camera details.

### Photos that cannot be opened

As in [Notes](../notes/spec.md#files-that-cannot-be-opened), with
"photo" for "file": "Not on this phone"; "Meals cannot open its photos
now. Open Recovery key in Settings."; "This photo can no longer be
opened"; "This photo is damaged". In the form such a photo is a square
with its words under it, and **Remove** works. A row shows no image.
**Save a copy** is not offered. It counts in the limits until removed.

### Deleting and the wipe

As in [Notes](../notes/spec.md#removing-a-file-and-the-wipe), with
"meal" for "note" and "photo" for "file":

1. **Delete** marks the meal and its shown photos deleted, in one
   transaction, as **Delete note**: the meal not before its photos'
   last time, then its photos with the meal's time. **Undo** brings
   both back.
2. When the **Undo** ends, as in Notes, Meals wipes the records of that
   action that are still deleted, in one transaction, then removes the
   streams of those photos.
3. A photo removed in the form has no **Undo**: **Cancel** was the way
   back. It is wiped right after the Save, and its stream removed.
4. At every start, before a backup and after a restore, Meals sweeps as
   Notes does: it repairs each meal that Meals 1.0.2 or older stored with
   a name or a note outside its limits, such as with a space at its start
   ([ADR 0061](../../adr/0061-texts-that-sqlite-stored-in-another-form.md)),
   but those of an open **Undo**; it wipes every deleted record not wiped yet, but those of
   an open **Undo**; deletes and wipes with its meal's time each photo
   of a deleted and wiped meal that is older than the meal; and removes
   every stream that no unwiped photo names, but those of the new
   photos of an open form, whose IDs are reserved. At start it also
   deletes every `.part` file and every capture file.
5. `secure_delete`, the checkpoint, and what a wipe cannot reach, as in
   Notes: a backup made before it, and old blocks of the flash storage.
   The exception for an old copy in the database file is the same
   ([Notes](../notes/spec.md#removing-a-file-and-the-wipe), point 5).

### Before the recovery key: the file key move

As [Notes' move](../notes/spec.md#before-the-recovery-key-the-file-key-move),
for the table `photo`. It waits while a form holds a new photo, whose
key is wrapped before its record exists, and goes on when the form
closes. The words for a refused backup: "Meals cannot move some photos
to your recovery key yet. Remove the photos that are damaged or can no
longer be opened, or open Recovery key in Settings."

## Data

### Table `meal`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `kind` | `INTEGER NOT NULL` | 0 breakfast, 1 lunch, 2 dinner, 3 snack | 0 to 3 |
| `name` | `TEXT NOT NULL` | What you ate | 0 to 100 characters, one line, no space at either end, no control character |
| `day` | `INTEGER NOT NULL` | The day, in days since 1970-01-01, as Water's `day` | 0 to 2,932,896: 1970-01-01 to 9999-12-31 |
| `minuteOfDay` | `INTEGER NOT NULL` | The time, in minutes after midnight | 0 to 1439 |
| `note` | `TEXT NOT NULL` | The note | 0 to 500 characters. No control character but `\n`. No space or line break at either end. |
| `photoChanges` | `INTEGER NOT NULL` | How many times a photo of the meal was added, removed or brought back | 0 to 2,147,483,647 |

1. Index on `day`, for a day's meals and for History.
2. Day and time are the clock as it showed them, or as you set them,
   not a moment in UTC, as for Water's drinks.
3. `photoChanges` works as Notes'
   [`fileChanges`](../notes/spec.md#table-note): each Save that adds or
   removes photos raises it by one, so the meal's `updatedAt` moves with
   its photos. When **Undo** brings back a deleted meal with its photos,
   the meal's own restore is that write, as in Notes. After
   2,147,483,647 it goes back to 0.

### Table `photo`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `mealId` | `TEXT NOT NULL` | The `id` of its meal | 36 characters, lower case, a version 4 UUID |
| `position` | `INTEGER NOT NULL` | Its position among the new photos of its Save, in the order they were made, from 0 | 0 to 3 |
| `size` | `INTEGER NOT NULL` | The JPEG's length in bytes, before encryption | 1 to 10,000,000 |
| `wrappedKey` | `BLOB NOT NULL` | Its file key, wrapped (blob kind 4 of [crypto-design.md](../../security/crypto-design.md#kind-4-wrapped-file-key)) | 50 to 1,024 bytes, starting with `53 48 4B 01 04` |

1. Index on `mealId`. A photo is added or removed, never edited, so its
   key and stream never change. Every photo is a JPEG: no type or name
   is stored.
2. Its stream is 45 + `size` + 16 for each segment: one segment up to
   1,048,520 bytes, and one more for each further 1,048,560 bytes or
   part of them
   ([crypto-design.md](../../security/crypto-design.md#kind-2-file-stream)).
   A JPEG of 1,048,521 bytes gives a stream of 1,048,598. A stream of
   another length is damaged.
3. **Photo order**: by `createdAt`, then `position`, then `id`. The new
   photos of one Save share its time, so `position` keeps the order in
   which they were made.

### The wiped form

| Table | Wiped content |
|---|---|
| `meal` | `kind` 0, `name` `""`, `day` 0, `minuteOfDay` 0, `note` `""`, `photoChanges` 0 |
| `photo` | `mealId` kept, `position` 0, `size` 0, `wrappedKey` empty |

1. The wiped meal is within the limits of `meal`, as a wiped note is.
   The wiped photo is outside the limits of `photo`, so a photo that is
   not deleted is never in it, and a deleted photo that is partly wiped
   is refused.
2. The wipe keeps the four record fields, `updatedAt` too, and gives a
   new change number.

### On this phone only

| What | Where |
|---|---|
| The stream of each photo, named by its `id`, and `<id>.part` while one is written | `photos/` in Meals' no-backup files folder |
| The capture file of each open camera, until its photo is made | `camera/<random UUID>.jpg` in the same folder. Not encrypted. |
| A stream while the Sync app fetches it | `shk-sync-fetch/`, as in [Notes](../notes/spec.md#streams) |
| The state of sync on this phone | The seven `sync_` tables in `meals.db` |

No preferences file of its own. The files of `core/security` and
`core/crypto` are as in Water.

## Limits, defaults and units

| What | Limit or default |
|---|---|
| Meals | At most 50,000 shown meals made in Meals |
| Photos per meal | At most 4 |
| An image to add | At most 210 million pixels |
| A stored photo | A JPEG at quality 85, its longer side at most 2,048 pixels, 1 to 10,000,000 bytes |
| All photos | At most 2 GB: 2,000,000,000 bytes, of shown and new photos |
| A new meal's time | The current minute on today; 12:00 on another day |
| A new meal's kind | By its time: 05:00 to 10:59 breakfast, 11:00 to 15:59 lunch, 18:00 to 22:59 dinner, else snack |

1. A count is not a limit of a value. A restore or sync can bring more
   meals, more photos in a meal, or more than 2 GB. The counts stop only
   **Add a meal** and adding a photo. **Undo** always brings back what
   its delete took.
2. Units: sizes in bytes, shown as Android shows them, in steps of
   1,000: "2.4 MB". Dates and times follow the phone's language and its
   12- or 24-hour setting, through Android's patterns, as in Budget.

## Reminders

None. Meals uses no alarm and shows no notification.

## When things go wrong

### Every stored value has limits

Every column above has its limits, also the rules that join two values:
a photo's stream length follows its `size`, and a deleted record holds
its content or exactly its wiped form. In a backup, each photo's
`mealId` names a meal of the backup. Meals' own writes never make a
photo without its meal; sync may bring one before its meal, as in
Notes ([Sync](#sync), point 3). Meals never writes a value outside
them. A restore refuses a record with any value outside them, and
rolls back ([Backup contents](#backup-contents)). Only a name or a note
that an older version stored with a space or a line break at an end is
cleaned instead.

### Stopped between two writes

The database is the truth. A stream is written before its record and
removed after its record is wiped, so a stop leaves at most a stream
that no record names, and the next start removes it.

| Action | Writes, in order | If Meals stops in between |
|---|---|---|
| Add a photo | The capture file (camera only); the part; the rename | Not added. The next start removes what is left. A form that Android brings back has its fields, of a name or note over 10,000 characters only the start, no new photo, and says: "Meals was stopped, so the new photos were not kept. Add them again." |
| Save | One transaction; then the wipe of removed photos, their streams; with new or removed photos, the checkpoint | After the transaction it is saved. Only a power loss before the checkpoint can take it. Android does not bring back a form whose Save made a meal or a photo. The next start does the rest. |
| Delete, **Undo** | One transaction | Done. After a delete, **Undo** is gone, and the next start wipes. |
| The wipe | One transaction; the streams; the checkpoint | The next start removes the streams and checkpoints. |
| The file key move | One transaction per photo | The next start goes on. |
| Save a copy | The document only | A copy cut short stays where you chose. |
| A restore | One transaction; the streams move in; the sweep | A photo whose stream did not move shows "Not on this phone", or keeps its damaged stream. Restoring the same backup again brings it, a damaged one only once a read found the damage again. |

### A write fails

| What fails | What follows |
|---|---|
| Saving the form | Nothing changes. The form stays with what was typed and its new photos, and says above its buttons: "Could not save the meal. Try again." |
| Making the capture file | The camera does not start: "Could not start the camera. The phone may be full." |
| Adding a photo | The part or the stream is deleted at once: "Could not add the photo. The phone may be full." |
| Delete, **Undo** | Nothing changes: "Could not change your meals. Try again." A failed **Undo** keeps its **Undo**, as in Notes. |
| The wipe, removing a stream or a capture file, the checkpoint | Tried again at the next start. Before a backup, the backup stops. A capture file that cannot be deleted was cut to zero first. |
| Reading a stream | A photo that is damaged or not here says its [state](#photos-that-cannot-be-opened). A read that only failed, as while the storage has a fault, says nothing of the photo: the photo view says "Could not open this photo.", with **Try again**, and a row or a square shows no image. Before a backup, a photo that cannot be read twice is left out ([Backup contents](#backup-contents), point 1). |
| Writing a copy | As in [Notes](../notes/spec.md#a-write-fails): the document is never deleted. |
| Reading the database for a screen | `ShkErrorState`: "Could not open your meals." |
| Counting the meals for **Add a meal** | No form opens: "Could not change your meals. Try again." |
| A backup or a restore | As in Notes. A restore rolls back. A photo not moved in: "Some photos could not be moved in. Restore the same backup again to bring them." |

### A press twice or late

| Press | What follows |
|---|---|
| **Add a meal**, **Save**, **Delete**, a dialog's button, twice | One press at a time: one form, one save, one delete. |
| **Take a photo**, **Choose photos**, **Save a copy** twice | One camera or picker, and both are off until its photos are made. One copy at a time. |
| **Remove** on a photo twice, **Undo** twice | Once. |
| **Undo** after the records changed again | As in [Notes](../notes/spec.md#a-press-twice-or-late): only on its records whose change number is still the one the delete gave them. |
| A photo made after its form closed, or its meal was deleted | Not added. Its stream is deleted. |
| A tap on a meal deleted in that moment | Nothing opens. The row goes. |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| Another time zone | Meals keep their day and time. Today is the date in the new zone. |
| Midnight, or a change of time, date or zone, on screen | Today moves to the new day. An open day stays. |
| The clock is set back | A meal saved before can be later than now. It keeps its time. `updatedAt` still moves forward. |
| The clock is set forward | A meal can get a time that has not come by the right clock. Changing its time puts it right. |
| The form open across a change | Rule 2 uses the clock at Save. The date picker ends at today when it opens. |
| A day when the clock jumps | Day and time are kept as typed, also a time that does not exist or happens twice. |
| The clock before 1970 or after 9999 | Today is held to the days Meals keeps, 1 January 1970 to 31 December 9999, as in Water. A new meal starts on that day, and the date picker ends at it. |

## The recovery key

As in [Notes](../notes/spec.md#the-recovery-key): only a backup, a
restore, the app lock or sync needs it. Photos use the random key until
then, and [the file key move](#before-the-recovery-key-the-file-key-move)
follows the setup.

## Backup contents

Meals follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).
Two types, named after their tables. The record fields travel in the
container. Deleted records are there only wiped. Numbers are
big-endian. Each stream is a File entry under its photo's `id`, byte
for byte; its key is only in the record, wrapped.

`meal`, 15 + n + m bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `kind`, `00` to `03` |
| 1 | 4 | `day`, int32 |
| 5 | 2 | `minuteOfDay`, unsigned |
| 7 | 4 | `photoChanges`, int32 |
| 11 | 2 | n, the name's length in bytes, unsigned, 0 to 400 |
| 13 | n | The name, in UTF-8 |
| 13 + n | 2 | m, the note's length in bytes, unsigned, 0 to 2,000 |
| 15 + n | m | The note, in UTF-8 |

`photo`, 23 + k bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `mealId`, as the [container writes an ID](../../architecture/backup-format.md#record) |
| 16 | 1 | `position`, `00` to `03` |
| 17 | 4 | `size`, int32 |
| 21 | 2 | k, the wrapped key's length, unsigned, 0 to 1,024 |
| 23 | k | `wrappedKey`, exactly as in the row |

The lunch "Khachapuri" on 2026-12-16 at 13:05, note "With an egg", one
photo added, and its photo of 512,000 bytes (the wrapped key, 173
bytes, cut short):

```text
01 00005143 0311 00000001 000a 4b686163686170757269 000b 5769746820616e20656767
7c9e6679742540de944be07fc1f90ae7 00 0007d000 00ad 53484b010401…
```

Wiped: `00 00000000 0000 00000000 0000 0000`, and
`7c9e6679742540de944be07fc1f90ae7 00 00000000 0000`.

1. Writing is as in [Notes](../notes/spec.md#writing): the wipe first,
   and if it fails, no backup: "Meals could not finish deleting some
   meals first. Try again." Then Meals reads every photo that is not
   deleted and is on the phone to its end, and checks its content with
   its key, before the document is opened: "Checking your photos · 40%".
   A photo that is damaged or could not be read is read once more after
   the others, and all of it only while Meals is on the screen and
   unlocked, as Notes does with its files.
   One read gives every record and the list of photos. The stream of a
   photo that is not deleted is left out, and counted, when it is not on
   the phone, has the wrong length, is damaged, or could not be read: "2
   photos are missing or damaged on this phone, or cannot be read, and
   are not in this backup. Keep your older backups: they may still hold
   them." Its record still goes in. A photo whose meal is not on this
   phone is left out, record and stream. New photos have no record
   and are not in it.
2. The restore takes the records in one transaction, through
   `RecordWriter.takeFromBackup`. It rolls back at: another type name;
   a length other than its fields give; a name or note not in UTF-8;
   any value outside the limits of [the tables](#data), but for a name or
   a note that only has to be cleaned
   ([Every stored value has limits](#every-stored-value-has-limits)), with
   [the wiped form](#the-wiped-form); a record ID that is not a version
   4 UUID; a record time outside its limits
   ([data.md](../../architecture/data.md#records-from-a-backup)); an ID
   there twice in one type; a `photo` whose `mealId` is not a `meal` of
   the backup, deleted or not; or a File entry whose ID is not a
   `photo` of the backup, is a wiped one's, comes twice, or whose length
   is not that of a stream of its `size`.
3. Then the streams move in and Meals sweeps, as in
   [Notes](../notes/spec.md#after-a-restore): also in the place of a
   photo that Meals found damaged since it started. A form whose meal
   the restore deleted closes.
4. A meal with a name of 10 bytes and a note of 40 takes 39 + 4 + 65 =
   108 bytes. A photo's record takes about 240, and its File entry 25
   bytes and the stream: the JPEG, 45, and 16 for each segment. 2 GB of
   photos make a backup of about 2 GB.

## Sync

Meals syncs through the Sync app as [Notes does](../notes/spec.md#sync),
with "meal" for "note" and "photo" for "file". Each part of Notes'
section holds, also its known limit and ADRs
[0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)
and [0050](../../adr/0050-a-file-that-cannot-be-sent-gives-way-to-its-deletion.md),
except what this section says. Sync is off at first.

1. Every meal and photo record goes, deleted ones only wiped once their
   **Undo** is over, and the stream of every photo that is not deleted.
   New photos do not go: they have no record.
2. A sealed record holds the record as a backup does, in data version
   1; a photo's also holds its stream's length and SHA-256. A meal at
   its limits takes about 2,500 bytes, far inside 524,288. Its length
   gives away the lengths of the name and the note; a stream's length
   gives away its JPEG's size
   ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1).
3. The later edit of a meal wins as a whole. A photo whose meal is not
   here, or is deleted, shows nowhere, and is not fetched until the meal
   is. Once a meal is deleted and wiped, each of its photos that is
   older is deleted and wiped with the meal's `updatedAt`.
4. Streams are fetched only within 2 GB, counted as Notes counts its
   1 GB. A photo past it shows "Not on this phone".
5. The screens and the photos of an open form show what came at once.
   A save of a form open meanwhile writes only what changed in it.
6. Settings gets the section **Sync** of `core/sync-client`, between
   Backup and Security: "Install the Sync app to sync Meals.", and
   "Files wait for Wi-Fi." as in [Notes](../notes/spec.md#settings-1).
7. Pokes: after each write of its own: a Save, **Delete**, **Undo**, a
   wipe, a restore, a sweep that wrote, and the end of the file key
   move; and when sync is turned on. Adding a photo to the form writes
   no record, so it pokes nothing. What sync writes is not poked.
8. The courier provider is as
   [Water's](../water/spec.md#the-courier-provider), authority
   `app.shkriuss.meals.courier`. Fetched streams move into `photos/` as
   in [Notes](../notes/spec.md#streams).

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no camera, no notifications, no alarms, no
   network (hard rule 4), no storage. Photos come in through the system
   camera and the photo picker, and leave through "create document".
2. The manifest rules of Water: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
   and the receiver of `androidx.profileinstaller` removed, Android's
   own backup and device transfer off.
3. Exported: `MealsActivity`, the handover screen and status provider of
   `core/security`, authority `app.shkriuss.meals.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)), and the
   courier provider, which answers only the Sync app. `<queries>` names
   the Sync app's two courier authorities, and nothing for the camera:
   Meals finds out by starting it.
4. Not exported: the camera provider, with `grantUriPermissions`. No
   intent filter but the launcher's. One receiver, the screen-off
   receiver of the app lock, registered at runtime. The app lock screen
   leaves out "Show the text in notifications", as in Notes.

## TalkBack

As in Water and Notes, and:

1. A meal row is one item: "Khachapuri, lunch at 13:05, 2 photos", or
   "Lunch at 13:05". Its action: "Edit". Its photo has no label.
2. A day row is one item: "Yesterday, 3 meals, 2 photos".
3. The kind chips read their names and whether they are chosen.
4. In the form, a photo is one item, "Photo 1 of 2", with the action
   "Open"; its button reads "Remove photo 1". Photos is a heading.
   "Adding a photo" is announced.
5. The photo view reads "Photo 2 of 3", with "Zoom in" and "Zoom out".
6. Errors, the line of a failed save and the snackbars are announced.

## Changes to shared modules

| Module | Change |
|---|---|
| The APK rules check | Meals' allow list of the two permissions, with the owner's sentence, in the part that builds the app |
| `core/design` | `ShkProgressCircle`: a small turning circle with a TalkBack label, for the square of a photo that is being made (owner's decision). A sample in the Catalog and a test |
| `core/design` | `ShkBottomSheet` gets an optional snackbar: while the form is open, Meals' one snackbar shows at the bottom of its sheet, under the form's buttons, so a tall form does not hide why a photo was not added (owner's decision). A sample in the Catalog and a test |

The rest exists: the writes of `core/data` that Notes uses, the streams
of `core/sync-client`, the progress of `core/backup`, `FileCrypto`, and
in `core/design` the image of `ShkListItem`, the fraction of
`ShkProgressDialog` and `ShkTextField` with several lines. The squares
of the form and the photo view use Compose's own `Image`, as Notes'
image view does.

## Out of scope for version 1

- Calories, nutrients, portions, a food database, barcodes, goals and
  charts. Water is its own app.
- Recipes, a meal plan, a shopping list, favourites, **Add again**.
- Search, tags, ratings, places, a time zone kept with a meal.
- Reminders.
- The original photo, editing a photo, video, swiping between photos.
- **Open with**, sharing, taking shares from other apps, export.
- Widgets, tiles, shortcuts, Wear OS, Georgian, "restore as it was".

## Decided by the owner

The app's rule: photos as encrypted files, no camera permission, the
system camera or picker. The owner asked this page to give every value
its limits, and to say what happens when Meals stops between two
writes, when a write fails, when a press comes twice or late, and when
the clock or the time zone changes
([When things go wrong](#when-things-go-wrong)). And four answers:

1. **Meals is a meal log**: each meal with its day and time, its kind,
   a short name, a note and a few photos, with a day view and a list of
   past days. Not recipes, not a meal plan.
2. **Photos are shrunk on the phone**: a JPEG at most 2,048 pixels on
   its long side, without place, time or camera details. The original
   is not kept ([Making the stored photo](#making-the-stored-photo)).
3. **No reminders.** No notifications, and only the two permissions of
   `core/security`.
4. **The system camera writes into a private file**, which Meals
   encrypts as soon as the camera returns, then cuts to zero and
   deletes. A leftover goes at the next start. Not a pipe into memory,
   which some camera apps cannot write ([Taking a photo](#taking-a-photo)).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. A deleted meal or photo is wiped when its **Undo** ends, as in Notes
   and Budget. [ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)
   leaves this to each app.
2. Three destinations. The form is a bottom sheet at every width, and
   the photo view covers the window over it.
3. Four fixed kinds, the first from the start time. A meal needs only
   its kind, day and time. A day's meals run earliest first, and
   History lists only days that have a meal.
4. Limits: 50,000 meals, a name of 100 characters, a note of 500, 4
   photos a meal, 2 GB, 10 MB a stored photo, 210 million pixels an
   image to add. A JPEG at quality 85, in sRGB.
5. New photos wait in the form until Save. **Cancel**, **Delete** and a
   stop drop them. A photo removed in the form is wiped after Save, with
   no **Undo**.
6. A capture file of its own for each camera. Any that is left is
   removed at every start of Meals. The camera provider grants reading
   too, for camera apps that open the file with "rw".
7. Photos are decoded each time they show. No thumbnail is stored.
8. A changed form asks before Back or a tap outside discards it. The
   keyboard does not open by itself.
9. No settings of its own, so no settings record.
10. The words of every screen. A fixed binary content, with the table
    names as type names. A `position` column that keeps the order of the
    photos of one Save.
11. What the camera wrote is added also after "cancelled", with no
    question. The photo is on the screen before Save stores it.

## Open

1. **One ID in two record types**, as Tasks' open item 6
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
2. **Backups made before a wipe** still hold the deleted meals and
   photos. The user guide says so, as Notes' does.
3. **Photos lost when Android stops Meals** while the form or the
   camera is open. Keeping them needs a reserved ID that outlives a
   stop, a new `RecordWriter` write.
4. **Which camera apps work.** Android answers
   `ACTION_IMAGE_CAPTURE` only with a camera app that came with the
   system, so on GrapheneOS its own Camera. Another camera app would
   need Meals to name it. Some may ignore `EXTRA_OUTPUT` and give only a
   small preview. Meals then adds nothing, and says that the camera gave
   no photo.
5. **Speed of the rows.** Each row with a photo decrypts and decodes
   about 0.5 MB. History with thousands of photos is not measured. A
   stored thumbnail would change this page and the data.
6. **Wide colours** are lost when a photo is made in sRGB.
7. **A damaged wrapped key**, **a new recovery key** and **a backup that
   Android stops**, as Notes' open items 7, 9 and 3.
