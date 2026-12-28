# 0042 Wiping the content of deleted records

- Status: Accepted
- Date: 2026-11-24
- Source: the specification of Notes
  ([spec.md](../apps/notes/spec.md#removing-a-file-and-the-wipe)). The
  owner decided that the text and the files of a deleted note are wiped
  when its **Undo** ends, with a new write in `core/data` for every app.
  Claude proposed the details in
  [pull request 109](https://github.com/shkriuss/shkriuss.app/pull/109),
  and the owner accepted them in the review of that pull request, on
  2026-11-24.

## Context

- Deleting a record only marks it. The row stays, with its content, as
  its deletion marker ([data.md](../architecture/data.md#writing-records),
  points 3 and 5). A deleted record cannot be updated.
- Deletion markers are needed: the restore rule compares them with the
  records of a backup, and sync will send them. When a marker may be
  purged is for the sync design ([0009](0009-sync-protocol-and-server.md)).
- So the content of a deleted record stays on the phone, and in every
  later backup, for good. Tasks keeps the titles of deleted tasks this
  way ([its spec](../apps/tasks/spec.md#open), point 2).
- Notes holds long private text and files. Someone who deletes a note
  expects it to be gone.
- [0027](0027-record-fields-and-stamping.md), point 8, gives restore and
  sync writes of their own in `RecordWriter`, and no direct writes.

## Decision

1. `RecordWriter` gets one more write, `wipe(id) { current -> wiped }`.
   It acts only on a record that is deleted. The app's function returns
   the record with its content in the table's wiped form. It returns
   null for a record that is not stored, not deleted, or already wiped.
2. A wipe keeps all four record fields as they are, `updatedAt` too, and
   gives the record a new change number. A wipe is not an edit: it must
   not change which edit wins in a restore, or later in sync.
3. Each table that is wiped has a **wiped form**: the value of every
   content column after a wipe. Its spec names it, and says whether a
   record that is not deleted can hold the same values, such as an empty
   note. Where the wiped form is outside the table's usual limits, as
   for a file, a restore refuses a deleted record that is partly wiped.
   Where it is within them, as for a note, a partly wiped record cannot
   be told from a good one, and any content within the limits is taken.
   A record that is not deleted follows the table's usual limits.
4. A wiped record is never brought back with `restore`. **Undo** is for
   the time before the wipe.
5. A file's wrapped key is content, so a wipe clears it. The app removes
   the file's stream after the wipe commits. Then no file of the app
   holds the key or the stream. Old blocks that the flash storage keeps,
   of the stream or of the database, are out of reach of apps and under
   Android's file-based encryption. An old block that held the wrapped
   key could still be opened with `file-key`, and a backup made before
   the wipe still holds both.
6. An app that wipes opens its database with SQLite's `secure_delete` on,
   so the cleared bytes are written over in the database file. After a
   wipe, SQLite also writes the database file anew, with `VACUUM`
   ([The file is written anew](#the-file-is-written-anew)). Then, and at
   every start whether or not anything was wiped, the app checkpoints the
   write-ahead file and cuts it to zero, also after a stop between the
   wipe and the checkpoint. Cutting the write-ahead file does not write
   over its old frames.
7. Each app decides whether and when it wipes. Notes is the first: when
   the **Undo** of a delete ends, at every start, before a backup lists
   its records, and after a restore.

### The file is written anew

`secure_delete` alone does not clear every copy. When a row grows, SQLite
divides its page or moves its rows to another one. An old copy of a row
can then stay in the unused part of a page, and nothing writes over it
later: the row is wiped, the write-ahead file is cut, and the words are
still in the database file. After random edits and wipes this was so in 3
to 10 of 100 files, depending on the app, on the SQLite of Android 15, 16
and 17.

1. A write that clears words marks the database file as owed a rewrite, in
   the same transaction. So the mark is there when the wipe is, also after
   a stop, and it is not there when the wipe rolled back.
   - `RecordWriter` does so for a wipe, and when a deletion from a backup
     or from sync replaces a stored record.
   - An app that clears words with another write calls `oweRewrite`.
     Calendar does, when one date of an event is deleted alone.
   - So does an app that deletes a record which is in its wiped form
     already: its wipe finds nothing to clear, but its earlier words can
     still be in the file. Notes does, for a note that was emptied by
     hand.
2. The mark is SQLite's `application_id`, a number in the first page of
   the file that SQLite leaves to the app. It needs no table, so no app's
   schema changes. It goes into no backup and no sync. A file from an
   older version has the number 0, which means owed: so each app's file
   is written anew once after the update.
3. The checkpoint after a wipe, and the one at each start, first look at
   that mark. Only when it is owed, SQLite runs `VACUUM`: it makes the
   whole file anew from the rows, in one transaction that goes through
   the write-ahead file. Then the checkpoint moves the new pages into the
   database file, cuts it to its new length and cuts the write-ahead
   file.
4. No record can be lost by it. Until SQLite commits, the old file is as
   it was. A stop or a loss of power at any moment leaves the old file or
   the new one, both with every record. If it fails, as on full storage,
   the mark stays, and it is tried again after the next wipe or at the
   next start.
5. It does not begin, and the mark stays,
   - on a file larger than 100 MB. Android's SQLite keeps what is
     temporary in memory, so the words go into no other file. But the new
     file then takes as much memory as it is large, and the other writes
     of the app wait for a second or a few;
   - with less free storage than twice the file;
   - on a file in which SQLite's own check finds anything wrong. A new
     file would hold only what SQLite can still reach
     ([0051](0051-a-damaged-database-is-kept.md));
   - after three tries in a row that the app did not outlive. The next
     wipe asks again.
6. A failed `VACUUM` stops nothing: the checkpoint still runs, and a
   backup is still made.

## Options rejected

- **`secure_delete` alone, with a sentence in the docs.** The words of a
  deleted note would stay on the phone for as long as the app is
  installed, and nobody could see it.
- **Writing over the unused parts of the pages ourselves.** A fault in
  that code would damage the only copy of the records. A second handle on
  the file also breaks SQLite's locks.
- **A new file that takes the place of the old one** (`VACUUM INTO`, or a
  copy). Every connection must be closed first, and a stop between the
  steps can lose what the write-ahead file still holds.
- **Copying the rows into new tables.** Our own code would have to make
  Room's tables and indexes again, in every app, and a fault in it could
  lose records. SQLite does the same for the whole file by itself.
- **`VACUUM` at every start.** It writes the whole file for nothing on
  most days.
- **Keep the content until a purge**, as Tasks does. The owner rejected
  it for Notes: deleted private text and files would stay on the phone
  and in every later backup.
- **Purge the row.** A purge removes the marker. A restore of an older
  backup would then bring the note back, and sync needs the markers.
  When markers may be purged is for the sync design.
- **Clear the content with `update` before `markDeleted`.** Two edits
  that move `updatedAt`. **Undo** could not bring the text back, and the
  clearing would count as an edit by the user.
- **A trash for 30 days.** The owner chose **Undo**.

## Consequences

- [data.md](../architecture/data.md) gets the write and its rules when it
  is built, with tests in `RecordWriterTest`. `checkDaoRules` needs no
  change: the write goes through `rawUpdate` in `RecordWriter`.
- The wiped form is part of each app's backup content. A change of it
  raises the app's data version.
- What a wipe cannot do: a backup made before it still holds the
  content, and the phone's flash storage may keep old blocks, under
  Android's file-based encryption. The user guide of each app that wipes
  says so.
- While the database file is not written anew, an old copy of a wiped
  row can stay in it: in a file larger than 100 MB, on storage without
  room, in a damaged file, and after three tries that ended the app. The
  owner accepted this exception, on 2026-12-28. The copy is in the app's
  private storage, under Android's file-based encryption, and goes into
  no backup and no sync.
- An edit is not a wipe. An earlier version of a text that is not
  deleted can stay in the unused part of a page until the next wipe.
- A wipe writes the whole file twice, first into the write-ahead file,
  then into the database file. That takes about a tenth of a second for a
  file of 12 MB, and a second or two for one of 100 MB, on the machine of
  the build. It runs in the background, and reads go on beside it.
- The sync design must carry wipes, and end a wiped and an unwiped
  marker with the same `updatedAt` as wiped on every device.
- Tasks and later apps may use the wipe. Each decides in its own spec.
- [threat-model.md](../security/threat-model.md) and
  [data-inventory.md](../security/data-inventory.md) say what a wipe
  removes in Notes.
