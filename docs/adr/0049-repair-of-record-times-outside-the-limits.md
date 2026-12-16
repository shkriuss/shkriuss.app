# 0049 The repair of record times outside the limits

- Status: Accepted
- Date: 2026-12-15
- Source: the owner's request in a session on 2026-12-15: "Also fix the
  repair of old records outside the limits". Since
  [pull request 220](https://github.com/shkriuss/shkriuss.app/pull/220),
  a write holds the clock's time to the limits, but what an older
  version stored stayed as it was. Claude proposed how to repair it in
  the pull request that adds the repair. For a time past the year 9999,
  the owner chose the time of the repair: "Now".

## Context

- A record's `createdAt`, `updatedAt` and `deletedAt` are from 0 to
  253,402,300,799,999, the last millisecond of the year 9999
  ([data.md](../architecture/data.md#record-fields)). A backup check, a
  restore and every other phone refuse a record with another time: sync
  skips it as "not valid".
- Water 1.0.2, Reminders 1.0.1, Tasks 1.0.0, Notes 1.0.0 and their older
  versions stamped a record with the clock's time as it was. With the
  phone's clock set before 1970 or past the year 9999, a record got a
  time outside the limits. Water also stored such a clock's day as the
  day of a drink or the first day of a goal, outside 1970-01-01 to
  9999-12-31 ([Water spec](../apps/water/spec.md#table-intake)).
- Later versions hold the clock's time to the limits
  ([data.md](../architecture/data.md#record-fields), point 3).
- While a phone holds such a record, deleted or not, every backup it
  makes says "This backup cannot be used", and other devices skip the
  record. Sync sends a record again only when it gets a new change
  number. In Notes, a deleted note with such an `updatedAt` cannot give
  its time to its files
  ([0046](0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
- `createdAt` never changes, and `updatedAt` never moves back
  ([0027](0027-record-fields-and-stamping.md), point 5).
- A migration changes tables, not records
  ([data.md](../architecture/data.md#how-to-change-a-schema)).

## Decision

1. At every start, Water, Tasks, Reminders and Notes repair each
   record, deleted or not, with a `createdAt`, `updatedAt` or
   `deletedAt` outside the limits. Notes does it as the first step of
   its sweep, which also runs before a backup and after a restore.
   Budget has no repair: no version of it stamped the clock's time as
   it was.
2. A time before 1970 becomes 0. A time past the year 9999 becomes the
   time of the repair, held to the limits, or the latest of the
   record's times within the limits if that is later. A time within the
   limits stays. `createdAt` and `deletedAt` stay at or before
   `updatedAt`. Notes gives every record of one sweep the same time of
   the repair, so that a note and its files keep the order of their
   times
   ([0046](0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
3. Water also moves the `day` of a drink and the `fromDay` of a goal to
   the nearest day from 1970-01-01 to 9999-12-31.
4. Nothing else in the record changes. The record gets a new change
   number, so sync sends it, and the app pokes the Sync app.
5. The write is `RecordWriter.repair`, one record per write. A write
   that is refused leaves the rest for the next start. Notes' sweep is
   one transaction, so there a refused write rolls the sweep back, and
   the next start tries again.
6. It is the only write that changes `createdAt`. It moves `updatedAt`
   back only from a time past the year 9999. It acts only on a time
   that no backup and no other phone takes, so no copy of the record
   anywhere holds the time it replaces.
7. Notes leaves a record of the **Undo** that is open for the next
   sweep, so that the **Undo** still brings it back.

## Options rejected

- **A migration.** It runs once, and these databases are at version 2
  already. A migration changes tables, not records, and a record stored
  later by a wrong clock in an app that is not updated yet would stay.
- **Leave such a record out of backups and sync.** The record would be
  missing from every backup, and other phones would never get it. A
  deleted one would lose its deletion marker there.
- **The last time a record can hold, for a time past the year 9999.**
  It is what a clock past the year 9999 gives today
  ([data.md](../architecture/data.md#record-fields), point 3). But a
  write never moves `updatedAt` past the last time, so every later edit
  and delete of the record writes the same `updatedAt`, and sync
  decides between two versions by the tie order. A deletion then always
  loses ("not deleted wins"), so once two phones hold the record, no
  phone can delete it, and an edit stays only if its plaintext sorts
  later. Not chosen by the owner.

## Consequences

- After the repair, a backup can be used, and sync sends the record to
  other phones.
- A record repaired from past the year 9999 can still be changed and
  deleted, on this phone and on others. Another phone's edit that is
  later than the repair wins over it. A record repaired to 0 loses to
  every other version of it.
- In Water, two goals can move to the same first day. The rule of the
  goal of a day picks the one that counts
  ([Water spec](../apps/water/spec.md#the-goal-of-a-day)).
- A backup file made by an older version with such a record stays as
  it is. Its check still refuses it.
- [data.md](../architecture/data.md#the-repair-of-times-outside-the-limits)
  describes the write. Each app's specification says when it runs:
  Water ([The database](../apps/water/spec.md#the-database), point 6),
  Reminders
  ([Backup contents](../apps/reminders/spec.md#backup-contents), point
  5), Tasks ([Backup contents](../apps/tasks/spec.md#backup-contents),
  point 6) and Notes
  ([Removing a file, and the wipe](../apps/notes/spec.md#removing-a-file-and-the-wipe),
  point 3).
- [0027](0027-record-fields-and-stamping.md), point 5, has this
  exception, and the one in
  [0050](0050-a-file-that-cannot-be-sent-gives-way-to-its-deletion.md).
