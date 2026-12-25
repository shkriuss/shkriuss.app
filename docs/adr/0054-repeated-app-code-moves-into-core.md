# 0054 Repeated app code moves into core

- Status: Proposed
- Date: 2026-12-25
- Source: on 2026-12-24 the owner asked for a record of "what else moves
  into android/core, into which module, and what stays in each app on
  purpose". `core/money` and `core/photos` are decided in the
  specifications of
  [Repairs](../apps/repairs/spec.md#changes-to-shared-modules),
  [Shelf](../apps/shelf/spec.md#changes-to-shared-modules) and
  [Trades](../apps/trades/spec.md#changes-to-shared-modules), and this
  record takes them as given. The rest is Claude's proposal. The owner
  has not accepted it yet.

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
   wipes.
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
decision.

### Backup and restore, with their screens

**Today.** Each app has `<App>Backups.kt`, `BackupViewModel.kt` and
`ui/BackupParts.kt`, 4,774 lines in all. But for the names, the ViewModel
is the same line for line in Water, Reminders and Tasks, and in Notes and
Meals. About 50 texts are the same in all six. The first checks in
`<App>BackupContent.kt` repeat too.

**New interface**, in `core/backup`:

1. `AppBackup` says what only the app knows: which records the dialogs
   count, its files, what it wipes before a backup, and what follows a
   restore. None of the four has a default.
2. Its files are `None` or `Stored`.
   - `None`: a pending move of the file keys ends at once, and a backup
     that holds a file is refused. The dialogs show a circle.
   - `Stored`: only the app's own move of the file keys ends it. The
     dialogs show the percentage, keep the screen on, and say which files
     were left out or did not come in.
3. `BackupRunner` writes a backup and checks it, looks at one that was
   picked, restores it, and turns each failure into an answer for the
   dialogs. It holds the name of the staging folder, `shk-restore`.
4. `BackupViewModel`, the Backup section of Settings and the dialogs
   exist once. `BackupWords` gives them the app's name and the texts about
   the app's own things. The dialog for the recovery key can also lead on
   to sync. That step is a function from the app, because
   `core/sync-client` uses `core/backup`.
5. `RecordChecks` does the first checks of a backup: its data version,
   each record once, the form of each ID, and no file for an app without
   files.

**The app still writes** its `BackupContent`: which records go in, their
bytes, data version, limits, order and parents, and the transaction of a
restore. It also writes its `AppBackup` and its `BackupWords`.

**Risk: high.**

- An app with files that says `None` deletes the key that its files need,
  and they are lost. So there is no default, and each app keeps its tests
  of the move of the file keys.
- If an app that wipes leaves the wipe out, a backup holds deleted
  content. Each of these apps keeps its test for it.
- Budget makes a backup also when the write-ahead file could not be cut
  to zero. Notes and Meals do not. That stays: the app's own wipe says
  whether the backup may go on.

### Licences

**Today.** `Licences.kt` and `ui/LicencesContent.kt` are in the six apps
and in Sync, with the same code seven times.

**New interface**, in `core/design`: `LicensedPart` and `LicencesScreen`,
which takes the app's list and its name, and holds the words of the
screen. The Catalog shows it with sample parts.

**The app still writes** its list, its notices, its licence texts, and
the test that checks their bytes.

**Risk: low.** But this changes one word of an earlier decision. The
owner decided that Reminders copies "its own list, screen and texts"
([Reminders](../apps/reminders/spec.md#decided-by-the-owner), point 12),
and that no shared module holds the list
([third-party.md](../development/third-party.md#what-ships-in-reminders)).
This record keeps that for the list and the texts. Only the screen moves,
and the pull request that moves it changes that line of the
specification.

### Undo, snackbars and wiping

**Today.** `NotesSnackbars.kt`, `BudgetSnackbars.kt` and
`MealsSnackbars.kt` hold the same rules: one snackbar and one write at a
time, the wipe when **Undo** ends, and which records a sweep must leave
alone. The databases and repositories of these three hold the same
`secure_delete` and the same cut of the write-ahead file, tried again
after 1, 5 and 30 seconds. Water, Reminders and Tasks wipe nothing, so
their **Undo** is simpler. All six show a snackbar with the same code.

**New interface:**

1. `UndoSnackbars`, for an app that wipes. It takes two functions from
   the app: the wipe of what an **Undo** held, and what follows when an
   **Undo** ended. It decides when deleted content goes, so it is in
   `core/data`, beside the write that wipes. It holds no Compose.
2. `UndoTurns`, in `core/data`, for the sweep, the backup and the move of
   the file keys. It runs their work while no **Undo** starts or ends,
   and says which records to leave alone.
3. `SecureDelete` and the cut of the write-ahead file with its retries,
   in `core/data`
   ([0042](0042-wiping-the-content-of-deleted-records.md), point 6).
4. `ShkUndoSnackbar`, in `core/design`, for all six. It shows a message
   and says whether **Undo** was pressed or the snackbar went away.

**The app still writes** its messages, the records that an **Undo**
brings back, and the writes of delete, undo, wipe and sweep. It decides
when it wipes (0042, point 7). Notes keeps its look at an empty note, and
Budget its second try of a wipe that failed.

**Risk: high** for the apps that wipe. A fault could wipe a record whose
**Undo** was pressed, or leave deleted content on the phone. The shared
class gets the tests of all three apps before the first app uses it.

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
file stay too.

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
   which the app must name. `NoSyncFiles` is the one answer of an app
   that stores none.
2. `SyncParts` builds the client, the answers for the Sync app, and the
   Sync section. It holds the name of the fetch folder, `shk-sync-fetch`.
3. `StreamRoom` counts what the app holds and what is on its way, against
   the app's limit.

**The app still writes** its records, their bytes, the data version, the
wiped form, the limit, which file a record still needs, and what follows
a page. Each database still lists the seven tables of sync
([0044](0044-sync-tables-in-each-data-app.md), point 1).

**Risk: medium.** The formats are in `core/sync-client` already and are
not touched. A wrong answer about files could leave a file on one phone
only, so Notes and Meals keep their tests of sync.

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
encrypted files, the same move of the file keys, the same states of a
file and the same **Save a copy**. `NoteImages.kt` and
`ui/ImageContent.kt` of Notes also repeat how Meals decodes a photo and
shows it with its zoom.

**New interface.** Two parts in one module:

1. The file part knows no photo. It holds the folder of encrypted files,
   the writing of a new one, the taking in of one from a restore or from
   sync, the move of the file keys, the states of a file, and **Save a
   copy**. It knows a file only by its ID and its length.
2. The photo part uses the file part. It holds the rest that is decided:
   the making of the stored photo, the camera, the picker, the decoding
   and the view. Notes uses the last two for its attached images.
3. A test fails if the file part names the photo part or an image class
   of Android, as `NotifyBoundaryTest` does for alarms.
4. The module's manifest declares nothing. An app that has a camera
   declares the camera provider itself, as Meals does.

**The app still writes** its table and every write to it, its limits, its
words, the name of its folder, and the authority of its camera provider.
Notes also keeps how it adds files.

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
   the launcher finds the app's screen and nothing else does, and a
   damaged file leads to the question.

**The app still writes** its sample data and screenshots, its list of
screens, sheets and dialogs for the check of the app lock, its
permissions and exported parts, the tests of its own records, limits and
migrations, and its test of Licences.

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
5. **When an alarm is due**: `WaterReminders.kt`, `RemindersAlarms.kt`
   and `TasksAlarms.kt`. The alarms themselves are in `core/notify`
   already. Open: Repairs is the third app with an alarm for a single
   record. Its build shows whether a common part is left.
6. **The list, the notices and the texts of Licences.**
7. **Every text that names the app's own things.**
8. **Forms, lists, small dialogs, and how a day or an amount is shown.**
   Some look alike today, but each follows its own specification.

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
  once. So each pull request that changes `core` gets the final review,
  as `CLAUDE.md` says.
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
| 4 | The form of an ID and the clock of a screen; the length of an encrypted file and which key sealed a file key | `core/data`, `core/crypto` |
| 5 | `secure_delete` and the cut of the write-ahead file, for Notes, Budget and Meals | `core/data` |
| 6 | The row of a setting, the line for an error, showing a snackbar with **Undo** | `core/design` |
| 7 | The Licences screen, for all apps and Sync | `core/design` |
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
| 19 | `UndoTurns` and `UndoSnackbars`. Budget uses them. | `core/data` |
| 20 | Meals uses them. | none |
| 21 | Notes uses them. | none |
| 22 | The state of the question for notifications, for Water, Reminders and Tasks | `core/notify` |
| 23 | The copies of tests go that a test in `core` now replaces. | none |

1. None changes what an app does. No committed screenshot and no schema
   file changes, and the apps' tests change only for the names of what
   moved. A pull request that moves texts lists each one for each app, as
   it was and as it is.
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
   the first app that needs them. `core/photos` needs numbers 4 and 19
   first, for the length of an encrypted file and for `UndoTurns`. After
   it, Notes goes over to its file part, in one more pull request.
