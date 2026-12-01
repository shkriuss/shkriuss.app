# 0046 A file of a deleted note goes with the note's time

- Status: Accepted
- Date: 2026-11-30
- Source: the owner's answer at prompt R9, before Notes' sync was built.
  Claude asked what happens to a file of a note that another phone
  deleted, and the owner chose "Note's time". Written in Notes'
  specification ([Sync](../apps/notes/spec.md#a-file-of-a-deleted-note))
  in the pull request that makes Notes sync.

## Context

- In Notes, a file belongs to a note. **Delete note** marks the note and
  its shown files deleted, in one transaction. When its **Undo** ends,
  they are wiped
  ([0042](0042-wiping-the-content-of-deleted-records.md)).
- With sync, another phone can add a file to a note that this phone
  deletes before it sees the file. Then a file that is not deleted can
  come for a note that is deleted here, or a note's deletion can come
  while one of its files is not deleted here.
- Notes' sweep marked such a file deleted, with the time of now. The
  protocol forbids that write
  ([sync-protocol.md](../architecture/sync-protocol.md#conflict-rules),
  point 10): it carries the time of now, so it wins on every device, and
  each device would write it with another time. It could also delete a
  file that another device added after the note's deletion, if the file
  came before the note's newer version.
- Left as it is, such a file would keep its name and its wrapped key on
  every phone and on the server, and its chunks on the server, for good.
  That goes against the wipe that the owner decided for Notes.
- Adding a file, removing it and bringing it back each raise the note's
  `fileChanges` in the same transaction. Notes writes the note first,
  and the file that is added or comes back takes the note's very
  `updatedAt` (`at`, [data.md](../architecture/data.md#writing-records),
  point 8). **Undo** of **Delete note** brings back the note first, later
  than each of its files' last time, then the files with its time. So,
  on the device that wrote them, a note's `updatedAt` is never before
  that of a file of it that is not deleted, even if the clock moved
  between the two writes, and the note goes to other devices before its
  file, with a lower change number.
- Every write of `RecordWriter` that moves `updatedAt` takes the time of
  now, or one millisecond after the record's last one
  ([data.md](../architecture/data.md#writing-records), point 8).

## Decision

1. `RecordWriter` gets one more write, `deleteAndWipeAt(id, at) {
   current -> wiped }`. It acts only on a record that is not deleted and
   whose `updatedAt` is before `at`. In one write it sets `updatedAt` and
   `deletedAt` to `at`, puts the content in its table's wiped form, and
   gives the record a new change number. `createdAt` and `id` stay. It
   returns null, and writes nothing, for any other record.
2. `at` is the time of another record, never the clock's. The app says
   in its specification which record, and when.
3. Notes uses it for each file of a note that is deleted and wiped: a
   file that is not deleted and whose `updatedAt` is before the note's
   gets the note's `updatedAt`. A file with the note's time or a later
   one stays as it is, and shows nowhere until a later version of its
   note comes.
4. Notes does it in its sweep (at every start, before a backup, after a
   restore), when the **Undo** of a deleted note ends, and in the
   transaction of each page of sync that takes the note or the file.
5. Rule 10 of the protocol's conflict rules allows this write. It still
   forbids any write with the time of now because another record is
   deleted or missing.

## Options rejected

- **Hidden, never written.** The file stays as it came, hidden while its
  note is deleted, and its stream leaves this phone. The owner rejected
  it: the names and keys of deleted files would stay unwiped on every
  phone and on the server, and their chunks on the server.
- **The time of now**, as the sweep did. Forbidden by the protocol's rule
  10: it wins on every device, each device writes another record, and it
  can delete a file added after the deletion.
- **Bring the note back** when a file of it comes that is not deleted.
  That is a write of the note with the time of now: the same fault.

## Consequences

- Every device that has the note and the file writes the very same
  record, so they agree with no further exchange: when one device's
  version comes to another, the two are "the same" and nothing is
  written.
- The write never wins over a version made after the deletion. Adding a
  file or bringing one back writes its note later than the deletion, so
  that version of the note wins over the deletion and the note comes
  back. The file is then not deleted, and its `updatedAt` is not before
  the note's.
- A file with exactly the note's time is left alone. Written, it would
  lose the tie to the file that is not deleted (step 2.1 of the conflict
  rules), and devices would send it back and forth.
- An empty note that is deleted looks wiped while its **Undo** is open.
  Notes leaves its files, and its deletion, alone until the Undo is
  over.
- A known limit, which the owner kept on 2026-11-30: in one case the end
  depends on the order of arrival, against rule 6 of the conflict rules.
  A file is added on device A; device B deletes the note before it sees
  the file; A, which has not seen the deletion, then edits the note. If
  the file reaches B before A's edit, the file goes with the note's time
  on every device; if the edit comes first, the file stays. Every device
  ends the same either way, and nothing is sent back and forth. The
  option rejected above, "Hidden, never written", has no such case.
- A sync server that changes the order of records can use that race
  when it happens, to make such a file go. It cannot cause the race,
  and it reaches no other record. The owner kept the limit with this
  in view; the protocol's
  [Attacks considered](../architecture/sync-protocol.md#attacks-considered)
  and the [threat model](../security/threat-model.md#a-compromised-or-curious-sync-server)
  say so.
- No byte, call or limit of the protocol changes. No version of Notes
  synced before this rule, so no version number changes.
- `core/data` gets the write and its tests.
  [data.md](../architecture/data.md#writing-records), the protocol's rule
  10 and Notes' specification say so.
- Drive and Photos, or any later app whose records belong to another,
  can use the same write. Each says so in its specification.
