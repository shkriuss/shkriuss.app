# Backup file format

The exact bytes of a backup file, what an app puts into it, and how a
backup is written, checked and restored.

- Status: built. The owner read this page and accepted it, with the
  points in [Decided by the owner](#decided-by-the-owner). One of them
  is that a backup with a higher data version is refused right after
  the Manifest. That is a rule of the order of reading, not of the file
  format.
- The first app with a backup is Water
  ([spec.md](../apps/water/spec.md#backup-and-restore-screens)). The
  owner decided when a backup is checked
  ([Checking a backup](#checking-a-backup)). A backup that was written
  or checked also says how many of its records are not deleted, per
  type name. Neither is part of the file format.
- The code is `android/core/backup`. It must follow this page exactly.
  If this page is wrong or unclear, the fix is a change to this page
  first, agreed with the owner.
- Decision: [ADR 0008](../adr/0008-backup-file-format.md). The encryption
  is in [crypto-design.md](../security/crypto-design.md#kind-3-backup-stream).
  The record fields are in [data.md](data.md) and
  [ADR 0027](../adr/0027-record-fields-and-stamping.md).
- A change to any byte layout, tag, limit or order rule on this page is a
  format change: a new format version, readers for every older version,
  and a decision record ("Changing formats" in
  [CLAUDE.md](../../CLAUDE.md)).

The page ends with what the owner [decided](#decided-by-the-owner), every
[assumption](#assumptions) and every [open question](#open-questions).

## At a glance

| Part | Choice |
|---|---|
| Scope | One file per app. It holds that app's records and files. |
| Where | A place the user picks with the system file picker. No permission. |
| Start of the file | A public backup header: `SHKBAK`, a version byte, the key ID, the app name |
| Encryption | Everything after the header is one stream, blob kind 3 of crypto-design.md: AES-256-GCM-HKDF streaming, 1 MiB segments, keyset `backup` |
| What binds the header | The whole header is the associated data of the stream |
| Inside the stream | Entries: one Manifest, the Records, the Files, one End |
| A record | Its four fields, a type name and content in the app's own encoding |
| A file | Its stored ciphertext, byte for byte. Its key stays wrapped. |
| Check | A backup can be read and checked from a URI without changing anything |
| Restore | Nothing changes in the app until the whole file was checked |
| Restore rule | The newest edit wins, per record. It is code, not part of the file. |

## Rules

1. No cryptography of its own. The file is a public header and one stream
   that `core/crypto` makes. `core/backup` never calls Tink or
   `javax.crypto`.
2. The public header holds only what a reader needs before it can
   decrypt. Everything else is inside the stream.
3. A reader that meets a version, a tag or a value it does not know stops
   with a clear answer. It never guesses.
4. Nothing is used before it is checked. A restore changes nothing in the
   app until the whole stream has ended without an error and every rule of
   this page was checked.
5. A backup never holds the recovery key, a keyset, anything wrapped by a
   hardware key, or a change number.
6. A file key is in a backup only as a wrapped file key, exactly as it is
   in its row. Backup never opens a file key and never encrypts a file
   again.
7. A backup enters and leaves the app only through the system file
   picker. The code takes `content:` URIs only.
8. No user content in a log, an error message or a `toString`.

## Words used on this page

- **Backup header.** The public bytes at the start of the file.
- **Stream.** The encrypted part: blob kind 3 of crypto-design.md.
- **Body.** The plaintext inside the stream.
- **Entry.** One part of the body: a tag byte and its fields.
- **Data version.** An app's own number for what its records and files
  mean inside a backup.
- **Document.** The file the user picked, named by a `content:` URI.
- **App name**, **key ID**, **recovery key**, **wrapped file key**,
  **file stream**: as in crypto-design.md.

## The file

Numbers that take more than one byte are big-endian. Offsets start at 0.

```text
+------------------------+
| Backup header          |  public, 12 + L bytes
+------------------------+
| 53 48 4B 01 03         |  header of blob kind 3
| Tink stream            |  the body, encrypted in 1 MiB segments
+------------------------+
```

There is nothing after the stream. A backup is one file and has no parts
outside it.

### The backup header

| Offset | Size | Content |
|---|---|---|
| 0 | 6 | `53 48 4B 42 41 4B`, the ASCII letters `SHKBAK` |
| 6 | 1 | Format version. Today `01`. |
| 7 | 4 | Key ID of the recovery key whose `backup` key encrypted this file |
| 11 | 1 | L, the length of the app name, 1 to 32 |
| 12 | L | App name, ASCII letters `a` to `z` |

- The header is 12 + L bytes long. For `water` it is 17 bytes.
- The magic and the place of the version byte never change. Every later
  version starts with the same seven bytes, with a higher version.
- The key ID is the one in
  [crypto-design.md](../security/crypto-design.md#the-recovery-key-and-its-key-id).
  It is public. It lets the app say "this backup needs another recovery
  key" before it decrypts.
- The app name lets the app say "this is a backup of another app" before
  it tries its keys. Every app has its own backup key, so a backup of
  another app could never open.
- Nothing else is in the clear: no date, no counts, no version of the
  app. They are inside the stream, where they are checked before they are
  shown.

### The stream

Blob kind 3, exactly as
[crypto-design.md](../security/crypto-design.md#kind-3-backup-stream)
defines it. It starts right after the backup header.

| Offset in the file | Size | Content |
|---|---|---|
| 12 + L | 5 | `53 48 4B 01 03` |
| 17 + L | 1 | `28`, Tink's stream header length, 40 |
| 18 + L | 32 | Salt |
| 50 + L | 7 | Nonce prefix |
| 57 + L | ... | Segments |

- Keyset: `backup`, derived from the recovery key for this app.
- Associated data: `53 48 4B 01 03`, then the whole backup header, byte
  for byte. So a stream opens only under the header it was made with.
- The first segment holds up to 1,048,520 bytes of the body. Every later
  one holds up to 1,048,560. Each segment ends with a 16-byte tag.
- `core/crypto` writes and reads these bytes. `core/backup` gives it the
  backup header and gets a stream to write the body to, or to read it
  from.

## The body

The body is a row of entries. Each entry starts with a tag byte. The
fields of an entry follow in a fixed order, with no padding.

| Tag | Entry | How many | Where |
|---|---|---|---|
| `01` | Manifest | Exactly one | First |
| `02` | Record | Any number, also none | After the Manifest |
| `03` | File | Any number, also none | After the last Record |
| `04` | End | Exactly one | Last |

The body ends right after the End entry.

### Manifest

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `01` |
| 1 | 4 | Data version, 1 to 2,147,483,647 |
| 5 | 8 | When the backup was made: milliseconds since 1970-01-01 00:00 UTC |

13 bytes.

### Record

T is the length of the type name. N is the length of the content.

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `02` |
| 1 | 1 | T, 1 to 64 |
| 2 | T | Type name: ASCII `a` to `z`, `0` to `9` and `_` |
| 2 + T | 16 | Record ID |
| 18 + T | 8 | `createdAt` |
| 26 + T | 8 | `updatedAt` |
| 34 + T | 1 | `00` if the record is not deleted, `01` if it is |
| 35 + T | 8 | `deletedAt`. Only there when the byte before is `01`. |
| next | 4 | N, 0 to 16,777,216 |
| next | N | Content |

- 39 + T + N bytes, and 8 more for a deleted record.
- The four record fields are the ones every stored record has
  ([data.md](data.md)). Times are milliseconds since 1970-01-01 00:00
  UTC, as signed 64-bit numbers.
- An ID is the 16 bytes of the UUID, in the order of its 32 hex digits,
  as in
  [crypto-design.md](../security/crypto-design.md#associated-data). A
  writer takes only the 36-character form. A reader gives the ID back in
  that form, in lower case.
- The type name says which kind of record this is, for example one name
  per table. The app chooses its names. A name never changes its meaning.
- The content is the rest of the record, in the app's own encoding. The
  container does not look inside.
- The change number is never written
  ([ADR 0027](../adr/0027-record-fields-and-stamping.md)).

### File

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `03` |
| 1 | 16 | File ID |
| 17 | 8 | N, the length of the file stream, 0 to 2^63 - 1 |
| 25 | N | The file stream |

- 25 + N bytes.
- The file ID is the `id` of the file's record
  ([crypto-design.md](../security/crypto-design.md#file-keys)).
- The file stream is the stored file, byte for byte: blob kind 2, already
  encrypted with the file's own key. The container does not look inside.
- The file's key is not here. It is in the file's record, as a wrapped
  file key inside the content.
- So a file is encrypted twice in a backup: by its own key, and by the
  backup stream around it. The outer stream hides how many files there
  are and how long each is, and makes the backup one whole.

### End

| Offset | Size | Content |
|---|---|---|
| 0 | 1 | `04` |
| 1 | 8 | The number of Record entries in this body |
| 9 | 8 | The number of File entries in this body |

17 bytes.

Why it exists: the stream alone cannot tell a whole backup from one whose
writer stopped half way and still closed the stream. Such a file would be
a valid stream with fewer entries. With End and its counts, it does not
pass.

### What a reader refuses in the body

Each of these is "damaged or changed":

1. A first entry that is not a Manifest, or a second Manifest.
2. A tag other than `01` to `04`.
3. A Record after a File. Any entry after End. Any byte after End.
4. A body that ends before End, or in the middle of an entry.
5. A data version of 0 or above 2,147,483,647.
6. A type name of length 0 or above 64, or with another character.
7. A deleted byte other than `00` or `01`.
8. A content length above 16,777,216. A file length above 2^63 - 1.
9. Counts in End that are not the numbers of entries read.

The reader does not check that IDs are different from each other, or that
a file has a record. That is for the app.

### Sizes

For a body of P bytes, the file is:

```text
12 + L + 5 + 40 + P + 16 for each segment
```

There is one segment if P is at most 1,048,520. Each further 1,048,560
bytes, or part of them, add one more.

```text
P = 13 + every Record entry + every File entry + 17
```

The smallest backup, for `water` with no records and no files, is 108
bytes: a header of 17, then 5 + 40, a body of 30 and one tag of 16.

## What an app puts in

Each data app gives `core/backup` its records and files through one
interface ([The interface](#the-interface-each-app-implements)). The rules
for every app:

1. Every record of every record table, each one once. Deleted records
   too: they are the deletion markers, and a restore needs them. One
   exception: Tasks leaves out a deleted record whose own ID is not a
   version 4 UUID. Only the restore of Tasks 1.0.0 takes such a record,
   and no later version does
   ([Tasks' spec](../apps/tasks/spec.md#backup-contents), point 5;
   [ADR 0047](../adr/0047-tasks-leaves-out-a-deleted-record-with-another-kind-of-id.md)).
2. For each record: its type name, its four fields and its content.
3. A file's record holds the wrapped file key in its content, exactly as
   it is in the row.
4. Each file whose stored stream is on this device, once, under the `id`
   of its record.
5. A file whose stream is not on the device is left out. Its record
   still goes in. Leaving a file out is never silent: the app tells the
   backup how many files it left out
   ([Files that are left out](#files-that-are-left-out)).
6. Records and files are listed as one snapshot: every file is the
   content that its listed record describes.
7. Records first, then files.

Never in a backup:

1. The recovery key, any keyset, anything wrapped by a hardware key.
2. Change numbers and the change counter. They are local to one database.
3. Anything that is not a record or a file: settings in DataStore,
   caches, logs. A setting that must come back with a restore is stored
   as a record.
4. A file key that is still sealed by the random key an app has before
   its recovery key. `core/crypto` refuses a backup until that move is
   done
   ([crypto-design.md](../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key)).

Which tables, type names and contents one app has is part of that app's
own pages. The first is Water
([spec.md](../apps/water/spec.md#backup-contents)).

### The data version

1. Each app has its own data version. It starts at 1 and only goes up.
2. The app raises it whenever an older version of the app could not use
   what a newer one writes into a backup:
   - a new record type, or a changed content of one,
   - a newer layout version of the file stream (kind 2) or of the wrapped
     file key (kind 4) inside.
3. A reader refuses a backup whose data version is higher than its own:
   "made by a newer version of the app". It does so right after the
   Manifest, before it reads a record or a file. The Manifest is the
   first entry so that it can.
4. An app keeps a reader for every older data version it ever wrote.

## Writing a backup

1. Ask `core/crypto` whether a backup may be made. It may when the app
   has its keys from a recovery key and no file key is still sealed by
   the old random key. If not, the answer is "not ready", and nothing is
   written.
2. The app lists its records and its files once, and nothing is kept of
   it. If a record cannot be read, or a stored file cannot be opened,
   the backup fails here. The document is not opened yet, so an older
   backup in it stays whole. An app may leave out files that it found
   damaged or could not read ([Files that are left
   out](#files-that-are-left-out)). Notes, Meals, Shelf and Repairs read
   every file to its end before this step.
3. Take the key ID of the current recovery key. If the `backup` keyset
   cannot be used now, the answer is "needs keys this app does not have
   now", and nothing is written. If the keys stop being usable in the
   moment after that, the answer is the same, and the document the app
   had just opened stays, with only the backup header, as below.
4. Open the document for writing so that old content is cut off. Write
   the backup header.
5. Open the stream with the backup header as its context.
6. Write the Manifest: the app's data version, and now.
7. The app lists its records, then its files. Each becomes one entry.
   The app also says how many files it left out.
8. Write End with the two counts. Close the stream. Closing writes the
   last segment.

While it writes, the app can be told how far it has come: the bytes of
the files written so far, out of the total the app gave before its first
file (`BackupSink.fileBytes`). The records come before the files and are
not counted. An app that gives no total gets a progress with none, and
its screen shows a circle. A check and a restore tell the bytes of the
document read so far, out of the document's length when its provider
tells it. A restore then still writes the records and moves the files
in. None of this is in the file.

Whatever is told this can end the work, by throwing a
`CancellationException`. It is told once more right before the End of a
backup, and right before a restore calls the app: that is the last
moment (`BackupProgress.canStop`). So what was stopped never has an End,
or has changed nothing in the app.

A backup that was written gives back three numbers: the records in it,
the files in it, and the files that were left out. It also gives back,
for each type name, how many of its records are not deleted, so that a
screen can say what the backup holds, for example "42 drinks". The
writer counts this from the four fields. It never looks into a content.

If anything fails on the way, the backup is not made. The document
stays as the writing left it: the app never deletes it, because when a
delete fails, Android writes the storage app's error, which names the
file, to the phone's log in the app's own process (hard rule 10). A
half-written file has no End, so it never passes a check or a restore.
A document that could not even be opened stays as it was.

From step 4 on, an older backup in the document is gone. A failure after
that leaves neither the old backup nor a new one: a full storage, a stop
of the app, or a file whose bytes cannot be read, because step 2 does
not read them. An app that read every file just before, as Notes, Meals,
Shelf and Repairs do, gets there only if a file fails in between.

Mistakes of the calling code stop the backup at once: a record after a
file, an ID that is not a UUID, a type name or a content outside the
limits, a file whose bytes are not as many as the length given for it,
a number of files left out that is below 0, and a data version below 1.

### Files that are left out

An app can know of a file whose stream is not on this device, for
example a file that sync has listed and not yet fetched. Such a file
cannot be in a backup made here. An app may also leave out a file that
it found damaged, so that a new backup does not pass damaged bytes on as
good ones, and a file that it could not read, so that one bad file does
not stop the backup of the others.

1. The file's record goes into the backup. The file's stream does not.
2. The app tells the backup how many files it left out. It may say so
   once, or several times while it lists. The numbers are added up.
3. The result of writing the backup carries that number. So a screen can
   say that N files are missing, damaged or cannot be read, and are not
   in this backup.
4. The number is not written into the file. This is not a format
   change. A check or a restore of the file later cannot give it.
5. After a restore on a device that does not have the file, the app has
   its record and no stream for it.

## Checking a backup

A backup can be checked without restoring it. The check reads a document
and checks everything a restore checks before it changes the app:

1. It reads the backup header and gives the same answers.
2. It reads the Manifest. A higher data version than the app's stops the
   check there, as it stops a restore.
3. It decrypts the whole stream, to its end, and checks every rule of
   the body.
4. It gives every record, and the ID and the length of every file, to
   the app's own checks (`BackupContent.checker`). They are the checks
   that the app's restore makes before it writes, for example of the
   data version, the record types, what each record holds, and IDs that
   are there twice. They write nothing. The check never reads a file's
   stream for them.
5. It stores nothing and changes nothing. It never calls the app's
   restore.

What the app's checks refuse is the third failure of
[The answers](#the-answers), as at a restore. The check gives it only
once the whole file was read and found good. So a file that is also cut
or changed is "damaged or changed", as at a restore.

A good backup gives back its data version, when it was made, and how many
records and files it holds. It also gives back, for each type name, how
many of its records are not deleted: the same numbers the writer gave
when the backup was made. A type name whose records are all deleted is
not in that list. A bad backup gives the same answer a restore would
give.

Why: a backup that cannot be restored must be found on the day it is
made, not on the day it is needed. The app can read back the file it has
just written. The check also lets a screen say what a file holds before
the user restores it.

When a screen calls the check (the owner's decision):

1. **After every backup**, by itself. The app reads the file it has just
   written and checks it. The user does not have to ask. What it reads
   must be the backup it wrote: the same time it was made, to the
   millisecond, and the same counts. If a storage app hands back
   another file, for example an older copy, the backup counts as
   written, but not checked. So does one whose check could not use the
   keys, for example because the phone was locked meanwhile.
2. **Before every restore.** The app checks the file, shows what it
   holds, and asks. Only then does it restore. The restore reads the
   file again, and takes it only if it is still the backup the question
   showed: the same time it was made and the same counts. If the file
   holds another backup by then, for example because a storage app
   synced a newer one, nothing changes and the app asks again with what
   the file holds now. That backup has passed the whole check first, the
   app's own checks too.
3. There is no item to check a file on its own. To check an older file,
   the user starts a restore and cancels at the question.

Water's screens are the first
([spec.md](../apps/water/spec.md#backup-and-restore-screens)).

What the check cannot know:

- Whether the document will still be there later.
- Whether the app's database has room for the records, and its file
  store for the files.
- Whether the app's restore takes everything its checks took. That is
  what the tests of each app are for: each case that the restore
  refuses, the checks refuse too.
- How many files were left out when the backup was made. The file does
  not say it ([Files that are left out](#files-that-are-left-out)).

## Restoring a backup

A restore has two halves. The first only reads and checks. The second
changes the app.

### Reading and checking

In this order. The first rule that does not hold gives the answer.

1. Read 6 bytes. Fewer, or other bytes than `SHKBAK`: "not a backup of
   ours".
2. Read the version byte. `00`, or no byte: "damaged or changed". Higher
   than this reader knows: "made by a newer version of the app". The
   reader then stops and reads nothing more.
3. Read the rest of the header. A file that ends inside it, a length L
   outside 1 to 32, or a name with another character: "damaged or
   changed".
4. The app name is not this app's: "backup of another app". The answer
   names the app.
5. The `backup` keyset cannot be opened now: "needs keys this app does
   not have now". The key ID is not in the keyset: "needs another
   recovery key". The answer names the key ID.
6. Open the stream with the backup header as its context. Read the
   Manifest.
7. The data version is higher than the app's: "made by a newer version
   of the app". The reader stops. It has read no record and no file,
   and nothing was put into staging.
8. Read every other entry and check every rule of the body. Records and
   file streams go into staging, not into the app.
9. The stream has ended without an error, right after End, and the
   counts are right. Only now is the backup good.

Step 7 comes before the rest of the file is read. This is the owner's
decision. Two things follow:

- The answer for a backup from a newer version of the app is quick, also
  for a very large file, and such a backup takes no room on the phone.
- Such a backup answers "made by a newer version of the app" also when a
  later part of it is cut or changed. The reader never gets that far.
  The Manifest itself is given out only after the tag of its segment was
  checked, so a change in the first segment is still "damaged or
  changed".

How the answers of `core/crypto` are taken, in steps 6 to 9:

- "Made by a newer version of the app", for the version byte of the
  stream, stays that answer.
- "Needs keys this app does not have now" stays that answer. It can
  still come here, for example when the phone was locked in between.
- Every other answer of `core/crypto` is "damaged or changed". After a
  good backup header, a stream that is not a backup stream is a damaged
  file.

### The answers

A check and a restore answer with one of these, and nothing more
detailed. They are the answers of
[crypto-design.md](../security/crypto-design.md#reading-a-blob), with one
more for the app name.

| Answer | When |
|---|---|
| Not a backup of ours | The file does not start with `SHKBAK` |
| Made by a newer version of the app | A higher format version, a higher version of the stream, or a higher data version |
| Backup of another app | The app name is not this app's. Names the app. |
| Needs another recovery key | The key ID is not in the `backup` keyset. Names the key ID. |
| Needs keys this app does not have now | The app has no `backup` keyset yet, or cannot use it now |
| Damaged or changed | Everything else that a reader refuses |

Writing a backup has two answers of its own: "not ready" and "needs keys
this app does not have now".

Three things are failures, not answers about the file. They stay apart
from the answers and from each other:

1. A read or a write of the document that fails. It stays the failure it
   was, as in crypto-design.md. It is not turned into "damaged or
   changed".
2. Staging that cannot be written, for example because the phone has no
   room. An app with [large files](large-files.md#room) learns that
   before anything is put aside: it says how much room is free and how
   much stays free (`LargeFiles`), and that is compared with the length
   of the document. The check before the question of a restore does so
   once the whole document was read and found good, and what a stopped
   restore left in the staging folder is deleted. So a backup that is cut
   or damaged is called so on a phone without room too, and the answer for
   a good one holds what the question would show: when it was made and what
   it holds. A restore compares again before it reads. If there is no room
   then, the app checks the document once more, as before the question: it
   can hold another backup by now. The check of a backup that was just
   written does not look at the room: it puts nothing aside. A document
   whose provider tells no length is read until the room ends.
3. The app's own code that fails while it takes the records. A check
   runs the app's own checks of the records too. What they refuse comes
   out only once the whole file was read and found good.

No answer and no failure holds a record's content, a file's bytes or a
key.

The key ID in the header is a name, not a proof. If another recovery key
has the same four bytes, the backup header passes step 5 and the first
segment does not open: "damaged or changed".

### Staging

A restore must not change the app before the last byte was checked, and
a backup can be larger than memory. So what is read is first put aside.

1. The app gives `core/backup` one staging folder inside its private
   storage. It is not the cache folder, which Android may empty at any
   time. Water uses `shk-restore/` in the app's no-backup files folder,
   next to `shk-keys/`.
2. Each restore gets a folder of its own inside it. The folder is made
   when the first record or file arrives. A file that is refused by its
   header or by its Manifest never touches the staging folder.
3. Records go into one file there. Each file stream goes into a file of
   its own, as it is: still encrypted with the file's key. A third file
   lists the file streams, with their IDs and lengths.
4. Staged records are plaintext, like the database rows they come from
   and go to. They have the protection the database has: the app's
   private storage and Android's file-based encryption
   ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)).
5. Before the app is called, the staged files are flushed to storage.
6. The folder is deleted when the restore ends, well or badly. Each file
   is cut to zero bytes before it is deleted, and a delete that fails is
   tried once more. A file the system refuses to delete then holds no
   record, and the next start deletes it.
7. At app start, one call deletes whatever a stop left in the staging
   folder.

The staged record file is not part of the backup format. It never leaves
the app.

### Changing the app

Only after "Reading and checking" has passed, `core/backup` calls the
app's code once and hands it the checked backup: the data version, when
it was made, the counts, every record, and every staged file.

1. The app writes the records in one database transaction, through
   `RecordWriter`. If anything fails, the transaction rolls back and no
   record has changed.
2. After the transaction, the app moves the staged files it needs into
   its own file store. A move is a rename. Nothing is copied.
3. An app with no files stops after step 1.
4. An app with large files then flushes what it wrote. If the phone does
   not confirm that, the restore is done all the same, and its dialog
   asks the user to keep the backup (`NotStoredForGoodException`).

The database and the file store cannot change in one step. So the order
is fixed, and a restore can always be done again:

- A stop after step 1 and before the end of step 2 leaves records whose
  files are not there yet. Restoring the same backup again brings the
  files ([The restore rule](#the-restore-rule), point 5).

## Work that goes on

A backup or a restore belongs to the app, not to the screen that began
it. Android ends that screen for good when, for example, the user taps a
reminder of the app. Work that ended with it would leave a cut file, and
nobody would be told.

1. **One at a time.** The app has one backup or restore, which runs or
   whose dialog still shows (`RunningBackup`). Every screen of the app
   shows that dialog. While it shows, nothing else begins, also not from
   another screen. A new screen goes on with the same dialog, behind its
   own app lock.

   Nothing that the user tapped in a notification may open over that
   dialog: in its form the user could delete a record while the backup
   reads it. So an app looks the record up, and opens it, only once no
   dialog shows, and at a start once the mark of point 3 is read
   (`BackupViewModel.untilNoDialogShows`). Calendar finds out before that
   which date of an event the notification is about, because a restore
   forgets it, and reads what is stored for that date after it.
2. **The document.** Android gives the access to the document to the
   screen that opened the picker, and takes it back when that screen
   ends. The work opens the document more than once. So the app passes
   the access on to itself (`grantUriPermission`), to read, and for a
   backup also to write. It does so at the tap, before the work goes to
   another thread: the screen could end first. It gives it back when the
   work ends, and at the question of a restore when the user closes it.
   If Android stops the app in between, the rest ends when the phone
   restarts. The app does not store the address, so it does not use it
   again. If Android or the storage app refuses the access, the work
   still runs, and ends well as long as the screen stays.
3. **The mark.** One line in the file `shk-backup-mark`, in the app's
   no-backup files folder, says at the next start what the user was not
   told before the app stopped (`BackupMark`). It is flushed to storage
   before the document is opened, and before a restore. It goes when the
   user closes the dialog.

   | The line | Written | What the next start says |
   |---|---|---|
   | `backup` | When a backup begins | The backup was not finished |
   | `not-checked` and the files left out | When the document is written | Backup written, not checked |
   | `written`, the records that the dialog counts, the files, and the files left out | When the file has passed the check | Backup written |
   | `restore` | When **Restore** is tapped | The restore was not finished |
   | `restored` | When the restore has ended | Backup restored |

   A backup or a restore that failed, and whose dialog the user did not
   close, counts as not finished: what to do is the same. A check before
   the question changes nothing, so it leaves no mark. The line names no
   document and holds nothing of a record. A line that the app does not
   know is ignored. A mark that cannot be written stops no backup and no
   restore.
4. **When Android stops the app**, or the user swipes it away, the work
   ends. No service keeps it running, and there is no permission for one.
   What is left:
   - Before the document is opened, as while an app looks at its files:
     an older backup in the document is whole. The next start says "The
     backup was not finished".
   - While the document is written: it has no End, so it never counts as
     a backup, and an older backup in it is gone. The next start says the
     same.
   - While the document is checked: it is whole. The next start says
     "Backup written, not checked".
   - While a restore runs: the records change in one step, so either all
     of them came or none, and restoring the same backup again brings the
     rest ([Changing the app](#changing-the-app)). The next start says
     "The restore was not finished".

   The app does not flush the document at the end, nor its database, but
   for a restore in an app with large files
   ([Changing the app](#changing-the-app)). If the phone loses power in
   the seconds after the end, the mark can say more than reached the
   storage.
5. **Stop.** In an app with large files (`BackupFiles.Stored.large`) the
   dialog has a button, **Stop**, while the backup is written, while a
   file is checked, and while a restore reads. Nothing else closes the
   dialog. While the app looks at its files, and once a restore changes
   the app, there is none. At the very end of a backup the button does
   nothing.

   - The dialog says at once how it ended, also while a storage app does
     not answer: the backup was stopped and none was made; the backup is
     written and not checked; or the restore was stopped and nothing has
     changed.
   - The work itself ends the next time it tells how far it is. It then
     gives back the access to the document. The next work waits for that,
     so two never run side by side, and the mark of the next one is never
     removed by the one before. It can have the same document: then the
     access stays.
   - The mark stays until the user closes the dialog, as after every end,
     and goes then, also while the work still ends.
   - After a **Stop** before the document is opened, it is never opened.
     A storage app can also fail to open it after **Stop**. An older
     backup in it is then whole. So the dialog says to check that file,
     as after every backup that was not written.
6. **Keys** are used as if the screen were still there: the work takes
   each key when it needs it, and keeps none after its end
   ([crypto-design.md](../security/crypto-design.md#keys-in-memory)).
   The look of an app at its own files still runs only while a screen of
   the app is open and unlocked.

The mark is not part of the backup format. It never leaves the phone.

## The restore rule

This section is about code. It is **not part of the file format**. It
can change, and a second rule can be added, without a new format
version.

The rule is the owner's decision: **the newest edit wins, per record.**

For each record of the backup, `RecordWriter.takeFromBackup` gives one of
three answers:

| Answer | When | What is written |
|---|---|---|
| Taken | No record with this ID is stored, or the stored one has an older `updatedAt` | The record of the backup, with its four fields as they are and a new change number |
| Same | The stored record has the same `updatedAt` | Nothing |
| Stored is newer | The stored record has a later `updatedAt` | Nothing |

1. A record keeps its own `id`, `createdAt`, `updatedAt` and `deletedAt`.
   Only the change number is new, and only when something is written.
   - A record is taken only if its three times are ones a record can
     hold ([data.md](data.md#record-fields)). The file can hold any
     signed 64-bit number, and a reader of the file takes it as it is.
     `takeFromBackup` refuses a record outside those limits, and the
     restore rolls back: the third failure of
     [The answers](#the-answers).
2. A deleted record is a record like any other. If the stored record was
   deleted after the backup, it stays deleted. If the backup's deletion
   is newer, the record becomes deleted. The one exception comes from
   sync: a file's version that gave way to an older deletion
   ([sync-protocol.md](sync-protocol.md#conflict-rules), point 14) is
   later than that deletion. So a backup made before the deletion came
   brings the version back. It then waits for its stream
   ([Sending a file](sync-protocol.md#sending-a-file), point 7).
3. Records that are stored and not in the backup are left as they are.
4. Restoring the same backup twice changes nothing the second time.
5. A file's stream is moved in, whichever record won, when the file is
   not deleted after the transaction and the app has no whole stream for
   it. Whole means as long as the size in the stored record says, and so
   must the stream be that moves in.
   - This needs that an app never changes a file's content: new content
     is a new file with a new ID. Then a file's ID has one key and one
     content for good. Only its record is written again, as when **Undo**
     brings the file back or a file in Drive is renamed, so the backup's
     stream also fits a stored record that is newer.
   - Notes, Meals, Shelf, Repairs, Drive and Photos also count a stream
     that they found damaged as not whole ([Notes' spec](../apps/notes/spec.md#after-a-restore),
     point 1; [large-files.md](large-files.md#backup), point 5).

What this rule cannot do, said plainly:

- **A restore cannot undo a deletion or an edit made after the backup.**
  The later change is the newer edit, so it wins. A file's deletion that
  sync took after the backup, but that is older than the file's version
  in the backup, is the one exception (point 2). A deleted record is
  still stored, as its deletion marker, and `RecordWriter.restore` can
  bring it back. Whether an app offers that on a screen is for that app.
- Into an app with no data, for example on a new phone, a restore gives
  exactly what the backup holds.

The file does not block another rule. It is a full list of the app's
records at one moment, each with its four fields and its content, and it
says when it was made. End proves the list is whole. A "restore as it
was" mode would need only code: write every record of the backup as a new
edit, and mark as deleted every stored record the backup does not list.
No field is missing for that. Whether to build it is an
[open question](#open-questions).

For sync:

- "Same keeps the stored record" is right for a restore, which touches
  one device. In sync it would let two devices keep different records
  with the same `updatedAt`. So sync decides a tie by one fixed order,
  and all devices end the same
  ([sync-protocol.md](sync-protocol.md#conflict-rules)).
- `takeFromBackup` is the function for backups. Sync has its own,
  `takeFromSync`.

## The interface each app implements

| What | Who writes it | What it does |
|---|---|---|
| `BackupContent` | Each app, once | `dataVersion`: the app's data version. `list(into)`: lists every record and then every file into a `BackupSink`, and says how many files it left out. `checker(dataVersion)`: gives the app's own checks for a check, and for a restore that finds another backup in the file before the app asks again. `restore(from)`: takes a `CheckedBackup` into the app, and makes the app's own checks again before it writes. |
| `BackupChecker` | Each app, once | The checks of the app's `restore` before it writes, and nothing that writes: `record(record)`, `file(id, length)` and `end()`, in the order of the backup. Each refuses by throwing, as `restore` does. |
| `BackupSink` | `core/backup` | Where an app lists: `record(...)`, `file(id, length, content)`, `filesLeftOut(count)`, and `fileBytes(total)`, the bytes of all its files, for the progress |
| `BackupRecord` | `core/backup` | One record on its way: type name, the four fields (`RecordFields` of `core/data`), content |
| `CheckedBackup`, `CheckedFile` | `core/backup` | A backup that passed every check of `core/backup`, as the app gets it: its data version, when it was made, the counts, every record, and every file. A file can be opened or moved into the app's file store. |
| `Backups` | `core/backup` | Made with the app's `BackupContent`, its `BackupCrypto`, its app name, its staging folder and a clock. `export(to)` writes a backup to a URI, says when it is about to open it, and then how many records, files and left-out files there were, how many records of each type name are not deleted, and when it was made (`madeAt`). `ExportResult.Written.isThe` tells whether a backup read back is that one. `check(from)` checks one, and gives a `BackupSummary` with the same counts. `restore(from)` restores one. Each of the three can tell a `progress` how far it has come (`BackupProgress`: the bytes done, and the total when it is known). `start()` empties the staging folder at app start. With the app's `LargeFiles` it looks at the free room before a restore. |
| `ExportResult`, `CheckResult`, `RestoreResult`, `BackupAnswer` | `core/backup` | What the three functions give back: a result, or one of the answers of this page |
| `BackupRunner` | `core/backup` | `Backups` as the dialogs of an app show it: writes a backup and checks it, looks at one that was picked, restores it, and turns each result and each failure into the step to show (`BackupStep`). It holds the name of the staging folder, and empties it at app start off the main thread, which a restore waits for. It owns the one backup or restore of the app ([Work that goes on](#work-that-goes-on)). It ends a pending move of the file keys in an app that stores no files, and lets an app that wipes do so before each backup. In an app that stores files, the app's own move of the file keys and its look at every file come before each backup, and each step tells its percent. Every app that makes backups uses it ([ADR 0054](../adr/0054-repeated-app-code-moves-into-core.md#backup-and-restore-with-their-screens)). |
| `BackupViewModel` | `core/backup` | The ViewModel of the app's dialogs, one for each screen, on `BackupRunner`: which step of the app's one backup or restore shows, when none does, and which screen opens once the recovery key is there. Before that screen opens, it runs the app's read of its keys, which first lets a pending move of the file keys end or go on. |
| `BackupSectionContent`, `BackupFlow` | `core/backup` | What an app draws: the section "Backup" of its Settings, with its two rows and, while the app has no recovery key or its setup stopped half way, a note (`RecoveryKeyLine` of `core/security`); and the first-need dialog, the file picker and every dialog of a backup and a restore, on `BackupViewModel`. In an app that stores files, the screen stays on while a backup or a restore works. The way on to sync is a function that the app gives, with no default. An app that can be busy with its files answers a tap on a row itself. |
| `BackupWords` | Each app that uses `BackupFlow`, once | The app's own words in those dialogs: its name, and how many records a backup holds, such as "2 drinks". An app that wipes also gives the text that says that it could not finish deleting. An app that stores files gives its words about them (`BackupFileWords`), such as "12 files" and "Checking your files", and whether the files are named before the records. Every other word is in `core/backup`. |
| `AppBackup` | Each app that uses `BackupRunner`, once | What only the app knows: which records the dialogs count, whether it stores files, and whether it wipes. None has a default. An app that stores files (`BackupFiles.Stored`) gives its own move of the file keys and its look at every file. One whose files can be gigabytes also says how much room is free and how much stays free (`LargeFiles`): its dialogs then have **Stop**, and a restore looks at the room first. `BackupRunner` compares the answer with the app's `DatabaseFile`, and refuses to start if only one of the two knows of files. An app that wipes (`BackupWipe.BeforeEach`) gives the wipe, which runs before each backup and says whether the backup may go on. Budget goes on when only its write-ahead file could not be cut. |
| `UnreadableBackupException` | `core/backup` | What the app's `restore` and `BackupChecker` throw for a backup that this version cannot read, in an app that uses `BackupRunner` |
| `NotWipedException` | `core/backup` | What the app's `list` throws when it comes to a deleted record that is not wiped yet, in an app that uses `BackupRunner` |
| `FilesNotMovedInException` | `core/backup` | What the app's `restore` throws at its very end when some files did not come in, in an app that uses `BackupRunner`. The records are restored then. |
| `BackupDocuments` | `core/backup` | The two intents for the system file picker, the result of the picker, and the suggested file name |
| `RecordWriter.takeFromBackup` | `core/data` | The only way a record of a backup is written ([ADR 0027](../adr/0027-record-fields-and-stamping.md), point 8). It answers with a `BackupTake`. |

1. An app's code is called for a restore only with a backup that passed
   every check of `core/backup`. The app's own checks saw the file before
   the question, not the read of the restore, so its restore makes them
   again before it writes. A check calls only the app's checks, never its
   restore.
2. `core` never depends on a feature. So `core/backup` knows no table and
   no record type of any app.
3. The section and the dialogs of `core/backup` are those of
   [Water's specification](../apps/water/spec.md#backup-and-restore-screens).
   They are parts of the app's own screens: the module has no activity.
   What an app's files or its wipe add comes from the app
   ([ADR 0054](../adr/0054-repeated-app-code-moves-into-core.md#backup-and-restore-with-their-screens)).

## The system file picker

1. To make a backup, the app opens Android's "create document" screen
   (`ACTION_CREATE_DOCUMENT`) for a file that can be opened, with the
   type `application/octet-stream` and a suggested name.
2. The suggested name is the app name, the date on the phone and the
   ending `.shkbackup`, for example `water-2026-11-12.shkbackup`. The
   user may change it. A reader never looks at the name.
3. To check or restore one, the app opens Android's "open document"
   screen (`ACTION_OPEN_DOCUMENT`) for any file that can be opened. Any
   type is offered, because storage apps name the type of an unknown
   ending differently. The magic decides.
4. Both screens give back a `content:` URI. The code refuses every other
   kind of URI, and a URI whose provider belongs to the app itself, also
   with a user before the provider (`content://0@…`). The answer comes
   from another app, and an app that poses as the picker could name one
   of the app's own files that way. Such an answer is taken as leaving
   the picker (`BackupDocuments.isFromAnotherApp`).
5. The document is opened for writing in the mode that cuts off old
   content (`wt`). Without it, writing over a longer file could leave its
   old end in place.
6. The app asks for no storage permission and takes no lasting permission
   for the document (`takePersistableUriPermission`). One pick is for one
   backup with the check that follows it, or for one check with the
   restore that follows it. The app reads the document a second time for
   that, with the same pick. Until that work ends, it keeps the access
   also when the screen that opened the picker is gone
   ([Work that goes on](#work-that-goes-on), point 2).

## What a changed or cut file does

| What happened to the file | What the reader says |
|---|---|
| Cut anywhere, also exactly between two segments | Damaged or changed. No segment says "last". |
| Bytes added at the end | Damaged or changed. The last segment's tag fails. |
| One byte changed in the magic | Not a backup of ours |
| The version byte changed | Made by a newer version, or damaged or changed |
| One byte changed in the key ID | Needs another recovery key. If the changed ID is one the app has: damaged or changed. |
| One byte changed in the app name or its length | Backup of another app, or damaged or changed |
| One byte changed anywhere in the stream | Damaged or changed, at that segment |
| Segments swapped, repeated or dropped | Damaged or changed |
| The header of one backup put on the stream of another | Damaged or changed. The header is the stream's associated data. |
| The writer stopped half way | Damaged or changed. There is no End. |

In every row, the app is not changed.

What the format does not protect:

- The app name, the key ID and the format version are public.
- The length of the file shows roughly how much data the app holds. How
  many records and files there are, and how long each is, is hidden.
- A file name with the app and the date says both, unless the user
  changes it.
- An older backup of the same app is a good backup. The file cannot say
  whether a newer one exists.

## Changing the format

1. The format version is one byte. It covers the backup header after the
   version byte and the whole body: tags, fields, limits and order.
2. A change to any of them needs a new version and a decision record. A
   reader for every older version stays in the app.
3. A reader that meets a higher version stops: "made by a newer version
   of the app".
4. The stream has its own version, the version byte of blob kind 3. It
   changes only with crypto-design.md.
5. Each app has its own data version for what is inside records and
   files.
6. Not format changes: the restore rule, staging, the names in the code,
   the suggested file name and how the picker is opened.

## Example

The header and the body of one small backup, before encryption. All
values are hexadecimal unless marked.

```text
app name       water
key ID         b19d376f   (the recovery key of the vectors in
                           crypto-design.md)

backup header, 17 bytes
53484b42414b01b19d376f057761746572

associated data of the stream, 22 bytes
53484b010353484b42414b01b19d376f057761746572
```

The body has three records and one file. The type name is `example`.

```text
Manifest: data version 1, made on 2026-01-01 at 01:00:00.000 UTC
01000000010000019b77119680

Record: 00112233-4455-4677-8899-aabbccddeeff
        created 2026-01-01 00:00:00.000 UTC, updated 00:01:00.000,
        not deleted, content the ASCII text "backup record test"
02076578616d706c6500112233445546778899aabbccddeeff0000019b76daa8
000000019b76db926000000000126261636b7570207265636f72642074657374

Record: 0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff
        created and updated 2026-01-01 00:02:00.000 UTC, not deleted,
        content the ASCII text "file record test"
02076578616d706c650f1e2d3c4b5a49788695a4b3c2d1e0ff0000019b76dc7c
c00000019b76dc7cc0000000001066696c65207265636f72642074657374

Record: fedcba98-7654-4321-8fed-cba987654321
        created 2026-01-01 00:00:00.000 UTC, updated and deleted
        00:03:00.000, no content
02076578616d706c65fedcba98765443218fedcba9876543210000019b76daa8
000000019b76dd6720010000019b76dd672000000000

File: 0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff, 77 bytes: the file stream
      "file stream test" of the vectors in crypto-design.md
030f1e2d3c4b5a49788695a4b3c2d1e0ff000000000000004d53484b01022860
6162636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f10
1112131415169a858c7fe385e11df99795433c2849a9996fb194fa42f3870561
2211e018459a

End: 3 records, 1 file
0400000000000000030000000000000001
```

The body is 312 bytes. The file is 390 bytes: 17 + 5 + 40 + 312 + 16.

The whole file, encrypted. Tink cannot be told which salt and nonce
prefix to use, so this file is a test for reading. Writing is tested by
round trips.

```text
backup key     the backup key for water, from the vectors in
               crypto-design.md
salt           505152535455565758595a5b5c5d5e5f
               606162636465666768696a6b6c6d6e6f
nonce prefix   f0f1f2f3f4f5f6

file, 390 bytes
53484b42414b01b19d376f05776174657253484b010328505152535455565758
595a5b5c5d5e5f606162636465666768696a6b6c6d6e6ff0f1f2f3f4f5f654bf
5afdd024a27da06faf28e79405d2d1f5e525868e2b70286a5e7254ec1d435d10
bac2edf4e76756382f3ad3cee77a933c3899a20b996ee737ad101333fe825b61
e6dc37ca14b88d0e8f7cf7f904652d82e223b8facd0d855e71b0f2418c453041
5e32c2d65b27a3e44cd6f7429b2f3a2e681ddac04cc80bcff9de0f170d382af6
152f94342eddae83e6a8aa5cccbf8628c6e44fb670400e91100fa706d75097dc
4dadcdbcf95ba25f735fb39515cd8a1bd7cffdf331b729b27eb65f03171ef7c1
15e348425c6ae05c4c8314e59e8e339ef5c152a5fd0238a4f11bc5ad7bc9d3e8
6b20c0e961128d775dc4395bbee7001cda7f075a04b386dffd9099976b23247e
14d19c5565ebff33f0440bf5c46fefeb054829bafcb68f68ddbc3d8e7610a8d3
0d3c96c510af78397016a35b216e7e2873b07f44070eac5f118c3d1c2e9b89dc
899b22808e26
```

How the bytes are made and checked:

1. `BackupExampleFileTest` in `core/crypto` builds the stream from the
   values above with a second, separate build of the stream layout, from
   HMAC and AES-GCM alone (`ReferenceStream`, the code behind the
   vectors of crypto-design.md). The result must be these bytes. Tink
   must open them and give back the body above.
2. `ExampleFileTest` in `core/backup` reads the same bytes as a backup,
   in an app with the recovery words of the vectors. It must be a good
   backup with three records and one file, and a restore must give
   exactly the records and the file stream described above.
3. No tool outside the Gradle build makes any of these bytes.

## What the tests must cover

Unit tests in `core/backup`, on the JVM, with real keys and a fake app.

1. Round trip: an empty app; records only, one of them deleted and one
   with no content; records and files, with an empty file, a small one
   and one of three segments. Restoring twice changes nothing.
2. A file cut short: every shorter length of a small backup; a longer
   one cut in the header, at the end of a segment, 17 bytes and 1 byte
   before its end.
3. One changed byte: every byte of a small backup, one at a time. The
   answer of each part of the file is the one in the table above. One
   byte added at the end.
4. A wrong recovery key: the answer names the key ID. An app with no
   keys. A key ID in the header changed to one the app has.
5. A newer version: a higher format version, a higher version of the
   stream, a higher data version. A higher data version is refused right
   after the Manifest: the rest of the document is not read, nothing is
   put into staging, and damage in a later part is not seen. An older
   data version reaches the app's code.
6. A very large file that is never held in memory. See below.
7. Every rule of "What a reader refuses in the body", through real
   encryption.
8. The check gives, for every file of items 2 to 7, the answer a restore
   gives, and leaves the app and the staging folder as they were. It
   gives the app's checks every record and file, then the end, and
   never a backup from a newer version. What they refuse, at any step,
   passes through, and changes nothing; a file that is also cut is
   "damaged or changed". Each app's own tests show that its checks
   refuse every case its restore refuses.
9. Nothing changes on any failure: the app is as before and the staging
   folder is empty. A backup whose writing failed never restores. The
   call at app start empties what was left.
10. URIs and the picker: a backup written to and read from a document
    through Android's content resolver; writing over a longer old file
    leaves nothing of it; another kind of URI is refused; the two
    intents.
11. The example of this page opens with the real code.
12. A backup is refused before the app has a recovery key. No
    `toString` shows content.
13. Files that are left out: the result of writing carries their number,
    their records are in the backup, and their streams are not.
14. Progress: writing tells the bytes of the files out of the total the
    app gave, or no total without one; a check and a restore tell the
    bytes of the document read, out of its length, up to all of it. The
    last one before the End, and before a restore calls the app, says
    that it is the last.
15. Every word of the section and the dialogs, and the way from a tap
    through a backup and a restore.
16. Work that goes on: a backup and a restore end after their screen is
    gone, the next screen shows how, nothing else begins meanwhile, and
    what the user tapped in a notification waits for the end.
    The next start says what the user was not told, for a stop at every
    step, and says nothing once the dialog was closed. The access to the
    document is kept until the end, and then given back.
17. An app with large files: a good backup that does not fit is refused
    before the question, by one byte, and again before a restore puts
    anything aside, both with what the question shows of it. So is another
    backup that took its place after the question. One that is cut or
    changed is damaged, also without room. A document without a length is
    read. What a stopped restore left goes before the look at the room.
    **Stop** at each step, with a storage app that hangs, with one that
    fails, and with a next work on the same document and on another; that
    an older backup stays whole until the document is opened; the very
    end of a backup; and nothing of it in an app with small files.

In `core/data`: `takeFromBackup` gives each of its three answers, keeps
the four fields, takes a change number only when it writes, and several
calls in one transaction roll back together.

The very large file. One file longer than all the memory the test may
use, 2 GiB, restored through staging, would need a little over 2 GiB of
disk in every run. The check needs no disk, so the proof is split in
three, and all are cheap (`LargeFileTest`):

1. A file longer than all the memory of the test, a little over 2 GiB,
   goes into a backup and through the check. A writer and a reader run
   at the same time, joined by a pipe that holds a few megabytes at
   most. Nothing is stored. Neither the writer nor the reader can have
   held the file.
2. While a backup with a file of 64 MiB is written, the test watches how
   far the bytes taken from the file run ahead of the bytes written to
   the document. The gap never passes 4 MiB.
3. While that backup is restored, the test watches how far the bytes
   read from the document run ahead of the bytes put into staging. The
   gap never passes 4 MiB.

The first needs no disk. The third needs 64 MiB in a temporary folder
while it runs. The first proof is kept while it takes less than about a
minute in CI, the owner's limit
([Decided by the owner](#decided-by-the-owner)).

No test of `core/backup` runs on an emulator, and none opens the picker
itself. The picker is checked by hand with the first app, Water
([emulator-tests.md](../development/emulator-tests.md#what-an-emulator-cannot-check)).

## Decided by the owner

On the format and `core/backup`:

| Question | Decision |
|---|---|
| A file that is left out because its stream is not on the device | It must not be silent. The app tells the backup how many files it left out, and the result of writing a backup carries that number. No change to the file format. |
| The other choices under "Assumptions" | Accepted as they are. |
| A record that is in the app and in the backup | The newest edit wins, by `updatedAt`. The same `updatedAt` keeps the stored record. |
| What the user is told | The user guide says plainly that a restore cannot undo a deletion or an edit made after the backup. |
| The restore rule and the format | The format stays free of the rule, so that a "restore as it was" mode can be added later without a new format version. |
| Checking a backup after it is written | One function reads a backup from a URI, checks everything a restore checks, and changes nothing. The app's screens decide when to call it (below). |
| Ties in sync | Decided with the sync protocol: one fixed order, so that all devices end the same ([sync-protocol.md](sync-protocol.md#conflict-rules)). `takeFromBackup` is not sync's function. |
| The very large file test | If it takes more than about a minute in CI, a cheaper proof is used. |
| A backup with a higher data version | It is refused right after the Manifest, before anything is staged. This is a rule of the order of reading, not of the file format. |
| A backup or a restore that the app did not finish because it was stopped | The app says so at its next start, with a dialog and one **OK** ([Work that goes on](#work-that-goes-on)). |
| A backup that fails | The app never deletes its document, so that Android never writes the file's name to the phone's log ([Writing a backup](#writing-a-backup)). The dialogs for a backup that could not be written, and for keys that cannot be used now, say: "An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with Restore a backup first." |

On the backup and restore screens of Water:

| Question | Decision |
|---|---|
| When a backup is checked ([open question 2](#open-questions)) | After every backup, by itself: the app reads the file again and checks it to its last byte. And before every restore. There is no item to check a file on its own; a restore checks first and can be cancelled. |
| How a screen knows what a backup holds, for example how many drinks | `core/backup` counts, for each type name, the records that are not deleted, and gives the counts back when a backup is written and when one is checked. It reads only the four fields, never a content. No change to the file format. |

## Assumptions

Things this page chose without a decision by the owner on that point.
The owner read them and accepted them as they are. A later reader may
still object to each one.

1. The magic is `SHKBAK` and the format version is one byte.
2. The app name is in the public header.
3. The date and the counts are not in the public header.
4. The four record fields are in the container. The content is the
   app's own encoding, with the app's own data version.
5. Type names hold `a` to `z`, `0` to `9` and `_`, and are at most 64
   bytes. An app name in a backup is at most 32 letters.
6. The content of one record is at most 16 MiB. Records are small. Files
   are not records.
7. A backup holds records and files only. A setting that must come back
   is a record.
8. A file whose stream is not on the device is left out of a backup.
   By the owner's decision, this is never silent
   ([Files that are left out](#files-that-are-left-out)).
9. A backup is of one app. There is no file for the whole suite.
10. No compression.
11. The staging folder is `shk-restore/` in the app's no-backup files
    folder. It is on the same file system as the app's file store, so a
    move is a rename. Staged records are plaintext there.
12. The suggested name is `<app>-<date>.shkbackup`, the type is
    `application/octet-stream`, and the open screen offers every type.
13. When writing fails, the app leaves the document. The owner decided
    this ([Decided by the owner](#decided-by-the-owner)).
14. A check or a restore reads the document once, from start to end.
15. A restore writes records first and moves files after.
16. A reader does not check that IDs differ or that a file has a record.
    Where it matters to an app, its own checks do, at a check as at a
    restore.

## Open questions

What is left, with the work that decides it.

1. **A "restore as it was" mode.** It would bring back records that were
   deleted or changed after the backup. The format allows it. It needs a
   second `RecordWriter` function and a choice on the screen. Not built.
   The owner decides whether and when.
2. **When the app checks a backup.** Decided by the owner: after every
   backup, by itself, and before every restore. Not only when the user
   asks
   ([Checking a backup](#checking-a-backup);
   [Decided by the owner](#decided-by-the-owner)).
3. **Progress, stopping in the middle, and a long backup while the
   screen is off.** Keysets are dropped when the screen turns off, and a
   backup that is being written may finish
   ([crypto-design.md](../security/crypto-design.md#keys-in-memory)).
   What keeps the app running for a backup of many gigabytes is not
   decided. A backup or a restore goes on when its screen is gone, and
   when Android stops the app, the next start says that it was not
   finished ([Work that goes on](#work-that-goes-on)). Water stores no
   files and has what it needs: a dialog with a progress circle and no
   button, no way to stop in the middle, and no service that keeps the
   app running. Answered for Notes in
   its [specification](../apps/notes/spec.md#writing): a progress bar
   and the percent from `BackupProgress`, the screen kept on while a
   backup, its check or a restore runs, and no service and no
   permission for one. A backup that Android stops is not made. For
   files of several gigabytes the answer is the same, with a button to
   stop ([large-files.md](large-files.md#long-work);
   [Work that goes on](#work-that-goes-on), point 5).
4. **One snapshot of records and files.** How an app with files makes
   sure that a file in a backup is the content its record describes,
   when a file can change while a backup runs. Answered for Notes in its
   [specification](../apps/notes/spec.md#writing), point 3: one read of
   the database gives every record and the list of files, a file never
   changes, and no stream is removed while a backup is written.
5. **What Water puts in**, and its type names and contents. Answered in
   Water's
   [specification](../apps/water/spec.md#backup-contents): data version
   1, the types `intake`, `goal` and `settings`, and no files.
6. **Whether the content of a record is also the plaintext of a sealed
   record in sync.** Decided: one encoding. The plaintext of a sealed
   record is the Record entry of this page, with five bytes before it
   and a stream part after it
   ([sync-protocol.md](sync-protocol.md#the-sealed-record)). A sealed
   record is at most 524,288 bytes, so a record that a backup takes can
   be too large for sync. No app has one today.
7. **Ties in sync.** Decided
   ([sync-protocol.md](sync-protocol.md#conflict-rules)).
8. **Purged deletion markers and old backups.** Decided: deletion
   markers are never purged in this version of sync. So an old backup
   cannot bring a deleted record back
   ([sync-protocol.md](sync-protocol.md#deletion-markers)).
9. **A backup made with an older recovery key** opens while that key is
   still in the `backup` keyset. Nothing drops an old key by itself
   ([sync-protocol.md](sync-protocol.md#what-the-rules-give)). An app
   that was set up with the new words only does not hold the old key.
   How it takes the older words belongs to the screens of a new
   recovery key, which are open
   ([crypto-design.md](../security/crypto-design.md#a-new-recovery-key)).
