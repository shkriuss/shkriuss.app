# Notes: specification

What Notes does, screen by screen, what it stores, how it keeps files,
what happens when something goes wrong, and what goes into its backup.
Where Water or Tasks already decided a part, this page links to
[Water's specification](../water/spec.md) or
[Tasks' specification](../tasks/spec.md) and says only what differs. If
this page is wrong, or silent on something that is not small, the fix is
a change to this page first, agreed with the owner.

- Package `app.shkriuss.notes`. App name in keys and backups: `notes`.
  Modules `android/feature/notes` and `android/app/notes`.
- Notes is the first app that stores files. It answers what
  [crypto-design.md](../../security/crypto-design.md#open-questions)
  (question 13) and
  [backup-format.md](../../architecture/backup-format.md#open-questions)
  (questions 3 and 4) leave to that app.
- One decision record comes from this page:
  [0042](../../adr/0042-wiping-the-content-of-deleted-records.md), the
  wipe of a deleted record's content.
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Notes is for

Notes keeps what you write, with simple formatting and files you attach,
and finds it again with search. It keeps everything on your phone, with
no account and no network, and encrypts every file.

## At a glance

| Part | Choice |
|---|---|
| Screens | Notes, with search and one note open; the image view; Settings |
| Stored | Notes and the records of their files, in two tables, `note` and `attachment`. Each file in a file of its own, encrypted with its own key. |
| Formatting | Marks in the text: headings, bold, italic, bullets, numbers, checklists. Shown styled as you type. |
| Files | Any kind, through the system picker. At most 25 MB each, 20 per note, 1 GB in all. |
| Leaving Notes | Images show inside Notes. Any file can be saved out with **Save a copy**. Nothing else. |
| Search | Titles, text and file names, as you type |
| Saving | Automatic: a second after you stop typing, and when the note closes |
| Deleting | With **Undo**. Then the text and the files are wiped. |
| Reminders | None |
| Backup | Data version 1. Two record types and the files. A progress bar, and the screen stays on. |
| Sync | Off at first. Every note and file, through the Sync app. A file of a deleted note goes with the note's time ([Sync](#sync)). |
| Permissions | The two of `core/security`. No notifications, no network, no storage. |

## As in Water and Tasks

| Part | What differs in Notes |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `NotesActivity`. Two destinations: **Notes** (the start) and **Settings**. Back from an open note goes to Notes; from the image view, to its note. |
| [Settings screen](../water/spec.md#settings-screen) | Backup, Sync, Security and About, as in Tasks, and the section [Files](#settings). |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Notes": "It holds 42 notes and 12 files." The file: `notes-2026-11-24.shkbackup`. A progress bar in place of the circle ([Writing](#writing)). |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Notes keeps its own list and texts, as Tasks does. |
| [The database](../water/spec.md#the-database) | `notes.db`, version 2, the tables [`note`](#table-note), [`attachment`](#table-attachment), `change_counter` and the seven `sync_` tables. Version 2 adds the `sync_` tables: the step from version 1 creates them empty and changes no record. |
| [A damaged file](../water/spec.md#a-damaged-file) | The same, for `notes.db`. "Water" becomes "Notes", "drinks" becomes "notes", with no words about reminders. The folder of the [streams](#files) goes aside with `notes.db`: a sweep beside an empty database would delete them. So "Start empty?" says "Notes starts with no notes and no files", and "The damaged file and your attached files stay on this phone until you delete them in Settings." The other dialog says "It holds the notes and the attached files you had until ...". The size in Settings counts both. `notes.db` also counts as damaged if it is empty or gone while a stream is still on the phone. The words are then: "The file with your notes is empty or gone", "Your attached files are still on this phone. Notes deleted nothing." and "Until you choose, you cannot use Notes."; in "Start empty?", "Your attached files stay on this phone until you delete them in Settings."; and in the other dialog, "It holds the attached files you had until 22 December 2026, and can also hold your latest notes. Notes cannot open them. Delete it once you have your notes back. You cannot undo this.", as the write-ahead file goes aside too, if one was left. With no stream on the phone, it is as in Water: Water's words if the write-ahead file is left, and Water's words if nothing is, with "Notes starts with no notes and no files" in "Start empty?". |
| [Files](../water/spec.md#files) | Replaced by [Files](#files). Notes stores files, so it never finishes a pending file key move at once. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Notes shows no notifications. |
| [Permissions](../water/spec.md#permissions) | See [Permissions](#permissions). |

## Words used on this page

- **Note.** A title and a text, and the files attached to it. A **shown**
  note is one that is not deleted.
- **File.** One attached file: its `attachment` record, and its
  **stream**, the encrypted bytes on the phone (blob kind 2 of
  [crypto-design.md](../../security/crypto-design.md#kind-2-file-stream)).
  A shown file is not deleted, and its note is shown.
- **Marks.** The characters in the text that give it its formatting,
  such as `**` for bold.
- **Last change.** The note's `updatedAt`. Adding or removing one of its
  files writes the note too ([Table `note`](#table-note)).
- **Wipe.** Clearing the content of a deleted record, and removing its
  stream ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
- **Characters** are Unicode code points.

## Screens

### Notes

1. Top bar: "Notes". Under it a field, **Search notes** ([Search](#search)).
2. The shown notes, by last change, newest first. Ties: `createdAt`, then
   `id`. With a pinned note, two sections, **Pinned** and **Other
   notes**; without one, no heading.
3. A row is a `ShkCard`: the title; up to two lines of the text, marks
   removed and line breaks as spaces, cut with "…"; then the last change
   and the number of files: "14:05 · 2 files". With no file, only the
   last change: "14:05". A date shows as in Tasks, "Mon 16 Nov", with
   its year when it is not this year. With no title, the first line of
   the text is the title; with neither, "Empty note". A row keeps the
   first 1,000 characters of the text for its two lines, and of a first
   line that is its title. So the list never holds a whole text.
4. A tap opens the note: in place under 840dp, with Back. From 840dp,
   `ShkListDetailScaffold`: the list, 360dp wide, and the open note
   beside it, or "Choose a note.". The card of the open note is marked
   as selected, and TalkBack reads "selected".
5. With no note: `ShkEmptyState`, "No notes yet", "Tap New note to write
   one."
6. A floating button, **New note**. At 5,000 shown notes it shows the
   snackbar "Notes keeps 5,000 notes. Delete some to add more."

### Search

1. What you type filters the list, 300 ms after you stop. A note matches
   when its title, its text or the name of one of its shown files holds
   what you typed. Case is ignored: both sides are lower-cased by
   Unicode's rules. Nothing else is folded: "e" does not match "é".
   Marks are text.
2. The rows keep their order and sections. Under the title they show the
   first line of the text that matches, as it is stored, with the match
   in bold, or "File: ticket.jpg" for a match in a file name only. A
   search with a line break, pasted, matches a text that holds it, each
   line break counted as a text keeps it: the row shows the line where
   the match starts, in bold from the match to the end of that line. A row keeps 1,000 characters of that line,
   from where it shows it, and a match that goes on past them is in
   bold to their end. A match in the title only shows the row as in the
   list, with the match in bold in the title.
3. With no match: "No notes match “rent”.", announced by TalkBack.
4. Back with text in the field clears it. The field asks the keyboard
   not to learn. Nothing of a search is stored.

### A note

1. Top bar: Back, under 840dp; **Add a file**, an icon button; a menu
   with **Pin** or **Unpin**, and **Delete note**.
2. **Title**: one line, in the title style, with the hint "Title". Enter
   moves to the text.
3. **Text**: as many lines as it needs, with the hint "Note", formatted
   as you type. While it has the focus, the formatting bar sits above
   the keyboard ([Formatting](#formatting)).
4. **Files**: under the text, the heading "Files" and one row per shown
   file, oldest first (`createdAt`, then `id`): a small image for an
   image that can be shown, a file icon otherwise; the name; under it
   the size, "2.4 MB", or why it [cannot be opened](#files-that-cannot-be-opened);
   at the end a **More** button with **Save a copy** and **Remove**. A
   tap on an image opens the [image view](#the-image-view), also on an
   image that [ended Notes](#an-image-that-ends-notes) and so has the file
   icon; on another file, the same menu. While a file is added, its row
   says "Adding ticket.jpg", with a `ShkProgressBar` once the picker gives its size.
5. A new note opens with the keyboard in the text. A note that exists
   opens at its top, with no keyboard. Both fields ask the keyboard not
   to learn what is typed, as the titles of Reminders and Tasks do.
6. A change that would pass a [limit](#limits-and-defaults) is refused,
   and the field keeps what it had, with the words under it until the
   next change: "A title has at most 200 characters." or "A note has at
   most 100,000 characters."
7. Line breaks are stored as `\n`; `\r\n` and `\r` become `\n`, and in the
   title a space. Tabs stay in the text. Other control characters are
   removed from what is typed or pasted. Spaces at both ends of the
   title are removed when it is saved.
8. **Delete note** closes the note, with the snackbar "Note deleted" and
   **Undo**. Its files go with it. **Pin** and **Unpin** move the note
   between the sections at once.
9. If a restore or sync deletes the note while it is open, it closes. A
   new version that sync brings shows as
   [An open note](#an-open-note) says.

### Saving

1. There is no Save button. Notes saves a note one second after the last
   change, at least every 10 seconds while changes go on without a
   pause, and when the note closes, another note opens, or Notes leaves
   the screen or locks. Each save is one transaction. A save with no
   change writes nothing.
2. A new note writes nothing until it has a title, a text or a file.
3. A note that is empty when it closes, with no title, text or file, and
   no file being added to it, is deleted and wiped, with no snackbar:
   nothing is lost. Only if no file was ever added to it, here or on
   another phone (its `fileChanges` is 0): a note whose files are still
   on their way through sync stays, and so does a note whose files were
   all removed. It shows as "Empty note" until it is deleted
   ([Decided by the owner](#decided-by-the-owner), point 19).

### The image view

1. It takes the place of the note, in the same pane. Top bar: Back, the
   file's name, and a menu with **Save a copy** and **Remove**. A name
   taller than two fifths of the window, as 255 letters at a large font
   size, scrolls in its place, so the image keeps the rest.
   **Remove** goes back to the note, with the snackbar "File removed"
   and **Undo**.
2. The image fits the pane. Pinch to zoom from 1× to 5×, drag to move it
   while zoomed, double tap to switch between 1× and 2.5×.
3. While it is decoded: `ShkLoadingState`. When it cannot be shown:
   "Notes cannot show this image.", with the button **Save a copy**.
4. When the image [ended Notes](#an-image-that-ends-notes) before: "Notes
   closed while it opened this image.", with the buttons **Save a copy**
   and **Open anyway**. **Open anyway** decodes it now.

### Settings

As in Tasks, with one more section, **Files**, above Backup: one line
that is not a button, "12 files, 120 MB of 1 GB", or "No files". It
counts the shown files, as the limit does: a file whose note sync has
not brought yet is not counted.

## Formatting

Marks are plain characters of the text, as in Markdown. Notes knows
these, and nothing else:

| Mark | Where | Meaning |
|---|---|---|
| `# ` | At the start of a line | The line is a heading |
| `- ` | At the start of a line | A bullet |
| A number from 1 to 99,999, `.`, a space | At the start of a line | A numbered item. A text of 100,000 characters never needs a higher one. |
| `- [ ] ` | At the start of a line | An open checklist item |
| `- [x] ` or `- [X] ` | At the start of a line | A done checklist item |
| `**text**` | Inside one line | Bold |
| `*text*` | Inside one line | Italic |

1. A line mark counts only at the very start of the line. A checklist
   mark is read before a bullet.
2. An inline mark counts when the opening mark is followed by a
   character that is not a space, the closing one follows such a
   character, and both are on one line. The nearest closing mark counts.
   `**` is read before `*`. Marks inside a heading count.
3. As you type, the marks show in the secondary text colour, a heading
   line in the heading style, bold and italic as such, and the text of a
   done item in the secondary colour, struck through. Showing never
   changes the text.
4. The formatting bar: one row of 48dp icon buttons that scrolls sideways
   when it does not fit. They act on each line that the cursor or the
   selection touches:
   - **Heading**, **Bulleted list**: add the mark, or remove it when every
     such line has it. A line mark replaces another one.
   - **Numbered list**: numbers the lines 1, 2, 3, or removes the marks
     when every such line is numbered already.
   - **Checklist**: a line that is not an item becomes an open item; an
     open item is ticked; a done item is opened again.
   - **Bold**, **Italic**: put the marks around the selection, or take
     them away when they are exactly around it. With no selection, both
     marks go in at the cursor, and the cursor between them. A selection
     over several lines is marked on each line: around the selected text
     of the line, after its line mark and without the spaces at either
     end. A line with no such text gets no marks, and a line marked
     already keeps its marks. When every such line is marked, the marks
     are taken away from all of them.
5. Enter at the end of a bullet, a numbered item or a checklist item
   starts the next line with the same mark: the next number, an open
   box. Enter on an item with no text after its mark removes the mark.
   Enter after item 99,999 starts a line with no mark.
6. A tap on the box of a checklist item, `[ ]`, `[x]` or `[X]`, ticks it or
   opens it again. The cursor does not move.

## Data

### Table `note`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `title` | `TEXT NOT NULL` | The title | 0 to 200 characters, one line, no space at either end, no control character |
| `body` | `TEXT NOT NULL` | The text, with its marks | 0 to 100,000 characters. No control character but `\n` and tab. |
| `pinned` | `INTEGER NOT NULL` | 1 if pinned, 0 if not | 0 or 1 |
| `fileChanges` | `INTEGER NOT NULL` | How many times a file of the note was added, removed or brought back | 0 to 2,147,483,647 |

Index on `updatedAt`, for the order of the list.

Each add, remove or **Undo** of a file raises `fileChanges` by one, in
the transaction that writes the file. When **Undo** brings back a
deleted note with its files, the note's own restore is that write. A
file that is added or comes back is written after its note and takes
the note's very `updatedAt`
([A file of a deleted note](#a-file-of-a-deleted-note), point 2). So
the note's `updatedAt` always moves with its files, and a restore that
compares a note's times also sees its files' changes: a deletion of the
note made elsewhere before a file was added is older, and does not win.
After 2,147,483,647 it goes back to 0, so each change still writes the
note.

### Table `attachment`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `noteId` | `TEXT NOT NULL` | The `id` of its note | 36 characters, lower case, a version 4 UUID |
| `name` | `TEXT NOT NULL` | The file's name, as the picker gave it | 1 to 255 characters, one line, no space at either end, no control character |
| `mimeType` | `TEXT NOT NULL` | Its type, as the picker gave it, such as `image/jpeg` | 3 to 127 characters, type `/` subtype, of lower-case ASCII letters, digits and `!#$&^_.+-` |
| `size` | `INTEGER NOT NULL` | Its length in bytes, before encryption | 0 to 25,000,000 |
| `wrappedKey` | `BLOB NOT NULL` | Its file key, wrapped (blob kind 4 of [crypto-design.md](../../security/crypto-design.md#kind-4-wrapped-file-key)) | 50 to 1,024 bytes, starting with `53 48 4B 01 04` |

1. Index on `noteId`.
2. A file is added or removed, never edited. So its key and its stream
   never change.
3. Deleting a note marks its shown files deleted in the same
   transaction. **Undo** brings both back.

### The wiped form

A deleted record keeps its content only until it is
[wiped](#removing-a-file-and-the-wipe). Then its content is:

| Table | Wiped content |
|---|---|
| `note` | `title` `""`, `body` `""`, `pinned` 0, `fileChanges` 0 |
| `attachment` | `noteId` kept, `name` `""`, `mimeType` `""`, `size` 0, `wrappedKey` empty |

1. The wiped form of a note is within the limits of `note`: an empty
   note that is not deleted is a good record. The wiped form of a file
   is not within the limits of `attachment`, so a file that is not
   deleted is never in it.
2. A deleted record keeps content within the limits above, or is exactly
   in the wiped form. A deleted file that is partly wiped is refused.
3. The wipe keeps the four record fields, `updatedAt` too, and gives a
   new change number.

### On this phone only

| What | Where |
|---|---|
| The stream of each file, named by the file's `id`, and `<id>.part` while one is written | The folder `attachments/` in Notes' no-backup files folder |
| A stream while the Sync app fetches it | The folder `shk-sync-fetch/` in Notes' no-backup files folder ([Streams](#streams)) |
| The state of sync on this phone | The seven `sync_` tables in `notes.db` ([ADR 0044](../../adr/0044-sync-tables-in-each-data-app.md)) |
| For an image that is being decoded, or was when Notes ended: how often that began and did not end, 1 or 2 ([An image that ends Notes](#an-image-that-ends-notes)). A value that cannot be read counts as missing: the image is tried again. | The preferences file `app.shkriuss.notes`, `picture-` and the file's `id` |

The files of `core/security` and `core/crypto` are as in Water.

## Limits and defaults

| What | Limit or default |
|---|---|
| Notes | At most 5,000 shown notes made in Notes |
| Title | 0 to 200 characters |
| Text | 0 to 100,000 characters |
| Files per note | At most 20 |
| One file | At most 25 MB: 25,000,000 bytes |
| All files | At most 1 GB: 1,000,000,000 bytes, of shown files |
| File name | 1 to 255 characters. A longer one keeps its first 255. |
| An image that shows | At most 200 million pixels. A larger one is a file like any other. |
| A row of the list | Keeps the first 1,000 characters of its note's text |
| Pinned | Off for a new note |
| Saving | One second after the last change, and at least every 10 seconds while typing goes on |

A count is not a limit of a value: a restore can bring more notes, more
files in a note, or more than 1 GB. The counts stop only **New note** and
**Add a file**. **Undo** always brings back what its action deleted,
also when a count then passes its limit.

Units: sizes are stored in bytes and shown as Android shows sizes, in
steps of 1,000: "2.4 MB". Times are the record times, shown in the
phone's time zone and format.

## Files

### Adding a file

1. **Add a file** opens Android's "open document" screen for any type,
   several files allowed. Notes keeps no lasting permission.
2. Adds run one at a time in all of Notes, in the order the files were
   picked, also across notes. Each add checks the counts when it starts:
   "A note holds at most 20 files. 3 files were not added." or "Notes
   keeps 1 GB of files. Remove some to add more." So two adds never pass
   a count together. At most 42 files of one pick are looked at and
   tried, twice the 21 that wait at a time, one more than a note holds.
   The files past them are told with the same words: "A note holds at
   most 20 files. 30 files were not added."
3. It reads the name and the type from the picker. In this order: line
   breaks and control characters become spaces, the name keeps its first
   255 characters, spaces at both ends go, and a name that is then empty
   becomes "File". A type outside the limits becomes
   `application/octet-stream`.
4. It reserves the file's `id`, makes and wraps a new file key for that
   `id`, and encrypts the picked bytes into `<id>.part`, counting them.
   The count is the size, not the one the picker reports. If the picker
   gave a size and fewer bytes came, the file came incomplete. The part
   is deleted and the file is not added, because the user may delete the
   original next: "Could not read ticket.jpg. Pick it again." More bytes
   than the picker said are taken. At 25,000,001 bytes it stops and
   deletes the part: "ticket.jpg is larger than 25 MB." When the count
   takes all files past 1 GB, it stops the same way, with the words of
   point 2.
5. It closes the stream, flushes the file, renames it to `<id>` and
   flushes the folder. Then one transaction writes the record and the
   note: it raises the note's `fileChanges`, or makes the note if it was
   a new one with nothing in it yet. That transaction
   first checks that the note is still shown. If it was deleted while
   the file was copied, nothing is written, the stream is deleted at
   once, and Notes says "The note was deleted. The file was not added."
   So no file of a deleted or wiped note is ever written. The key is made
   before the copy starts, so a lock or a screen that turns off does not
   stop it ([crypto-design.md](../../security/crypto-design.md#keys-in-memory)).
   Adding goes on when the note closes. The files of a batch that have
   not started yet start only while Notes is on the screen and the gate
   is open, because no new file key is made otherwise. They wait in the
   view model until then.
   After the last file of a batch, and before the rest of a batch waits,
   Notes checkpoints the write-ahead file: only then are the records of
   the added files flushed to storage. The row of the last file goes
   after that, because the user may delete the originals next. A
   checkpoint that cannot finish is tried again in the background, and
   the row does not wait for it.
6. With the app lock on and set to lock when Notes leaves the screen,
   the picker locks Notes. The picked files wait in the view model until
   the gate is open again
   ([security-screens.md](../../architecture/security-screens.md#pickers-and-the-share-sheet)).
   If Android stopped Notes meanwhile, the read can fail: "Could not read
   ticket.jpg. Pick it again."

### Showing an image, and saving a copy

1. A file is an image when its type starts with `image/`, Android's
   `ImageDecoder` reads it, and it has at most 200 million pixels. It is
   decoded from the stream in memory, at
   the size it shows at, when its row or the image view shows. Decoded
   images are dropped when their note closes and when Notes locks.
   Nothing Notes decodes is written anywhere.
2. **Save a copy** opens Android's "create document" screen with the
   file's name and type. Notes writes the file there, decrypted, byte
   for byte as it was picked, in the mode that cuts off old content,
   under the dialog "Saving a copy" with a progress bar. Then the
   snackbar "Copy saved".
3. A copy is the one way a file leaves Notes. It holds all the picked
   file held, such as where a photo was taken. Notes never reads or
   changes that.

### An image that ends Notes

A small image can be made so that it takes gigabytes of memory to
decode. Android then ends Notes. Nothing stored is lost, but a note with
such an image would end Notes each time it opens. The limit of pixels
does not find every such image, so Notes does as
[large-files.md](../../architecture/large-files.md#a-picture-that-fills-the-memory)
says:

1. Before Notes decodes an image, it writes on the phone that it does,
   and takes that away when the decoding has ended, with an image or
   without.
2. If Notes ended twice while it decoded an image, it does not decode it
   by itself again. The row shows the file icon, and a tap opens the
   [image view](#the-image-view), which offers **Save a copy** and **Open
   anyway**.
3. If **Open anyway** shows the image, or Android refuses it, Notes
   decodes it by itself again from then on.
4. The file is never changed or deleted for this. It stays in the note,
   in backups and in sync.

### Files that cannot be opened

| State | The row says | It offers |
|---|---|---|
| The stream is not on this phone | "Not on this phone" | **Remove** |
| The keys cannot be used now: the app lock was reset, or a keyset file is damaged | "Notes cannot open its files now. Open Recovery key in Settings." | **Remove** |
| The key was given up ([crypto-design.md](../../security/crypto-design.md#a-damaged-keyset-file)), or needs another recovery key | "This file can no longer be opened" | **Remove** |
| The wrapped key or the stream is damaged, cut, or of the wrong length | "This file is damaged" | **Remove** |

1. Notes finds the state when it shows the row, from the stream on the
   phone and from what `FileCrypto` answers. Only a stream that is
   certainly missing, or certainly of another length, counts as that: a
   look at the storage that fails says nothing against the file. A
   stream is checked segment by segment as it is read, and is whole only
   when it has ended without an error. A copy that meets damage stops, and
   the document stays, as
   in [A write fails](#a-write-fails): "This file is damaged. Part of it
   may be in the place you chose. Delete it there." A document that
   Notes had not started to write, and that the storage app does not say
   is empty, stays as it was: "This file is damaged. No copy was saved."
2. Such a file counts in the limits until it is removed.

### Removing a file, and the wipe

1. **Remove** marks the file deleted and raises its note's
   `fileChanges`, in one transaction, with the
   snackbar "File removed" and **Undo**.
2. The **Undo** of a removed file or a deleted note ends when its
   snackbar goes: its time runs out, another snackbar takes its place,
   Notes leaves the screen, the destination changes, or Notes stops.
   Then Notes wipes the records of that action that are still deleted,
   in one transaction, and after it removes the stream of each file that
   is still deleted then: sync may have brought one back meanwhile. One snackbar
   does not end it: the one that says a pressed **Undo** could not be
   written ([A write fails](#a-write-fails)). It carries the same
   **Undo**, which ends when that snackbar goes. A message about a file
   that is being added, such as "The note was deleted. The file was not
   added.", never takes the place of a snackbar with **Undo**, and does
   not show while a pressed **Undo** is written. It waits, and shows
   when the **Undo** is over and no snackbar shows. If several wait,
   only the last shows.
3. At every start, before a backup lists its records, and after a
   restore, Notes sweeps, in this order: it repairs each note and file
   that an older version stored with a time or a text outside its limits;
   it wipes
   every deleted record that is not wiped yet; deletes and wipes, with
   its note's time, each file of a deleted and wiped note that is older
   than the note ([A file of a deleted note](#a-file-of-a-deleted-note));
   and removes every stream that no unwiped file names. So a stop
   between any two of these steps is mended at the next start. At start
   it also deletes every `.part` file. No stream is removed while
   a backup is written. The sweep before a backup and after a restore
   leaves alone the part and the stream of an add that is running: its
   `id` is reserved, and its record may not be written yet.
   - **The repair.** Notes 1.0.0 stamped a record with the phone's
     clock. So a clock before 1970 or past the year 9999 gave a note or
     a file a `createdAt`, `updatedAt` or `deletedAt` that no record can
     hold. A backup that holds one fails its check, and other phones skip
     it in sync. The repair makes a time before 1970 into 0, and a time
     past the year 9999 into the time of the repair, the same for every
     record of one sweep
     ([data.md](../../architecture/data.md#the-repair-of-times-outside-the-limits)), deleted records too. The record gets a new change number, so sync sends it.
     Nothing else in it changes. A record of the **Undo** that is open is
     left for the next sweep, so that the **Undo** still brings it back.
     Until a note is repaired, its files do not take its time
     ([ADR 0049](../../adr/0049-repair-of-record-times-outside-the-limits.md)).
     Notes 1.1.3 and older could store a title, a text or a file name
     that starts with an invisible character in another form, such as
     with a space at its start. Such a backup and record were refused
     too. The repair cleans the text as a typed one, and a file with no
     name left is named "?". Only the text changes
     ([ADR 0061](../../adr/0061-texts-that-sqlite-stored-in-another-form.md)).
4. Notes opens `notes.db` with SQLite's `secure_delete` on, so the
   cleared bytes are written over in `notes.db`. After a wipe, SQLite also
   writes `notes.db` anew, so that no old copy of a cleared row stays in it
   ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md#the-file-is-written-anew)).
   Then, and at every start whether or not anything was wiped, it
   checkpoints the write-ahead file and cuts it to zero, also after a
   stop between the wipe and the checkpoint. Cutting the file does not
   write over its old frames. A checkpoint that cannot finish, because a
   read is open, is tried again after 1, 5 and 30 seconds, and else at the
   next wipe or start.
5. So once the checkpoint after a wipe has run, no file of Notes holds
   the text, the name or the wrapped key. Until then the write-ahead file
   can still hold them. One exception: an old copy can stay while the
   database is larger than 100 MB, while the phone has less free storage
   than twice the file, while the file has a fault, or after three tries
   that ended the app
   ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md#the-file-is-written-anew),
   point 5). What a wipe cannot reach: a backup made before it, which
   still holds the text and the files; and old blocks that the flash
   storage may keep, of the streams, of `notes.db` and of the write-ahead
   file. Such blocks are under Android's file-based encryption and are out
   of reach of apps. An old block that held a wrapped key could still be
   opened with `file-key`.

### Before the recovery key: the file key move

1. Files work from the first start. Until Notes has a recovery key, its
   `file-key` is a random key that exists only on this phone
   ([crypto-design.md](../../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key)).
2. When Notes has its keys from a recovery key and a move is pending
   (`fileKeyMoveIsPending()`), it moves the keys: at every start, when it
   comes back from a screen of `core/security`, when an **Undo** ends,
   pressed or not, and before it goes on after the first-need dialog.
   It moves them only while Notes is on the screen and its gate is open,
   as an add does. Otherwise the move does not start, or it stops before
   the next file, and it goes on by itself once Notes is on the screen
   again
   ([crypto-design.md](../../security/crypto-design.md#keys-in-memory),
   point 5).
3. For each file whose wrapped key is not sealed by the current key,
   deleted ones that are not wiped too, it seals the key again
   (`FileCrypto.sealAgain`) through the `RecordWriter` function for
   that, one record per transaction, with `updatedAt` as it was. It
   leaves alone the records of an **Undo** that is still open: a new
   change number would stop that **Undo**, and the file would be wiped.
4. Only when every such key is sealed again, no file is being added, and
   the new seals are flushed to the storage with a checkpoint, does Notes
   call `finishFileKeyMove()`. Without the checkpoint, a power loss could
   bring back a row that only the old keys open. If it cannot finish, the
   move goes on later. A file being added holds a key
   wrapped before its record exists, so the move waits for every add to
   end, and no add starts while the move finishes. A stop in the middle
   goes on at the next start. Until then `core/crypto` refuses a backup
   and the app lock ("file keys still moving").
5. A key that cannot be sealed again keeps the move pending. Notes never
   ends it by itself:
   - A damaged `file-key-old`, or one whose hardware key is gone, counts
     as absent, so none of the keys it sealed open. The security screen
     offers **Give up the files**, with its warning. For a hardware key
     that is gone, it does so once the app has its other keys
     ([crypto-design.md](../../security/crypto-design.md#a-damaged-keyset-file)).
     After that, those files show "This file can no longer be opened".
   - A damaged wrapped key, while both keysets open: its file shows
     "This file is damaged". Once the user removes it and it is wiped,
     its key is gone and the move goes on.
   - The words for a refused backup: "Notes cannot move some files to
     your recovery key yet. Remove the files that are damaged or can no
     longer be opened, or open Recovery key in Settings."
6. Water's call that finishes a move at once is not in Notes. The code
   says why next to `finishFileKeyMove()`.

## When things go wrong

### Every stored value has limits

Every column above has its limits in its table, and the wiped form joins
them. Notes never writes a value outside them. A restore refuses a record
with a value outside them and rolls back
([Reading data version 1](#reading-data-version-1)). Only a title or a
file name that an older version stored with a space at an end, or an
empty file name, is cleaned instead.

### Stopped between two writes

Notes writes to the database and to the folder `attachments/`. The
database is the truth. A stream is written before its record and removed
after its record is wiped, so a stop leaves at most a stream that no
record needs, and the next start removes it.

| Action | Writes, in order | If Notes stops in between |
|---|---|---|
| Typing | One transaction per save | What was typed since the last save is lost: at most the last 10 seconds, because Notes saves at least that often while typing goes on, and when it leaves the screen. |
| Add a file | The part; the rename; the record; after the last file of a batch, the checkpoint | Before the record, the next start removes the part or the stream. The file is not added. After the record, only a power loss before the checkpoint can take it. |
| Delete a note, remove a file | One transaction | Done. The next start wipes them: **Undo** is gone with the snackbar. |
| The wipe | One transaction; then the streams; then the checkpoint | The next start removes the streams and checkpoints the write-ahead file. |
| **Undo**, **Pin** | One transaction | Nothing half done. |
| The file key move | One transaction per file | The next start goes on. |
| Save a copy | The document only | A copy cut short stays where you chose. Notes cannot tell; save it again. |
| A restore | One transaction; the streams move in; the wipe | A file whose stream has not moved yet shows "Not on this phone", or keeps its damaged stream. Restoring the same backup again brings it ([backup-format.md](../../architecture/backup-format.md#the-restore-rule), point 5), a damaged one only once a read found the damage again ([After a restore](#after-a-restore), point 1). |

### A write fails

| What fails | What follows |
|---|---|
| Saving a note | Nothing changes in the database. The text stays on the screen, with a line above the title: "Could not save the note. Notes tries again." It tries again at the next change. Closing the note then asks "This note is not saved", with **Try again** and **Discard changes**. Back, or a tap beside the question, keeps the note open with what is typed, and a note that was to open next does not open. |
| Adding a file | The part, or the stream if it was already renamed, is deleted at once, and the file is not added: "Could not add ticket.jpg. The phone may be full." If the picked file cannot be read, or came incomplete ([Adding a file](#adding-a-file), point 4): "Could not read ticket.jpg. Pick it again." |
| Delete, remove, **Undo**, **Pin** | Nothing changes. A snackbar: "Could not change your notes. Try again." After an **Undo** that failed, that snackbar keeps **Undo**, for the same records: the press can be tried again, and nothing is wiped until the snackbar goes. |
| The wipe, removing a stream, or the checkpoint | Tried again at the next start. Nothing shows, except before a backup: then the backup stops ([Writing](#writing), point 1). |
| Reading a stream | The row's [state](#files-that-cannot-be-opened). A read or a look at the storage that fails is not damage: it changes no state. Before a backup, a file that cannot be read twice is left out ([Writing](#writing), points 2 and 4). |
| Writing a copy | Notes never deletes the document: when a delete fails, Android writes the error, which names the file, to the phone's log. Once Notes has started to write the document, or if the storage app says that it is empty: "Could not save the copy. Part of it may be in the place you chose. Delete it there." A document that Notes had not started to write, and that the storage app does not say is empty, such as a file you chose to replace, stays as it was: "Could not save the copy." |
| Reading the database for a screen | `ShkErrorState`: "Could not open your notes." |
| A backup or a restore | As in [Water](../water/spec.md#backup-and-restore-screens). A restore rolls back. |
| Moving a restored file in | The rename fails, or the list of the staged streams cannot be read. The restored records stay, and Notes still sweeps ([After a restore](#after-a-restore)). The file shows "Not on this phone", or keeps its damaged stream. The restore ends with "Backup restored" and "For every record, the newest edit stays. Some files could not be moved in. Restore the same backup again to bring them." A file that the sweep then deletes with its note ([A file of a deleted note](#a-file-of-a-deleted-note)) needs no stream, and the restore ends as usual. |

### A press twice or late

| Press | What follows |
|---|---|
| **New note** twice | One note opens. |
| **Add a file**, **Save a copy** twice | One picker. One copy at a time. |
| **Delete note**, **Remove** twice | One delete. The note or the image view closes at the first. |
| **Pin** twice | A press carries the state it showed: **Pin** on a pinned note does nothing. |
| **Undo** twice | Once. |
| **Undo** after the records changed again | As in [Tasks](../tasks/spec.md#a-press-twice-or-late): only on the records of its own snackbar whose change number is still the one its action gave them. A note or a file made meanwhile does not stop it, also when a count then passes its [limit](#limits-and-defaults). The **Undo** of a removed file checks only the file's change number. It always raises its note's `fileChanges` in the same transaction, also when the note was edited or pinned meanwhile, so the note's `updatedAt` moves with the file that came back. |
| Back while a save runs | The note closes after the save. |
| A picked file that arrives after its note was deleted | It is not added: "The note was deleted. The file was not added." |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| Another time zone | The last change shows in the new zone. |
| Midnight, or a change of time, date or zone, while a screen is open | "14:05" becomes "Mon 16 Nov" as the day changes. |
| The clock is set back | A write moves a record's `updatedAt` past its own last value only, not past other records ([data.md](../../architecture/data.md#writing-records), point 8). So a note edited then can sort below notes changed earlier under the right clock. A last change can show a time later than now. |
| An edit made under a clock far behind | A restore keeps the newest edit by `updatedAt`, so it can lose to an older one, as in every app. |

Notes has no times of its own: no due day, no reminder, no timer but the
second before a save.

## The recovery key

As in [Tasks](../tasks/spec.md#the-recovery-key): only a backup, a
restore, the app lock or sync needs it. Files do not: they use the random key
until then, and [the file key move](#before-the-recovery-key-the-file-key-move)
follows the setup, also after a handover or a start over.

## Backup contents

Notes follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).
Two types, named after their tables. The record fields travel in the
container. Numbers are big-endian. Each stream is a File entry under its
file's `id`, the stored stream byte for byte; its key is only in the
record, wrapped.

`note`, 11 + n + m bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `pinned`, `00` or `01` |
| 1 | 4 | `fileChanges`, int32 |
| 5 | 2 | n, the title's length in bytes, unsigned, 0 to 800 |
| 7 | n | The title, in UTF-8 |
| 7 + n | 4 | m, the text's length in bytes, 0 to 400,000 |
| 11 + n | m | The text, in UTF-8 |

`attachment`, 29 + t + n + k bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `noteId`, the 16 bytes of the ID, as the [container writes an ID](../../architecture/backup-format.md#record) |
| 16 | 8 | `size`, int64 |
| 24 | 1 | t, the type's length, 0 to 127 |
| 25 | t | `mimeType`, in ASCII |
| 25 + t | 2 | n, the name's length in bytes, 0 to 1,020 |
| 27 + t | n | `name`, in UTF-8 |
| 27 + t + n | 2 | k, the wrapped key's length, 0 to 1,024 |
| 29 + t + n | k | `wrappedKey`, exactly as in the row |

A pinned note "Trip" with the text "- [ ] Passport", a line break and
"- [x] \*\*Tickets\*\*", and its file `ticket.jpg` of 2,400,000 bytes
(the wrapped key, 173 bytes, cut short here):

```text
01 00000001 0004 54726970 00000020 2d205b205d2050617373706f72740a2d205b785d202a2a5469636b6574732a2a
7c9e6679742540de944be07fc1f90ae7 0000000000249f00 0a 696d6167652f6a706567 000a 7469636b65742e6a7067 00ad 53484b010401…
```

The same two records, wiped: `00 00000000 0000 00000000`, and
`7c9e6679742540de944be07fc1f90ae7 0000000000000000 00 0000 0000`.

### Writing

1. `BackupContent.dataVersion` is 1. First comes the wipe of every
   deleted record that is not wiped. No **Undo** is open while Settings
   shows. If that wipe fails, the backup stops and writes nothing, so a
   backup never holds deleted content: "The backup could not be
   written", "Notes could not finish deleting some notes first. Try
   again."
2. Then Notes reads every file that is not deleted and is on the phone
   to its end, and checks its content with its key: "Checking your files
   · 40%". This happens before the document is opened, so an older backup
   in it is still whole. Nothing of the files is written anywhere. A file
   whose key cannot be used now is not judged.
   - A file that is damaged or could not be read is read once more, after
     all the others. Only what fails twice is left out, because a fault
     of the storage can pass.
   - It reads only while Notes is on the screen and the gate is open. If
     Notes locks or leaves the screen, the read stops at once, and its
     stream and its key are closed. Nothing is read, decrypted or kept
     open until the user is back and has unlocked Notes. Then Notes reads
     that file from its start and goes on.
3. One read of the database gives every record of both tables, deleted
   ones too, and the list of files. A change made while the backup runs
   is not in it. After the records come the streams of the files in that
   read that are not deleted and are on the phone. A file never changes,
   and no stream is removed while the backup is written. This is the one
   snapshot that
   [backup-format.md](../../architecture/backup-format.md#open-questions)
   asks for (question 4).
4. A file that is not deleted is left out and counted when it has no
   stream on the phone, when its stream has the wrong length (not 45 +
   `size` + 16 for each segment), when it is damaged, or when it could
   not be read to its end. Its record still goes in. So one damaged file
   never makes the whole backup one that the restore refuses, and one
   that cannot be read never stops the backup of the others. The result
   says: "2 files are missing or damaged on this phone, or cannot be
   read, and are not in this backup. Keep your older backups: they may
   still hold them."
5. The dialogs show a progress bar and the percent: "Checking your files
   · 40%", then "Writing the backup · 40%", then "Checking the backup ·
   40%". Without a known total, the circle. The screen stays on while a
   backup, its check or a restore runs.
6. From the writing on, the work goes on when Notes leaves the screen;
   the look through the files waits (point 2). If Android stops Notes,
   no backup was made: the unfinished file has no End and is never taken
   for a backup. The next start says that the backup was not finished,
   or, after a stop while it was checked, that it is not checked, as in
   [Water](../water/spec.md#backup-and-restore-screens). This is Notes'
   answer to question 3 of the format: no
   service, and no permission for one.
7. A file whose note is not on this phone, which only sync can bring, is
   left out, its record and its stream ([Backups](#backups)).

### Reading data version 1

Notes' `restore` takes the records in one transaction, through
`RecordWriter.takeFromBackup`. It rolls back at: another type name; a
length other than the one its fields give; a title, text or name that is
not UTF-8 or breaks its limits, but for a title or a name that only has
to be cleaned ([Every stored value has limits](#every-stored-value-has-limits));
any value outside the limits of
[the tables](#data), with [the wiped form](#the-wiped-form): a file in
the wiped form that is not deleted, or a deleted file that is partly
wiped; a
record time outside its limits
([data.md](../../architecture/data.md#records-from-a-backup)); a record
ID that is not a version 4 UUID, which `takeFromBackup` does not check
by itself; an ID that is there twice in one type; an `attachment` whose
`noteId` is not the ID
of a `note` in the backup, deleted or not, since a note is never purged;
or a File entry whose ID is not an
`attachment` of the backup, belongs to a wiped one, comes a second time,
or whose length is not that of a stream of its `size`: 45 + `size` + 16
for each segment.

### After a restore

1. Each staged stream moves in, by a rename, when its file is not deleted
   after the transaction and has no stream on the phone
   ([backup-format.md](../../architecture/backup-format.md#the-restore-rule),
   point 5). A stream on the phone that has the wrong length, or that
   Notes found damaged since it started, counts as no stream: the one
   from the backup replaces it. It also moves in when the stored record
   is newer than the backup's, as after **Remove** and **Undo**: the
   file's key and bytes never change. A staged stream that is not as long
   as the stored record says stays out.
   - A stream of the right length goes only for a staged one that Notes
     read to its end and found whole. An older backup can hold the
     damaged file itself. While that cannot be told, because the file
     keys cannot be used or a read fails, the one on the phone stays, and
     restoring the same backup again brings the other.
   - A failed read is not damage, and replaces nothing.
   - What Notes found damaged is kept in memory only, until Notes stops
     or a new stream of the file moves in.
2. Then Notes sweeps, as at every start
   ([Removing a file, and the wipe](#removing-a-file-and-the-wipe),
   point 3). A stop before that is mended at the next start. The
   checkpoint of the sweep also flushes the restored records to storage.
3. The open screens show the restored notes at once.
4. A wipe does not change which edit wins. A note that this phone
   deleted and wiped comes back when the backup holds a later edit of
   it, made on another copy of Notes, with that copy's text. The newest
   edit wins for each record on its own: a file of that note comes back
   only when the other copy added or brought it back after this phone
   deleted it. A file it did not touch stays deleted and wiped, because
   this phone's deletion of it is the newer edit. This is the owner's
   decision
   ([Decided by the owner](#decided-by-the-owner), point 5).

### Size

A note with a title of 20 bytes and a text of 1,000 takes 39 + 4 + 11 +
1,020 = 1,074 bytes in the body. A file's record takes about 270 bytes,
and its File entry 25 bytes and the stream: the file, 45 bytes, and 16
for each MiB. 1 GB of files makes a backup of about 1 GB.

## Reminders

None. Notes uses no alarm and shows no notification.

## Sync

Notes syncs through the Sync app, as
[Water does](../water/spec.md#sync). Each part of Water's section holds
for Notes, with "Notes" for "Water", except what this section says. Sync
is off at first. Notes is the first app that syncs files.

### What syncs

1. Every note and every file's record, deleted ones too, and the stream
   of every file that is not deleted. A deleted note or file goes only in
   its [wiped form](#the-wiped-form): it waits on this phone while its
   **Undo** is open, and goes once it is wiped
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 9). So a deletion holds none of the text, the names or the
   keys of the note or the file. A version that synced before stays on
   a server that keeps what it is asked to delete
   ([Attacks considered](../../architecture/sync-protocol.md#attacks-considered)).
2. A sealed record holds the note or the file's record as a backup
   holds it, in data version 1 ([Backup contents](#backup-contents)). A
   file's record also holds the length and the SHA-256 of its stream
   ([The sealed record](../../architecture/sync-protocol.md#the-sealed-record)).
   A record that breaks a limit of a backup is skipped as "not valid".
   A note at its limits, 200 and 100,000 characters of 4 bytes each,
   makes a sealed record of about 401,000 bytes, inside the protocol's
   524,288. Its length gives away the length of the title and the text
   in bytes: the rest is fixed, and nothing pads it
   ([threat-model.md](../../security/threat-model.md#the-sync-server),
   point 1).
3. Each stream goes to the server once, byte for byte as it is stored,
   and every other phone keeps the same bytes
   ([Files](../../architecture/sync-protocol.md#files)). The file's key
   travels only in its record, wrapped. A file's record waits on this
   phone until its stream is on the server, and while
   [the file key move](#before-the-recovery-key-the-file-key-move) is
   pending: a key sealed by the random key of this phone opens on no
   other phone. A version of a file that this phone cannot send,
   because the file is not on this phone, gives way to the file's
   deletion when it comes from another phone: the file is removed here
   too, and nothing waits. A phone that has the file keeps its version
   and sends it, and the file comes back on every phone
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 14). The owner decided it (point 26). A version that **Undo**
   brings back after that deletion came still waits, until the file is
   removed again, until a restore brings its stream, or until
   **Compare everything**
   ([Sending a file](../../architecture/sync-protocol.md#sending-a-file),
   point 7).
4. Two versions of one record follow the protocol's
   [conflict rules](../../architecture/sync-protocol.md#conflict-rules):
   the later edit wins as a whole. Two phones that edit one note at the
   same time keep one of the two texts. **Pin** is part of the note, so
   it goes to every phone.
5. Records may arrive in any order. A file whose note has not come yet,
   or whose note is deleted, shows nowhere, and its stream is not
   fetched: so a server that hands out old files without their notes
   cannot fill the phone with files that no screen shows. The stream is
   fetched once the note is here and not deleted, and the file shows
   then. A note is sent before its file, so this is rarely a wait. The
   owner decided it (point 23).
6. Sync can bring more than 5,000 notes, more than 20 files in a note,
   or more than 1 GB of files, as a restore can
   ([Limits and defaults](#limits-and-defaults)). But the streams of
   files are fetched only within 1 GB: the files whose stream is on
   this phone, or is being fetched, shown or not, with the one to fetch,
   must stay within it. A fetch counts its file's whole size from its
   first byte, so fetches that a server never lets end cannot pass it
   either. A file past it shows "Not on this phone", with **Remove**,
   until files are removed and their **Undo** has ended; then it comes at
   Sync's next run. The bytes of a fetch that
   stopped go while the file waits. So a server that hands out old notes
   and files cannot fill the phone, in one run or over many. No stream
   that is here is removed to make room. The owner decided it (point
   24).
7. The list, a search, the line of Files in Settings and the files of an
   open note show what came at once: they read the database through
   flows. A file whose stream has not come yet shows "Not on this phone"
   ([Files that cannot be opened](#files-that-cannot-be-opened)). Its
   **Remove** removes it on every phone, as any **Remove** does. Once its
   stream is here, its row shows the file.

### A file of a deleted note

The owner decided it ([Decided by the owner](#decided-by-the-owner),
point 16). Another phone can add a file to a note that this phone
deletes before it sees the file. So a file that is not deleted can come
for a note that is deleted here, and a deletion of a note can come while
one of its files is not deleted here.

1. Once a note is deleted and [wiped](#the-wiped-form), each of its files
   that is not deleted, and whose `updatedAt` is before the note's, is
   deleted and wiped in one write. The write gives the file the note's
   `updatedAt` as its `updatedAt` and its `deletedAt`, not the time of
   now (`RecordWriter.deleteAndWipeAt`,
   [ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
2. Every phone that has both records writes the very same record. So
   the write never wins over a version made after the deletion: adding a
   file, or bringing one back, writes its note first in the same
   transaction, and the file takes the note's very time. So the note
   goes to other phones before its file, and that version of the note
   is later than the deletion and brings the note back.
3. A file whose `updatedAt` is the note's or later stays as it is, and
   shows nowhere until a later version of its note comes.
4. Notes does it in [the sweep](#removing-a-file-and-the-wipe), when the
   **Undo** of a deleted note ends, and in the transaction of each page
   of sync that takes the note or the file. Never while an **Undo** may
   still bring the note back: an empty note that is deleted looks wiped,
   so Notes asks its snackbars, and such a deletion also waits to be
   sent until the **Undo** is over. Then the file's stream goes
   from this phone, and the write-ahead file is checkpointed, as after
   every wipe. The Sync app asks the server to delete the file's chunks
   ([Removing a file](../../architecture/sync-protocol.md#removing-a-file)).
5. Notes never writes a record with the time of now because another one
   is deleted or missing
   ([Conflict rules](../../architecture/sync-protocol.md#conflict-rules),
   point 10).
6. **A known limit**, kept by the owner (point 20): the end can depend
   on the order in which records arrive. A file is added on phone A,
   then phone B deletes its note before it sees the file, then A, which
   has not seen the deletion, edits the note, so the note comes back
   everywhere. If the file reaches B before A's edit, B deletes the file
   with the note's time, and the file goes on every phone. If the edit
   comes first, the file stays. Both phones always end the same. A sync
   server that changes the order of records can use this race when it
   happens, but cannot cause it; the owner kept the limit with that in
   view.

### An open note

The owner decided it ([Decided by the owner](#decided-by-the-owner),
point 17).

1. When a new version of the open note comes, and nothing typed waits to
   be saved, the note shows its title and text at once. The cursor keeps
   its place in the text, or goes to the end of a shorter one.
2. When something typed waits to be saved, the screen keeps it. Its save
   then writes the whole title and text over what came: the later edit
   wins, as it always does. A version that sync wrote after the save's
   own write shows once the save is done, if nothing else was typed.
3. Notes compares change numbers, so a version that this phone already
   wrote or showed changes nothing, and a late read never brings back an
   older text.
4. When the note comes deleted, it closes, as after a restore
   ([A note](#a-note), point 9). What was typed and not saved is lost:
   at most the last 10 seconds.

### Settings

Settings gets the section **Sync** of `core/sync-client`, between Backup
and Security, as in [Tasks](../tasks/spec.md#settings), with the app's
name in its words: "Install the Sync app to sync Notes."

The line also says "Files wait for Wi-Fi." when the Sync app's
[`state`](../../architecture/sync-protocol.md#what-state-gives) byte 28
is `01`, **Files on mobile data** being off in Sync and the phone's
network metered now, and Notes' last answer to the Sync app had a file
to send or fetch. It comes after the lines of what stops sync, and
before "Comparing everything." The owner decided it (point 21):

1. The Sync app sends that byte to every app, whether or not it has a
   file to move. So the shared section shows it only in an app that has
   files: Water, Reminders and Tasks never show it.
2. Notes keeps its last answer, to `status` or `streams`, in memory
   only. Right after Notes starts, until Sync's next run, it does not
   know it, and the line shows as if no file waited.

### Pokes

The owner decided it ([Decided by the owner](#decided-by-the-owner),
point 18). While sync is on, Notes pokes the Sync app:

1. When a note closes, and when Notes leaves the screen or locks, if a
   save of that note wrote a change since it opened or since the last
   such poke. A save while the note stays open pokes nothing at once:
   typing would make Sync run again and again, each time with the whole
   note. 15 minutes after the first save that wrote since the last poke,
   if the note is still open, Notes pokes for what was saved by then. So
   a note left open goes within about 15 minutes, and typing pokes at
   most once every 15 minutes. Sync's own run every 15 minutes does not
   ask an app that was not poked, unless the server changed.
2. After every other write of its own: **Delete note**, **Remove**, an
   added file, **Undo**, **Pin**, the wipe when an **Undo** ends, a
   restore, a sweep that wrote, and the end of the file key move, which
   lets the records of files go. Also when sync is turned on.
3. What sync itself writes is not poked.

### The courier provider

As [Water's](../water/spec.md#the-courier-provider), with the authority
`app.shkriuss.notes.courier`.

### Streams

1. A stream that the Sync app fetched and checked moves into
   `attachments/` by a rename, as after a restore, under the lock that
   the sweep and a backup take. It moves in only if its file is still
   not deleted then. Else it is deleted.
2. When a file's record comes deleted, its stream goes from this phone,
   if the file is still deleted then.
3. A stream that the Sync app fetches is written, as it comes, into the
   folder `shk-sync-fetch/`, in Notes' no-backup files folder, beside
   `attachments/`, so it moves in by a rename. A fetch that stopped
   leaves its bytes there until it goes on, or until the file is
   deleted: then they go at the next call of the Sync app, or at the
   next start of Notes, also while sync is off.
4. Every stream is still checked segment by segment when it is read, as
   [Files that cannot be opened](#files-that-cannot-be-opened) says.
5. If the stream here is another one than the file's record names, one
   of the two is damaged. Notes keeps it, and the file stays as it was in
   its note. While Notes is on the screen and unlocked, it reads that
   stream to its end with the file's key. A whole one stays for good. One
   that two reads find damaged is replaced by the one from the server
   ([sync-protocol.md](../../architecture/sync-protocol.md#a-stream-that-does-not-fit)).

### Backups

1. A file whose note is not on this phone, which only sync can bring, is
   left out of a backup, its record and its stream: a restore refuses a
   file without its note
   ([Reading data version 1](#reading-data-version-1)). Sync brings it
   again.
2. A restore while sync is on: as in Water. Then
   [the sweep](#removing-a-file-and-the-wipe) deletes, with the note's
   time, the files of notes that are deleted and wiped. A stream that
   the restore brings may take the place of a damaged one. So sync writes
   down which ones come, together with the restored records
   (`SyncClient.restoreBrings`). After the sweep it hashes them again,
   and each other stream that did not fit what this phone knew of it
   (`SyncClient.lookAgainAfterRestore`). If Notes stops in between, sync
   does so the next time Notes looks at its files.

### If something goes wrong

As in [Water](../water/spec.md#if-something-goes-wrong), and:

1. **Notes stopped between a page and the step after it.** The
   deletions of files with their note's time are in the page's
   transaction. The streams that they free, and the checkpoint, wait
   for the sweep of the next start.
2. **A file key move that cannot finish** keeps every file's record on
   this phone, as it keeps a backup
   ([The file key move](#before-the-recovery-key-the-file-key-move),
   point 5). The line says "Has changes to send."
3. **The phone is full while a stream is fetched.** The Sync app's write
   fails, or, when the last bytes fit in the pipe, Notes' own write does,
   and `finishStream` gives no answer. The bytes that were written stay,
   and the Sync app goes on where they end at a later run. The owner
   decided it (point 22).

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no notifications, no alarms, no network (hard
   rule 4), no storage, no camera. Files come and go through the system
   pickers only.
2. The manifest rules of Water: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
   and the receiver of `androidx.profileinstaller` removed, Android's own
   backup and device transfer off.
3. Exported: `NotesActivity`, and the handover screen and status provider
   of `core/security`, authority `app.shkriuss.notes.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)). Also the
   courier provider of `core/sync-client`, authority
   `app.shkriuss.notes.courier`, which answers only the Sync app
   ([The courier provider](#the-courier-provider)). `<queries>` names the
   Sync app's two courier authorities. No content provider of Notes'
   own, and no intent filter but the launcher's. One receiver: the
   screen-off receiver of the app lock, registered at runtime.

## TalkBack

As in Water and Tasks, and:

1. A note row is one item: "Trip, pinned, changed Monday 16 November, 2
   files, Passport, Tickets". It ends with the text the row keeps, the
   first 1,000 characters at most, not with the whole text. Pinned,
   Other notes and Files are headings.
2. The bar's buttons have their names, "Heading", "Bold", "Italic",
   "Bulleted list", "Numbered list", "Checklist", and say whether they
   are on for the line where the cursor is.
3. TalkBack reads the text as it is stored, marks too. While the cursor
   is on a checklist item, the text field has the action "Tick" or "Open
   again".
4. A file row is one item: "ticket.jpg, image, 2.4 megabytes", or with
   its state. Its actions: "Open" for an image, also one that ended Notes,
   "Save a copy", "Remove".
   The small image has no label of its own.
5. The image view reads the file's name, with the actions "Zoom in" and
   "Zoom out".
6. The progress dialogs read their percent. Errors under a field, the
   line of a failed save, the snackbars and "No notes match" are
   announced.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/data` | Four `RecordWriter` functions, with tests and [data.md](../../architecture/data.md): `wipe`, for a deleted record only, which keeps the record fields ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)); sealing a file key again, which changes only the wrapped key and keeps `updatedAt`, also for a deleted record ([crypto-design.md](../../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key), point 6); an ID reserved from the writer's own `IdSource` before a create, for a record whose stream must be written first, where a create takes only an ID that this writer reserved and that is not stored; and `deleteAndWipeAt`, which deletes and wipes a record that is not deleted with the time of another record, for a file of a deleted note ([ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)). Also `notBefore` on `update`, `markDeleted` and `restore`, a time the new `updatedAt` is not before, and `at` on `create` with a reserved ID, on `markDeleted` and on `restore`, the time it writes: a file that is added or comes back takes its note's very `updatedAt`, and **Delete note** deletes a note not before its files' last time and then its files with the note's time. |
| `core/sync-client` | The line of the section Sync says "Files wait for Wi-Fi." when the Sync app's `state` byte 28 is `01`, only in an app that has files (`DataAppSync`'s `hasFiles`), and only while its last answer to the Sync app had a stream to move (`SyncLook.streamsToMove`) ([Settings](#settings-1)). `SyncFiles.wantsStream`: whether the app wants a stream fetched now, asked at each look. `SyncFiles.moveStreamIn` says whether it moved the stream in; if not, `finishStream` answers `NOT_WANTED`. After a write into a fetched stream fails, `finishStream` gives no answer, and the bytes stay. `SyncClient.dropFetchesOfDeleted`, which an app with files calls at its start ([Streams](#streams), point 3). The section's `unreadable`: a first read of the state of sync that fails shows the sections beside it, and nothing of sync. |
| `core/backup` | Progress: bytes done and the total, when known, while it writes, checks and restores. The file format does not change. |
| `core/design` | `ShkTextEditor`: a text area with no frame for long text, with a hint, styles for ranges of its text given by the app, taps on a range, an accessibility action from the app, and `keyboardLearns`. `ShkProgressDialog` gets an optional fraction, shown as a `ShkProgressBar` and a percent. `ShkListItem` gets an optional small image at its start, not tinted. `ShkCard` gets an optional `selected` state, as `ShkListItem` has. `ShkText` gets an optional `maxLines`, which ends the text with "…", for a preview, and optional `bold` ranges, for a match of a search. Each with a sample in Catalog, tests and screenshots; their defaults change nothing that exists. `ShkTopBar`'s title takes at most two fifths of the window's height, and scrolls there, with tests and screenshots. |
| `core/security` | The app lock screen leaves out "Show the text in notifications" in an app that shows no notifications. |
| The APK rules check | Notes' allow list of the two permissions. |

## Out of scope for version 1

- Folders, tags, colours, a choice of order, an order by hand, a grid.
- Links, tables, code, quotes, nested lists, more heading levels, images
  inside the text, hiding the marks.
- An undo of typing beyond the keyboard's own, versions of a note.
- **Open with** another app, sharing a note or a file, taking shares from
  other apps, export of notes as text files, printing.
- Taking a photo in Notes, sound, drawing, renaming a file.
- A trash, a lock for one note, reminders, stored thumbnails.
- Widgets, tiles, shortcuts, Wear OS, Georgian, and "restore as it
  was".

## Decided by the owner

The app: plain text with simple formatting, attachments as encrypted
files through the system picker, search. The owner asked this page to
give every value its limits, and to say what happens when Notes stops
between two writes, when a write fails, when a press comes twice or
late, and when the clock or the time zone changes
([When things go wrong](#when-things-go-wrong)). And five answers:

1. **Formatting** is marks in the plain text, shown styled as you type,
   with the marks visible: headings, bold, italic, bullets, numbers and
   checklists ([Formatting](#formatting)).
2. **Files leave Notes** only as **Save a copy**, through the system
   picker. Images show inside Notes, decoded in memory only. No "Open
   with" ([Showing an image, and saving a copy](#showing-an-image-and-saving-a-copy)).
3. **Limits**: 25 MB a file, 20 files a note, 1 GB in all. A backup shows
   a progress bar and keeps the screen on, with no service and no new
   permission ([Writing](#writing)).
4. **A deleted note** has **Undo**. When it ends, its title, its text and
   its files are wiped, with a new `RecordWriter` write for every app
   and [ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)
   ([Removing a file, and the wipe](#removing-a-file-and-the-wipe)).
5. **A wiped note and a later edit elsewhere**: the newest edit wins, as
   in every restore. A backup from another copy of Notes that edited the
   note after this phone wiped it brings the note back, with its newer
   files only ([After a restore](#after-a-restore), point 4).

For the screens, ten more:

6. From 840dp, the card of the open note is marked as selected in the
   list, as an open item of a list is ([Notes](#notes), point 4).
7. `ShkText` may stop at a number of lines with "…" and draw ranges
   bold, for the rows of the list and the match of a search
   ([Changes to shared modules](#changes-to-shared-modules)).
8. A row of a note with no file shows only the last change, "14:05"
   ([Notes](#notes), point 3).
9. Dismissing "This note is not saved" keeps the note open with what is
   typed ([A write fails](#a-write-fails)).
10. **Bold** and **Italic** on a selection over several lines mark each
    line, so that every line shows the style
    ([Formatting](#formatting), point 4).
11. **Add a file** tries at most 42 files of one pick, and tells the rest
    as not added with the words of a full note, so a picker that gives
    thousands of files that fail cannot hold up the adds
    ([Adding a file](#adding-a-file), point 2).
12. The row of a file being added shows its progress bar once the
    picker gives the file's size. A picker that gives no size is rare,
    and its row says "Adding ticket.jpg" alone ([A note](#a-note),
    point 4).
13. An **Undo** whose write fails keeps its **Undo**, in the snackbar
    that says "Could not change your notes. Try again.". Nothing is
    wiped until that snackbar goes, so a note is not lost because the
    phone was full at that moment ([A write fails](#a-write-fails)).
14. A message about a file that is being added waits while a snackbar
    with **Undo** shows, and shows after it. So a file that fails never
    ends an **Undo**, and a note deleted while files were still being
    added to it can be brought back
    ([Removing a file, and the wipe](#removing-a-file-and-the-wipe),
    point 2).
15. A row of the list keeps the first 1,000 characters of its note's
    text, and no whole text: for its two lines, for a first line that
    is its title, and for the line that matches a search. The screen
    shows the same two lines, and TalkBack reads what the row keeps.
    Notes reads its notes and file records a few at a time, so that
    very many very long notes do not use up its memory
    ([Notes](#notes), point 3).

For sync, nine more:

16. **A file of a deleted note**: once the note is deleted and wiped,
    each of its files that is not deleted and is older than the note is
    deleted and wiped with the note's own time, not the time of now.
    Every phone writes the same record, so it never wins over a file
    added later elsewhere ([A file of a deleted note](#a-file-of-a-deleted-note),
    [ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
17. **An open note** shows a version that comes from another phone at
    once, unless something typed waits to be saved: then the screen
    keeps it, and its save wins ([An open note](#an-open-note)).
18. **Pokes**: a save while a note stays open pokes nothing at once.
    Closing the note, leaving Notes, and every other change poke the
    Sync app. A note that stays open pokes 15 minutes after the first
    save that wrote since the last poke, so at most once every 15 minutes
    ([Pokes](#pokes)).
19. **An empty note** is deleted when it closes only if no file was ever
    added to it, here or on another phone. A note made on another phone
    with only a photo comes before its photo: deleting it would delete
    the photo on every phone ([Saving](#saving), point 3).
20. **The order of arrival** may decide whether a file of a deleted note
    goes, in one rare case. It is kept as a known limit of "the note's
    time" ([A file of a deleted note](#a-file-of-a-deleted-note), point 6).
21. **"Files wait for Wi-Fi."** shows only while Notes has a file to move,
    by its last answer to the Sync app, and not whenever the phone is on
    mobile data ([Settings](#settings-1)).
22. **A full phone while a file comes**: when Notes could not write every
    byte it was given, `finishStream` gives no answer and the bytes stay,
    so the Sync app goes on where they end at a later run. The file is
    not counted as wrong, and it is not fetched again from the start the
    next day ([If something goes wrong](#if-something-goes-wrong),
    point 3).
23. **A file whose note is not here** is not fetched until its note is
    here and not deleted, so a server cannot fill a new phone with old
    files that show nowhere ([What syncs](#what-syncs), point 5).
24. **Files are fetched only within 1 GB**: the files whose stream is on
    this phone or being fetched, shown or not, with the one to fetch. So a server
    that hands out old notes with their files cannot fill a new phone
    either
    ([What syncs](#what-syncs), point 6).

For the app lock, one more:

25. **The app lock that cannot be read**: the row **App lock** of
    Settings says "Needs repair" while Notes cannot read whether the app
    lock is on and the phone has a screen lock, as the app lock screen
    of `core/security` does
    ([Settings screen](../water/spec.md#settings-screen) of Water).
26. **A file that cannot be sent, and its deletion**: a phone whose own
    version of a file cannot go, because the file is not on that phone,
    or was found damaged there, takes the file's deletion from another
    phone. The file is removed there too, and Sync no longer shows "Has
    changes to send." for it
    ([What syncs](#what-syncs), point 3,
    [ADR 0050](../../adr/0050-a-file-that-cannot-be-sent-gives-way-to-its-deletion.md)).

For images that fill the memory, one more:

27. **An image that ended Notes twice** while it was decoded is not
    decoded by itself again. Its row shows the file icon, and its image
    view offers **Save a copy** and **Open anyway**. An image of more than
    200 million pixels shows as a file
    ([An image that ends Notes](#an-image-that-ends-notes)).

## Assumptions

Choices this page made without a decision by the owner on that point.

1. One list of notes, pinned ones first, by last change. No folders. Two
   destinations, and the image view in the note's pane.
2. A title and a text, as two fields. With no title, the list shows the
   first line of the text.
3. Saving is automatic, one second after the last change and at least
   every 10 seconds while typing goes on. An empty note that never had a
   file is deleted when it closes.
4. Limits: 5,000 notes, a title of 200 characters, a text of 100,000, a
   file name of 255.
5. Both fields ask the keyboard not to learn, as Reminders and Tasks do.
   This also turns off learned suggestions while typing a long text.
6. Search is a plain match of lower-cased text, with no index and
   nothing stored.
7. A done checklist item is struck through, and a tap on its box ticks
   it.
8. Files are in a section under the text, not inside it. Images are
   decoded each time they show; no thumbnail is stored.
9. A file's name and type come from the picker, cut to their limits.
10. Files whose key was given up, that are damaged, or that are not on
    this phone stay as rows with their state and **Remove**
    ([crypto-design.md](../../security/crypto-design.md#open-questions),
    question 13).
11. **Undo** ends when its snackbar goes, and the wipe follows at once.
    A removed file counts no more towards 1 GB, also while its **Undo**
    is open.
12. The wiped form keeps a file's `noteId`, a random ID and no content.
13. A fixed binary content. The type names are the table names.
14. The words of every screen, dialog and snackbar.
15. A file whose note has not come shows nowhere until its note comes.
    Its stream waits for the note too (decided by the owner, point 23).
16. A file whose stream has not come keeps the row "Not on this phone"
    with **Remove**, which removes it on every phone.
17. "Files wait for Wi-Fi." comes after the lines of what stops sync and
    before "Comparing everything.". "Has changes to send." counts
    records only: the files that move show in the Sync app.
18. An open note that shows a new version keeps the cursor at its place
    in the text, or at the end of a shorter one. TalkBack says nothing
    of it.
19. A file whose note is not on this phone is left out of a backup.
20. The saves of an open note poke once, when it closes or Notes leaves
    the screen, and only if one of them wrote. A note opened and closed
    with no change pokes nothing.
21. The wipe when the **Undo** of a deleted note ends also deletes, with
    the note's time, the files of that note that sync brought while the
    **Undo** was open.

## Open

1. **Sync.** Decided ([Sync](#sync)): the later edit of a note wins as a
   whole, a deleted record goes only in its wiped form, a file whose
   stream has not come shows "Not on this phone", and a note at its
   limits fits a sealed record.
2. **Backups made before a wipe** still hold the deleted text and files.
   The user guide says so.
3. **A backup that Android stops** because Notes was left in the
   background too long must be made again. The next start says so.
4. **How TalkBack reads the marks** in the text, such as "- [ ]". No
   check on a phone has noted it yet.
5. **The keyboard that does not learn** ([assumption 5](#assumptions)),
   if it makes long texts too hard to type.
6. **Speed at the limits.** With no index, a search reads every title,
   text and file name, and the list reads every text once to make its
   rows. Notes reads them a few at a time, so memory is no limit: a test
   on the emulator stores more text than the app's memory holds and
   runs the list, a search and a backup. Another runs one search that
   matches at every character of 5,000 notes, twice: a row keeps no
   place of a match, only its line, and the places in bold are worked
   out for the rows on screen. Those tests fail when the list
   takes more than 10 seconds or a search more than 40. How long they
   take on a phone with 5,000 notes of 100,000 characters each is not
   measured; an index or a lower limit would be a change to this page.
7. **A damaged wrapped key** stays damaged after a restore that holds a
   good copy, when the stored file has the same `updatedAt`: the restore
   writes nothing for it. Repairing a key would need a `RecordWriter`
   write that `core/data` does not have.
8. **A note and a file with one ID.** Kept as a known limit by the
   owner, as in Tasks: a backup or record made with the user's own keys
   could bring one in, and one of the two would not sync
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 13).
9. **A new recovery key.** Sync then asks Notes to seal its file keys
   again (`sealFileKeysAgain`). Notes runs the move of the file keys,
   which acts only while `file-key-old` exists. When the screens of a
   new recovery key are built
   ([sync-protocol.md](../../architecture/sync-protocol.md#open-questions),
   question 2), they must leave it, or Notes needs another way. Until
   then, every file's record would wait. If the move cannot finish at
   that moment, Sync does not ask again: the move then goes on at
   Notes' next start, its return from a screen of `core/security`, the
   end of an **Undo**, or once Notes is on the screen again with its
   gate open
   ([The file key move](#before-the-recovery-key-the-file-key-move),
   point 2). Asking again needs a failure that passes to
   be told from one that lasts, such as a damaged key, which keeps the
   move pending until the user acts; refusing every call of Sync then
   would stop the notes too. Those screens decide it.
