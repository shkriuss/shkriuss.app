# Threat model

What the suite protects, against whom, what stops each attacker and what
does not. It ends with the OWASP MASVS controls and every open question.

- Sources: section 10 of the [plan](../plan/PLAN.md#10-security-and-privacy),
  [crypto-design.md](crypto-design.md), and the decision records in
  [docs/adr](../adr/README.md).
- This page adds no decision of its own. It says what other pages
  decided, and where. The owner's decisions on this page are under
  [The owner's decisions](#the-owners-decisions). Where
  nothing is decided, it says **Open**. Every open point is listed at
  the [end](#open-questions).
- What exists today: Catalog, Water, Reminders, Tasks, Notes, Budget,
  Meals, Calendar, Trades, Shelf, Repairs, Drive, Photos, and the core
  modules
  ([modules.md](../architecture/modules.md)).
  Water is the first data app, Reminders the second, Tasks the third,
  Notes the fourth, Budget the fifth, Meals the sixth, Calendar the
  seventh, Trades the eighth, Shelf the ninth, Repairs the tenth, Drive
  the eleventh and Photos the twelfth. Drive and Photos are not released
  yet. Both have their data, their logic and their screens, but no backup
  yet. Neither syncs in its first version.
  Calendar, Trades, Shelf and Repairs are not released yet. They have
  their data, their logic, their screens and their backups, Calendar and
  Repairs also their reminders. Calendar and Trades also sync, the other
  two not yet.
  The sync server is built, in `backend/`, and so is what each
  data app does for sync, in `core/sync-client`, with the courier
  provider of each data app. The Sync app is built, with its screens,
  and released. Water, Reminders, Tasks, Notes, Budget and Meals sync,
  each with the courier provider: Water, Reminders, Tasks and Notes from
  1.1.0, Budget and Meals from their first releases. The handover
  between apps is built. What each app stores is in the
  [data inventory](data-inventory.md).

## At a glance

| Attacker | What stops it | What does not |
|---|---|---|
| [A lost or stolen phone](#a-lost-or-stolen-phone) | Android's file-based encryption, keys in the phone's hardware, the optional app lock | All of it rests on the screen lock. Notification text on the lock screen while the app lock is off, or while "Show the text in notifications" is on. |
| [Other apps on the phone](#other-apps-on-the-phone) | The app sandbox, nothing exported but the launcher, the two parts of the handover and the courier providers, which check the caller first, and Sync's job service, which only Android can bind, keys per app, other apps' windows hidden over the security screens | A malicious keyboard or accessibility service (out of scope) |
| [A network attacker](#a-network-attacker) | Data apps have no network permission. Everything synced is sealed. | Traffic analysis (out of scope). Someone with a false certificate for the sync server sees what the server sees. |
| [A compromised or curious sync server](#a-compromised-or-curious-sync-server) | It holds only ciphertext. A changed blob does not open. | Sizes, counts, timing, the key ID and which apps sync. It can hold records back, or show an older state. In one rare race in Notes, a change of order makes a file go. |
| [Malicious dependencies or CI actions](#malicious-dependencies-or-ci-actions) | Dependency verification, pinned GitHub actions, secrets in one step, reproducible builds, Dependabot alerts for the libraries that ship | Trust on first use. A harmful release signed by its real publisher. Known vulnerabilities in the build tools and test libraries. |
| [Takeover of GitHub, Cloudflare or the domain](#takeover-of-github-cloudflare-or-the-domain) | The owner's approval, a second factor on the owner's accounts, narrow tokens, the registrar lock and DNSSEC, the fingerprint in more than one place | A takeover of the owner's GitHub account can sign a release with the suite key. |
| [Unsafe changes by an AI agent](#unsafe-changes-by-an-ai-agent) | Write access only, the owner's review, owner-only build checks | For most code, the owner's review is the only gate. |

[Out of scope](#out-of-scope): a compromised operating system, an
unlocked phone in an attacker's hands, a malicious keyboard or
accessibility service, coercion, and traffic analysis of sync timing and
sizes.

## What is protected

Section 10 of the plan names five things.

### Records and files

1. **Records**, such as reminders, notes and amounts, are rows in each
   app's Room database. Android's file-based encryption protects them.
   The app adds no encryption of its own
   ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)).
2. **Files and attachments** are encrypted. Each file content has its own
   random key. The key is stored, wrapped, in the file's row
   ([crypto-design.md](crypto-design.md#file-keys)).
3. **Backups** are one encrypted stream under the app's `backup` key
   ([ADR 0008](../adr/0008-backup-file-format.md)).
4. **Synced data** will be sealed records and the same encrypted file
   streams ([ADR 0009](../adr/0009-sync-protocol-and-server.md)).
5. Data about the data also counts: the text of notifications, the times
   of reminders, and how large things are.

### The recovery key

1. 32 random bytes, shown as 24 words. It is the account. Every key for
   backup and sync derives from it
   ([ADR 0007](../adr/0007-recovery-key-instead-of-passwords.md)).
2. The paper copy is the backup. An app may keep a copy on the phone,
   wrapped by its Recovery guard, which needs the system prompt for every
   single use ([crypto-design.md](crypto-design.md#the-recovery-key)).
3. The key is never in a log, a notification, a backup file, Android's
   own backup, a sealed record or the clipboard
   ([crypto-design.md](crypto-design.md#screens-that-show-or-take-the-words)).

#### What the 24 words open

1. Whoever has the words and a backup file can open that backup, of any
   app of the suite: every record and every file in it.
2. Whoever has the words and the data on the sync server can open all of
   it, of every app.
3. There is no password on top of the words
   ([ADR 0007](../adr/0007-recovery-key-instead-of-passwords.md)).
   Nothing else is asked.
4. The words alone open nothing on a locked phone. They are not the
   phone's screen lock.
5. A new recovery key cannot take back what the old one could already
   open ([crypto-design.md](crypto-design.md#a-new-recovery-key)).
6. The words alone do not add a device to the sync server. A new
   device also needs a one-time code: from a device that is in, or
   saved in the user's own Cloudflare dashboard
   ([sync-protocol.md](../architecture/sync-protocol.md#joining)).

So the paper is worth as much as all the data. The user guide says the
same: "Whoever has the words can read your backups and your synced data"
([recovery-key.md](../user/recovery-key.md#what-it-is)).

### Device keys

1. Each installed app has its own hardware keys in the Android Keystore,
   in StrongBox where the phone has it: the Background key, the Unlocked
   key, the Lock key and the Recovery guard
   ([crypto-design.md](crypto-design.md#hardware-keys)). They cannot be
   read out, not even by the app.
2. They wrap the app's keysets, which are stored as files in the app's
   no-backup folder ([crypto-design.md](crypto-design.md#where-keys-are-stored)).
3. For sync, each device gets a signing key that cannot leave it, in
   the Sync app ([crypto-design.md](crypto-design.md#sync-keys)).
   `core/crypto` makes it, and the Sync app signs each request with it
   (`android/feature/sync`).

### The signing key

1. One key signs every app of the suite: RSA 4096, `CN=shkriuss.app`
   ([ADR 0013](../adr/0013-signing-key-custody-and-rotation.md)).
2. Android installs an update only if it is signed with the same key. So
   an APK signed with this key installs as an update over any app of the
   suite.
3. It is kept as three secrets in the GitHub `release` environment. Only
   the Sign job of the release workflow reads them, after the owner
   approves.
4. An encrypted copy is in the owner's private `signing-ceremony`
   repository, and the owner keeps two more copies outside GitHub
   (ADR 0013, point 10).
5. How the key is rotated to a new one is in
   [ADR 0037](../adr/0037-signing-key-rotation.md). What to do if it is
   stolen is in [ADR 0038](../adr/0038-a-stolen-signing-key.md). What
   the rehearsal of restoring and rotating it with throwaway keys
   showed, and how to check that the real backup and its copies open,
   are in
   [signing-key-rehearsal.md](../development/signing-key-rehearsal.md#what-the-rehearsal-showed).

### The release pipeline

1. The workflows that build, check, sign and publish
   ([ADR 0014](../adr/0014-release-flow-and-reproducible-builds.md),
   [release.md](../development/release.md),
   [ci.md](../development/ci.md)).
2. The repository rules that guard `main` and tags
   ([working-with-claude.md](../development/working-with-claude.md#rules-that-enforce-this)).
3. The fingerprint in [fingerprints.md](fingerprints.md). The release
   checks every APK against it, and users compare their apps with it.
4. The hub site, which shows the fingerprint
   ([ADR 0023](../adr/0023-hub-site-hosting-and-deploy.md)).
5. The files that pin every download of the build
   ([ADR 0020](../adr/0020-dependency-verification.md)).

## What the design trusts

The promises on this page hold only while these hold.

1. **Android and GrapheneOS.** The app sandbox, file-based encryption,
   the Keystore and the system prompt work as Android's reference says
   ([crypto-design.md](crypto-design.md#assumptions), assumption 11).
2. **The phone's key hardware.** StrongBox or the trusted execution
   environment keeps keys inside. A phone with a software-only Keystore
   is allowed, and its security screen says so
   ([crypto-design.md](crypto-design.md#strongbox-and-other-hardware)).
3. **Tink**, the only cryptography library
   ([crypto-design.md](crypto-design.md#the-library)).
4. **The phone's screen lock.** File-based encryption and the system
   prompt rest on it. The prompt takes the PIN, pattern or password as
   well as a fingerprint
   ([ADR 0031](../adr/0031-use-biometric-for-the-system-prompt.md)).
5. **The user's paper copy** of the 24 words.
6. **GitHub.** It hosts the code, runs the workflows on its own runners,
   makes the actions they use, and keeps the secrets. The JDK and the
   Android SDK come from its runner image
   ([ADR 0014](../adr/0014-release-flow-and-reproducible-builds.md)).
7. **The owner**, who reviews every pull request and approves every
   release.

## Attackers

The seven attackers of plan section 10. For each: what stops it, what
does not, and what is Open.

### A lost or stolen phone

Someone has the phone, and it is locked. An unlocked phone in an
attacker's hands is [out of scope](#out-of-scope).

What stops it:

1. Android's file-based encryption. Each app keeps everything in
   credential-encrypted storage. After a restart, no part of an app runs
   until the first unlock
   ([ADR 0010](../adr/0010-exact-alarms-and-reminder-storage.md),
   [crypto-design.md](crypto-design.md#where-keys-are-stored), point 3).
2. Hardware keys. Every keyset is wrapped by a key inside the Keystore,
   in StrongBox where the phone has it.
3. The Unlocked key refuses to work while the phone is locked. It wraps
   `backup`, `file-key` while the app lock is off, and the old file keys
   that are kept for a damaged database.
4. With the app lock on, every file key needs the system prompt. The one
   exception: files from before the recovery key that were put aside with
   a damaged database ([The app lock](#the-app-lock)).
5. A kept recovery key always needs the system prompt, with the app lock
   on or off.
6. Android's own backup and device transfer are off. crypto-design.md
   asks this of every app ("Where keys are stored", point 1). Catalog,
   Water, Reminders, Tasks, Notes, Budget, Meals, Calendar, Trades, Shelf,
   Repairs, Drive and Photos turn both off.

What does not:

1. All of it rests on the screen lock. A thief who knows or guesses the
   PIN, pattern or password has an unlocked phone, and the system prompt
   takes the same PIN.
2. With the app lock off, a notification's text shows on the lock screen
   if the phone's Android setting allows it
   ([reminders.md](../user/reminders.md#allow-notifications)). With the
   app lock on, the text is hidden, unless the user turns on "Show the
   text in notifications": then the same Android setting decides
   ([notifications.md](../architecture/notifications.md#while-the-app-lock-is-on)).
3. A phone with a software-only Keystore has no hardware to keep the
   keys in.
4. On a phone that was unlocked once since it started, Android holds the
   keys of its file-based encryption. Someone who can break Android then
   can read the rows. A compromised operating system is
   [out of scope](#out-of-scope).
5. Deleted content. A deleted record stays in the database as its
   deletion marker, with its content
   ([data.md](../architecture/data.md#writing-records)). Notes wipes the
   content of a deleted note and its files once the note's **Undo** has
   ended: the text, the file names and the wrapped keys are cleared, the
   streams are removed, and the write-ahead file is cut to zero
   ([ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md)).
   Before a backup, Notes wipes every deleted record first, and makes no
   backup if it cannot, so its backups never hold deleted content.
   Budget wipes the same way the content of a deleted entry, or of a
   deleted category and its limits, once the **Undo** has ended, and
   cuts the write-ahead file to zero
   ([its spec](../apps/budget/spec.md#deleting-and-the-wipe)). A limit
   that another phone set or changed after the deletion of its category
   is newer, so it stays, with its amount
   ([its spec](../apps/budget/spec.md#a-limit-of-a-deleted-category)). Before a
   backup, Budget too wipes every deleted record first, and makes no
   backup if it cannot. Meals wipes the same way the content of a
   deleted meal and its photos once the **Undo** has ended, and of a
   photo removed in the form right after the save: the name, the note
   and the wrapped keys are cleared, the streams are removed, and the
   write-ahead file is cut to zero
   ([its spec](../apps/meals/spec.md#deleting-and-the-wipe)). Before a
   backup, Meals too wipes every deleted record first, and makes no
   backup if it cannot. Calendar wipes the same way the content of a
   deleted event or calendar once the **Undo** has ended: the name, the
   titles, the places and the notes, the days and the times. The words of
   one date that is deleted alone are cleared at once
   ([its spec](../apps/calendar/spec.md#deleting-and-the-wipe)). Before a
   backup, Calendar too wipes every deleted record first, and makes no
   backup if it cannot. Trades
   wipes the same way the content of a deleted trade, or of a deleted buy
   or sell, once the **Undo** has ended: the asset, the currency and the
   two texts, the days and times, the quantities, prices and fees
   ([its spec](../apps/trades/spec.md#deleting-and-the-wipe)). Before a
   backup, Trades too wipes every deleted record first, and makes no
   backup if it cannot. Shelf
   wipes the same way the content of a deleted item and its photos, or of
   a deleted place, once the **Undo** has ended, and of a photo removed in
   the form right after the save: the names, the spot, the number, the
   note and the wrapped keys are cleared, and the streams are removed
   ([its spec](../apps/shelf/spec.md#deleting-and-the-wipe)). Before a
   backup, Shelf too wipes every deleted record first, and makes no
   backup if it cannot. Repairs
   wipes the same way the content of a deleted entry and its photos, or of
   a deleted thing with its entries and their photos, once the **Undo**
   has ended, and of a photo removed in the form right after the save: the
   names, the words, the days and times, the cost, the note and the
   wrapped keys are cleared, and the streams are removed
   ([its spec](../apps/repairs/spec.md#deleting-and-the-wipe)). Before a
   backup, Repairs too wipes every deleted record first, and makes no
   backup if it cannot. Drive moves what is deleted to a trash, where it
   stays as it was for 30 days, or until the user erases it. Erasing wipes
   in the same way, in the step that deletes: the names, the folders, the
   types, sizes and times and the wrapped keys are cleared, and the streams
   are removed ([its spec](../apps/drive/spec.md#the-trash)). Photos does
   the same with photos and videos, and with their thumbnails. A deleted
   album is wiped at once, and its photos stay
   ([its spec](../apps/photos/spec.md#the-trash)).
   After a wipe, SQLite writes the database file anew, so that no old copy
   of a wiped row stays in it. In rare cases it cannot, such as for a file
   larger than 100 MB, and then the old copy can stay
   ([data-inventory.md](data-inventory.md#the-database-file-after-a-wipe)).
   What a wipe cannot reach: a backup made before it, a damaged database
   that **Start empty** put aside, and old blocks that the flash storage
   keeps, under Android's file-based encryption. An old block that held a
   wrapped key could still be opened with the app's `file-key`. The
   damaged database holds the records in the clear until the user
   deletes it in Settings
   ([ADR 0051](../adr/0051-a-damaged-database-is-kept.md)). Water,
   Reminders and Tasks do not wipe.

### Other apps on the phone

A harmful app is installed next to the suite.

What stops it:

1. The app sandbox. Another app cannot read the suite's private storage.
2. Each app has its own hardware keys, and its own keys derived from the
   recovery key. One app cannot compute the keys of another
   ([crypto-design.md](crypto-design.md#deriving-keys)).
3. Nothing is exported except each app's launcher screen, the two
   parts of the handover between apps, the courier provider of a data
   app (today Water, Reminders, Tasks, Notes, Budget, Meals, Calendar
   and Trades, and Shelf and Repairs, whose providers answer nothing until
   they sync)
   and, in the
   Sync app, its courier provider and its job service. Any app may reach the two parts of the
   handover and the courier providers, but each checks the caller first
   and gives a refused caller nothing (point 8). Sync's job
   service asks for `BIND_JOB_SERVICE`, which only Android holds. The
   alarm receivers and the other security screens are not
   exported. The screen-off
   receiver is registered as not exported. A tap on a notification opens
   only the same app, through an explicit, immutable intent
   ([permissions.md](permissions.md)).
   - Reminders' launcher screen reads one thing from the intent that
     starts it: the identifier, which a tap on a reminder sets to the
     reminder's random ID. Another app can start the screen with any
     identifier. Then Reminders opens the form of the reminder with that
     ID, behind its app lock, or Upcoming. The other app cannot see the
     screen. A reminder's ID, a random UUID, reaches another app only if
     that app has notification access: it is the key of the
     notification ([permissions.md](permissions.md#reminders-appshkriussreminders)).
   - Tasks' launcher screen reads the identifier in the same way: a tap
     on a reminder sets it to the task's random ID. Another app can
     start the screen with any identifier. Then Tasks opens the task's
     list with its form, behind its app lock, or Today. The other app
     cannot see the screen
     ([permissions.md](permissions.md#tasks-appshkriusstasks)).
   - Calendar's launcher screen reads the identifier in the same way: a
     tap on a reminder sets it to the random ID of its event or changed
     date. Another app can start the screen with any identifier. Then
     Calendar opens Month with the sheet of that event, behind its app
     lock, or Month alone. The other app cannot see the screen
     ([permissions.md](permissions.md#calendar-appshkriusscalendar)).
   - Repairs' launcher screen reads the identifier in the same way: a tap
     on a reminder sets it to the entry's random ID. Another app can
     start the screen with any identifier. Then Repairs opens the entry's
     thing with the form of the entry, behind its app lock, or Things. The
     other app cannot see the screen, and nothing else that it sends along
     is read
     ([permissions.md](permissions.md#repairs-appshkriussrepairs)).
   - One exception, in Catalog only: the receiver of
     `androidx.profileinstaller` is exported to callers with
     `android.permission.DUMP`, which only the system and the developer
     shell hold. Water, Reminders, Tasks, Notes, Budget, Meals, Calendar,
     Trades, Shelf, Repairs, Drive, Photos and Sync remove it
     (owner's decision).
     Open, for the next change to Catalog: remove it there too
     ([permissions.md](permissions.md#catalog-appshkriusscatalog)).
4. There are four content providers of our own:
   - The status provider of the handover, in each data app. It answers
     one call, whether the app keeps the recovery key now and the short
     name of the key its keys come from, and only to a caller that
     passes the keeper's check, or to the Sync app (point 8).
   - The courier provider of a data app that syncs, from
     `core/sync-client`. It answers only the Sync app of the same build
     kind, signed now with exactly the app's certificate, as Android
     names the calling package. Before that check it reads nothing of
     the call. It gives sealed records and the app's sync status, and
     takes sealed records, which it checks as if a hostile server had
     handed them over, because one may have
     ([What a data app answers](../architecture/sync-protocol.md#what-a-data-app-answers),
     point 7). A caller that took Sync's place would need the suite's
     signing key ("What does not", point 5).
   - Sync's courier provider. It answers two calls, and only to a data
     app of the suite that passes the check of
     [No permission of our own](../architecture/sync-protocol.md#no-permission-of-our-own),
     point 4. `poke` marks that app for a run soon. `state` gives what
     Sync knows of that app and of the server, in the layout of
     [What `state` gives](../architecture/sync-protocol.md#what-state-gives).
     Before the check it reads nothing of the call. After it, only the
     call's name and its version.

   - Meals' camera provider, authority `app.shkriuss.meals.camera`. It
     is not exported: only the camera app that **Take a photo** starts
     reaches it, through Android's grant of that one address for that
     one start, which Meals revokes when the camera returns. It opens
     only the capture file of a camera, only while that run of Meals
     waits for that camera, and only to write, or to read and write. It
     answers no query and makes no file
     ([permissions.md](permissions.md#meals-appshkriussmeals)). The
     camera app could write anything into that file: Meals reads it as
     any picked photo, through Android's image decoder, with the same
     limits
     ([spec.md](../apps/meals/spec.md#making-the-stored-photo)). Shelf
     and Repairs have the same provider, authorities
     `app.shkriuss.shelf.camera` and `app.shkriuss.repairs.camera`.

   The status provider and Sync's courier provider hold no data. None
   of the first three opens a file for another app, and none of the
   four answers a query. No provider shares a stored file: there is no
   `FileProvider` and no deep link.
5. Files enter and leave only through the system pickers. A photo may
   also come from the system camera, through the app's camera provider
   (Meals, Shelf and Repairs). No app of the suite has a storage permission
   ([permissions.md](permissions.md#rules)).
6. The screens that show or take the words block screenshots, screen
   recording and the recent-apps picture. They turn off autofill and
   keyboard learning, and never use the clipboard
   ([security-screens.md](../architecture/security-screens.md#what-protects-the-words)).
7. The screens of `core/security` hide other apps' windows while they
   show. So does every screen of an app while the app is locked. A tap
   under another app's window does nothing on those eight screens. Only
   accessibility services that declare themselves accessibility tools
   can read them or act on them
   ([security-screens.md](../architecture/security-screens.md#overlays-and-accessibility-services)).
8. Apps of the suite share keys and data only with apps signed with the
   suite key: through the handover between apps
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)) and the
   courier interface of sync
   ([ADR 0005](../adr/0005-no-network-permission-in-data-apps.md)),
   built on both sides, in the Sync app and in Water, Reminders, Tasks,
   Notes, Budget, Meals, Calendar and Trades.
   The handover:
   - The suite defines no permission for it. Its screen and its status
     provider are exported to every app
     ([permissions.md](permissions.md#the-handover-between-apps)).
   - Each checks the caller itself, first, before it reads anything else
     or shows anything: a data app of the suite, of the same build kind,
     with exactly one signer whose certificate is the same as its own
     current one. Not the lineage, so an app on an old signing key fails.
     This check is the only gate.
   - One exception: the Sync app, `app.shkriuss.sync`, of the same build
     kind and signed in the same way, passes for the status provider and
     for the mode "Sign a device", and for nothing else. No other app may
     ask in that mode
     ([crypto-design.md](crypto-design.md#the-handover-format-version-2)).
   - A refused caller gets a cancelled result that says `REFUSED`, and
     no screen: the screen closes at once. The status provider gives it
     no answer.
   - The keeper takes the asking app's name only from Android, never
     from the request. So an app can only ever get its own keys.
   - The keys come only after the user allows it on the keeper's screen
     and answers the system prompt of the Recovery guard. The screen
     hides other apps' windows and drops a tap under them.
   - A signed join for the Sync app comes only after the user allows it
     on that screen, which names the server: in a keeper after the system
     prompt, in an app that does not keep the key after all 24 words of
     that app's own key. Sync gets the statement, its signature, the
     account public key and the name key, which seals only the names of
     devices. Never a key that opens data, and never the words.
   - The asking app checks the keeper in the same way before and after,
     so an app that took a keeper's name on a phone without that keeper
     cannot plant keys it knows.
   - Every way an app could try to get keys, and how each fails, is in
     [ADR 0041](../adr/0041-the-handover-between-apps.md), section
     "Every way another app could try to get keys".

What does not:

1. A malicious keyboard or accessibility service. It sees what the user
   types and what the screen shows. It is [out of scope](#out-of-scope).
   A harmful service can falsely claim to be an accessibility tool, and
   then reads the security screens too.
2. An app that the user gives notification access reads the text of
   every notification, unless the app lock hides it. It also gets the
   buttons of a reminder. Such an app can pass them on to a watch, for
   example a watch's companion app. A reminder's text and buttons reach
   another app only this way.
   - Such an app can press a button without the phone's unlock. Android
     asks for the unlock only in its own notification list. The app's
     receiver does not check the phone's lock: a check there would not
     stop an app with notification access, which can wait for the
     unlock. Water's buttons add one drink or put the reminder off.
     Reminders' buttons mark the reminder done or snooze it for 10
     minutes. Tasks' buttons mark the task done, or move a task that
     repeats to its next date, or snooze its reminder for 10 minutes.
     Calendar's button snoozes the reminder for 10 minutes, and Repairs'
     puts it off to the next day. None does anything else.
   - A button that such an app kept from an older reminder keeps the
     time of that reminder, and the app refuses it.
   - A button that such an app kept does nothing while the app lock
     hides the text, or once its notification is gone: swiped away, or
     removed by the app or by Android.

   A reminder of Reminders or of Tasks shows its title, which is the
   user's own text. So does one of Repairs, with the name of the thing.
   With the app lock on, a reminder shows its hidden form, without
   Water's amounts, the title, the name of a thing or the time and place
   of an event, and without buttons, unless "Show the text in
   notifications" is on. Marking a reminder
   "local only" would not change what an app with notification access
   gets. It only asks apps that pass notifications to a watch not to
   pass that one. Water, Reminders, Tasks, Calendar and Repairs do not
   mark their reminders so. Whether they should, or offer a setting, is Open
   ([Water's spec](../apps/water/spec.md#open), item 9;
   [Reminders' spec](../apps/reminders/spec.md#open), item 1;
   [Tasks' spec](../apps/tasks/spec.md#open), item 3;
   [Calendar's spec](../apps/calendar/spec.md#open), item 7;
   [Repairs' spec](../apps/repairs/spec.md#open), item 7).
3. An app that the user lets record the screen captures every screen
   except the word screens, unless the user turns on "Hide in recent apps
   and block screenshots"
   ([app-lock.md](../user/app-lock.md#recent-apps-and-screenshots)).
4. A preview build makes the same keys as its app from the same words.
   The owner accepted this. Testers must never type real words into a
   preview ([crypto-design.md](crypto-design.md#the-owners-decisions)).
5. The handover trusts every data app signed with the suite's current
   key, and the courier interface trusts the suite key too.
   Whoever has that key can build an app that passes them
   ([The owner's GitHub account](#the-owners-github-account)). With the
   handover, such an app could ask a keeper for the keys of the app
   name it takes; the user would still have to allow it and answer the
   prompt.
6. An app that draws over other apps can still draw over the other
   screens of the apps, which show records, not keys. An accepted
   deviation ([PLATFORM-3](#platform)).
7. A malicious library inside an app of the suite can ask a keeper for
   that app's own keys, which it can reach anyway once the app is set
   up. It needs the user to allow it and answer the prompt.
8. Any app can start the handover screen or call the status provider,
   as often as it likes. Each time the keeper runs its check, and the
   screen closes at once and shows nothing. Nothing keeps an app from
   trying.

Open:

- The courier interface between two apps, where the emulator tests
  stop: a caller with a signing lineage, a preview beside a real app,
  Catalog, an app that is no app of the suite, and a data app signed
  otherwise that calls Sync's own provider. The tests run on AOSP, not
  on GrapheneOS
  ([emulator-tests.md](../development/emulator-tests.md#open)).

### A network attacker

Someone watches or changes traffic on its way.

What stops it:

1. Data apps have no network permission
   ([ADR 0005](../adr/0005-no-network-permission-in-data-apps.md)). The
   APK rules check fails the build of an app that asks for a permission
   it is not allowed. Today only Water, Reminders, Tasks, Notes, Budget,
   Meals, Calendar, Trades, Shelf and Repairs are allowed any: the same
   five each for the first three, Calendar and Repairs, the two of
   `core/security` for Notes, Budget, Meals, Trades and Shelf, none of
   them a network permission
   ([permissions.md](permissions.md#rules)). The check also fails an app
   with a shared user ID, through which it would have the permissions of
   another app. So a data app sends nothing.
2. Only the Sync app will talk to the network. It will move only sealed
   records and encrypted files, which it cannot open
   ([ADR 0009](../adr/0009-sync-protocol-and-server.md)). A blob that is
   changed, cut or swapped does not open
   ([crypto-design.md](crypto-design.md#associated-data)).
3. Apps come from GitHub Releases over HTTPS, through Obtainium
   ([ADR 0015](../adr/0015-distribution-channels.md)). Android installs
   an update only if it has the same signing key as the installed app
   ([install.md](../user/install.md#updates)). Users check the first
   install with AppVerifier ([verify.md](../user/verify.md)).
4. The hub site is served over HTTPS and sends HSTS
   ([site.md](../development/site.md#security-headers)).

What does not:

1. Traffic analysis of sync timing and sizes. It is
   [out of scope](#out-of-scope).
2. A user who installs from somewhere else and skips the check with
   AppVerifier.

Decided, and built in the Sync app: it uses
HTTPS only, trusts only the certificate authorities built into Android,
follows no redirect, and does not pin the server. Everything it sends is sealed and every request is signed, so a
false certificate gives an attacker what the server has, and no more
([sync-protocol.md](../architecture/sync-protocol.md#the-connection)). See [Network](#network)
under MASVS.

### A compromised or curious sync server

Each user runs the sync server in their own Cloudflare account (plan
section 7). Whoever controls that server or that account, Cloudflare
included, is this attacker
([ADR 0009](../adr/0009-sync-protocol-and-server.md)). The server is
built, in `backend/`. Water, Reminders, Tasks and Notes sync through the
Sync app from version 1.1.0 on, and Budget and Meals in every version.

What stops it:

1. The server stores only ciphertext. The keys come from the recovery
   key, which never leaves the user's devices and paper.
2. A blob that is changed, cut, moved to another record or read as
   another kind does not open
   ([crypto-design.md](crypto-design.md#associated-data)).
3. Conflicts are resolved on the devices, not on the server. The end
   does not depend on the order in which records arrive, but for one
   case each in Notes, Meals, Trades, Budget and Calendar (below).
4. An older version that is handed out again loses on a device that
   has a newer one, but for one case in Notes and Meals (below). Deletion markers
   are never purged, so a deleted record does not come back on a device
   that holds its marker.
5. A device fetches only a file that a sealed record names, up to the
   length that record gives, and keeps it only if its hash fits. So
   the server cannot fill a phone with bytes that never open. A file
   that would show nowhere, such as an old one handed out without its
   note, is not fetched until its note is there. Notes fetches files
   only while the files on the phone stay within its 1 GB, and Meals
   photos only within its 2 GB.
6. A device joins only with a statement signed by a key that comes
   from the recovery key, and a one-time code. A device that the
   server adds by itself has no keys.

What does not:

1. What the server can still learn. See
   [below](#what-the-sync-server-and-the-network-can-still-learn).
2. Holding records back, and showing a device an older state. Both
   look like another device that is offline. A new device that is
   shown an older state can also see a record that was deleted since,
   and stores every such old record, with no cap: only what the user's
   own devices sealed, so the user's own history bounds it. Nothing
   proves that the server showed everything.
3. Deleting everything, and refusing to work. The apps are
   local-first, so each device keeps its own copy. Backups are
   separate files.
4. Keeping what it was asked to delete.
5. Changing the order of records, in rare cases. In Notes, a file is
   added on one phone while another phone deletes its note, and the
   first phone then edits the note before it sees the deletion. If the
   server hands out the file before that edit, the file goes on every
   phone with its note's time; if the edit comes first, it stays. The
   server can use this race when it happens, but cannot cause it, and
   it touches only such a file. The owner kept it as a known limit
   ([ADR 0046](../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)).
   The same holds for a photo of a meal in Meals, and for a buy or sell
   of a trade in Trades. In Budget it can
   happen to a limit of a deleted category that is renamed on another
   phone, but only if the server holds the new name back until Budget
   has started again. In Calendar it can happen to a changed date of a
   repeating event, when another phone changes the same date later and
   then deletes the event: the older change is deleted if its phone gets
   the later one first, and stays as an entry of its own if it gets only
   the deletion.
6. Handing out an old deletion of a file in Notes, or of a photo in
   Meals. A phone that does
   not hold the file's bytes takes the deletion over its own later
   version and removes the file, even when that version is already on
   the server and on the other phones. It gets the file back only with
   the record's next change, or with **Compare everything**. The server
   reaches no bytes, and no other phone changes. The owner chose
   that a deletion wins over such a version
   ([ADR 0050](../adr/0050-a-file-that-cannot-be-sent-gives-way-to-its-deletion.md)).

The design is [sync-protocol.md](../architecture/sync-protocol.md). Its server and the apps' side are built. It lists every
attack that was considered, and marks the ones that do not fail
([Attacks considered](../architecture/sync-protocol.md#attacks-considered)).

### Malicious dependencies or CI actions

#### A harmful library inside an app

A library runs inside the app, with the app's rights.

What it can reach:

1. That app's rows, files and derived keys.
2. The recovery key, while it is in that app's memory: while it is
   created, entered or shown, and while all 24 words are entered to turn
   on the app lock ([crypto-design.md](crypto-design.md#keys-in-memory)).
   With the recovery key it could make the keys of every app.
3. Anything else the app's own code can do.

What limits it:

1. A data app has no network permission. The library cannot send
   anything over the network from it.
2. It cannot read the kept recovery key without a system prompt, which
   the user sees.
3. It cannot reach another app's storage or hardware keys.
4. Every new dependency needs a decision record (hard rule 5 in
   [CLAUDE.md](../../CLAUDE.md)). Tink is the only cryptography library.
5. The APK rules check fails an APK with native libraries, with classes
   of Google Play services, or with a permission that is not allowed. It
   also fails an APK that ships if its code names a WebView class or a
   class loader that reads code, or calls a method that loads native
   code from a path or starts a program
   ([build.md](../development/build.md#apk-rules-check)).

#### A harmful download or action in the build

What stops it:

1. Gradle checks every downloaded file against a committed SHA-256 value
   and PGP signature, with a committed keyring and no key server
   ([ADR 0020](../adr/0020-dependency-verification.md)).
2. Only Google's Maven repository and Maven Central. No module may add a
   repository ([build.md](../development/build.md#repositories)).
3. The Gradle wrapper is pinned by checksum, and CI checks the wrapper
   jar. CI also refuses a setting that gives the build another Java than
   the runner's JDK 21, or Gradle another home folder, and any settings
   file of Gradle but the two that are owner-only
   ([ci.md](../development/ci.md#job-gradle-wrapper)).
4. Workflows use only GitHub's own actions, pinned to full commit SHAs.
   Tokens are read-only by default
   ([ci.md](../development/ci.md#rules-every-workflow-follows)).
5. Secrets reach exactly three steps: signing a release, deploying the
   site and deploying the sync server. The Sign job runs no code of the
   project, and neither deploy job does
   ([ADR 0013](../adr/0013-signing-key-custody-and-rotation.md),
   point 13).
6. The release uses no cache. A second build on a new runner must give
   the same bytes. The signed APK gets a build attestation
   ([ADR 0014](../adr/0014-release-flow-and-reproducible-builds.md)).
7. Wrangler, which deploys the site, is pinned with a lockfile and
   SHA-512 values, and installed without its install scripts
   ([ADR 0023](../adr/0023-hub-site-hosting-and-deploy.md)). The sync
   server's tools, Wrangler with Miniflare, TypeScript and the types of
   the Workers runtime, are pinned the same way in
   `.github/backend-tools/`, with the Worker's configuration
   ([ADR 0043](../adr/0043-backend-tools-tests-and-deploy.md)).
8. The verification files, the wrapper, the workflows and the build
   checks are owner-only paths
   ([CODEOWNERS](../../.github/CODEOWNERS)).
9. Known vulnerabilities in the libraries that ship. On every push to
   `main` that changes `android/`, the workflow Dependency graph lists
   each app's release runtime class path, with dependency verification
   on, and sends the list to GitHub's dependency graph. Dependabot
   alerts then name a library with a known vulnerability. The job that
   runs Gradle has a read-only token. The job that sends the list has
   the write token, checks out nothing and runs no code of the build
   ([ci.md](../development/ci.md#dependency-graph)).

What does not:

1. Trust on first use. The checksums and keys were taken from what the
   servers gave when each file was first added. Except for two keys,
   the signer of one parent POM and the key of Tink, nothing was checked
   by hand
   ([build.md](../development/build.md#where-trust-comes-from)).
2. Gradle trusts a key for a whole Maven group where it can. A new
   version in that group, signed by the same key, is then trusted
   without a new entry.
3. A harmful release that its real publisher signed passes every check.
4. The second build catches a build that differs. It cannot catch a
   harmful input that both builds share.
5. The JDK, the Android SDK and Python come from GitHub's runner image,
   which is not pinned (ADR 0014,
   [ADR 0022](../adr/0022-hub-site-generator.md)). The emulator and its
   system images are not pinned either
   ([ADR 0028](../adr/0028-instrumented-tests-own-runner-and-shell-steps.md)).
6. The Sign job installs the build tools with `sdkmanager`, pinned by
   version only, and runs their `apksigner` with the key.
7. Dependabot alerts cover only the libraries on each app's release
   runtime class path, which the workflow Dependency graph sends to
   GitHub ([ci.md](../development/ci.md#dependency-graph)). They do not
   cover the build tools, such as the Android Gradle Plugin and the
   Kotlin compiler, the test libraries or the Gradle wrapper. Actions
   pinned to a commit get no alerts. An alert comes only for an advisory
   that GitHub has reviewed. Updates come from a monthly prompt (R5 in
   [PROMPTS.md](../development/PROMPTS.md)).
8. Build code that is not owner-only can still turn verification off or
   choose which Gradle runs. A build file or a convention plugin can call
   `disableDependencyVerification()`, and `android/gradlew` can pass
   `--dependency-verification=off` or another home folder to Gradle, or
   start another Java. `android/gradle.properties` can name a Java agent
   or another `aapt2` for the build to run. Only a review of the pull
   request catches that. Open
   ([ci.md](../development/ci.md#verification-settings)).

### Takeover of GitHub, Cloudflare or the domain

#### The rules for the owner's accounts and the domain

The owner set these rules and keeps them. They are rules only. No name,
address or setting of the accounts or the domain is written in this
repository.

The owner's GitHub and Cloudflare accounts:

1. Signing in to either account needs a second factor.
2. The email account that can reset either of them needs a second
   factor too.
3. The recovery codes of both accounts are kept offline, outside the
   accounts and their email.
4. No GitHub token outlives its task. The token of the signing ceremony
   is deleted right after each run
   ([release.md](../development/release.md#restore-the-signing-key)).
   Cloudflare is reached only with the narrow deploy tokens, each for
   one Worker ([site.md](../development/site.md#3-the-token),
   [the self-hosting guide](../self-hosting/guide.md#6-the-token)),
   never with the account's Global API Key.

The domain:

1. The registrar lock is on. The domain cannot move to another
   registrar until the lock is taken off.
2. DNSSEC is on. The domain's DNS answers are signed.
3. The registrar account needs a second factor, and the domain renews by
   itself.

Open for the domain: CAA records. None is set, so any certificate
authority may issue a certificate for the domain.

What the rules do not do: a second factor does not help once someone
uses a session that is already signed in, for example on the owner's
unlocked phone.

#### The owner's GitHub account

The owner's account administers the repository and everything GitHub
holds for it.

What a takeover can do:

1. **Sign a release with the suite key.** The account can start the
   release workflow and approve its Sign job. "Prevent self-review" is
   off, because the owner starts and approves every release
   ([ADR 0013](../adr/0013-signing-key-custody-and-rotation.md),
   point 16).
2. **Take the key itself.** It can merge a change to `release.yml` that
   writes the key out. GitHub hides a secret in a log, but not a secret
   that a step writes to a file, an artifact or another program
   (ADR 0013). After that it can sign anything, anywhere, and leave no
   trace on GitHub.
3. **Merge anything to `main`**, and publish releases.
4. **Change the fingerprint in all three places**: fingerprints.md, the
   notes of new releases, and the hub site, which deploys from `main` by
   itself ([site.md](../development/site.md#4-the-environment)).
   Comparing the three places does not help then
   ([verify.md](../user/verify.md#check-in-more-than-one-place)).
5. **Reach every installed app.** An APK signed with the suite key
   installs as an update over the real app, and gets all of its data and
   keys. AppVerifier shows the right fingerprint for it. Such an update
   can ask for any permission: the APK rules check runs only on builds
   of this repository.
6. **Download the encrypted copy of the key** from `signing-ceremony`.
   Its passphrase is with the owner (ADR 0013, point 10).
   - The passphrase and the ceremony's token are repository secrets of
     signing-ceremony only while the ceremony runs. They must be deleted
     afterwards
     ([release.md](../development/release.md#restore-the-signing-key)).
     While they are there, a workflow in signing-ceremony can read them.
7. **Reach each self-hoster's server.** A fork runs the Backend
   workflow of `main` at each update, with the fork's own `cloudflare`
   environment. A changed workflow can deploy a server of its own and
   copy the fork's deploy token. The token deploys only that Worker.
   Through it, the attacker cannot open records or files, but sees the
   metadata that any sync server sees
   ([What the sync server can still learn](#the-sync-server)). The
   Worker can also read, change or delete any other database, bucket or
   KV store of the user's Cloudflare account whose name or ID the
   attacker knows. Cloudflare needs no permission on a resource to
   bind it
   ([Bindings](https://developers.cloudflare.com/workers/authorization/#bindings)).
   The server it deploys can also write into the server's database,
   for example a device of the attacker's, which the server accepts
   after any later deploy. The token keeps working after `main` is
   repaired, until the user deletes it. After an advisory, the
   [self-hosting guide](../self-hosting/guide.md#after-a-takeover) has
   the user delete the old token, the server's Worker and the token's
   secret, bring the repaired `main` into the fork, cancel every run
   that has not finished, and only then move to a new server, with a
   new token and a new database. So the changed workflow never sees
   the new token, and nothing that its server wrote stays in use. The
   guide also has the user check the account's other storage, which
   the attacker's server could have changed or deleted.
8. **Keep the Cloudflare tokens.** A changed workflow on `main` can also
   copy the secrets of shkriuss.app's own `cloudflare` environment: the
   hub site's token and the owner's sync token. With them it can change
   the hub site and the owner's sync server after `main` is repaired,
   without the site's checks. After a takeover, once `main` is
   repaired, the owner deletes the old tokens, then both Workers,
   `shkriuss-hub` and `shkriuss-sync`: a Worker that the attacker
   deployed can run on a schedule and answer at other addresses, so
   turning off an address is not enough. The owner then cancels every
   run that has not finished. Only then does the owner make the hub's
   Worker again ([site.md](../development/site.md#1-the-worker)), make
   a new site token ([site.md](../development/site.md#3-the-token)),
   replace its secret, deploy the site, and attach the domain again
   ([site.md](../development/site.md#6-your-domain)). The sync server
   moves to a new one, as for a server that someone else took
   ([the self-hosting guide](../self-hosting/guide.md#move-to-another-server)),
   because its database may hold what the attacker's server wrote.

What limits it, and no more than this:

1. A takeover is made harder by the rules
   [above](#the-rules-for-the-owners-accounts-and-the-domain): a second
   factor on the account and on its email, recovery codes offline, and no
   token that outlives its task. Nothing else stops it.
2. Releases that are already published are immutable. Their files and
   tags cannot be changed
   ([release.md](../development/release.md#2-immutable-releases)). A
   takeover can only add new releases.
3. A release made by the workflow leaves a public trace: a commit on
   `main`, a workflow run, and a build attestation that names both.
   Anyone can rebuild that commit and compare the bytes
   ([ADR 0014](../adr/0014-release-flow-and-reproducible-builds.md)).
4. An APK signed outside the workflow has no build attestation. Users are
   not told to check attestations. So this limits only someone who looks.
5. With a key of its own, a takeover can reach only new installs.
   Android refuses an update signed with another key.
6. What to do if the key is stolen is decided in
   [ADR 0038](../adr/0038-a-stolen-signing-key.md): rotate at once, as
   [ADR 0037](../adr/0037-signing-key-rotation.md) says.
   - A phone that has the rotated app refuses the old key alone, and any
     other lineage made from it.
   - A phone that takes a thief's update first stays with the thief.
   - Before that update, Obtainium warns in the same way for our new key
     and for a thief's lineage. Only the last downloaded hash tells them
     apart, and users compare it with the new fingerprint
     ([install.md](../user/install.md#when-the-signing-key-changes)).
     This was not tested. It follows from how a lineage works.
   - Both records are accepted. Parts A and B of the rehearsal showed
     what they rest on: a rotated update installed over
     the old app, and Android refused the old key alone and a thief's
     lineage over the rotated app
     ([signing-key-rehearsal.md](../development/signing-key-rehearsal.md#what-the-rehearsal-showed)).

#### Claude's machine account

What stops it:

1. It has write access only. It cannot create tags, read secrets or
   change settings
   ([working-with-claude.md](../development/working-with-claude.md#claude)).
2. It cannot merge without the owner's approval. The ruleset of `main`
   requires a pull request, the review of a code owner and approval of
   the latest push, and [CODEOWNERS](../../.github/CODEOWNERS) names the
   owner for every file. Another account's approval is not enough,
   whoever opened the pull request
   ([working-with-claude.md](../development/working-with-claude.md#rules-that-enforce-this)).
3. Every job of the release workflow checks that the owner started the
   run. A release run that this account starts fails
   ([release.md](../development/release.md#run-a-release)).
4. The owner publishes only the draft that a release run of their own
   just made. Before that, the owner compares the SHA-256 that GitHub
   computed from the APK in the draft, and the commit the tag will point
   at, with the summary of that run, which no account can change. GitHub
   shows only the first 7 characters of that commit. So this finds
   mistakes only: someone can make another commit that begins with the
   same 7. After publishing, the owner opens a link in the same summary
   that compares the whole commit with the tag
   ([release.md](../development/release.md#check-and-publish-the-draft)).

What does not:

1. It can push branches with workflow files, which then run without
   secrets, but with a token that can write if the file asks for it
   ([working-with-claude.md](../development/working-with-claude.md#what-the-machine-account-can-still-do)).
2. It can start workflows on `main`, create draft releases, and change a
   draft until the owner publishes it. These changes can get past the
   owner's comparison:
   - Another APK, put into the draft in the moment between the comparison
     and the tap on **Publish release**, is not noticed. Such an APK is
     signed with another key, or is one that was released before. No
     phone takes either as an update. A new user notices another key only
     by checking the fingerprint ([verify.md](../user/verify.md)).
   - Another commit for the tag is noticed only after publishing, if it
     begins with the same 7 characters or is set in that moment. The tag
     then points at the wrong source for good. The APK does not change
     with it. The version is released again with a higher number.
   - `SHA256SUMS`, the mapping file and most of the notes are not
     compared at all. A change in them is not noticed. The values to
     trust are in the summary of the run.
3. It can remove the protected-paths label, and edit or delete its
   comment ([protected-paths.md](protected-paths.md#what-it-does-not-protect-against)).
4. Preview APKs are built from code that nobody has reviewed. The safety
   rule says to install previews only from pull requests that the owner
   or this account opened
   ([test-a-pull-request.md](../development/test-a-pull-request.md#safety)).
   A taken-over account could put anything into one.

The account is `shkriuss-bot`
([working-with-claude.md](../development/working-with-claude.md#claude)).

Review tools of other vendors can be connected to this repository only,
and `main`, the tags and the `release` environment stay closed to them,
as to the machine account
([working-with-claude.md](../development/working-with-claude.md#other-ai-tools)).

#### The Cloudflare account

The owner's Cloudflare account serves the hub site, and the owner's own
sync server once the owner sets it up. A sync server, the owner's or a
user's own, is the attacker
[above](#a-compromised-or-curious-sync-server).

What stops it:

1. The site's Worker serves static files only, with no code of ours
   ([ADR 0023](../adr/0023-hub-site-hosting-and-deploy.md)). The sync
   server's Worker holds ciphertext and metadata, and no device trusts
   it.
2. Each deploy token deploys one Worker, with no permission on the
   domain's zone, on D1 or on R2
   ([site.md](../development/site.md#3-the-token),
   [the self-hosting guide](../self-hosting/guide.md#6-the-token)).
   Cloudflare still lets it bind that Worker to any database or bucket
   of the account
   ([Bindings](https://developers.cloudflare.com/workers/authorization/#bindings)).
   So the site's token can also read, change or delete the sync
   server's database and bucket, which hold ciphertext and metadata.
3. Apps are never downloaded from Cloudflare. Obtainium takes them from
   GitHub ([install.md](../user/install.md)).
4. The fingerprint is also on GitHub. A changed site would not agree
   with it ([verify.md](../user/verify.md#check-in-more-than-one-place)).
5. The account needs a second factor, and is reached only with the
   narrow deploy tokens
   ([the rules](#the-rules-for-the-owners-accounts-and-the-domain)).

What does not:

1. A takeover of the whole account can change the site and the domain's
   settings.
2. A user who checks only the site would trust a wrong fingerprint.
3. It can do to the owner's sync server what any server can do: read
   and keep its ciphertext, hold records back, or delete everything.
   The devices keep their own copies.
4. The site serves the self-hosting guide. A changed site can tell a new
   self-hoster to fork another repository, or to make a token with a
   wider scope. That gives the reach of a takeover of the owner's
   GitHub account over the servers deployed from it
   ([The owner's GitHub account](#the-owners-github-account), point 7).
   The guide is also on GitHub, and each page of the site links to its
   source there, but nothing tells the reader to compare the two.

#### The domain

`shkriuss.app` points to the hub site.

What stops it:

1. The site sends HSTS for two years, also for subdomains
   ([site.md](../development/site.md#security-headers)).
2. Obtainium and the releases use `github.com`, not the domain.
3. The fingerprint is also on GitHub.
4. The registrar lock and DNSSEC are on, and the registrar account
   needs a second factor
   ([the rules](#the-rules-for-the-owners-accounts-and-the-domain)).

What does not:

1. Whoever controls the domain can point it at a site of their own, with
   a wrong fingerprint, or with a self-hosting guide that points to
   another repository or asks for a wider token, as for
   [the Cloudflare account](#the-cloudflare-account), point 4.
2. No CAA record is set. Any certificate authority may issue a
   certificate for the domain. Open.

### Unsafe changes by an AI agent

Claude writes most of the code. A change can be unsafe because Claude
made a mistake, or because text it read misled it. The controls are the
same.

What stops it:

1. The hard rules in [CLAUDE.md](../../CLAUDE.md) and the rules in
   `.claude/rules/`. They are instructions. They enforce nothing by
   themselves.
2. Claude works through the machine account above, from a cloud
   environment that holds no secrets
   ([cloud-environment.md](../development/cloud-environment.md)).
3. The owner reviews and approves every pull request. The required checks
   "Gradle wrapper" and "Check" must pass. The owner decided that the
   emulator job for Android 15 is required too, and turns that on in the
   ruleset
   ([ci.md](../development/ci.md#required-checks)).
4. Owner-only paths, the rules of
   [CODEOWNERS](../../.github/CODEOWNERS) after its first, and the
   [protected-paths flag](protected-paths.md), which marks a pull request
   that changes one.
5. Owner-only build checks fail the build on what they can see. Point 3
   under "What does not" says what they miss
   ([build.md](../development/build.md)):
   - The APK rules check and the graphics-path check: hard rules 1, 2,
     3 and 4, Android's own backup and device transfer off, the
     permissions of the security screens on every Android version and
     phone, no key sets that would let another key sign an update, and
     no shared user ID that would give an app the files and permissions
     of another.
   - The logging check: hard rule 10.
   - The schema and DAO checks: the record rules.
   - The suite check: that every instrumented test runs.
6. Dependency verification fails a build that downloads a file it does
   not know.
7. Preview builds use a throwaway key and their own application ID, so
   they never replace a real app
   ([ci.md](../development/ci.md#pr-preview)).
8. Prompt R2 asks a separate session for a strict review
   ([PROMPTS.md](../development/PROMPTS.md#r2-independent-review)).

What does not:

1. The flag gives notice only. It never blocks a merge, and it lists ten
   limits of its own
   ([protected-paths.md](protected-paths.md#what-it-does-not-protect-against)).
2. Code outside the owner-only paths is not flagged: app code, the
   `build.gradle.kts` files outside `build-logic`, the other convention
   plugins of `build-logic`, the version catalog, `tools/`, `site/` and
   the rest of `docs/`.
3. The build checks do not cover everything. Review keeps the rest:
   - Hard rule 1: rules 7 to 9 of the APK rules check run only on the
     APKs that ship. They do not see a class name put together at run
     time
     ([build.md](../development/build.md#the-webview-and-code-loading-rules)).
   - Hard rule 3: the APK rules check finds Google Play services and the
     emoji font loader. It does not look for other analytics, ads,
     trackers or crash reporters.
   - Hard rule 10: the logging check reads the text of the project's own
     code. It does not see a call made through reflection
     ([build.md](../development/build.md#logging-check)).
4. A pull request's own copy of `ci.yml` and `pr-preview.yml` runs before
   anyone reviews it, without secrets
   ([ci.md](../development/ci.md#what-a-pull-request-can-do-in-these-workflows)).
5. The emulator job for Android 17 is not a required check, while its
   image crashes Android's system process. Whether it becomes required
   is an open point with no date: the owner decides it when asking for
   it
   ([ci.md](../development/ci.md#the-emulator-jobs),
   [ADR 0028](../adr/0028-instrumented-tests-own-runner-and-shell-steps.md)).

## Out of scope

Plan section 10 puts five things out of scope. Out of scope means the
design makes no promise against them. Where no page gives a reason, the
reason below is the plain technical one.

1. **A compromised operating system.** The operating system holds the
   keys, shows the system prompt and sees each app's memory. No app can
   protect itself from the system it runs on. The handover between apps
   relies on this too
   ([crypto-design.md](crypto-design.md#setting-up-a-second-app-on-the-same-phone)).
   GrapheneOS lowers the chance. The owner runs every release on
   GrapheneOS with its exploit protection left on, and never turns on
   its compatibility mode for an app of the suite. A fault that shows
   only with the hardening on is a bug, fixed before the next release
   ([ADR 0039](../adr/0039-no-manual-checklist-for-a-release.md)).
2. **An unlocked phone in an attacker's hands.** To Android, whoever
   holds the unlocked phone is its user. It cannot tell them apart. See
   [How the optional app lock fits](#how-the-optional-app-lock-fits).
3. **A malicious keyboard or accessibility service.** The user gives it
   the right to see what is typed and what the screen shows. The word
   field asks the keyboard not to learn, but a harmful keyboard can
   ignore that
   ([security-screens.md](../architecture/security-screens.md#what-protects-the-words)).
   - The screens of `core/security` speak only to accessibility services
     that declare themselves accessibility tools
     ([security-screens.md](../architecture/security-screens.md#overlays-and-accessibility-services)).
   - An assistive app that does not declare itself an accessibility tool
     cannot read these screens.
   - A harmful service can falsely claim to be a tool. Android itself
     does not check the claim. So this keeps the screens only from
     services that do not make the claim.
4. **Coercion.** No software can tell a forced unlock from a willing
   one. The app lock guide says so
   ([app-lock.md](../user/app-lock.md#what-it-protects-and-what-it-does-not)).
5. **Traffic analysis of sync timing and sizes**
   ([ADR 0009](../adr/0009-sync-protocol-and-server.md)). Hiding them
   would need padding and dummy traffic. The design has neither, and the
   plan does not ask for them.

Limits that other pages decided:

1. **Database rows at rest, beyond Android's file-based encryption.**
   SQLCipher was rejected because it is a C library loaded through JNI.
   The app lock is an access gate for rows, not encryption
   ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)).
2. **Sizes, counts and timing** of what is stored and synced
   ([crypto-design.md](crypto-design.md#what-the-design-protects)).

Replay and withholding by the sync server are not out of scope. What
the design does about each is in
[sync-protocol.md](../architecture/sync-protocol.md#attacks-considered).

### How the optional app lock fits

"An unlocked phone in an attacker's hands" is out of scope, and the app
lock is optional. This is how the two fit. Other sections link here and
promise nothing more.

1. The design makes no promise for an unlocked phone. With the app lock
   off, nothing in the app asks anyone for anything.
2. If the user turns the app lock on, it narrows what this app shows to
   someone who holds the unlocked phone:
   - its files need the system prompt,
   - its screens are not drawn until the prompt is answered,
   - its own settings need the prompt each time.
3. It does not bring the case into scope:
   - anyone who knows the phone's PIN, pattern or password answers the
     prompt,
   - records are only hidden, not encrypted,
   - with a timer, the app can stay unlocked for a while after the user
     leaves it ([app-lock.md](../user/app-lock.md#when-the-app-locks)),
   - a compromised operating system, or coercion, gets past it.
4. So the app lock is an extra, not a promise. What it does and does not
   do is listed under [The app lock](#the-app-lock).

## The app lock

The app lock is optional, set per app, and off until the user turns it
on. Water is the first app with it
([app-lock.md](../user/app-lock.md)). The design is in
[crypto-design.md](crypto-design.md#the-app-lock) and
[security-screens.md](../architecture/security-screens.md#the-app-lock).

What it protects:

1. **Files and attachments.** With the app lock on, the `file-key`
   keyset is wrapped by the Lock key, which works for one operation per
   system prompt. So every file key needs the prompt
   ([crypto-design.md](crypto-design.md#what-the-prompt-guards)). One
   exception is point 10 of the next list.
2. **The screens.** While the app is locked, a screen's content is not
   composed. Nothing of it is drawn, and TalkBack cannot reach it
   ([security-screens.md](../architecture/security-screens.md#the-gate)).
   Other apps' windows are hidden while the lock screen shows, so no
   other app can draw a fake system prompt over it
   ([security-screens.md](../architecture/security-screens.md#overlays-and-accessibility-services)).
3. **The recent-apps picture.** While the app lock is on, the app shows
   blank there.
4. **Notification text.** While the app lock is on, a notification shows
   only its kind and a fixed text, unless the user turns on "Show the
   text in notifications"
   ([notifications.md](../architecture/notifications.md#while-the-app-lock-is-on)).
5. **Its own settings.** The app lock screen asks for the prompt each
   time it opens. Whoever is handed the open app cannot turn the lock
   off, choose a longer time, or show the text of notifications
   ([security-screens.md](../architecture/security-screens.md#the-app-lock-screen)).

A key file whose first bytes cannot be read does not turn these off.
While nobody can tell whether the app lock is on, notifications hide
their text. If it may be on, the app counts it as on: the screens wait
for the system prompt, and the recent-apps picture stays blank
([security-screens.md](../architecture/security-screens.md#the-gate),
point 9).

What it does not protect:

1. **Records.** The app lock does not encrypt rows. It only hides them
   ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)).
2. **The `record` and `backup` keysets.** They need no prompt. Sync,
   reminders, and a backup that the user started before leaving, go on
   while the app is locked
   ([crypto-design.md](crypto-design.md#what-works-while-an-app-is-locked)).
3. **Against anyone who knows the phone's PIN, pattern or password.**
   The prompt takes it
   ([ADR 0031](../adr/0031-use-biometric-for-the-system-prompt.md)).
4. **The timer case.** With a timer, if the user switches to another app,
   turns the screen off, and the phone is used again before the time is
   up, the app may still be unlocked
   ([security-screens.md](../architecture/security-screens.md#when-the-app-locks)).
5. **Keys in memory.** An app that waits in the background with a timer
   keeps `file-key` in memory until it comes back or locks
   ([crypto-design.md](crypto-design.md#keys-in-memory), point 5).
6. **Screenshots and screen recording** of the unlocked app, unless
   "Hide in recent apps and block screenshots" is on. It is off by
   default ([app-lock.md](../user/app-lock.md#recent-apps-and-screenshots)).
7. **A compromised operating system, and coercion**
   ([app-lock.md](../user/app-lock.md#what-it-protects-and-what-it-does-not)).
8. **Files after the screen lock is removed, if the words are lost too.**
   Removing the screen lock deletes the Lock key. Then only the words
   open the app's files on this phone. The owner accepted this case
   ([crypto-design.md](crypto-design.md#no-phone-setting-destroys-files)).
9. **A photo just taken in Meals, Shelf or Repairs.** Until the app has
   made the stored photo, it is in the camera file, not encrypted. While the app is
   locked, the file waits until the system prompt is answered, or until
   the next start removes it
   ([spec.md](../apps/meals/spec.md#taking-a-photo), points 6 and 7).
10. **Files that were put aside with a damaged database.** The keys of
    those from before the recovery key are kept without the system
    prompt, until the user deletes the damaged file in Settings
    ([crypto-design.md](crypto-design.md#the-keys-of-a-damaged-database)).
11. **Meals, Shelf and Repairs behind Android's photo picker.** That
    picker is a window over the app, so the app has not left the screen
    and does not lock. Whoever closes the picker is in the app without
    the prompt, as if they had found it open. The owner accepted this
    case for Meals, and the approved specifications of
    [Shelf](../apps/shelf/spec.md#photos) and Repairs take photos as
    Meals does
    ([security-screens.md](../architecture/security-screens.md#pickers-and-the-share-sheet),
    point 1).
12. **An old copy of `file-key`, if the last step of turning the app
    lock on did not happen.** If the app stopped right before it, or the
    Keystore did not delete the old key, that key, which needs no prompt,
    stays until a start finds the phone unlocked and the app's other key
    files whole. Until then, somebody who reads such a copy from the
    phone's storage and can act as the app could open it. The owner
    accepted this case
    ([crypto-design.md](crypto-design.md#turning-it-on-unlocking-turning-it-off)).

Also:

- The recovery-key screens are not behind the gate. They protect
  themselves: the window blocks capture and keeps other apps away, and
  showing the words needs its own prompt
  ([security-screens.md](../architecture/security-screens.md#the-gate)).
- A check makes sure every screen of an app puts its content behind the
  gate: a unit test of each app starts every screen of its merged
  manifest locked
  ([security-screens.md](../architecture/security-screens.md#every-screen-is-behind-the-gate)).

How this fits with an unlocked phone in an attacker's hands:
[How the optional app lock fits](#how-the-optional-app-lock-fits).

## What the sync server and the network can still learn

Water, Reminders, Tasks and Notes sync through the Sync app from version
1.1.0 on, and Budget and Meals in every version. This section says what
follows from the design
([sync-protocol.md](../architecture/sync-protocol.md#what-the-server-can-still-learn)
has the whole table).

### The network

1. A data app sends nothing. It has no network permission.
2. Someone who watches the Sync app's traffic sees when it talks, how
   much it sends and receives, and which server it talks to. The
   traffic itself is HTTPS.
3. Obtainium and the browser fetch from GitHub and from the hub site.
   Those see what any web server sees, such as addresses and times.

### The sync server

What it learns for certain, from the formats in crypto-design.md:

1. **Sizes.** A sealed record is as long as the record plus 50 bytes. A
   file stream is as long as the file plus 45 bytes, plus 16 bytes for
   each segment of about 1 MiB
   ([crypto-design.md](crypto-design.md#blob-layouts)).
2. **Counts and timing.** How many records and files there are, and when
   each device sends or fetches them.
3. **The key ID.** Every sealed record starts with the four-byte key ID
   of the recovery key, in the clear
   ([crypto-design.md](crypto-design.md#kind-1-sealed-record)). It is
   the same for every app and every device of one user, so it ties all
   of a user's data together. After a new recovery key, new records
   carry a new key ID.
4. **The kind and version bytes** at the start of every blob.
5. **Its own sequence numbers**, and the cursors that devices ask with.
6. **Which device sent what.** Each device signs with its own key, which
   the server checks
   ([ADR 0007](../adr/0007-recovery-key-instead-of-passwords.md)).
7. **The network details** of each request, such as the address and the
   time.

Also in the clear: the name of each app that syncs, the ID of every
record and of every file, and the public key of every device. Not
told: the kind of a record, its times, whether it is deleted, and the
name of a device. The server can still tell a file's record by its
chunks, and can often guess a deletion from a change of size. A
file's ciphertext is tied to its record by its length and its hash,
which are inside the sealed record.

What it can do: hand out old records again, hold some back, change their
order, delete them, or refuse to work.

What it cannot do: read anything sealed, change a blob so that it still
opens, or move a blob to another record or file.

### Whoever holds a backup file

A backup file goes where the user picks, for example a USB stick or a
cloud drive. Whoever holds it learns
([backup-format.md](../architecture/backup-format.md#what-a-changed-or-cut-file-does)):

1. The app it is from, the key ID and the format version. They are in
   its header, in the clear.
2. Roughly how much data the app holds, from the file's length. The
   number of records and files, and the length of each, is hidden.
3. The app and the date, from the suggested file name, unless the user
   changes it.
4. That two backups belong to the same user. They carry the same key ID.

An older backup is still a good backup. Someone who can swap files can
give the user an older one, and the file cannot say whether a newer one
exists.

Without the words, nobody can open a backup. With the words, everything
in it opens ([What the 24 words open](#what-the-24-words-open)).

## OWASP MASVS 2.1.0

The plan's baseline is OWASP MASVS 2.1.0 at profile L2, plus the privacy
controls. The resilience profile is skipped on purpose (plan section 10).

### How the profiles work

1. MASVS 2.1.0 itself has no levels. Its levels L1, L2 and R became the
   "MAS Testing Profiles", kept outside the standard
   ([Using the MASVS](https://github.com/OWASP/masvs/blob/v2.1.0/Document/03-Using_the_MASVS.md)).
2. Today the MAS project gives the profiles to weaknesses in
   [MASWE](https://github.com/OWASP/maswe) and to tests in the
   [MASTG](https://github.com/OWASP/owasp-mastg). Each weakness names the
   MASVS controls it falls under.
3. The mapping changes upstream, so a newer version may differ from this
   page. Several tests are still placeholders, for example
   MASTG-TEST-0306.
4. With that mapping:
   - **L2** covers all 16 controls of STORAGE, CRYPTO, AUTH, NETWORK,
     PLATFORM and CODE, through the weaknesses MASWE-0001 to 0050.
   - **P**, the privacy profile, covers the four PRIVACY controls,
     through MASWE-0066 to 0078.
   - **R**, the resilience profile, covers the four RESILIENCE controls,
     through MASWE-0051 to 0065.

### Status words

- **Met.** Every weakness of the control is handled.
- **Met for what is built.** Everything that exists handles it. What is
  not built yet is Open.
- **Partly met.** Some weaknesses are handled and some are not. Each gap
  is named. A gap that a decision chose is a **deviation**, with a link
  to the decision. The owner confirmed every deviation on this page as
  accepted.
- **Not met.** Nothing handles it.
- **Does not apply.** The suite has nothing the control is about. The
  reason is given.
- **Not applied, by decision.** Resilience only.

No status is rounded up. Each line names its MASWE weakness, so that it
can be checked.

### Storage

**MASVS-STORAGE-1: The app securely stores sensitive data.**
Status: **Partly met.**

- MASWE-0001, sensitive data stored unencrypted in private storage. Its
  test for Room databases, MASTG-TEST-0306, is still a placeholder.
  - Records sit unencrypted in a Room database and rely on Android's
    file-based encryption. This is an accepted deviation, decided in
    [ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md).
  - The same holds for records staged during a restore
    ([backup-format.md](../architecture/backup-format.md#staging)), for
    the IDs and times of reminders that `core/notify` keeps
    ([notifications.md](../architecture/notifications.md#what-goes-where)),
    for the mark of the last backup or restore, which holds counts only
    ([backup-format.md](../architecture/backup-format.md#work-that-goes-on)),
    and for the app lock settings, which hold no user content
    ([ADR 0032](../adr/0032-app-lock-settings-in-android-preferences.md)).
  - Files and attachments are encrypted, each with its own key
    ([crypto-design.md](crypto-design.md#file-keys)).
  - The camera files of Meals, of Shelf and of Repairs are not:
    `camera/<random UUID>.jpg`, one for each open camera. Such a file
    holds the photo that the camera app took, from the camera's write
    until the app has made the stored photo from it. With the app lock on,
    that waits for the system prompt. If the app is not opened again, the
    next start removes the file
    ([spec.md](../apps/meals/spec.md#taking-a-photo), points 6 and 7;
    [Meals](data-inventory.md#meals-appshkriussmeals) and
    [Repairs](data-inventory.md#repairs-appshkriussrepairs)).
- MASWE-0002, sensitive data outside private storage: met. A backup file
  is encrypted. Files leave the app only through the system pickers, to
  a place the user chooses.
- MASWE-0003, keys outside the platform keystore: met. The hardware keys
  are in the Android Keystore. Every other key is stored only wrapped by
  one ([crypto-design.md](crypto-design.md#where-keys-are-stored)). A
  phone with a software-only Keystore is allowed, with a notice.
- MASWE-0004, secrets in the app package: met. No secret is in the code
  (hard rule 7).

**MASVS-STORAGE-2: The app prevents leakage of sensitive data.**
Status: **Partly met.**

- MASWE-0005, logs: met. The logging check, part of `check`, fails the
  build when the main code of any module logs or prints (hard rule 10;
  [build.md](../development/build.md#logging-check)). `core/testing`,
  whose test runner logs on purpose, is not checked, and a build rule
  refuses it anywhere but in tests.
- MASWE-0006, backups: met. crypto-design.md asks every app to turn
  Android's own backup and device transfer off ("Where keys are stored",
  point 1). Rule 6 of the APK rules check fails every APK that does not.
  It reads the compiled manifest and every copy of the data extraction
  rules from the APK itself, and it also refuses the opt-in transfer to
  another platform
  ([build.md](../development/build.md#the-backup-rule)).
- MASWE-0001 and 0002: as STORAGE-1.
- MASWE-0018 and 0029 to 0032: as PLATFORM-1. MASWE-0033 and 0034: as
  PLATFORM-2. MASWE-0036 to 0040: as PLATFORM-3.
- Keys leave memory only when references to them are dropped. Kotlin
  cannot wipe memory for certain
  ([crypto-design.md](crypto-design.md#keys-in-memory), point 6).

### Cryptography

**MASVS-CRYPTO-1: The app employs current strong cryptography and uses
it according to industry best practices.**
Status: **Met for what is built.**

- MASWE-0007, encryption: met. XChaCha20-Poly1305 for records and file
  keys, AES-256-GCM-HKDF streaming for files and backups, and AES-256-GCM
  in the Keystore, all through Tink or the Keystore. Our code never picks
  a nonce ([crypto-design.md](crypto-design.md#rules)).
- MASWE-0008, hashing: met. SHA-256 is used only as the checksum of the
  words and of the word list, and to name the stream of a file in sync,
  which is ciphertext already.
- MASWE-0009, MACs: met. There is no MAC of our own. The AEADs check
  every blob.
- MASWE-0010 and 0011, signatures: met for what is built. The two
  signing keys of sync are in `core/crypto`
  ([crypto-design.md](crypto-design.md#sync-keys)): the device key, in
  the Keystore, signs each request of the Sync app, and the account key
  signs a join inside a data app. The Sync app and the data apps that
  sync use them.
- MASWE-0012, random numbers: met. Every key, nonce and salt comes from
  Tink or the Keystore.
- MASWE-0047, standard APIs: met. Tink and the Android Keystore only,
  and only constructions that Tink provides.

**MASVS-CRYPTO-2: The app performs key management according to industry
best practices.**
Status: **Partly met.**

- Met:
  - MASWE-0003: as STORAGE-1.
  - MASWE-0013, making keys: the Keystore and Tink make every key. Our
    code never does.
  - MASWE-0014, deriving keys: HKDF-SHA256 through Tink, from a random
    256-bit key ([crypto-design.md](crypto-design.md#deriving-keys)).
- Accepted deviations:
  - MASWE-0015, rotation: keys change on events, not by the calendar.
    Keysets can hold several keys, and every blob names its key
    ([crypto-design.md](crypto-design.md#key-rotation)).
  - MASWE-0016, limits on key use: the Background key needs no prompt
    and works while the phone is locked, so that sync and reminders go
    on. It wraps only `record`, whose records are in the database anyway
    ([crypto-design.md](crypto-design.md#why-four-keys)). With the app
    lock off, `file-key` needs no prompt.
  - MASWE-0017, a screen lock: the app asks Android whether the phone
    has one. A phone without one is allowed. The app says what that
    means and does not offer what needs a screen lock
    ([crypto-design.md](crypto-design.md#a-phone-with-no-screen-lock)).
  - MASWE-0020 and 0022: as AUTH-2.
  - MASWE-0001: as STORAGE-1.
- Open: a new recovery key is designed and not built
  ([A new recovery key](crypto-design.md#a-new-recovery-key)). The keys
  of sync are built ([crypto-design.md](crypto-design.md#sync-keys)).

### Authentication

**MASVS-AUTH-1: The app uses secure authentication and authorization
protocols and follows the relevant best practices.**
Status: **Met for what is built.**

- The Sync app talks to the user's own server. Every request is signed
  by a key that cannot leave the device, and a device joins only with a
  statement signed by a key from the recovery key, and a one-time code
  ([sync-protocol.md](../architecture/sync-protocol.md#keys-and-identity)).
  The Sync app sends the requests, and the data apps that sync sign a
  join.
- MASWE-0018, components: met for what is built. Nothing is exported
  except the launcher screen, the two parts of the handover and, in
  Water, Reminders, Tasks, Notes, Budget, Meals, Calendar, Trades, Shelf
  and Repairs, the courier provider of `core/sync-client`, which answers
  only the Sync app, and in Shelf and Repairs nothing yet. The
  two parts
  of the handover and the courier providers have no permission: each
  checks the caller's certificate first, and gives a refused caller
  nothing. The Sync app exports its screen,
  its courier provider, which checks its caller in the same way, and
  its job service, which only Android can bind
  ([permissions.md](permissions.md#sync-appshkriusssync)). Open: Catalog still exports the receiver of
  `androidx.profileinstaller` to callers with `android.permission.DUMP`,
  until its next change. Water, Reminders, Tasks, Notes, Budget, Meals,
  Calendar, Trades, Shelf and Repairs remove it
  ([permissions.md](permissions.md#catalog-appshkriusscatalog)).
- MASWE-0019, autofill for credential managers: does not apply. There
  are no passwords. The word field turns autofill off on purpose.
- MASWE-0047: as CRYPTO-1.

**MASVS-AUTH-2: The app performs local authentication securely according
to the platform best practices.**
Status: **Partly met.**

- Met: the app lock is bound to a key for files. `file-key` opens only
  through a system prompt that holds a Keystore cipher, one operation per
  prompt (MASWE-0020, MASTG-TEST-0330;
  [crypto-design.md](crypto-design.md#the-system-prompt)).
- Accepted deviations:
  - Records are behind the gate only. For them, the prompt's success is
    an event the app acts on, not a key (MASWE-0020, MASTG-TEST-0327).
    Decided in [ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md).
  - The prompt takes the phone's PIN, pattern or password as well as a
    fingerprint (MASWE-0021, MASTG-TEST-0326). Decided in
    [ADR 0031](../adr/0031-use-biometric-for-the-system-prompt.md).
  - Keys are not invalidated when a fingerprint is added (MASWE-0022,
    MASTG-TEST-0328), so that no phone setting destroys files
    ([crypto-design.md](crypto-design.md#no-phone-setting-destroys-files)).
  - MASWE-0016: as CRYPTO-2.
- Met: a check that every screen is behind the gate
  ([security-screens.md](../architecture/security-screens.md#every-screen-is-behind-the-gate)).

**MASVS-AUTH-3: The app secures sensitive operations with additional
authentication.**
Status: **Partly met.**

- MASWE-0023, a second step for sensitive actions:
  - Showing the recovery words needs a system prompt each time
    ([crypto-design.md](crypto-design.md#showing-it-again)).
  - The app lock screen asks for the prompt each time it opens.
  - Turning the app lock on needs the words and a prompt.
  - Setting up another app from a keeper needs the user's Allow and the
    prompt of the keeper's Recovery guard
    ([ADR 0041](../adr/0041-the-handover-between-apps.md)).
  - With the app lock off, opening a file needs nothing more than the
    unlocked phone. The app lock is optional
    ([crypto-design.md](crypto-design.md#the-app-lock)).
- MASWE-0024, data after the session ends: with the app lock on,
  `file-key` is dropped when the app locks. An app that waits with a
  timer keeps it until it comes back or locks.
- MASWE-0025, non-repudiation: **Open**. The data apps that sync send
  their records through the Sync app to the user's own server, and every
  request is signed by the device's key. Whether non-repudiation
  applies to that is not decided
  ([Found while writing this page](#found-while-writing-this-page),
  point 13).
- MASWE-0016 and 0019: as above.

### Network

**MASVS-NETWORK-1: The app secures all network traffic according to the
current best practices.**
Status: **Does not apply to data apps. Decided and built for the Sync
app.**

- Data apps have no network permission
  ([ADR 0005](../adr/0005-no-network-permission-in-data-apps.md)). They
  have no traffic, so MASWE-0026 and 0027 do not apply to them.
- The Sync app has the settings the owner decided: HTTPS only, no
  cleartext, only the certificate authorities built into Android and
  none that a user added, and no redirect to another host
  ([sync-protocol.md](../architecture/sync-protocol.md#the-connection)).
  Its network security configuration and Android's own HTTP client do
  it. Open: the tests on the emulators that a cleartext request, an
  authority a user added and a redirect are refused.

**MASVS-NETWORK-2: The app performs identity pinning for all remote
endpoints under the developer's control.**
Status: **Does not apply. The Sync app does not pin, by decision.**

- MASWE-0028. Only the Sync app will have a remote endpoint. Each user
  deploys the server to their own Cloudflare account (plan section 7),
  so it is under the user's control, not the developer's. The owner
  decided that the Sync app pins nothing: the server's certificate
  changes every few months, and a false certificate gives an attacker
  only what the server has, which the design trusts with nothing
  ([sync-protocol.md](../architecture/sync-protocol.md#the-connection)).

### Platform

**MASVS-PLATFORM-1: The app uses IPC mechanisms securely.**
Status: **Met for what is built.**

- MASWE-0018 and 0032, components and intents: met. Only the launcher
  screen, the two parts of the handover, the courier provider of each
  app and, in the Sync app, its job service are exported. Water,
  Reminders, Tasks, Notes, Budget, Meals, Calendar, Trades, Shelf and
  Repairs each have the courier provider of `core/sync-client`, which
  answers only the Sync app, and in Shelf and Repairs nothing
  yet. The handover
  screen, the status provider and every courier provider have no
  permission. They check the caller's certificate first, take the
  asking app's name only from Android, and read the request only after
  the check and inside a catch
  ([ADR 0041](../adr/0041-the-handover-between-apps.md),
  [sync-protocol.md](../architecture/sync-protocol.md#no-permission-of-our-own)).
  The handover screen, the status provider and Sync's courier provider
  read nothing from it but its version and mode, or its call's name and
  version. A data app's courier provider also reads its call's
  arguments, the server's answer to a batch, and the page or the stream
  in its pipe, each checked against its layout and limits
  ([sync-protocol.md](../architecture/sync-protocol.md#the-courier-interface)).
  Sync's job service asks for `BIND_JOB_SERVICE`. Of the intent
  that starts the launcher screen, only Reminders, Tasks, Calendar and
  Repairs read anything: its identifier, the ID of a reminder, of a task,
  of an event or its changed date, or of an entry. Receivers are not
  exported and ignore actions they do not expect. A notification opens only the
  same app, through an explicit, immutable intent ([permissions.md](permissions.md),
  [notifications.md](../architecture/notifications.md#what-goes-where)).
  No launcher screen uses the extras of the intent that starts it.
  AndroidX would give them to what keeps an open note, form or record,
  as if Android had kept them, so an app that keeps one this way leaves
  them out.
- MASWE-0029, deep links: met. There are none.
- MASWE-0030, the clipboard: met. The words never go on the clipboard,
  and a paste never lands in the word field
  ([security-screens.md](../architecture/security-screens.md#what-protects-the-words)).
  Sync's **Copy** puts the setup code there, marked sensitive, and Sync
  takes it off again when the user comes back
  ([data-inventory.md](data-inventory.md)). No app puts anything else on
  the clipboard. Other text fields, such
  as a reminder's title, offer the usual copy and paste, so what the
  user copies there goes to the clipboard.
- MASWE-0031, app extensions: does not apply. The apps offer no
  extension points.
- The handover between apps carries keys, with no further encryption,
  only to an app that Android names as the receiver of the result and
  that passed the checks (MASWE-0032). They are never in a broadcast, a
  file, the clipboard, a notification, a screen's saved state or a log
  ([ADR 0041](../adr/0041-the-handover-between-apps.md), point 20).
- The courier interface
  ([ADR 0005](../adr/0005-no-network-permission-in-data-apps.md)) lets
  in only apps of the suite as the handover does, with no permission:
  each side checks the other's package name and certificate first
  ([sync-protocol.md](../architecture/sync-protocol.md#no-permission-of-our-own)).
  A permission that every app defines would meet the faults that ADR
  0041 found (point 6). The Sync app calls a data app's provider only if
  that app itself declares it. Batches, pages and streams pass through
  pipes, as file descriptors in a call's arguments or answer, never in a
  file another app can read. Each data app's provider carries its
  sealed records and files, and checks first that the caller is the
  Sync app ([permissions.md](permissions.md)).

**MASVS-PLATFORM-2: The app uses WebViews securely.**
Status: **Does not apply.**

- No app has a WebView (hard rule 1,
  [ADR 0019](../adr/0019-no-webview-no-runtime-code-loading.md)).
  MASWE-0033 to 0035 do not apply.
- Rule 7 of the APK rules check fails every APK that ships (release
  and preview) if its code names a WebView class, as a class or as text
  ([build.md](../development/build.md#the-webview-and-code-loading-rules)).

**MASVS-PLATFORM-3: The app uses the user interface securely.**
Status: **Partly met.**

- MASWE-0036, the screen: the word field shows its letters, so that 24
  words can be typed. It asks the keyboard not to learn and offers no
  suggestions (MASTG-TEST-0258). The title field of Reminders asks the
  keyboard not to learn too, and keeps its suggestions (owner's
  decision). A harmful keyboard can ignore both requests
  ([out of scope](#out-of-scope)).
- MASWE-0037, notifications:
  - Every notification is private on the lock screen
    (`VISIBILITY_PRIVATE`).
  - With the app lock on, the text is hidden everywhere, unless the user
    shows it.
  - With the app lock off, the lock screen shows the text if the phone's
    setting allows it.
- MASWE-0038, screenshots and the background:
  - The word screens block screenshots, screen recording and the
    recent-apps picture.
  - While the app lock is on, the app is blank in recent apps.
  - Sync's setup code step, its device code step, and its dialog that
    shows the code of **Add a device**, block them while they show.
  - Other screens block screenshots only with "Hide in recent apps and
    block screenshots", which is off by default.
- MASWE-0039, overlays (MASTG-TEST-0340). Met on the screens of
  `core/security` and on the lock screen
  ([security-screens.md](../architecture/security-screens.md#overlays-and-accessibility-services),
  [ADR 0033](../adr/0033-hide-overlay-windows-for-the-security-screens.md)).
  - Android blocks a tap through another app's window that is more than
    80% opaque. This holds for every app.
  - The eight screens of `core/security` hide other apps' windows while
    they show. Every screen of an app hides them while the app is locked,
    so no fake system prompt can sit over the lock screen.
  - The eight screens and their four dialogs ignore a tap under another
    app's window. This includes a see-through window, whose taps Android
    lets through.
  - Without the permission `HIDE_OVERLAY_WINDOWS`, a screen still works,
    but hides nothing.
    - `ManifestTest` checks that `core/security` asks for it.
    - The APK rules check fails the build of an app that
      has one of the screens and does not request it
      ([build.md](../development/build.md#the-security-screens-rule)).
  - Accepted deviations, decided by the owner:
    - The other screens of the apps hide no other app's windows. They
      show records, not keys, and a dimmer or a floating button would
      vanish whenever the app is open.
    - The lock screen takes a tap under another app's window. Its only
      button opens the system prompt.
    - A tap is not refused when another window covers the screen only
      elsewhere (`FLAG_WINDOW_IS_PARTIALLY_OBSCURED`). That would refuse
      taps whenever a video in picture-in-picture overlaps the screen.
- MASWE-0040, accessibility services. Met on the screens of
  `core/security`, as above, and on Sync's code screens.
  - Sync's setup code step, its device code step and its dialog of a
    device code ignore a tap under another app's window. So Android also
    keeps them from
    accessibility services that are not accessibility tools.
  - The eight screens and their four dialogs speak only to accessibility services that declare themselves
    accessibility tools. Other services can neither read them nor act on
    them. From Android 16, their gestures are blocked too.
  - TalkBack reads the words aloud, and the screen says so first.
    TalkBack still reads every label on these screens with the
    protection on.
  - An assistive app that does not declare itself an accessibility tool
    cannot read these screens.
  - A harmful service can falsely claim to be a tool. It stays
    [out of scope](#out-of-scope).
  - Accepted deviations, decided by the owner:
    - The lock screen speaks to every accessibility service. It shows
      only the app's name and "Unlock", and must stay usable with every
      assistive app.
    - The other screens of the apps speak to every accessibility
      service. They show records, not keys.
- MASWE-0023: as AUTH-3.

### Code

**MASVS-CODE-1: The app requires an up-to-date platform version.**
Status: **Met.**

- MASWE-0041, a recent platform: met. The minimum is Android 15
  (API 35), which has every platform feature the design relies on, also
  an Unlocked key that a removed screen lock does not delete
  ([ADR 0040](../adr/0040-minimum-android-15.md),
  [crypto-design.md](crypto-design.md#the-unlocked-key-needs-android-15)).
- MASWE-0042, the latest target: met. Target SDK 37
  ([build.md](../development/build.md#at-a-glance)).
- MASWE-0039, overlays, also falls under this control. Met. The minimum,
  Android 15, always has two things:
  - Android's block of a tap through another app's window that is more
    than 80% opaque;
  - the way to hide other apps' windows, which the security screens use.

  Where the screens do not use them, that is counted as a deviation under
  [PLATFORM-3](#platform).

**MASVS-CODE-2: The app has a mechanism for enforcing app updates.**
Status: **Not met.**

- MASWE-0043. No app has a way to make the user update.
- A data app cannot check for updates: it has no network permission.
  Updates come through Obtainium, which tells the user
  ([install.md](../user/install.md#updates)).
- Only the newest release of each app gets security fixes
  ([SECURITY.md](../../SECURITY.md)).
- Accepted deviation, decided by the owner: no forced
  update. Data apps have no network, and updates come through Obtainium.
  Decided again for the Sync app, the same way: it checks versions
  only with the user's own server and never contacts shkriuss.app
  ([sync-protocol.md](../architecture/sync-protocol.md#versions)).

**MASVS-CODE-3: The app only uses software components without known
vulnerabilities.**
Status: **Partly met.**

- MASWE-0044, known vulnerabilities: partly met (MASTG-TEST-0272 and
  0274). Decided by the owner:
  - The workflow Dependency graph sends each app's release runtime class
    path to GitHub's dependency graph, built with dependency verification
    on. Dependabot alerts name a library with a known vulnerability
    ([ci.md](../development/ci.md#dependency-graph)).
  - Dependabot security updates and version updates stay off. Their pull
    requests could not update `verification-metadata.xml`. Updates come
    from prompt R5.
  - GitHub's automatic dependency submission stays off. For Gradle it
    builds the project with dependency verification turned off
    (`-Dorg.gradle.dependency.verification=off`), and with a plugin that
    it downloads from the Gradle Plugin Portal, which this project does
    not use. Read in the source of `actions/gradle-build-tools-actions`,
    which runs it.
  - Gaps: the build tools, the test libraries and the Gradle wrapper are
    not in the list, and actions pinned to a commit get no alerts. The
    lockfiles of the site's Wrangler and of the sync server's tools are
    read by GitHub itself. Before every release,
    [Before and after a release](../development/release.md#before-and-after-a-release)
    asks that no alert is open.
  - Code scanning of our own code stays Open (open question 22).
- MASWE-0045, the compiler's security features: does not apply. The apps
  have no native code (hard rule 2). Grammar's Rust code is the later
  exception, under its own
  [ADR 0011](../adr/0011-no-native-code-grammar-exception.md).
- MASWE-0046, deprecated APIs: met. Compiler warnings and lint warnings
  are errors, and a call to a deprecated API is a warning
  ([build.md](../development/build.md#lint)).
- MASWE-0047: as CRYPTO-1.
- MASWE-0048, harmful code in the app: partly. Every dependency needs a
  decision record, every downloaded file is verified
  ([ADR 0020](../adr/0020-dependency-verification.md)), and the owner
  reviews every change. No check can prove that a dependency holds no
  harmful code.

**MASVS-CODE-4: The app validates and sanitizes all untrusted inputs.**
Status: **Met for what is built.**

- MASWE-0050, untrusted data: met for the inputs that exist.
  - Every blob reader checks the magic, the kind and the version first,
    and gives one of six fixed answers
    ([crypto-design.md](crypto-design.md#reading-a-blob)).
  - The backup reader refuses a file that breaks any rule of the format,
    and changes nothing until the whole stream is checked
    ([backup-format.md](../architecture/backup-format.md#reading-and-checking)).
  - The word field takes only the letters a to z, one at a time.
  - A backup is written to and read from only a `content:` address of
    another app's provider, as the system picker gives it, also not one
    named with a user before it (`content://0@…`)
    ([backup-format.md](../architecture/backup-format.md#the-system-file-picker)).
    An app that poses as the picker cannot make an app write a backup
    over its own files or read one of them as a backup.
  - Notes adds a file from, and writes a copy to, only a `content:`
    address of another app's provider, as the system picker gives it,
    with the check that every backup uses
    (`BackupDocuments.isFromAnotherApp`). An app that poses as the picker cannot hand
    Notes a `file:` path or a provider of Notes' own, also not one named
    with a user before it (`content://0@…`), so it cannot make Notes read
    or overwrite its own database or keys. Nor can it stall Notes with an
    answer of thousands of files: only the first 42 are looked at and
    tried, each provider looked up once, by its name without a user
    before it, and at most 21 wait in the queue at a time, the next
    coming in as each ends. The rest are told as not added.
  - Notes shows an attached image as it came from a stranger, each time
    its note is open, with Android's image decoder. That is native code
    inside Notes, where the keys are. A fault in it could give an image
    what Notes can reach. Android's updates fix such faults, and Notes
    has no internet permission. An image of more than 210 million pixels
    is not decoded, nor the gain map of an "Ultra HDR" photo, a second
    picture whose size Android does not say. An image that is made to use
    up memory can still make Android end Notes, and nothing that is
    stored is lost by that. Once that happened twice, Notes no longer
    decodes this image by itself, so it cannot keep the user from the
    note
    ([large-files.md](../architecture/large-files.md#a-picture-that-fills-the-memory)).
  - Meals, Shelf and Repairs take a picked photo from, and write a copy
    to, only a `content:` address of another app's provider, with the
    same check. Of a picker's answer, only the first 4 addresses are
    looked at in Meals and Shelf and the first 8 in Repairs, since a
    meal, an item and an entry hold no more, each provider looked up
    once. Every photo, picked or taken by the camera, is read through
    Android's image decoder, and refused before it is decoded if it has more than
    210 million pixels
    ([spec.md](../apps/meals/spec.md#making-the-stored-photo)). The gain
    map of an "Ultra HDR" photo is not decoded. A picture that is made for
    it, such as a raw picture or an icon file, can still use up the
    memory, and Android then ends the app, once, when the user adds it. A
    JPEG or a PNG within the limit can take about 1.6 GB. Nothing that is
    stored is lost by that, and the app does not decode it again.
  - Drive takes a picked file from, and writes a copy to, only a
    `content:` address of another app's provider, with the same check. Of
    a picker's answer, only the first 1,000 addresses are looked at
    ([spec.md](../apps/drive/spec.md#adding-files)).
  - Photos keeps a picked photo as it is. When it adds one, it looks for
    its time: in a picture through AndroidX ExifInterface, which is Java
    only and runs inside Photos, and in a video through Android's own
    media process. For a HEIC or AVIF picture the library asks that
    process too. A picture or a video that is made to break the reader,
    or to use up its memory, has no time and is added all the same
    ([ADR 0062](../adr/0062-androidx-exifinterface-reads-the-time-in-a-picture.md)).
  - Photos also makes a thumbnail of each picture, as it came from a
    stranger, with Android's image decoder. That is native code inside
    Photos, where the keys are, and it takes every format that Android
    knows. A fault in it could give a picture what Photos can reach.
    Android's updates fix such faults, and Photos has no internet
    permission. A picture of more than 100 MB is not decoded, nor one that
    Android says has more than 210 million pixels, nor the gain map of an
    "Ultra HDR" photo, a second picture whose size Android does not say.
    Photos waits at most 20 seconds for a picture. One that breaks the
    decoder gives no thumbnail. One made to use up memory can make Android
    end Photos, and nothing that is stored is lost by that. A raw picture
    or an icon file can do it within these limits, because it can hold much
    more than the size that Android says, and a JPEG or a PNG within them
    can take about 1.6 GB. So that no picture can end Photos at each start,
    Photos remembers which one was being decoded, and after two times
    decodes it only if the user asks
    ([large-files.md](../architecture/large-files.md#a-picture-that-fills-the-memory)).
    Of a video, Android's own media process gives the first image
    ([large-files.md](../architecture/large-files.md#thumbnails)).
  - The receivers ignore every action they do not expect.
  - No input is read as serialized Java objects.
- MASWE-0029, deep links: there are none. MASWE-0034 and 0035: there is
  no WebView.
- MASWE-0049, loading code at runtime: there is none (hard rule 1,
  [ADR 0019](../adr/0019-no-webview-no-runtime-code-loading.md)). Rules
  8 and 9 of the APK rules check fail every APK that ships if its code
  names a class loader that reads code, as a class or as text, or calls
  `System.load`, `Runtime.load`, `Runtime.exec` or
  `ProcessBuilder.start`
  ([build.md](../development/build.md#the-webview-and-code-loading-rules)).
- MASWE-0045: as CODE-3.
- What a data app takes in from the server, in `core/sync-client`: a
  page of records is checked as a whole and then record by record, and
  a file is kept only if its length and its hash are the ones its
  sealed record names
  ([sync-protocol.md](../architecture/sync-protocol.md#what-a-reader-checks)).
- What the Sync app takes in:
  - Every answer of the server is read against its own layout, the
    limits of `info` and the limits of the
    [specification](../apps/sync/spec.md). An answer that breaks one is
    a fault. A request follows no redirect, reads at most a set size of
    answer, and is cut after five minutes.
  - Every answer of a data app is read against its layout. One that
    breaks it leaves that app for the run. A data app's name is taken
    only from Android's package name.

### Privacy

**MASVS-PRIVACY-1: The app minimizes access to sensitive data and
resources.**
Status: **Partly met.**

- MASWE-0066, permissions: met for what is built.
  - Every permission is listed with its reason in
    [permissions.md](permissions.md).
  - The APK rules check fails an app that asks for a permission it is
    not allowed.
  - There is no storage permission. Files come through the system
    pickers.
  - The QR code was left out partly to keep the camera permission out of
    every data app ([crypto-design.md](crypto-design.md#the-qr-code)).
  - Every app that uses `core/notify` gets all three of its permissions,
    also an app that needs only notifications (notifications.md, open
    question 3).
  - The app asks for the notification permission on a screen of its
    own: it explains first, then Android asks. Water's is the first
    ([spec.md](../apps/water/spec.md#asking-for-notifications),
    [notifications.md](../architecture/notifications.md#the-permission-and-the-states)).
- MASWE-0073, declared data: met for what is built. See PRIVACY-3.

**MASVS-PRIVACY-2: The app prevents identification of the user.**
Status: **Partly met.**

- MASWE-0067 and 0068, identifiers:
  - There is no account, no advertising ID, no analytics, no crash
    reporter and no Google Play services (hard rule 3).
  - The key ID is the same in every sealed record, every backup and
    every app of one user. It is a stable identifier wherever these go.
    The device signing keys will be stable too.
  - The sync server is the user's own.
- MASWE-0069, functions that protect privacy: met. The system pickers
  take the place of storage permissions. Reminders use alarms on the
  phone, not a push service
  ([ADR 0010](../adr/0010-exact-alarms-and-reminder-storage.md)).
- MASWE-0070, telling the user first: met for what is built. The app
  lock warns before it is turned on. Preview builds warn against real
  words.
- MASWE-0071, defaults: the app lock is off until the user turns it on.
  Blocking screenshots is off by default. While the app lock is on,
  notification text is hidden by default. Nothing syncs until the user
  sets up sync.

**MASVS-PRIVACY-3: The app is transparent about data collection and
usage.**
Status: **Partly met.**

- MASWE-0072, a privacy policy: met. The privacy page,
  [privacy.md](../user/privacy.md), is in the user guide and on the hub
  site, at `/privacy/`. It says what each app
  stores, that data apps have no network permission, what the Sync app
  and its server will see, and that nothing tracks the user.
- MASWE-0073, declared data: met for what is built. The
  [data inventory](data-inventory.md) lists what Catalog, Water,
  Reminders, Tasks, Notes, Budget, Meals, Calendar, Trades, Shelf and
  Repairs store,
  where, and what leaves the phone and how. It is written from the
  code. Each later app adds its part before its first release.
- MASWE-0074, tracking domains: met. Data apps connect nowhere. The hub
  site loads nothing from other sites
  ([site.md](../development/site.md)).
- MASWE-0075, reproducible builds: met. Every release is built twice and
  compared ([ADR 0014](../adr/0014-release-flow-and-reproducible-builds.md)).

**MASVS-PRIVACY-4: The app offers user control over their data.**
Status: **Partly met.**

- MASWE-0076, managing data:
  - The data stays on the phone unless the user sets up sync, makes a
    backup or, in Notes, saves a copy of a file.
  - Backup and restore to a file of the user's choice exist in
    `core/backup`. Water, Reminders, Tasks, Notes, Budget, Meals,
    Calendar, Trades, Shelf and Repairs have the screens
    ([Water's spec](../apps/water/spec.md#backup-and-restore-screens),
    [Reminders' spec](../apps/reminders/spec.md#as-in-water),
    [Tasks' spec](../apps/tasks/spec.md#as-in-water-and-reminders),
    [Notes' spec](../apps/notes/spec.md#backup-contents),
    [Budget's spec](../apps/budget/spec.md#backup-contents),
    [Meals' spec](../apps/meals/spec.md#backup-contents),
    [Calendar's spec](../apps/calendar/spec.md#backup-contents),
    [Trades' spec](../apps/trades/spec.md#backup-contents),
    [Shelf's spec](../apps/shelf/spec.md#backup-contents),
    [Repairs' spec](../apps/repairs/spec.md#backup-contents)). The
    app reads every backup again right after it is written and checks
    everything a restore checks, so a backup that cannot be restored is
    found on the day it is made.
  - Clearing an app's data in Android's settings deletes everything of
    that app, keys included.
  - Deleting from the sync server: one action in the Sync app closes
    the server for every device. That does not delete the synced
    records and files: the user then deletes the server and its storage
    in the Cloudflare dashboard, because no app can
    ([sync-protocol.md](../architecture/sync-protocol.md#deleting-everything-and-moving)).
- MASWE-0077, what is shown: the user chooses whether notifications show
  their text, and whether the app blocks screenshots.
- MASWE-0078, consent: nothing leaves the phone unless the user sets up
  sync or saves a backup. In Notes, **Save a copy** also writes one
  file, not encrypted, to the place the user picks
  ([data-inventory.md](data-inventory.md#notes-appshkriussnotes)).

### Resilience: skipped on purpose

Plan section 10 skips the resilience profile on purpose. It gives no
further reason. All four controls are **Not applied, by decision**.

| Control | What the suite does not do |
|---|---|
| MASVS-RESILIENCE-1: The app validates the integrity of the platform. | No root, emulator or device check (MASWE-0051 to 0054). A phone with a software-only Keystore gets a notice, nothing more. |
| MASVS-RESILIENCE-2: The app implements anti-tampering mechanisms. | No check of its own signature, files or code at runtime (MASWE-0055 to 0058). Android still checks the signature of every update. |
| MASVS-RESILIENCE-3: The app implements anti-static analysis mechanisms. | No obfuscation (MASWE-0059 to 0062). The build never renames classes, because "the code is public, so renaming hides nothing" ([build.md](../development/build.md#the-decision)). The APK rules check depends on it. |
| MASVS-RESILIENCE-4: The app implements anti-dynamic analysis techniques. | No debugger or tool detection (MASWE-0063 to 0065). |

This is not GrapheneOS's hardening. The owner runs every release with
it on: the hardened memory allocator, memory tagging, secure app
spawning and restricted dynamic code loading
([ADR 0039](../adr/0039-no-manual-checklist-for-a-release.md)). It protects the app through the platform. It
is not a resilience control.

## The owner's decisions

The owner's decisions on this page. Each is built into the page above.

| Question | Decision |
|---|---|
| The six deviations from MASVS: unencrypted rows (ADR 0004), the prompt takes the phone's PIN (ADR 0031), a new fingerprint does not invalidate keys, keys change on events only, the Background key works with no prompt while the phone is locked, a phone with no screen lock is allowed | Accepted ([Status words](#status-words)). |
| The points under [Found while writing this page](#found-while-writing-this-page) | Each point says what answers it. Point 5 is an accepted deviation, for the data apps and for the Sync app. Points 6 and 12 are decided with the sync protocol. The CAA records of point 10 are Open. |
| Required checks | The emulator job for Android 15 is required. The job for Android 17 is not. Whether it becomes required is an open point with no date: the owner decides it when asking for it ([ci.md](../development/ci.md#the-emulator-jobs)). |
| The seventh deviation | No forced update (MASVS-CODE-2). Accepted, for the data apps and, decided again, for the Sync app. |
| The name of Claude's machine account | `shkriuss-bot`. Recorded in [working-with-claude.md](../development/working-with-claude.md#claude). |
| MASVS-CODE-1 | **Met.** The overlay gaps that remain are deviations under PLATFORM-3, not CODE-1. |
| The deviations for overlays and accessibility services: the lock screen is not marked and takes a tap under another app's window; a partly covered screen is not refused; the other screens of the apps get no protection against other apps | Accepted ([PLATFORM-3](#platform)). |
| The accessibility marking | It stays. TalkBack still reads every label with it on. [ADR 0033](../adr/0033-hide-overlay-windows-for-the-security-screens.md) is accepted. |
| Point 4: how dependencies are checked for known vulnerabilities | A workflow of the project, Dependency graph, with dependency verification on. The job that runs Gradle has no write token; the job that sends the list runs no code of the build. Only on pushes to `main` and by hand, never on pull requests, and with no new action. The owner turns on the dependency graph and Dependabot alerts. Automatic dependency submission, Dependabot security updates and version updates stay off ([CODE-3](#code)). [Before and after a release](../development/release.md#before-and-after-a-release) asks that no alert is open. |
| Points 9 and 10: the owner's accounts and the domain | Seven rules, three of them for the domain, and no details ([The rules](#the-rules-for-the-owners-accounts-and-the-domain)). The domain has no CAA record: that stays Open. |
| Reminders that reach a watch | A known problem, decided after the release of Water 1.0.0 ([Other apps on the phone](#other-apps-on-the-phone), "What does not", point 2). |

## Open questions

Everything this page marks Open. None is decided here.

### Open in other pages

Water:

1. Done: a check that every screen is behind the app lock's
   gate
   ([security-screens.md](../architecture/security-screens.md#every-screen-is-behind-the-gate)).
2. Done: the screen that asks for the notification
   permission, in Water
   ([spec.md](../apps/water/spec.md#asking-for-notifications)). The
   buttons on a reminder ask for the phone's unlock and carry no text
   ([ADR 0034](../adr/0034-notification-buttons.md)).
3. Done: when the app checks a backup. After every backup,
   by itself, and before every restore (owner's decision;
   [backup-format.md](../architecture/backup-format.md#open-questions),
   question 2). No service keeps a long backup running once the app
   has left the screen, also not for large files
   ([large-files.md](../architecture/large-files.md#long-work)). Water
   stores no files.
4. Done: the data inventory, what data each app stores, and
   where ([data-inventory.md](data-inventory.md)).
5. Reminders on a GrapheneOS phone: after a restart, in a second
   profile and in Private Space. Closed. Water's reminders behave as
   [Limits of Android](../architecture/notifications.md#limits-of-android)
   says. Before the first unlock after a restart, while a profile is
   stopped and while Private Space is locked, nothing runs and nothing
   shows. Once they run again, a missed reminder is skipped and the next
   one comes at its time. A profile in the background shows its own
   reminders, and passes them to the current user only with **Send
   notifications to current user** on
   ([notifications.md](../architecture/notifications.md#open),
   question 4).
6. Done: the check that every app that uses `core/security`
   requests `USE_BIOMETRIC` and `HIDE_OVERLAY_WINDOWS`, in the APK rules
   check
   ([build.md](../development/build.md#the-security-screens-rule),
   [ADR 0033](../adr/0033-hide-overlay-windows-for-the-security-screens.md)).

The first app that stores files, Notes:

7. Done: how an app shows files whose keys were given up. Notes keeps
   their rows, with "This file can no longer be opened" and **Remove**
   ([Notes' spec](../apps/notes/spec.md#files-that-cannot-be-opened);
   [crypto-design.md](crypto-design.md#open-questions), question 13).
8. Done: one snapshot of records and files in a backup
   ([Notes' spec](../apps/notes/spec.md#writing), point 3;
   [backup-format.md](../architecture/backup-format.md#open-questions),
   question 4).

The handover between apps:

9. Decided ([ADR 0041](../adr/0041-the-handover-between-apps.md)).
   How the apps on a phone take a new recovery key, also through the
   handover, is decided in outline
   ([sync-protocol.md](../architecture/sync-protocol.md#a-new-recovery-key)). Its screens are
   open.

Sync:

10. The protocol. The server, what each data app does
    (`core/sync-client`), the courier provider of each data app and the
    Sync app are built, and Water, Reminders, Tasks, Notes, Budget,
    Meals, Calendar and Trades sync
    ([sync-protocol.md](../architecture/sync-protocol.md),
    [ADR 0009](../adr/0009-sync-protocol-and-server.md)). Open there:
    a proof that the server held nothing back, and the other points
    under its [open questions](../architecture/sync-protocol.md#open-questions).
11. The courier interface between the data apps and the Sync app.
    Decided
    ([ADR 0005](../adr/0005-no-network-permission-in-data-apps.md)).
12. A new recovery key. Decided in outline
    ([sync-protocol.md](../architecture/sync-protocol.md#a-new-recovery-key)). Open: its screens,
    and repair once a keyset holds keys of two recovery keys
    ([crypto-design.md](crypto-design.md#open-questions), question
    14). A backup made with an older key opens in an app that still
    holds that key.
13. The sync signing key. Decided
    ([crypto-design.md](crypto-design.md#sync-keys)).
14. The largest sealed record, and file ciphertext stored unchecked
    until it is opened. Decided
    ([crypto-design.md](crypto-design.md#open-questions), questions 8
    and 9).
15. Ties, purged deletion markers and old backups, and one encoding for
    records in backups and in sync. Decided
    ([sync-protocol.md](../architecture/sync-protocol.md#conflict-rules),
    [Deletion markers](../architecture/sync-protocol.md#deletion-markers),
    [The sealed record](../architecture/sync-protocol.md#the-sealed-record)).
16. A notification that is not a reminder, for example in the Sync app
    ([notifications.md](../architecture/notifications.md#open),
    question 3). Decided for the Sync app's first version: none
    ([its specification](../apps/sync/spec.md#decided-by-the-owner),
    point 2).
17. The QR code for the words. Decided again with sync: words only
    ([crypto-design.md](crypto-design.md#the-qr-code)).

Other:

18. An opt-in mode that keeps reminder times and a generic title
    readable before the first unlock. Deferred, not rejected
    ([ADR 0010](../adr/0010-exact-alarms-and-reminder-storage.md),
    point 5).
19. The rehearsal of restoring and rotating the signing key, and the
    decision record a rotation needs
    ([ADR 0013](../adr/0013-signing-key-custody-and-rotation.md)).
    **Done**: the rehearsal
    ([signing-key-rehearsal.md](../development/signing-key-rehearsal.md)),
    which passed in every part
    ([What the rehearsal showed](../development/signing-key-rehearsal.md#what-the-rehearsal-showed)),
    and the records [ADR 0037](../adr/0037-signing-key-rotation.md) and
    [ADR 0038](../adr/0038-a-stolen-signing-key.md), both accepted.
20. Whether the emulator job for Android 17 becomes required (no date:
    the owner decides it when asking for it), and the unpinned images
    ([ADR 0028](../adr/0028-instrumented-tests-own-runner-and-shell-steps.md)).
21. The path of any signing configuration inside the Gradle project
    ([CODEOWNERS](../../.github/CODEOWNERS)).
22. Code scanning for Kotlin
    ([plan section 17](../plan/PLAN.md#17-to-confirm-in-phase-0)).
23. A `rotate` action in signing-ceremony, before a real rotation. It
    must also make and back up the new key, because the ceremony's
    `create` refuses while a backup exists
    ([ADR 0037](../adr/0037-signing-key-rotation.md);
    [signing-key-rehearsal.md](../development/signing-key-rehearsal.md#open-points),
    point 1).
24. Whether, and when, the old key's right to hand over installed apps is
    turned off after a rotation
    ([ADR 0037](../adr/0037-signing-key-rotation.md)).
25. What users do about their recovery key, if a harmful update ran on
    their phone ([ADR 0038](../adr/0038-a-stolen-signing-key.md)).
26. Build code that is not owner-only, a build file, a convention plugin
    or `android/gradlew`, can turn dependency verification off or choose
    which Gradle runs
    ([ci.md](../development/ci.md#verification-settings)).

### Found while writing this page

Each point says what answers it. A point with no answer yet says what
decides it, and stays Open until then. Other pages refer to these
points by their numbers.

1. A build check that every app turns Android's own backup and device
   transfer off (STORAGE-2).
   **Done**: rule 6 of the APK rules check
   ([build.md](../development/build.md#the-backup-rule)).
2. A build check against a WebView and code loaded at runtime (hard
   rule 1; PLATFORM-2, CODE-4).
   **Done**: rules 7 to 9 of the APK rules check, on the APKs that ship
   ([build.md](../development/build.md#the-webview-and-code-loading-rules)).
   They do not see a class name put together at run time; review keeps
   that. No library that ships today trips them. In the debug APK, which
   never ships, `androidx.core` names `WebView`; the owner decided that
   the rules run on the APKs that ship only.
3. A build check against logging in every module, not only in
   `core/crypto` (STORAGE-2).
   **Done**: the logging check, for the main code of every module
   ([build.md](../development/build.md#logging-check)). It does not see
   a call made through reflection; review keeps that.
4. How the dependencies are checked for known vulnerabilities (CODE-3).
   **Done**: the workflow Dependency graph, with dependency verification
   on, and Dependabot alerts. GitHub's automatic dependency submission
   stays off, because it builds with dependency verification turned off
   and with a plugin from the Gradle Plugin Portal ([CODE-3](#code)).
   The owner turns on the dependency graph and Dependabot alerts
   ([ci.md](../development/ci.md#dependency-graph)).
5. Whether there is a way to make users update (CODE-2).
   **Decided: no forced update.** Data apps have no network, and
   updates come through Obtainium. An accepted deviation.
   **Decided again for the Sync app: no forced update.** It checks
   versions only with the user's own server
   ([sync-protocol.md](../architecture/sync-protocol.md#versions)).
6. The Sync app's TLS settings, and whether it pins the server
   (NETWORK-1 and NETWORK-2).
   **Decided**: HTTPS only, no cleartext, only the certificate
   authorities built into Android, no redirect, and no pin
   ([sync-protocol.md](../architecture/sync-protocol.md#the-connection)).
7. Protection against overlays, and marking views as sensitive for
   accessibility services (PLATFORM-3, CODE-1).
   **Done**, as the owner decided
   ([security-screens.md](../architecture/security-screens.md#overlays-and-accessibility-services)):
   - The eight screens of `core/security` hide other apps' windows. They
     ignore a tap under another app's window. They speak only to
     accessibility tools.
   - Their dialogs take the same.
   - The lock screen hides other apps' windows while the app is locked.
   - The permission `HIDE_OVERLAY_WINDOWS` has
     [ADR 0033](../adr/0033-hide-overlay-windows-for-the-security-screens.md).
   - What is not done is an accepted deviation under [PLATFORM-3](#platform).
   - The APK rules check makes sure that each app with these screens
     requests the permission.
8. A privacy policy page (PRIVACY-3).
   **Done**: [privacy.md](../user/privacy.md), also at `/privacy/` on
   the hub site.
9. How the owner's GitHub and Cloudflare accounts are protected, for
   example by a second factor.
   The owner checks their accounts themselves. Only the rules go into
   the repository, no details of the accounts.
   **Done**: four rules
   ([The rules for the owner's accounts and the domain](#the-rules-for-the-owners-accounts-and-the-domain)).
10. The domain's registrar lock, DNSSEC and CAA records.
    As point 9, the owner checks the domain themselves.
    **Done**: three rules, in the same section: the registrar lock,
    DNSSEC and the registrar account. CAA records stay Open: none is
    set.
11. What to do if the signing key is stolen.
    **Done**: [ADR 0037](../adr/0037-signing-key-rotation.md) (a
    rotation) and [ADR 0038](../adr/0038-a-stolen-signing-key.md) (a
    stolen key), both accepted, and the restore and rotation rehearsal
    with a throwaway key (ADR 0013, point 8) in
    [signing-key-rehearsal.md](../development/signing-key-rehearsal.md),
    which passed in every part
    ([What the rehearsal showed](../development/signing-key-rehearsal.md#what-the-rehearsal-showed)).
12. Whether the recovery words alone can add a device to the sync
    server.
    **Decided: no.** A new device needs the words and a one-time code,
    which a device that is in shows, or which the user saves in the
    Cloudflare dashboard
    ([sync-protocol.md](../architecture/sync-protocol.md#joining)).
13. Whether MASWE-0025, non-repudiation, applies now that an app syncs
    to the user's own server (AUTH-3). The owner decides. Open.
