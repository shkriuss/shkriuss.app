# Data

How the apps store their records: Room on the system SQLite, the fields
every record has, how every write stamps them, the change number and the
"changed since" query, and how schemas and migrations are kept and tested.

The code is in `android/core/data`. The test helpers are in
`android/core/testing`.

## At a glance

| Part | What | Where |
|---|---|---|
| Database library | Room 3.0.3 | `android/gradle/libs.versions.toml` |
| SQLite | The system SQLite, through `SystemSqliteDriver`, on `androidx.sqlite` 2.7.1 | `systemSqliteDatabaseBuilder` |
| A damaged file | Kept. The app asks what to do. | `DatabaseFile` |
| Storage that opens no file | Every screen says that it could not open. | `systemSqliteDatabaseBuilder` |
| Room's code generator | Room's compiler, run by KSP 2.3.13 | `shkriuss.android.room` plugin |
| Record fields | `id`, `createdAt`, `updatedAt`, `deletedAt` | `RecordFields` |
| Change number | `changeNumber`, local, from one counter per database | `Record`, `ChangeCounter` |
| Writes | Stamped by `RecordWriter`. Deletes only mark. | `RecordWriter` |
| Changes since a point | `RecordDao.changedSince`, by change number | `ChangedSince.kt` |
| Reads for a screen | Read again after each write, and after a failure | `ReadFailures.kt` |
| DAO rules | DAOs only read; only `RecordWriter` writes | `checkDaoRules` |
| Schemas | One JSON file per database version, committed | `schemas/` in each module |
| Migration tests | `MigrationTestRule` | `core/testing` |

Decisions: [ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)
(Room on the system SQLite),
[ADR 0026](../adr/0026-room-build-tools.md) (KSP, Room's Gradle plugin,
the committed schemas),
[ADR 0027](../adr/0027-record-fields-and-stamping.md) (how the record
fields and the change number are stored and stamped) and
[ADR 0051](../adr/0051-a-damaged-database-is-kept.md) (a damaged file is
kept).

## The database

1. Every app database is a Room database on the system SQLite. The driver
   is `SystemSqliteDriver`. The app ships no SQLite and no native code.
2. Build every database with `systemSqliteDatabaseBuilder`. It takes the
   app's one `DatabaseFile` ([A damaged file](#a-damaged-file)):

   ```kotlin
   val file = DatabaseFile(context, "water.db", folders = emptyList())
   val database = systemSqliteDatabaseBuilder<WaterDatabase>(file)
       .addMigrations(*WaterMigrations.All.toTypedArray())
       .build()
   ```

3. Room 3 picks `AndroidSQLiteDriver` of `androidx.sqlite` when no driver
   is set. Never build a database without the builder: that driver lets
   Android delete a damaged file. `SystemSqliteDriver` works in the same
   way but for that and for point 8.
