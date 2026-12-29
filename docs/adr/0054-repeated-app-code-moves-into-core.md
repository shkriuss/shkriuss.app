# 0054 Repeated app code moves into core

- Status: Accepted
- Date: 2026-12-25
- Source: on 2026-12-24 the owner asked for a record of "what else moves
  into android/core, into which module, and what stays in each app on
  purpose". `core/money` and `core/photos` are decided in the
  specifications of
  [Repairs](../apps/repairs/spec.md#changes-to-shared-modules),
  [Shelf](../apps/shelf/spec.md#changes-to-shared-modules) and
  [Trades](../apps/trades/spec.md#changes-to-shared-modules), and this
  record takes them as given. The rest is Claude's proposal. The owner
  accepted it in the session that wrote it, with what it changes for
  Licences.

## Context

When this record was written:

- The six data apps were built one after another, and each copied much of
  the one before. Of their 21,800 lines of code, about 7,000 stood in
  another app too, in runs of six lines or more, once the apps' names
  were taken out. In their tests it was about 11,300 of 42,200.
- One fault, a read of the database that failed once and was never tried
  again, took four pull requests:
  [255](https://github.com/shkriuss/shkriuss.app/pull/255),
  [256](https://github.com/shkriuss/shkriuss.app/pull/256),
  [257](https://github.com/shkriuss/shkriuss.app/pull/257) and
  [258](https://github.com/shkriuss/shkriuss.app/pull/258). Only the last
  one put the fix into `core/data`, where every app has it.
- Copies had drifted apart. A press on **Undo** counted at once in Budget
  and Meals. In Notes it waited for its turn, and could be lost. Only the
  tests of Notes, Budget and Meals checked that no notice in Licences
  names another app.
- Some shared code already came with its screens, ViewModels and words:
  the app lock, the question about a damaged file, the dialog for the
  recovery key ([0035](0035-recovery-key-when-first-needed.md), point 5)
  and the Sync section of Settings. The app gives it a name or its words.
- Repairs, Shelf and Trades were specified and not built. Each backs up,
  restores, syncs, and wipes what was deleted once **Undo** ends. Each
  would copy all of that again: 740 to 900 lines for backup and restore
  alone, without their tests.
- `app` uses `feature`, `feature` uses `core`, and features never use
  each other ([modules.md](../architecture/modules.md#direction)). A new
  module needs the owner's line in `android/settings.gradle.kts`.

## Decision

### The rule

1. Code moves into `core` when two or more apps hold the same code, once
   their names are taken out, and what still differs can be given to it
   as a value, a text or a function.
2. It stays in the app when it names the app's own things: its records,
   its limits, its screens, its words.
3. Shared code gets what it needs through a constructor or a parameter
   ([0012](0012-no-di-framework.md)). No class of an app has to extend a
   class of `core`.
4. Where a wrong choice can lose or expose data, there is no default. The
   app says in its own code whether it stores files, and whether it
   wipes. `DatabaseFile` of `core/data` has such a default today: an app
   that names no folder counts as one without files. That default goes.
5. A text that is the same in every app moves with its code and gets the
   app's name. A text that differs stays in the app, which gives it.
6. Nothing changes that is stored or seen: no byte, key, file name,
   folder name, schema, backup format, sync format, permission or
   dependency from outside, and no text.
7. No module is new but `core/money` and `core/photos`. Every other part
   goes to a module whose work it already is.

### Where each part goes

| Part | Module |
|---|---|
| Backup and restore, with their screens and words | `core/backup` |
| The one gate around an app's screens; the Security section of Settings | `core/security` |
| The Licences screen; the row of a setting; the line for an error; showing a snackbar with **Undo** | `core/design` |
| The rules of **Undo** in an app that wipes; the wipe in the database file; the form of a record's ID; the clock of a screen | `core/data` |
| What an app says to sync about its files; the building of sync | `core/sync-client` |
| The length of an encrypted file; which key sealed a file key | `core/crypto` |
| The state of the question for notifications | `core/notify` |
| Encrypted files that are not photos | `core/photos`, in a part of its own |
| What the tests of every app repeat | `core/testing` |

Below, `<App>` stands for an app's name, such as `Water`. A file without
a folder is in the app's `feature` module. The names of new classes are
proposals. What each one takes, and what it leaves to the app, is the
decision. The lists name what can lose or expose data. If two apps turn
out to differ in something smaller, the app gives that too, and the pull
request names it.

### Backup and restore, with their screens

**Today.** Each app has `<App>Backups.kt`, `BackupViewModel.kt` and
`ui/BackupParts.kt`, 4,774 lines in all. But for the names, the ViewModel
is the same line for line in Water, Reminders and Tasks, and in Notes and
Meals. About 50 texts are the same in all six. The first checks in
`<App>BackupContent.kt` repeat too.

**New interface**, in `core/backup`:

1. `AppBackup` says what only the app knows: which records the dialogs
   count, its files, and what it wipes before a backup. None of the three
   has a default.
2. Its files are `None` or `Stored`.
   - `None`: a pending move of the file keys ends at once, and a backup
     that holds a file is refused. The dialogs show a circle.
   - `Stored`: only the app's own move of the file keys ends it. The
     dialogs show the percentage, keep the screen on, and say how many
     files were left out of a backup, or that some did not come in.
3. `BackupRunner` writes a backup and checks it, looks at one that was
   picked, restores it, and turns each failure into an answer for the
   dialogs. It holds the name of the staging folder, `shk-restore`. The
   three refusals of a `BackupContent` become one class each for all
   apps: a backup that it cannot read, a deleted record that is not
   wiped, and files that did not come in.
4. `BackupViewModel`, the Backup section of Settings and the dialogs
   exist once. `BackupWords` gives them the app's name and the texts about
   the app's own things. The dialog for the recovery key can also lead on
   to sync. That step is a function from the app, because
   `core/sync-client` uses `core/backup`.
5. `RecordChecks` does the first checks of a backup: its data version,
   each record once, the form of each ID, and no file for an app without
   files.

**The app still writes** its `AppBackup`, its `BackupWords`, and its
`BackupContent`:

1. Which records go in, their bytes, data version, limits, order and
   parents, and the transaction of a restore.
2. In an app that wipes: it refuses a deleted record that is not wiped,
   in the same read that gives the records. Then no backup is made.
3. What follows a restore, inside the restore. Notes and Meals sweep
   before they say that files are missing. Reminders and Tasks write
   their marks in one turn with the transaction.

**Risk: high.**

- An app with files that says `None` deletes the key that its files need,
  and they are lost. So there is no default, and each app keeps its tests
  of the move of the file keys.
- An app that wipes needs the wipe before a backup and point 2 above.
  Without the wipe, it makes no backup while a deleted record is not
  wiped. Without both, a backup holds deleted content. Each of these apps
  keeps its tests for both.
- Budget makes a backup also when the write-ahead file could not be cut
  to zero. Notes and Meals do not. That stays: the app's own wipe says
  whether the backup may go on.

### Licences

**Today.** `Licences.kt` and `ui/LicencesContent.kt` are in the six apps
and in Sync, with the same code seven times.

**New interface**, in `core/design`: `LicensedPart` and `LicencesScreen`,
which takes the app's list and its name, and holds the words of the
screen. The Catalog shows it with sample parts.

**The app still writes** its list, its notices, its licence texts and
their checksums.

**Risk: low.** But this changes an earlier decision of the owner, for
[Reminders](../apps/reminders/spec.md#decided-by-the-owner), point 12:
"Licences is copied into Reminders: its own list, screen and texts in
`feature/reminders`, as Water has them. No shared module for it." The
owner also decided that no shared module holds the list
([third-party.md](../development/third-party.md#what-ships-in-reminders)).
This record keeps both for the list and the texts. The screen moves into
a shared module, and the pull request that moves it changes point 12.

### Undo, snackbars and wiping

**Today.** `NotesSnackbars.kt`, `BudgetSnackbars.kt` and
`MealsSnackbars.kt` hold the same rules: one snackbar and one write at a
time, the wipe when **Undo** ends, and which records a sweep must leave
alone. The databases and repositories of these three hold the same
`secure_delete` and the same cut of the write-ahead file, tried again
after 1, 5 and 30 seconds. Water, Reminders and Tasks wipe nothing, so
their **Undo** is simpler. All six show a snackbar with the same code.

**New interface:**

1. `UndoTurns`, in `core/data`, for the sweep, the backup and the move of
   the file keys. It runs their work while no **Undo** is made and no
   pressed one is written, and says which records to leave alone. An
   **Undo** can still be pressed or end meanwhile.
2. `UndoSnackbars`, for an app that wipes. It decides when deleted content
   goes, so it is in `core/data` too, beside the write that wipes. It
   holds no Compose.
   - A press takes its snackbar at once. Only its write waits for a turn.
   - A message that comes by itself waits until the **Undo** is over
     ([Notes](../apps/notes/spec.md#decided-by-the-owner), point 14).
   - It answers sync whether an **Undo** may still bring a record back,
     also while the delete is being written.
   - The app gives it four things: the write of a pressed **Undo**; the
     wipe, which says inside its transaction that the **Undo** is over;
     what follows an **Undo** that ended; and whether a wipe that failed
     is tried again at the next end of an **Undo**, as Budget does and
     Trades will, or only at the next start.
3. `SecureDelete` and the cut of the write-ahead file with its retries,
   in `core/data`
   ([0042](0042-wiping-the-content-of-deleted-records.md), point 6).
4. `ShkUndoSnackbar`, in `core/design`, for all six. It shows a message
   and says whether **Undo** was pressed or the snackbar went away.

**The app still writes** its messages, the records that an **Undo**
brings back, and the writes of delete, undo, wipe and sweep. It decides
when it wipes (0042, point 7).

**Risk: high** for the apps that wipe. A fault could wipe a record whose
**Undo** was pressed, or leave deleted content on the phone. The shared
class gets the tests of all three apps before the first app uses it.

Open: whether one class can also hold Notes and stay easy to read. Notes
looks at an empty note again when an **Undo** or an add ends. If it
cannot, Notes keeps its own class and shares only `UndoTurns`, and its
pull request falls away.

### The start of an app

**Today.** `app/<app>` has `<App>App.kt` and `<App>Activity.kt`. The
feature has `<App>Services.kt`, `ui/<App>Models.kt`, `ui/<App>Screens.kt`
and `ui/<App>DamagedFile.kt`. All six put the theme, the lock and the
question about a damaged file around their screens, in that order.

**New interface**, in `core/security`:

1. `DataAppGate` takes the app's database file, its words and its
   screens. It draws the lock first, then the question about a damaged
   file. No app can then ask that question outside the lock.
2. What Settings says about the recovery key and the app lock is read in
   one place, and the Security section shows it. Both are in each app's
   backup files today.

**The app still writes** its app class, activity, services, models and
screens, on purpose. They look alike, but each line names a thing of the
app, and together they say what the app is made of and in which order it
starts. Shared code would hide that. `<App>Services.kt` gets shorter,
because backup and sync build their own parts. The words for a damaged
file stay too. What an app with files must do at each start is
[below](#corephotos-and-later-drive-and-photos).

**Risk: low.** Each app keeps its test that every screen, sheet and
dialog, and this question, goes when the app locks.

### Sync

**Today.** Each app has `<App>SyncContent.kt`, and its
`<App>Services.kt` builds the same three parts of sync from the same
things. Water, Reminders, Tasks and Budget each answer every question
about files with "none". Notes and Meals hold the same answers for their
files, and the same count of bytes against their limits.

**New interface**, in `core/sync-client`:

1. The questions about files leave `SyncContent` and become `SyncFiles`,
   which the app must name. None has a default. `NoSyncFiles` is the one
   answer of an app that stores none.
2. `SyncParts` builds the client, the answers for the Sync app, and the
   Sync section. It holds the name of the fetch folder, `shk-sync-fetch`.
3. `StreamRoom` counts what the app holds and what is on its way, against
   the app's limit. Meals also gives it the new photos of an open form.

**The app still writes** its records, their bytes, the data version, the
wiped form, the limit, which file a record still needs, and what follows
a page. In an app that wipes, a record that an **Undo** may still bring
back does not count as wiped, and nothing that belongs to it is deleted.
Each database still lists the seven tables of sync
([0044](0044-sync-tables-in-each-data-app.md), point 1).

**Risk: high** for Notes and Meals. The formats are in `core/sync-client`
already and are not touched. But a wrong answer about files or an open
**Undo** could leave a file on one phone only, or delete it on all. So
both keep their tests of sync.

### Small parts

1. **The form of a record's ID**
   ([data.md](../architecture/data.md#record-fields)). Today the same
   pattern is in `WaterBackupContent.kt`, `RemindersBackupContent.kt`,
   `TaskLimits.kt`, `NoteLimits.kt`, `BudgetRules.kt` and
   `MealLimits.kt`. New: one function in `core/data`. Tasks keeps Inbox
   and its older IDs
   ([0047](0047-tasks-leaves-out-a-deleted-record-with-another-kind-of-id.md)),
   and Budget keeps "no category". Risk: medium. A wrong rule refuses a
   good backup, so each app keeps its tests.
2. **The clock of a screen.** Today the same loop, which runs only while
   a screen watches, is in `WaterToday.kt`, `RemindersNow.kt`,
   `TasksTime.kt`, `NotesNow.kt`, `BudgetTime.kt` and `MealsToday.kt`.
   New: the loop in `core/data`. The app gives how long it waits, and
   keeps its days, limits and formats. Risk: low. A screen could show an
   old day.
3. **The length of an encrypted file, and which key sealed a file key.**
   Today Notes and Meals read both from the layouts of `core/crypto` on
   their own, in `NoteFileStore.kt`, `MealLimits.kt` and their
   `<App>SyncContent.kt`. New: two functions in `core/crypto`, beside the
   layouts. The app keeps nothing of it. Risk: low. Tests hold both
   against fixed examples.
4. **The row of a setting, and the line for an error.** Today
   `SettingItem` is in six apps, and `ErrorLine` in five and in Sync.
   New: `ShkSettingRow` and `ShkErrorLine` in `core/design`, with samples
   in the Catalog. The app keeps its words. Risk: low. A difference shows
   in the screenshots.
5. **The question for notifications.** Today it is in
   `RemindersViewModel.kt` of Water and `NotificationsViewModel.kt` of
   Reminders and Tasks. New: one class in `core/notify` for its state,
   with no screen. The app keeps when it asks, its dialog and its words
   ([notifications.md](../architecture/notifications.md#the-permission-and-the-states)).
   Risk: low. The question could come twice, or not at all.

### `core/photos`, and later Drive and Photos

This record adds only how the module is divided inside, so that files
that are not photos fit too.

**Today.** Notes has `NoteFileStore.kt`, `NoteFiles.kt` and the move of
the file keys in `NotesSnackbars.kt`. Meals has `PhotoStore.kt`,
`PhotoReading.kt` and `PhotoKeyMove.kt`. Both hold the same folder of
encrypted files, the same states of a file and the same **Save a copy**.
The move of the file keys is the same but for one question: Meals also
waits while an open form holds a new photo. `NoteImages.kt` and
`ui/ImageContent.kt` of Notes also repeat how Meals decodes a photo and
shows it with its zoom.

**New interface.** Two parts in one module:

1. The file part knows no photo. It holds the folder of encrypted files,
   the writing of a new one, the new files that have no record yet, the
   removal of those that nothing needs, the taking in of one from a
   restore or from sync, the move of the file keys, the states of a file,
   and **Save a copy**. It knows a file only by its ID and its length.
2. The photo part uses the file part. It holds the rest that is decided:
   the making of the stored photo, the camera, the picker, the decoding
   and the view. Notes uses the last two for its attached images. This
   part also holds the photos of an open form until its Save writes them,
   with their part of the form.
3. A test fails if the file part names the photo part or an image class
   of Android, as `NotifyBoundaryTest` does for alarms.
4. The module's manifest declares nothing. An app that has a camera
   declares the camera provider itself, as Meals does.

**The app still writes** its table and every write to it, its form with
its other fields and its Save, its limits, its words, and the authority
of its camera provider. Notes also keeps how it adds files. And each app
with files must do this, with no default:

1. Name the folder of its files for `DatabaseFile`. Else **Start empty**
   leaves the files beside an empty database, and the next start deletes
   them ([data.md](../architecture/data.md#a-damaged-file)). So the app
   names that folder once, in the `DatabaseWithFiles` of `core/data`, and
   the file part takes its folder only from there. The app makes one, and
   gives it to its database and to the file part. Its function that opens
   the database takes a `DatabaseWithFiles` too, as `MealsDatabase.open`
   does. Then an app that names no folder does not compile. The app checks
   nothing at its start: such a check could only close it.
2. Say whether there is a new file with no record yet. The move of the
   file keys ends only when there is none. Else that file could never be
   opened.
3. Say when the file keys may be loaded: only while the app is on the
   screen and not locked
   ([crypto-design.md](../security/crypto-design.md#keys-in-memory),
   point 5).
4. At each start: sweep, also what was fetched of deleted files; look
   whether the old file keys that were kept for a damaged database can
   go; and go on with the move. At the end of the move, the file part
   itself asks `DatabaseFile` whether such a database may be put aside
   ([0053](0053-the-old-file-keys-stay-with-a-damaged-database.md)).
5. In a restore, name the files that still come in, inside its
   transaction. Sync asks for them
   ([sync-protocol.md](../architecture/sync-protocol.md#conflict-rules),
   point 14). Else an older deletion that comes by sync at that moment
   deletes a file that was just restored.

**Risk: high** for Notes and Meals. A file whose key or stream is lost
cannot be opened again. So Notes goes over after Meals, in a pull request
of its own.

**Later.** Nothing for Drive and Photos is built now. Three rules for the
file part keep the way open for large files:

1. A length is a 64-bit number, and no function takes or gives a whole
   file in memory. An image is decoded from its whole bytes. That stays
   in the photo part.
2. The app gives every limit on the number and the size of files.
3. A screen asks for one file by its ID. Only the sweep lists the whole
   folder.

These things then fit with no change to a stored byte:

- A file of any size takes about one megabyte of memory, because it is
  encrypted in segments of 1 MiB
  ([crypto-design.md](../security/crypto-design.md#kind-2-file-stream)).
- The move of the file keys seals the keys again, not the files. A large
  file takes no longer than a small one.
- A video that starts in the middle needs one more call in `core/crypto`.
  The format allows it already.
- A thumbnail is one more small encrypted file beside the large one.

Open, for the specifications of Drive and Photos: whether a thumbnail has
a record of its own; a hash for each chunk in sync
([sync-protocol.md](../architecture/sync-protocol.md#open-questions),
question 7); what keeps an app running for a backup of many gigabytes
([backup-format.md](../architecture/backup-format.md#open-questions),
question 3), and the room for its restore, which puts the whole backup
aside first; how an app counts the bytes of tens of thousands of files;
and whether the file part becomes a module of its own. Nothing that is
stored depends on where the code is.

### The tests that every app repeats

**Today.** The tests of each `app/<app>` hold copies of
`ScreenshotConfig.kt`, `CaptureWholeScreen.kt`, `ScreenTestSupport.kt`,
`TestApps.kt`, `DamagedFileTest.kt`, `<App>ManifestTest.kt` and
`<App>BackupScreensTest.kt`. Sync and the Catalog have the first two as
well. The tests of each feature hold copies of `BackupTestSupport.kt` and
`BackupViewModelTest.kt`.

**New interface**, in `core/testing`:

1. The four configurations, and the capture of a whole screen. It calls
   the test back for each image, so Roborazzi stays in the apps and every
   image keeps its name.
2. The waits, the taps, the answers of the file picker, a Sync app that a
   test controls, and a backup that another app or version wrote.
3. Checks that get the app's classes, as the check of the app lock does:
   the launcher finds the app's screen and nothing else does, a damaged
   file leads to the question, and in Licences each text is the one of
   its source and no notice names another app.

**The app still writes** its sample data and screenshots, its list of
screens, sheets and dialogs for the check of the app lock, its
permissions and exported parts, the checksums of its licence texts, and
the tests of its own records, limits and migrations.

**Risk: low** for what ships, because `core/testing` is in no app. But a
check that gets weaker gets weaker for every app. So the strictest copy
moves, and each check is tested with an example that must fail. A test of
an app goes away only when a test in `core`, named in the pull request,
checks the same.

### What stays in each app on purpose

1. **Tables, DAOs, migrations and schemas.** Room needs them in the app's
   database, and each app has a data version of its own.
2. **The bytes of a record, its limits, and the rules for its text.** They
   decide what is stored.
3. **The repository.** It says which writes belong together.
4. **The app class, activity, services, models and screens**
   ([The start of an app](#the-start-of-an-app)).
5. **When an alarm is due, and what the phone remembers of it**:
   `WaterReminders.kt`, `RemindersAlarms.kt` and `TasksAlarms.kt`; the
   repeats in `Schedule.kt` and `Repeats.kt`; the marks and snoozes in
   `ReminderBook.kt` and `TaskBook.kt`; and `AlarmsSetup.kt` of the tests.
   The alarms themselves are in `core/notify` already. Open: Repairs is
   the third app with an alarm for a single record, and needs the marks
   and snoozes as Tasks keeps them. Its build shows what moves to
   `core/notify`.
6. **The list, the notices and the texts of Licences.**
7. **Every text that names the app's own things.**
8. **Forms, lists, small dialogs, and how a day or an amount is shown.**
   Some look alike today, but each follows its own specification. The
   photos in a form are in
   [`core/photos`](#corephotos-and-later-drive-and-photos).

## Options rejected

- **Leave the copies, and fix each fault app by app.** The Context says
  what that costs, and three more apps are coming.
- **Leave `BackupViewModel` and the dialogs in each app**, and share only
  what is below them. They are the part that is the same line for line.
- **A module for the screens of backup, or one for all of Settings.** The
  Sync section and the recovery key screens are in the module whose work
  they show. One more module needs the owner's line and adds no rule.
- **A shared layer over the tables**, for repositories, backup contents
  and sync contents. It would tie the data versions of all apps together,
  and one mistake would damage the records of all of them.
- **"Stores no files" as the default.** An app that forgot to say
  otherwise would lose its files.
- **A module for files beside `core/photos` now.** The owner decided
  `core/photos`. The file part can still become a module later.

## Consequences

- A fault in shared code is fixed once. It also reaches every app at
  once. So each pull request of the list gets the final review, also one
  that changes no `core`, such as those that move Meals and Notes over.
- A new app copies none of these parts. It writes only what each section
  lists.
- An app can no longer change its backup dialogs alone. A wish of one app
  becomes a value that it gives, or a change for all.
- `core/backup` gets Compose, `core/design` and `core/security`. That
  makes no loop and needs nothing from outside.
- [backup-format.md](../architecture/backup-format.md#the-interface-each-app-implements)
  says that no screen is part of `core/backup`. The pull request that
  moves the screens changes that. Each pull request also changes the
  other pages that it makes wrong, such as
  [modules.md](../architecture/modules.md),
  [design-system.md](../development/design-system.md) and
  [build.md](../development/build.md).
- No owner-only file changes, except for the lines of `core/money` and
  `core/photos` that the specifications name, and the map of the
  repository in `CLAUDE.md`.
- Open: whether Notes and Meals also try a failed wipe again at the next
  end of an **Undo**, as Budget does. Today they try it at the next
  start. That changes what they do, so it is not part of this record.

### The pull requests, in order

| No. | Pull request | Module that changes |
|---|---|---|
| 1 | The four configurations and the capture of a whole screen, for all apps, Sync and the Catalog | `core/testing` |
| 2 | Waits, taps, the file picker, the Sync app of the tests, a backup of another writer | `core/testing` |
| 3 | The checks of the launcher and of a damaged file | `core/testing` |
| 4 | The form of an ID, the clock of a screen, and no default for the folders of `DatabaseFile`; the length of an encrypted file and which key sealed a file key | `core/data`, `core/crypto` |
| 5 | `secure_delete`, the cut of the write-ahead file and `UndoTurns`, for Notes, Budget and Meals | `core/data` |
| 6 | The row of a setting, the line for an error, showing a snackbar with **Undo** | `core/design` |
| 7 | The Licences screen and the check of its texts, for all apps and Sync | `core/design`, `core/testing` |
| 8 | The one gate, and the Security section of Settings | `core/security` |
| 9 | The first checks of a backup | `core/backup` |
| 10 | `AppBackup` and `BackupRunner`. Water uses them. | `core/backup` |
| 11 | `BackupViewModel`. Water uses it. | `core/backup` |
| 12 | The Backup section, its dialogs and their words. Water uses them. | `core/backup` |
| 13 | Reminders and Tasks use the shared backup. | none |
| 14 | The wipe before a backup. Budget uses the shared backup. | `core/backup` |
| 15 | An app with files. Notes uses the shared backup. | `core/backup` |
| 16 | Meals uses the shared backup. | none |
| 17 | `SyncFiles` and `NoSyncFiles` | `core/sync-client` |
| 18 | `SyncParts` and `StreamRoom` | `core/sync-client` |
| 19 | `UndoSnackbars`. Budget uses it. | `core/data` |
| 20 | Meals uses it. | none |
| 21 | Notes uses it. | none |
| 22 | The state of the question for notifications, for Water, Reminders and Tasks | `core/notify` |
| 23 | The copies of tests go that a test in `core` now replaces. | none |

1. None changes what an app does. No screenshot of an app and no schema
   file changes, and the apps' tests change only for the names of what
   moved. Numbers 6 and 7 add samples to the Catalog, so its screenshots
   change. A pull request that moves texts lists each one for each app,
   as it was and as it is.
2. Where copies differ, the difference stays, as something that the app
   gives. If it is a fault, it is fixed first, in a pull request of its
   own. The press on **Undo** in Notes is one.
3. Each leaves every app whole. The series can stop after any of them.
4. The helpers for tests come first, because every later pull request
   relies on them. Water takes the backup first, because it neither wipes
   nor stores files. Budget takes **Undo** first, because it wipes and
   stores no files.
5. Repairs, Shelf and Trades are best built after number 22. An app that
   is built earlier copies what has not moved yet.
6. `core/money` and `core/photos` move as the specifications say, with
   the first app that needs them. `core/photos` needs numbers 4 and 5
   first, for the length of an encrypted file and for `UndoTurns`. So
   Repairs and Shelf, which do not copy the code for photos, start after
   number 5 at the earliest. After `core/photos`, Notes goes over to its
   file part, in one more pull request.
7. Numbers 13, 16, 20, 21 and 23 wait until the new apps are built
   ([PROMPTS.md](../development/PROMPTS.md#the-code-moves)). They only
   tidy up finished apps, and no other number needs them.
