# Emulator tests

Tests that need a real Android run on an emulator in GitHub Actions.
They are called instrumented tests. Eight modules have them:
`core/crypto`, for the hardware keys, `core/notify`, for alarms and
notifications, `core/sync-client`, for the courier interface between two
processes, `core/photos`, for the decoding of pictures, the stored photo
and the thumbnails, `feature/notes`, for Notes at its limits on a real Android heap,
for the words of a wiped note and for stored texts, `feature/photos`,
for the time of a photo, and the apps Sync and Water, for the courier
interface between two apps.

Emulator tests run only in GitHub Actions. The cloud environment has no
KVM, so it cannot run an emulator ([cloud-environment.md](cloud-environment.md)).
In a cloud session Claude can only build the test APK, which shows that
the tests compile.

## At a glance

| Part | Choice |
|---|---|
| Where | The job "Emulator" in [`ci.yml`](../../.github/workflows/ci.yml), on every pull request and every push to `main` ([ci.md](ci.md#job-emulator)) |
| Android versions | 15 (API 35, the minimum) and 17 (API 37, the newest image) |
| System images | AOSP only: `system-images;android-<level>;default;x86_64`. No Google APIs, no Google Play. |
| How the emulator starts | Shell steps with `sdkmanager`, `avdmanager`, `emulator` and `adb`. No action. |
| Test runner | The project's own, `InstrumentedTestRunner` in `core/testing`, on Android's `Instrumentation` and JUnit 4 |
| Test libraries | None added |
| Decision | [ADR 0028](../adr/0028-instrumented-tests-own-runner-and-shell-steps.md) |
| Required checks | Android 15. Not Android 17, for now ([Decided](#decided)). |

## How a module gets instrumented tests

1. Apply the plugin `shkriuss.android.instrumented-test` in the module's
   build file, after its other plugins.
2. Write JUnit 4 tests in `src/androidTest/kotlin/`, in the module's own
   package.
3. List every test class in a JUnit suite named `InstrumentedTests` in
   that package. The runner runs this one class. A test class that is not
   listed would not run, so `./gradlew check` fails for it and names it
   ([build.md](build.md#instrumented-test-suite-check)). The same goes
   for a test class in `src/sharedTest/`.
4. Reach the emulator through `TestDevice` in `core/testing`:
   - `TestDevice.context`: the context of the test APK, or in an app
     module, of the app itself.
   - `TestDevice.instrumentation`: to start a screen, or to run something
     on the main thread.
   - `TestDevice.shell("...")`: runs a command as the shell user, as
     `adb shell` would. That is how a test sets the screen lock or
     presses a key.
   - `TestDevice.note("...")`: writes a line that starts with `NOTE` into
     the run's output, for facts that differ between Android versions.
5. A test that needs no emulator, but whose answer could differ on a
   real Android, goes into `src/sharedTest/kotlin/`. It runs on the JVM
   with the unit tests and on the emulator.
6. The job finds the module by its folder `src/androidTest/`. Nothing in
   `ci.yml` changes. Keep the suite in that folder: `./gradlew check`
   fails for a module with the plugin whose suite is elsewhere, or that
   has no tests.

A library's test APK holds the library and its tests, and is its own app
on the emulator. An app's test APK holds only the tests. They run inside
the app, as the app: Android gives each call they make the app's own
package name and certificate. So the job also builds the debug APK of
each app module with instrumented tests, and installs it before the test
APKs. Two apps have them, Sync and Water
([Between two apps](#between-two-apps)).

## What the runner writes

One line when a test starts and one when it ends:

```text
START HardwareKeysTest.aChangedBlobIsRefused
OK    HardwareKeysTest.aChangedBlobIsRefused (0 s)
```

- `OK`: the test passed.
- `FAIL`: the test failed. Its stack trace stands above the line.
- `SKIP`: the test cannot run here, for example a test of the clock
  when Android takes none of the commands that set it. The line above
  says why. A class skipped as a whole, in `@BeforeClass`, has one line
  `SKIP  <Class> (every test of the class)`.
- `NOTE`: something the test wrote down.

The last line is `INSTRUMENTED_TESTS_PASSED` if at least one test ran to
its end without `SKIP`, and none failed. A skipped class does not count
against the tests that passed. It is `INSTRUMENTED_TESTS_FAILED`
otherwise, also when every test was skipped. The job reads only the last
line that is not empty. It passes only when that line is
`INSTRUMENTED_TESTS_PASSED` and no other line is, so a test's own text
cannot make a run pass.

The same lines go to Android's log under the tag `InstrumentedTests`.

## The tests of the hardware keys

`core/crypto` has unit tests on the JVM. No Android Keystore exists
there, so those tests use a software stand-in for the hardware keys. The
class that talks to the real Keystore, `AndroidHardwareKeys`, meets a
real Keystore only in the tests below. On the JVM, `ShkCryptoTest`
checks what it does where no Keystore answers
([build.md](build.md#unit-tests)). The tests
below are item 9 of
"What the tests must cover" in
[crypto-design.md](../security/crypto-design.md#what-the-tests-must-cover).

The test APK is an app of the suite on the emulator, with the app name
`water`. Its hardware keys are in the emulator's Keystore, and its keyset
files are in its own no-backup files folder, exactly where an app's are.

| Test class | What it checks |
|---|---|
| `HardwareKeysTest` | A key that needs no prompt: it exists from when it is made until it is deleted, and the list shows it. It wraps and opens with the layout of kind 5, with a new IV each time. A changed blob, other associated data and another key's blob are "damaged or changed". A key that does not exist is "gone". A key that needs the prompt cannot be made without a screen lock. The security level is read. A new key gets the next number. At start, a key that no keyset file names is deleted. The Sync app's device key: it is made, signs with SHA-256 so that its public key checks the signature, and is deleted. One that does not exist is "gone". The cleanup at start leaves device keys alone, and the Sync app deletes all but the one it keeps. |
| `UnlockedKeyTest` | The Unlocked key wraps `backup` and `file-key`. It is made and used without a screen lock. While the emulator is locked it is "not usable now" and not gone, and the Background key works. So does the Sync app's device key: it signs, and its public key from before the lock checks the signature. Records are sealed and opened while the emulator is locked; backup and files wait. |
| `ScreenLockChangesTest` | The table "When things change": the screen lock is set, changed, removed and set again. After each step every key is there or gone as the table says, and the keys that need no prompt still open their blobs. The Sync app's device key stays through every step, and its public key from the start checks each signature. |
| `SystemPromptTest` | The Lock key and the Recovery guard through Android's own system prompt, answered with the PIN. The recovery key is kept and shown again. A key that needs the prompt still works after the screen lock is changed. One prompt serves one use. Without the prompt nothing is stored. A changed keyset file is "damaged or changed" after the prompt. Associated data given before the prompt is refused. The app lock is turned on, unlocked and turned off. |
| `ScreenLockRemovedTest` | After the screen lock is removed. App lock off: files, records and backup go on, the kept recovery key is lost, and the words make the app a keeper again once a screen lock is set. App lock on: the app lock is reset, the files are closed, and the recovery words open them again. An app that was unlocked at that moment keeps its files without the words. |
| `TinkOnAndroidTest` | Tink finds Android's own provider and no Play services provider. |
| `RefusedCertificatesTest` | From `src/sharedTest/`, as on the JVM too: the reasons Android's own check gives when it refuses a server's certificate that has expired, is not valid yet, has an authority that has expired, or has an unknown authority, also when that is only a second way beside a trusted one. The Sync app picks its words by them ([spec.md](../apps/sync/spec.md#problems), point 2). The certificates are made for the test, and it makes no connection. |
| `DesignVectorsTest`, `PublishedVectorsTest`, `RecoveryWordsTest`, `KeysetFilesTest`, `SyncVectorsTest` | The same classes as on the JVM, from `src/sharedTest/`: every vector with Tink's Android code path, the Sync vectors too, the word list loaded from inside an APK, and the keyset files replaced on a real Android file system. |

How the tests reach what an app cannot:

- **The screen lock.** `ScreenLock` runs Android's `locksettings` command
  as the shell user. The lock is a PIN.
- **Locking and unlocking the emulator.** A key press turns the screen
  off. To unlock, the test wakes the screen, waits until the lock screen's
  PIN view is ready, and types the PIN as for the system prompt below.
  - Android 17 marks that view as a password, not as editable. It counts
    as the PIN field all the same, and its dots are counted.
- **The system prompt.** `SystemPrompt` opens an empty screen of the test
  APK, shows Android's `BiometricPrompt` with the step's `CryptoObject`,
  waits until the PIN screen is in front, and types the PIN with
  `PinScreen`. The emulator has no fingerprint enrolled, so Android asks
  for the PIN at once.
  - It types nothing until the PIN screen is ready. In a field, that is
    once the field has the focus, is enabled and is empty. Android gives
    keys only to the view with the focus, so keys typed earlier are lost.
    With no field, it types only when a number pad (Android 17) of ten
    buttons is in front.
  - It presses Enter only when the screen counts as many digits as the
    PIN. A field counts its dots. A number pad shows no dots to the test,
    but for each digit added or deleted it sends an accessibility event
    with the count, which the test reads. Otherwise it deletes what was
    typed and types again, three times at most. If what was typed cannot
    be deleted, it stops. So a wrong PIN is never tried.
  - When it types nothing or does not press Enter, the test fails with
    Android's own answer, if one came, and otherwise with the reason.
  - A prompt that did not succeed is cancelled, so that it does not stay
    in front of the next one.

### What the tests showed

The tests run on AOSP emulators with Android 15 and 17.

Android behaves as
[crypto-design.md](../security/crypto-design.md) says, on every version.

| What | Result |
|---|---|
| Making and using each kind of key | Works. The Background key and the Unlocked key wrap and open. The Lock key and the Recovery guard do so through the prompt. |
| The layout of kind 5 | As the page says: a 12-byte IV that the Keystore picks, new each time, then the ciphertext and a 16-byte tag. For a key that needs the prompt, the IV is read from the cipher after encrypting. |
| "Does this key exist" | `KeyStore.getKey` answers "not found" for a key that was never made, that was deleted, and that Android deleted with the screen lock. Deleting a key that does not exist is not an error. |
| The list of keys | `KeyStore.aliases` shows each key from when it is made until it is gone. |
| Which failure is which | A changed blob, other associated data and another key's blob arrive as "damaged or changed", also after the prompt. A key that does not exist is "gone". The Unlocked key on a locked emulator is "not usable now", and still exists. |
| A key that needs the prompt, with no screen lock | Cannot be made. Android refuses. |
| A key that needs the prompt, with no fingerprint | Can be made. The prompt asks for the PIN. |
| Screen lock set | Nothing changes for the keys that exist. |
| Screen lock changed | Every key stays. A Recovery guard made before the change opens its keyset after it, with the new PIN. |
| Screen lock removed | The Lock key and the Recovery guard are deleted at once. The Background key and the Unlocked key stay and open their blobs. |
| Screen lock set again | The deleted keys do not come back. New ones can be made. |
| The Unlocked key | Made and used with no screen lock. Refused while the emulator is locked, and usable again after it is unlocked. The Background key works while the emulator is locked. |
| The order of calls for the prompt | Works as the page says: start the cipher, show the prompt, then give the associated data and finish. |
| Without the prompt | The last step fails. Nothing is stored, and the new key is deleted. |
| Associated data before the prompt | Android does not complain at that call. The operation is lost all the same: it fails at its last step, also after a prompt that succeeded. |
| One prompt, one use | A second cipher of the same key is not opened by the first prompt. |
| The app lock | Turned on with one prompt of the new Lock key. The old key that wrapped `file-key` is deleted. After a new start the app is locked: records work, files do not. One prompt unlocks. Turning it off needs no prompt and deletes the Lock key. |
| Screen lock removed, app lock off | Files, records and backup go on. The app no longer keeps the recovery key. With a new screen lock and the words, it keeps it again. |
| Screen lock removed, app lock on | The app lock is reset and the files are closed. Records and backup go on. The recovery words open the files again. |
| Screen lock removed while the app is unlocked | The app stores `file-key` under a key that needs no prompt at once. The files stay open with no words. |
| A key that no keyset file names | Deleted at the app's next start. The keys that files name stay. |
| The security level | `KeyInfo` says software on every emulator. The app shows that as "not protected by hardware". |
| Tink on Android | Every vector passes. Java's vendor name is "The Android Project", Android's own provider `AndroidOpenSSL` is there, and no Play services provider. |
| The word list | Loads from inside the test APK, with the right hash. |
| Keyset files | Written, flushed, renamed and the folder flushed, on Android's own file system. |

No test gets `KeyPermanentlyInvalidatedException`. After the screen
lock is removed, the keys are simply not found.

The emulators start in about half a minute, and the tests take about one
minute. A whole job takes four to five minutes.

#### What the job and the tests work around

Four faults of the runner and the emulator images. None of them is about
the Keystore.

1. **Where the emulator's files are.** On GitHub's runner `avdmanager`
   and `emulator` look in different folders. The job names one folder to
   both, with `ANDROID_AVD_HOME`.
2. **The emulator's program with a window** needs a sound library,
   `libpulse`, which the runner does not have. The job starts only the
   windowless program, with `-no-window`. Even asking the emulator for
   its version starts the other one.
3. **Android 17 crashes when a screen of the tests closes.** Android
   saves a picture of a task for the recent-apps view when the task is
   hidden or closed. On the Android 17 image, saving it aborts Android's
   system process, inside the emulator's graphics driver:
   `mapper.ranchu.so`, "Assertion failed:
   !rcEnc->featureInfo()->hasReadColorBufferDma". Four other graphics
   settings of the emulator do not help: `-gpu lavapipe`,
   `-gpu swangle_indirect`, `-gpu auto` and `-feature -GLDMA`. With
   `-gpu lavapipe` the same crash comes, and with `-feature -GLDMA` the
   emulator itself dies at the same moment. Android 15 does not have
   this fault.
   - What the tests do about it: `SystemPrompt` opens its one empty
     screen at the first prompt and leaves it open until the run ends.
     It is never closed and never hidden.
   - So the emulator may be locked only before the first prompt.
     `ScreenLock.lockPhone` checks this, and the suite runs
     `UnlockedKeyTest` before the prompt tests.
   - No test is left out or weakened for it. All of them run on
     Android 17.
   - It is a fault of the emulator image, revision 6 of
     `system-images;android-37.0;default;x86_64`, with emulator 37.2.13.
     A later revision may fix it. The tests can stay as they are.
4. **Android 17's system prompt asks for the PIN on a number pad**, not
   in a text field. `PinScreen` waits for either before it types. The
   pad has ten buttons, and its dots are not in what the test can read.
   So the test counts the digits from the pad's accessibility events.
   Android 17's lock screen has a number pad too, but also a PIN view
   marked as a password, which `PinScreen` reads as the field.

## The tests of `core/notify`

`core/notify` has unit tests on the JVM. There the clock is the test's
own, and Robolectric stands in for Android's alarms
([notifications.md](../architecture/notifications.md#tests)).
The tests below use the real `AlarmManager` and `NotificationManager`,
and the emulator's own clock.

The test APK is set up as an app with reminders is. Its app class,
`DeviceApp`, is a `NotifyHost` and starts `Notify`, with a button
handler. The three permissions and the three receivers come from the
module's manifest.

| Test class | What it checks |
|---|---|
| `PermissionOnAndroidTest` | A newly installed app shows no notifications, and the state is "never asked". After the answer "no" it is "denied". After the permission is granted it is "ready". The app has the three permissions of the module's manifest and no other. `Notify.start` made the channel, with its name, description and importance. |
| `AlarmsOnAndroidTest` | Android allows exact alarms with `USE_EXACT_ALARM`, without asking the user. An alarm set seven seconds ahead fires, not before its time, through the receiver that is not exported, and the app's notification is shown. Two alarms with two ids both fire. An alarm that is no longer wanted does not fire. An alarm whose time has passed fires within seconds. |
| `ButtonsOnAndroidTest` | Android takes a notification with two buttons, and each asks for the phone's unlock. The pending intent of a button reaches the receiver that is not exported, and the app gets the press with the key, the action, the time and the value. |
| `ClockChangesOnAndroidTest` | The time zone is changed: Android tells the receiver, and the app is asked for its alarms again. The clock is set eleven minutes ahead: an alarm that is now due fires, and the app is asked again. |

How the tests reach what an app cannot:

- **The permission.** The test grants `POST_NOTIFICATIONS` through
  Android's `UiAutomation`, as the user's "Allow" would. It never takes
  it back: Android stops an app whose permission is taken away.
- **The clock and the time zone.** An app cannot set them. The test
  asks Android as the shell user. The commands differ between Android
  versions. So the test tries the ones it knows, checks the effect, and
  writes a `NOTE` with the one that worked. Where none works, the test
  is skipped, and the run says `SKIP`. Afterwards the test puts the
  clock and the time zone back.
- **The order.** `PermissionOnAndroidTest` runs first, because it needs
  an app that was never asked. `ClockChangesOnAndroidTest` runs last,
  because it moves the clock.

### What the notify tests showed

The tests run on AOSP emulators with Android 15 and 17. All of them
pass on both. On Android 17 they get to their end only
because the job waits for Android
([below](#android-17-the-job-waits-for-android)).

Android behaves the same on every version.

| What | Result |
|---|---|
| A newly installed app | Android shows none of its notifications, and the state is "never asked". |
| The permission is granted | Android shows notifications at once. The state is "ready". |
| The permissions of the test APK | Exactly the three of the module's manifest. No library added another. |
| The channel | Made by `Notify.start`, with its name, description and importance. |
| Exact alarms with `USE_EXACT_ALARM` | `AlarmManager.canScheduleExactAlarms` is true. The user is not asked. |
| The receivers, which are not exported | Android reaches both: the alarm's own broadcast, `TIME_SET` and `TIMEZONE_CHANGED`. |
| An alarm fires | The app's handler runs, never before the alarm's time, and the notification is shown with the alarm's time. |
| **How exact an alarm is** | An alarm set 7 seconds ahead reaches the app's handler at its time or later, never before, within the test's wait of 30 seconds. The test writes the delay into the log. |
| **The shortest wait** | Android fires no alarm sooner than 5 seconds after it was set. This is Android's own limit for every app. An alarm whose time has passed fires within the test's wait, and the test writes into the log how long after it was set. |
| **Two alarms that are due together** | They can arrive in either order. The handler runs once for each. The test writes into the log when they came in the other order. |
| An alarm that is no longer wanted | Does not fire. |
| The clock is set eleven minutes ahead | `cmd alarm set-time` sets it. Android fires the alarm that is now due and sends `TIME_SET`. The app is asked for its alarms once for each. |
| The time zone is changed | `cmd alarm set-timezone` sets it. Android sends `TIMEZONE_CHANGED`, and the app is asked for its alarms again. |

The tests set their alarms seven seconds ahead, so that they measure
the alarm and not the 5 seconds. Because of the 5 seconds, a sync after
a change in the app leaves alone an alarm that already waits at Android
([notifications.md](../architecture/notifications.md#how-alarms-are-kept-right)).

#### Android 17: the job waits for Android

On the Android 17 image, without a wait, the tests of `core/notify` are
stopped after a few tests, with "INSTRUMENTATION_ABORTED: System has
crashed".

- The cause is fault 3 of
  [What the job and the tests work around](#what-the-job-and-the-tests-work-around).
  The tests of `core/crypto` leave their one screen open until their
  run ends. When the run ends the screen closes, and Android's system
  process aborts in `TaskSnapshotPersister`, 0.2 seconds later. Android
  then starts again by itself.
- The job runs the test APKs in the order of their names, and
  `core/notify` comes second.
- Nothing in `core/notify` can prevent it. Its tests are stopped from
  outside.
- The fix is in the job, and the owner asked for it: before each test
  APK after the first, the job waits until Android answers again
  ([ci.md](ci.md#job-emulator), step 9). The wait has a limit, and the
  log says when Android started again.
- No test is left out or changed for it.

What the log says with the wait:

| Android | What the log says | The tests of `core/notify` |
|---|---|---|
| 15 | "Waited 10 seconds before the next test APK. Android did not start again." | All pass. |
| 17 | A warning: "Android 17 started again after the tests of `app.shkriuss.core.crypto.test` ... The job waited 20 seconds until it answered." | All pass. |

- On Android 17, Android answers again within the first 10 seconds
  after the crash. The other 10 seconds are the pause the job adds
  after a restart.
- The wait makes each job about 10 seconds longer, and about 20 on
  Android 17.
- The warning shows on the page of the run, above the jobs. It shows
  on every run for as long as the Android 17 image has this fault. If
  a later image fixes it, the warning stops by itself.

## The tests of Notes at its limits

`feature/notes` has three tests on the emulator, in
`NotesAtTheLimitsTest`. The unit tests of Notes run on the heap of the
build's own machine, which is far larger than the heap Android gives an
app. So they cannot show that Notes holds too much in memory. These
tests can.

The first two each store 5,000 notes, the most that Notes makes
([spec.md](../apps/notes/spec.md#limits-and-defaults)), in Notes' own
database, opened as the app opens it. The file records have no streams.

1. **More text than the heap holds.** So many of the notes have a text
   of 100,000 characters that these texts are a tenth larger than the
   heap, `Runtime.maxMemory()`. The others have a short text. Each note
   has 20 files: 100,000 file records, each with a name of 255
   characters and the shortest key.
2. **More file keys than the heap holds.** Each note has so many files,
   each with the longest key of 1,024 bytes, that the keys are at least
   a tenth larger than the heap. On a heap of 201 MB that is 44 files
   for each note: 220,000 file records. A restore can bring a note more
   than 20 files. The names are short, which keeps the database small.

Each has a database of its own, so a failure says which of the two did
not fit in memory.

What each test then runs, as Notes does:

1. The list, to its first rows: every note has its row and its number
   of files.
2. A search for a word at the end of every long text, and a search for
   the start of the name of one file.
3. A backup, into a sink that only counts: every record is listed, and
   every stream is counted as left out.
4. The read of the move of the file keys.
5. The sweep, after the first 200 notes were marked deleted: it wipes
   them and their files. In the first test these are long notes.

Code that holds every text, or every file record, in memory at once
runs out of memory, and the run fails. If that happens in the list or
in a search, `java.lang.OutOfMemoryError` is in Android's log, the
process of the tests ends, and the later steps do not run.

The list and each search also have a limit of time: a test fails when
the list takes more than 10 seconds or a search more than 40. On the
emulator the list takes about 1 second and a search 2 to 11 seconds,
so the limits leave room for a slow runner. They guard the speed. Notes
makes a row from the start of its note's text, and in a search it
lower-cases a text once. Code that works through the whole of every
text takes 17 to 62 seconds for the list here, and 80 to 296 for a
search.

A test fails, and stores nothing, when it cannot store more than the
heap holds: when 5,000 notes are not enough text for this heap, or when
the emulator has too little room. With less it would pass and show
nothing.

The third test stores 5,000 notes, each with a title of 200 "a" and a
text of 1,000, as a restore can bring them. It searches for "a", then
for "A", and clears the search. Every row matches at every character
of its title and its text. A row keeps no place of a match, only its
line: one place for each match would be six million for the list, and
twelve million while the second search replaced the first. The list
and each search have the same limits of time. The test fails, and
stores nothing, on a heap of 288 MB or more: twelve million places, at
24 bytes each at the least, would fit there, and the test would show
nothing.

The first two tests write a `NOTE` with the heap and the room of the
emulator, and one with what they store. The third writes one with the
heap. Each writes one with the seconds of each step.

## The test of wiped words

`WipedWordsTest` in `feature/notes` checks two things that depend on the
SQLite of the phone. Each Android version has its own, and the unit tests
run on Robolectric's.

1. **No word of a wiped note stays in the files of the database**
   ([ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md#the-file-is-written-anew)).
   The test writes, edits and wipes notes in an order that leaves an old
   copy of a wiped text in the database file. Then Notes' own sweep runs.
   After it, no file of the database holds the word, and every other note
   is as it was. The run's output says whether this Android's SQLite left
   the old copy: if a later one does not, the test still passes.
2. **SQLite keeps what is temporary in memory.** So the file that is
   written anew leaves no words in another file on the way. Android builds
   SQLite with `TEMP_STORE=3`, but also so that it does not tell its
   options. So the test fills a large temporary table and looks at the
   files that the app has open: a temporary file would be among them.

It covers every app that wipes, because the code is in `core/data`.

## The test of stored texts

`StoredTextOnAndroidTest` in `feature/notes` stores texts that SQLite on
its own changes, such as one that starts with U+FEFF, and reads them
back: each is as the app gave it
([ADR 0061](../adr/0061-texts-that-sqlite-stored-in-another-form.md)).
The run's output says how many of them this Android's SQLite changes when
nobody takes care of it. It covers every app, because the code is in
`core/data`. A second test checks that the repair of older texts looks for
every character that this Android counts as a space: Android 15 and 16
count U+180E, and Android 17 does not.

## The tests of the stored photo

`core/photos` has two tests on the emulator, in
`StoredPhotoOnAndroidTest`. An "Ultra HDR" photo holds a gain map: a
second, smaller image of the same scene. Android reads it with the
photo and writes it into a JPEG made of that photo, with metadata of
its own. Robolectric does neither, so the unit tests cannot show that
the stored photo drops it
([Meals' spec.md](../apps/meals/spec.md#making-the-stored-photo),
point 3).

Each test makes a photo with a gain map, and checks first that Android
reads the gain map from it. Without that check, the test would pass
and show nothing. Then it makes the stored photo. Android must find
no gain map in it, and its bytes must not name one. One photo keeps its
size, and the other is made smaller.

## The tests of the picture decoder

`core/photos` has two tests on the emulator, in
`PictureDecoderOnAndroidTest`, for what `decodePicture` gives, through
which every app decodes its pictures.

1. An "Ultra HDR" photo, as in
   [the tests of the stored photo](#the-tests-of-the-stored-photo), has no
   gain map. That can be huge in a small photo, and Android does not say
   how large it is
   ([large-files.md](../architecture/large-files.md#a-picture-that-fills-the-memory)).
   The test first checks that Android finds one in the photo.
2. A HEIC picture is decoded. Robolectric cannot do that: Android's media
   service does it.

## The tests of the thumbnails

`core/photos` has five tests on the emulator, in
`ThumbnailsOnAndroidTest`. Only Android's media service can read a video,
and Robolectric has none, so the unit tests use a stand-in for it
([large-files.md](../architecture/large-files.md#thumbnails)).

Four tests make a video with Android's own encoder. Its left half is white
and its right half black, so that a test sees which part of the image it
got, and which way up.

1. The first image of a video is shown whole, at most 320 pixels on its
   long side, or as its middle square, at most 360 by 360.
2. A video that was filmed upright is upright. Android stores it on its
   side, with a note of how to turn it.
3. A small video is not enlarged.
4. What is no video, or only the start of one, has no thumbnail.

The fifth test makes an "Ultra HDR" photo, as
[the tests of the stored photo](#the-tests-of-the-stored-photo) do.
Android must not decode its gain map for the thumbnail. That can be huge
in a small photo, and Android does not say how large it is.

## The tests of the time of a photo

`feature/photos` has four tests on the emulator, in
`PhotoTimesOnAndroidTest`. Android's media service reads the time of a
video, and finds the Exif part of a HEIC picture. It runs in another
process and asks Photos for the bytes, which Photos decrypts while it
waits. Robolectric has no such service, so the unit tests use a stand-in
([Photos' spec.md](../apps/photos/spec.md#the-time-of-a-photo)).

Each test stores a photo first, encrypted with keys of the emulator's
Keystore, and reads its time as Photos does.

1. A video that Android's own `MediaMuxer` has just written has the time
   of now, and with another time in its header that one, in the phone's
   zone.
2. A video whose header says 1904 has no time, and neither has what is no
   video.
3. A HEIC picture has the time in its Exif part, with the part of a
   second. The picture is in the test, as text.
4. A video whose stream is damaged is told as one that cannot be read, not
   as one without a time.

## The tests of the courier interface

`core/sync-client` has six tests on the emulator, in
`CourierOnAndroidTest`. Robolectric runs a call in one process, and its
pipes never block, so its tests cannot show these.

1. **Ends of pipes between two processes.** The test APK has a provider
   of its own in a second process, `PipesProvider`, which hands over the
   ends of pipes as a data app's courier provider does, with the same
   code. A read end in an answer carries 600,000 bytes, more than a pipe
   holds, and is read after the other process has closed its own copy.
   A read end in a call's arguments carries the largest page. A write
   end in an answer takes 1,000,000 bytes, and the other process sees
   their end once it closes its own copy, as `finishStream` does.
2. **A closed pipe ends a blocked read or write.** A thread blocks on a
   read with nothing written, or on a write that nobody reads. Closing
   that end of the pipe ends it. The Sync app's watch of a data app's
   pipe depends on this.
3. **The gate.** The courier provider of the module, which every data
   app has, gives no answer to the test APK itself: a data app calling
   a data app. The test APK's app class is a `CourierHost`, as a data
   app's is, and fails the test if the provider ever reaches it.

### Between two apps

Beside the test APKs, the job installs three apps from their debug APKs:

| App | Signed with |
|---|---|
| Sync | The runner's debug key, as every APK of the job. |
| Water | The same key, so it is signed like Sync. |
| Reminders | A key that the job makes for its run alone, and deletes once Reminders is signed. So Reminders is signed otherwise, as an app on another signing key is. |

The job opens none of them. Sync's tests run inside Sync, and Water's
inside Water, so Android makes every call as that app. Robolectric
fakes the calling package, the certificates, Android's lookup of a
provider and the start of another app's process. Here Android does each
of them.

| Test class | What it checks |
|---|---|
| `NeverOpenedDataAppTest`, in Sync. It runs first. | Android holds Water stopped, and says that it was never opened. Sync's `status` call starts it, and Water answers that sync is off in it. After `am force-stop`, Android holds Water stopped again, and Water answers again. |
| `DataAppsOnAndroidTest`, in Sync | Sync finds Water among the apps that passed the check, and Reminders among those signed otherwise. The check of Sync's own provider takes Water and refuses Reminders. Reminders declares its courier provider, and Sync sees it. Yet past Sync's own check, Reminders gives Sync no answer, where Water answers the same call. With its own check, Sync does not call Reminders at all. |
| `SyncAppOnAndroidTest`, in Water | Water finds Sync signed like it. Sync takes `poke`, and answers `state`: it has not joined a server. After `am force-stop`, Sync answers `state` again. A call over Water's old connection, right after the stop, gets no answer, and a later call starts Sync. |

A call right after a force-stop can get no answer. Android keeps a
caller's connection to a provider for a second after a call. When the
provider's process ends, Android tells the caller's main thread. Only
after that does a call ask for a new connection, which starts the app
again. A call that still takes the old connection goes to the process
that Android is stopping, and Android's `ContentResolver.call` returns
null. The apps count that as no answer: a data app says that the Sync
app is not running, and the Sync app leaves the data app for this run
([sync-protocol.md](../architecture/sync-protocol.md#what-the-sync-app-answers),
and [What a data app answers](../architecture/sync-protocol.md#what-a-data-app-answers),
point 5). So after `am force-stop`, these tests call again for up to
five seconds while a call gets no answer. One test of
`SyncAppOnAndroidTest` holds Water's main thread still while it stops
Sync, so that its next call must take the old connection.

These run on AOSP only. GrapheneOS may hold a stopped app otherwise. The
design works either way
([sync-protocol.md](../architecture/sync-protocol.md#assumptions),
point 1).

## What an emulator cannot check

The emulator has a software Keystore, no fingerprint and no GrapheneOS.
These points stay unproven until they are checked on a device:

| What | Why the emulator cannot check it |
|---|---|
| StrongBox | An emulator has none. The tests never take the StrongBox path of `AndroidHardwareKeys`, and never the second try without StrongBox. |
| A real fingerprint | The tests answer the prompt with the PIN only. A fingerprint as the answer, and a fingerprint added or removed (the table "When things change"), are not tested. |
| A pattern or a password as the screen lock | The emulator's lock is always a PIN. |
| A restart of the phone | The tests run inside one start of the emulator. |
| App data cleared, app uninstalled | Clearing the data of the test APK ends the test. |
| GrapheneOS, a second user profile, Private Space | The images are plain AOSP with one user. |
| A screen lock reset by a device administrator | The emulator has no device administrator. |
| A Keystore that fails for a moment | A test cannot make the real Keystore fail. What `getKey` and `aliases` answer then stays read from Android's source. The rules for it are tested with the stand-in (`HardwareKeyRulesTest`). |
| A loss of power while a keyset file is replaced | A test cannot cut the power. |
| The time before the first unlock after a restart | No test runs then. |
| The app lock in a real app | Water has it, but its emulator tests open none of its screens. Its rules are unit tests with Robolectric. What a real phone does with the screen-off broadcast, the recent apps, the system pickers and the prompt's PIN view needs a real phone. |

For `core/notify`, these points stay unproven until they are checked on
a device:

| What | Why the emulator cannot check it |
|---|---|
| A restart, and the time before the first unlock | The tests run inside one start of the emulator. That `BOOT_COMPLETED` reaches the receiver, and that nothing fires before the unlock, is not tested there. The unit tests send the broadcast themselves. |
| An app update | Installing the test APK again ends the test. |
| "Force stop" | It ends the test. |
| A secondary user profile and Private Space | The images are plain AOSP with one user. |
| Deep sleep with the screen off for a long time | The job keeps the emulator awake, and a run takes minutes. |
| A channel the user turned off, Do Not Disturb, an app with restricted battery use | No test changes these settings on the emulator. The state for a channel that is off is tested with Robolectric. |
| The dialog for the notification permission | Water asks for it, but its emulator tests open none of its screens. The test of `core/notify` answers through `UiAutomation`. Robolectric shows no question either. |
| A press of a button on the screen, and the unlock it asks for | `ButtonsOnAndroidTest` sends the button's pending intent, as Android does after the unlock. No test taps the notification shade or unlocks the phone. |
| GrapheneOS | The images are plain AOSP. |

No automatic test covers these points, and no release waits for a check
of them ([ADR 0039](../adr/0039-no-manual-checklist-for-a-release.md)).

## Decided

The owner's decisions:

1. **The runner.** ADR 0028 is accepted: the project's own runner, shell
   steps and AOSP images. A test class that the suite does not list
   fails the build.
2. **Required checks.** "Emulator (Android 15)" is a required check,
   turned on in the ruleset
   ([ADR 0040](../adr/0040-minimum-android-15.md)).
   "Emulator (Android 17)" is not, while its image crashes Android's
   system process (point 3 of
   [What the job and the tests work around](#what-the-job-and-the-tests-work-around)).
   Whether it becomes required is an open point with no date: the owner
   decides it when asking for it ([ci.md](ci.md#the-emulator-jobs)).
3. **Pinning.** The emulator and the system images are not pinned to a
   revision. `sdkmanager` takes the newest, and the job writes the
   installed revisions into its log. A new revision can fix a fault,
   such as the one of the Android 17 image above, or bring a new one.
4. **Owner-only files.** The runner, the convention plugin and the suite
   check are listed in [CODEOWNERS](../../.github/CODEOWNERS).

## Open

- A restart of the emulator, and clearing the app's data, could be
  tested in a job with two runs of the tests and a step between them.
  Not built.
- `core/notify`: alarms that are registered again after a restart
  ([plan](../plan/PLAN.md), section 16) need the job with two runs
  above. Today the restart is tested with Robolectric. Alarms that
  fire, and a change of the time and the time zone, are tested on the
  emulator.
- The courier interface between two apps, where
  [Between two apps](#between-two-apps) stops
  ([Sync's spec](../apps/sync/spec.md#open), item 1):
  - a caller with a signing lineage, a preview beside a real app,
    Catalog, and an app that is no app of the suite;
  - a data app signed otherwise that calls Sync's own provider;
  - a Sync that was never opened: Sync's own tests run before Water's,
    and start it;
  - a locked phone;
  - the connection to the server: cleartext, a certificate authority
    that the user added, and a redirect
    ([sync-protocol.md](../architecture/sync-protocol.md#what-the-tests-must-cover),
    point 3).
- The other instrumented tests the plan names: Compose accessibility
  checks (plan section 11). Compose's test rule for instrumented tests
  expects the AndroidX runner, so the work that adds them decides about
  the runner again (ADR 0028).
