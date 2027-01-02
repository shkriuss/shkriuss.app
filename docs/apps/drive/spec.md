# Drive: specification

What Drive does, screen by screen, what it stores, how files come in and
go out, how the trash works, what happens when something goes wrong, and
what goes into its backup. Most parts were decided for another app first.
This page links to them and says only what differs:

- [Water](../water/spec.md): the settings, the backup screens and the
  permissions that every app shares.
- [Notes](../notes/spec.md): files, their states and the wipe.
- [Large files](../../architecture/large-files.md): how files of this
  size and their thumbnails are stored, read, shown and erased. This page
  does not repeat it.

If this page is wrong, or silent on something that is not small, the fix
is a change to this page first, agreed with the owner.

- Package `app.shkriuss.drive`. App name in keys and backups: `drive`.
  Modules `android/feature/drive` and `android/app/drive`.
- One decision record comes from this page and from the storage design:
  [0056](../../adr/0056-large-files-and-their-thumbnails.md).
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Drive is for

Drive keeps files of any kind in folders on your phone, each one
encrypted, and opens pictures, videos, sound, text and PDF inside the app.
It has no account and no network.

## At a glance

| Part | Choice |
|---|---|
| Screens | Files, with folders, search and one file open; Trash; Settings |
| Stored | Folders and the records of files, in two tables, `folder` and `file`. Each file as an encrypted stream of its own. |
| Files | Any kind, through the system picker. At most 4 GB each. The total has no limit but the phone's free room. |
| Folders | Inside each other, up to 20 levels |
| Opens inside Drive | Pictures, video, sound, text and PDF |
| Leaving Drive | Only with **Save a copy**, through the system picker |
| Changing | Rename and move. The contents of a file never change. |
| Deleting | Into the trash. Erased after 30 days, or at once by hand. |
| Protection | Contents and thumbnails: Drive's own encryption. Names, folders and dates: Android's, as the text in every app. |
| Reminders | None |
| Backup | Data version 1. Two record types and every file, also those in the trash. |
| Sync | Not in version 1 ([Sync](#sync)) |
| Permissions | The two of `core/security`. No notifications, no network, no storage. |

## As in the other apps

| Part | What differs in Drive |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `DriveActivity`. Three destinations: **Files** (the start), **Trash** and **Settings**. Back goes from a file to its folder, from a folder to the one above it, and from the first level it leaves the app. |
| [Settings screen](../water/spec.md#settings-screen) | The section [Files](#settings), then Backup, Security and About. No section Sync. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Drive": "It holds 1,204 files and 37 folders.", with those in the trash. The file: `drive-2026-12-26.shkbackup`. A progress bar, and **Stop** ([Backup](#writing)). |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Drive keeps its own list and texts. |
| [The database](../water/spec.md#the-database) | `drive.db`, version 1, the tables [`folder`](#table-folder), [`file`](#table-file) and `change_counter`. No `sync_` tables. No repair of record times: no version of Drive stamped a time outside the limits. |
| [A damaged file](../water/spec.md#a-damaged-file) | As in [Notes](../notes/spec.md#as-in-water-and-tasks), with the streams put aside too, and with the same words when `drive.db` is empty or gone. "Notes" becomes "Drive", "notes" becomes "files and folders", "attached files" becomes "files". "Start empty?" says "Drive starts with no files and no folders." No words name sync. The thumbnails are deleted. |
| [Files](../water/spec.md#files) | Replaced by [Files in Drive](#files-in-drive). Drive never finishes a pending file key move at once. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Drive shows none. |

## Words used on this page

- **Item.** A file or a folder.
- **Shown.** Not deleted, and not in the trash.
- **The first level.** What **Files** shows before any folder is opened.
- **The place** of an item: the folder it shows in
  ([Where an item shows](#where-an-item-shows)).
- **Trashed.** An item that was moved to the trash itself. What is in a
  trashed folder is **in the trash** with it.
- **Erase.** Delete the record, [wipe](../../adr/0042-wiping-the-content-of-deleted-records.md)
  its content, and remove the stream and the thumbnail. It cannot be
  undone.
- **Stream**, **part** and **thumbnail**, as in
  [Large files](../../architecture/large-files.md#words-used-on-this-page).
- **Characters** are Unicode code points.

## Screens

### Files

1. Top bar: "Files", or the folder's name with Back. A menu with **Sort
   by**, and in a folder also **Rename**, **Move** and **Move to trash**
   for that folder. Under it a field, **Search files**
   ([Search](#search)).
2. The items of the open folder: folders first, then files. **Sort by** is
   a dialog with **Name** and **Newest first**, as a `ShkRadioGroup`. By
   name: in the phone's language order, numbers in a name counted as
   numbers where Android's collation offers it. Newest first: the latest
   `createdAt`. Ties: the other one, then `id`. It holds for every folder,
   and stays on this phone.
3. A folder's row: a folder icon, its name, and "12 items" or "Empty".
4. A file's row: its thumbnail, or an icon for its kind; its name; and
   "2.4 MB · 16 Nov 2026", the size and the day it was added, or its
   [state](#files-that-cannot-be-opened) when it cannot be opened.
5. A tap opens the folder or [the file](#a-file). At the end of a row, a
   **More** button: **Save a copy** (a file only), **Rename**, **Move**,
   **Details** and **Move to trash**.
6. **Choosing several.** A long press on a row chooses it. While something
   is chosen, a tap chooses or leaves out a row, and the top bar says "3
   chosen", with **Move**, **Move to trash**, **Choose all** and
   **Cancel**. Back also ends it.
7. Under 840dp, a folder or a file takes the place of the list. From
   840dp, `ShkListDetailScaffold`: the open folder, 360dp wide, and the
   open file beside it, or "Choose a file.".
8. A floating button, **Add**, with a menu: **Add files** and **New
   folder**. While something is chosen, it is not there.
9. With nothing in Drive: "No files yet", "Tap Add to put files into
   Drive." In an empty folder: "This folder is empty."
10. While files are added, and after some were not, [the line of
    adding](#the-line-of-adding) is above the list, in every folder.

### Search

1. What you type looks through the names of all shown items, in every
   folder, 300 ms after you stop. The match is as in
   [Notes](../notes/spec.md#search), point 1: case is ignored, nothing
   else.
2. The rows are as in a folder, in the same order, with the match in bold
   and the place under the name: "Files / Trips / 2026".
3. With no match: "No files match “ticket”.", announced by TalkBack. Back
   with text in the field clears it. The field asks the keyboard not to
   learn. Nothing of a search is stored.

### A file

Top bar: Back, under 840dp; the file's name; and the menu of its row.
Under it, by its type:

| Kind | Type | What shows |
|---|---|---|
| Picture | `image/`, at most 50,000,000 bytes and 210 million pixels | As [Notes' image view](../notes/spec.md#the-image-view), point 2: pinch from 1× to 5×, drag, double tap. Of an animation, the first frame. |
| Video | `video/` | The picture, fitted to the pane, with **Play** or **Pause**, a slider for the place, and "0:42 of 3:10". It starts at a tap on **Play**. The screen stays on while it plays. |
| Sound | `audio/` | The icon, and the same controls |
| Text | `text/`, `application/json` or `application/xml`, at most 1,000,000 bytes | The text, read as UTF-8, a byte that is none as "�". It scrolls. It cannot be changed or selected. |
| PDF | `application/pdf`, at most 10,000 pages | The pages under each other, as wide as the pane, with "Page 3 of 12". Pinch from 1× to 5×. Links and forms do nothing. |
| Anything else | | The icon, the name, the kind and the size, "Drive cannot open this kind of file.", and **Save a copy** |

1. While it loads: `ShkLoadingState`.
2. When Android cannot show it, as a video of an unknown kind, or a PDF
   with a password: "Drive cannot show this file.", with **Save a copy**.
   A picture, a text or a PDF past its limit: "This file is too large to
   show in Drive.", with **Save a copy**. If Drive ended twice while it
   decoded the picture: "Drive closed while it opened this picture.", with
   **Save a copy** and **Open anyway**
   ([large-files.md](../../architecture/large-files.md#a-picture-that-fills-the-memory)).
   Until the picture showed, its row has the icon.
3. Video and sound stop when Drive leaves the screen, when it locks, and
   when another file opens. They pause when another app starts to play,
   and when headphones are pulled out.
4. A file that is damaged in the middle shows up to there, then "This file
   is damaged." ([Files that cannot be opened](#files-that-cannot-be-opened)).
5. When the file is moved to the trash or erased, the view closes.

### Details

A dialog with **OK**: the name, the kind ("PDF document", or the type as
stored), the size, "Added 16 November 2026, 14:05", "Changed 3 May 2024,
09:12" (only if the picker gave it: when the original last changed), and
the place, "Files / Trips / 2026". For a folder: the name, how many files
are in it with all its folders and their size, when it was made, and the
place.

### Naming

**New folder** and **Rename** are a dialog with one field, **Name**, with
**Save** and **Cancel**. In **Rename** of a file, the part before its
ending is selected.

1. A name has 1 to 255 characters, on one line, no `/`, no control
   character and no space at either end, and is not `.` or `..`. Line
   breaks and control characters become spaces and spaces at the ends go,
   when it is saved. "Enter a name." "Use at most 255 characters." "A name
   cannot hold “/”." "Choose another name."
2. Another shown item in the same place has the name: "This folder already
   has an item with this name." Two names are the same when they are equal
   after lower-casing by Unicode's rules.
3. Save with no change writes nothing. The field asks the keyboard not to
   learn.
4. A new ending in **Rename** does not change the stored type.

### Moving

1. **Move** opens a bottom sheet, "Move 3 items": the folders of one
   level, a tap opens one, Back goes up. It starts at the place of the
   items. Buttons: **Move here** and **Cancel**. **Move here** is off in
   the folder where all of them are already.
2. A folder that is moved, and what is in it, is not in the list.
3. No folder may come deeper than level 20: "Folders go 20 levels deep.
   Choose another place." A folder on the first level is level 1.
4. A name that is taken in the new place gets a number
   ([Names that are taken](#names-that-are-taken)).
5. One transaction moves them all. The snackbar: "3 items moved to Trips".

### The line of adding

1. While files are added: "Adding 3 of 12", the name, a `ShkProgressBar`
   once the picker gives the size, and **Stop**.
2. When all were added, and the database is
   [flushed](../../architecture/large-files.md#adding-a-file): the snackbar
   "12 files added", and the line goes. Until then it says "Adding 12 of
   12". If the flush fails, the line says "12 files were added, but the
   phone could not confirm it. Keep the originals for now.", with
   **Close**.
3. When some were not: the line says "2 files were not added", with
   **Show** and **Close**. **Show** is a dialog with each name and why.
   Nothing of it is stored. The database is flushed first here too, and
   after **Stop**.

### Trash

1. Top bar: "Trash", with **Empty trash** in its menu while something is
   there. Under it a line: "Drive erases what is here after 30 days."
2. One row for each trashed item, the latest first (`trashedAt`, then
   `id`): the icon, not the thumbnail; the name; and "2.4 MB · 12 days
   left", or for a folder "14 files, 1.2 GB · 12 days left". The last day
   says "Less than a day left".
3. An item that was trashed itself has its own row also when a folder it
   was in came into the trash after it.
4. A tap opens a menu: **Restore** and **Erase now**. Nothing in the trash
   opens. Several can be chosen as in [Files](#files), with the same two.
5. **Restore** puts an item back where it was, with all that is in it. If
   its folder is in the trash or gone, it comes to the first level. A
   taken name gets a number. The snackbar: "Restored to Trips".
6. **Erase now** asks "Erase 3 items?", "This erases 214 files, 3.2 GB.
   You cannot undo this, and restoring a backup here does not bring them
   back. A backup you made before still holds them.", with **Erase** and
   **Cancel**. **Empty trash** asks the same, for everything there.
7. Empty: "The trash is empty."

### Settings

Section **Files**: lines that are not buttons.

- "1,204 files, 12.4 GB", or "No files": the shown files.
- "In the trash: 14 files, 1.2 GB", only while there are some.
- "48 GB free on this phone".

Then Backup, with the note of [Water](../water/spec.md#settings-screen),
Security and About.

## Files in Drive

### Adding files

As [Large files](../../architecture/large-files.md#adding-a-file) says,
and:

1. **Add files** opens Android's "open document" screen for any type,
   several files allowed. Drive keeps no lasting permission. The original
   stays where it is. The first time, a dialog before the picker says so:
   "Drive keeps an encrypted copy", "The original stays where it is. If you
   delete it there, Drive has the only copy until you make a backup.", with
   **Continue**. It shows once.
2. The files go into the folder that was open. They are added one at a
   time, in the picked order. Another pick waits behind the first.
3. Drive takes at most 1,000 files of one pick: "Drive takes 1,000 files
   at a time. 200 files were not added." The line of adding says it.
4. **The name** comes from the picker. In this order: line breaks and
   control characters become spaces, `/` becomes `_`, it keeps its first
   255 characters, spaces at both ends go, and a name that is then empty,
   `.` or `..` becomes "File".
5. **The type** comes from the picker, in lower case. If it is missing,
   `application/octet-stream` or outside the limits, Drive takes the one
   that Android's own list (`MimeTypeMap`) has for the ending of the name,
   and else `application/octet-stream`.
6. **When the original last changed** comes from the picker too, if it
   gives a time after 1970 that a record can hold. Else it stays empty.
7. When the file is whole, one transaction writes its record. In it, Drive
   looks at the folder again: if it is in the trash or gone, the file
   comes to the first level. Then it gives a taken name a number.
8. The next file starts only while Drive is on the screen and not locked.
   The files that wait are in memory only. If Android stops Drive, they are
   not added.
   - So that the user hears of it, Drive keeps on this phone how many files
     it was asked to add (`adding`), and flushes that before the first
     file. Another pick adds its number. It goes back to 0 when the line of
     adding goes: by itself when all were added, or with **Close**.
   - If it is not 0 at a start, the line says "Drive stopped while it added
     300 files. Some may be missing. Look for them here before you delete
     the originals.", with **Close**. It does not say how many are here:
     after a power loss that number could be wrong.
   - If the number cannot be kept, no file is added: "Could not be saved.
     The phone may be full."
9. **Stop** ends the file that is being added and drops those that wait.
   The files added before stay: "Stopped. 3 of 12 files were added."
10. The words for a file that was not added:

    | Why | The dialog says |
    |---|---|
    | More than 4,000,000,000 bytes | "Larger than 4 GB." |
    | Less than 500 MB would stay free | "Not enough room. Drive keeps 500 MB of the phone free." |
    | It ended before the size the picker gave | "It came incomplete. Try again." |
    | The read failed | "Could not be read. Pick it again." |
    | The write failed | "Could not be saved. The phone may be full." |
    | 50,000 files are in Drive | "Drive keeps 50,000 files." |
    | The keys cannot be used now | "Drive cannot add files now. Open Recovery key in Settings." |

### Names that are taken

When a file is added, or an item is moved or restored, and a shown item in
that place has its name, it gets a number: "Trip.pdf" becomes "Trip
(2).pdf", then "Trip (3).pdf", the first that is free. A folder gets it at
its end. If the name is then too long, its part before the number is cut.
A restore of a backup changes no name, so two items there can have the
same one. Both show.

### Saving a copy

As [Notes' Save a copy](../notes/spec.md#showing-an-image-and-saving-a-copy),
with the words of [Notes](../notes/spec.md#a-write-fails) when it fails, and
only to an address of another app's provider, as in
[Meals](../meals/spec.md#saving-a-copy). The dialog "Saving a copy" has a
progress bar and **Stop**: "Stopped. Part of the copy may be in the place
you chose. Delete it there."

### Files that cannot be opened

As in [Notes](../notes/spec.md#files-that-cannot-be-opened), with **Move to
trash** for **Remove**:

| State | The row says |
|---|---|
| The stream is not on this phone, as after a restore that could not bring it | "Not on this phone" |
| The keys cannot be used now | "Drive cannot open its files now. Open Recovery key in Settings." |
| The key was given up, or needs another recovery key | "This file can no longer be opened" |
| The key or the stream is damaged, cut, or of the wrong length | "This file is damaged" |

Such a file can be renamed, moved and trashed. **Save a copy** is not
offered, but for a file found damaged only while it was read.

### Before the recovery key: the file key move

As [Notes' move](../notes/spec.md#before-the-recovery-key-the-file-key-move),
for the table `file`, with those in the trash. There is no **Undo** to
wait for that wipes. Before it ends the move, Drive deletes every
thumbnail ([Thumbnails](../../architecture/large-files.md#thumbnails),
point 7). It waits for a file that is being added, and none starts while
it ends.

## The trash

1. **Move to trash** gives the chosen items a time, `trashedAt`, in one
   transaction, and nothing else changes: what is in a chosen folder goes
   with it. The snackbar: "3 items moved to the trash", with **Undo**. If
   more than one of the chosen items is in another chosen one, only the
   outer one gets the time.
2. **Undo** clears that time, as in
   [Tasks](../tasks/spec.md#a-press-twice-or-late): once, and only on items
   whose change number is still the one the move gave them. A name taken
   meanwhile gets a number.
3. **After 30 days** Drive erases a trashed item: when now is at least 30
   times 24 hours after its `trashedAt`. It looks at every start, when it
   comes to the screen, and every hour while it shows. Never while a file
   is added or a backup runs: then right after.
4. **A wrong clock must not empty the trash.** Drive keeps on this phone
   when it last looked. If a look finds a time before the last one, or no
   last one at all, Drive erases nothing by age for the next 24 hours. The
   same after a restore. If a look comes more than 24 hours after the last
   one, Drive erases only what was already 30 days old at that last look,
   and nothing else by age for the next 24 hours. So one clock that jumps
   ahead, and is put right within a day, erases nothing more than a day too
   early.
5. **Erasing** a folder erases everything in it, on every level, also an
   item in it that was trashed by itself. One transaction deletes and wipes
   all the records. After it, the streams and the thumbnails go, and the
   write-ahead file is cut, as in
   [Notes](../notes/spec.md#removing-a-file-and-the-wipe), points 4 and 5,
   with `secure_delete` on.
6. A deleted record is always a wiped one: no write of Drive deletes
   without wiping. So the content of an erased file is in no later backup.
7. **The sweep**, at every start, before a backup and after a restore:
   it removes every stream and thumbnail that no undeleted file names, but
   the one that is being added. At a start it also deletes every `.part`
   file. No stream is removed while a backup is written.

## Data

### Table `folder`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `parentId` | `TEXT NOT NULL` | The `id` of the folder it is in, or `""` for the first level | Empty, or 36 characters, lower case, a version 4 UUID that is not its own `id` |
| `name` | `TEXT NOT NULL` | The name | As in [Naming](#naming), rule 1 |
| `trashedAt` | `INTEGER` | When it was moved to the trash, in milliseconds since 1970 UTC, or null | Null, or 0 to 253,402,300,799,999 |

### Table `file`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `folderId` | `TEXT NOT NULL` | The `id` of its folder, or `""` for the first level | Empty, or 36 characters, lower case, a version 4 UUID |
| `name` | `TEXT NOT NULL` | The name, with its ending | As in [Naming](#naming), rule 1 |
| `mimeType` | `TEXT NOT NULL` | Its type, such as `application/pdf` | 3 to 127 characters, type `/` subtype, of lower-case ASCII letters, digits and `!#$&^_.+-` |
| `size` | `INTEGER NOT NULL` | Its length in bytes, before encryption | 0 to 4,000,000,000 |
| `modifiedAt` | `INTEGER` | When the original last changed, in milliseconds since 1970 UTC, or null | Null, or 0 to 253,402,300,799,999 |
| `trashedAt` | `INTEGER` | As in `folder` | As in `folder` |
| `wrappedKey` | `BLOB NOT NULL` | Its file key, wrapped | 50 to 1,024 bytes, starting with `53 48 4B 01 04` |

1. Indexes on `parentId`, on `folderId`, and on `trashedAt` in both.
2. The size, the type, `modifiedAt` and the file key never change, but for
   the seal of the key in the file key move.
3. The day a file was added is its `createdAt`.

### Where an item shows

A restore keeps the newest edit of each record on its own. So it can bring
a file whose folder was erased here, or two folders that are each in the
other. These rules give every item exactly one place. They write nothing,
but for point 5.

1. An item is in the folder it names, if that folder is stored and not
   deleted.
2. Else it is on the first level.
3. If folders form a ring, the one with the smallest `id` is on the first
   level, and the others stay as they are.
4. An item is in the trash if it or a folder above it is trashed.
5. When **Move** or **Restore** takes a folder out of a ring, the folder of
   that ring that shows on the first level is written there too, in the
   same transaction. So nothing changes its place that nobody moved.

Moving such an item writes its new place, as any move.

### The wiped form

| Table | Wiped content |
|---|---|
| `folder` | `parentId` `""`, `name` `""`, `trashedAt` null |
| `file` | `folderId` `""`, `name` `""`, `mimeType` `""`, `size` 0, `modifiedAt` null, `trashedAt` null, `wrappedKey` empty |

Neither is within the limits above. So a record that is not deleted is
never in it, and a deleted one always is.

### On this phone only

| What | Where |
|---|---|
| The streams, named by the file's `id`, and `<id>.part` while one is written | The folder `files/` in Drive's no-backup files folder |
| The thumbnails, named the same way | The folder `thumbnails/` beside it |
| The order of the lists (`order`, 0 for the name, 1 for the newest first), when Drive last looked at the trash (`trashSeen`) and from when it may erase by age (`trashFrom`), in milliseconds since 1970 UTC, 0 to 253,402,300,799,999, whether the dialog about originals was shown (`originals`, 0 or 1), how many files Drive was asked to add and has not told the end of (`adding`, 0 to 1,000,000), and for a picture that is being decoded, or was when Drive ended, how often that began and did not end (`picture-` and the file's `id`, from 1) | One preferences file, `app.shkriuss.drive`, in Drive's private storage. No name of a file. A value that cannot be read or is outside its limits counts as missing: the order is by name, the trash waits 24 hours, the dialog shows once more, no line speaks of files that were being added, and the picture is tried again. |

The files of `core/security`, `core/crypto` and `core/backup` are as in
Water.

## Limits, defaults and units

| What | Limit or default |
|---|---|
| One file | At most 4 GB: 4,000,000,000 bytes |
| All files | No limit. 500 MB of the phone stay free: 500,000,000 bytes. |
| Files | At most 50,000, with those in the trash |
| Folders | At most 5,000, with those in the trash: "Drive keeps 5,000 folders." |
| Levels of folders | At most 20 |
| Files of one pick | At most 1,000 |
| Name | 1 to 255 characters |
| Trash | 30 days, of 24 hours each. Fixed. |
| Order of the lists | By name |

1. A count is not a limit of a value. A restore can bring more files, more
   folders and more levels. The counts stop only **Add files**, **New
   folder** and **Move**. **Restore** and **Undo** always work.
2. Sizes are stored in bytes and shown as Android shows sizes, in steps of
   1,000: "2.4 MB". Dates and times follow the phone's language, zone and
   12- or 24-hour setting.

## Reminders

None. Drive uses no alarm and shows no notification.

## When things go wrong

### Every stored value has limits

Every column above has its limits in its table, and two rules join values:
a folder is not in itself, and a deleted record is exactly in its wiped
form, and only a deleted one. Drive never writes a value outside them. A
restore refuses a record with a value outside them and rolls back
([Reading data version 1](#reading-data-version-1)).

### Stopped between two writes

The database is the truth. A stream is written before its record and
removed after its record is wiped. A stop leaves at most a stream or a
thumbnail that no record needs, and the next start removes it.

| Action | Writes, in order | If Drive stops in between |
|---|---|---|
| Add files | `adding`; for each file the part, the rename, the record and the thumbnail; after the last file the flush of the database; `adding` again when the line goes | Before the record, the next start removes the part or the stream, and the file is not added. After a power loss before the flush, the same can happen to a file whose record was written: Drive had not said yet that it was added. The files that waited are not added. The next start says that some may be missing ([Adding files](#adding-files), point 8). |
| New folder, rename, move, move to trash, **Undo**, **Restore** | One transaction | Nothing is half done. |
| Erase | One transaction; the streams and thumbnails; the cut of the write-ahead file | After the transaction they are erased. The next start does the rest. |
| A look at the trash | The phone-only file; then the erase | The next look erases. |
| The file key move | One transaction for each file; the thumbnails go; the end of the move | The next start goes on. |
| Save a copy | The document only | A copy cut short stays where you chose. Drive cannot tell. Save it again. |
| A restore | `trashFrom`; one transaction; the streams move in; the flush of the database; the sweep; `trashFrom` again | A file whose stream has not moved shows "Not on this phone". Restoring the same backup again brings it, also after the file was renamed, moved or trashed. After a power loss before the flush, the records can be gone, and the next start removes the streams: Drive had not said yet that the backup was restored. |

A restore writes `trashFrom` before its transaction too, so that the trash
waits its 24 hours also after a stop.

### A write fails

| What fails | What follows |
|---|---|
| Adding a file | The part or the stream is deleted, and the file is not added ([Adding files](#adding-files), point 10). The next file is tried. |
| The flush after the last file | Tried again. Then the line says that the originals must stay for now ([The line of adding](#the-line-of-adding)). |
| A new folder or a new name | Nothing changes. The dialog stays with what was typed: "Could not save the name. Try again." |
| Move, trash, **Undo**, **Restore**, **Erase** | Nothing changes: "Could not change your files. Try again." After an **Undo** that failed, that snackbar keeps **Undo**. |
| Erasing by age | Tried again at the next look. |
| Removing a stream or a thumbnail, or the cut of the write-ahead file | Tried again at the next start. Before a backup, a failed cut stops the backup. |
| A thumbnail | None is kept. The picture shows, and is made again the next time. |
| The note of a picture that is being decoded | It is decoded all the same. |
| The phone-only file | No file is added. A new order holds until Drive stops. The trash erases nothing by age at that look. |
| Reading a stream | The file's [state](#files-that-cannot-be-opened). |
| Writing a copy | As in [Notes](../notes/spec.md#a-write-fails). |
| Reading the database for a screen | `ShkErrorState`: "Could not open your files." |
| A backup or a restore | As in [Water](../water/spec.md#backup-and-restore-screens). A restore rolls back. |
| Moving a restored file in | As in [Notes](../notes/spec.md#a-write-fails): the records stay, and the restore says that some files could not be moved in. |
| The flush after a restore | Tried again. Then the restore says that the backup must stay for now ([After a restore](#after-a-restore), point 2). |
| The PDF process ends or gives no answer within 30 seconds | "Drive cannot show this file." |

A full phone can refuse also the write that erases. The 500 MB that Drive
keeps free make that rare.

### A press twice or late

| Press | What follows |
|---|---|
| **Add files**, **Save a copy**, twice | One picker. One copy at a time. |
| **Save** in a dialog, **Move here**, **Move to trash**, **Restore**, **Erase**, twice | One press at a time: one change. |
| **Undo** twice, or after the items changed again | Once, and only on the items whose change number is still the one the move to the trash gave them. |
| **Erase** after the trash changed meanwhile | It erases the items it asked about that are still in the trash, with what is in them now. |
| **Restore** on an item that was just erased by age | Nothing. The row goes. |
| **Move here** after the target went away | "Could not change your files. Try again." |
| **Stop** after the last byte | The file is added, if its record is being written already. |
| A tap on an item that went away in that moment | Nothing opens. The row goes. |
| A picked file that arrives after its folder went into the trash | It is added on the first level. |
| **Make a backup** or **Restore a backup** while files are added or a copy is saved | "Drive is busy with files. Try again when it is done." |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| Another time zone | Days and times show in the new zone. The 30 days count real hours, so nothing moves. |
| The clock is set ahead by more than 24 hours | The trash erases only what was 30 days old at the last look, and then waits 24 hours before it erases by age ([The trash](#the-trash), point 4). A clock that stays wrong for longer than that erases what is 30 days old by that clock. |
| The clock is set back | The trash waits 24 hours, and an item stays longer. One that was trashed under a clock far ahead stays until then, or until you erase it. It says "30 days left". |
| The clock is far behind when you move something to the trash | Once it is right again, the item can be erased after one day instead of 30. |
| A file added under a wrong clock | It keeps that day. |
| Midnight while a screen is open | "12 days left" follows within the hour. |

## The recovery key

As in [Tasks](../tasks/spec.md#the-recovery-key): only a backup, a restore
or the app lock needs it. Files do not: they use the random key until
then, and [the file key move](#before-the-recovery-key-the-file-key-move)
follows the setup.

Until Drive has a backup in another place, a lost or broken phone means
lost files, and so does removing the app. The user guide says so at its
top.

## Backup contents

Drive follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).
Two types, named after their tables. The record fields travel in the
container. Deleted records are there only wiped. Numbers are big-endian.
An ID is 16 bytes, as the
[container writes one](../../architecture/backup-format.md#record), and 16
zero bytes for `""`. A null time is -1. Each stream is a File entry under
its file's `id`, byte for byte.

`folder`, 26 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `parentId` |
| 16 | 8 | `trashedAt`, int64 |
| 24 | 2 | n, the name's length in bytes, 1 to 1,020, or 0 when wiped |
| 26 | n | `name`, in UTF-8 |

`file`, 45 + t + n + k bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `folderId` |
| 16 | 8 | `size`, int64 |
| 24 | 8 | `modifiedAt`, int64 |
| 32 | 8 | `trashedAt`, int64 |
| 40 | 1 | t, the type's length, 3 to 127, or 0 when wiped |
| 41 | t | `mimeType`, in ASCII |
| 41 + t | 2 | n, the name's length in bytes, 1 to 1,020, or 0 when wiped |
| 43 + t | n | `name`, in UTF-8 |
| 43 + t + n | 2 | k, the wrapped key's length, 50 to 1,024, or 0 when wiped |
| 45 + t + n | k | `wrappedKey`, exactly as in the row |

The folder "Trip" on the first level, with the ID
`6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b`, and in it `ticket.jpg` of
2,400,000 bytes, last changed on 16 November 2026 at 09:30 UTC (the
wrapped key, 173 bytes, cut short here):

```text
00000000000000000000000000000000 ffffffffffffffff 0004 54726970
6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 0000000000249f00 000001a1e3b125c0 ffffffffffffffff 0a 696d6167652f6a706567 000a 7469636b65742e6a7067 00ad 53484b010401…
```

Wiped, a folder and a file:

```text
00000000000000000000000000000000 ffffffffffffffff 0000
00000000000000000000000000000000 0000000000000000 ffffffffffffffff ffffffffffffffff 00 0000 0000
```

### Writing

1. First the sweep. Then one read of the database gives every record of
   both tables and the list of files. After the records come the streams
   of the files that are not deleted, also those in the trash. No file is
   added or erased while a backup is written, so this is the one snapshot
   that the format asks for.
2. A file whose stream is not on the phone, is not as long as its size
   says, or was found damaged since Drive started, is left out and counted,
   as in [Notes](../notes/spec.md#writing), point 4. Its record goes in.
3. The dialogs show a progress bar and the percent, and the screen stays
   on. They have a button, **Stop**:

   | When | What follows |
   |---|---|
   | While it writes | "Backup stopped", "No backup was made. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with Restore a backup first." |
   | While it checks what it wrote | "Backup written, not checked", with Water's words |
   | While a restore reads and checks | "Restore stopped", "Nothing in Drive has changed." |
   | Once a restore writes | There is no **Stop**. |

4. When writing fails, the words are Water's, with one more sentence:
   "Some memory cards take no file over 4 GB."
5. A backup is as large as all the files together, those in the trash too.
   Every backup holds everything again.
6. What happens when you leave Drive meanwhile is in
   [Long work](../../architecture/large-files.md#long-work).

### Reading data version 1

Drive's `restore` takes the records in one transaction, through
`RecordWriter.takeFromBackup`. It rolls back at any of these:

- another type name, or a length other than its fields give;
- a name that is not UTF-8;
- any value outside the limits of [the tables](#data), with
  [the rules that join two values](#every-stored-value-has-limits);
- a record time outside its limits
  ([data.md](../../architecture/data.md#records-from-a-backup));
- a record ID that is not a version 4 UUID, which `takeFromBackup` does
  not check, or an ID that is there twice in one type;
- a File entry whose ID is not a `file` of the backup, belongs to a deleted
  one, comes a second time, or whose length is not that of a stream of its
  `size`.

A folder that a record names and that is not in the backup is no reason to
refuse: [Where an item shows](#where-an-item-shows) has a place for it.

### After a restore

1. Before anything is put aside, Drive compares the backup's length with
   the free room ([Room](../../architecture/large-files.md#room), point
   4): "Not enough room on the phone", "The backup is whole. It was made on
   26 December 2026, 14:05, and holds 1,204 files and 37 folders. A restore
   needs free room for about the size of the backup. Free 13 GB more, then
   try again. Nothing in Drive has changed."
2. A stream moves in for every file that is not deleted now and has no
   whole stream here, whichever of the two records is the newer one
   ([Backup](../../architecture/large-files.md#backup), points 4 and 5).
   Then Drive flushes the database, sweeps, and only then says "Backup
   restored". If the flush fails, it says so with one more sentence: "The
   phone could not confirm that everything is saved. Keep the backup for
   now."
3. The trash waits 24 hours before it erases by age.
4. What was moved, renamed or trashed after the backup stays so, since the
   newest edit wins. What was erased here stays erased, but for an item
   that another copy of Drive changed after that.
5. The thumbnails come as the rows show.

### Size

The folder "Trip" takes 39 + 6 + 30 = 75 bytes in the body. The record of
`ticket.jpg` takes 39 + 4 + 238 = 281, and its File entry 25 bytes and the
stream, 2,400,093.

## Sync

Version 1 of Drive does not sync, by the owner's decision. Sync comes for
Drive and Photos together, as a step of its own.

1. Settings has no section Sync. Drive has no courier provider, and its
   database no `sync_` tables. The version that syncs adds them, as
   [Notes](../notes/spec.md#as-in-water-and-tasks) did.
2. No stored file has to change for it, and no layout of a record. What
   must be decided first, such as how the trash erases by age on several
   phones, is in
   [What sync needs first](../../architecture/large-files.md#what-sync-needs-first).
3. The Sync app does not list Drive.

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no network (hard rule 4), no storage, no
   notifications, no camera, no foreground service. Files come and go
   through the system pickers only.
2. The manifest rules of Water: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
   and the receiver of `androidx.profileinstaller` removed, Android's own
   backup and device transfer off.
3. The manifest says that Drive takes every kind of video that Android
   can convert, HEVC and HDR
   (`android.media.PROPERTY_MEDIA_CAPABILITIES`). Without it, Android may
   hand Drive a converted video in place of the original.
4. Exported: `DriveActivity`, and the handover screen and status provider
   of `core/security`, authority `app.shkriuss.drive.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)).
   `DriveActivity` has no intent filter but the launcher's, and takes no
   file from another app.
5. Not exported: the service of
   [the PDF process](../../architecture/large-files.md#the-pdf-process),
   and two receivers registered at runtime: the screen-off receiver of the
   app lock, and one that hears that headphones were pulled out, only while
   something plays.
6. The app lock screen leaves out "Show the text in notifications", as in
   Notes.

## TalkBack

As in Water and Notes, and:

1. A row is one item: "ticket.jpg, picture, 2.4 megabytes, added 16
   November 2026", "Trip, folder, 12 items", or with its state. Its actions
   are those of its menu, and "Choose". A thumbnail has no label.
2. While something is chosen, a row says "chosen" or "not chosen", and the
   number in the top bar is announced as it changes.
3. When a folder opens, its name is announced.
4. **Play** and **Pause** say what they do. The slider reads "42 seconds of
   3 minutes 10 seconds". The controls never hide by themselves.
5. A picture reads its file's name, with "Zoom in" and "Zoom out". A page
   of a PDF reads "Page 3 of 12", with the same two. TalkBack cannot read
   what is on the page ([Open](#open)).
6. "Adding 3 of 12" is announced when a file starts, not at each step of
   the bar. The progress dialogs read their percent.
7. In the trash, a row reads its name, its size and the days left.
8. Errors under a field, the line of adding, the snackbars and "No files
   match" are announced.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/crypto` | Reading a file stream from the middle ([Reading from the middle](../../architecture/large-files.md#reading-from-the-middle)), and both new uses in [crypto-design.md](../../security/crypto-design.md). It needs the final review. |
| `core/photos` | The file part counts against the size the picker gave, watches the free room, and can be stopped. New beside the photo part: thumbnails, and the player. |
| `core/backup` | Before a restore puts anything aside, a check of the free room against the document's length, which an app with files names. An optional **Stop** in the dialogs. The format does not change. |
| `core/design` | A top bar and rows for choosing several, if `ShkTopBar` and `ShkListItem` do not do it as they are. Icons for the kinds of files. |
| `android/settings.gradle.kts` | The include lines of Drive's two modules, with the owner's sentence |
| The APK rules check | Drive's allow list of the two permissions, with the owner's sentence |

1. Samples in the Catalog, tests and screenshots, as for every component.
   For the apps that are there, nothing changes.
2. Before Drive is built, the code moves of
   [ADR 0054](../../adr/0054-repeated-app-code-moves-into-core.md) that
   come first must be done. `core/photos` is there.

## Out of scope for version 1

- Sync, and files that are only on the server.
- **Open with** another app, sharing, and taking shares from other apps.
  The rules of the suite allow only the pickers.
- Adding a whole folder at once, saving several files or a folder at once,
  zip files.
- Deleting the original after adding it.
- Editing contents, versions of a file, a new version in place of an old
  one.
- Selecting text, search in the contents, links and forms in a PDF, a PDF
  with a password, printing.
- Playing while Drive is not on the screen, lists of songs, subtitles,
  casting, picture in picture.
- A grid, tags, colours, favourites, the same file in two folders, finding
  copies.
- Taking a photo, scanning, writing a text.
- A backup of only what is new, a choice of what goes into a backup, long
  work that goes on when you leave.
- A lock for one folder, encrypted names, hiding files.
- Widgets, tiles, shortcuts, Wear OS, Georgian, "restore as it was".

## Decided by the owner

The app's rules: streaming encryption for large files, encrypted
thumbnails, import and export only through the system pickers, no storage
permission, and a storage design first. The owner asked this page to give
every value its limits, and to say what happens when Drive stops between
two writes, when a write fails, when a press comes twice or late, and when
the clock or the time zone changes
([When things go wrong](#when-things-go-wrong)). And four answers:

1. **No sync in version 1.** It follows as a step of its own, for Drive and
   Photos together ([Sync](#sync)).
2. **One file has at most 4 GB**, and the total has no limit but the
   phone's free room.
3. **Deleted items go to a trash for 30 days** and are then erased. The
   trash can be emptied at any time ([The trash](#the-trash)).
4. **Names of files and folders** have only Android's own encryption, as the
   text in the other apps. Contents and thumbnails have Drive's too.

The plan that came with these questions, and that the owner let stand,
also had: folders inside folders and search; the original stays until you
delete it; pictures, video, sound and text open inside Drive, and PDF if
its reader can be kept away from the keys; **Save a copy** as the only way
out; rename and move, but no editing; one backup file with everything,
with the screen on; and the two permissions of Notes.

## Assumptions

Choices this page made without a decision by the owner on that point.

1. Limits: 50,000 files, 5,000 folders, 20 levels, 1,000 files of a pick, a
   name of 255 characters, 50 MB for a picture and 1 MB for a text that
   shows.
2. 500 MB of the phone stay free.
3. No two items of a folder get the same name in Drive. A taken one gets a
   number when a file is added, moved or restored, and is refused when you
   type it.
4. An item whose folder is gone shows on the first level, and so does one
   folder of a ring.
5. The trash waits 24 hours after a jump of the clock, after a restore, and
   after more than 24 hours without a look, as
   [The trash](#the-trash), point 4, says.
6. Nothing opens from the trash. Restore it first.
7. The files in the trash are in a backup, and count in the limits of
   files.
8. The day the original last changed is stored, since it cannot be found
   out later.
9. A file that ends before the size its provider gave is not added.
10. A dialog says once that the original stays.
11. Video and sound start with a tap and stop when Drive leaves the screen.
12. The order of the lists is one choice for all folders, on this phone.
13. A fixed binary content. The type names are the table names.
14. The words of every screen, dialog and snackbar.

## Open

1. **PDF.** Whether Android lets the isolated process read a file through
   Drive must be shown on the emulator
   ([The PDF process](../../architecture/large-files.md#the-pdf-process)).
   If not, PDFs open as any other kind of file, with **Save a copy** only.
2. **TalkBack in a PDF.** Android's renderer can give the text of a page.
   Version 1 does not use it.
3. **Speed at the limits.** With 50,000 files, a search reads every name.
   How long that takes, and how long an erase of a large folder takes, is
   not measured.
4. **A damaged database.** The files put aside with it take their room
   until you delete them in Settings. On a phone that is more than half
   full, there may be no room to restore a backup before that.
5. **Damage that nobody has seen since Drive started.** A stream of the
   right length counts as whole until Drive reads the damaged place. Until
   then a restore does not replace it, and a new backup takes the damage
   over without a word. To heal a damaged file: open it, so that Drive says
   that it is damaged, and then restore a backup that holds a good copy.
   The user guide says so, and advises to keep an older backup too.
6. **Backups made before an erase** still hold the erased files. The user
   guide says so.
7. **One ID in two record types**, as Tasks' open item 6.
8. **A new recovery key**, as in [Notes](../notes/spec.md#open), point 9.
