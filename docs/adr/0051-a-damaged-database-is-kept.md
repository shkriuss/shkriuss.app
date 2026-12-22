# 0051 A damaged database is kept

- Status: Accepted
- Date: 2026-12-22
- Source: the owner's answers in the session that built it: "Keep the
  file and tell me", and the approval of the screens and the words

## Context

- An app keeps its records in one SQLite file on the phone. A fault of
  the storage can damage it.
- `AndroidSQLiteDriver` of `androidx.sqlite`, the driver of
  [0004](0004-room-on-system-sqlite-no-sqlcipher.md), opens the file with
  Android's default handler. When SQLite finds damage, that handler
  deletes the file. The app then starts with no records and says
  nothing. The driver has no way to pass another handler.
- In Notes and Meals, the sweep at the next start then deletes the
  attached files and photos too, because no record names them any more.
- A damaged file often still holds most records. A fault can also pass:
  the same file can be fine at the next read.

## Decision

1. No app deletes a database file because it is damaged.
2. The apps open the system SQLite through a driver of their own in
   `core/data` (`SystemSqliteDriver`). It is `androidx.sqlite`'s public
   `SupportSQLiteConnection` on Android's `SQLiteDatabase`, with a
   handler that deletes nothing. No new dependency, no native code, no
   reflection.
3. Once damage is found, the app reads and writes no more of the file.
   It shows no records in part, and takes none that it cannot keep.
4. The app says so in place of its screens, behind the app lock, and the
   user chooses: **Try again**, or **Start empty**. The words are in
   [Water's specification](../apps/water/spec.md#a-damaged-file).
5. **Start empty** puts the file aside, with the files that its records
   name. Only the user deletes it, in Settings.
6. After both, the app's process ends and starts again.

## Options rejected

- **Leave it as it was.** All records can go without a word, and the
  files of Notes and Meals with them.
- **Rescue the records that can still be read.** The owner chose the
  smaller change. The file is kept, so a later version can still do it.
- **Repair the file in place.** It writes into the only copy.
- **`AndroidSQLiteConnection` with an own handler.** The library keeps
  its constructor to itself, and Lint refuses it. A suppressed check is
  no way out.
- **The bundled SQLite driver**, which deletes nothing. It is native
  code ([0004](0004-room-on-system-sqlite-no-sqlcipher.md)).

## Consequences

- The app keeps about 200 lines of its own between Room and Android's
  SQLite, which an update of Room or `androidx.sqlite` can break. Every
  test with a database runs on them.
- A damaged file takes space until the user deletes it, and holds the
  records in the clear, as the database did
  ([data-inventory.md](../security/data-inventory.md)).
- `core/security` depends on `core/data`.
- The end and the new start of the process cannot be tried in a unit
  test. If Android does not open the screen again, the app is closed,
  and the next start does the same work.