4. The build refuses the bundled SQLite driver (`androidx.sqlite:sqlite-bundled`)
   in every module, with a message that names hard rule 2. The APK rules
   check would also find its native library in an APK
   ([build.md](../development/build.md#apk-rules-check)).
5. The database file is protected by Android's file-based encryption. The
   app adds no encryption to rows (ADR 0004).
6. Room checks, when it opens a database, that a migration exists for every
   version step. If one is missing, it stops. Never call
   `fallbackToDestructiveMigration`: it deletes every record.
7. Write transactions work with `SystemSqliteDriver`. DAO calls inside
   `withWriteTransaction` run in that transaction, and a failure rolls all
   of them back. `RecordWriterTest` checks this.
8. A text is stored as the app gave it, also one that starts with U+FEFF
   or U+FFFE, which SQLite on its own changes. Half an emoji is stored as
   "?", as a backup and sync write it. `boundText` in the driver does
   both, for every value of every statement
   ([ADR 0061](../adr/0061-texts-that-sqlite-stored-in-another-form.md)).

## Record fields

Every table that stores records has these columns (ADR 0027).

| Column | SQL type | What it holds | Changes | In a backup and in sync |
|---|---|---|---|---|
| `id` | `TEXT NOT NULL`, the primary key | A random UUID (version 4), 36 characters, lower case | Never | Yes |
| `createdAt` | `INTEGER NOT NULL` | When the record was created, in milliseconds since 1970-01-01T00:00:00Z. A copy under a new ID holds the one of the record it copies ([A copy under a new ID](#a-copy-under-a-new-id)). | Never, but by the repair of a time outside the limits ([The repair](#the-repair-of-times-outside-the-limits)) | Yes |
| `updatedAt` | `INTEGER NOT NULL` | When the record last changed, deletion included, in the same unit | Only forward, but by the repair of a time outside the limits, and when a file's version gives way to a deletion from sync ([Records from sync](#records-from-sync)) | Yes |
| `deletedAt` | `INTEGER`, may be null | When the record was deleted, or null | Set by a delete, cleared by a restore | Yes |
| `changeNumber` | `INTEGER NOT NULL`, with a unique index | The record's place in the order of changes in this database | On every write, to a new, higher number | No |

The first four are `RecordFields`. They travel with the record. The change
number is a column of its own, so it stays on the device.

`RecordIds` checks the form of an `id`. No write does, so an app checks
the ID of each record from a backup or from sync, and each ID by which
one record names another. What else a column may hold in place of an ID,
such as `""` for Inbox in Tasks, is the app's own rule.

The three times have limits. `createdAt`, `updatedAt` and `deletedAt` are
from 0 to 253,402,300,799,999, the last millisecond of the year 9999
(`RecordTimes`).

1. `RecordWriter.takeFromBackup` refuses a record with another value, and
   writes nothing. An app's restore then rolls back
   ([Records from a backup](#records-from-a-backup)).
2. No write moves `updatedAt` past the last value. A record that holds
   it keeps it.
3. A write that takes the clock's time holds it to these limits. A clock
   before 1970 gives 0, and a clock past the year 9999 gives the last
   value. So a wrong clock never gives a record a time that a backup or
   another phone refuses.
4. The limit keeps a time away from the end of a 64-bit number, where
   "one millisecond later" does not exist. Without it, a record of a
   backup with such a time could move back at its next change, and the
   same backup could then bring a deleted record back.
5. Older versions of the apps stamped the clock's time as it was. A
   record they stored with a time outside the limits is repaired at
   every start
   ([The repair of times outside the limits](#the-repair-of-times-outside-the-limits)).

There is no index on `updatedAt`. An app that needs one, for example to
sort by the last change, adds its own.

Each database also has one table that is not a record table:
`change_counter`, with one row that holds the last change number handed
out (`ChangeCounter`).

An entity embeds `RecordFields`, has a `changeNumber` and implements
`Record`:

```kotlin
@Entity(
    tableName = "intake",
    primaryKeys = ["id"],
    indices = [Index("changeNumber", unique = true)],
)
data class IntakeEntity(
    @Embedded override val record: RecordFields,
    override val changeNumber: Long,
    val amountMl: Int,
) : Record<IntakeEntity> {
    override fun withRecord(record: RecordFields, changeNumber: Long) =
        copy(record = record, changeNumber = changeNumber)
}
```

The database lists `ChangeCounter` among its entities:

```kotlin
@Database(entities = [IntakeEntity::class, ChangeCounter::class], version = 1)
abstract class WaterDatabase : RoomDatabase() { /* ... */ }
```

`MigrationTestRule.checkNewestFollowsRecordConventions()` fails the tests
of any database whose newest schema breaks these rules: a missing column,
a wrong type, a wrong primary key, no unique index on `changeNumber`, or
no `change_counter` table.

## Writing records

All writes go through a `RecordWriter`, one per table, but for the one
second writer that point 8 names. It takes the database, the table's DAO,
a `Clock` and an `IdSource` through its constructor.

1. `create { fields, changeNumber -> ... }` gives the record a new ID from
   the `IdSource`, and sets `createdAt` and `updatedAt` to now.
   `deletedAt` is null.
2. `update(id) { current -> changed }` reads the stored record, applies the
   change and writes it back. `updatedAt` moves forward. If nothing
   changed, nothing is written.
3. `markDeleted(id)` sets `deletedAt` and `updatedAt` to now. The row
   stays. Deleting never removes a row.
4. `restore(id)` clears `deletedAt` of a deleted record, for example to
   undo a deletion. `updatedAt` moves forward.
5. A deleted record cannot be updated or deleted again until it is
   restored. `update`, `markDeleted` and `restore` return null when there
   is no record they can change.
6. Each of these writes is one write transaction, and takes the next
   change number in it (see below).
7. The callers never set the record fields or the change number. `create`
   and `update` ignore any change a caller makes to them. One write keeps
   a `createdAt` that is not now: `createCopy` gives a new record the one
   of the stored record it copies (point 13). One write changes
   `createdAt`: `repair` (point 14).
8. `updatedAt` always moves forward, even when the clock was set back. A
   write sets it to now, or to one millisecond after the record's last
   `updatedAt` if that is later. It stops at the last time a record can
   hold ([Record fields](#record-fields)), and it never moves back, but
   by `repair` (point 14), and by `takeFromSync` when a file gives way
   to its deletion ([Records from sync](#records-from-sync), point 2).
   One write takes another record's time instead of now: see point 12.
   Two records written in one transaction can be tied in time: `update`,
   `markDeleted` and `restore` can be given a time that `updatedAt` must
   not be before, `notBefore`, and `create` with a reserved ID,
   `markDeleted` and `restore` the exact time to write, `at`, which is the
   other record's time and never the clock's. A delete or a restore with
   `at` must still move `updatedAt` forward. Notes writes a note first,
   then its files with the note's time, when a file is added or comes
   back and when a note is deleted, so that the note is never the older
   of the two
   ([ADR 0046](../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
   Trades writes a trade first, then its buy or sell with the trade's
   time. `update` has no `at`, so for a changed buy or sell Trades makes a
   second `RecordWriter` for that table, whose clock shows the trade's
   time. It always writes that very time: the trade was written with a
   `notBefore` later than the last `updatedAt` of the buy or sell.
9. `takeFromBackup(record)` takes one record of a backup, and
   `takeFromSync(record, yields, tie)` one record that came through sync. They
   are the writes that keep the record fields they are given, because
   such a record was stamped when it was first written. See below.
10. Two writes are not edits by the user. They keep the four record
    fields as they are, `updatedAt` too, and give the record a new
    change number: `wipe` and `sealFileKeyAgain`. See
    [Writes that are not edits](#writes-that-are-not-edits).
11. `reserveId()` hands out the ID of a record before it is created, for
    a record whose file must be written first. See
    [A reserved ID](#a-reserved-id).
12. `deleteAndWipeAt(id, at) { current -> wiped }` deletes and wipes a
    record with the time of another record. See
    [A deletion with another record's time](#a-deletion-with-another-records-time).
13. `createCopy(id)` stores a copy of a record under a new ID, with the
    record's own `createdAt`. See
    [A copy under a new ID](#a-copy-under-a-new-id).
14. `repair(id, at) { current -> repaired }` repairs a record that an
    older version stored with times outside the limits, or with a value
    of the app outside its limits, such as a day in Water or a title. See
    [The repair of times outside the limits](#the-repair-of-times-outside-the-limits)
    and [The repair of texts](#the-repair-of-texts).

### Records from a backup

`takeFromBackup` is the only way a record of a backup is written
([ADR 0008](../adr/0008-backup-file-format.md),
[backup-format.md](backup-format.md#the-restore-rule)). The rule is: the
newest edit wins.

| Answer (`BackupTake`) | When | What is written |
|---|---|---|
| `TAKEN` | No record with this ID is stored, or the stored one has an older `updatedAt` | The record of the backup |
| `SAME` | The stored record has the same `updatedAt` | Nothing |
| `STORED_IS_NEWER` | The stored record has a later `updatedAt` | Nothing |

1. The record keeps its `id`, `createdAt`, `updatedAt` and `deletedAt`.
   The clock and the ID source are not used.
2. The change number that comes with the record is ignored. The record
   gets the next one of this database, and only when it is written.
3. A deleted record is taken like any other. So a record that was deleted
   after the backup stays deleted, and a deletion in the backup that is
   newer deletes the stored record. The one exception is a file's
   version that gave way to an older deletion from sync
   ([Records from sync](#records-from-sync)): it is later than that
   deletion, so a backup made before the deletion came brings it back.
4. Taking the same records twice writes nothing the second time.
5. An app takes all records of a backup inside one write transaction.
   The calls join it, and a failure rolls all of them back.
   - A record whose `createdAt`, `updatedAt` or `deletedAt` is outside
     the limits of [Record fields](#record-fields) is such a failure:
     `takeFromBackup` throws `IllegalArgumentException`.
   - An app checks first, with `RecordFields.timesAreWithinLimits`, and
     gives the answer it gives for any record it cannot read.
6. It is the function for backups. Sync has its own, because there the
   same `updatedAt` must end the same on every device.

### Records from sync

`takeFromSync` is the only way a record that came through sync is
written ([sync-protocol.md](sync-protocol.md#conflict-rules)).
`core/sync-client` calls it, through the app.

| Answer (`SyncTake`) | When | What is written |
|---|---|---|
| `TAKEN` | No record with this ID is stored, or the one that came wins, or the stored one yields to it | The record that came |
| `SAME` | The two are the same | Nothing |
| `STORED_WINS` | The stored record wins | Nothing |

1. The one with the later `updatedAt` wins. With the same `updatedAt`,
   the function `tie` that the caller gives decides, by the order of the
   protocol. It returns a positive number when the record that came
   wins, 0 when the two are the same, and a negative number when the
   stored one wins.
2. A stored record that would win is still written over when the
   function `yields` that the caller gives returns true for it. Sync
   passes true only for a file's version that is not deleted, whose
   stream is not on this phone or does not fit it, when that file's
   deletion comes
   ([sync-protocol.md](sync-protocol.md#conflict-rules), point 14).
   The stored `updatedAt` then moves back to the one that came.
3. As for a backup, the record keeps its four fields, gets the next
   change number only when it is written, and is refused with
   `IllegalArgumentException` if a time is outside the limits.
4. The answer carries the change number of the stored record, the new
   one after `TAKEN`. Sync keeps it in **Just taken**, so that it does
   not send the record back.

### Writes that are not edits

Neither moves `updatedAt`, so neither changes which edit wins in a
restore, or later in sync. Each takes a function that gets the stored
record, inside the write transaction, and returns it changed. A change
the function makes to the record fields or the change number is
ignored.

| Write | What it does | Nothing is written, and it returns null, when |
|---|---|---|
| `wipe(id) { current -> wiped }` | Clears the content of a deleted record: the function returns it with every content column in its table's wiped form ([ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md)). | There is no record with the ID, it is not deleted, or it is wiped already: the function gave it back as it was. |
| `sealFileKeyAgain(id) { current -> sealed }` | Writes a record with its wrapped file key sealed again by the key that seals file keys now, and nothing else changed ([crypto-design.md](../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key), point 6). Also for a deleted record, because a deletion can be undone and the file must then open. | There is no record with the ID, or the function gave null or the record as it was. |

1. An app wipes only once the **Undo** of a deletion has ended. A wiped
   record is never brought back with `restore`.
2. Each app that wipes says, in its specification, what the wiped form
   of each table is, and which of its tables hold wrapped file keys.
   Notes is the first ([its spec](../apps/notes/spec.md#the-wiped-form)).

### What an app that wipes needs

An app that wipes takes four more parts from `core/data`
([ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md),
points 6 and 7). None works by itself: the app names each in its own code.

1. **`SecureDelete`**, which the app adds to the builder of its database.
   It turns SQLite's `secure_delete` on, so the bytes that a write clears
   are written over in the database file. An old copy of a row can still
   stay in the unused part of a page. Point 2 takes it out.
2. **`WriteAheadFile`.** SQLite writes each change into the write-ahead
   file first, so what was wiped can still be there. `checkpointOrRetry`
   moves that file into the database file and cuts it to zero. The app
   calls it after each wipe, and at every start whether or not anything
   was wiped. If a read stays open too long, or the database refuses it,
   it is tried again after 1, 5 and 30 seconds, in the scope that the app
   gives, and then at the next wipe or start. `tryCheckpoint` tries once.
   - If words were cleared since the last time, SQLite first writes the
     whole database file anew, with `VACUUM`. `RecordWriter` notes in the
     file that this is owed, in the transaction of the wipe. The number
     is SQLite's `application_id`: 0 to 3 is owed, 100 is done. No app
     may use `application_id` for anything else.
   - An app that clears words with a write that is neither a wipe nor a
     deletion calls `oweRewrite` in the same transaction. So does one that
     deletes a record which is in its wiped form already, such as an empty
     note.
   - When it does not begin, and what happens when it fails, is in
     [ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md#the-file-is-written-anew).
     A checkpoint that could not write the file anew still counts as
     finished.
3. **`UndoTurns`**, which the class with the app's snackbar implements.
   The write that makes an **Undo**, the write of a pressed one and the
   work in `inTurn` run one at a time. The sweep, also the one before a
   backup, and the move of the file keys run there, and leave alone the
   records that an **Undo** may still bring back.
4. **`UndoSnackbars`**, the class with the snackbar itself. It decides
   when an **Undo** is over, and wipes only then. Budget, Calendar,
   Trades, Shelf, Repairs, Drive and Photos use it. Notes and Meals each have a class of
   their own with the same rules.
   - A press takes its snackbar at once. Only its write waits for a turn.
   - A press that the database refuses keeps its **Undo** open, in a
     snackbar that says so.
   - A message that comes by itself (`tell`) waits until the **Undo** is
     over.
   - Sync asks it whether an **Undo** may still bring a record back
     (`undoMayBringBack`), also while the delete is being written.
   - It holds no screen. The screen shows its `showing` with
     `ShkUndoSnackbar` of `core/design`, and gives back the message that
     was pressed (`undo`) or that went away (`gone`).

   The app gives it an `AppUndo`, in which nothing has a default: which
   message offers which **Undo**, the write that brings the records back,
   the wipe, what follows an **Undo** that ended, and whether a wipe that
   the database refused is tried again at the next end of an **Undo** or
   only at the next start.

When the app wipes, and what its sweep does, is the app's own rule.

### A deletion with another record's time

`deleteAndWipeAt(id, at) { current -> wiped }` is for a record that
belongs to another one, such as a file of Notes and its note
([ADR 0046](../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).

1. It acts only on a record that is not deleted and whose `updatedAt`
   is before `at`. Else it writes nothing and returns null.
2. In one write it sets `updatedAt` and `deletedAt` to `at`, and the
   function returns the record with every content column in its
   table's wiped form, as for `wipe`. `id` and `createdAt` stay. The
   record gets a new change number.
3. `at` is the `updatedAt` of the record this one belongs to, never the
   clock. So every device that has both records writes the very same
   record, and the write never wins over a version made after `at`
   ([sync-protocol.md](sync-protocol.md#conflict-rules), point 10).
4. A wrong `at` is refused with `IllegalArgumentException`: one that is
   not a time a record can hold.

### A reserved ID

A record whose file is written before the record, such as a file of
Notes whose encrypted stream is named by the record's ID, needs its ID
first.

1. `reserveId()` takes a new ID from the writer's own `IdSource` and
   keeps it reserved.
2. `create(reservedId) { fields, changeNumber -> ... }` stores the record
   under that ID, as `create` does with a new one. It takes only an ID
   that this writer reserved, and refuses one that is stored already.
3. The ID stays reserved until `release(id)`: the app calls it once the
   transaction around the create has committed, or when the record will
   not be created. `reservedIds()` lists the IDs reserved now, so the app
   leaves alone the file of a record that is not stored yet.

### A copy under a new ID

A record that must take a new ID, and keep its place where an app sorts
by age, gets a copy. Tasks copies a list or a task whose own ID is not a
version 4 UUID this way
([Tasks spec](../apps/tasks/spec.md#backup-contents), point 5).

1. `createCopy(id)` reads the stored record with `id` and stores a copy
   with a new ID from the writer's `IdSource`, in one write transaction.
2. The copy keeps the record's content and its `createdAt`. Its
   `updatedAt` is now, or that `createdAt` if the clock is behind it.
   `deletedAt` is null. It gets the next change number.
3. The record it copies stays as it is. A caller that wants it gone
   marks it deleted in the same transaction.
4. It returns null, and writes nothing, when there is no record with
   `id` or it is deleted.

### The repair of times outside the limits

Older versions of the apps stamped the clock's time as it was. With the
clock set before 1970 or past the year 9999, a record got a
`createdAt`, `updatedAt` or `deletedAt` outside the limits
([Record fields](#record-fields)). Every backup check and every other
phone refuse such a record. So Water, Tasks, Reminders and Notes
repair them
([ADR 0049](../adr/0049-repair-of-record-times-outside-the-limits.md)).
Budget and Meals do not repair times: no version of them stamped the
clock's time as it was.

1. Each record table's DAO lists the IDs of such records, deleted ones
   too, with the condition `RecordSql.TIMES_OUTSIDE_LIMITS`:
   `@Query("SELECT id FROM <table> WHERE " + RecordSql.TIMES_OUTSIDE_LIMITS)`.
   The condition is in brackets, so a DAO can add a limit of its own
   with `OR`, such as the day of a drink in Water.
2. `repair(id, at) { current -> repaired }` writes the record again, in
   one write transaction. A time before 1970 becomes 0. A time past the
   year 9999 becomes `at`, the time of the repair, or the latest of the
   record's times within the limits if that is later. So a later edit or
   delete, on this phone or another, still wins over the repaired
   record. A time within the limits stays. `createdAt` and `deletedAt`
   stay at or before `updatedAt`. `at` is held to the limits, and
   without it the repair takes the clock's time. Notes gives every
   record of one sweep the same `at`, so that a note and its files keep
   the order of their times. The function
   returns the record with its other values held to their limits, if
   the app has such a value; it is called with the stored record, and a
   change it makes to the record fields or the change number is
   ignored.
3. The record gets a new change number, so sync sends it. Nothing else
   changes.
4. It returns null, and writes nothing, when there is no record with
   `id`, or its times are within the limits and the function changed
   nothing.
5. Each app runs it at every start, one record per write: Water, Tasks
   and Reminders in a task of their own, Notes as the first step of its
   sweep. A write that is refused leaves the rest for the next start.

It is the only write that changes `createdAt`. It moves `updatedAt`
back only from a time past the year 9999. It acts only on a time that
no backup and no other phone takes, so no copy of the record anywhere
holds the time it replaces.

### The repair of texts

Older versions of the apps let SQLite change a text that starts with
U+FEFF or U+FFFE ([The database](#the-database), point 8). So a title
could be stored with a space at its start, or empty. Every backup check
and every other phone refuse such a record. So Reminders, Tasks, Notes,
Budget and Meals repair it with `repair(id) { current -> repaired }`
([ADR 0061](../adr/0061-texts-that-sqlite-stored-in-another-form.md)).

1. A DAO finds the records with SQL: a space at an end
   (`trim(title, RecordSql.SPACES) != title`), a control character
   (`title GLOB RecordSql.CONTROL_CHARACTER`), a NUL where a text may
   hold one, too many characters, or an empty name. The app's own rule
   then decides, and a record within the limits is left alone.
2. `RepairedText` gives the text within its limits: cleaned as a typed
   one, cut at the limit, and "?" for a name that is left empty.
3. The four record fields stay as they are, so a newer edit wins. The
   record gets a new change number, so sync sends it.
4. Tasks and Reminders repair at every start, with the times, one record
   per write. Tasks leaves out a record that was ticked or deleted since
   that start: a new change number would stop its **Undo**. Notes, Budget
   and Meals repair in their sweep, and leave out the records of the open
   **Undo**.

### Clock and IDs

- `Clock` gives the current time in milliseconds. Apps pass
  `Clock.System`, the device's wall clock.
- `IdSource` gives new IDs. Apps pass `IdSource.RandomUuid`. Its random
  bits come from the platform's secure random source.
- Both are passed through constructors, never looked up (ADR 0012). Tests
  pass `TestClock`, which moves only when the test says, and
  `TestIdSource`, which hands out known IDs in order.

## The change number

1. Every write, create included, gets a change number inside its own write
   transaction. `RecordWriter` raises the counter in `change_counter` by
   one and gives the new value to the record.
2. There is one counter per database, shared by all its record tables.
3. It only goes up. It never goes down, so a number is never used twice,
   even after deleted records are purged one day.
4. A number taken by a write that rolls back is free again. No reader ever
   saw it, because the write never committed.
5. SQLite runs one write transaction at a time on a database file, also
   across processes. So numbers follow the order in which writes commit.
6. The change number does not depend on the clock. `updatedAt` stays for
   display and for last writer wins.
7. It is local. It is not part of a backup or of what sync sends. A
   record restored from a backup or received by sync gets a new number
   when it is written here.
8. A stored "last change number read", such as the send mark of sync,
   belongs in the same database as the records. If the database file were
   ever made new, numbering would start again from 1.

## Reading changes ("changed since")

The pattern that sync uses to find what changed
([sync-protocol.md](sync-protocol.md#sending)).

1. `changedSince(afterChangeNumber, limit)` returns up to `limit` records
   whose change number is above `afterChangeNumber`, lowest first.
   Deleted records are included, so a deletion is a change like any other.
2. To read every change in pages, start at `BEFORE_FIRST_CHANGE` (0).
   Continue from the change number of the last record of each page, until
   a page is shorter than the limit.
3. Change numbers are unique, so paging never skips or repeats a record,
   even when many records change in the same millisecond.
4. A record that changes again gets a higher number and moves to the end
   of the order. A reader finds it again, with its newest content.
5. A clock set back hides nothing. `ChangedSinceTest` changes a record
   after the clock went back two hours, and the reader still finds it.
6. A write that commits while a reader is paging is read after it. The
   write took its number inside its transaction, and no other write could
   commit meanwhile, so its number is above all the reader has seen.
   `ChangedSinceTest` holds a write open while a reader pages through a
   database file, then lets it commit.
7. The query reads the unique `changeNumber` index from the cursor on, and
   SQLite does not sort. `ChangedSinceTest` checks the query plan.

The SQL is in `RecordSql.CHANGED_SINCE`. Room needs each table's name
written in its own query, so each DAO joins it to its own `SELECT`.

## Reads that feed a screen

A read can fail for a moment. A query of a DAO that returns a `Flow` ends
at its first failure, and the screen behind it never shows its data
again. So no DAO of an app returns one. A repository reads through
`core/data`:

```kotlin
private fun <T> reads(read: suspend () -> T): Flow<Result<T>> =
    database.invalidationTracker.createFlow(IntakeEntity.TABLE, GoalEntity.TABLE, SettingsEntity.TABLE)
        .readEach { read() }
        .startedAgain(cannotWatch) { intake.tryTables() }
```

1. `readEach` reads at the start and after each write to one of the
   tables. A read that fails gives its failure, and is tried again every
   two seconds (`TRY_AGAIN_MILLIS`) until it works. The screen shows
   "Could not open ..." meanwhile.
2. `startedAgain` reads the tables once before Room starts to watch them.
   While that read fails, it is tried again in the same way.
3. If Room itself fails when it starts to watch the tables, it still
   counts them as watched, and nothing tells of a write until the app
   starts again. The repository keeps that failure in one `cannotWatch`,
   so every screen gives the error from then on, also one that opens
   later. It would show old data as current otherwise.
4. `ignoreReadFailure` is for what follows a record beside its screen,
   such as a form that closes when its record is deleted.
5. Only an `SQLException` counts as a failure of a read. Any other
   exception is a fault of the app, and closes it.

## The clock of the screens

Each app has one `ScreenClock`, which every ViewModel observes, so that no
two screens disagree about which day is today.

1. While a screen watches, it reads the phone's clock at each whole
   minute (`millisToNextMinute`). Water reads it at least once a minute
   and at midnight.
2. The app calls `check` each time a screen comes to the front, which
   reads the clock at once.
3. Android tells no screen that the clock or the time zone was changed. So
   such a change shows within a minute.
4. With no screen it waits for nothing. The app also runs without one,
   when a reminder is due.
5. The app gives what a reading holds and how long the wait is. Its days,
   limits and formats stay in the app.

## A damaged file

SQLite finds a file damaged when bytes of it are not what they must be,
such as after a fault of the phone's storage. Android's default then
deletes the file, and the app starts with an empty one and says nothing.
No app of the suite does that (ADR 0051).

1. `SystemSqliteDriver` opens the file with a handler of its own, which
   deletes nothing. It also catches the damage that Android tells no
   handler of, such as damage found while a statement is prepared.
2. `DatabaseFile` then marks the file as damaged. From here on, also
   after a restart, every open, read and write fails with
   `SQLiteDatabaseCorruptException`, without touching the file. Only the
   end of an open transaction still reaches SQLite, which takes back what
   the transaction wrote.
3. `DamagedFileGate` of `core/security` shows the question in place of
   the app's screens, inside the app lock (`DataAppGate`). The words and
   the steps are in
   [Water's specification](../apps/water/spec.md#a-damaged-file).
4. **Try again** runs `PRAGMA integrity_check` on a connection that only
   reads. If SQLite finds nothing, the mark goes.
5. **Start empty** only writes down that the file is to go aside. The
   move is at the next start, when `DatabaseFile` is made: before the
   database opens, and before the app looks at its files.
6. After both, the app's process ends and its screen opens again. What
   runs has met the damage: Room may no longer follow the writes, and a
   service may hold what it read in part.

The files are in the no-backup files folder. All but the first two are in
its folder `shk-damaged/`:

| Name | What it is |
|---|---|
| `shk-had-<database name>`, for example `shk-had-water.db` | An empty file that notes that the app had a database. The end of each transaction makes it, and each start with a database, unless it is there. |
| `shk-opened-<database name>` | An empty file that notes that the app opened its database at a start that could not list `shk-damaged/`. The next start that can list it, and **Start empty**, delete it. |
| `damaged` | The mark: an empty file, while the database file counts as damaged. A start without a database file deletes it. |
| `<time>.wanted/` | **Start empty** was tapped at this time, in milliseconds since 1970. The next start moves the files into it. |
| `<time>/` | The files that were put aside: the database file, its `-wal`, `-shm` and `-journal` files, and the folders that the app named. If an older folder has that time, as after the clock was set back, the next free number is the name. |

- The move is a few renames on one file system. If the app stops in the
  middle of it, the next start goes on. When all is moved, both marks
  go, `damaged` and `shk-had-<database name>`, and the last rename gives
  the folder its last name. Until then the database stays closed, so no
  new one can start beside what is left of the old one, the marks
  included. No file is ever overwritten.
- An app whose records name files gives `DatabaseFile` their folder, as
  Notes, Meals, Shelf, Repairs, Drive and Photos do. Beside an empty database, the sweep at
  the start of the app would delete them as files that no record needs. There is no
  default: an app that stores no files says so with an empty list.
- An app that keeps its files with `core/photos`, as Meals, Shelf,
  Repairs, Drive and Photos do, makes one `DatabaseWithFiles`. That is a `DatabaseFile` that names the folder
  once. The app gives the same one to its database and to `StreamStore`,
  which takes its folder from it, and from nowhere else. The function that
  opens the database takes a `DatabaseWithFiles` too, as
  `MealsDatabase.open`, `ShelfDatabase.open`, `RepairsDatabase.open`,
  `DriveDatabase.open` and `PhotosDatabase.open` do. So an app that gives its database a file that names no folder does
  not compile.
- For SQLite, a file of 0 bytes is a new database, and so is a file that
  is gone. SQLite even deletes a `-wal` file that is left beside it. But
  if that folder still holds a file, or the `-wal` file holds something,
  or `shk-had-<database name>` is there, the app had a database. So the
  file then counts as damaged from the start of the app, and nothing
  opens it. `damaged` is not written: each start looks again. A folder
  that cannot be listed now may hold a file, so it counts as one that
  does. While `shk-damaged/` cannot be listed, it is not known whether a
  **Start empty** has ended, so a file that is empty or gone then counts
  as damaged too.
- A database file that is there still opens then, or an app whose folder
  stays unreadable could never be used again. But a **Start empty** may be
  written down in that folder, and what the user adds now must not go
  aside with it later. So the app first makes `shk-opened-<database
  name>`. If it cannot, the database stays closed. A later start that
  finds that file and a **Start empty** moves nothing. It calls the
  **Start empty** off, and the app asks again.
- A look that fails never counts as "not there". `DatabaseFile` lists
  these folders with `Files.newDirectoryStream`, which reports a failure.
  `File.listFiles` takes a read that fails half way for the end of the
  folder, and gives a list that is too short, or empty, with no error.
  For one file it asks `Files.notExists`, which says yes only if it is
  certain. A start lists `shk-damaged/` once, and that one list decides:
  of two, one could fail and the other not.
- But for what the user deletes, `DatabaseFile` removes a folder only
  after a list found nothing in it. ext4 on Linux 5.4 and older removes a
  folder that it cannot read, with all that is in it.
- `remains` says what is left then, and the question has its own words
  for each. `FILES`: a file in the folder, and perhaps the `-wal` file
  too. `CHANGES`: only the `-wal` file. It holds the latest changes, and
  SQLite cannot read it without the database file. `NOTHING`: only
  `shk-had-<database name>` says that there was a database. **Start
  empty** then only deletes both marks. Nothing goes aside, so Settings
  shows nothing.
- A first start that stops half-way does not look like this. SQLite
  writes the first page of a new database into the database file before
  it makes the `-wal` file, and the app opens its database before it
  makes a file for a record. `shk-had-<database name>` is made only once
  the database file holds something.
- **Try again** never finds a file of 0 bytes fine. It also says no while
  `shk-damaged/` cannot be listed: a **Start empty** that is still written
  down there would put aside a file that is fine.
- The keys, the settings of the app lock and the other phone-only files
  stay. The state of sync is in the database, so sync is off.
- In Notes, Meals, Shelf, Repairs, Drive and Photos, the rows of a database from before the
  recovery key need the random file keys. With a recovery key the app would delete
  those. It keeps them until the user deletes the last file that was put
  aside
  ([crypto-design.md](../security/crypto-design.md#the-keys-of-a-damaged-database)).
- Alarms stay as they are while the file is damaged: `core/notify` keeps
  them when its source fails. After **Start empty** no record wants one,
  and they go.

What it does not cover:

- A database file that is empty or gone while `shk-had-<database name>`
  is gone too and nothing else is left. It looks as at the first start of
  the app, so the app starts empty and says nothing. So does a phone that
  had no room for that mark: the next transaction tries again.
- A file that SQLite can read, but whose version or identity is not
  Room's, closes the app at each start. Nothing is deleted.
- If the phone has no room for the mark, the next start finds the damage
  by itself. If it has none for **Start empty**, the question stays.

## Storage that opens no file

Full or failing storage can refuse to open or make the database file.
SQLite then answers with an `SQLException`, which every screen expects:
it says that it could not open, and a later try can work again in the
same run.

1. The builder gives Room no file name (`Room.inMemoryDatabaseBuilder`).
   The database is not in memory: `SystemSqliteDriver` opens the file of
   its `DatabaseFile`, whatever Room calls it.
2. With a name, Room first makes a lock file beside the database,
   `<database name>.lck`. If storage refuses that one, Room throws an
   `IllegalStateException`. No screen expects that, and the app closes
   without a message, also at its very first start on a full phone.
3. The lock file keeps two processes from making or migrating the tables
   at the same time. An app of the suite is one process: no app of
   the suite names another with `android:process`. An app that ever does
   must not open its database in both.
4. Inside one process nothing changes. There Room uses a lock in memory,
   by name. All databases of the process share the one for "no name", so
   several instances of one database still take turns. SQLite's own locks
   on the file stay, and so does the write-ahead file.
5. A `.lck` file from an earlier version stays where it is. It is empty,
   and nothing reads it.

## Rules for DAOs

A table's DAO extends `RecordDao`, which gives `RecordWriter` its
`rawInsert` and `rawUpdate`. The DAO adds `find` and `changedSince` for its
table, and any reads the feature needs:

```kotlin
@Dao
interface IntakeDao : RecordDao<IntakeEntity> {
    @Query("SELECT * FROM intake WHERE id = :id")
    override suspend fun find(id: String): IntakeEntity?

    @Query("SELECT * FROM intake WHERE " + RecordSql.CHANGED_SINCE)
    override suspend fun changedSince(afterChangeNumber: Long, limit: Int): List<IntakeEntity>

    @Query("SELECT day, SUM(amountMl) AS totalMl FROM intake WHERE deletedAt IS NULL GROUP BY day")
    suspend fun totals(): List<DayTotal>
}
```

1. A DAO only reads. It never declares `@Insert`, `@Update`, `@Delete` or
   `@Upsert`, `OnConflictStrategy.REPLACE`, or an `INSERT`, `UPDATE`,
   `DELETE`, `INSERT OR REPLACE` or `REPLACE INTO` query. They would skip
   the stamping and the change number, and some would remove rows for
   good.
2. Only `RecordDao` itself declares the two writes, `rawInsert` and
   `rawUpdate`, and only `RecordWriter` calls them.
3. `checkDaoRules`, part of `check`, fails the build if any class of a
   module with a database breaks rule 1 or 2, in main or test code
   ([build.md](../development/build.md#dao-rules-check)).
4. The one exception is a future purge of deleted records: one function
   per DAO may be marked `@PurgesDeletedRecords`, if it is
   `DELETE FROM <table> WHERE deletedAt IS NOT NULL`, optionally followed
   by `AND` and more conditions, with no `OR`. No purge is allowed in
   this version of sync
   ([sync-protocol.md](sync-protocol.md#deletion-markers)), so nothing
   uses it. A purge never touches the counter.
5. There is no other exception. If a table that is not a record ever
   needs a write, stop and ask the owner. Restoring a backup has its own
   `RecordWriter` function, `takeFromBackup`
   ([Records from a backup](#records-from-a-backup)), and importing from
   sync has `takeFromSync` ([Records from sync](#records-from-sync)).
   The tables of sync are not records. Decided by the owner, they are
   written like the change counter: only `SyncStore` of
   `core/sync-client` writes them, with SQL on the connection of its
   transaction, and no DAO reads or writes them
   ([ADR 0044](../adr/0044-sync-tables-in-each-data-app.md)).
6. Reads that show records to the user filter out deleted ones with
   `deletedAt IS NULL`.

### What the check cannot see

`checkDaoRules` reads the compiled classes. It cannot see:

- **SQL that code runs outside a DAO**, through a connection, for example
  with `useWriterConnection` and `executeSQL`. `RecordWriter` does this
  for the change counter, and `SyncStore` of `core/sync-client` for the
  `sync_` tables, which are not records. `SyncSqlTest` checks that the
  SQL of `SyncStore` writes only tables whose names start with `sync_`.
  Review keeps every other such use out.
- **Calls from modules without a database.** It runs in modules with the
  `shkriuss.android.room` plugin. A call to `rawInsert` or `rawUpdate`
  from an app module would not be found.

## Schemas and migrations

### Where schemas are kept

1. Each database version has one schema file, written by Room:
   `schemas/<database class>/<version>.json` in the module that holds the
   database. These files are committed.
2. `checkRoomSchemas` runs in `check`. It fails if the code produces a
   schema that is not committed exactly as it is: a new version whose file
   is missing, or a change to a database whose file was not recorded
   again.
3. CI fails if a schema file that a release shipped is changed or
   deleted. A release tag, `<app>-v<version>`, holds the schema files of
   that release. The job "Check" compares each of them, at every release
   tag, with the commit under test
   ([ci.md](../development/ci.md#job-check)). So once a version is
   released, recording its file again fails. A schema change then needs
   a new version and a migration. A version that no release shipped yet
   may still be recorded again. The example schemas of `core/data` are
   in the release tags too, so the same holds for them.
4. `recordRoomSchemas` writes the files the code produces into `schemas/`.
5. Room's own Gradle plugin would copy new schema files over the
   committed ones during every build. That copy is turned off, so a
   forgotten file cannot pass CI ([ADR 0026](../adr/0026-room-build-tools.md)).
6. Unit tests read the committed schema files, so a migration test always
   starts from what was really committed.

### How to change a schema

Claude does this in the cloud environment, in the same pull request as the
change ("Changing formats" in [CLAUDE.md](../../CLAUDE.md)):

1. Change the entities, and add 1 to `version` in `@Database`.
2. Add a migration for the step to the database's `Migrations` object, and
   to its list `All`.
3. Run `./gradlew recordRoomSchemas` from `android/`. It writes the new
   schema file.
4. Add a migration test for the step: create the old version with rows,
   migrate, and check the rows, their record fields and their change
   numbers.
5. Run `./gradlew check`.
6. Commit the new schema file with the change.

Never change the schema file of a version that was released. CI fails on
such a change (point 3 above). A migration
changes tables, not records: it leaves the record fields, the change
numbers and the counter as they are. A new record table starts with the
`changeNumber` column and its index.

### Migration tests

`MigrationTestRule` in `core/testing` wraps Room's `MigrationTestHelper` on
`SystemSqliteDriver`. It runs in Robolectric unit tests.

1. `createDatabase(version)` creates the database at an old version from
   its committed schema file. Insert rows with SQL, then close it.
2. `runMigrationsAndValidate(version, migrations)` runs the migrations and
   fails unless the result matches the committed schema of `version`
   exactly. It returns a connection to check the rows.
3. `checkEveryVersionMigratesToNewest(migrations)` creates every older
   committed version and migrates it to the newest. It finds a missing
   step anywhere in the chain.
   - It fails unless the committed versions run from 1 to the newest
     with no gap. The schema folder is named after the database class,
     in the module that holds it. So after a rename, or a move to another
     module, the new folder holds only the newest version, and the check
     would otherwise check nothing.
   - Rename a database class, or move it to another module, only with
     its whole schema history: copy the file of every older version,
     unchanged, into the new folder, and keep the old folder. A released
     schema file is never changed or deleted
     ([Where schemas are kept](#where-schemas-are-kept), point 3), and
     `checkRoomSchemas` does not mind the old files.
   - No check compares the copies with the released files. A copy from
     the wrong version, or one changed later, would make the migration
     tests start from a schema that no phone has.
4. `checkNewestFollowsRecordConventions()` checks the newest schema
   against the record fields above.
5. `changeNumberProblems(connection)` checks the stored change numbers:
   each from 1 up to the counter, and none shared by two records in any
   table. Run it on the migrated connection.

Each test starts and ends with no database file.

An app's test passes the app's own file name to the rule, as in
`MigrationTestRule(instrumentation, WaterDatabase::class, WaterDatabase.FILE_NAME)`.
Its test that the app opens the migrated file then calls the app's own
`open`, as an update does, so it fails if the app stops registering a
step.

### The example

`core/data` has a small database in its tests only, `SampleDatabase`. It
shows every rule on this page. Version 1 has notes with a title and tags
with a name, two record tables that share one counter. Version 2 adds
`pinned` to notes, with the migration `SampleMigrations.From1To2`:

```kotlin
val From1To2: Migration = Migration(startVersion = 1, endVersion = 2) { connection ->
    connection.execSQL("ALTER TABLE sample_note ADD COLUMN pinned INTEGER NOT NULL DEFAULT 0")
}
```

`SampleMigrationTest` is the model for every app's migration test:

- one test per version step that checks the rows, their record fields,
  their change numbers and the counter survive,
- a test that the app opens the migrated file with Room and goes on
  counting from the last number,
- `checkEveryVersionMigratesToNewest` and
  `checkNewestFollowsRecordConventions`, which need no change when a
  version is added.

Its schema files are in `android/core/data/schemas/`. It also checks that
a wrong migration and a missing step fail.

## Tests

| Test | Module | What it checks |
|---|---|---|
| `RecordWriterTest` | `core/data` | Stamping on create, update, delete and restore; deletes only mark; `updatedAt` moves forward when the clock is set back, stops at the last time a record can hold and never moves back; a clock before 1970 or past the year 9999 stamps the nearest time a record can hold, and a backup takes those records; every write gets a new change number, across the tables of a database; a number is not used again after a purge; a failed write transaction rolls back, its numbers with it. For `takeFromBackup`: each of its three answers, the record fields kept, a change number only for a write, a deletion as an edit like any other, the same records taken twice, several calls that roll back together, and a time that no record can hold refused. For `wipe` and `sealFileKeyAgain`: the four record fields kept, `updatedAt` too, a new change number, the record fields the caller changes ignored, a deleted record sealed again, nothing written when there is nothing to do, and a wipe that does not change which edit wins in a restore. For a reserved ID: it comes from the writer's `IdSource`, a create stores the record under it, only an ID this writer reserved and that is not stored is taken, and a create that rolls back keeps the ID reserved. For `createCopy`: a new ID and change number, the content and `createdAt` kept, `updatedAt` now and never before `createdAt`, the record it copies left as it is, nothing written for a missing or deleted record, and a copy that rolls back with its transaction. For `repair`: a time before 1970 held to 0 and one past the year 9999 moved to the time of the repair, or to a later time of the record within the limits, `createdAt` and `deletedAt` never after `updatedAt`, a given time, a later edit and delete that still move forward, a deleted record too, the content the function changes, a new change number, and a backup on another phone that takes the repaired records; nothing written for a record within the limits or a missing one, and the record fields and the change number the function changes ignored. |
| `ChangedSinceTest` | `core/data` | Paging reads every change once, in order, deleted records included; a clock set back hides no change; a write that commits while a reader is paging is read after it; the query plan uses the index. |
| `StoredTextTest` | `core/data` | A text is read back as it was given, also one that starts with U+FEFF or U+FFFE, and a query finds it; half an emoji becomes "?" and takes no character with it; a thousand random texts of odd characters. The characters that the SQL of the repair finds are those that Kotlin trims, and the control characters. |
| `RepairedTextTest` | `core/data` | A repaired text is cleaned, cut at whole characters and never empty where it is a name. |
| `RecordIdsTest` | `core/data` | Every ID that an app makes has the form of a record's ID, and no other text has it: upper case, another version or variant of a UUID, a character more or less, a digit of another script. |
| `ScreenClockTest` | `core/data` | The clock of the screens reads after each wait while a screen watches, and at once when a screen asks; a second screen starts no second wait; with no screen it waits for nothing; and how long it is to the next whole minute, also before 1970. |
| `DatabaseFileTest` | `core/data` | A real file, damaged in different ways: it stays byte for byte, but for the counter in its header that SQLite raises when an app opens it; the app is told, and every later use fails without touching it; **Try again** on a file that is fine and on one that is not; the move at the next start, with its folders and after a stop half way; what is put aside, and its deletion; a file that is empty or gone, by what is left of it, and first starts, which must not look like that; a folder that cannot be listed, or whose names cannot be read, which never counts as empty and is never removed; and a **Start empty** that a start could not see, which never takes what the user added since. |
| `DatabaseWithFilesTest` | `core/data` | The folder where an app keeps its files is the one that goes aside with a damaged database, and that says that a database is lost. `StreamStoreTest` of `core/photos` checks the same with its streams, and that `StreamStore` takes no other folder. |
| `WriteAheadFileTest` | `core/data` | With `SecureDelete` and the cut of the write-ahead file alone, neither the database file nor its write-ahead file holds what was wiped, and without `SecureDelete` it does; a read that stays open keeps the checkpoint from finishing, and nothing is cut then. For the retries: when each comes, that they end with the first that finishes, that the caller does not wait for them, that a refusal of the database counts as not finished, that any other failure goes to the caller, and that a second checkpoint waits for the first. |
| `RewriteTest` | `core/data` | An old copy of a wiped row, which `SecureDelete` leaves in the database file, is gone after the checkpoint, or after the one at the next start; every record is as it was. Which writes ask for a new file, also none that rolls back, and that it is written anew once for each time. Where it does not begin or fails, nothing is lost and it is tried again: when SQLite refuses it, when the storage is full or has too little room, on a file that is too large or damaged, and after three tries that the app did not outlive. A wipe while the file is written anew asks for one more; a read that is open sees its records to its end; a database in memory is left alone. |
| `SystemSqliteTest` | `core/data` | The records are in the file, with write-ahead logging and no lock file; the database opens where no lock file can be made; storage that takes no file is refused with an `SQLException`, and works in the same run once it does; six instances in one process that open a new file at the same moment make one database and lose no record. |
| `UndoSnackbarsTest` | `core/data` | The rules of the one snackbar of an app that wipes, on an app whose notes are in a map: how an Undo ends, a press that comes twice, late or while another write has the turn, a press that the database refuses, a leave at each moment, which records the sweep leaves alone, what sync is told, also while an Undo moves from one snackbar to the next, a wipe or a sweep that is refused, with both answers of the app, and a message that waits. |
| `WipedAfterUndoTest` | `core/data` | `SecureDelete`, `WriteAheadFile` and `UndoSnackbars` together, on a real database file: once an Undo ended, no file holds what was deleted, also when a read outlasts the wipe, and what a pressed Undo brought back is whole. |
| `SampleMigrationTest` | `core/data` | The example migration with its change numbers and counter, Room opening the migrated file and counting on, every version migrating to the newest, several instances in one process that migrate the file once, the record conventions, and that a wrong migration and a missing step fail, the missing step with Room's own message. |
| `RecordConventionsTest` | `core/testing` | The conventions check passes a good database and names each problem; the change number check finds shared and too high numbers. |
| `TestSourcesTest` | `core/testing` | `TestIdSource` gives valid UUIDs in order; `TestClock` moves only when told. |
| `SchemaHistoryTest` | `core/testing` | The committed schema history, read from the file names as the migration tests read it, passes only from version 1 to the newest with no gap. Other files are left out. Only the newest version, a gap, a start after 1 and no schema files fail. After a rename or a move, the message says to copy the older files unchanged and keep the old folder, and that no check compares the copies. |

All of them run in `./gradlew check`, on the JVM with Robolectric. Their
SQLite is Robolectric's, not a phone's. None of them runs on an emulator
yet. Two of `feature/notes` do, with the SQLite of a real Android:
`WipedWordsTest` checks what a wipe leaves in the files
([emulator-tests.md](../development/emulator-tests.md#the-test-of-wiped-words)),
and `StoredTextOnAndroidTest` that a text is stored as the app gave it
([emulator-tests.md](../development/emulator-tests.md#the-test-of-stored-texts)).

## With sync

Sync is in `core/sync-client`
([sync-protocol.md](sync-protocol.md)). Two of its rules belong on
this page:

- **Deletion markers are never removed** in this version of sync.
  Deleted records stay stored
  ([sync-protocol.md](sync-protocol.md#deletion-markers)).
  `@PurgesDeletedRecords` stays unused.
- **Migrations.** A sealed record carries the data version of the app
  that sealed it. An app reads a record of a lower version with its
  reader for that version, and skips a record of a higher version
  until the app is updated
  ([sync-protocol.md](sync-protocol.md#what-a-reader-checks)).
