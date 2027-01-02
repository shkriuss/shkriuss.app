# Data inventory

What each app stores on the phone, where, whether it is in a backup, and
what leaves the phone and how.

- Status: covers Catalog, Water, Reminders, Tasks, Notes, Sync, Budget,
  Meals, Calendar, Trades, Shelf, Repairs, Drive and Photos. It is
  written from the code, not from other pages. The file names and keys
  below are the ones in the code.
- Each later app adds its section before its first release.
- The same, in plain words for users: [privacy.md](../user/privacy.md).
  The permissions behind it: [permissions.md](permissions.md).

## What every app follows

1. **Private storage only.** Every app keeps its data in its own private
   storage, which Android encrypts with the phone's screen lock
   (credential-encrypted storage). No app uses the storage that is
   readable before the first unlock after a restart.
2. **No Android backup and no device transfer.** Every app turns both
   off. Rule 6 of the APK rules check fails an app that does not
   ([build.md](../development/build.md#the-backup-rule)).
3. **No network.** Data apps have no network permission (hard rule 4,
   [ADR 0005](../adr/0005-no-network-permission-in-data-apps.md)).
4. **No logs.** The main code of every module never logs or prints. The
   logging check fails the build if it does
   ([build.md](../development/build.md#logging-check)).
5. **No storage permission.** A file enters or leaves only through
   Android's file picker, to or from the place the user picks. A photo
   may also come from Android's camera, which writes it into a file of
   the app through the app's camera provider (Meals, Shelf and Repairs).
6. **Records are marked deleted, not removed.** Every record has `id`,
   `createdAt`, `updatedAt`, `deletedAt` and a local `changeNumber`
   ([data.md](../architecture/data.md)). A deleted record keeps its
   content, except where an app wipes it
   ([ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md)):
   Notes, Budget, Meals, Calendar, Trades, Shelf, Repairs, Drive and Photos
   do.
7. **A damaged database is kept.** If SQLite finds an app's database
   damaged, the app never deletes it. A database that is empty or gone
   counts as damaged too, if the app had one. The empty file
   `shk-had-<database name>` in the app's no-backup folder notes that it
   had. That file says nothing else, is in no backup and never leaves
   the phone. It goes with **Start empty** and with the app's storage.
   The empty file `shk-opened-<database name>` beside it notes that the
   app opened the database while it could not read `shk-damaged/`. It
   goes at the next start that can read that folder.
   **Start empty** moves what there is into `shk-damaged/` in the
   app's no-backup folder: the database, its write-ahead file, and in
   Notes, Meals, Shelf, Repairs, Drive and Photos the folder of the
   encrypted files.
   It holds what was left of the database, not encrypted by the app, and
   is in no backup and never leaves the phone. It stays until the user
   deletes it in Settings or clears the app's storage. The empty file
   `damaged` in the same folder marks the damage until then
   ([data.md](../architecture/data.md#a-damaged-file)).

### The database file after a wipe

This is for the nine apps that wipe: Notes, Budget, Meals, Calendar,
Trades, Shelf, Repairs, Drive and Photos.

1. When rows grow and move, SQLite can leave an old copy of a row in the
   unused part of a page, also of a row that is wiped later. So after a
   wipe, SQLite writes the whole database file anew, with only the rows as
   they are now
   ([ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md#the-file-is-written-anew)).
2. The new file is made in the app's memory, not in another file. Then it
   goes through the write-ahead file into the database file, and the
   write-ahead file is cut to zero.
3. One number in the first page of the database file, SQLite's
   `application_id`, says whether this is still to be done. It says
   nothing about the content, and is in no backup.
4. An old copy of a wiped row can stay in the database file, under
   Android's file-based encryption, while the file cannot be written
   anew: when it is larger than 100 MB, when the phone has less free
   storage than twice the file, when SQLite finds a fault in it, and
   after three tries that ended the app. It is tried again after the next
   wipe and, but for the last case, at the next start.
5. An edit is not a wipe. An earlier version of a text that is not deleted
   can stay in the database file until the next wipe.

## Catalog (`app.shkriuss.catalog`)

Catalog stores nothing of its own.

- It has no database, no preferences file and no keys. It has no app
  class, so nothing of `core/crypto`, `core/security` or `core/notify`
  starts in it.
- Its sample recovery words come from the word list inside the APK. They
  are no real key.
- Its manifest removes the screens of `core/security`, the two
  permissions they bring, its status provider and its `<queries>`, and
  the emoji font loader
  ([permissions.md](permissions.md#catalog-appshkriusscatalog)). So
  Catalog takes no part in the handover between apps.
- Nothing leaves the phone. It shows no notification and writes no file.

## Water (`app.shkriuss.water`)

### On the phone

Everything is in Water's private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `water.db` | Water's database folder | Three record tables: `intake`, one row per drink (amount in millilitres, day, minute of the day); `goal`, one row per change of the daily goal (amount, the first day it counts for); `settings`, one row per settings record (unit, the three quick amounts, reminders on or off, the interval, "From" and "Until"). The first change in Settings makes one, and later changes update the one in use. A restore or sync can bring a second, and the newest counts. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone ([spec.md](../apps/water/spec.md#sync)): whether it is on, the server ID, the epoch and the device ID that the Sync app named, the cursor and the highest number of the server, the IDs of the records to send, just taken, seen in a comparison or found damaged, the batch given out last, and counts of skipped records. Numbers, days, minutes, times and random IDs only. No text. | `intake`, `goal` and `settings`: yes, deleted rows too. The change numbers, `change_counter` and the `sync_` tables: no |
| The preferences file `app.shkriuss.water` | Water's preferences folder | The bookkeeping of reminders, six times in milliseconds: `last-shown`, `last-later`, `snooze`, `showing`, `named` and `last-alarm` ([spec.md](../apps/water/spec.md#on-this-phone-only)). Times only. No amount and no text. | No |
| The preferences file `app.shkriuss.core.notify` | Water's preferences folder | For Water's one alarm, `next-drink`: the time it is set for (`registered:next-drink`) and the time it last fired (`fired:next-drink`). And `permission-asked`: whether Android's question for notifications was answered ([notifications.md](../architecture/notifications.md#what-goes-where)). | No |
| The preferences file `app.shkriuss.core.security` | Water's preferences folder | Three settings of the app lock: `lock-after` (when it locks), `block-screenshots` and `notification-text` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Water's no-backup folder | The keysets `record`, `backup` and `file-key`, each wrapped by a hardware key. `recovery`, the recovery key, only if the phone keeps it, wrapped by a key that needs the system prompt for every use. `file-key-old` only for a moment after a setup was started over. None of them exists before the recovery key is set up ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Water's no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Water's no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | Up to four keys per app, which cannot be read out: the Background key, the Unlocked key, the Lock key (while the app lock is on) and the Recovery guard (while the phone keeps the recovery key) ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The fetch folder, `shk-sync-fetch/` | Water's no-backup folder | Where sync would keep a file's stream while it is fetched. Water has no files, so it stays empty and is not made. | Not applicable |
| The restore staging folder, `shk-restore/` | Water's no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, so that nothing changes until the whole file is checked. Deleted when the restore ends, well or badly, and again at every start of Water. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Water's no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many drinks it holds. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

Android also keeps some things for Water, outside Water's folders:

- The alarm of the next reminder: its time and its name `next-drink`.
  While Water cannot read its database, and for up to 15 minutes after,
  also an alarm to try again, `core-notify-ask-again`.
- A reminder while it shows, and Android's notification history if the
  user turned it on.
- A picture of Water's screen in the recent apps. While the app lock is
  on, or "Hide in recent apps and block screenshots" is on, the picture
  is blank.
- The saved state of Water's screen while it waits in the background,
  such as a number typed into a dialog.

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Water suggests the name `water-<date>.shkbackup`, for
   example `water-2026-11-13.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `water`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Water's data version, every record of `intake`, `goal` and
     `settings`, deleted ones too, and their counts.
   - Not in it: keys, the recovery key, the three preferences files,
     change numbers.
   - Its size shows roughly how many records it holds. The date is in
     the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Water.
3. **Notifications.** A reminder shows "Time for some water", today's
   total and goal, such as "1,250 of 2,000 ml today", and the buttons
   **Drank 150 ml** (the first quick amount) and **Later**.
   - On the lock screen it is private: Android shows its text only if
     the phone's setting allows it.
   - A reminder's text and buttons reach another app only if you gave
     that app notification access. Such an app can pass them on to a
     watch.
   - Water does not mark its reminders "local only". That mark would not
     hide a reminder from apps with notification access. It only asks
     apps that pass notifications to a watch not to pass it. Whether
     Water should mark them, or offer a setting, is Open
     ([spec.md](../apps/water/spec.md#open), item 9).
   - With the app lock on, a reminder shows only its hidden form:
     "Drink reminders" and "The app lock hides this notification. Open
     the app to see it.", without amounts and without buttons. Unless
     **Show the text in notifications** is on.
   - If a reminder cannot be shown, a notice comes in its place: "Drink
     reminders" and "A reminder could not be shown. Open the app to see
     it.", with no numbers and no buttons.
4. **Intents**, which stay inside the phone. A tap on a reminder opens
   Water. A button's press goes only to Water's own receiver, and
   carries the button, the reminder's time and, for **Drank**, the
   amount in millilitres. Never a text. The alarm carries only its name.
   Water opens Android's own pages for its notification settings.
5. **Keys to another app of the suite on the phone**, only through the
   handover between apps, and only when you allow it on Water's screen
   and answer the system prompt
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)).
   - What goes: that app's own three keysets, which Water makes from the
     recovery key it keeps. Never the recovery key, never Water's own
     keys, never a record.
   - To whom: only the app that Android names as the one that asked, and
     only if it is a data app of the suite signed with exactly Water's
     own current certificate
     ([permissions.md](permissions.md#the-handover-between-apps)).
   - How: in the answer of Water's handover screen, which Android hands
     to that app. Never in a file, the clipboard, a notification, a
     screen's saved state or a log.
   - When another app turns its app lock on, you can let Water check
     four of your words instead. Water then gives that app its keys in
     the same way, marked "words checked". It stores nothing.
   - For the Sync app only, in the mode "Sign a device": Water signs
     that this phone may join the sync server that Sync names. Only
     when you allow it on Water's screen, which names the server, and
     answer the system prompt, or, when Water does not keep the key,
     enter the 24 words of Water's own key. What goes: the join
     statement (the server's ID and address, this phone's device key,
     the key's short name and the time), its signature, the account
     public key, and the name key, which seals only the names of
     devices. Never the recovery key, Water's own keys or a record. To
     whom: only the Sync app of the suite signed with exactly Water's
     own current certificate, in the answer of the handover screen
     ([crypto-design.md](crypto-design.md#the-handover-format-version-2)).
   - Water's status provider tells such an app, or the Sync app, when
     it asks, whether Water keeps the recovery key now, and the short
     name of the key its keys come from. Nothing else, and nothing to
     any other app.
   - Water also takes its own keys from another app that keeps the
     recovery key, the same way, when you tap **Get the keys from** that
     app.
6. **Sealed records to the Sync app**, only while **Sync with your
   server** is on ([spec.md](../apps/water/spec.md#sync)), through
   Water's courier provider, and only to the Sync app of the suite
   signed with exactly Water's own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `intake`, `goal` and `settings`, deleted
     ones too, sealed with Water's record key, which comes from the
     recovery key. In the clear beside it: its record ID, and the
     number of records in a batch. Also Water's sync status: its data
     version, the cursor, the key's short name, whether it has changes
     to send, and the counts of skipped records. Never a key, the
     recovery key or a record in the clear.
   - What comes in: sealed records of the same three types, which
     Water opens and checks as a restore does.
   - Water pokes the Sync app after each change while sync is on, and
     asks it for its `state` each time Water comes to the front. A poke
     and that question carry nothing but the version of the interface.
   - The Sync app carries the sealed records to the user's own server
     ([Sync](#sync-appshkriusssync)).
7. **Nothing else.** Water has no network permission. Android backup and
   device transfer are off. Water shares nothing else with other apps, puts
   nothing on the clipboard itself and writes no log. Its number fields
   offer the usual copy and paste, so what you copy from them goes to
   the clipboard.

### Not checked in the code

Android and the libraries keep a few files of their own in Water's
private storage. This page did not check them in the code:

- Android's SQLite keeps the database's write-ahead files, `water.db-wal`
  and `water.db-shm`, next to it. They are part of the database: they
  can hold rows of its tables, your drinks too, until SQLite writes
  them into `water.db`.
- The profile installer of AndroidX keeps small files about the app's
  start-up profile. They hold no user data.
- Android keeps the app's compiled code. It holds no user data.

### How to delete it

- In Android's Settings, open **Apps**, then **Water**, **Storage**, and
  tap **Clear storage**. Everything above goes, the keys too. Uninstalling
  Water does the same.
- With sync on, your drinks, goals and settings, deleted drinks too,
  stay on your server and on your other phones. Deleting a drink on
  another phone keeps it there, and on the server, as a deletion marker
  with its content. To delete them everywhere: close the server from the
  Sync app, delete the server's Worker, database and bucket in the
  Cloudflare dashboard ([privacy.md](../user/privacy.md#sync-and-your-server),
  point 6), and clear Water's storage on each phone.
- Backup files stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.

## Reminders (`app.shkriuss.reminders`)

On its screens you add, change and delete reminders. It stores them and
what this phone remembers of them, shows each reminder as a
notification at its time, makes and restores backups, and syncs through
the Sync app while sync is on, as below.

### On the phone

Everything is in Reminders' private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `reminders.db` | Reminders' database folder | One record table, `reminder`, one row per reminder: its title, its date, its time, its repeat and its days of the week ([spec.md](../apps/reminders/spec.md#table-reminder)). Each row also has its random ID, its times and its deletion marker. A deleted reminder keeps its title. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water ([spec.md](../apps/reminders/spec.md#sync)): numbers, times and random IDs only. **Text: the titles.** | `reminder`: yes, deleted rows too. The change numbers, `change_counter` and the `sync_` tables: no |
| The preferences file `app.shkriuss.reminders` | Reminders' preferences folder | For each reminder, by its random ID: its mark (`mark.<id>`, a local date and minute), the end of its snooze (`snooze.<id>`) and the time of its notification on screen (`showing.<id>`) ([spec.md](../apps/reminders/spec.md#on-this-phone-only)). IDs and times only. Never a title. | No |
| The preferences file `app.shkriuss.core.notify` | Reminders' preferences folder | For each alarm, named by the random ID of its reminder: the time it is set for (`registered:<id>`) and the time it last fired (`fired:<id>`). And `permission-asked`: whether Android's question for notifications was answered ([notifications.md](../architecture/notifications.md#what-goes-where)). IDs and times only. | No |
| The preferences file `app.shkriuss.core.security` | Reminders' preferences folder | Three settings of the app lock: `lock-after` (when it locks), `block-screenshots` and `notification-text` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Reminders' no-backup folder | The keysets `record`, `backup` and `file-key`, each wrapped by a hardware key. `recovery`, the recovery key, only if the phone keeps it, wrapped by a key that needs the system prompt for every use. `file-key-old` only for a moment after a setup was started over. None of them exists before the recovery key is set up ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Reminders' no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Reminders' no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | Up to four keys per app, which cannot be read out: the Background key, the Unlocked key, the Lock key (while the app lock is on) and the Recovery guard (while the phone keeps the recovery key) ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The fetch folder, `shk-sync-fetch/` | Reminders' no-backup folder | Where sync would keep a file's stream while it is fetched. Reminders has no files, so it stays empty and is not made. | Not applicable |
| The restore staging folder, `shk-restore/` | Reminders' no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, titles too, so that nothing changes until the whole file is checked. Deleted when the restore ends, well or badly, and again at every start of Reminders. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Reminders' no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many reminders it holds. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- Reminders stores no files: it never asks `core/crypto` for a file key.
- Android's SQLite keeps the write-ahead files `reminders.db-wal` and
  `reminders.db-shm` next to the database. They can hold rows of it,
  titles too, until SQLite writes them into `reminders.db`.

Android also keeps some things for Reminders, outside Reminders'
folders:

- The alarm of each upcoming reminder: its time and the random ID of its
  reminder. No title. While Reminders cannot read its database, and for
  up to 15 minutes after, also an alarm to try again,
  `core-notify-ask-again`.
- A reminder's notification while it shows, with its title. If the user
  turned on Android's notification history, Android keeps the
  notifications of the last 24 hours there, titles too, also after the
  notification is gone or the reminder is deleted.
- A picture of Reminders' screen in the recent apps, which can show
  titles. While the app lock is on, or "Hide in recent apps and block
  screenshots" is on, the picture is blank.
- The saved state of Reminders' screen while it waits in the
  background: the place that is open, a part of Licences, an open date
  or time picker with the date or time in it, and how far each list is
  scrolled. Never a title: the open form lives only while Reminders runs.

The keyboard app sees what is typed into a title, as in any app.
Reminders asks it not to learn titles, so that it keeps no words of them
in its own dictionary (`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard
can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Reminders suggests the name `reminders-<date>.shkbackup`,
   for example `reminders-2026-11-16.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `reminders`, and the short name (key
     ID) of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Reminders' data version, every record of `reminder`, deleted
     ones too, with their titles, and their counts.
   - Not in it: keys, the recovery key, the three preferences files,
     change numbers.
   - Its size shows roughly how many reminders it holds, and how long
     their titles are. The date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Reminders.

Three more things leave Reminders' storage. They stay inside the
phone:

3. **Notifications.** A reminder shows its title, and "Every day",
   "Missed: 09:00" or "Snoozed. It was due at 09:00.", with the buttons
   **Done** and **Snooze 10 min**.
   - On the lock screen it is private: Android shows its title only if
     the phone's setting allows it.
   - A reminder's title and buttons reach another app only if you gave
     that app notification access. Such an app can pass them on to a
     watch.
   - Reminders does not mark its reminders "local only", as Water does
     not ([spec.md](../apps/reminders/spec.md#open), item 1).
   - With the app lock on, a reminder shows only its hidden form:
     "Reminders" and "The app lock hides this notification. Open the app
     to see it.", without its title and without buttons. Unless **Show
     the text in notifications** is on.
   - If a reminder cannot be shown, a notice comes in its place:
     "Reminders" and "A reminder could not be shown. Open the app to see
     it.", with no title and no buttons.
4. **Intents**, which stay inside the phone. An alarm carries only the
   random ID of its reminder. A tap on a reminder opens Reminders with
   that ID. A button's press goes only to Reminders' own receiver, and
   carries the ID, the button, the reminder's time and, for **Snooze 10
   min**, the 10 minutes. Never a title. Reminders opens Android's own
   pages for its notification settings.
5. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on
   Reminders' screen and answer the system prompt, only that app's own
   keysets, made from the recovery key Reminders keeps, and only to a
   data app of the suite signed with exactly Reminders' own current
   certificate ([ADR 0041](../adr/0041-the-handover-between-apps.md)).
   The check of four words, and the signature for the Sync app, work as
   in Water. Its status provider says only whether Reminders keeps the
   recovery key now, and the short name of the key its keys come from,
   to such an app and to the Sync app. Reminders takes its own keys
   from a keeper the same way.
6. **Sealed records to the Sync app**, only while **Sync with your
   server** is on ([spec.md](../apps/reminders/spec.md#sync)), through
   Reminders' courier provider, as in Water, and only to the Sync app
   of the suite signed with exactly Reminders' own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `reminder`, deleted ones too, with their
     titles, sealed with Reminders' record key, which comes from the
     recovery key. In the clear beside it: its record ID, and the
     number of records in a batch. Its length is in the clear too: it is
     its title's length in bytes plus a fixed number of bytes, so it
     gives away how long each title is
     ([threat-model.md](threat-model.md#the-sync-server), point 1). Also Reminders' sync status, as
     Water's. Never a key, the recovery key, a record in the clear, or
     the entries of the preferences file `app.shkriuss.reminders`.
   - What comes in: sealed records of `reminder`, which Reminders opens
     and checks as a restore does.
   - Reminders pokes the Sync app after each change of a reminder while
     sync is on, and asks it for its `state` each time Reminders comes
     to the front, as Water does.
   - The Sync app carries the sealed records to the user's own server
     ([Sync](#sync-appshkriusssync)).

Reminders has no network permission. Android backup and device transfer
are off. It writes no file outside its storage but the backup you make,
shares nothing else with other apps, puts nothing on the clipboard itself and
writes no log. The title field offers the usual copy and paste, so a
title you copy goes to the clipboard.

### Not checked in the code

As for Water: the files of AndroidX's profile installer about the app's
start-up profile, and the app's compiled code, which Android keeps. They
hold no user data.

### How to delete it

- In Android's Settings, open **Apps**, then **Reminders**, **Storage**,
  and tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Reminders does the same.
- With sync on, your reminders, deleted ones too with their titles, stay
  on your server and on your other phones. Deleting one on another phone
  keeps it there, and on the server, as a deletion marker with its
  title. To delete them everywhere: close the server from the Sync app,
  delete the server's Worker, database and bucket in the Cloudflare
  dashboard ([privacy.md](../user/privacy.md#sync-and-your-server), point 6), and
  clear Reminders' storage on each phone.
- Backup files stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.

## Tasks (`app.shkriuss.tasks`)

On Tasks' screens you add, change and delete lists and tasks. It stores
them and what this phone remembers of the reminder of each task, shows
the reminder of a task as a notification, makes and restores backups,
and syncs through the Sync app while sync is on, as below.

### On the phone

Everything is in Tasks' private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `tasks.db` | Tasks' database folder | Two record tables ([spec.md](../apps/tasks/spec.md#data)). `task_list`, one row per list: its name. `task`, one row per task: the random ID of its list, or none for Inbox, its title, its due day, its repeat, its days of the week, the day the repeat counts from, its reminder time and when it was done. Each row also has its random ID, its times and its deletion marker. A deleted list keeps its name and a deleted task its title. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water ([spec.md](../apps/tasks/spec.md#sync)): numbers, times and random IDs only. **Text: the names of lists and the titles of tasks.** | `task_list` and `task`: yes, deleted rows too. The change numbers, `change_counter` and the `sync_` tables: no |
| The preferences file `app.shkriuss.tasks` | Tasks' preferences folder | For each task with a reminder, by its random ID: the reminder number its entries were written for (`for.<id>`, made of the due day, the repeat and the reminder time), its mark (`mark.<id>`, a local date and minute), the end of its snooze (`snooze.<id>`) and the time of its notification on screen (`showing.<id>`) ([spec.md](../apps/tasks/spec.md#on-this-phone-only)). IDs, times and numbers only. Never a title or a name. | No |
| The preferences file `app.shkriuss.core.notify` | Tasks' preferences folder | For each alarm, named by the random ID of its task: the time it is set for (`registered:<id>`) and the time it last fired (`fired:<id>`). And `permission-asked`: whether Android's question for notifications was answered ([notifications.md](../architecture/notifications.md#what-goes-where)). IDs and times only. | No |
| The preferences file `app.shkriuss.core.security` | Tasks' preferences folder | Three settings of the app lock: `lock-after` (when it locks), `block-screenshots` and `notification-text` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Tasks' no-backup folder | The keysets `record`, `backup` and `file-key`, each wrapped by a hardware key. `recovery`, the recovery key, only if the phone keeps it, wrapped by a key that needs the system prompt for every use. `file-key-old` only for a moment after a setup was started over. None of them exists before the recovery key is set up ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Tasks' no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Tasks' no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | Up to four keys per app, which cannot be read out: the Background key, the Unlocked key, the Lock key (while the app lock is on) and the Recovery guard (while the phone keeps the recovery key) ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The fetch folder, `shk-sync-fetch/` | Tasks' no-backup folder | Where sync would keep a file's stream while it is fetched. Tasks has no files, so it stays empty and is not made. | Not applicable |
| The restore staging folder, `shk-restore/` | Tasks' no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, names and titles too, so that nothing changes until the whole file is checked. Deleted when the restore ends, well or badly, and again at every start of Tasks. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Tasks' no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many tasks it holds. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- Tasks stores no files: it never asks `core/crypto` for a file key.
- Android's SQLite keeps the write-ahead files `tasks.db-wal` and
  `tasks.db-shm` next to the database. They can hold rows of it, names
  and titles too, until SQLite writes them into `tasks.db`.

Android also keeps some things for Tasks, outside Tasks' folders:

- The alarm of each task with a reminder to come: its time and the
  random ID of its task. No title. While Tasks cannot read its database,
  and for up to 15 minutes after, also an alarm to try again,
  `core-notify-ask-again`.
- A task's notification while it shows, with its title. If the user
  turned on Android's notification history, Android keeps the
  notifications of the last 24 hours there, titles too, also after the
  notification is gone or the task is deleted.
- A picture of Tasks' screen in the recent apps, which can show titles
  and the names of lists. While the app lock is on, or "Hide in recent
  apps and block screenshots" is on, the picture is blank.
- The saved state of Tasks' screen while it waits in the background: the
  place that is open, a part of Licences, the dialog of the form that is
  open, with the date or time in an open picker, and how far each list
  is scrolled. Never a title or a name: the open form, the open list and
  the dialog of a list's name live only while Tasks runs.

The keyboard app sees what is typed into a title or the name of a list,
as in any app. Tasks asks it not to learn them, so that it keeps no
words of them in its own dictionary
(`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Tasks suggests the name `tasks-<date>.shkbackup`, for
   example `tasks-2026-11-16.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `tasks`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Tasks' data version, every record of `task_list` and `task`,
     deleted ones too, with their names and titles, and their counts.
     One kind is left out: a deleted record whose own ID is not a
     version 4 UUID
     ([spec.md](../apps/tasks/spec.md#backup-contents), point 5).
   - Not in it: keys, the recovery key, the three preferences files,
     change numbers.
   - Its size shows roughly how many lists and tasks it holds, and how
     long their names and titles are. The date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Tasks.

Three more things leave Tasks' storage. They stay inside the phone:

3. **Notifications.** A task's reminder shows its title, and "Due
   today", "Due today · Every day", "Missed: 09:00" or "Snoozed. It was
   due at 09:00.", with the buttons **Done** and **Snooze 10 min**.
   - On the lock screen it is private: Android shows its title only if
     the phone's setting allows it.
   - A task's title and buttons reach another app only if you gave that
     app notification access. Such an app can pass them on to a watch.
   - Tasks does not mark its reminders "local only", as Water and
     Reminders do not ([spec.md](../apps/tasks/spec.md#open), item 3).
   - With the app lock on, a reminder shows only its hidden form: "Task
     reminders" and "The app lock hides this notification. Open the app
     to see it.", without its title and without buttons. Unless **Show
     the text in notifications** is on.
   - If a reminder cannot be shown, a notice comes in its place: "Task
     reminders" and "A reminder could not be shown. Open the app to see
     it.", with no title and no buttons.
4. **Intents**, which stay inside the phone. An alarm carries only the
   random ID of its task. A tap on a reminder opens Tasks with that ID.
   A button's press goes only to Tasks' own receiver, and carries the
   ID, the button, the reminder's time and, for **Done**, the task's
   reminder number, made of its due day, repeat and reminder time, or
   for **Snooze 10 min**, the 10 minutes. Never a title. Tasks opens
   Android's own pages for its notification settings.
5. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on
   Tasks' screen and answer the system prompt, only that app's own
   keysets, made from the recovery key Tasks keeps, and only to a data
   app of the suite signed with exactly Tasks' own current certificate
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)). The check of
   four words, and the signature for the Sync app, work as in Water.
   Its status provider says only whether Tasks keeps the recovery key
   now, and the short name of the key its keys come from, to such an
   app and to the Sync app. Tasks takes its own keys from a keeper the
   same way.
6. **Sealed records to the Sync app**, only while **Sync with your
   server** is on ([spec.md](../apps/tasks/spec.md#sync)), through
   Tasks' courier provider, as in Water, and only to the Sync app of
   the suite signed with exactly Tasks' own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `task_list` and `task`, deleted ones too,
     with their names and titles, sealed with Tasks' record key, which
     comes from the recovery key. One kind never goes: a deleted record
     whose own ID is not a version 4 UUID
     ([spec.md](../apps/tasks/spec.md#backup-contents), point 5). In the
     clear beside a record: its record ID, and the number of records in
     a batch. Its length is in the clear too: it is the length of its
     name or title in bytes plus a fixed number of bytes, so it gives
     away how long each name and title is
     ([threat-model.md](threat-model.md#the-sync-server), point 1). Also
     Tasks' sync status, as Water's. Never a key, the recovery key, a
     record in the clear, or the entries of the preferences file
     `app.shkriuss.tasks`.
   - What comes in: sealed records of `task_list` and `task`, which
     Tasks opens and checks as a restore does.
   - Tasks pokes the Sync app after each change of a list or a task
     while sync is on, and asks it for its `state` each time Tasks comes
     to the front, as Water does.
   - The Sync app carries the sealed records to the user's own server
     ([Sync](#sync-appshkriusssync)).

Tasks has no network permission. Android backup and device transfer
are off. It writes no file outside its storage but the backup you make,
shares nothing else with other apps, puts nothing on the clipboard
itself and writes no log. The title and name fields offer the usual
copy and paste, so a title or a name you copy goes to the clipboard.

### Not checked in the code

As for Water: the files of AndroidX's profile installer about the app's
start-up profile, and the app's compiled code, which Android keeps. They
hold no user data.

### How to delete it

- In Android's Settings, open **Apps**, then **Tasks**, **Storage**,
  and tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Tasks does the same.
- With sync on, your lists and tasks, deleted ones too with their names
  and titles, stay on your server and on your other phones. Deleting
  them on another phone keeps them there, and on the server, as deletion
  markers with their names and titles. To delete them everywhere: close
  the server from the Sync app, delete the server's Worker, database and
  bucket in the Cloudflare dashboard
  ([privacy.md](../user/privacy.md#sync-and-your-server), point 6), and clear
  Tasks' storage on each phone.
- Backup files stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.

## Notes (`app.shkriuss.notes`)

On Notes' screens you write, change and delete notes, and add and
remove files through Android's file picker. It stores them as below,
makes and restores backups, and syncs through the Sync app while sync
is on. It shows no notification. When it
starts, it sweeps: it wipes what is still deleted and removes the
streams that no file needs.

### On the phone

Everything is in Notes' private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `notes.db` | Notes' database folder | Two record tables ([spec.md](../apps/notes/spec.md#data)). `note`, one row per note: its title, its text with its marks, whether it is pinned, and how many times a file of it was added, removed or brought back. `attachment`, one row per file: the random ID of its note, the file's name and type as the picker gave them, its size, and its file key, wrapped by the `file-key` keyset. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water ([spec.md](../apps/notes/spec.md#sync)): numbers, times, random IDs and the SHA-256 of streams only, of a damaged stream its first 8 bytes. **Text: the titles and texts of notes, and the names of files.** | `note` and `attachment`: yes, deleted rows too, in their wiped form, except a file whose note is not on the phone. The change numbers, `change_counter` and the `sync_` tables: no |
| The streams of the files, `attachments/` | Notes' no-backup folder | One file per attached file, named by the random ID of its record: the file's bytes, **encrypted** with its own random key ([crypto-design.md](crypto-design.md#file-keys)). While a file is added, `<id>.part`, deleted at every start. | Yes, byte for byte, still encrypted: the streams of the files that are not deleted, are on the phone and have the right length |
| The fetch folder, `shk-sync-fetch/` | Notes' no-backup folder | While sync fetches a file: the bytes of its stream that came, still **encrypted** with the file's own key, named by the file's random ID. Once whole and checked, the stream moves into `attachments/`; one that does not fit is deleted. The bytes of a fetch that stopped stay until it goes on, or until the file is deleted: then they go at the next call of the Sync app, or at the next start of Notes, also while sync is off ([spec.md](../apps/notes/spec.md#streams)). | No |
| The preferences file `app.shkriuss.notes` | Notes' preferences folder | For an image that is being decoded, or was when Notes ended: its random file ID, and how often that began and did not end ([spec.md](../apps/notes/spec.md#an-image-that-ends-notes)). It goes when the decoding ends. If Notes ended in it and the file was then removed, it goes at the next start. | No |
| The preferences file `app.shkriuss.core.security` | Notes' preferences folder | Two settings of the app lock: `lock-after` (when it locks) and `block-screenshots` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Notes offers no choice about the text of notifications, so it never writes `notification-text`. Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Notes' no-backup folder | Before the recovery key: `file-key`, one random key that exists only on this phone, made at the first file. With the recovery key: `record`, `backup` and `file-key`, each wrapped by a hardware key, and `file-key-old` until every file key is sealed again ([spec.md](../apps/notes/spec.md#before-the-recovery-key-the-file-key-move)). `file-key-kept`, the same old keys, only while a damaged database is put aside ([crypto-design.md](crypto-design.md#the-keys-of-a-damaged-database)). `recovery`, the recovery key, only if the phone keeps it, wrapped by a key that needs the system prompt for every use ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Notes' no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Notes' no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | Up to four keys per app, which cannot be read out: the Background key, the Unlocked key, the Lock key (while the app lock is on) and the Recovery guard (while the phone keeps the recovery key) ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The restore staging folder, `shk-restore/` | Notes' no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, titles, texts and file names too, and the streams of its files, still encrypted with their own keys, so that nothing changes until the whole file is checked. A stream the restore takes moves from here into `attachments/`. The rest is deleted when the restore ends, well or badly, and again at every start of Notes. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Notes' no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many notes and files it holds and how many files were left out. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- **Deleted notes are wiped.** A deleted note keeps its text and its
  files only while its **Undo** is open. Then its title and text, the
  names, types and wrapped keys of its files are cleared in the
  database, and their streams are removed. A removed file is wiped the
  same way. What is left is the deletion marker: the random IDs, the
  times, and for a file the random ID of its note
  ([spec.md](../apps/notes/spec.md#the-wiped-form)). A stop before the
  wipe is mended at the next start. Before a backup, Notes wipes every
  deleted record that is not wiped yet, and makes no backup if it
  cannot, so a backup never holds deleted content.
- `notes.db` is opened with SQLite's `secure_delete` on, so the bytes a
  write clears are written over. After a wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead
  files `notes.db-wal` and `notes.db-shm` next to the database. They can
  hold rows, titles, texts and names too, until SQLite writes them into
  `notes.db`. After a wipe, and at every start, Notes moves them into
  `notes.db` and cuts the write-ahead file to zero.
- What a wipe cannot reach: a backup made before it, and old blocks that
  the flash storage keeps, of the streams, of `notes.db` and of its
  write-ahead file, under Android's file-based encryption.
- Nothing Notes decrypts is written anywhere but into a copy the user
  saves: an image is decoded in memory only, at the size it shows at,
  and goes when its row or the image view goes, when the note closes
  and when Notes locks. Before a backup, every file is decrypted once to
  check it, in memory only and a small piece at a time. Which files that
  found damaged stays in memory, by their random IDs, until Notes stops.
  A search is not stored.

Android also keeps some things for Notes, outside Notes' folders:

- A picture of Notes' screen in the recent apps, which can show titles,
  texts and images. While the app lock is on, or "Hide in recent apps
  and block screenshots" is on, the picture is blank.
- The saved state of Notes' screen while it waits in the background:
  the place that is open, the random IDs of the open note and of the
  file whose image shows or whose copy is being saved, a part of
  Licences, and how far each place is scrolled. Never a title, a text
  or a search: what is typed lives only while Notes runs, and a note is
  saved when Notes leaves the screen. A file name only when a picker
  answers while Notes is locked: a picked file, or the place chosen for
  a copy of a file, which Notes names after the file. The answer waits
  there with its address until the system prompt, and an address can
  hold the name
  ([security-screens.md](../architecture/security-screens.md#pickers-and-the-share-sheet)).

The keyboard app sees what is typed into a title or a text, as in any
app. Notes asks it not to learn them
(`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Notes suggests the name `notes-<date>.shkbackup`, for
   example `notes-2026-11-24.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `notes`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Notes' data version, every record of `note` and `attachment`,
     deleted ones too in their wiped form, with their titles, texts,
     file names, types, sizes and wrapped file keys, and their counts.
     Then the stream of each file that is not deleted and is whole on
     the phone, byte for byte as stored, still encrypted with its own
     key.
   - Not in it: the keysets, the recovery key, the preferences files,
     change numbers, and the streams of files that are not on the phone,
     are damaged or cannot be read.
   - Its size shows roughly how many notes and files it holds, and how
     large they are: 1 GB of files makes a backup of about 1 GB. The
     date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Notes.
3. **A copy of a file**, only when you tap **Save a copy**, decrypted,
   byte for byte, to the place you pick in Android's file picker. The
   copy holds all the picked file held, such as where a photo was taken
   ([spec.md](../apps/notes/spec.md#showing-an-image-and-saving-a-copy)).
4. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on
   Notes' screen and answer the system prompt, only that app's own
   keysets, made from the recovery key Notes keeps, and only to a data
   app of the suite signed with exactly Notes' own current certificate
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)). The
   signature for the Sync app works as in Water. Its status provider
   says only whether Notes keeps the recovery key now, and the short
   name of the key its keys come from, to such an app and to the Sync
   app. Notes takes its own keys from a keeper the same way.
5. **Sealed records and streams to the Sync app**, only while **Sync
   with your server** is on ([spec.md](../apps/notes/spec.md#sync)),
   through Notes' courier provider, as in Water, and only to the Sync
   app of the suite signed with exactly Notes' own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `note` and `attachment`, deleted ones
     only in their wiped form, with titles, texts, file names, types,
     sizes and wrapped file keys, sealed with Notes' record key, which
     comes from the recovery key. A file's record also holds the length
     and the SHA-256 of its stream. In the clear beside it: its record
     ID, and the number of records in a batch. Its length is in the
     clear too: it gives away how long a note's title and text are in
     bytes, and how long a file's name and type are together
     ([threat-model.md](threat-model.md#the-sync-server), point 1).
     Then the stream of each file that is not deleted, byte for
     byte as stored, still encrypted with the file's own key, whose
     length gives away the file's size. Also Notes' sync status, as
     Water's. Never a key, the recovery key, a record or a file in the
     clear.
   - What comes in: sealed records of `note` and `attachment`, which
     Notes opens and checks as a restore does, and the streams of the
     files it lists, which it checks against their length and SHA-256
     before they move in.
   - Notes pokes the Sync app after each change of its own while sync
     is on, but not after each save while a note is open: once when the
     note closes or Notes leaves the screen, and 15 minutes after a save
     that wrote while the note stays open. It asks the Sync app for its
     `state` each time Notes comes to the front, as Water does.
   - The Sync app carries them to the user's own server
     ([Sync](#sync-appshkriusssync)).

Notes has no network permission and shows no notification. Android
backup and device transfer are off. It writes no file outside its
storage but a backup or a copy you make, shares nothing else with other
apps, puts nothing on the clipboard itself and writes no log. The title,
the text and the search field offer the usual copy and paste, so text
you copy goes to the clipboard.

### How to delete it

- In Android's Settings, open **Apps**, then **Notes**, **Storage**,
  and tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Notes does the same.
- Backup files and copies stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.
- With sync on, your notes and files stay on your server and on your
  other phones; deleted ones only as wiped deletion markers. To delete
  them everywhere: close the server from the Sync app, delete the
  server's Worker, database and bucket in the Cloudflare dashboard
  ([privacy.md](../user/privacy.md#sync-and-your-server), point 6), and clear
  Notes' storage on each phone.

## Sync (`app.shkriuss.sync`)

Sync is the only app with the network. It keeps state of this phone
only: no records, no content of any app, no key that opens data and
never the recovery words.

### On the phone

Everything is in Sync's private storage, except the device key, which
the Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The preferences file `app.shkriuss.sync` | Sync's preferences folder | The state of this phone ([spec.md](../apps/sync/spec.md#data)): where the join stands, **the server's address**, the server ID, the epoch and the server's key ID, the account revision, the limits of the server, the number of the device key and the device ID, **this phone's name**, while joining the kind of code and **the setup code**, the addresses whose setup code waits to be deleted from the Worker, the IDs of devices seen as removed and of devices this phone removed whose removal the server has not confirmed, the setting **Files on mobile data**, and for each data app its cursor and Known at the last run that served it, when it last synced, whether it has sync on, work to do or poked, and how many runs in a row left it out for one item, with the end of its wait. Times and counts of waits and problems. Never a device code, a record ID or any content of an app. | No: Sync has no backup |
| Key files, `shk-keys/` | Sync's no-backup folder | The name key, as Sync's `record` keyset, wrapped by its Background key ([crypto-design.md](crypto-design.md#the-name-key)). It opens only the names of devices. | No |
| Set-aside key files, `shk-keys-set-aside/` | Sync's no-backup folder | A copy of a keyset file that was damaged, kept before the file is written again. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | The device key `shk.device.<number>`, which signs each request and cannot be read out, and the Background key that wraps the name key ([crypto-design.md](crypto-design.md#the-device-key)). | No |
| JobScheduler's two jobs | Android's own storage of jobs | When Sync runs: a periodic job and one soon, with their conditions and whether you asked for the run. No ID, name or address. | No |

- Batches, pages and file chunks pass through Sync's memory and pipes
  only. Sync writes none of them to its storage.
- The setup code is kept from the moment it shows until the join ends
  or is cancelled ([spec.md](../apps/sync/spec.md#decided-by-the-owner),
  point 4). A join left for a day is cancelled at the next start.

### What leaves the phone, and how

| To | What | How |
|---|---|---|
| The user's own server, at the address the user typed | Every request is signed with the device key, and carries the device ID and the phone's clock in its headers. What it sends: the device's public key and its join statement from a data app, a one-time code, **this phone's name sealed** with the name key, **records sealed** by the data apps, **file chunks** as the data apps stored them, encrypted, and which files and devices it asks about. In the clear beside them: each app's name, record IDs, file IDs, numbers and sizes ([sync-protocol.md](../architecture/sync-protocol.md#what-the-server-can-still-learn)). | HTTPS only, through Android's own HTTP client, with the certificate authorities built into Android, no redirect followed, and one fixed `User-Agent`, `shkriuss-sync/1`, so that no request names the phone's model |
| A data app of the suite that keeps the recovery key, at join step 6 (Sign a device) | The server ID, **the server's address**, this phone's public key, and an older key ID when the server named one. It gets back a signed join statement, the signature, the account's public key and the name key, never the recovery words or the app's own keys. | The handover of [ADR 0041](../adr/0041-the-handover-between-apps.md), only after the user taps **Allow** and answers the system prompt, or enters the 24 words in that app. Sync asks only a data app that passes the same check |
| A data app of the suite on this phone, through its courier provider | What Sync last learned of the server: its ID, the epoch, the device ID and the key ID; with `export`, the most records and bytes a batch may hold; the server's whole answer to each batch it sent, with `exported`; pages of sealed records; file chunks | `ContentResolver.call`, with pipes. Sync calls only a data app that passes the check of [ADR 0041](../adr/0041-the-handover-between-apps.md), point 9 |
| A data app of the suite that calls Sync's courier provider | Whether this phone has joined, when a run last ended well for that app, what stops sync now, with the end of the day's wait or the clock's offset from the server's, and whether that app's files wait for a network that is not metered. While **Files on mobile data** is off, the last tells a data app, which has no network permission, whether the phone's network is metered now ([What `state` gives](../architecture/sync-protocol.md#what-state-gives)). | Sync's provider answers only a data app that passes the same check |

- Nothing goes to shkriuss.app, to Google or to anyone else. Sync
  checks versions only with the user's own server.
- **Copy** at the setup code step puts **the setup code** on Android's
  clipboard, marked sensitive, so that Android does not show it in its
  preview of what was copied. Sync takes it off again each time you come
  back to Sync, on any screen, also from an app beside it in a split
  screen, and after Android ended Sync in the meantime, and when you
  leave that step. A turn of the screen while Sync is in front leaves it
  there. Sync takes off only its own clip, which it knows by a mark on
  the clip that holds no part of the code. Until you open Sync again, the
  code stays there, unless you copy something else or Android clears
  the clipboard. A keyboard that keeps its own history of what was
  copied can keep a copy that Sync cannot reach. Sync puts nothing
  else there. The step
  that shows the setup code, the step where a device code is typed, and
  the dialog that shows a device code, block screenshots and the
  recent-apps preview.
- A data app gives Sync records only sealed, and keys never
  ([sync-protocol.md](../architecture/sync-protocol.md#the-courier-interface)).

### How to delete it

- In Sync, open **Devices**, tap this phone, then **Leave the
  server**. It removes this phone from the server and deletes its keys.
- In Android's Settings, open **Apps**, then **Sync**, **Storage**, and
  tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Sync does the same. The server keeps this phone in its
  list of devices until another device removes it.
- What is on the server goes when the user deletes the Worker, its
  database and its bucket in the Cloudflare dashboard.

## Budget (`app.shkriuss.budget`)

On Budget's screens you type entries,
categories, monthly limits and the currency of new entries. It stores
them on the phone, makes and restores backups, and syncs through the
Sync app while sync is on. It shows no notification. When it starts, it
wipes what is still deleted.

### On the phone

Everything is in Budget's private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `budget.db` | Budget's database folder | Four record tables ([spec.md](../apps/budget/spec.md#data)). `category`, one row per category: its name and whether it is for spending or income. `entry`, one row per entry: spending or income, **the amount** in minor units, its currency, the random ID of its category, its day and **its note**. `month_limit`, one row for each category and month from which a monthly limit counts: the random ID of its category, that month, **the amount** or none, and its currency. `settings`, one row per settings record: the currency that new entries and limits start in. The first change of the currency makes one, and later changes update the one in use. Two phones that each made one before they synced keep both, and the newest counts. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water: numbers, times and random IDs only. **Text: the names of categories and the notes of entries.** | `category`, `entry`, `month_limit` and `settings`: yes, deleted rows only in their wiped form. The change numbers, `change_counter` and the `sync_` tables: no |
| The preferences file `app.shkriuss.core.security` | Budget's preferences folder | Two settings of the app lock: `lock-after` (when it locks) and `block-screenshots` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Budget offers no choice about the text of notifications, so it never writes `notification-text`. Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Budget's no-backup folder | As in Water. None of them exists before the recovery key is set up ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The fetch folder, `shk-sync-fetch/` | Budget's no-backup folder | Where sync would keep a file's stream while it is fetched. Budget has no files, so it stays empty and is not made. | Not applicable |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Budget's no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Budget's no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The restore staging folder, `shk-restore/` | Budget's no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, amounts, names and notes too, so that nothing changes until the whole file is checked. Deleted when the restore ends, well or badly, and again at every start of Budget. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Budget's no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many entries it holds. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- Budget stores no files: it never asks `core/crypto` for a file key.

- **Deleted entries and categories are wiped.** A deleted entry, or a
  deleted category with its limits, keeps its content only while its
  **Undo** is open. Then its content is cleared in the database. What
  is left is the deletion marker: the random ID and the times
  ([spec.md](../apps/budget/spec.md#the-wiped-form)). A stop before the
  wipe is mended at the next start. Before a backup, Budget wipes too,
  and makes no backup if it cannot. A restore wipes what it brings.
  A limit that sync or a restore brings for a category deleted here, and
  that is older than the deletion, is deleted and wiped too: at the next
  start, before the next backup, or right after the restore. A newer one
  stays in the database, shows nowhere, and goes into backups and sync:
  its amount, its currency, its month and the random ID of the category
  ([spec.md](../apps/budget/spec.md#a-limit-of-a-deleted-category)).
- `budget.db` is opened with SQLite's `secure_delete` on, so the bytes
  a write clears are written over. After a wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead files `budget.db-wal` and `budget.db-shm` next to the
  database. They can hold rows, amounts, names and notes too, until
  SQLite writes them into `budget.db`. After a wipe, and at every
  start, Budget moves them into `budget.db` and cuts the write-ahead
  file to zero.
- What a wipe cannot reach: a backup made before it, and old blocks
  that the flash storage keeps,
  of `budget.db` and of its write-ahead file, under Android's
  file-based encryption.

Android also keeps some things for Budget, outside Budget's folders:

- A picture of Budget's screen in the recent apps, which can show
  amounts, the names of categories and notes. While the app lock is
  on, or "Hide in recent apps and block screenshots" is on, the picture
  is blank.
- The saved state of Budget's screen while it waits in the background:
  the place that is open, a part of Licences, the dialog of the form
  that is open, with the
  day in an open date picker, and how far each list is scrolled. Never
  an amount, a name, a note or a search: the shown month, the open
  category, the form and the dialogs live only while Budget runs.

The keyboard app sees what is typed into an amount, a note, the name
of a category or a search of currencies, as in any app. Budget asks it
not to learn them, so that it keeps no words of them in its own
dictionary (`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore
the request ([threat-model.md](threat-model.md#out-of-scope), point 3).

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Budget suggests the name `budget-<date>.shkbackup`, for
   example `budget-2026-12-16.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `budget`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Budget's data version, every record of `category`, `entry`,
     `month_limit` and `settings`, deleted ones too in their wiped form,
     with the names of categories, the amounts, currencies, days and
     notes of entries, and the limits, and their counts
     ([spec.md](../apps/budget/spec.md#backup-contents)).
   - Not in it: the keysets, the recovery key, the preferences file,
     change numbers.
   - Its size shows roughly how many entries and categories it holds,
     and how long their names and notes are. The date is in the
     suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Budget.

Two more things leave Budget's storage. They stay inside the phone:

3. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on
   Budget's screen and answer the system prompt, only that app's own
   keysets, made from the recovery key Budget keeps, and only to a data
   app of the suite signed with exactly Budget's own current
   certificate ([ADR 0041](../adr/0041-the-handover-between-apps.md)).
   The check of four words, and the signature for the Sync app, work as
   in Water. Its status provider says only whether Budget keeps the
   recovery key now, and the short name of the key its keys come from,
   to such an app and to the Sync app. Budget takes its own keys from a
   keeper the same way.
4. **Sealed records to the Sync app**, only while **Sync with your
   server** is on ([spec.md](../apps/budget/spec.md#sync)), through
   Budget's courier provider, as in Water, and only to the Sync app of
   the suite signed with exactly Budget's own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `category`, `entry`, `month_limit` and
     `settings`, deleted ones only in their wiped form, with the names
     of categories, and the amounts, currencies, days and notes of
     entries, sealed with Budget's record key, which comes from the
     recovery key. A deleted record waits on the phone while its
     **Undo** is open, and goes once it is wiped. In the clear beside a
     record: its record ID, and the number of records in a batch. Its
     length is in the clear too: it is the length of a category's name
     or an entry's note in bytes plus a fixed number of bytes, so it
     gives away how long each name and note is. An amount always takes
     the same 8 bytes
     ([threat-model.md](threat-model.md#the-sync-server), point 1).
     Also Budget's sync status, as Water's. Never a key, the recovery
     key or a record in the clear.
   - What comes in: sealed records of the four types, which Budget
     opens and checks as a restore does.
   - Budget pokes the Sync app after each write of its own while sync
     is on, a wipe and a restore too, and asks it for its `state` each
     time Budget comes to the front, as Water does.
   - The Sync app carries the sealed records to the user's own server
     ([Sync](#sync-appshkriusssync)).

Budget has no network permission. Android backup and device transfer
are off. It writes no file outside its storage but the backup you make,
shares nothing else with other apps, puts nothing on the clipboard
itself and writes no log. The text fields offer the usual copy and
paste, so a name or a note you copy goes to the clipboard.

### How to delete it

- In Android's Settings, open **Apps**, then **Budget**, **Storage**,
  and tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Budget does the same.
- Backup files stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.
- With sync on, your categories, entries, limits and settings stay on
  your server and on your other phones; deleted ones only as wiped
  deletion markers. To delete them everywhere: close the server from
  the Sync app, delete the server's Worker, database and bucket in the
  Cloudflare dashboard
  ([privacy.md](../user/privacy.md#sync-and-your-server), point 6), and clear
  Budget's storage on each phone.

## Meals (`app.shkriuss.meals`)

On Meals' screens you log meals, with photos from the camera or the
photo picker. It stores them as below, behind the app lock, makes and
restores backups, and syncs through the Sync app while sync is on. It
shows no notification. When it starts, it sweeps: it wipes what is still
deleted and removes the streams that no photo needs.

### On the phone

Everything is in Meals' private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `meals.db` | Meals' database folder | Two record tables ([spec.md](../apps/meals/spec.md#data)). `meal`, one row per meal: its kind, **its name**, its day, its minute of the day, **its note**, and how many times a photo of it was added, removed or brought back. `photo`, one row per photo: the random ID of its meal, its place among the new photos of the Save that added it, its size, and its file key, wrapped by the `file-key` keyset. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water ([spec.md](../apps/meals/spec.md#sync)): numbers, times, random IDs and the SHA-256 of streams only, of a damaged stream its first 8 bytes. **Text: the names and notes of meals.** | `meal` and `photo`: yes, deleted rows too, in their wiped form, except a photo whose meal is not on the phone. The change numbers, `change_counter` and the `sync_` tables: no |
| The streams of the photos, `photos/` | Meals' no-backup folder | One file per photo, named by the random ID of its record: the photo as a JPEG, **encrypted** with its own random key ([crypto-design.md](crypto-design.md#file-keys)). While a photo is made, `<id>.part`, deleted at every start. The folder is made with the first photo. | Yes, byte for byte, still encrypted: the streams of the photos that are not deleted, are on the phone and have the right length |
| The fetch folder, `shk-sync-fetch/` | Meals' no-backup folder | While sync fetches a photo: the bytes of its stream that came, still **encrypted** with the photo's own key, named by the photo's random ID. Once whole and checked, the stream moves into `photos/`; one that does not fit is deleted. The bytes of a fetch that stopped stay until it goes on, or until the photo is deleted: then they go at the next call of the Sync app, or at the next start of Meals, also while sync is off, as in Notes. | No |
| The files of the camera, `camera/<random UUID>.jpg` | Meals' no-backup folder | One for each open camera, where the camera app writes the photo it takes, **not encrypted**, through Meals' camera provider ([permissions.md](permissions.md#meals-appshkriussmeals)). Made empty by **Take a photo**, with a new name each time. Cut to zero and removed once Meals has made the stored photo from it, when the camera returns with none, when its form closes, and, if one is left, at every start and before a backup. | No |
| The preferences file `app.shkriuss.core.security` | Meals' preferences folder | Two settings of the app lock: `lock-after` (when it locks) and `block-screenshots` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Meals offers no choice about the text of notifications, so it never writes `notification-text`. Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Meals' no-backup folder | As in Notes. Before the recovery key: `file-key`, one random key that exists only on this phone, made at the first photo. With the recovery key: `record`, `backup` and `file-key`, each wrapped by a hardware key, and `file-key-old` until every photo key is sealed again ([spec.md](../apps/meals/spec.md#before-the-recovery-key-the-file-key-move)). `file-key-kept`, the same old keys, only while a damaged database is put aside, as in Notes. `recovery`, the recovery key, only if the phone keeps it ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Meals' no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Meals' no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The restore staging folder, `shk-restore/` | Meals' no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, names and notes too, and the streams of its photos, still encrypted with their own keys, so that nothing changes until the whole file is checked. A stream the restore takes moves from here into `photos/`. The rest is deleted when the restore ends, well or badly, and again at every start of Meals. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Meals' no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many meals and photos it holds and how many photos were left out. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- **Deleted meals and photos are wiped.** A deleted meal keeps its
  content and its photos only while its **Undo** is open. Then its
  kind, name, day, time and note, and the place, size and wrapped key
  of each of its photos, are cleared in the database, and the streams
  of its photos are removed. A photo
  removed in the form is wiped the same way, right after the save. What is left is the deletion marker: the
  random IDs, the times, and for a photo the random ID of its meal
  ([spec.md](../apps/meals/spec.md#the-wiped-form)). A stop before the
  wipe is mended at the next start. Before a backup, Meals wipes every
  deleted record that is not wiped yet, and makes no backup if it
  cannot, so a backup never holds deleted content.
- `meals.db` is opened with SQLite's `secure_delete` on, so the bytes a
  write clears are written over. After a wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead
  files `meals.db-wal` and `meals.db-shm` next to the database. They
  can hold rows, names and notes too, until SQLite writes them into
  `meals.db`. After a wipe, and at every start, Meals moves them into
  `meals.db` and cuts the write-ahead file to zero.
- What a wipe cannot reach: a backup made before it, and old blocks that
  the flash storage keeps, of the streams, of `meals.db` and of its
  write-ahead file, under Android's file-based encryption.
- Nothing Meals decrypts is written anywhere but into a copy the user
  saves: a photo is decoded in memory only, at the size it shows at,
  and goes when its row, its square or the photo view goes. Before a
  backup, every photo is decrypted once to check it, in memory only and
  a small piece at a time. Which photos a read found damaged stays in
  memory, by their random IDs, until Meals stops.

Android also keeps some things for Meals, outside Meals' folders:

- A picture of Meals' screen in the recent apps, which can show the
  names and notes of meals, and their photos. While the app lock is
  on, or "Hide in recent apps and block screenshots" is on, the picture
  is blank.
- The saved state of Meals' screen while it waits in the background:
  the place that is open, the open day of History, a part of Licences, the date or time
  picker of the form, the random ID of the photo whose copy is being
  saved, how far each list is scrolled, and how many forms were opened.
  While the form is open, also what it holds: the kind, **the name**, the date, the time and
  **the note** as typed and as the form opened with them, of a typed
  name and note at most the first 10,000 characters, the random
  IDs of the meal and of the photos removed in it, while it saves the
  random ID of a meal or photo that it makes, whether new photos
  were lost, and whether the photo picker is open. So Meals can open the form again as it was
  ([spec.md](../apps/meals/spec.md#the-meal-form)). A form that
  closes takes out all that it held. An address of a
  picked photo or of the place chosen for a copy only when the picker
  answers while Meals is locked: the answer waits there until the
  system prompt, and an address can hold a file name
  ([security-screens.md](../architecture/security-screens.md#pickers-and-the-share-sheet)).

The keyboard app sees what is typed into the name or the note of a
meal, as in any app. Meals asks it not to learn them
(`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

The camera app sees the photo it takes, as it would for any app. Meals
gives it read and write access to the file for that one photo only, and
takes it back when the camera returns.

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Meals suggests the name `meals-<date>.shkbackup`, for
   example `meals-2026-12-16.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `meals`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Meals' data version, every record of `meal` and `photo`,
     deleted ones too in their wiped form, with the kinds, names, days,
     times and notes of meals, and the sizes and wrapped keys of
     photos, and their counts
     ([spec.md](../apps/meals/spec.md#backup-contents)). Then the stream
     of each photo that is not deleted and is whole on the phone, byte
     for byte as stored, still encrypted with its own key.
   - Not in it: the keysets, the recovery key, the preferences file,
     change numbers, the photos of a form that is not saved yet, and
     the streams of photos that are not on the phone, are damaged or
     cannot be read.
   - Its size shows roughly how many meals and photos it holds, and how
     large the photos are. The date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Meals.
3. **A copy of a photo**, only when you tap **Save a copy** in the
   photo view, decrypted, to the place you pick in Android's "create
   document" screen, named after the meal's date and time, such as
   `meal-2026-12-16-1305-2.jpg`. The copy is the photo as Meals keeps
   it: shrunk, with no place, time or camera details
   ([spec.md](../apps/meals/spec.md#saving-a-copy)).

Two more things leave Meals' storage. They stay inside the phone:

4. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on
   Meals' screen and answer the system prompt, only that app's own
   keysets, made from the recovery key Meals keeps, and only to a data
   app of the suite signed with exactly Meals' own current certificate
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)). The check of
   four words, and the signature for the Sync app, work as in Water.
   Its status provider says only whether Meals keeps the recovery key
   now, and the short name of the key its keys come from, to such an
   app and to the Sync app. Meals takes its own keys from a keeper the
   same way.

5. **Sealed records and streams to the Sync app**, only while **Sync
   with your server** is on ([spec.md](../apps/meals/spec.md#sync)),
   through Meals' courier provider, as in Water, and only to the Sync
   app of the suite signed with exactly Meals' own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `meal` and `photo`, deleted ones only in
     their wiped form, with kinds, names, days, times, notes, sizes and
     wrapped file keys, sealed with Meals' record key, which comes from
     the recovery key. A photo's record also holds the length and the
     SHA-256 of its stream. In the clear beside it: its record ID, and
     the number of records in a batch. Its length is in the clear too:
     it gives away how long a meal's name and note are in bytes
     ([threat-model.md](threat-model.md#the-sync-server), point 1).
     Then the stream of each photo that is not deleted, byte for byte
     as stored, still encrypted with the photo's own key, whose length
     gives away the size of its JPEG. Also Meals' sync status, as
     Water's. Never a key, the recovery key, a record or a photo in the
     clear. The new photos of a form that is not saved have no record,
     and do not go.
   - What comes in: sealed records of `meal` and `photo`, which Meals
     opens and checks as a restore does, and the streams of the photos
     it lists, which it checks against their length and SHA-256 before
     they move in.
   - Meals pokes the Sync app after each write of its own while sync
     is on: a save, a delete, an **Undo**, a wipe, a restore, a sweep
     that wrote, and the end of the move of the photo keys. It asks the
     Sync app for its `state` each time Meals comes to the front, as
     Water does.
   - The Sync app carries them to the user's own server
     ([Sync](#sync-appshkriusssync)).

Meals has no network permission and shows no notification. Android
backup and device transfer are off. It writes no file outside its
storage but a backup or a copy you make, shares nothing else with other
apps, puts nothing on the clipboard itself and writes no log. The name
and the note offer the usual copy and paste, so text you copy goes to
the clipboard.

### How to delete it

- In Android's Settings, open **Apps**, then **Meals**, **Storage**,
  and tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Meals does the same.
- Backup files and copies stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.
- With sync on, your meals and photos stay on your server and on your
  other phones; deleted ones only as wiped deletion markers. To delete
  them everywhere: close the server from the Sync app, delete the
  server's Worker, database and bucket in the Cloudflare dashboard
  ([privacy.md](../user/privacy.md#sync-and-your-server), point 6), and clear
  Meals' storage on each phone.

## Calendar (`app.shkriuss.calendar`)

Calendar is in development. On its screens you type events and calendars.
It stores them on the phone, reminds you of events, makes and restores
backups, and syncs through the Sync app while sync is on. When it starts,
it wipes what is still deleted, and sets the alarms of its events.

### On the phone

Everything is in Calendar's private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `calendar.db` | Calendar's database folder | Four record tables ([spec.md](../apps/calendar/spec.md#data)). `calendar`, one row per calendar the user made: **its name**, its colour, and whether it is shown. `event`, one row per event: the random ID of its calendar, **its title, place and note**, its days and times, **the name of its time zone**, such as `Asia/Tbilisi`, its repeat, and when it reminds. `occurrence`, one row for each single date of a repeating event that was changed or deleted alone: the random ID of the event, that date and, if it was changed, **a title, place and note**, days, times, time zone and reminders of its own. `settings`, one row per settings record: whether My calendar, the public holidays and the feasts are shown. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water: numbers, times and random IDs only. **Text: the names of calendars, and the titles, places and notes of events.** | `calendar`, `event`, `occurrence` and `settings`: yes, deleted rows only in their wiped form. The change numbers, `change_counter` and the `sync_` tables: no |
| The preferences file `app.shkriuss.calendar` | Calendar's preferences folder | For each event with a reminder, and each single date that was changed, by its random ID: when it takes place and when it reminds, as these entries were written for them (`for.<id>`, made of its days, times, repeat, reminders and **the name of its time zone**), its mark (`mark.<id>`, a time), the end of its snooze (`snooze.<id>`), the time of its notification on screen (`showing.<id>`) and the day these two are about (`day.<id>`) ([spec.md](../apps/calendar/spec.md#on-this-phone-only)). IDs, times, numbers and names of time zones only. Never a title, a place or a note. An entry goes when its event is deleted, or when nothing of it is still to come and its notification is gone: if the user swiped it away, at the first start more than a day after its reminder was due. | No |
| The preferences file `app.shkriuss.core.notify` | Calendar's preferences folder | For each alarm, named by the random ID of its event or single date: the time it is set for (`registered:<id>`) and the time it last fired (`fired:<id>`). And `permission-asked`: whether Android's question for notifications was answered ([notifications.md](../architecture/notifications.md#what-goes-where)). IDs and times only. | No |
| The preferences file `app.shkriuss.core.security` | Calendar's preferences folder | Three settings of the app lock: `lock-after` (when it locks), `block-screenshots` and `notification-text` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Calendar's no-backup folder | As in Water. None of them exists before the recovery key is set up ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Calendar's no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Calendar's no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| The fetch folder, `shk-sync-fetch/` | Calendar's no-backup folder | Where sync would keep a file's stream while it is fetched. Calendar has no files, so it stays empty and is not made. | Not applicable |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The restore staging folder, `shk-restore/` | Calendar's no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, the names of calendars and the titles, places and notes of events too, so that nothing changes until the whole file is checked. Deleted when the restore ends, well or badly, and again at every start of Calendar. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Calendar's no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many events it holds. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- Calendar stores no files: it never asks `core/crypto` for a file key.
- The public holidays, the feasts and Easter are worked out on the phone
  each time. They are not stored, and nothing is fetched for them.
- **Deleted events are wiped.** A deleted event with its single dates, or
  a deleted calendar with its events, keeps its content only while its
  **Undo** is open. Then its content is cleared in the database. A single
  date that a save leaves out has no **Undo**, and is wiped in that save.
  What is left is the deletion marker: the random ID and the times
  ([spec.md](../apps/calendar/spec.md#the-wiped-form)). When one date of a
  repeating event is deleted alone, its own title, place and note are
  cleared at once. Calendar keeps them in memory while the **Undo** is
  open. The random ID of the event and that date stay stored, so that the
  date stays away. A stop before a wipe is mended at the next start.
  Before a backup, Calendar wipes too, and makes no backup if it cannot.
  A restore wipes what it brings. When a backup or another phone and this
  phone each changed the same date of an event, the older of the two is
  deleted and wiped right after the restore or the page of sync. It waits
  while an **Undo** of that date is open. An event that sync or a restore
  brings for a calendar deleted here stays and shows in My calendar, and a
  changed date whose event is deleted stays as an entry of its own
  ([spec.md](../apps/calendar/spec.md#one-occurrence-alone), point 4).
- `calendar.db` is opened with SQLite's `secure_delete` on, so the bytes
  a write clears are written over. After a wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead
  files `calendar.db-wal` and `calendar.db-shm` next to the database.
  They can hold rows, titles, places and notes too, until SQLite writes
  them into `calendar.db`. After a wipe, after a page of sync that took
  content away, and at every start, Calendar moves them into
  `calendar.db` and cuts the write-ahead file to zero.
- What a wipe cannot reach: a backup made before it, and old blocks that
  the flash storage keeps, of `calendar.db` and of its write-ahead file,
  under Android's file-based encryption.

Android also keeps some things for Calendar, outside Calendar's folders:

- The alarm of each event, or changed single date, with a reminder to
  come: its time and the random ID. No title. While Calendar cannot read
  its database, and for up to 15 minutes after, also an alarm to try
  again, `core-notify-ask-again`.
- An event's notification while it shows, with its title, its time and
  its place. If the user turned on Android's notification history, Android
  keeps the notifications of the last 24 hours there, with those words,
  also after the notification is gone or the event is deleted.
- A picture of Calendar's screen in the recent apps, which can show
  titles, places, notes and the names of calendars. While the app lock is
  on, or "Hide in recent apps and block screenshots" is on, the picture is
  blank.
- The saved state of Calendar's screen while it waits in the background:
  the place that is open, a part of Licences, the picker or list of the
  form that is open, with the date or time in an open picker, and how far
  each list is scrolled. Never a title, a place, a note, a name or a
  search: the chosen day, the open event, the form and the dialogs live
  only while Calendar runs.

The keyboard app sees what is typed into a title, a place, a note, the
name of a calendar or the search of time zones, as in any app. Calendar
asks it not to learn them, so that it keeps no words of them in its own
dictionary (`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore
the request ([threat-model.md](threat-model.md#out-of-scope), point 3).

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Calendar suggests the name `calendar-<date>.shkbackup`,
   for example `calendar-2026-12-24.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `calendar`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Calendar's data version, every record of `calendar`, `event`,
     `occurrence` and `settings`, deleted ones too in their wiped form,
     with the names of calendars, the titles, places and notes, the days,
     times, time zones, repeats and reminders of events, and their counts
     ([spec.md](../apps/calendar/spec.md#backup-contents)).
   - Not in it: the keysets, the recovery key, the preferences files,
     change numbers, a snooze, and the holidays and feasts, which Calendar
     works out.
   - Its size shows roughly how many events it holds, and how long the
     texts are. The date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Calendar.

Four more things leave Calendar's storage. They stay inside the phone:

3. **Notifications.** An event's reminder shows its title, when it takes
   place and its place: "14:00 · Room 2", with the button **Snooze 10
   min**. Never its note, and never the name of its calendar.
   - On the lock screen it is private: Android shows its words only if
     the phone's setting allows it.
   - Its words and its button reach another app only if you gave that app
     notification access. Such an app can pass them on to a watch.
     Calendar does not mark its reminders "local only", as Water does not
     ([spec.md](../apps/calendar/spec.md#open), item 7).
   - With the app lock on, a reminder shows only its hidden form: "Event
     reminders" and "The app lock hides this notification. Open the app
     to see it.", without its words and without the button. Unless **Show
     the text in notifications** is on.
   - If a reminder cannot be shown, a notice comes in its place: "Event
     reminders" and "A reminder could not be shown. Open the app to see
     it.", with no title and no button.
4. **Intents.** An alarm carries only the random ID of its event or
   single date. A tap on a reminder opens Calendar with that ID. The
   button's press goes only to Calendar's own receiver, and carries the
   ID, the button, the reminder's time and the 10 minutes. Never a title,
   a place or a note.
5. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on
   Calendar's screen and answer the system prompt, only that app's own
   keysets, made from the recovery key Calendar keeps, and only to a data
   app of the suite signed with exactly Calendar's own current certificate
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)). The check of
   four words, and the signature for the Sync app, work as in Water. Its
   status provider says only whether Calendar keeps the recovery key now,
   and the short name of the key its keys come from, to such an app and
   to the Sync app. Calendar takes its own keys from a keeper the same
   way.
6. **Sealed records to the Sync app**, only while **Sync with your
   server** is on ([spec.md](../apps/calendar/spec.md#sync)), through
   Calendar's courier provider, as in Water, and only to the Sync app of
   the suite signed with exactly Calendar's own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `calendar`, `event`, `occurrence` and
     `settings`, deleted ones only in their wiped form, with the names of
     calendars, the titles, places and notes, and the days, times, time
     zones, repeats and reminders of events, sealed with Calendar's record
     key, which comes from the recovery key. A deleted record waits on the
     phone while its **Undo** is open, and goes once it is wiped. A single
     date that was deleted alone goes at once, with no words. In the clear
     beside a record: its record ID, and the number of records in a batch.
     Its length is in the clear too. That of an event or of a changed date
     gives away how long its title, its place, its note and the name of
     its time zone are together, in bytes, and that of a calendar how long
     its name is
     ([threat-model.md](threat-model.md#the-sync-server), point 1). Also
     Calendar's sync status, as Water's. Never a key, the recovery key or
     a record in the clear. Never what only this phone knows, such as a
     snooze, and never a holiday or a feast.
   - What comes in: sealed records of the four types, which Calendar opens
     and checks as a restore does. Reminders of events that came from
     another phone show here too.
   - Calendar pokes the Sync app after each write of its own while sync is
     on, a wipe and a restore too, and asks it for its `state` each time
     Calendar comes to the front, as Water does. A reminder and **Snooze 10
     min** poke nothing.
   - The Sync app carries the sealed records to the user's own server
     ([Sync](#sync-appshkriusssync)).

Calendar has no network permission. It neither reads nor writes Android's
own calendar.

### How to delete it

- In Android's Settings, open **Apps**, then **Calendar**, **Storage**,
  and tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Calendar does the same.
- Backup files stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.
- With sync on, your calendars, events, single dates and settings stay on
  your server and on your other phones; deleted ones only as wiped
  deletion markers. To delete them everywhere: close the server from the
  Sync app, delete the server's Worker, database and bucket in the
  Cloudflare dashboard
  ([privacy.md](../user/privacy.md#sync-and-your-server), point 6), and
  clear Calendar's storage on each phone.

## Trades (`app.shkriuss.trades`)

Trades is in development. On its screens you type trades, their buys and
sells, and the currency of new trades. It stores them on the phone, makes
and restores backups, and syncs through the Sync app while sync is on. It
shows no notification. When it starts, it wipes what is still deleted.

### On the phone

Everything is in Trades' private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `trades.db` | Trades' database folder | Three record tables ([spec.md](../apps/trades/spec.md#data)). `trade`, one row per trade: **its asset**, such as "AAPL", its currency, **why you opened it and what you learned**, and how often its buys and sells changed. `fill`, one row per buy or sell: the random ID of its trade, whether it is a buy or a sell, **its day and time, its quantity, its price and its fee**. `settings`, one row per settings record: the currency that new trades start in. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water: numbers, times and random IDs only. **Text: the names of assets, and the reasons and lessons.** A result is not stored: Trades works it out each time. | `trade`, `fill` and `settings`: yes, deleted rows only in their wiped form. The change numbers, `change_counter` and the `sync_` tables: no |
| The preferences file `app.shkriuss.core.security` | Trades' preferences folder | Two settings of the app lock: `lock-after` (when it locks) and `block-screenshots` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Trades shows no notifications, so it never writes `notification-text`. Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Trades' no-backup folder | As in Water. None of them exists before the recovery key is set up ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The fetch folder, `shk-sync-fetch/` | Trades' no-backup folder | Where sync would keep a file's stream while it is fetched. Trades has no files, so it stays empty and is not made. | Not applicable |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Trades' no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Trades' no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The restore staging folder, `shk-restore/` | Trades' no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, assets, reasons, lessons, quantities and prices too, so that nothing changes until the whole file is checked. Deleted when the restore ends, well or badly, and again at every start of Trades. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Trades' no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many trades it holds. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- Trades stores no files: it never asks `core/crypto` for a file key.
- **Deleted trades are wiped.** A deleted trade with its buys and sells,
  or a deleted buy or sell, keeps its content only while its **Undo** is
  open. Then its content is cleared in the database. What is left is the
  deletion marker: the random ID and the times, and of a buy or sell also
  the random ID of its trade
  ([spec.md](../apps/trades/spec.md#the-wiped-form)). A stop before a wipe
  is mended at the next start. Before a backup, Trades wipes too, and
  makes no backup if it cannot. A restore wipes what it brings. A buy or
  sell that sync or a restore brings for a trade deleted here, and that
  is older than the deletion, is deleted and wiped too: with sync at
  once, or right after the restore. A newer one stays in the database,
  shows nowhere, and goes into backups and sync
  ([spec.md](../apps/trades/spec.md#what-syncs), point 5).
- `trades.db` is opened with SQLite's `secure_delete` on, so the bytes a
  write clears are written over. After a wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead
  files `trades.db-wal` and `trades.db-shm` next to the database. They can
  hold rows and texts too, until SQLite writes them into `trades.db`.
  After a wipe, after a page of sync that took content away, and at every
  start, Trades moves them into `trades.db` and cuts the write-ahead file
  to zero.
- What a wipe cannot reach: a backup made before it, and old blocks that
  the flash storage keeps, of `trades.db` and of its write-ahead file,
  under Android's file-based encryption.

Android also keeps some things for Trades, outside Trades' folders:

- A picture of Trades' screen in the recent apps, which can show the
  names of assets, amounts, reasons and lessons. While the app lock is
  on, or "Hide in recent apps and block screenshots" is on, the picture
  is blank.
- The saved state of Trades' screen while it waits in the background:
  the place that is open, a part of Licences, the random ID of the open
  trade, the date or time picker of the form, with the day or the time in
  it, and how far each list is scrolled. While a form is open, also what it holds: **the
  asset, the currency, the reason, the lesson, the quantity, the price,
  the fee**, the side, the date and the time, as typed and as the form
  opened with them, of a typed text at most the first 10,000 characters,
  and the random IDs of the trade and of the buy or sell. So Trades can
  open the form again as it was
  ([spec.md](../apps/trades/spec.md#on-this-phone-only)). A form that
  closes takes all of it out. Never a search of currencies: the currency
  dialog lives only while Trades runs.

The keyboard app sees what is typed into a form or into the search of
currencies, as in any app. Trades asks it not to learn it
(`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Trades suggests the name `trades-<date>.shkbackup`, for
   example `trades-2026-12-24.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `trades`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Trades' data version, every record of `trade`, `fill` and
     `settings`, deleted ones too in their wiped form, with the assets,
     the currencies, the reasons and lessons, and the days, times,
     quantities, prices and fees of the buys and sells, and their counts
     ([spec.md](../apps/trades/spec.md#backup-contents)).
   - Not in it: the keysets, the recovery key, the preferences file,
     change numbers, results.
   - Its size shows roughly how many trades, buys and sells it holds, and
     how long the texts are. The date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Trades.

Two more things leave Trades' storage. They stay inside the phone:

3. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on Trades'
   screen and answer the system prompt, only that app's own keysets, made
   from the recovery key Trades keeps, and only to a data app of the
   suite signed with exactly Trades' own current certificate
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)). The check of
   four words, and the signature for the Sync app, work as in Water. Its
   status provider says only whether Trades keeps the recovery key now,
   and the short name of the key its keys come from, to such an app and
   to the Sync app. Trades takes its own keys from a keeper the same way.
4. **Sealed records to the Sync app**, only while **Sync with your
   server** is on ([spec.md](../apps/trades/spec.md#sync)), through
   Trades' courier provider, as in Water, and only to the Sync app of the
   suite signed with exactly Trades' own current certificate
   ([permissions.md](permissions.md#apps-that-use-coresync-client)).
   - What goes: each record of `trade`, `fill` and `settings`, deleted
     ones only in their wiped form, with the assets, the currencies, the
     reasons and lessons, and the days, times, quantities, prices and
     fees of the buys and sells, sealed with Trades' record key, which
     comes from the recovery key. A deleted record waits on the phone
     while its **Undo** is open, and goes once it is wiped. In the clear
     beside a record: its record ID, and the number of records in a
     batch. Its length is in the clear too. That of a trade gives away
     how long its asset, reason and lesson are together, in bytes. Every
     buy and sell has the same length, and 8 bytes more once it is
     deleted
     ([threat-model.md](threat-model.md#the-sync-server), point 1). Also
     Trades' sync status, as Water's. Never a key, the recovery key or a
     record in the clear.
   - What comes in: sealed records of the three types, which Trades opens
     and checks as a restore does.
   - Trades pokes the Sync app after each write of its own while sync is
     on, a wipe and a restore too, and asks it for its `state` each time
     Trades comes to the front, as Water does.
   - The Sync app carries the sealed records to the user's own server
     ([Sync](#sync-appshkriusssync)).

Trades has no network permission, and never looks up a price. It puts
nothing on the clipboard itself and writes no log. Its text fields allow
the usual copy and paste, so a text you copy goes to the clipboard.

### How to delete it

- In Android's Settings, open **Apps**, then **Trades**, **Storage**, and
  tap **Clear storage**. Everything above goes, the keys too. Uninstalling
  Trades does the same.
- Backup files stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.
- With sync on, your trades, their buys and sells and the settings stay
  on your server and on your other phones; deleted ones only as wiped
  deletion markers. To delete them everywhere: close the server from the
  Sync app, delete the server's Worker, database and bucket in the
  Cloudflare dashboard
  ([privacy.md](../user/privacy.md#sync-and-your-server), point 6), and
  clear Trades' storage on each phone.

## Shelf (`app.shkriuss.shelf`)

Shelf is in development. On its screens you type places and items, and
add photos. It stores them on the phone, and makes and restores backups.
It does not sync yet. When it starts, it sweeps: it wipes what is still
deleted and removes the streams that no photo needs.

### On the phone

Everything is in Shelf's private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `shelf.db` | Shelf's database folder | Three record tables ([spec.md](../apps/shelf/spec.md#data)). `place`, one row per place: **its name**. `item`, one row per item: **its name**, the random ID of its place, **the exact spot in it**, how many there are, **its note**, and how many times a photo of it was added, removed or brought back. `photo`, one row per photo: the random ID of its item, its place among the new photos of the Save that added it, its size, and its file key, wrapped by the `file-key` keyset. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water: numbers, times and random IDs only. **Text: the names of places, and the names, spots and notes of items.** | `place`, `item` and `photo`: yes, deleted rows only in their wiped form, except a photo whose item is not on the phone. The change numbers, `change_counter` and the `sync_` tables: no |
| The streams of the photos, `photos/` | Shelf's no-backup folder | As in Meals: one file per photo, named by the random ID of its record, **encrypted** with its own random key ([crypto-design.md](crypto-design.md#file-keys)). While a photo is made, `<id>.part`, deleted at every start. The folder is made with the first photo. | Yes, byte for byte, still encrypted: the streams of the photos that are not deleted and are whole on the phone |
| The files of the camera, `camera/<random UUID>.jpg` | Shelf's no-backup folder | One for each open camera, where the camera app writes the photo it takes, **not encrypted**, through Shelf's camera provider ([permissions.md](permissions.md#shelf-appshkriussshelf)). Made empty when the camera is to start, with a new name each time. Cut to zero and removed once Shelf has made the stored photo from it, when the camera returns with none, when its form closes, and, if one is left, at every start and before a backup. | No |
| The preferences file `app.shkriuss.core.security` | Shelf's preferences folder | Two settings of the app lock: `lock-after` (when it locks) and `block-screenshots` ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Shelf shows no notifications, so it never writes `notification-text`. Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Shelf's no-backup folder | As in Meals. Before the recovery key: `file-key`, one random key that exists only on this phone, made at the first photo. With the recovery key: `record`, `backup` and `file-key`, each wrapped by a hardware key, and `file-key-old` until every photo key is sealed again. `file-key-kept`, the same old keys, only while a damaged database is put aside. `recovery`, the recovery key, only if the phone keeps it ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Shelf's no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Shelf's no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that was damaged, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The restore staging folder, `shk-restore/` | Shelf's no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, names, spots and notes too, and the streams of its photos, still encrypted with their own keys, so that nothing changes until the whole file is checked. A stream that the restore takes moves from here into `photos/`. The rest is deleted when the restore ends, well or badly, and again at every start of Shelf. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Shelf's no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many items and photos it holds and how many photos were left out. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- **Deleted items, photos and places are wiped.** A deleted item with its
  photos, or a deleted place, keeps its content only while its **Undo** is
  open. Then the names, the place and spot, the number, the note, and the
  place, size and wrapped key of each photo are cleared in the database,
  and the streams of the photos are removed. A photo removed in the form
  is wiped the same way, right after the save. What is left is the
  deletion marker: the random ID and the times, and of a photo also the
  random ID of its item ([spec.md](../apps/shelf/spec.md#the-wiped-form)).
  A stop before a wipe is mended at the next start. Before a backup, Shelf
  wipes too, and makes no backup if it cannot, so a backup never holds
  deleted content. A restore wipes what it brings. A photo that a restore
  brings for an item deleted here, and that is older than the deletion, is
  deleted and wiped too, right after the restore. A newer one stays, shows
  nowhere, and goes into backups
  ([spec.md](../apps/shelf/spec.md#deleting-and-the-wipe)).
- `shelf.db` is opened with SQLite's `secure_delete` on, so the bytes a
  write clears are written over. After a wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead files `shelf.db-wal` and `shelf.db-shm` next to the
  database. They can hold rows and texts too, until SQLite writes them
  into `shelf.db`. After a wipe, and at every start, Shelf moves them into
  `shelf.db` and cuts the write-ahead file to zero.
- What a wipe cannot reach: a backup made before it, and old blocks that
  the flash storage keeps, of the streams, of `shelf.db` and of its
  write-ahead file, under Android's file-based encryption.

To show a photo, Shelf decrypts it in memory only. Before a backup, every
photo is decrypted once to check it, in memory only and a small piece at a
time. A decrypted photo is never written to storage, but as a copy that you
ask for. Which photos a read found damaged stays in memory, by their random
IDs, until Shelf stops. A search stays in memory too.

Android also keeps some things for Shelf, outside Shelf's folders:

- A picture of Shelf's screen in the recent apps, which can show the names
  of items and places, spots, notes and photos. While the app lock is on,
  or "Hide in recent apps and block screenshots" is on, the picture is
  blank.
- The saved state of Shelf's screen while it waits in the background: the
  place that is open in the navigation, a part of Licences, the random ID
  of the open place, whether the dialog "Place" of the form is open, the
  random ID of the photo whose copy is being saved, how far each list is
  scrolled, and how many forms were opened.
  While the form is open, also what it holds: **the name, the spot, the
  number and the note** as typed and as the form opened with them, of a
  typed text at most the first 10,000 characters, the random IDs of the
  item, of its place and of the photos removed in it, while it saves the
  random ID of an item or photo that it makes, whether new photos were
  lost, whether the photo picker is open, and the address of the file of
  an open camera, whose name is random. So Shelf can open the form
  again as it was ([spec.md](../apps/shelf/spec.md#stopped-between-two-writes)).
  A form that closes takes all of it out. Never a search, and never the
  name typed into the dialog of a place: they live only while Shelf runs.
  An address of a picked photo or of the place chosen for a copy only when
  the picker answers while Shelf is locked, as in
  [Meals](#meals-appshkriussmeals).

The keyboard app sees what is typed into a form, a place's name or the
search, as in any app. Shelf asks it not to learn them
(`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

The camera app sees the photo it takes, as it would for any app. Shelf
gives it read and write access to the file for that one photo only, and
takes it back when the camera returns.

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Shelf suggests the name `shelf-<date>.shkbackup`, for
   example `shelf-2026-12-24.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `shelf`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Shelf's data version, every record of `place`, `item` and
     `photo`, deleted ones too in their wiped form, with the names of
     places, the names, places, spots, numbers and notes of items, and
     the sizes and wrapped keys of photos, and their counts
     ([spec.md](../apps/shelf/spec.md#backup-contents)). Then the stream
     of each photo that is not deleted and is whole on the phone, byte
     for byte as stored, still encrypted with its own key.
   - Not in it: the keysets, the recovery key, the preferences file,
     change numbers, the photos of a form that is not saved yet, and the
     streams of photos that are not on the phone, are damaged or cannot
     be read.
   - Its size shows roughly how many items and photos it holds, and how
     large the photos are. The date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Shelf.
3. **A copy of a photo**, only when you tap **Save a copy** in the photo
   view, decrypted, to the place you pick in Android's "create document"
   screen, named after the item, such as `shelf-Folding chair-2.jpg`: the
   storage app you pick sees **the start of the item's name**. The copy is
   the photo as Shelf keeps it: shrunk, with no place, time or camera
   details ([spec.md](../apps/shelf/spec.md#photos)).

One more thing leaves Shelf's storage. It stays inside the phone:

4. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on Shelf's
   screen and answer the system prompt, only that app's own keysets, made
   from the recovery key Shelf keeps, and only to a data app of the suite
   signed with exactly Shelf's own current certificate
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)). The check of
   four words, and the signature for the Sync app, work as in Water. Its
   status provider says only whether Shelf keeps the recovery key now, and
   the short name of the key its keys come from, to such an app and to the
   Sync app. Shelf takes its own keys from a keeper the same way.

Shelf does not sync yet: its courier provider answers no call
([permissions.md](permissions.md#shelf-appshkriussshelf)). It puts nothing
on the clipboard itself and writes no log. Its text fields allow the usual
copy and paste, so a text you copy goes to the clipboard.

### How to delete it

- In Android's Settings, open **Apps**, then **Shelf**, **Storage**, and
  tap **Clear storage**. Everything above goes, the keys too. Uninstalling
  Shelf does the same.
- Backup files and copies of photos stay where you put them. Delete them
  there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.

## Repairs (`app.shkriuss.repairs`)

Repairs is in development. On its screens you type things and their
repairs and services, with photos from the camera or the photo picker,
and it reminds you of the next ones. It stores them as below, behind the
app lock, and makes and restores backups. It does not sync yet. When it
starts, it sweeps: it wipes what is still deleted and removes the streams
that no photo needs. Then it sets the alarms of its entries.

### On the phone

Everything is in Repairs' private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `repairs.db` | Repairs' database folder | Three record tables ([spec.md](../apps/repairs/spec.md#data)). `thing`, one row per thing: **its name**. `entry`, one row per repair or service: the random ID of its thing, whether it is a repair or a service, **what was done**, the day, **what it cost** and in which currency, **its note**, the day and time of the next one, and how many times a photo of it was added, removed or brought back. `photo`, one row per photo: the random ID of its entry, its place among the new photos of the Save that added it, its size, and its file key, wrapped by the `file-key` keyset. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. The seven `sync_` tables hold the state of sync on this phone, as in Water: numbers, times and random IDs only. **Text: the names of things, and the words and notes of entries.** A total is not stored: Repairs adds it up each time. | `thing`, `entry` and `photo`: yes, deleted rows only in their wiped form, but no photo whose entry is not on the phone. The change numbers, `change_counter` and the `sync_` tables: no |
| The streams of the photos, `photos/` | Repairs' no-backup folder | As in Meals: one file per photo, named by the random ID of its record, **encrypted** with its own random key ([crypto-design.md](crypto-design.md#file-keys)). While a photo is made, `<id>.part`, deleted at every start. The folder is made with the first photo. | Yes, byte for byte, still encrypted: the streams of the photos that are not deleted and are whole on the phone |
| The files of the camera, `camera/<random UUID>.jpg` | Repairs' no-backup folder | One for each open camera, where the camera app writes the photo it takes, **not encrypted**, through Repairs' camera provider ([permissions.md](permissions.md#repairs-appshkriussrepairs)). Made empty by **Take a photo**, with a new name each time. Cut to zero and removed once Repairs has made the stored photo from it, when the camera returns with none, when its form closes, and, if one is left, at every start and before a backup. | No |
| The preferences file `app.shkriuss.repairs` | Repairs' preferences folder | For each entry with a next one, by its random ID: the day and time of the next one as one number (`for.<id>`), its mark (`mark.<id>`, up to which minute its reminder is dealt with), the end of **Remind me tomorrow** (`snooze.<id>`) and the time of its notification on screen (`showing.<id>`) ([spec.md](../apps/repairs/spec.md#on-this-phone-only)). IDs, times and numbers only. Never a name, a word or a note. They go when the entry is deleted or has no next one any more. | No |
| The preferences file `app.shkriuss.core.notify` | Repairs' preferences folder | For each alarm, named by the random ID of its entry: the time it is set for (`registered:<id>`) and the time it last fired (`fired:<id>`). And `permission-asked`: whether Android's question for notifications was answered ([notifications.md](../architecture/notifications.md#what-goes-where)). IDs and times only. | No |
| The preferences file `app.shkriuss.core.security` | Repairs' preferences folder | Three settings of the app lock: `lock-after` (when it locks), `block-screenshots`, and `notification-text`, whether a reminder shows its text while the app lock is on ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Whether the app lock is on is not a setting in this file. It is which hardware key wraps the `file-key` keyset. | No |
| Key files, `shk-keys/` | Repairs' no-backup folder | As in Meals. Before the recovery key: `file-key`, one random key that exists only on this phone, made at the first photo. With the recovery key: `record`, `backup` and `file-key`, each wrapped by a hardware key, and `file-key-old` until every photo key is sealed again. `file-key-kept`, the same old keys, only while a damaged database is put aside. `recovery`, the recovery key, only if the phone keeps it ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Repairs' no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Repairs' no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that could not be read, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |
| The restore staging folder, `shk-restore/` | Repairs' no-backup folder | Only while a restore runs: the records of the backup, **not encrypted**, names, words, costs and notes too, and the streams of its photos, still encrypted with their own keys, so that nothing changes until the whole file is checked. A stream the restore takes moves from here into `photos/`. The rest is deleted when the restore ends, well or badly, and again at every start of Repairs. It is an ordinary delete ([backup-format.md](../architecture/backup-format.md#staging)). | Not applicable |
| The mark of the last backup or restore, the file `shk-backup-mark` | Repairs' no-backup folder | One line, not encrypted, from the moment a backup or a restore begins until you close the dialog that says how it ended: which of the two it was, how far it came, and of a backup how many entries and photos it holds and how many photos were left out. It names no file and no place, and holds nothing of a record. The next start says by it what you were not told ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)). | No |

- **Deleted things, entries and photos are wiped.** A deleted entry with
  its photos, or a deleted thing with its entries and their photos, keeps
  its content only while its **Undo** is open. Then the names, the words,
  the day, the cost, the note, the next one and the ID of the thing, and
  the place, size and wrapped key of each photo are cleared in the
  database, and the streams of the photos are removed. A photo removed in
  the form is wiped the same way, right after the save. What is left is
  the deletion marker: the random ID and the times, and of a photo also
  the random ID of its entry
  ([spec.md](../apps/repairs/spec.md#the-wiped-form)). A stop before a
  wipe is mended at the next start. Before a backup, Repairs wipes too, and
  makes no backup if it cannot, so a backup never holds deleted content. A
  restore wipes what it brings.
- `repairs.db` is opened with SQLite's `secure_delete` on, so the bytes a
  write clears are written over. After a wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead files `repairs.db-wal` and `repairs.db-shm` next to the
  database. They can hold rows and texts too, until SQLite writes them
  into `repairs.db`. After a wipe, and at every start, Repairs moves them
  into `repairs.db` and cuts the write-ahead file to zero.
- What a wipe cannot reach: a backup made before it, and old blocks that
  the flash storage keeps, of the streams, of `repairs.db` and of its
  write-ahead file, under Android's file-based encryption.
- Nothing Repairs decrypts is written anywhere but into a copy the user
  saves: a photo is decoded in memory only, at the size it shows at, and
  goes when its row, its square or the photo view goes. Before a backup,
  every photo is decrypted once to check it, in memory only and a small
  piece at a time. Which photos a read found damaged stays in memory, by
  their random IDs, until Repairs stops.

Android also keeps some things for Repairs, outside Repairs' folders:

- The alarm of each entry whose next one is to come: its time and the
  random ID. No word of the entry. While Repairs cannot read its
  database, and for up to 15 minutes after, also an alarm to try again,
  `core-notify-ask-again`.
- A reminder's notification while it shows, with what was done, the name
  of the thing and when the next one is due. If the user turned on
  Android's notification history, Android keeps the notifications of the
  last 24 hours there, with those words, also after the notification is
  gone or the entry is deleted.
- A picture of Repairs' screen in the recent apps, which can show the
  names of things, what was done, costs, notes and photos. While the app
  lock is on, or "Hide in recent apps and block screenshots" is on, the
  picture is blank.
- The saved state of Repairs' screen while it waits in the background:
  the place that is open, a part of Licences, the random ID of the open
  thing, the dialog of the form that is open, with the day or the time in
  it, the random ID of the photo whose copy is being saved, the address of
  the capture file while the camera is open, how many forms were opened,
  and how far each list is scrolled. While the form is open, also what
  it holds: **what was done**, the kind, the random ID of the thing, the
  date, **the cost** and its currency, **the note** and the day and time of
  the next one, as typed and as the form opened with them, of a typed
  text at most the first 10,000 characters, the random IDs of the entry,
  of the one that **Log it** takes over from, with its next one, and of
  the photos removed in it, while it saves the random ID of the entry
  that it makes, whether new photos were lost, and whether the photo
  picker is open. So Repairs can open the form again as it was
  ([spec.md](../apps/repairs/spec.md#the-entry-form)). A form that
  closes takes all of it out. Never the name in the thing dialog or a
  search of currencies: those two live only while Repairs runs. An
  address of a picked photo or of the place chosen for a copy only when
  the picker answers while Repairs is locked: the answer waits there
  until the system prompt, and an address can hold a file name
  ([security-screens.md](../architecture/security-screens.md#pickers-and-the-share-sheet)).

The keyboard app sees what is typed into a field, as in any app. Repairs
asks it not to learn the name of a thing, what was done, the cost, the
note or the search of currencies (`IME_FLAG_NO_PERSONALIZED_LEARNING`). A
keyboard can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

The camera app sees the photo it takes, as it would for any app. Repairs
gives it read and write access to the file for that one photo only, and
takes it back when the camera returns.

### What leaves the phone, and how

1. **A backup file**, only when you make one, to the place you pick in
   Android's file picker. That place can be a USB stick or a cloud
   storage app. Repairs suggests the name `repairs-<date>.shkbackup`, for
   example `repairs-2026-12-24.shkbackup`.
   - In the clear, at its start: that it is a backup of the suite, its
     format version, the app name `repairs`, and the short name (key ID)
     of the recovery key it needs
     ([backup-format.md](../architecture/backup-format.md)).
   - Encrypted with the backup key of the recovery key: when it was
     made, Repairs' data version, every record of `thing`, `entry` and
     `photo`, deleted ones too in their wiped form, with the names, the
     words, the days, the costs, the notes and the next ones, and the
     sizes and wrapped keys of photos, and their counts
     ([spec.md](../apps/repairs/spec.md#backup-contents)). Then the stream
     of each photo that is not deleted and is whole on the phone, byte for
     byte as stored, still encrypted with its own key.
   - Not in it: the keysets, the recovery key, the preferences files, so
     no **Remind me tomorrow**, change numbers, totals, the photos of a
     form that is not saved yet, and the streams of photos that are not on
     the phone, are damaged or cannot be read.
   - Its size shows roughly how many entries and photos it holds, and how
     large the photos are. The date is in the suggested name.
2. **A restore** reads one file that you pick. It writes nothing outside
   Repairs.
3. **A copy of a photo**, only when you tap **Save a copy** in the photo
   view, decrypted, to the place you pick in Android's "create document"
   screen, named after the entry's date, such as `repair-2026-12-24-2.jpg`.
   That place can be a USB stick or a cloud storage app. The copy is the
   photo as Repairs keeps it: shrunk, with no place, time or camera details
   ([spec.md](../apps/repairs/spec.md#photos)).

Three more things leave Repairs' storage. They stay inside the phone:

4. **Keys to another app of the suite on the phone**, through the
   handover between apps, as in Water: only when you allow it on Repairs'
   screen and answer the system prompt, only that app's own keysets, made
   from the recovery key Repairs keeps, and only to a data app of the
   suite signed with exactly Repairs' own current certificate
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)). The check of
   four words, and the signature for the Sync app, work as in Water. Its
   status provider says only whether Repairs keeps the recovery key now,
   and the short name of the key its keys come from, to such an app and
   to the Sync app. Repairs takes its own keys from a keeper the same way.
5. **Notifications.** A reminder shows what was done, the name of its
   thing and when the next one is due: "Oil change" and "Car · Due
   today", with the button **Remind me tomorrow**. Never the cost, the
   note or a photo.
   - On the lock screen it is private: Android shows its words only if
     the phone's setting allows it.
   - Its words and its button reach another app only if you gave that app
     notification access. Such an app can pass them on to a watch.
     Repairs does not mark its reminders "local only", as Water does not.
   - With the app lock on, a reminder shows only its hidden form: "Next
     repairs and services" and "The app lock hides this notification.
     Open the app to see it.", without its words and without the button.
     Unless **Show the text in notifications** is on.
   - If a reminder cannot be shown, a notice comes in its place: "Next
     repairs and services" and "A reminder could not be shown. Open the
     app to see it.", with no word of the entry and no button.
6. **Intents.** An alarm carries only the random ID of its entry. A tap
   on a reminder opens Repairs with that ID. The button's press goes only
   to Repairs' own receiver, and carries the ID, the button, the
   reminder's time and the number of days, 1. Never a name, a word or a
   note.

Repairs does not sync yet: its courier provider answers no call
([permissions.md](permissions.md#repairs-appshkriussrepairs)). It puts
nothing on the clipboard itself and writes no log. Its text fields offer
the usual copy and paste, so a text you copy goes to the clipboard.

### How to delete it

- In Android's Settings, open **Apps**, then **Repairs**, **Storage**,
  and tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Repairs does the same.
- Backup files and copies stay where you put them. Delete them there.
- Only your recovery key opens those backups: the 24 words, or an app
  that holds its keys on a phone.

## Drive (`app.shkriuss.drive`)

Drive is in development. On its screens you add files and make folders.
It stores them on the phone. It makes no backup yet, does not sync and
shows no notification. When it starts, it sweeps: it removes the streams
that no file needs. Then it erases what was in the trash for 30 days.

### On the phone

Everything is in Drive's private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `drive.db` | Drive's database folder | Two record tables ([spec.md](../apps/drive/spec.md#data)). `folder`, one row per folder: **its name**, the random ID of the folder it is in, and when it was moved to the trash. `file`, one row per file: **its name**, the random ID of its folder, its type, its size, when the original last changed, when it was moved to the trash, and its file key, wrapped by the `file-key` keyset. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. **The names of files and folders are not encrypted by the app**, only by Android (owner's decision). | Not yet |
| The streams of the files, `files/` | Drive's no-backup folder | One file per stored file, named by the random ID of its record, **encrypted** with its own random key ([crypto-design.md](crypto-design.md#file-keys)). Its length says how large the file is. While a file is added, `<id>.part`, deleted at every start. The folder is made with the first file. | Not yet |
| The preferences file `app.shkriuss.drive` | Drive's preferences folder | The order of the lists, when Drive last looked at the trash and from when it may erase by age, whether the dialog about originals was shown, and how many files Drive was asked to add and has not told the end of ([spec.md](../apps/drive/spec.md#on-this-phone-only)). Numbers and times only. Never a name. | No |
| The preferences file `app.shkriuss.core.security` | Drive's preferences folder | The settings of the app lock, as in Water ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Drive has no screen that changes them yet. | No |
| Key files, `shk-keys/` | Drive's no-backup folder | As in Meals. Before the recovery key: `file-key`, one random key that exists only on this phone, made at the first file. Drive has no screen for the recovery key yet, so none of the others exists ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Drive's no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Drive's no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that could not be read, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |

- **What you delete goes to the trash first.** It stays there for 30 days
  with its name and its content, then Drive erases it. You can erase it
  before that ([spec.md](../apps/drive/spec.md#the-trash)).
- **Erased files and folders are wiped.** In one step the names, the
  folder, the type, the size, the times and the wrapped keys are cleared
  in the database. Then the streams are removed. Erasing a folder erases
  everything in it. What is left is the deletion marker: the random ID and
  the record's times
  ([spec.md](../apps/drive/spec.md#the-wiped-form)). A stream that a stop
  left is removed at the next start.
- `drive.db` is opened with SQLite's `secure_delete` on, so the bytes a
  write clears are written over. After an erase, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead files `drive.db-wal` and `drive.db-shm` next to the
  database. They can hold rows and names too, until SQLite writes them
  into `drive.db`. After an erase, after files were added, and at every
  start, Drive moves them into `drive.db` and cuts the write-ahead file to
  zero.
- What a wipe cannot reach: old blocks that the flash storage keeps, of
  the streams, of `drive.db` and of its write-ahead file, under Android's
  file-based encryption.
- While a file is added, Drive holds a small piece of it in memory, and
  the names of the files that wait. Nothing of it is written anywhere but
  into the stream, encrypted.

Drive decrypts a file only to save a copy, a small piece at a time, and to
show a text of at most 1 MB, which it holds whole. Both are in memory only.
A text is dropped when its file closes, when Drive leaves the screen and
when it locks, which also closes the file. Which files were added
and which were not and why, and which files were found damaged while they
were read, stay in memory until Drive stops. So do a search and a name that
is typed.

Android also keeps some things for Drive, outside Drive's folders:

- A picture of Drive's screen in the recent apps, which can show the names
  of files and folders, sizes and days, and a part of an open text. While
  the app lock is on, the picture is blank.
- The saved state of Drive's screen while it waits in the background:
  the place that is open in the navigation, a part of Licences, the
  random IDs of the open folder and of the open file, whether the dialog
  "Sort by" or the one about originals is open, how far each list and an
  open text are scrolled, for a folder by its random ID, where the
  cursor is in a name that is typed, whether it was still the old name
  when its dialog opened, the random ID of the folder for which the file
  picker is open, and the random ID and the size of the file whose copy
  is being saved. Never a name, and never a search. The addresses of
  picked files or of the place chosen for a copy only when the picker
  answers while Drive is locked, as in [Meals](#meals-appshkriussmeals).

The keyboard app sees what is typed into the search and into a name, as in
any app. Drive asks it not to learn them
(`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore the request
([threat-model.md](threat-model.md#out-of-scope), point 3).

### What leaves the phone, and how

**A copy of a file**, only when you tap **Save a copy**, decrypted, to the
place you pick in Android's "create document" screen. The storage app you
pick sees **the name of the file**, its type and its content. The copy is
the file as you added it, byte for byte, with everything it holds, such as
the place in a photo.

Nothing else. Drive makes no backup yet and does not sync. It has no
courier provider, and the handover between apps gives nothing, since Drive
keeps no recovery key
([permissions.md](permissions.md#drive-appshkriussdrive)). It puts nothing
on the clipboard itself and writes no log. Its text fields allow the usual
copy and paste, so a text you copy goes to the clipboard.

### How to delete it

- In Android's Settings, open **Apps**, then **Drive**, **Storage**, and
  tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Drive does the same.
- The originals of the files that you added stay where they were.
- Copies that you saved stay where you put them. Delete them there.

## Photos (`app.shkriuss.photos`)

Photos is in development. On its screens you add photos and videos and put
them into albums. It stores them on the phone. It makes no backup yet,
does not sync and shows no notification. When it starts, it sweeps: it
removes the streams that no photo needs. Then it erases what was in the
trash for 30 days.

### On the phone

Everything is in Photos' private storage, except the keys that the
Android Keystore holds.

| What | Where | What it holds | In a backup |
|---|---|---|---|
| The database `photos.db` | Photos' database folder | Three record tables ([spec.md](../apps/photos/spec.md#data)). `photo`, one row per photo or video: **its file name**, its type, its size, **the clock time when it was taken** and where that time comes from, when it was moved to the trash, and its file key, wrapped by the `file-key` keyset. `album`, one row per album: **its name**. `album_photo`, one row for each photo in an album: the two random IDs. Each row also has its random ID, its times and its deletion marker. The table `change_counter` holds one number. **The file names, the times and the names of the albums are not encrypted by the app**, only by Android (owner's decision). **The place, the camera and the other details of a photo are in no column** ([ADR 0057](../adr/0057-what-photos-keeps-of-a-photo.md)). | Not yet |
| The streams of the photos, `files/` | Photos' no-backup folder | One file per photo or video, named by the random ID of its record, **encrypted** with its own random key ([crypto-design.md](crypto-design.md#file-keys)). It holds the original byte for byte, with the place and the camera if they were in it. Its length says how large the photo is. While a photo is added, `<id>.part`, deleted at every start. The folder is made with the first photo. | Not yet |
| The thumbnails, `thumbnails/` | Photos' no-backup folder | One small picture for each photo and video that gives one, named by the random ID of its record: the middle square, at most 360 by 360 pixels, **encrypted** with a random key of its own, which lies in front of it, wrapped by the `file-key` keyset ([crypto-design.md](crypto-design.md#where-keys-are-stored)). It holds no time, no place and no camera. While one is written, `<id>.part`, deleted at every start. | No |
| The preferences file `app.shkriuss.photos` | Photos' preferences folder | When Photos last looked at the trash and from when it may erase by age, whether the dialog about originals was shown, how many photos it was asked to add and has not told the end of, and, for a picture that is being decoded or was when Photos ended, its random ID and how often that began and did not end ([spec.md](../apps/photos/spec.md#on-this-phone-only)). Such a line goes once the picture was decoded, or at the next start after the photo was erased. Numbers and times only. Never a name. | No |
| The preferences file `app.shkriuss.core.security` | Photos' preferences folder | The settings of the app lock, as in Water ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)). Photos has no screen that changes them yet. | No |
| Key files, `shk-keys/` | Photos' no-backup folder | As in Meals. Before the recovery key: `file-key`, one random key that exists only on this phone, made at the first photo. Photos has no screen for the recovery key yet, so none of the others exists ([crypto-design.md](crypto-design.md#where-keys-are-stored)). | No |
| The note of the recovery key, the file `shk-keys-recovery-key-id` | Photos' no-backup folder | The short name of the recovery key, 4 bytes, not encrypted. It is not secret and opens nothing. The app writes it when it gets its keys, and asks for the same 24 words by it if key files go missing ([crypto-design.md](crypto-design.md#unfinished-or-a-new-app)). | No |
| Set-aside key files, `shk-keys-set-aside/` | Photos' no-backup folder | A copy of a keyset file, kept before the file is written again or removed: one that could not be read, the `record` or `backup` that a start over replaces, or a kept recovery key that was of no use. Still wrapped. | No |
| Hardware keys | The Android Keystore, in StrongBox where the phone has it | As in Water ([crypto-design.md](crypto-design.md#hardware-keys)). | No |

- **What you delete goes to the trash first.** It stays there for 30 days
  with its name, its time and its content, then Photos erases it. You can
  erase it before that ([spec.md](../apps/photos/spec.md#the-trash)).
  An album is deleted at once. Its photos stay.
- **Erased photos and deleted albums are wiped.** In one step the names,
  the type, the size, the times and the wrapped keys are cleared in the
  database, and the entries that say which photo was in which album. Then
  the streams and the thumbnails are removed. What is left is the deletion
  marker: the random ID and the record's times
  ([spec.md](../apps/photos/spec.md#the-wiped-form)). A stream or a
  thumbnail that a stop left is removed at the next start. After **Start
  empty**, which puts a damaged database aside with the streams, the next
  start removes every thumbnail.
- `photos.db` is opened with SQLite's `secure_delete` on, so the bytes a
  write clears are written over. After each wipe, SQLite also
  [writes the whole file anew](#the-database-file-after-a-wipe), so that
  no old copy of a cleared row stays in it. Android's SQLite keeps the
  write-ahead files `photos.db-wal` and `photos.db-shm` next to the
  database. They can hold rows and names too, until SQLite writes them
  into `photos.db`. After an erase, after an album was deleted, after
  photos were taken out of an album and the **Undo** of that ended, after
  photos were added, and at every start, Photos moves them into
  `photos.db` and cuts the write-ahead file to zero.
- What a wipe cannot reach: old blocks that the flash storage keeps, of
  the streams, of the thumbnails, of `photos.db` and of its write-ahead
  file, under Android's file-based encryption.
- While a photo is added, Photos holds a small piece of it in memory, and
  the names of the photos that wait. To find the time in a picture, and to
  make its thumbnail, it can hold up to 100 MB of it, which then are
  dropped. Only a picture that is made to keep its reader busy for hours
  can stay in memory until Photos ends
  ([ADR 0062](../adr/0062-androidx-exifinterface-reads-the-time-in-a-picture.md),
  point 4). Nothing of it is written anywhere but into the stream and the
  thumbnail, both encrypted.
- To find the time of a video or of a HEIC or AVIF picture, and to make
  its thumbnail, Android's own media process gets pieces of it or all of
  it from Photos, decrypted
  ([large-files.md](../architecture/large-files.md#showing-a-file-without-writing-it-out)).
- To find an exact copy, Photos opens the photos of the same size that it
  has and compares the bytes in memory. It keeps no hash of a photo.
- Nothing about a photo is written to the phone's log: no name, no time,
  no place.

Photos shows no photo in full yet: only its thumbnail is decrypted for the
screen, in memory. Which photos were added and which were not and why stays
in memory until Photos stops.

Android also keeps some things for Photos, outside Photos' folders:

- A picture of Photos' screen in the recent apps, which can show
  **thumbnails of your photos**, their days and **the names of your
  albums**. While the app lock is on, the picture is blank.
- The saved state of Photos' screen while it waits in the background: the
  place that is open in the navigation, which album is open, by its random
  ID, a part of Licences, how far the timeline, the albums and the trash
  are scrolled, whether
  the file picker, the dialog about originals or **Go to a date** is open,
  the day that is chosen there, the random ID of the album that the picked
  photos go into, and whether the name in an open dialog was still the old
  one. While the trash shows, also the random IDs of the photos in sight
  there. Never a name. The addresses of picked photos only when the picker
  answers while Photos is locked, as in
  [Meals](#meals-appshkriussmeals).

The keyboard app sees what is typed into the name of an album, as in any
app. Photos asks it not to keep the text in its own dictionary
(`IME_FLAG_NO_PERSONALIZED_LEARNING`). A keyboard can ignore the request
([Water](#water-appshkriusswater)).

### What leaves the phone, and how

Nothing. Photos makes no backup yet and does not sync, and no screen of it
saves a copy of a photo yet. It puts nothing on the clipboard. It has no courier provider, and the handover
between apps gives nothing, since Photos keeps no recovery key
([permissions.md](permissions.md#photos-appshkriussphotos)).

### How to delete it

- In Android's Settings, open **Apps**, then **Photos**, **Storage**, and
  tap **Clear storage**. Everything above goes, the keys too.
  Uninstalling Photos does the same.
- The originals of the photos that you added stay where they were.
