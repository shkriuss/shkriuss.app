# Build

How the Gradle project in `android/` is set up, and why. Builds run in
GitHub Actions and in the Claude Code cloud environment. There is no local
build.

## At a glance

| Part | Version | Where it is set |
|---|---|---|
| Gradle | 9.6.1 | `android/gradle/wrapper/gradle-wrapper.properties` |
| JDK | 21 | `android/gradle/gradle-daemon-jvm.properties` |
| Android Gradle Plugin (AGP) | 9.5.1 | `android/gradle/libs.versions.toml` |
| Kotlin | 2.4.21 | `android/gradle/libs.versions.toml` |
| Compose BOM | 2026.09.00 | `android/gradle/libs.versions.toml` |
| Room | 3.0.3 | `android/gradle/libs.versions.toml` |
| KSP (runs Room's compiler) | 2.3.13 | `android/gradle/libs.versions.toml` |
| Tink (`tink-android`) | 1.24.0 | `android/gradle/libs.versions.toml` |
| Min SDK | 35 (Android 15) | `build-logic`, `ShkBuild.kt` |
| Compile and target SDK | 37 (Android 17), platform `android-37.0` | `build-logic`, `ShkBuild.kt` |
| SDK build tools | 36.0.0 | `build-logic`, `ShkBuild.kt` |

Every other library version is in `android/gradle/libs.versions.toml`.
Nothing outside section 3 of the [plan](../plan/PLAN.md) is used.

## Layout

- `android/settings.gradle.kts`: the modules and the repositories.
- `android/gradle.properties`: Gradle settings.
- `android/gradle/`: the wrapper, the version catalog, the JDK version, and
  dependency verification.
- `android/build-logic/`: the convention plugins, and the R8 rules every
  app shares (`r8/app-rules.pro`). All module build config lives here. A
  module's own build file only names its plugins, its namespace, its app ID
  and version, and its dependencies.
- `android/core/design/`: the design system. See
  [design-system.md](design-system.md).
- `android/core/data/`: the base for every app database, and the
  committed schemas of its example database in `schemas/`. See
  [architecture/data.md](../architecture/data.md).
- `android/core/crypto/`: all cryptography, with Tink. See
  [crypto-design.md](../security/crypto-design.md). The recovery word
  list and its licence are in its resources
  ([third-party.md](third-party.md)). Its test fixtures, in
  `src/testFixtures/`, give the tests of other modules real keys
  ([Test fixtures](#test-fixtures)).
- `android/core/backup/`: the backup file of an app: writing, checking
  and restoring it, with the section and the dialogs an app shows for
  it. See [backup-format.md](../architecture/backup-format.md).
- `android/core/security/`: the recovery key screens and the security
  screen that every app uses. See
  [security-screens.md](../architecture/security-screens.md).
- `android/core/money/`: money in every app that has it: the table of
  currencies, the typing and showing of amounts, and the currency
  dialog. See [ADR 0048](../adr/0048-money-as-whole-minor-units.md).
- `android/core/photos/`: encrypted files and photos in every app that
  has them. The package `files` holds the encrypted streams and their
  keys, and knows no photo. The rest is the stored photo, the camera with
  its provider, the photo picker and the photo view. See
  [architecture/modules.md](../architecture/modules.md#modules-today).
- `android/core/testing/`: test helpers that other modules use in their
  tests only ([Shared test helpers](#shared-test-helpers)).
- `android/feature/water/`: the data and logic of Water: its database,
  with the committed schemas in `schemas/`, its rules, its ViewModels
  and its backup content, and its screens, in the package `ui`. See
  [apps/water/spec.md](../apps/water/spec.md).
- `android/feature/reminders/`: the data and logic of Reminders: its
  database, with the committed schemas in `schemas/`, its rules, its
  ViewModels and its backup content, and its screens, in the package
  `ui`. See [apps/reminders/spec.md](../apps/reminders/spec.md).
- `android/feature/tasks/`: the data and logic of Tasks: its database,
  with the committed schemas in `schemas/`, its rules, its ViewModels
  and its backup content, and its screens, in the package `ui`. See
  [apps/tasks/spec.md](../apps/tasks/spec.md).
- `android/feature/notes/`: the data and logic of Notes: its database,
  with the committed schemas in `schemas/`, the folder of the encrypted
  streams of its files, its rules, its ViewModels and its backup
  content, and its screens, in the package `ui`. See
  [apps/notes/spec.md](../apps/notes/spec.md).
- `android/feature/budget/`: the data and logic of Budget: its
  database, with the committed schemas in `schemas/`, its rules, its
  ViewModels and its backup content, and its screens, in the package
  `ui`. See
  [apps/budget/spec.md](../apps/budget/spec.md).
- `android/feature/meals/`: the data and logic of Meals: its database,
  with the committed schemas in `schemas/`, the records of its photos,
  its rules, its ViewModels, its backup content and its records and
  streams for sync, and its screens, in the package `ui`. Its photos are
  on `core/photos`. See [apps/meals/spec.md](../apps/meals/spec.md).
- `android/feature/calendar/`: the data and logic of Calendar: its
  database, with the committed schemas in `schemas/`, its rules, with
  the repeats, the time zones and the Georgian holidays, its reminders,
  its backup, its records for sync, its ViewModels, and its screens, in
  the package `ui`. See
  [apps/calendar/spec.md](../apps/calendar/spec.md).
- `android/feature/trades/`: the data and logic of Trades: its database,
  with the committed schemas in `schemas/`, its rules, with prices,
  quantities and results, its backup, its records for sync, its
  ViewModels, and its screens, in the package `ui`. See
  [apps/trades/spec.md](../apps/trades/spec.md).
- `android/feature/shelf/`: the data and logic of Shelf: its database,
  with the committed schemas in `schemas/`, the records of its photos,
  its rules, its lists and search, its backup, its ViewModels, and its
  screens, in the package `ui`. Its photos are on `core/photos`. See
  [apps/shelf/spec.md](../apps/shelf/spec.md).
- `android/feature/repairs/`: the data and logic of Repairs: its
  database, with the committed schemas in `schemas/`, the records of its
  photos, its rules, its lists and totals, its reminders, its backup, its
  ViewModels, and its screens, in the package `ui`. Its money is on
  `core/money`, its photos are on `core/photos`, its reminders on
  `core/notify`. See
  [apps/repairs/spec.md](../apps/repairs/spec.md).
- `android/feature/drive/`: the data and logic of Drive: its database,
  with the committed schemas in `schemas/`, the records of its files, its
  rules, the tree of its folders, its lists and search, the adding of
  files and the trash, its ViewModels, and its screens, in the package
  `ui`. Its files are on `core/photos`. See
  [apps/drive/spec.md](../apps/drive/spec.md).
- `android/feature/photos/`: the data and logic of Photos: its database,
  with the committed schemas in `schemas/`, the records of its photos, its
  rules, its albums, the time of a photo, the search for an exact copy and
  the trash, its ViewModels, and its screens, in the package `ui`. Its
  photos are on `core/photos`. See
  [apps/photos/spec.md](../apps/photos/spec.md).
- `android/app/catalog/`: the Catalog app, `app.shkriuss.catalog`, the
  design gallery.
- `android/app/water/`: the Water app, `app.shkriuss.water`.
- `android/app/reminders/`: the Reminders app, `app.shkriuss.reminders`.
- `android/app/tasks/`: the Tasks app, `app.shkriuss.tasks`.
- `android/app/notes/`: the Notes app, `app.shkriuss.notes`.
- `android/app/budget/`: the Budget app, `app.shkriuss.budget`.
- `android/app/meals/`: the Meals app, `app.shkriuss.meals`.
- `android/app/calendar/`: the Calendar app, `app.shkriuss.calendar`.
- `android/app/trades/`: the Trades app, `app.shkriuss.trades`.
- `android/app/shelf/`: the Shelf app, `app.shkriuss.shelf`.
- `android/app/repairs/`: the Repairs app, `app.shkriuss.repairs`.
- `android/app/drive/`: the Drive app, `app.shkriuss.drive`.
- `android/app/photos/`: the Photos app, `app.shkriuss.photos`.

How the modules depend on each other is in
[architecture/modules.md](../architecture/modules.md).

Owner-only ([CODEOWNERS](../../.github/CODEOWNERS)):

- the wrapper, and the verification metadata and keyring,
- both `settings.gradle.kts` files, which hold the repositories,
- the two build checks, `CheckApkRulesTask.kt` and
  `CheckGraphicsPathUseTask.kt`, and the two readers the APK rules check
  uses, `ApkResourceReader.kt` and `DexMethodReferences.kt`,
- `AndroidApplicationConventionPlugin.kt`, which connects both checks to
  the build and runs the tests of the build checks in `check`,
- `r8/app-rules.pro`, the R8 rules every app shares, which the APK rules
  check depends on (owner's decision),
- the two checks of the record rules, `CheckRoomSchemasTask.kt` and
  `CheckDaoRulesTask.kt`, and `AndroidRoomConventionPlugin.kt`, which
  connects them to the build (owner's decision),
- `AndroidCommon.kt`, the settings every module shares, which refuse the
  bundled SQLite driver (owner's decision), register the logging check
  and refuse `core/testing` outside tests,
- the logging check, `CheckNoLoggingTask.kt`, the tests of the build
  checks in `build-logic/src/test/`, and `build-logic/build.gradle.kts`,
  which sets those tests up (owner's decisions).

## Commands

Claude runs these from `android/`. The same list is in
[CLAUDE.md](../../CLAUDE.md).

| Command | What it does |
|---|---|
| `./gradlew check` | Unit tests, Android Lint, and the schema, DAO rules, instrumented test suite and logging checks, for all modules. Also the tests of the build checks. |
| `./gradlew :app:<name>:assembleDebug` | Builds one app. |
| `./gradlew verifyRoborazziDebug` | Compares screenshots with the committed ones. |
| `./gradlew recordRoborazziDebug` | Records screenshots again after an intended UI change. |
| `./gradlew recordRoomSchemas` | Writes the database schema files after a schema change, to commit them. |
| `./gradlew checkRoomSchemas` | Checks that the committed schema files match the code. Part of `check`. |
| `./gradlew checkDaoRules` | Checks that DAOs only read and that only `RecordWriter` writes records. Part of `check`. |
| `./gradlew checkInstrumentedTestSuite` | Checks that the suite the emulator runs lists every test class. Part of `check`. |
| `./gradlew checkNoLogging` | Checks that no module's main code logs or prints. Part of `check`. |
| `./gradlew :build-logic:test` | Runs the tests of the build checks. Part of `check`. |
| `./gradlew :app:<name>:assembleRelease` | Builds the unsigned release APK. |
| `./gradlew :app:<name>:assemblePreview` | Builds the unsigned preview APK. |
| `./gradlew :core:crypto:assembleDebugAndroidTest` | Builds a module's test APK for the emulator. It checks that the instrumented tests compile. The tests themselves run only in CI ([emulator-tests.md](emulator-tests.md)). |

The commands after a dependency change are in
[After a dependency change](#after-a-dependency-change).

CI runs `./gradlew check verifyRoborazziDebug` together with
`:app:<name>:checkReleaseApkRules` and
`:app:<name>:checkReleaseGraphicsPathUse` for every app. See
[ci.md](ci.md#job-check), and the next section for which check runs
where.

## Which check runs where

CI's job "Check" is a required check. It runs one Gradle command:
`check verifyRoborazziDebug`, plus two release checks for every app,
named one by one ([ci.md](ci.md#job-check)). So every check below runs
on every pull request, either inside `check` or by name.

| Check | Task | In `./gradlew check` | How CI runs it | What it reads |
|---|---|---|---|---|
| [Room schemas](#room-schemas) | `checkRoomSchemas` | Yes | Inside `check` | Modules with the Room plugin |
| [DAO rules](#dao-rules-check) | `checkDaoRules` | Yes | Inside `check` | Modules with the Room plugin, main and test classes |
| [Instrumented test suite](#instrumented-test-suite-check) | `checkInstrumentedTestSuite` | Yes | Inside `check` | Modules with tests on an emulator |
| [Logging](#logging-check) (hard rule 10) | `checkNoLogging` | Yes | Inside `check` | The main code and test fixtures of every Android module but `core/testing` |
| [Tests of the build checks](#tests-of-the-build-checks) | `:build-logic:test` | Yes | Inside `check` | `build-logic` |
| [Every screen is behind the app lock](#shared-test-helpers) | A unit test of each app, `EveryScreenIsBehindTheAppLockTest` | Yes | Inside `check` | The app's merged manifest, debug |
| [APK rules](#apk-rules-check) 1 to 6 and 10 to 12: permissions, native code, emoji loader, Play services, test fixtures, backup, security screens, key sets, shared user ID | `check<Variant>ApkRules` | No | By name, `:app:<name>:checkReleaseApkRules`, and CI checks its report | Every APK that is built: release, preview and debug |
| [APK rules](#apk-rules-check) 7 to 9: WebView and code loading | The same task | No | The same | Only the APKs that ship: release and preview |
| [Graphics path](#the-graphics-path-check) | `check<Variant>GraphicsPathUse` | Debug only | By name, `:app:<name>:checkReleaseGraphicsPathUse`, and CI checks its report | Every class an app runs |

Two more rules are no task. They fail any Gradle command:

- The bundled SQLite driver is refused in every module
  ([Convention plugins](#convention-plugins)).
- `core/testing` is refused anywhere but in a `test` or `androidTest`
  configuration, test fixtures included
  ([Logging check](#logging-check)).

The APK rules check also runs before every `assemble` task. So the PR
preview workflow, which builds the preview APK, runs rules 1 to 12 on it
too.

## Repositories

1. Gradle downloads from Google's Maven repository and Maven Central only.
2. Google's repository is used only for the groups `androidx`,
   `com.android` and `com.google`.
3. Modules may not declare repositories. The build fails if one does.
4. The Gradle Plugin Portal is not used. So `build-logic` does not use the
   `kotlin-dsl` plugin, which is only published there. It uses Gradle's
   built-in `java-gradle-plugin`, the Kotlin JVM plugin and the Kotlin
   SAM-with-receiver plugin instead. That is what `kotlin-dsl` does inside.
5. The cloud environment adds Google's mirror of Maven Central in front,
   through an init script outside the project. See
   [cloud-environment.md](cloud-environment.md). Never add the mirror to
   the project.

## Convention plugins

| Plugin | What it does |
|---|---|
| `shkriuss.android.application` | Apps: SDK levels, build types, lint, warnings as errors, reproducible-build settings, the APK rules check and the graphics-path check. `check` also runs the [tests of the build checks](#tests-of-the-build-checks). |
| `shkriuss.android.library` | Libraries: SDK levels, lint, warnings as errors. |
| `shkriuss.android.compose` | Compose compiler, Compose BOM, Compose test library. `core/backup` keeps the BOM out of what it brings to an app: its build file says why. |
| `shkriuss.android.unit-test` | JUnit 4 and Robolectric, offline. In an app, it tells the tests where the app's merged manifest is, and the merged manifest of every variant ([Shared test helpers](#shared-test-helpers)). |
| `shkriuss.android.screenshot-test` | Roborazzi. Applies the unit-test plugin too. |
| `shkriuss.android.instrumented-test` | Tests on an emulator, in `src/androidTest/`: the project's own test runner, JUnit 4 and `core/testing`. Tests in `src/sharedTest/` run on the JVM and on the emulator ([emulator-tests.md](emulator-tests.md), [ADR 0028](../adr/0028-instrumented-tests-own-runner-and-shell-steps.md)). The [instrumented test suite check](#instrumented-test-suite-check). |
| `shkriuss.android.test-fixtures` | Test helpers that the tests of other modules may use, in `src/testFixtures/` ([Test fixtures](#test-fixtures), [ADR 0029](../adr/0029-test-fixtures-for-the-keystore-stand-in.md)). |
| `shkriuss.android.room` | Room 3 on the system SQLite: KSP, Room's Gradle plugin, the runtime, the driver and the test library. The schema check and record tasks ([Room schemas](#room-schemas)) and the [DAO rules check](#dao-rules-check). One KSP task of the whole build runs at a time. |

Every module refuses the bundled SQLite driver, `androidx.sqlite:sqlite-bundled`.
Resolving it fails the build, with a message that names hard rule 2. The
setting is in `AndroidCommon.kt`.

Every module also runs the [logging check](#logging-check) in `check`,
and refuses `core/testing` outside its tests. Both are in
`AndroidCommon.kt` too.

Compiler warnings are errors in every module and in `build-logic` itself.
KSP's warnings, which include Room's, are errors too.

KSP runs inside the Gradle daemon. Now and then a module's KSP task
writes no files, and that module's tests then stop at
"`NotesDatabase_Impl` does not exist", or the name of another database.
The likely cause is the KSP tasks of several modules running at once. It
was seen that way, but never made to happen on demand. So the Room
plugin lets one KSP task of the whole build run at a time, through a
shared Gradle build service with one place. If the fault shows again
with this limit, running KSP at once is not its cause.
`KspOneAtATimeTest` in `build-logic` shows that the KSP tasks of every
module share that place, and that other tasks do not take it. It also
applies the real plugins to a sample module, with Gradle TestKit, and
shows that the Room plugin puts each KSP task of the module in the place.

## Build types

| Build type | App ID | R8 | Signed by |
|---|---|---|---|
| `debug` | `app.shkriuss.<name>` | No | The machine's debug key |
| `release` | `app.shkriuss.<name>` | Shrinks and optimises, no renaming | The release workflow, with the suite key |
| `preview` | `app.shkriuss.<name>.preview` | Shrinks and optimises, no renaming | The preview workflow, with a throwaway key |

- `preview` is a copy of `release` with the ID suffix `.preview`, so it
  installs next to the real app (section 13 of the plan). Its version name
  ends in `-preview`, and Catalog's preview is labelled "Catalog preview".
- Gradle never signs `release` or `preview`. The workflows sign them with
  `apksigner` (plan section 13, [ADR 0014](../adr/0014-release-flow-and-reproducible-builds.md)).
- R8 uses the default `proguard-android-optimize.txt` rules plus
  `build-logic/r8/app-rules.pro`. See [R8](#r8).

## R8

R8 makes `release` and `preview` smaller and faster. It removes unused code
and resources, and it optimises the code that is left.

### The decision

The owner decided:

1. Keep shrinking and optimisation.
2. Turn class and member renaming off (`-dontobfuscate`).
3. Keep the source file and line number attributes
   (`-keepattributes SourceFile,LineNumberTable`).

Reasons:

- The code is public, so renaming hides nothing.
- There is no crash reporter, so users paste stack traces. The owner has no
  computer to translate renamed ones.

The rules are in `android/build-logic/r8/app-rules.pro`.

The file has three more rules: classes of Google Play services, and
classes of the test fixtures of `core/crypto` and of `core/notify`, are
kept as they are. They exist only so that the APK rules check can find
such a class in a `release` or `preview` APK. No app holds one, so the
rules match nothing
([The Play services class rule](#the-play-services-class-rule),
[The test fixtures rule](#the-test-fixtures-rule)). The file is
owner-only.

### What a stack trace shows

- Class and method names are the real ones, as in the source code.
- The source file shows as `r8-map-id-...`, and line numbers are
  instruction offsets, not source lines. R8 always does this while it
  optimises. Only the release's mapping file turns them back into exact
  files and lines.
- Turning optimisation off (`-dontoptimize`) would give exact files and
  lines. The owner chose against it: the APK would be 2.3 times as big, and
  Compose is slower without R8's optimisation.

### Size

The sizes the decision rests on, for Catalog's unsigned release APK,
built from the same source with each setting:

| R8 setting | APK size | `classes.dex` |
|---|---|---|
| Renaming on (R8's default) | 1,204,979 bytes | 1,083,532 bytes |
| Renaming off (chosen) | 1,365,890 bytes | 1,245,284 bytes |
| Renaming and optimisation off (rejected) | 2,755,308 bytes | 2,620,676 bytes |

Turning renaming off adds 160,911 bytes, about 13 percent.

### The mapping file

R8 writes a mapping file for every `release` and `preview` build, at
`app/<name>/build/outputs/mapping/<build type>/mapping.txt`. It is what
turns a pasted stack trace back into exact files and lines. Two clean builds
write the same mapping file, byte for byte.

The release workflow attaches it to every release, next to the APK, as
`<app>-v<version>-mapping.txt` (owner's decision). Its
second build must write the same mapping file, or the release stops. See
[release.md](release.md#the-mapping-file).

## Tests

### Unit tests

- Tests run on the JVM with JUnit 4 and Robolectric.
- They run for the `debug` build type only. `release` and `preview` compile
  the same Kotlin code, and R8 does not run for unit tests, so running them
  again would test nothing new. The merged manifest is the exception: the
  manifest tests read it for every variant
  ([Shared test helpers](#shared-test-helpers)).
- Each test task runs in a JVM of its own, with a heap of 2 GB. At most
  two of them run at once in the whole build. With Robolectric's graphics
  such a JVM takes up to 3 GB, and four at once, beside Gradle, outgrow
  the 16 GB of a GitHub runner ([ci.md](ci.md#job-check)).
  `TestJvmsAtOnceTest` in `build-logic` shows that the test tasks of
  every module share the two places. It also applies the real plugins to
  a sample module, with Gradle TestKit, and shows that the unit-test
  plugin puts the module's tests in those places, with the two limits
  that follow.
- Java clears memory outside the heap only when the heap fills, which is
  seldom in a test. Tests that encrypt large files would take up to 9 GB.
  So a test JVM has at most 512 MB of buffers outside the heap, and gives
  what is free back every 2 seconds (`MEMORY_JVM_FLAGS` in
  `AndroidUnitTestConventionPlugin`).
- `core/design` has, among others, `ShkColorsContrastTest`,
  `ShkThemeMaterialTest`, `ShkComponentsTest`, `ShkIconSizeTest`,
  `ShkTextFieldTest`, `ShkSliderTest`, `ShkProgressBarTest`,
  `ShkSelectionControlSizeTest`, `ShkRadioGroupTest`,
  `ShkContentComponentsTest`, `ShkRowEdgeTest`,
  `ShkListItemTickBoxTest`, `ShkListItemLongPressTest`,
  `ShkListItemImageTest`, `ShkListItemProgressTest`,
  `ShkTextEditorTest`, `ShkTextPartsTest`, `ShkSquareGridTest`,
  `ShkUndoSnackbarTest` and `ShkLicencesScreenTest`.
  They check the contrast of every colour pair, how Material 3 is set
  up, and every `Shk*` component at font scale 1.0 and 2.0: its touch
  target, what TalkBack hears and announces, that long text wraps inside
  its shape, that the text of rows lines up with the rest of the screen,
  and that an icon, a checkbox or a radio button next to text grows with
  it ([design-system.md](design-system.md#tests)).
  - The tests that draw components use a plain `ComponentActivity`. No
    manifest of the library declares one, so the test registers it with
    Robolectric's package manager first. That needs no extra test
    library.
  - `ShkContentComponentsTest` sets Robolectric's screen to the phone of
    the screenshot tests, 411 by 914 dp, with `@Config(qualifiers)`. On
    Robolectric's own smaller screen its long samples at font scale 2.0
    would not fit, and their text would be squeezed.
  - `LicencesCheckTest` tries the check of an app's list of licences of
    `core/testing` ([Shared test helpers](#shared-test-helpers)) on
    sample parts, also with what must fail. It is here because
    `core/testing` itself does not have the parts.
- `core/data` has `RecordWriterTest`, `RecordIdsTest`, `ChangedSinceTest`,
  `ReadFailuresTest`, `ScreenClockTest`, `DatabaseFileTest`,
  `DatabaseWithFilesTest`, `WriteAheadFileTest`, `RewriteTest`,
  `SystemSqliteTest`, `UndoSnackbarsTest`, `WipedAfterUndoTest` and
  `SampleMigrationTest`, and `core/testing` has
  `RecordConventionsTest`, `TestSourcesTest` and `SchemaHistoryTest`.
  They check how records are written, the form of an ID, the "changed
  since" query, reads that fail and are tried again, the clock of the
  screens, a damaged database file, storage that opens no file, what is
  left in the files of a database after a wipe, the one snackbar of an app that wipes with the
  end of its Undo, also what the files hold after it, the example
  migration and the migration test helpers, on the apps' own driver of
  the system SQLite under Robolectric. `DatabaseFileTest` damages the
  bytes of a real file in four ways, and compares all of them after it
  but the counter that SQLite raises when an app opens the file. It also
  empties and deletes the file while a file of its records, or its
  write-ahead file, is there, and while nothing is left but the note
  that the app had a database
  ([architecture/data.md](../architecture/data.md#tests)).
  `core/testing` also has `BeforeATransactionTest`, for what a test lets
  happen right before a read transaction while Room and the app begin
  transactions of their own, `MergedManifestTest`, for how the app lock
  check reads a merged manifest, and how the manifest tests find the
  merged manifest of every variant, and `LauncherCheckTest`, which tries
  the check of the launcher on sample manifests, also with what must
  fail ([Shared test helpers](#shared-test-helpers)). It has
  `InstrumentedTestVerdictTest` too, for when the runner on the emulator
  writes `INSTRUMENTED_TESTS_PASSED`: not when every test was skipped,
  and still when a class skipped in `@BeforeClass` stands beside a test
  that passed. It runs small sample classes with JUnit, and Gradle runs
  them too: one passes and two are skipped
  ([emulator-tests.md](emulator-tests.md#what-the-runner-writes)). It is
  owner-only, as the runner is. `ScreenshotConfigTest`, also in
  `core/testing`, checks the names of the four screenshot
  configurations, and the screen that each one sets up
  ([Screenshot tests](#screenshot-tests)).
- `core/crypto` has 36 test classes with 479 tests. They are the items 1
  to 8 and 10 to 18 of "What the tests must cover" in
  [crypto-design.md](../security/crypto-design.md#what-the-tests-must-cover),
  the rules for hardware keys, and the example file of the backup format
  (`BackupExampleFileTest`, see `core/backup` below).
  `MissingKeysetsTest` checks key files that went missing, in every
  combination, and starting over without the words then.
  `StartOverTest` and
  `RepairTest` check starting over after a setup that stopped, a damaged
  keyset file, and giving file keys up. `StoppedStartOverTest` checks
  what a start over that stopped leaves behind. `WordsProofTest` checks the
  recovery words before the app lock is turned on. `StreamLengthTest`
  compares the length that an app expects of an encrypted file with the
  streams that Tink writes, and `WrappedFileKeyTest` reads which key
  sealed a file key. `SyncKeysTest` checks
  the Sync app's device key and its numbers, signed requests, the name
  key, sealed names and setup codes. `SignDeviceTest` checks a join
  signed by a keeper and with the 24 words, and the request and the
  result as they travel between the apps. `OtherKeptKeyTest` checks an
  app whose kept recovery key is not its own. `UnreadableKeysetsTest`
  checks key files that Android cannot read, and `RepairFromMemoryTest`
  a damaged key of the files that the app still holds in memory.
  - No Android Keystore exists on the JVM. So the tests pass a software
    stand-in for the hardware keys, `SoftwareHardwareKeys`, with the same
    byte layout. It can act like a phone that is locked, a Keystore that
    fails for a moment, a key that is gone and a screen lock that was
    removed. `StoppingStore` lets a test stop the app before any change
    to a keyset file, and start it again, or lets one single look at a
    keyset file fail. `TestApp` can also act like a
    full phone, and like storage that refuses to delete a file or to
    flush the folder. The stand-in is in the
    module's [test fixtures](#test-fixtures), so that the tests of other
    modules can have real keys too.
  - `DesignVectorsTest`, `SyncVectorsTest` and `PublishedVectorsTest`
    run every vector of the page and the published ones. Tink cannot be told which salt and
    nonce to use, so `ReferenceStream` builds the stream blobs a second
    time from HMAC and AES-GCM alone, and the module must open them.
  - `LargeStreamTest` encrypts and decrypts one stream that is longer
    than all the memory the test JVM may use, a little over 2 GiB,
    without ever holding it. It takes about 10 seconds.
  - `SeekableStreamTest` reads a file stream from any place and compares
    it with a read from the start, also in a stream of 4 GB, of which
    `ReferenceStream` builds only the segments that are read. A stream
    that is cut, longer, damaged, mixed up or of another file is refused,
    and a failed read stays one.
  - `CryptoBoundaryTest` reads the source of every other module under
    `android/`, and fails if a file names `com.google.crypto.tink`,
    `javax.crypto`, `java.security.KeyStore` or
    `android.security.keystore`, imports `java.security.*` with a star,
    takes the cipher out of a `CryptoObject`, or uses the Tink entry of
    the version catalog.
    - It reads the whole text of a file. A comment that names one of
      them fails too: word it differently.
    - Its limit: it reads source, not compiled classes. And Gradle does
      not know that this test reads other modules. In a cloud session it
      may skip the test when only another module changed. CI starts from
      a clean checkout and always runs it.
    - An `import javax.crypto.Cipher` in `core/data`, for example, fails
      the test, which names the file.
  - `NoSecretsTest` runs every flow with its failures, collects every
    text form, every error with its stack trace, Android's log and the
    standard output, and searches all of it for the keys, the recovery
    words, the plaintext and the name of a device. A `toString` that
    shows two recovery words makes it fail.
  - `ShkCryptoTest` builds the module the way an app does, with the real
    `AndroidHardwareKeys`. Robolectric has no Android Keystore, so it
    checks the other half: where the Keystore gives no answer, nothing is
    made, stored or deleted, and no key counts as lost. The Keystore
    itself is tested on an emulator
    ([emulator-tests.md](emulator-tests.md#the-tests-of-the-hardware-keys)).
  - `RefusedCertificatesTest` checks the reasons the system gives when it
    refuses a server's certificate, on certificates made for the test:
    expired, not valid yet, with an authority that has expired, or of an
    unknown authority, also when that is only a second way beside a
    trusted one. The Sync app picks its words by them. The test is
    here because a check of a certificate is cryptography.
  - Six of the classes are in `src/sharedTest/`, with the helpers they
    use: `DesignVectorsTest`, `PublishedVectorsTest`, `RecoveryWordsTest`,
    `KeysetFilesTest`, `SyncVectorsTest` and `RefusedCertificatesTest`.
    They run here on the JVM, and a second time on the emulator, where
    Tink takes its Android path and Android checks the certificates. The
    stand-in they use comes from the test fixtures on both.
  - Most of these tests need no Robolectric. Those that build the object
    for the system prompt, read Android's log or build a key's settings
    run under it.
- `core/backup` has 21 test classes with 259 tests. They are the items of
  "What the tests must cover" in
  [backup-format.md](../architecture/backup-format.md#what-the-tests-must-cover).
  - They use real keys: `SoftwareKeysApp` from the
    [test fixtures](#test-fixtures) of `core/crypto`, and a fake app
    that holds its records in memory and its files in a folder.
  - `RoundTripTest`, `DamagedFileTest`, `WrongKeyAndVersionTest`,
    `BodyRulesTest`, `ExportTest` and `NothingChangesTest` write, check
    and restore backups in memory. `DamagedFileTest` cuts a backup at
    every length and changes every byte of it, one at a time. For every
    file that must be refused, a check and a restore must give the same
    answer, the app must be as it was, and nothing may be left in the
    staging folder.
  - `BodyRulesTest` writes bodies by hand that break one rule each, and
    encrypts them with the real keys. So only the rule can refuse them.
  - `LargeFileTest` proves that a file is never held in memory. One file
    of a little over 2 GiB, longer than all the memory the test JVM may
    use, goes into a backup and through the check, with nothing stored.
    It is kept while it takes less than about a minute in CI, the
    owner's limit
    ([backup-format.md](../architecture/backup-format.md#decided-by-the-owner)).
    Two more tests watch that writing and restoring a file of 64 MiB
    never run more than 4 MiB ahead of what they have passed on.
  - `ExampleFileTest` reads the example file of the page as a backup.
    `BackupExampleFileTest` in `core/crypto` builds the same bytes a
    second time with `ReferenceStream`. It is there because only
    `core/crypto` may use plain AES-GCM.
  - `BackupsTest` runs under Robolectric. It writes, checks and restores
    through Android's content resolver, with documents that are files
    behind a small content provider of the test. It checks that a
    document is opened in the mode that cuts off old content, that a
    failed backup stays where the user picked it, also when the keys stop
    working after it was opened, and that nothing logs its name, that a
    provider that throws and a database that fails while a backup is
    written are a failed read or write, with no file name in the
    message, that only `content:` URIs are taken, that
    the result of the picker is taken only as a document of another
    app, and the two intents of the system file picker. It also checks
    that a check and a restore tell how much of the document they have
    read, out of its length.
  - `BackupRunnerTest` checks the step that each backup, look and
    restore ends with, for every result and every failure of `Backups`.
    It also checks that every document is opened on the thread that the
    app names, that a restore is not cut when the work that began it is
    cancelled, that an app without files never takes a backup that holds
    one, and that a pending move of the file keys ends only once the app
    has its keys from a recovery key. In an app that wipes, the wipe comes before the
    first record is read. No backup is made if the app says that it may
    not go on, if the database refuses the wipe, or if a read of the
    records finds a deleted one that is not wiped, also one that was
    deleted while the backup is written. The deletion of what a stopped
    restore left runs off the thread that starts the app, and a restore
    waits for it. An app whose answer about files does not fit the
    folders that its database file names does not start.
  - `BackupRunnerFilesTest` checks the same in an app that stores files:
    the order of the wipe, the move of the file keys, the look at the
    files and the backup, and what stops a backup at each, that nothing
    but the app's own move ends that move, the percent of each step, the
    counts of files and of files left out, a backup whose file keys
    still move, and a restore whose files do not all come in.
  - `BackupViewModelTest` checks which dialog shows while a backup, a
    look and a restore work and once they have ended, that no tap
    changes anything meanwhile, also while the app wipes, that a restore
    takes only the file that was picked last and not after **Cancel**,
    and what opens once the recovery key is there: only after the keys
    were read, and one screen at a time.
  - `RunningBackupTest` checks work that outlives its screen, with
    ViewModels that are cleared in the middle: a backup, a look and a
    restore end, the next screen shows how, and nothing else begins
    meanwhile, also from another screen, and what waits for the dialog to
    close goes on only then. It stops the app at each step
    of a backup and a restore, starts it again on the same folders, and
    checks what it says then, and that it says nothing once the dialog
    was closed. The test notes what the app grants itself and gives
    back.
  - `RoomAndStopTest` is about an app with large files. A backup that is
    one byte too large for the phone is refused before the question, also
    when the phone fills up after it, and one without a length is read. A
    backup that is cut or changed is damaged, also on a full phone. What a
    stopped restore left does not count against the room.
    It stops a backup, its check, a look and a restore at each step, also
    while the storage app hangs or fails, and checks what the dialog says
    at once, what is left, and that an older backup stays whole until the
    document is opened. Two moments cannot be stopped: the last one of a
    backup, and a restore that writes. An app with small files has none of
    it.
  - `BackupMarkTest` checks the file behind that: every line it writes
    and reads, that it says nothing for a line it does not know, and
    that storage that takes no file stops nothing.
  - `BackupWordsTest` shows each dialog of a backup and a restore in a
    made-up app, "Lists", without files and with them, and compares every
    word, what each button does, and the numbers, dates and times in the
    phone's language and clock. The words of the app come from the test,
    because a library has no resources of its own for its unit tests.
  - `BackupFlowTest` shows the section "Backup" and the dialogs on one
    screen of that app, and taps through a backup and a restore with the
    documents of the test file picker, and through a backup without a
    recovery key.
    It checks the notes, that leaving the picker shows nothing, that a
    picker that answers with one of the app's own files counts as left,
    that the app lock opens its screen, also over a dialog, that sync
    goes on through the function of the app, and that the screen stays on
    only while an app that stores files works.
  - `OtherBackupsTest` tries the backups of another writer of
    `core/testing` ([Shared test helpers](#shared-test-helpers)): each is
    a real backup that holds what the test named, and the keys of other
    recovery words are refused as other keys.
  - `ExportTest` also checks the progress of writing: the bytes of the
    files out of the total the app gave, and no total without one.
  - `AppChecksTest` checks that a check gives the app's own checks the
    data version, every record and every file, then the end, and never
    restores. What the app's checks refuse, at any step, passes through
    and changes nothing. A file that is also cut is damaged or changed.
    A restore that finds another backup in the file gives it to the
    app's checks before the app asks again.
  - No test opens the picker itself. That is checked by hand with the
    first app, Water
    ([emulator-tests.md](emulator-tests.md#what-an-emulator-cannot-check)).
  - `RoundTripTest` also checks the counts of records that are not
    deleted, per type name: the same when a backup is written and when
    it is checked.
- `core/sync-client` has 23 test classes with 227 tests. They are the
  items for `core/sync-client` of "What the tests must cover" in
  [sync-protocol.md](../architecture/sync-protocol.md#what-the-tests-must-cover),
  the layouts that the Sync app reads from a data app and a data app
  from the Sync app (`CourierLayoutsTest`), what an app that stores no
  files answers about them (`NoSyncFilesTest`), the count of an app's
  files against its limit (`StreamRoomTest`), the parts of sync as an
  app builds them (`SyncPartsTest`), and the section "Sync"
  of a data app's Settings (`DataAppSyncTest`, `SyncSectionViewModelTest`,
  `SyncLineFormatTest`).
  - They use real keys: `SoftwareKeysApp` from the
    [test fixtures](#test-fixtures) of `core/crypto`. A made-up app,
    Lists, keeps items and files in a Room database on the system SQLite
    under Robolectric, with the seven `sync_` tables. A server in memory
    (`TestServer`) follows the rules of the protocol, and `TestDevice`
    plays the Sync app's part.
  - `ManyDevicesPropertyTest` runs 30 histories of three devices, with
    160 random steps each: edits, deletions, wipes, files, and file keys
    sealed again, often at the same millisecond; runs that stop after
    any call, pages that come twice or late, batches that lose their
    answer, comparisons, and a server put back to an earlier day. Every
    device must end with the same records: each record the history made,
    and no other, in the version of its newest write. Each file's stream
    must hold the bytes it was made with, and one more run must send
    nothing. The 30 histories run twice: in an app that wipes deleted
    records, and in one that does not. Each history has a seed, which
    repeats it.
  - `SyncOrderTest` puts every step of the order for ties against each
    other. `LayoutsTest` checks the byte layouts, and refuses pages and
    answers that break them.
  - `SendRulesTest`, `ComparisonTest`, `SkipsTest`, `StreamsTest` and
    `NewRecoveryKeyTest` take the rules one by one, also a whole stream
    that a restore put in the place of a damaged one, and a stream that
    cannot be opened or read now, which holds up nothing else of the app.
    `DamagedStreamsTest` gives two phones different streams of one file:
    a good stream is never replaced, a damaged one only after the app
    read it, and two good ones do not go back and forth.
    One case of
    `NewRecoveryKeyTest` syncs through the app's own `record` keyset
    with both recovery keys in it, and `SyncKeys.ofSealer`, as the apps
    do. The others hold the keys of each recovery key apart. `CallsTest` checks
    the calls that are refused, a stop inside a call's transaction,
    made with an SQLite trigger, and the app's steps after each page and
    after the last.
  - A stop between a batch and its `exported`, a stop before the app's
    step after the last page, and a comparison stopped at each call
    each end with the app started again: its database is opened again
    from its file, by a new client (`SyncTest.reopened`).
  - `SyncSqlTest` checks that the SQL of `SyncStore` writes only the
    `sync_` tables
    ([ADR 0044](../adr/0044-sync-tables-in-each-data-app.md)).
    `SyncTablesTest` holds the SQL that an app's migration runs to add
    them to what Room writes for them, in the committed schema of Lists.
  - `CourierAnswersTest` makes every call of a data app as the Sync app
    makes it, with bundles and pipes, on a device of Lists: what each
    call reads and gives, a refusal, and every argument that is missing,
    of another type or outside its limits, which gets no answer.
    `CourierProviderTest` calls the courier provider as Sync, as other
    apps and with no caller, and a data app's calls to the Sync app
    with every answer. `ManifestTest` reads the module's manifest.
  - `DataAppSyncTest` checks the line under the switch in the spec's
    order, and the pokes, on Lists. `SyncSectionViewModelTest` checks
    that a tap is written in order and also after the screen is left,
    and that a read the tap overtakes does not turn the switch back.
  - `SyncPartsTest` checks, on Lists, that the client, the answers to the
    Sync app and the section are parts of one sync, that only an app with
    files says that they wait for Wi-Fi, when the streams are looked at,
    and what follows a restore.
  - `CourierOnAndroidTest` runs on the emulator
    ([emulator-tests.md](emulator-tests.md#the-tests-of-the-courier-interface)).
- Catalog has `CatalogScreenTest`. It starts the app's activity and checks
  the title is a heading, which is what TalkBack announces, that every page
  has a button at least 48 dp tall, that each page opens and back returns,
  and what TalkBack hears for a contrast.
- Catalog also has `ComponentPagesTest`. It opens each component page and
  checks the components where they sit: labels and roles, touch targets
  that do not overlap, a tick box inside its row's touch target, the
  disabled states, the rows with a tick box, the row with a progress
  bar, which is one item and no progress bar, the components to try, the
  section headers as headings, the loading state as "in progress", and
  the loading and error states to try as polite live regions.

- `core/notify` has six test classes with 136 tests
  ([notifications.md](../architecture/notifications.md#tests)). Its
  test fixtures, `NotifyTestDevice`, let the tests of an app with
  reminders read and change what Robolectric's Android holds of its
  alarms and notifications without naming Android's classes
  ([Test fixtures](#test-fixtures)).
  - `AlarmSyncTest` runs the rules for alarms with `TestClock` of
    `core/testing` and a stand-in for Android's alarms. No test waits
    for real time.
  - `AlarmManagerSchedulerTest` and `NotifyTest` use Robolectric's
    `AlarmManager` and `NotificationManager`. Robolectric offers the
    broadcast of a waiting alarm only as a field it marks as
    deprecated. Two small helpers of the tests read it, and silence
    that one compiler warning there.
  - `NotifyTest` and `PermissionQuestionTest` run with the app class
    `TestApp`, a `NotifyHost`, set with `@Config(application = ...)`.
  - `ManifestTest` reads the module's `AndroidManifest.xml`.
  - `NotifyBoundaryTest` reads the source of every other module under
    `android/`, and fails if a file names `android.app.AlarmManager`,
    a class that starts with `android.app.Notification` or
    `androidx.core.app.Notification`, `androidx.core.app.AlarmManagerCompat`,
    imports `android.app.*` or `androidx.core.app.*` with a star, or
    names `ALARM_SERVICE` or `NOTIFICATION_SERVICE`. It has the limits
    of `CryptoBoundaryTest` above.
- `core/security` has 39 test classes with 443 tests
  ([security-screens.md](../architecture/security-screens.md#tests)).
  `CourierPeersTest` checks how the Sync app finds the data apps and
  checks a caller of its courier provider, and how a data app checks
  the Sync app.
  - `FlowViewModelsTest` runs every flow of the recovery key through its
    ViewModel, with real keys from `SoftwareKeysApp`. Work runs on the
    test's own thread, so each state shows right after each call. The
    system prompt is answered by calling what the screen calls.
  - `SecurityActivitiesTest` starts the four screens under Robolectric,
    with the app class `TestHostApp`, a `SecurityHost`. It reads the
    window's flags and what the field tells the keyboard.
  - `ConfirmWordsTest` draws the screen with the four words that confirm
    a new key in a plain activity, which it adds to Robolectric's
    package manager first, as the tests of `core/design` do.
  - `WordInputTest` checks what a word field accepts, with no Android.
  - `AppLockWatcherTest` starts and stops plain screens with
    Robolectric's activity controller, moves a clock of its own instead
    of Android's, and turns Robolectric's screen off and on. It checks
    when the app locks and what the windows hide.
  - `AppLockGateTest` draws a screen in `AppLockGate`, with real drawing
    (`GraphicsMode.NATIVE`), so that it can count the frames of the
    screen while the app is locked. It delivers a picker's result with
    Robolectric while the app is locked, and answers the system prompt,
    with the key and with no key, through a shadow of Robolectric's
    `ShadowBiometricPrompt` that keeps the key the prompt got, so that
    it checks that Android's prompt gets the key of the step.
    `AppLockGateWithoutAWatcherTest` uses an app class that never starts
    its watcher.
  - `AppLockViewModelsTest` runs the lock screen, the app lock screen and
    turning the app lock on through their ViewModels, with real keys, as
    `FlowViewModelsTest` does. A dispatcher of its own holds background
    work back, so that a test can stop the screen while the prompt still
    reads the kept key. `AppLockActivitiesTest` starts the app lock
    screen and checks its labels and touch targets.
  - `AppLockAsksAgainTest` starts the app lock screen, locks the app
    while its settings show, and comes back. It holds back every read of
    a key file on a background thread, so that the first frame is always
    drawn before the keys are read.
  - `AppLockCheckTest` tries the app lock check of `core/testing` on
    sample screens, which it adds to Robolectric's package manager. A
    library has no merged manifest of an app, so each test names the
    activities it would hold. `AppLockCheckWithoutALockedAppTest` uses
    an app class whose app lock is off.
  - `CaptureWholeScreenTest` tries the capture of a whole screen of
    `core/testing` ([Screenshot tests](#screenshot-tests)) on sample
    screens. It is here because `core/testing` itself has no Compose. It
    makes no image. It checks the path of each one, how far each part had
    scrolled then, and that the capture fails when a committed image is
    left over. `WaitUntilDrawnTest` lets Android skip frames on purpose,
    and checks that an image after the wait shows the newest one, also
    in a dialog over the page and in each image of a whole screen.
    `WaitsAndTapsTest`, `FilePickerTest` and
    `DamagedFileCheckTest` are here for the same reason. They try the
    waits, the taps, the file picker and the check of a damaged file of
    `core/testing` ([Shared test helpers](#shared-test-helpers)), also
    with what must fail.
  - `NewAppForTestsTest` checks that the app class with no recovery key
    has keys only once the test gives them.
  - `FirstNeedTest.kt` holds three classes for the dialog that shows
    when the recovery key is first needed.
    `FirstNeedFormTest` is plain code. `FirstNeedTest` draws the dialog
    on a sample screen in an app with no recovery key, with a setup that
    stopped, and with a key, reads which screen each button starts from
    Robolectric, and stores a key before it lets that screen close.
    `FirstNeedBehindTheAppLockTest` draws it inside a gate and locks the
    app.
  - `SecurityContentTest` draws the security screen with no key, with a
    setup that stopped and with a key, and checks that only the first
    says how to enter a key that another app of the suite has.
  - `MissingKeyFilesTest` deletes key files of a real app in every
    combination, draws the security screen, enters the words, and starts
    over without them.
  - `DamagedFileGateTest` draws the question about a damaged file and
    its section of Settings, and counts the new starts of the app, which
    would end the test.
  - `DataAppGateTest` draws a sample screen in the one gate of an app
    with a database, with the app lock on and a file that is damaged, and
    answers the system prompt.
  - `SettingsKeysTest` reads what Settings shows about the keys of a real
    app, for an app of each kind (`UnreadKeys`), with key files that are
    deleted, cut or cannot be read, and with a move of the file keys that
    fails or is slow. `SecuritySectionTest` draws the section "Security"
    with each state, and reads the words for TalkBack and which screen
    each row starts from Robolectric.
  - `AppLockContentTest` draws the app lock screen with the app lock on,
    and checks that an app without notifications gets no choice about
    their text. It draws the lock screen of an app that cannot tell
    whether its app lock is on, and taps its button to the words.
  - `AppLockWatcherTest`, `AppLockGateTest`, `AppLockViewModelsTest`,
    `FlowViewModelsTest`, `HandoverViewModelsTest` and
    `SettingsKeysTest` cut the `file-key` keyset file after its first bytes, so that no Lock key can be named.
    `AppLockWatcherTest` also starts a new watcher as after Android
    stopped the app. A screen of its own keeps what it was last told
    about Android's picture of it, which Robolectric does not record. To
    make a read of the keys fail, it installs a security provider named
    as Play services' own, which `core/crypto` refuses, and removes it
    after.
  - `AppLockGateTest` and `AppLockActivitiesTest` wait for the state
    they read
    ([Tests that wait for a background thread](#tests-that-wait-for-a-background-thread)).
- `core/money` has three test classes with 33 tests: the table of
  currencies, what is typed, the decimal mark of the phone's language,
  the largest amount that the app gives, the totals, how an amount is
  shown and what TalkBack reads for it and for a price, in every language
  and region of Android, and the names of currencies and their search
  (`MoneyTest`);
  the words under a wrong amount, also with a German phone's marks
  (`MoneyWordsTest`); and the currency dialog, with a read that the
  database refuses or that ends late, with only some of the currencies,
  and with the names after the phone's language changed
  (`CurrencyDialogViewModelTest`). Each app
  that backs up money checks the table against the one of its own data
  version.
- `core/photos` has 35 test classes with 399 tests. The file part: the
  folder of streams, which comes only from the app's database file and
  goes aside with it, its parts, what a sweep takes and what it could not
  remove, a stream that moves in, and a folder that cannot be read
  (`StreamStoreTest`); a new file whose key cannot be made, whose stream
  cannot be stored, whose content fails, or whose app locks, of which
  nothing stays, one whose caller goes, which is finished, and one that
  the app looks into before it keeps it, also while it is locked
  (`NewFileWriterTest`); the states of a file, also while a keyset file
  is damaged, and a copy that is saved, that damage stops, that fails, or
  that is stopped where it is (`StreamReaderTest`); a file that is read
  from any place, by several threads too, one that is damaged, cut or
  gone, a read that the storage fails, and one that is closed while it
  opens or is read (`OpenPlacesTest`); a picked
  file with a provider that ends early, gives no size, a wrong one or no
  end, or fails, a phone without room before and while it is written, the
  largest file, a locked app, a file that the app does not want once it
  saw it, and **Stop** at each step, also while a provider that does not
  listen keeps the app waiting, and while the file waits behind another
  (`PickedFileWriterTest`); what a provider says of a file, and that no
  address is in the log (`PickedDocumentTest`); what the app asks the
  picker for, and that it takes no file of its own from it
  (`FilePickerTest`); the names and types that it stores
  (`FileNamesTest`); the adding of several files one after the other with
  its line: each reason why one is not added, one that is here already,
  **Stop** at each step, a second pick, a locked app, a database or a
  phone that refuses, a flush that fails, a stop of the app, and that the
  next file waits for the thumbnail of the last one (`FileAddsTest`); the trash that empties itself, and that a wrong clock
  does not empty it, with what the app keeps of both on this phone only
  (`TrashByAgeTest`); the thumbnails beside the streams: the example in
  crypto-design.md, a new key each time, one in the place of another or of
  a file, each changed byte, a file erased while its thumbnail is written,
  a full phone, and keys that are not there now (`ThumbnailStoreTest`); a
  reader that hangs, which **Stop** and a limit of time leave behind, that
  each one counts until it ends and is waited for once, and what it still
  answers, which is forgotten (`ReaderThreadTest`);
  the new files until their records are written,
  and which streams go, also while a Save writes, while a backup reads,
  and when the database refuses the look (`StreamKeeperTest`); the look
  through every file before a backup, with a file that fails once or
  twice, one that gets a new stream meanwhile, one that cannot be looked
  at afterwards, a key that does not open, nothing kept open while the
  keys may not be used, a lock and an unlock that the look is not told
  of, and whether a copy in a backup is whole (`FilesLookTest`); the
  document of a copy, with a storage app that answers in its own way
  (`ChosenDocumentTest`); the move of the file keys, with an app that
  locks at each step, a locked phone, an open Undo, a file being made, a
  new file with no record, a damaged key, a read or a flush that fails
  and a database put aside (`FileKeyMoveTest`); and that the file part
  names no photo (`FilesBoundaryTest`). They keep the records of an app
  in memory (`TestRecords`), with real keys from `SoftwareKeysApp`. The
  photo part: that a picture is decoded in one place only, with its limit
  of 210 million pixels (`PictureDecoderTest`); the number of a picture
  that is being decoded, with an app that ends in it once or twice, a
  file that was erased and a number that cannot be read
  (`PictureTriesTest`); the making of the stored photo: a JPEG in sRGB of at most
  2048 pixels on its longer side, white for what is transparent, a photo
  stored sideways turned upright by its EXIF data, nothing of the
  original but its pixels, an image of more than 210 million pixels
  refused from its header alone, and a picked photo whose grant has ended
  (`PhotoMakerTest`); the most bytes of an app (`PhotoAddsTest`); the
  image of a photo, and none of one that is no image or of another length
  than its record says (`PhotoImagesTest`); the thumbnails of pictures, and
  of videos with a stand-in for Android's media service: their size and
  shape, one at a time, a row that goes, a lock at each step, a file that
  gives none, a service that never answers, and a picture that was given
  up and still works (`ThumbnailsTest`), and how an image is made smaller
  and cut (`ImageFitTest`); the picture of a file: its size, what shows in
  its place, when it is dropped, that a swipe past many decodes one at a
  time, and that it waits for no decoder that hangs
  (`OpenPicturesTest`); the capture files, one for each camera, and
  which of them go (`PhotoCameraTest`); the camera
  provider in an app that has no camera, and with another authority
  (`CameraProviderTest`); what an app starts of Android's camera, photo
  picker and "create document" screen, and which answers it takes
  (`PhotoIntentsTest`); how a form starts them,
  one at a time, also with no app for them, and the end of the camera's
  grant (`PhotoActionsTest`); the photos of an open form: each answer of
  the camera and the picker, the counts, a photo still being made as its
  form closes, a Save that is written, refused, or meets the end of its
  form, a second press, many presses in one instant, and two windows,
  each with an open camera (`PhotoQueueTest`); what the form shows of
  them, with the states of the photos while the app is locked or its
  database refuses, and **Save a copy** (`PhotosOnScreenTest`); the section of the form, with its words
  for TalkBack and a photo that meets damage as it is read
  (`PhotosSectionTest`); what TalkBack reads of the photo view, that it
  reads no photo while the app may not use its keys, **Try again**,
  damage that only the read finds, and one copy at a time
  (`PhotoViewTest`); how a picture zooms and moves under the fingers and
  with TalkBack (`ZoomableImageTest`); and how far a zoomed photo can be
  dragged (`PanLimitsTest`). The tests of Meals run the same code with Meals'
  database, form and screens.
- `feature/water` has 17 test classes with 307 tests: the units, the
  goal of a day, the settings in use and the next reminder as plain code
  (`UnitsTest`, `RulesTest`, `NextReminderTest`), the schema
  (`WaterDatabaseTest`), the repository, the backup content and the
  ViewModels on a database in memory (`WaterRepositoryTest`,
  `WaterBackupContentTest`, `ViewModelsTest`), how numbers are shown
  (`WaterFormatTest`), the reminders (`WaterRemindersTest`,
  `ReminderBookTest`, `RemindersViewModelTest`), that Today, History, an
  open day, Settings and the reminder line show their data again after a
  read failed, or if the database could not be read when they started,
  with and without a write, that an open sheet, its unit, an Undo and
  the settings read last stay meanwhile, and that every screen keeps its
  error once Room could not begin to watch the tables for writes
  (`FailedReadsTest`), that a write which the database refuses changes
  nothing, is named on the screen and keeps what was typed
  (`RefusedWritesTest`), backup and restore
  and the licences (`BackupViewModelTest`, `LicencesTest`), and sync
  (`WaterSyncContentTest`). The tests of its section "Sync" are in
  `core/sync-client`.
  - `WaterDatabaseTest` migrates a database of version 1 with rows to
    version 2, and checks the rows, their record fields, their change
    numbers, the counter and the empty `sync_` tables.
  - `WaterSyncContentTest` sends a phone's drinks, goal and settings
    through `core/sync-client` to a second phone with the same recovery
    key, which takes them as they were.
  - The tests of the reminders build a real `Notify` on Robolectric's
    Android, as the app class does, with a worker that runs each piece at
    once (`RemindersSetup`), and call the handler and the buttons as
    `core/notify` calls them. They read what is shown through
    `NotifyTestDevice`.
  - The ViewModels run their work at once, with
    `Dispatchers.Unconfined`, and each test waits up to five seconds for
    the state it expects. No coroutine test library is needed.
  - The tests of the order of two changes in Settings decide that order
    themselves. The screen and its database work on one thread,
    `NewestFirstWork`, which the test holds while it makes the changes.
    When the test lets go, that thread takes the newest work first, the
    order two changes can take on a busy phone. The test then waits
    until the thread has nothing left to do.
  - `WaterBackupContentTest` also writes a whole backup through `Backups`
    of `core/backup`, to a document behind `TestDocuments` of
    `core/testing`, and restores it on a second app with the same
    recovery key. Every case that a restore refuses, Water's checks for
    the check of a backup refuse too, and every restore it takes passes
    them first.
  - `BackupViewModelTest` runs a backup and a restore
    through `BackupViewModel` of `core/backup`, with real keys from
    `SoftwareKeysApp` and documents behind `TestDocuments`. It checks the
    rows of Settings (`KeysViewModel`) with no key, a setup that stopped,
    a key, and keys that cannot be read now; the count of drinks,
    without deleted drinks, goals and settings; a file that fails its
    check, one that holds something Water cannot read, and one that
    cannot be read again; each of the six answers and
    the three failures, also a restore that the database refuses;
    Cancel at the question; a restore on the same phone, which cannot
    undo a deletion; a restore from another phone; that the reminders
    follow, that the restore stands when they cannot read the
    database after it, and that the Sync app is then poked; that a
    second request before the first screen
    opened is ignored; that a pending move of the file keys is
    finished only with keys; and that a start of the app ends such a move
    and deletes what a stopped restore put aside. A trigger that aborts
    every write to a table stands for a disk that refuses a write, and a
    table that is gone for a database that cannot be read. `WaterRemindersTest` has
    four tests of `afterRestore`. `LicencesTest` gives the parts that
    ship, with the name and the SHA-256 of each licence as
    [third-party.md](third-party.md) records them, to `LicencesCheck`
    ([Shared test helpers](#shared-test-helpers)). Every app has this
    test.
    `BackupPartsTest` checks that the sections "Backup" and "Security" of
    Settings show nothing until the keys were read.
- `app/water` has eight test classes on the JVM, and one on the
  emulator. Most of their tests are screenshots.
  - `EveryScreenIsBehindTheAppLockTest` also locks the app over each
    sheet and dialog, with the dialogs of backup and restore and the
    progress dialog, held open by the test. It covers the Licences list
    and a notice too.
  - `DamagedFileTest` starts Water on a phone whose `water.db` is
    damaged, on a real file: the question shows in place of the screens,
    and the file stays byte for byte. It does the same where only the
    write-ahead file is left, and where nothing is. In Settings it
    deletes a file that was put aside. Every data app has this test. It
    gives its screen, its words and its app classes to `DamagedFileCheck`
    ([Shared test helpers](#shared-test-helpers)).
  - `WaterManifestTest` names everything Water's merged manifest lets
    another app reach: five permissions and none that it defines;
    Water's screen, with the launcher's intent filter and no other, and
    the eight of `core/security`; and as the only
    exported parts Water's screen, the two parts of the handover
    between apps, the handover screen and the status provider, and the
    courier provider of `core/sync-client`, all three with no permission
    ([ADR 0041](../adr/0041-the-handover-between-apps.md),
    [sync-protocol.md](../architecture/sync-protocol.md#no-permission-of-our-own)).
    It also checks the `<queries>`, the Sync app's two courier
    authorities among them.
  - `WaterRemindersTest`: the reminders from end to end through
    Robolectric's `AlarmManager`, the receivers of the merged manifest
    and the buttons' pending intents. After a restore the alarm moves,
    and a reminder that no longer fits is removed.
  - `WaterRemindersWithTheAppLockTest`: with the app lock on, a reminder
    shows in its hidden form, without buttons. Its app class has the app
    lock on.
  - `WaterScreensTest`: what the screens do and what TalkBack hears,
    with **Undo** under an open sheet, the switch of sync, the pokes
    after each write and **Open Sync**.
  - `WaterBackupScreensTest`: the rows of Backup and Security, also
    while the recovery key cannot be read, and what each opens, the
    first-need dialog and "go on after", a backup and a
    restore on the screen through `TestDocuments`, the answers, that the
    file picker waits until the keys were read, the Licences screen,
    where a notice beside the list opens at its top, TalkBack labels and
    touch targets. It reads the intent of the file picker from
    Robolectric and hands the result back as the picker would.
  - `WaterScreenshotTest`: the screenshots of every screen, sheet and
    dialog. The two dialogs after a stop in the middle of a backup or a
    restore are here for every app.
  - `SyncAppOnAndroidTest` runs on the emulator, inside Water, with the
    Sync app installed beside it
    ([emulator-tests.md](emulator-tests.md#between-two-apps)).
- `feature/reminders` has 17 test classes with 329 tests: the occurrences
  of each repeat, the rule and the mark with the examples of the spec,
  in Tbilisi and Berlin, the limits, and when a time of the form has
  passed, also in the two hours of summer time, as plain code
  (`OccurrencesTest`, `ReminderRuleTest`, `ReminderLimitsTest`,
  `FormRulesTest`), how the screens write dates, times and repeats and
  what TalkBack reads for them (`RemindersFormatTest`), the phone-only
  file, also after the disk refused a
  write (`ReminderBookTest`), the schema
  (`RemindersDatabaseTest`), and the repository, the backup content and
  the ViewModels on a database in memory (`RemindersRepositoryTest`,
  `RemindersBackupContentTest`, `ViewModelsTest`), the notifications
  (`RemindersAlarmsTest`, `NotificationsViewModelTest`), that both
  lists, with the question and the snackbar of Past, and the form with
  what is typed show their data again after a read failed, as Water's
  screens do, and that a tap on a notification then opens Upcoming
  (`FailedReadsTest`), backup and
  restore and the licences (`BackupViewModelTest`, `LicencesTest`), and
  sync (`RemindersSyncContentTest`). The ViewModels run their work at
  once, as Water's do. The tests of a form whose sheet was swiped away
  while Save wrote hold its work until then: a save refused by the
  database or at 500 reminders opens the form again, unless another
  form opened meanwhile. A trigger that aborts every write to the
  table stands for a disk that refuses a write: a refused save keeps the
  form open, and a refused delete, **Delete all** or Undo changes
  nothing and says so. A snackbar that is undone or goes only once a
  newer one has come leaves that one, with its Undo.
  - `RemindersDatabaseTest` migrates a database of version 1 with rows
    to version 2, as Water's does.
  - `RemindersSyncContentTest` sends a phone's reminders through
    `core/sync-client` to a second phone with the same recovery key,
    which takes them as they were. It checks what follows on the second
    phone for each kind of change of the spec's table: a new reminder, a
    new time, a new title alone, a delete and one that comes back, and
    several versions in one fetch, after each page. A page that rolled
    back, also one whose versions ended at the stored time, and a new
    time made on the phone in the meantime, also one changed back to the
    time that came, are not followed; a new title made there is. A step
    that cannot read the database keeps what came for the step after the
    last page, and a step after a page never throws.
  - `RemindersRepositoryTest` checks that the step reads the reminder
    only once it holds the lock of the entries, so an edit made
    meanwhile wins, and that every write that moves entries says so while
    it still holds that lock.
  - `RemindersAlarmsTest` checks, through the app's real services, that
    what sync brought takes its notification away and pokes no Sync
    app, while every write of the app's own does.
  - `RemindersBackupContentTest` also writes a whole backup through
    `Backups` and restores it on a second app with the same recovery
    key, as Water's does. It checks that a restore hands on the
    reminders it took, as it wrote them, and only those, once its
    transaction is written. `RemindersRepositoryTest` checks that what
    follows then reads nothing from the database. Its checks for the
    check of a backup are tested as Water's are.
  - `BackupViewModelTest` is a copy of Water's, with a second phone
    (`AnotherPhone`) that makes the backups to restore. It also checks
    the example of the spec, a restore on Monday at 12:00, and that a
    reminder the restore took loses its notification and its snooze,
    while one it did not take keeps its snooze. The screens of the app
    open the file picker only once the keys were read, and a start
    deletes what a stopped restore put aside.
  - `BackupPartsTest` is a copy of Water's.
- `app/reminders` has eight test classes:
  - `EveryScreenIsBehindTheAppLockTest`, a copy of Water's. It also
    locks the app over the form, new and to edit, its date and time
    pickers, the question of Delete all, the question for
    notifications, the dialogs of backup and restore and the progress
    dialog, held open by the test, and the Licences list and a notice.
  - `DamagedFileTest`, as in Water.
  - `RemindersManifestTest` names everything Reminders' merged manifest
    lets another app reach, as `WaterManifestTest` does for Water: five
    permissions and none that it defines, Reminders' screen, with the
    launcher's intent filter and no other, and the eight of
    `core/security`, and as the only exported parts Reminders'
    screen, the two parts of the handover and the courier provider of
    `core/sync-client`, with the `<queries>`.
  - `RemindersScreensTest`: what the screens do and what TalkBack hears,
    on a phone and on a tablet, with **Undo** under an open form, the
    switch of sync, the pokes after each write and **Open Sync**.
  - `RemindersBackupScreensTest`, a copy of Water's
    `WaterBackupScreensTest`: the rows of Backup and Security and what
    each opens, the first-need dialog with the sentence about another
    app's key, a backup and a restore on the screen, which pokes the
    Sync app while sync is on, a tap on a reminder while a backup is
    written, whose form opens only after the dialog, the answers, and the
    Licences screen, where a notice beside the list opens at its top.
  - `RemindersNotificationsTest` and
    `RemindersNotificationsWithTheAppLockTest`: the notifications from
    end to end through Robolectric's `AlarmManager` and the receivers of
    the merged manifest, and their hidden form with the app lock on.
  - `RemindersScreenshotTest`: the screenshots of every screen, sheet
    and dialog. The date picker shows June 2100, because Material's
    picker marks the real today in the month it shows.
- `feature/tasks` has 18 test classes with 413 tests: the dates of each
  repeat with the examples of the spec, the limits of every column and
  the rules that join two, the reminder number and moment, also in the
  two hours of summer time, the one alarm of a task, the order of each
  screen, and the rules of the form, as plain code (`RepeatDatesTest`, `TaskLimitsTest`,
  `TaskRemindersTest`, `TaskOrderTest`, `FormRulesTest`), the phone-only
  file, its limits and the reminder number its entries count for, also
  after the disk refused a write (`TaskBookTest`), the schema
  (`TasksDatabaseTest`), and the repository and the ViewModels on a
  database in memory (`TasksRepositoryTest`, `ViewModelsTest`), that
  Today, Lists, an open list with its question and its snackbar, and
  the form with what is typed show their data again after a read
  failed, or if the database could not be read when they started, with
  and without a write, that the form still
  closes with its task, and that every screen keeps its error once Room
  could not begin to watch the tables for writes (`FailedReadsTest`), how
  the screens write dates, times, repeats and rows, and what TalkBack
  reads for them (`TasksFormatTest`), and the reminders
  (`TasksAlarmsTest`, `NotificationsViewModelTest`), on a real `Notify`
  as Reminders' tests build it (`AlarmsSetup`), and backup and restore
  and the licences (`TasksBackupContentTest`, `BackupViewModelTest`,
  `LicencesTest`), and sync (`TasksSyncContentTest`). The
  ViewModels run their work at once, as Water's do. The tests of a form
  whose sheet was swiped away while Save wrote hold its work until
  then: a save refused by the database, at 5,000 tasks or by a due date
  that sync changed opens the form again, unless another form opened
  meanwhile, and a new task saved then still says "Task added". A trigger that
  aborts every write to a table stands for a disk that refuses a
  write, and a table that is gone for a database that cannot be read:
  the tests check that nothing changes and what the screen says.
  Another name for a column or a table stands for a database that cannot
  be read for a moment.
  - `TasksBackupContentTest` checks the bytes of the spec's example,
    every limit and rule that a restore refuses, and writes a whole
    backup through `Backups` and restores it on a second app with the
    same recovery key, as Reminders' does. It checks that a restore
    hands on the tasks it took, as it wrote them, and only those, once
    its transaction is written. `TasksRepositoryTest` checks that what
    follows then reads nothing from the database. Its checks for the
    check of a backup are tested as Water's are.
  - `BackupViewModelTest` is a copy of Reminders', with a second phone
    (`AnotherPhone`) that makes the backups to restore. It also checks
    that a task the restore took counts from that moment, loses its
    notification and its snooze, or its entries when it came back
    done, while one it did not take keeps its snooze.
  - `BackupPartsTest` is a copy of Reminders'.
  - `TasksDatabaseTest` migrates a database of version 1 with rows to
    version 2, as Reminders' does.
  - `TasksSyncContentTest` sends a phone's lists and tasks through
    `core/sync-client` to a second phone with the same recovery key,
    which takes them as they were. It checks what follows on the second
    phone for each kind of change of the spec's table: a new task, a new
    time, a tick that moves a repeating task or ends one, a new title or
    list alone, a delete, a task open again and one that comes back, and
    several versions in one fetch, after each page. A page that rolled
    back, also one whose versions ended at the stored time, and a change
    made on the phone in the meantime, also one changed back to the time
    that came, or a tick and its Undo, are not followed; a new title made
    there is. A cleared tick that a version from sync overtakes writes
    nothing and leaves what sync kept. A task that comes before its list keeps its list, and a
    list deleted elsewhere leaves a task added to it as it is. A step
    that cannot read the database keeps what came for the step after the
    last page, and a step after a page never throws.
  - `TasksRepositoryTest` checks that the step reads the task only once
    it holds the lock of the entries, so an edit made meanwhile wins,
    that every write that moves entries says so while it still holds
    that lock, and that every write of a list pokes.
  - `TasksAlarmsTest` checks, through the app's real services, that what
    sync brought takes its notification away and pokes no Sync app, nor
    do the handler and **Snooze 10 min**, while every write of the
    app's own does.
- `app/tasks` has eight test classes:
  - `EveryScreenIsBehindTheAppLockTest`, a copy of Water's. It also
    locks the app over the form, new and to edit, its list dialog and
    its date and time pickers, the dialog of New list and Rename, a
    list's menu, the questions of Delete list and Delete done tasks,
    the question for notifications, the dialogs of backup and restore
    and the progress dialog, held open by the test, and the Licences
    list and a notice.
  - `DamagedFileTest`, as in Water.
  - `TasksBackupScreensTest`, a copy of Reminders'
    `RemindersBackupScreensTest`: the rows of Backup and Security and
    what each opens, the first-need dialog with the sentence about
    another app's key, a backup and a restore on the screen, which pokes
    the Sync app while sync is on, a tap on a reminder while a backup is
    written, whose form opens only after the dialog, the answers, and the
    Licences screen, where a notice beside the list opens at its top.
  - `TasksManifestTest` names everything Tasks' merged manifest lets
    another app reach: five permissions and none that it defines, the
    three receivers of `core/notify`, none exported, Tasks' screen, with
    the launcher's intent filter and no other, and the eight of
    `core/security`, and as the only exported parts Tasks'
    screen, the two parts of the handover and the courier provider of
    `core/sync-client`, with the `<queries>`.
  - `TasksScreensTest`: what the screens do and what TalkBack hears, on
    a phone and on a tablet. A tick is a real touch on the tick box, or
    TalkBack's action on the row. It also checks that the keyboard is
    asked not to learn a title or a list's name, in the windows of the
    sheet and the dialog. It also checks **Undo** under an open form, the
    switch of sync, the pokes after each write and **Open Sync**.
  - `TasksNotificationsTest` and
    `TasksNotificationsWithTheAppLockTest`: the reminders from end to
    end through Robolectric's `AlarmManager` and the receivers of the
    merged manifest, a tap that opens the task's list with its form,
    the line on Today and the question, and the hidden form with the
    app lock on.
  - `TasksScreenshotTest`: the screenshots of every screen, sheet,
    dialog and menu. The date picker shows June 2100, because
    Material's picker marks the real today in the month it shows.
- `feature/notes` has 20 test classes with 431 tests: the limits of every
  column, the wiped form, and how a title, a text, a file name and a
  type are kept (`NoteLimitsTest`), the marks of the text, the
  formatting bar, Enter and a tap on a box (`NoteFormattingTest`),
  search, a pasted search of two lines, the order of the list, what a
  row shows and the 1,000 characters it keeps, with a match that goes
  on past them, and the places in bold worked out from a row
  (`NoteSearchTest`), as plain code; the schema, the step from version
  1 to 2, `secure_delete` on the
  connection that writes and the checkpoint that cuts the write-ahead
  file to zero, on a database in a file (`NotesDatabaseTest`); the
  repository, with Undo, the wipe, the sweep at start, which first
  repairs the times that Notes 1.0.0 stored outside the limits, and
  deletes a file of a deleted note only with the note's time, a sweep
  the database refuses, which still checkpoints, the pokes, and that a
  save reads the note's files again only after a read of them failed
  (`NotesRepositoryTest`); the adds of files, reading them back, the
  state of each row, **Save a copy**, which never deletes its document,
  so that nothing logs its name, the type of a picked file read without
  `getType`, a file that came incomplete, the added files flushed to
  storage before their last row goes, a look at the storage that failed
  once and calls no file missing, the folder of the streams, when the
  file keys may be used, also with a second screen
  of Notes over the first, a read that waits for them until Notes is
  back, the limit of 1 GB, the first file on a full
  phone and the move of the file keys to the recovery key, with software
  keys on the real code of `core/crypto` (`NoteFilesTest`); the images decoded from their
  streams, scaled down, with one of more than 210 million pixels and one
  that ended Notes, and the intents of the file picker
  (`NoteImagesTest`); the ViewModels and the one snackbar
  (`ViewModelsTest`), with an Undo that the database refuses, a
  message about an add that waits for an Undo to be over, and a list of
  more notes than are read at a time, which reads a note again only
  when it changed or a search needs it, not for a search that differs
  only in case, and keeps nothing of a cleared search, an open note that reads its files' states only
  while their keys may be used, and stops such a read when they may
  not, that shows a version from sync unless
  something typed waits, and its one poke when it closes, and which
  note is open, also after Android
  stopped Notes (`OpenNoteViewModelTest`);
  that the list, a search, an open note with what is typed, its files
  and their states, and Settings show their data again after a read
  failed, or if the database could not be read when they started, with
  and without a write, that another search does not wait for one that
  could not be read, and that every screen keeps its error once Room
  could not begin to watch the tables for writes (`FailedReadsTest`);
  that a cursor move the text field sends before it draws a version
  from sync is not taken for typing over it, with the real field
  (`BodyEditorTest`);
  the clock of the screens (`NotesNowTest`); how far the image view
  lets an image be dragged (`PanLimitsTest`); how the screens write
  times, dates, sizes and percents, and what TalkBack reads for them
  (`NotesFormatTest`); backup and restore and the licences
  (`NotesBackupContentTest`, `FilesLookTest`, `BackupViewModelTest`,
  `BackupPartsTest`, `LicencesTest`);
  and sync (`NotesSyncContentTest`).
  The work runs off the test's thread, and
  each test waits for the state it expects. The pauses before a search
  and a save are the test's own, and so is the clock of the save times.
  A trigger that aborts every write to a table stands for a disk that
  refuses a write, and one that aborts only bringing a deleted row back
  for a disk that refuses an Undo and would take its wipe. Another name
  for a column or a table stands for a database that cannot be read for
  a moment. A test that
  acts while such a write waits gives its database `HoldableWork` to
  work on, and holds it: a write that the test does not hold can be
  done before the test has acted. The limit of
  1 GB is tried with records of files that have no streams.
  `NoteFilesTest` also checks that the length of a
  stream follows the rule of crypto-design.md at the edges of its
  segments, and that a stream that sync moves in ends the damage that a
  read found in the one before, also when the flush after the rename
  fails.
  - The tests of backup and restore run on the real `NotesServices`
    (`NotesPhone`), each phone with its own folder for its streams, its
    keys and its staging, so that a test can restore on a second phone
    with the same recovery key.
  - `NotesBackupContentTest` checks the bytes of the spec's example and
    of the wiped forms, every limit and rule that a restore refuses,
    also at the check before the question, a
    whole backup that comes back on another phone byte for byte, the
    files that are left out, the wipe before a backup, a deleted note
    and a deleted file not yet wiped, each of which stops a backup, also
    one that is deleted right before the records are read, a backup that
    stops when the folder of the streams cannot be listed, which streams
    move in after a restore, also for a file that **Undo** brought back
    after the backup, a file that a read found damaged and that is
    ready again once a restore brings its whole stream, also when the
    flush after the rename fails, a stream that
    cannot move in, also of a
    file that the sweep then deletes with its note, a list of the staged
    streams that cannot be read and a read of the files that fails after
    the sweep, a wiped note that a later edit of another
    copy brings back, more files of one note than an add allows, more
    notes and more file records than a backup reads at a time, the
    progress of a backup and a restore, that what a stopped restore
    left is deleted off the thread that starts Notes, and what every
    start does: the wipe of what a stop left, the streams and parts no
    record needs, and the move of the file keys.
  - `FilesLookTest`: the look through every file before a backup, and
    what a restore replaces, with streams whose storage the test lets
    fail (`FaultyStorage`): files that cannot be read or are damaged,
    which are left out and named, an older backup in the document, whole
    until every file was read, a fault that passes, which leaves no file
    out and marks none, a file whose key cannot be used, which is not
    judged, a cut file that cannot be looked at while the backup is
    written, a lock and a leave during the look, with nothing read or
    kept open until the user is back, a damaged file, which only a whole
    copy replaces, and a database that cannot be read during that.
  - `BackupViewModelTest`: the rows of Settings, also while the keys
    cannot be read, going on after the recovery key with the move of the
    file keys done first, a backup,
    which lets that move go on first too, and what stops one before it
    is written, a backup that holds something Notes cannot read, the
    question with when the backup was made in the phone's time zone, a
    restore, a restore that the database refuses, and the answers.
  - `BackupPartsTest` is a copy of Budget's.
  - `NotesSyncContentTest` sends a phone's notes and files through
    `core/sync-client` to another phone, on the real `NotesServices`: a
    batch of one phone becomes the page of the other, and the test moves
    a stream as the Sync app would. It checks that a file's record waits
    for its stream on the server and while the move of the file keys is
    pending, that a deleted note goes only once wiped, that a file added
    elsewhere to a note deleted here goes with the note's time on both
    phones, while one added after the deletion brings the note back,
    that a file with the note's time stays, that a file that came while
    the Undo of its note was open goes when the Undo ends, also for an
    empty note, whose deletion waits for the end of its Undo, that a file
    that is not on the phone and that Undo brought back gives way to its
    deletion from another phone, and goes to the other phones once a
    restore brings its stream, that a damaged file that a restore
    replaces goes to the other phones too, also when Notes stops right
    after the restore, that a good file stays when
    another phone sends a damaged copy of it, and a damaged one is
    replaced once Notes read it, that a stream fetched again
    counts once in the 1 GB and a fetch under way counts too, that a file
    whose note has not come is left out of a backup, where a fetched
    stream may move in, and what a restore would refuse.
- `app/notes` has six test classes:
  - `EveryScreenIsBehindTheAppLockTest`, a copy of Water's. It also
    locks the app over the menu of a note, the menu of a file, the menu
    of the image view, the question "This note is not saved", the
    dialog "Saving a copy", the dialogs of backup and restore and the
    progress dialog, held open by the test, and the Licences list and a
    notice.
  - `DamagedFileTest`, as in Water. The stream of an attached file
    stays too, also when `notes.db` is gone. It also starts Notes for
    the first time on storage that takes no file.
  - `NotesBackupScreensTest`, a copy of Tasks' `TasksBackupScreensTest`:
    the rows of Backup and Security and what each opens, the first-need
    dialog, also the one of sync, which reads the keys again before it
    turns on, a backup and a restore on the screen, with sync on the
    restore's poke, the files a backup left out, the check of the files
    before anything is written, the progress bar of a restore and the
    screen kept on,
    and the Licences screen, where a notice beside the list opens at its
    top. A restore is held at its end by holding the lock of the
    streams.
  - `NotesManifestTest` names everything Notes' merged manifest lets
    another app reach: two permissions and none that it defines, no
    receiver, Notes' screen, with the launcher's intent filter and no
    other, and the eight of `core/security`, and as the only exported
    parts Notes' screen, the two parts of the handover and the courier
    provider, with the queries for the Sync app's courier.
  - `NotesScreensTest`: what the screens do and what TalkBack hears, on
    a phone and on a tablet: a new note, saving and a refused save,
    a question over Settings that shows the note again when it is
    dismissed, search, Pin, Delete note and Undo, also after the phone
    is turned, an open note that comes back after a stop, a closed one
    that does not, a file picker that was open over a stop, what another
    app sends along when it starts Notes, which opens nothing and does
    not close Notes,
    the end of an Undo when the destination changes and when Notes
    leaves the screen, a message about a file that waits for an Undo,
    the headings of the sections, the formatting bar
    and the
    action on a checklist item, the rows of files and their actions,
    also of a file that cannot be opened, an open note that reads its
    files again only once Notes is back on the screen, the
    image view, Add a file and Save a copy through the test's file
    picker, two panes, and Settings. It also checks that the keyboard is
    asked not to learn the title, the text and the search, and that the
    line of a failed save is announced.
  - `NotesScreenshotTest`: the screenshots of every screen, dialog,
    menu and snackbar, and of every state of a file's row, with files
    added through the real adds. A snackbar that no screen of the test
    can bring up is shown through the one snackbar of the app. The
    services of the test's app do their work in `HoldableWork`, which a
    test can hold: so the image view is captured while its image is
    still decoded.
- `feature/sync` has 16 test classes with 451 tests. They use real keys
  from `SoftwareKeysApp`, also for a data app that signs a join with its
  own words, a server in memory behind Sync's `Transport`
  (`FakeServer`), and data apps in memory behind `Couriers`
  (`FakeDataApp`):
  - `SyncRunTest`: a quiet run, a first status of the day that failed or
    named another version, which is asked again, the fetch of every
    page, a poke, also one of an app that cannot be called, which becomes
    work and makes no job run again, one whose status does not come or whose run stops
    first, which stays as work, an app that cannot be called in the
    first run of a day, which gets the day's check once it can be, an
    app whose name is longer than an app name, which is left out, a
    refusal `01` and the fetch before the
    next batch, a full server, the day's limits, also a wait of every
    request that a later `07 01` does not end, every answer that stops
    sync, the fault and the clock, which each file request clears too,
    and `info` only when its clock is within 5 minutes, a run with no
    limits, which reads `info` first, a stored time later than now, which
    counts as long ago, and waits too far ahead, which are over, three
    failed runs and the 4-hour wait, also when the certificate was
    refused for its dates, a run once it is over, and a request
    that passes, also in a run that Android stops, which ends both, but
    not the count of a run that then fails, a
    removed phone, which deletes its device key and the name key, halving for CPU
    time, also on a file request, also when one record is the limit,
    eight times to take 256 file items down to one, but not for
    `heads`, and
    its undoing a day later, another epoch, also one that a run took to
    no app, which every app gets at the next run, also one that Sync
    could not call then, a new key ID of the server, which every app
    gets too, also after a run that ended at the list of devices, `0C`,
    which asks for less of what the refused request carries, a page that
    moves nothing, or holds more records than asked or more bytes than
    `info` names, a put-back server with a removed device in again,
    whose line waits for a list read after it was found, and which a
    list that Devices read before a later put-back does not clear, a revision that
    Rename writes while `heads` is on its way, which is no put-back and
    stays, lost keys, an app that gives no answer, or answers `import` with another
    cursor, more chunks on the server than a stream has, streams sent,
    fetched, deleted and kept off a metered network, also at **Sync
    now**, a network that turns metered during a fetch, which stops the
    chunks while the run goes on, the counts of a transfer, which move
    after each chunk request, a fetched stream
    whose bytes are all here, finished on any network, only the chunks the
    server lacks, the order of ordinary and comparison batches, no batch
    after a `05` for each app that got one, a full server that takes no
    chunks either, also when a file request finds it full, and fetching
    goes on, and stays full until a record is stored, a batch of the
    other kind than asked, or for another epoch, a status of another
    epoch, which keeps the work Sync knew, also the last one, which does
    not count as served, and one after a changed cursor, which fetches
    nothing, as one that cannot sync does, an app whose transfer failed
    and is served at the next run, an app whose courier call fails,
    which is left and not recorded as served, and gets no more chunks
    sent, a stream that ended early, also on its second read, which is not
    called damaged and holds up no other file, one that got no answer or
    whose pipe was closed, which leaves its app, one item that the server
    cannot do, as a record, a page or a file, which leaves only its app
    for the run, also when it poked, that app's own 4-hour wait and what
    ends it, a stream longer than listed, whose check reads one byte
    past its length, or longer than its chunks can be numbered, a stream
    that changed after its check, also in a chunk the server has, or
    grew, which sends no chunk and does not fit, a pipe that fails while
    a stream is fetched, a fetched stream whose bytes are all here,
    which is finished without a fetch, a file request refused for CPU
    time, which stops the reading of a large stream, a run stopped by
    Android, also during a courier call, a file request, the check of a
    stream, the skip to its first missing chunk, the read of a chunk or
    the write of a fetched one, or before `info` after a `0C`, a `04`
    sent again or the list of devices, a Leave while a run goes, also
    just after the run first looked, which the run does not overwrite,
    and a new join meanwhile, whose IDs no app gets from the run, and an
    app that pokes each time it is served, whose job runs again.
  - `RunningJobsTest`: each job of the job service stops only its own
    run, also when Android starts a job again under the same ID.
  - `SyncServerTest`: every refusal with its own layout, broken answers,
    the headers of a signed request, a `04` sent once more, Cloudflare's
    answers, a certificate for another name or refused for its dates,
    times and versions outside their limits, a page, cut or whole, which
    ends at its last record, or at Since when it holds none,
    the head after a batch, the devices, also their times, the file
    calls, and the deadline that cuts a request that takes too long.
  - `SyncJoinTest`, `SyncDevicesTest` and `SyncServicesTest`: each join
    step and each answer of `info`, of the keeper and of `enrol`, also
    one that comes after the join was cancelled or started anew, a
    version refusal, a refusal twice or an answer not of a sync server
    at the check of a sent `enrol`, a **Try again** of an earlier join,
    a key or a setup code made while the join was cancelled, which is
    not stored, **Done** of a setup code
    pressed before a new code of the same address, which keeps its line,
    the actions of Devices and
    **Close the server**, a Leave whose request gets a problem, which
    keeps the join unless the server no longer holds the phone, a device request that clears the fault and the
    clock, also when a removal after the list fails, and each removal
    that passes, also when a later one fails, also on a phone
    that is not joined, a Remove with every removed ID that Sync keeps,
    confirmed or not, a removal that gets no answer, which waits apart
    from the confirmed ones and is no put-back, a removed device in
    again, which is, a list that confirms a waiting removal or sends
    again one it does not name, also when that answer is lost, and a
    later copy of the server that brings that device back, which is a
    put-back, a Remove confirmed while the list was on its way,
    which is no put-back, a Remove whose ID no longer waits when its
    answer comes, which stays within the limit, a device request that ends the failed
    runs and their wait,
    a list that finds one removed device too many after a Remove
    meanwhile, also one that waits, a revision that a device action wrote while the list was
    read, which stays,
    a Remove after a Leave, which marks and sends nothing,
    an action that answers a lower revision, which keeps the higher one,
    a server put back between two removals of a list, whose highest
    revision stays,
    the order of the rows of Devices, the checks at each start, whose job
    ends only once each screen that waits for them was told, also the
    cancel of the jobs of a phone that is not joined, a
    close that got no answer, which goes again until the server answers,
    and goes with its server at a Leave or a new address, a Leave while a
    close is on its way, which waits for it, as a Cancel of the close
    does, which is only for the join whose close showed, a cancel of the join, which
    goes once and is forgotten before its answer comes, the periodic
    work, asked for only while the phone is still joined as the start
    read it,
    a day-old join that a new one replaced meanwhile, which stays, the
    name key of an earlier server at a new join, a version check that
    passes, which clears the fault, and the clock when the server's is
    within 5 minutes, a version stop whose
    device key is gone, which becomes the stop for lost keys, the version
    check of **Try again**, which leaves a join started since, the key of
    a removed
    phone and lost keys found before a Leave, a stop that ends the join,
    which deletes the name key, also at the next start and when the
    version check finds the server closed, and a version stop, which
    keeps it, `poke` and `state`, also
    from an app whose name is too long, which get nothing, the
    problems in their order, and answers that come after a Leave, also
    of a second Leave, which write nothing. Also a keeper's answer older
    than 10 minutes, which is not sent, `info` again for step 3, which
    writes nothing, a poke at the moment of a stop, whose job the stop
    cancels, a close that a version stop cut, which goes again when
    the stop ends, and a start that cannot read the state file, which
    deletes no key and cancels no job.
  - `SyncStateStoreTest` and `ServerAddressTest`: every stored value and
    its limits, one write for one step, a write that fails after Android
    took it into its map, a file that is there and gives no value, and
    the address rules.
  - `SyncAndroidPartsTest`, under Robolectric: the courier provider's
    check of its caller, JobScheduler's two jobs, courier calls as
    bundles and pipes, a stop of the job between two reads of a pipe,
    and between two pieces of a page written to one, a courier call that
    does not come back in time, which is no answer and whose late pipe is
    closed, no second call to an app while one still hangs, a stop of
    the job while a call hangs, the watch that closes a pipe whose read
    blocks, after its limit or at a stop of the job, a courier
    authority that another app holds, **Open Water** for another app
    under Water's name, which is not opened, and Android's own
    preferences file: missing, damaged, unreadable, or only under the
    name Android keeps while it writes.
  - `JoinViewModelTest`, under Robolectric, on the same server and data
    apps in memory: the join steps.
    - Each step and its lines, and **Try again** at steps 3, 5, 6 and 7.
    - Back. It cancels the join at step 1, also while `info` is on its
      way and when Sync is left at once. Step 1 waits for that cancel,
      also on a screen made meanwhile, and keeps nothing of the join it
      left. A cancel that could not be saved says so, also on a screen
      made meanwhile.
    - Back does nothing while a step's work goes, as at steps 3, 5 and
      6, or while a data app is asked.
    - A new address, or a closed server, leaves nothing of the join
      before: no setup code, and no key ID after `0A`.
    - The fields take no typing while their step waits.
    - The step a join opens at after a stop, once the checks at start
      ended, from what they left, also when they ended before the steps
      were made. Step 3 then asks `info` again.
    - A join whose `enrol` was sent. It asks the server once when the
      steps open, also when the start asked it. Back leaves it once its
      answer failed, also with its statement gone, and keeps a device
      code this session has.
    - Each answer of `enrol` in a join: `03`, `04` twice, `01` and `06`.
      A keeper's answer more than 10 minutes old, and **Try again**
      after 10 minutes, go back to step 6.
    - Step 8 after a setup code that showed, also when a device code
      joined, and Back at step 8.
    - The data app's refusals, an answer Sync cannot read, and an answer
      that comes before the checks at start end, which step 6 takes once
      it opens with its apps.
    - `0A` for an older key. It asks the same app once more, not each
      time step 6 opens again, and shows its line at step 7.
    - Step 5 with eight codes waiting, and a device code lost with the
      app, which is typed again.
    - **Join again**, also twice, which forgets the server once, also
      when Sync is left at once. A screen made meanwhile waits for it,
      with the address.
    - The text of the screen, which holds no code.
  - `AppsViewModelTest`: Apps.
    - The first line of a row in the spec's order, and its counts.
    - An app that fails the check of its certificate. It is listed by
      its app name, and neither called nor opened. An app replaced since
      it was listed is not called.
    - No answer after a status that said sync is on, which counts only
      in the same join.
    - Answers that are dropped: a status asked in an earlier join, and
      one older than the row shows, as after **Compare**. A new join
      shows none of the earlier join's answers.
    - A run that serves an app shows over its status. While a run goes,
      the device line says "Syncing" and **Sync now** does nothing.
    - **Sync now** and **Try again** ask for no run once sync stopped,
      also since the press. "Could not start a run." goes once a run
      goes, and stays after a **Compare** that asks for none.
    - **Compare**. A stopped phone does not offer or send it, nor a row
      while a run compares its app. Pressed twice, it calls the app once.
      An answer after a new join asks for no run of that join.
    - When the dialog of a close shows.
  - `DevicesViewModelTest`: Devices.
    - When the list is read. A list of an earlier join is dropped. A
      read asked for meanwhile runs after it, also after a failed read.
      A list read while a rename ended is read again.
    - A code until its end, also on a phone whose clock is off. A request
      that **Cancel** left on its way is not sent twice, and is not shown
      for a new join. A problem answer closes the dialog.
    - Rename, which takes no typing and stays open while **Save** goes.
      A name with a line break. Remove, also twice, which removes once.
      Leave, and **Leave anyway**, which says when a removal waits.
    - A Leave waits for a removal confirmed before it, also on a
      screen made since.
    - Rename, Remove, Leave and a code request go only in the join they
      were pressed in. A confirmed Remove and Leave go also when the
      screen is left at once. A rename answered after a new join leaves
      the new list.
    - A newer message stays when the one shown goes.
  - `SyncSettingsViewModelTest`: Settings.
    - The setting. A tap is stored also when the screen is left at once.
      Two quick taps store the last, also when the second comes before
      the first write ends.
    - **Close the server**. A stopped phone does not send it. It goes
      only in the join it was confirmed in, also when the screen is left
      at once. One that got no answer shows that it waits, also while a
      version stop holds, but not while its request goes. **Cancel** ends
      the wait, or says that it could not be stored, and cannot
      undo a close that arrived.
  - `SyncFormatTest`: times in the phone's zone, today, yesterday or the
    day, dates of devices, also the day last seen in words, a clock that
    is off, also by what rounds up to 2 hours, sizes in steps of 1,000
    and in words, a code read one character at a time, and the
    device-code rule.
  - `SyncModelsTest`: the mark of a relaunch for a new configuration,
    which lives through it in memory and not into a new process, so that
    a new process of Sync takes a copied setup code back.
- `app/sync` has three test classes on the JVM, and two on the
  emulator. Those on the JVM start the real activity on Sync's
  preferences file, with a server, data apps and a scheduler in
  memory (`TestSync`), and keys on the stand-in for the Keystore:
  - `SyncManifestTest` names everything Sync's merged manifest lets
    another app reach, its three permissions, its one screen, with the
    launcher's intent filter and no other, the removals, and the only
    three checks that Sync's manifests tell lint to ignore.
  - `SyncScreensTest`: Sync's screens as the user meets them.
    - The join steps, with no destinations. Their titles and the
      sections of Apps and Settings are headings.
    - The steps that block screenshots, ignore a tap through another
      app's window and keep their code from accessibility services that
      are not accessibility tools, until they are left. A code is one
      item, read one character at a time, at step 5 and in the dialog of
      a code.
    - A copied setup code. It leaves the clipboard when the user comes
      back, also from an app beside Sync in a split screen, once Sync's
      window has focus, also when an earlier Sync copied it. It stays at
      a turn of the screen, unless the user had left Sync before it, and
      while a window of the system takes the focus for a moment. The clip
      of another app stays.
    - Back does nothing while a step waits for its answer, also while
      step 1 waits for **Join again** to delete the keys. Sync opened
      again meanwhile waits too. Step 3 after
      a restart asks the server again. Lines are read politely, and each
      **Done** names its address.
    - The questions and dialogs that go when the phone stops: Close,
      Remove, Leave, **Add a device**, Compare, **Leave anyway**, Rename
      and the code shown. The dialog of a device once sync stopped offers
      only **Close**. The questions of Remove, Leave, **Leave anyway**, a
      code and a close ignore a covered tap.
    - Rename with the name the server holds, after a stop during a
      rename.
    - A row of Apps and of Devices, each one item with "Show details",
      and the device line, read politely. A row that moves files is read
      in words, and its bar is no item.
    - Each problem with its button.
    - Devices with **Try again** after a first read that failed.
    - Back, a join with a device code that ends on Apps, and Apps, which
      asks a data app once when it comes to the front, also after a join.
    - **Join again**, **OK** of a close, **Open Water**, which opens the
      app after its dialog closed, and the dialog of an app that fails
      the check of its certificate, which offers no **Open**.
    - The snackbars of Apps, Devices and Settings, which stay until they
      go by themselves.
    - The line of a close that waits, read politely, and its **Cancel**,
      which TalkBack names in full.
    - Shown times, which move with a new time zone and at midnight while
      Apps shows.
  - `SyncScreenshotTest`: the screens in the four standard
    configurations.
    - Each join step, step 2 after a certificate refused for its dates,
      step 3 after a restart that could not reach the server, step 5
      after a wrong setup code and with eight codes waiting, step 6 with
      no app that has keys, and step 7 while it joins, after the server
      refused twice and after a certificate refused for its dates.
    - Apps with its rows, with an app that one item left out, and with
      three problems, the day's limit, a put-back server and a certificate refused for its dates, a run
      that fetches files, held at its request, the dialog of an app, and
      the question before **Compare everything**.
    - Devices, also while its list is read, after a read that failed and
      with a list kept after a second read failed, and the dialog of each
      kind of row, also once sync stopped.
    - Rename, also with its line and with a name too long, the questions
      before a code, Remove and Leave, **Leave anyway**, also with a
      removal that waits, and the code while it is asked for, shown,
      ended and not got.
    - Settings, also while a close waits, the question and the dialog of
      a close, and Licences with
      the notice of a part. On a tablet, each pane is captured to its end.
  - `NeverOpenedDataAppTest` and `DataAppsOnAndroidTest` run on the
    emulator, inside Sync, with Water and Reminders installed beside it
    ([emulator-tests.md](emulator-tests.md#between-two-apps)).
- `feature/budget` has 16 test classes with 277 tests: the schema,
  `secure_delete` on the connection that writes and the checkpoint
  that cuts the write-ahead file to zero, on a database in a file
  (`BudgetDatabaseTest`); the table of
  currencies of `core/money` against the one of each data version
  (`BudgetCurrenciesTest`); the limits of every column, the wiped form, the
  settings in use and the limit that counts (`BudgetRulesTest`); days,
  months and the clock of the screens (`BudgetTimeTest`); the
  repository, with Undo, which keeps the limit that counts, the wipe,
  the sweep at start, which checkpoints also when the database refuses
  it, and which deletes a limit that is older than the deletion of its
  category with the category's time, the counts, which a deleted record leaves and Undo can pass, and
  the poke of each write (`BudgetRepositoryTest`); the cards, sections, lines and days of the
  screens (`BudgetSummariesTest`); the one snackbar, the end of its
  Undo, also for a delete that waited for its turn while Budget left
  the screen, a pressed Undo that waits for its turn while Budget
  leaves, another snackbar shows or a sweep runs, a failed wipe, which the next
  end of an Undo tries again, and a failed sweep, which an Undo made and
  ended the moment its turn ends tries again (`BudgetSnackbarsTest`); the sweep that
  every start runs, and tries again at the next end of an Undo after
  it failed (`BudgetServicesTest`); the ViewModels, also that Month and Entries
  have their month before the database answers, that the currency
  dialog and a new category close with the form or the limit dialog
  that opened them, that an amount and a limit are at most Budget's
  largest amount, that **No limit** follows a limit that a write
  elsewhere brings or takes away while the limit dialog is open, that a
  leave after **Delete** or **Delete category** was pressed ends its
  Undo, that such a delete is written also when the screen goes while it
  waits for its turn, that Back closes a category
  after a failed read,
  that a save refused after its sheet was swiped away, by the database
  or at 100,000 entries, opens the form again, that a form with any
  change asks before it closes, also when its save is refused while the
  sheet still slides down, and then takes no other press, and that one
  without a change closes at once, that **Add an entry** reads the clock
  at the press, and waits for a month that is still being read, and that
  the settings currency follows a change of the region
  (`ViewModelsTest`); that Month, Entries, a category, the form with
  what is typed, and Settings show their data again after a read failed,
  or if the database could not be read when they started, with and
  without a write, that every screen keeps its error once Room could not
  begin to watch the tables for writes, also after a move to another
  month, that the month bar stays meanwhile
  and a move reads again, and that the form and the dialogs still follow
  their records (`FailedReadsTest`); and how
  the screens write months, days, amounts, lines and the problems of an
  amount, and what TalkBack reads for them, also in German
  (`BudgetFormatTest`); backup and restore and the licences
  (`BudgetBackupContentTest`, `BackupViewModelTest`, `LicencesTest`);
  and sync, also between two phones of which one deletes a category
  while the other sets a limit of it, or renames it too
  (`BudgetSyncContentTest`).
  The
  tests of the repository, the snackbar, the sweep and the ViewModels
  use a database in memory. Each test waits for the
  state it expects. A trigger that aborts every write to a table
  stands for a disk that refuses a write, and another name for a column
  or a table for a database that cannot be read for a moment.
  - The tests of backup and restore use real keys from
    `SoftwareKeysApp`, and a second phone with the same recovery key
    (`AnotherPhone`), so that a test can restore what another phone
    wrote. They write and read backups through `TestDocuments`.
  - `BudgetBackupContentTest` checks the bytes of the spec's example,
    of no category, of no limit and of the wiped forms, names and notes
    at their limits, the order of the records, a deleted record of each
    type not yet wiped, which stops a backup, also one that is deleted
    right before the records are read, more entries than a backup reads
    at a time, every limit and rule that a restore refuses, the newest
    edit that wins, the sweep after a restore, and a whole backup that
    comes back on another phone.
  - `BackupViewModelTest`: the rows of Settings, going on after the
    recovery key with the move of the file keys done first, a backup
    and what stops one before it is written, also a wipe that the
    database refuses and an Undo still open, but not a write-ahead file
    that could not be cut, a wipe that waits for a deletion whose Undo
    does not show yet, each answer, the question with when the backup
    was made in the phone's time zone, a restore, and the refusals. The
    screens of the app open the file picker only once the keys were
    read, and a start deletes what a stopped restore put aside.
  - `BackupPartsTest` is a copy of Tasks'.
  - `BudgetSyncContentTest` sends a phone's categories, entries, limits
    and settings through `core/sync-client` to a second phone with the
    same recovery key, which takes them as they were and shows them at
    once. A deleted entry, or a category with its limits, waits while
    its Undo is open and goes only wiped; the entries of a deleted
    category stay under No category. An entry whose category has not
    come shows on Month under No category, and a limit nowhere, until it
    comes. An edit made elsewhere after a delete here wins, and the Undo
    and the wipe here then leave it; a deletion made elsewhere after an
    edit here wins too and leaves no content, also over a delete here
    whose Undo is open. What sync takes is not poked. Two settings records made apart end as one
    currency on both phones. The changes of the four tables come lowest
    change number first, a record that a restore would refuse is not
    valid. After a page that took a deletion, the repository
    checkpoints; one that cannot finish or fails is tried again after
    the last page, and a page never throws.
- `app/budget` has seven test classes:
  - `EveryScreenIsBehindTheAppLockTest`, a copy of Water's. It also
    locks the app over the form, new and to edit, its question to discard
    changes, its category dialog and its date picker, the currency dialog
    from the form, from the limit dialog and from Settings, New category
    from the form and from Month's menu, Month's menu, a category's menu,
    Rename, the question of Delete category, the limit dialog, the dialogs
    of backup and restore and the progress dialog, held open by the test,
    and the Licences list and a notice.
  - `DamagedFileTest`, as in Water, after the work of a start has ended.
  - `BudgetBackupScreensTest`, a copy of Tasks' `TasksBackupScreensTest`:
    the rows of Backup and Security and what each opens, the first-need
    dialog, a backup and a restore on the screen, which pokes the Sync
    app while sync is on, a wipe that the database refuses, and the
    Licences screen, where a notice beside the list opens at its top.
  - `BudgetActivityTest`: the Undo of the snackbar ends when Budget
    leaves the screen, and the deleted entry is wiped, but a turn of the
    phone keeps it.
  - `BudgetManifestTest` names everything Budget's merged manifest
    lets another app reach: two permissions and none that it defines,
    no receiver, Budget's screen, with the launcher's intent filter and
    no other, and the eight of `core/security`, and as the only exported
    parts Budget's screen, the two parts of the handover and the courier
    provider, with the queries for the Sync app's courier.
  - `BudgetScreensTest`: what the screens do and what TalkBack hears,
    on a phone and on a tablet: the month that Month and Entries share,
    **This month** and the last month that can be shown, an entry
    added, opened from Entries, deleted and brought back with **Undo**,
    **Add again**, a day chosen in the date picker, the amount read
    with the name of its currency, the problems of an amount and of a
    name, a row against its limit read as one item, a section without
    categories left out, an open category in place of Month on a phone
    and beside it on a tablet, where each category opens at its top,
    the limit dialog with **No limit**, also
    in a past month and after its month has ended, New category and
    Delete category with **Undo**, a new category from the form, the
    currency dialog and its search, and the settings currency. It
    checks the words of an entry, a category, a limit, a delete and a
    currency that the disk refuses, which an entry's form scrolls to on a
    phone held sideways, also when it comes back after a swipe and over
    an **Undo** that shows. A form that opens while **Undo** shows has it
    under its buttons, and "Entry added" never shows on the sheet. A
    sheet with a change asks before its form closes, and **Keep editing**
    brings it back. **Add an entry** tapped before the month is read
    opens the form once it is. When an entry is deleted elsewhere,
    its form's date picker, currency dialog and New category go with
    the form; when a category is, the limit dialog's currency dialog
    goes with it. It also checks that the keyboard is asked not to
    learn an amount, a note, a category's name or a search, in the
    windows of the sheet and the dialogs, and the switch of sync, the
    pokes after the writes of the screens and **Open Sync**.
  - `BudgetScreenshotTest`: the screenshots of every screen, sheet,
    dialog and menu, and of the snackbar of Delete category and the one
    on the sheet of the form, with each dialog of backup and restore,
    Settings with each state of the recovery key and the app lock and
    with sync on, with and without the Sync app, the first-need dialog
    for sync, and Licences with the notice of a part. It also captures
    what goes wrong: Month, Entries, an open category, the form and
    Settings when the database cannot be read; the form, New category and the limit dialog when the
    database refuses a save; the form at 100,000 entries, New category
    at 100 categories and the limit dialog with an amount too large;
    and the snackbars of a refused Undo, of a limit saved after its
    month ended and of a refused currency. Settings is captured to its
    end. The date picker shows June 2100, because Material's picker
    marks the real today in the month it shows.
- `feature/meals` has 16 test classes with 362 tests: the schema,
  `secure_delete` on the connection that writes and the checkpoint that
  cuts the write-ahead file to zero, on a database in a file
  (`MealsDatabaseTest`); the kinds, the days Meals keeps, the limits of
  every column, what a name and a note keep, the wiped form and the
  length of a stream (`MealLimitsTest`); the clock of the screens, which
  moves at midnight and at a change of the time zone (`MealsTodayTest`);
  the photos with real keys: a photo made, read, refused, at 2 GB,
  waiting for the gate of the app lock, damaged, also in its first
  bytes, and saved as a copy, a read or a look that failed for a moment,
  which is not taken for damage or for a photo that is not on the phone,
  a read that opens no key while Meals is away, and the move of the file
  keys to the recovery key
  (`PhotoFilesTest`); the repository, with Undo, the wipe, the sweep,
  the checkpoint after a wipe also when the read before it fails, and
  after a Save with new photos, the photos of a deleted meal with its time, the pokes and the keys to
  seal again (`MealsRepositoryTest`); the one snackbar, the end of its
  Undo, a pressed Undo that takes its snackbar at once, and the messages
  about photos (`MealsSnackbarsTest`); the capture files and the sweep
  that every start removes and runs, but not the file that a camera
  has (`MealsServicesTest`); and the
  ViewModels, also a day, History and Settings that cannot be read and
  show the meals again once a later read works, a very long text that
  goes only in part into the saved state, the 2 GB count of the form, a
  photo still being made for a form that closed, the form when its
  ViewModel goes, the wait for the camera, a photo that the camera wrote
  before it answered "cancelled", an empty file from a camera that said
  it took a photo, the next photo that waits until the file of a camera
  that gave none is gone, a copy saved by the photo's ID after the photo
  view went, a copy that goes on after its form closed, a closed form
  that leaves nothing typed in the saved state, the saved state of an open
  form that follows its photos, a form that comes back with its number,
  which no other form gets, an open form that reads its photos again
  once a stream moved in, the photos of a Save, which nothing takes away
  while it writes, and which go if it finds its meal deleted, a form
  whose Save was written just before a stop, which does not come back, a
  Save refused for a wrong field, which each time asks
  the screen to show it, a refused Save that asks before its new meal goes and
  leaves the next form alone, a photo for a form that came back, and a
  refused Save whose form comes back while **Add a meal** opens one,
  with the form's work on the main thread and the save on another
  (`ViewModelsTest`); the words of sizes, counts, dates and times, and
  what TalkBack reads of a row (`MealsFormatTest`); the words of each
  snackbar and of a photo that cannot be opened (`MealsMessagesTest`);
  backup and restore and the licences (`MealsBackupContentTest`,
  `PhotosLookTest`, `BackupViewModelTest`, `BackupPartsTest`,
  `LicencesTest`); and sync (`MealsSyncContentTest`). The tests of the
  repository, the snackbar, the sweep and the ViewModels use a database
  in memory. Each test waits for the state it expects. A trigger that aborts
  every write to a table stands for a disk that refuses a write.
  - The tests of backup and restore use real keys from
    `SoftwareKeysApp`, on phones of their own with Meals' real services
    (`MealsPhone`), and a second phone with the same recovery key, so
    that a test can restore what another phone wrote. They write and
    read backups through `TestDocuments`.
  - `MealsBackupContentTest` checks the bytes of the spec's example and
    of the wiped forms, names, notes and keys at their limits, a
    backup and its restore byte for byte, photos and all, more meals
    and photos than a backup reads at a time, a photo that is not on
    the phone, damaged or whose meal is not on the phone, which is left
    out, the new photos of an open form, which are not in it, a deleted
    meal and a deleted photo not yet wiped, each of which stops a
    backup, also one that is deleted right before the records are read,
    the lock that keeps every photo here while a backup is written,
    every limit and rule that a restore refuses, the newest edit that wins, a
    missing photo of a meal that **Undo** brought back after the backup, a
    photo that cannot move in, a photo that a read found damaged and that
    is ready again once a restore brings its whole stream, also when the
    flush after the rename fails, the sweep after a restore, the progress,
    and the keys of photos made before the recovery key, which a backup
    moves first so that another phone opens them.
  - `PhotosLookTest`, a copy of Notes' `FilesLookTest` for photos.
  - `BackupViewModelTest`: the rows of Settings, going on after the
    recovery key with the move of the file keys done first, a backup,
    which lets that move go on first too, and what stops one before it
    is written, also a wipe that the database refuses, a capture file
    that cannot be removed, an Undo still open and photo keys that
    cannot move yet, each answer, also photos left out, the question
    with when the backup was made in the phone's time zone and how many
    meals and photos it holds, a restore, also of meals saved with a
    clock far off, and the refusals.
  - `BackupPartsTest` is a copy of Budget's.
  - `MealsSyncContentTest`, a copy of Notes' `NotesSyncContentTest`
    for meals and photos, sends a phone's meals and photos, streams and
    all, through `core/sync-client` to a second phone with the same
    recovery key. A deleted meal goes only wiped, once its Undo has
    ended; a meal that looks like its wiped form waits while its Undo
    is open, and while the deletion is written. A photo whose meal has
    not come, or is deleted, shows nowhere, is left out of a backup and
    is not fetched. The older photos of a meal deleted elsewhere go
    with the meal's time, and a later photo brings the meal back. A
    fetched stream moves in only for a photo that is not deleted, and
    makes a photo that a read found damaged ready again. A damaged photo
    that a restore replaces goes to the other phones, also when Meals
    stops right after the restore. A good photo stays
    when another phone sends a damaged copy of it, and a damaged one is
    replaced once Meals read it. Streams are
    fetched only within the 2 GB, counted with the fetches that
    stopped and the new photos of an open form, and checked again
    before each fetch's first byte, so that a list of many cannot pass
    it, and the start drops the bytes of a fetch of a deleted
    photo. Photo records wait while the move of the file keys is
    pending. Every write of Meals' own pokes the Sync app, and what
    sync takes does not. The changes of both tables come lowest change
    number first, and a record that a restore would refuse is not
    valid.
- `app/meals` has eight test classes:
  - `EveryScreenIsBehindTheAppLockTest`, a copy of Budget's. It also
    locks the app over the form, new and to edit, its date picker and
    its time picker, the question before a changed form closes, the
    photo view and its menu, the progress dialog of **Save a copy** and
    of a backup, held open by the test, the dialogs of backup and
    restore, and the Licences list and a notice.
  - `DamagedFileTest`, as in Notes, with the stream of a photo.
  - `MealsBackupScreensTest`, a copy of Budget's
    `BudgetBackupScreensTest`: the rows of Backup and Security, also
    while the recovery key cannot be read, and what each opens, the
    order of the sections, the first-need dialog, also the one of sync,
    a backup with one and with several photos left out, also one that
    could not be checked, the check of the photos before anything is
    written, a restore on the screen, which pokes the Sync app while
    sync is on, one that leaves a photo out until the same backup is
    restored again, a wipe that the database refuses, and the Licences
    screen, where a notice beside the list opens at its top.
  - `MealsActivityTest`: the Undo of the snackbar ends when Meals
    leaves the screen, and the deleted meal is wiped, but a turn of the
    phone keeps it; the keys of photos may be made only while Meals is
    on the screen, also with a second screen of Meals over the first.
  - `MealsManifestTest` names everything Meals' merged manifest lets
    another app reach: two permissions and none that it defines, no
    receiver, Meals' screen, with the launcher's intent filter and no
    other, and the eight of `core/security`, and as the only exported
    parts Meals' screen, the two parts of the handover and the courier
    provider, with the queries for the Sync app's courier. The camera
    provider is not exported, grants addresses, and has no intent filter
    and no permission.
  - `CameraProviderTest`: the camera provider of `core/photos`, as Meals'
    manifest declares it, opens a capture file only while Meals waits
    for its camera, only to write or to read and write, never another
    address and never a file that is gone, gives each camera its own
    file, and answers no query.
  - `MealsScreensTest`: what the screens do and what TalkBack hears: a
    new meal at the current minute with the kind of that time, a row
    read as one item with the action "Edit", Delete with **Undo**, an
    Undo that ends at a change of place and wipes the meal, the question
    before a changed form closes and none for an unchanged one, a time
    that has not come yet, a refused Save that scrolls to the wrong name
    or time, on a phone held sideways and under a long note, there too a
    Save that the database refuses after its form was swiped away, an
    Undo that shows under the buttons of a form that opens, a meal
    saved with a clock far off, the date picker that takes the new day,
    also while it is open and after a stop, the time picker that comes
    back after a stop with its form, History with a day open in
    place and Back, also after a stop, what another app sends along when
    it starts Meals, which opens nothing and does not close Meals,
    **Take a photo** through the camera provider, also with a camera that
    crashed after it wrote the photo, one that gave none, and one on each
    of two screens of Meals, **Choose
    photos** for the free places, a photo removed, a form that comes
    back after a stop and says that its new photos were not kept, the
    photo view and **Save a copy**, a photo whose damage only its read
    finds, which then says so in the form and loses **Save a copy**, a photo that
    cannot be read for a moment and shows after **Try again**, a photo
    whose stream moves in while its form, its row or its day of History
    is on the screen, Settings, also while the key file cannot be read,
    and the switch of sync, the pokes after Meals' writes and **Open
    Sync**.
  - `MealsScreenshotTest`: every screen, sheet, dialog and menu in the
    four standard configurations, also an open day with no meals, when
    the database cannot be read or refuses a save, with every wrong
    field of the form, with a photo not on this phone, being made, not
    read or not kept after a stop, and with the snackbars on the screen and
    on the sheet, with each dialog of backup and restore, Settings with
    each state of the recovery key and the app lock and with sync on,
    with photos that wait for Wi-Fi and without the Sync app, the
    first-need dialog for sync, and Licences with the notice of a part.
    Settings is captured to its end. A screenshot with photos waits
    until the database and the services are idle, so each photo is
    decoded. The date picker shows June 2100, as in Budget.
- `feature/calendar` has 32 test classes with 500 tests: the schema,
  `secure_delete` on the connection that writes, and that no byte of a
  wiped event stays in any file of the database (`CalendarDatabaseTest`);
  the limits of every column, the rules that join two, the characters
  that count as spaces on every Android, and the wiped forms
  (`CalendarRulesTest`); clock times in time zones, through the
  hours that summer time leaves out or repeats (`CalendarTimeTest`); the
  dates of a repeat, up to 2100 (`RepeatsTest`); an event with its
  changed and cancelled dates, and which record counts when two phones
  made one for the same date (`OccurrencesTest`); what a day and Upcoming
  list, and in what order (`DaysTest`); the holidays (`HolidaysTest`):
  Easter and every public holiday for 2020 to 2040, and the feasts of
  2024, 2025 and 2026, against dates typed from the sources that the test
  names, and the change of 2100; the repository, with Undo, the wipe, the
  sweep, a date left out by a new repeat, and a write that the database
  refuses (`CalendarRepositoryTest`); the one snackbar and the end of its
  Undo (`CalendarSnackbarsTest`); what every start does, the poke after
  each write while sync is on, and what follows a page of sync with all
  parts put together (`CalendarServicesTest`); the time zones and their
  search (`TimeZonesTest`); the fields of the form (`EventFieldsTest`); how
  dates, times, repeats and reminders read (`CalendarFormatTest`); the
  licences (`LicencesTest`); the ViewModels (`EventFormViewModelTest`,
  `EventSheetViewModelTest`, `MonthAndUpcomingTest`,
  `SettingsAndDialogTest`, `RemindersViewModelTest`); each of them
  while the database cannot be read for a moment (`FailedReadsTest`); and
  what Calendar gives the shared rows about the keys
  (`CalendarKeysTest`). The reminders:
  - `RemindingItemTest`: when an event or a changed date reminds, also
    3,000 random ones in seven time zones, against a count day by day.
  - `ReminderMemoryTest`: what this phone remembers, a value outside its
    limits, and a disk that refuses the file.
  - `ReminderReadsTest`: which events and changed dates have a reminder.
  - `ReminderWordsTest`: the words of a notification, before, during and
    after an event, and in another language.
  - `EventRemindersTest`: the reminders on the real `core/notify`, on
    Robolectric's Android: the examples and the table of changes of the
    specification; a phone that was off, a new time zone and a clock set
    back; **Snooze 10 min**; each save, delete and **Undo**; a stop
    between two writes; a database that cannot be read and a disk that
    refuses a write; an alarm in the middle of a save or of a restore; and
    a tap.

  Backup and restore:
  - `CalendarBackupContentTest` checks the bytes of the spec's example and
    of the wiped forms, texts and numbers at their limits, the list of
    every record a page at a time, a deleted record that is not wiped,
    which stops a backup, also one that is deleted right before the
    records are read, the newest edit that wins, which items the reminders
    learn of, a restore that the storage refuses or that stops at any
    record, and every value, length and rule that a restore refuses.
  - `TwoPhonesBackupTest`: two phones change the same calendars, events
    and single dates in a random order and restore each other's backups.
    After each restore, every record is there once, with its newest edit,
    as the test works it out itself.
  - `CalendarBackupTest` goes through the shared steps of `core/backup`,
    with real keys from `SoftwareKeysApp`: what a backup counts, the wipe
    that comes first, also refused or with an Undo still open, a restore
    from another phone, one that the storage refuses, and the files that
    Calendar does not take. Right after a restore, with no new start, it
    looks at what follows: the sweep, also refused, the alarms, a reminder
    whose time has passed, a snooze, a notification on screen, and an Undo
    that is open or that writes at that moment.

  Sync:
  - `CalendarSyncContentTest` sends the calendars, events, single dates
    and settings of two and three phones with the same recovery key
    through `core/sync-client`, with the phones of `SyncTestSupport.kt`:
    each comes as it was, and a changed date before its event shows by
    itself until the event comes. Of two changes of the same date the
    later counts, and the other is wiped on both phones. A deleted event
    waits while its Undo is open and goes only wiped, and an Undo brings
    it back on both. An event that another phone changed after its
    deletion comes back without the dates that were deleted. The reminders
    hear of what is new to remind of, and of nothing else. What fails
    after a page is done after the next one. A record that a restore would
    refuse is not valid.
  - `ThreePhonesSyncTest`: three phones change, delete, undo, sync and
    restore each other's backups in a random order. In the end every phone
    holds the latest write of each record.
  - `RemindersAfterSyncTest`: the reminders of a phone that gets pages
    from another, on the real `core/notify`: the table of the
    specification, two phones in two time zones, something saved, snoozed
    or shown between a page and the step after it, a page that the
    database took back, a database that cannot be read, and a stop after a
    page.

  The tests use a database in memory, but for `CalendarDatabaseTest` and
  `CalendarServicesTest`. Each waits for the state it expects. A trigger
  that aborts every write to a table stands for a disk that refuses a
  write.
- `app/calendar` has 14 test classes:
  - `EveryScreenIsBehindTheAppLockTest`, a copy of Water's. It also locks
    the app over the event sheet and its questions, the form, new, to edit
    and for one date, each dialog and picker of the form, the question for
    notifications, the dialog of a calendar with its question, the dialogs
    of backup and restore and the progress dialog, held open by the test,
    and Licences with the notice of a part.
  - `DamagedFileTest`, as in Water.
  - `MonthAndUpcomingScreensTest`, `EventScreensTest` and
    `SettingsScreensTest`: what the screens do and what TalkBack hears, on
    a phone, on a tablet and in a very narrow window. They check that the
    keyboard is asked not to learn a title, a place, a note, a calendar's
    name or a search for a time zone, that a sheet that opens while a
    snackbar shows has its **Undo**, that a picker of a form that ended
    when Android stopped Calendar does not open in the next form, and that
    the text of a deleted event is wiped once its snackbar is gone. Licences lists every part, a tap
    shows its notice and its licence, and Back closes the notice, then
    Licences, then Settings.
  - `CalendarSecurityScreensTest`: the order of the sections of Settings;
    the rows "Recovery key" and "App lock", what each says and opens; and
    the dialog for the moment the recovery key is first needed for the app
    lock.
  - `CalendarBackupScreensTest`: the section "Backup", which shows only
    once the keys were read, a backup and a restore through the file
    picker, with the words that count the events, a tap on a reminder
    while a backup is written or before a restore, whose sheet opens only
    after the dialog and never on another date, the events on their day
    and their alarms after a restore, which pokes the Sync app, and the
    dialog for the moment the recovery key is first needed, which goes on
    to the file picker, or turns sync on. Also the section "Sync", between
    Backup and Security: its switch, the line under it and **Open Sync**.
  - `BackupScreenshotTest`: the screenshots of every dialog of a backup
    and a restore.
  - `CalendarNotificationsTest`: a tap on a reminder, which opens its day
    and its sheet, also after a turn of the phone and from Recents, the
    line in Month and Upcoming, and the question for notifications.
  - `CalendarActivityTest`: the Undo of the snackbar ends when Calendar
    leaves the screen, and the deleted event is wiped, but a turn of the
    phone keeps it; today is right at once when Calendar comes back.
  - `RemindersOfCalendarTest`: a reminder with the app lock off, where it
    shows the event, and with it on, open and locked, where nothing of the
    event shows and there is no button.
  - `CalendarAppTest`: the real app class, with its own threads and
    database, connects its reminders with `core/notify`: the alarm, the
    notification, its button, what a start removes, and the text that goes
    when the app lock is on or nobody can tell. Its courier provider gets
    the sync of the same services.
  - `CalendarManifestTest` names everything Calendar's merged manifest
    lets another app reach: five permissions and none that it defines, the
    three receivers of `core/notify`, not exported, Calendar's screen,
    with the launcher's intent filter and no other, and the eight of
    `core/security`, and as the only exported parts Calendar's screen, the
    two parts of the handover and the courier provider, with the queries
    for the Sync app's courier.
  - `CalendarScreenshotTest`: the screenshots of every screen, sheet and
    dialog, on a day in November 2026 in Tbilisi, and of Settings with a
    recovery key that is set up, not set up, not finished or not readable,
    with an app lock that needs a repair and with sync on, also without
    the Sync app, and the first-need dialog for sync. Material's date
    picker marks the real today, which that month never holds again.
- `feature/trades` has 20 test classes with 258 tests: the schema,
  `secure_delete` on the connection that writes, and that nothing of a
  wiped trade, buy or sell stays in any file of the database
  (`TradesDatabaseTest`); prices and quantities, typed and shown, in every
  language of Android (`NumbersTest`); the value of a buy or sell and the
  result of a trade, also past 64 bits (`TradeSumsTest`); the rows of the
  list and of Results, and their order (`TradesListTest`); the limits of
  every column, the texts, with the characters that count as spaces on
  every Android, and the wiped forms (`TradesRulesTest`); the clock and
  the year that Results shows (`TradesTimeTest`); the repository, with
  the time that a buy or sell shares with its trade, Undo, the wipe, the
  sweep, and writes that the database refuses (`TradesRepositoryTest`);
  what every start does, the one snackbar with its Undo, and the poke
  after each write while sync is on (`TradesServicesTest`); the form for
  a buy or sell, with what the three forms share, also while a Save
  still writes (`FillFormViewModelTest`), and the two forms of a trade
  (`TradeFormsTest`); the list, an open trade, Results and Settings,
  also while the database cannot be read for a moment
  (`TradesScreensTest`); the licences (`LicencesTest`); what the screens
  write and TalkBack reads, also with the marks of another region and in
  languages with another calendar (`TradesFormatTest`), and the words
  under each wrong field (`FormWordsTest`); the table of currencies of
  `core/money` against the one of each data version
  (`TradesCurrenciesTest`); and what Trades gives the shared rows about
  the keys (`TradesKeysTest`). They use a database in memory, but for
  `TradesDatabaseTest`. Each waits for the state it expects.
  - `TradesBackupContentTest` checks the bytes of the spec's example and
    of the wiped forms, texts and numbers at their limits, the list of
    every record a page at a time, a deleted record that is not wiped,
    which stops a backup, also one that is deleted right before the
    records are read, the newest edit that wins, the sweep after a
    restore, a restore that the storage refuses or that stops at any
    record, and every value, length and rule that a restore refuses.
  - `TwoPhonesBackupTest`: two phones change the same trades in a random
    order and restore each other's backups. After each restore, every
    record is there once, with its newest edit, as the test works it out
    itself.
  - `TradesBackupTest` goes through the shared steps of `core/backup`, with
    real keys from `SoftwareKeysApp`: what a backup counts, the wipe that
    comes first, also refused or with an Undo still open, a restore from
    another phone, one that the storage refuses, the sweep that is part of
    a restore, also refused, the files that Trades does not take, what a
    start finds of a stopped restore, and the file picker, which opens
    only once the keys were read.
  - `TradesSyncContentTest` sends the trades, buys and sells and settings
    of two and three phones with the same recovery key through
    `core/sync-client`, with the phones of `SyncTestSupport.kt`: each
    comes as it was, and a buy before its trade shows once the trade
    comes. Two buys typed on two phones both stay. A deleted trade waits
    while its Undo is open and goes only wiped, an Undo brings it back on
    both, and a buy that was added elsewhere before the deletion goes with
    it on every phone, whichever comes first. A trade that another phone
    changed after its deletion comes back with only what changed later. A
    cut of the write-ahead file that fails stops no page and is tried
    again. A record that a restore would refuse is not valid. In the end
    three phones change, delete, undo, sync by twos and restore each
    other's backups in a random order: every phone holds the latest write
    of each record.
- `app/trades` has ten test classes:
  - `EveryScreenIsBehindTheAppLockTest`, as Budget's. It also locks the
    app over the form of a new trade, its date and time pickers and its
    currency dialog, the question to discard changes, a trade's menu, the
    question of Delete trade, the form of a trade and its currency
    dialog, the form of a buy or sell, new and to edit, the currency
    dialog of Settings, the dialogs of backup and restore and the progress
    dialog, held open by the test, Licences with the notice of a part, and
    the two questions about a damaged file.
  - `DamagedFileTest`, as in Water, after the work of a start has ended.
  - `TradesActivityTest`: the Undo of the snackbar ends when Trades leaves
    the screen, and the deleted trade is wiped, but a turn of the phone
    keeps it; the year and the phone's region are right at once when
    Trades comes back; what another app sends along when it starts Trades
    opens nothing and does not close Trades.
  - `TradesManifestTest` names everything Trades' merged manifest lets
    another app reach: two permissions and none that it defines, no
    receiver, Trades' screen, with the launcher's intent filter and no
    other, and the eight of `core/security`, and as the only exported
    parts Trades' screen, the two parts of the handover and the courier
    provider, with the queries for the Sync app's courier.
  - `TradesAppTest`: the start of the real app class wipes a trade that a
    stop left deleted, and nothing else, and its courier provider gets the
    sync of the same services.
  - `TradesScreensTest`: what the screens do and what TalkBack hears, on
    a phone and on a tablet: the list, an open trade in place of it or
    beside it, Delete trade and Delete of a buy with **Undo**, the wipe
    when the snackbar goes by itself or another destination opens, a new
    trade with its day, time and currency, the words of wrong fields, to
    which a refused Save scrolls, the question to discard changes, the
    form of a trade with only the currencies it can take, a time that has
    not come, Results with its years, and the settings currency. It
    checks the words of a trade, a delete and a currency that the disk
    refuses, a form swiped away while its Save still writes, a form on a
    phone that is turned, a form and an open trade that come back after
    Android stopped Trades, a form closed after a turn that does not, a
    form that opens while **Undo** shows and has it on its sheet, and that
    two quick presses open one form. When a trade or a buy is deleted
    elsewhere, its form goes with its date picker or currency dialog. It
    also checks that the keyboard is asked not to learn any field.
  - `TradesSettingsTest`: the order of the sections; the rows "Recovery
    key" and "App lock", what each says and opens, and the dialog for the
    moment the recovery key is first needed for the app lock or for sync,
    which then turns on; the switch of sync, the line under it and **Open
    Sync**; Licences
    lists every part, a tap shows its notice and its licence, the notice
    of AndroidX names Trades, an open notice stays when the phone is
    turned, and Back closes the notice, then Licences, then Settings.
  - `TradesBackupScreensTest`: the section "Backup", which shows only once
    the keys were read, a backup and a restore through the file picker,
    with the words that count the trades, the trades in the list after a
    restore, which pokes the Sync app, and the dialog for the moment the
    recovery key is first needed, which goes on to the file picker.
  - `BackupScreenshotTest`: the screenshots of every dialog of a backup
    and a restore.
  - `TradesScreenshotTest`: the screenshots of every screen, sheet,
    dialog and menu, and of the snackbar of a delete on the screen and on
    the sheet of a form, also when the database cannot be read or refuses
    a Save, with every wrong field, with the questions about a damaged, a
    lost and an empty file, in Settings with a recovery key that is set
    up, not set up, not finished or not readable, with an app lock that
    needs a repair and with sync on, also without the Sync app, and with
    the Licences list and a notice.
    Each screen and form is captured to its end. The date picker shows a
    month that is over, because Material's picker marks the real today in
    the month it shows.
- `feature/shelf` has 17 test classes with 335 tests: the schema,
  `secure_delete` on the connection that writes, the folder of the
  photos, and that nothing of a wiped item, place or photo stays in any
  file of the database (`ShelfDatabaseTest`); the limits of every
  column, the texts and the wiped forms (`ShelfRulesTest`); the rows of
  the lists and the search (`ListsTest`); the repository, with the time
  that a photo shares with its item, new photos flushed to storage
  before their Save ends, Undo, the wipe, the sweep, and writes that the
  database refuses (`ShelfRepositoryTest`); photos that are really made
  and encrypted, those that a backup holds, and the move of the file
  keys (`PhotoFilesTest`); what every start does, the one snackbar with its
  Undo, and when the file keys may be used (`ShelfServicesTest`); Items,
  Places, an open place, the place dialog and Settings, also while the
  database cannot be read for a moment (`ShelfScreensTest`); the fields
  of the item form, with its Save, Delete and what Android keeps of it,
  each once with all work on the thread of the press and once on others
  (`ItemFormViewModelTest`); its photos, with the camera, also one of
  each of two forms, the picker, the limits, the photo view and **Save a
  copy** (`ItemFormPhotosTest`); the licences (`LicencesTest`); what the
  screens write and TalkBack
  reads, also in German (`ShelfFormatTest`); the words of each snackbar
  and of a photo that cannot be opened (`ShelfMessagesTest`); and what
  Shelf gives the shared rows about the keys, with the move of the file
  keys that goes on when they are read (`ShelfKeysTest`). They use a
  database in memory, but for `ShelfDatabaseTest`. Each waits for the state
  it expects.
  - The tests of backup and restore use real keys from `SoftwareKeysApp`,
    on phones of their own with Shelf's real services (`ShelfPhone`).
  - `ShelfBackupContentTest` checks the bytes of the spec's example and
    of the wiped forms, texts, numbers and keys at their limits, more
    records than a backup reads at a time, an item whose place is not on
    the phone, a photo whose item is not on the phone, which is left out,
    a deleted record that is not wiped, which stops a backup, also one
    that is deleted right before the records are read, the newest edit
    that wins, a photo that cannot move in, the sweep after a restore, a
    restore that the storage refuses, and every value, length and rule
    that a restore refuses.
  - `PhotosLookTest`, as Meals': the check of every photo before a backup,
    which waits while Shelf is locked or away, and what a restore does with
    a photo that is damaged here, in the backup, or in both.
  - `TwoPhonesBackupTest`: two phones change the same places, items and
    photos in a random order and restore each other's backups. After each
    restore, every record is there once, with its newest edit, as the test
    works it out itself, and every photo opens.
  - `ShelfBackupTest` goes through the shared steps of `core/backup`: what
    a backup counts, the wipe that comes first, also refused or with an
    Undo still open, the keys of photos made before the recovery key, a
    restore from another phone, one that the storage refuses, the sweep
    that is part of a restore, also refused, the files that Shelf does not
    take, what a start finds of a stopped restore, and the file picker,
    which opens only once the keys were read.
- `app/shelf` has eleven test classes:
  - `EveryScreenIsBehindTheAppLockTest`, a copy of Meals'. It also locks
    the app over the form, new and to edit, its dialog "Place" and the
    dialog of a new place over it, the question before a changed form
    closes, the dialogs and the menu of a place, the photo view and its
    menu, the progress dialog of **Save a copy** and of a backup, held
    open by the test, the dialogs of backup and restore, a snackbar on the
    sheet, Licences with the notice of a part, and the questions about a
    damaged file.
  - `DamagedFileTest`, as in Notes, with the stream of a photo.
  - `ShelfActivityTest`: the Undo of the snackbar ends when Shelf leaves
    the screen, and the deleted item is wiped, but a turn of the phone
    keeps it; the file keys may be used only while Shelf is on the
    screen; what another app sends along when it starts Shelf opens
    nothing and does not close Shelf; and the phone's language is right
    when Shelf comes back.
  - `ShelfScreensTest`: what the screens do and what TalkBack hears, on a
    phone and on a tablet: a new item and a changed one, the search, from its
    first match, and Back, a photo in its row once its stream is here, Delete and **Delete
    place** with **Undo**, the wipe when the snackbar goes by itself or
    another destination opens, a new place, its rename and an open place in
    place of the list or beside it, the dialog "Place" with a new place
    and the chosen one in view among many, the words of wrong fields, to
    which a refused Save scrolls, the question before a changed form
    closes, **Take a photo** and **Choose photos**, a document that is no
    photo, Save while a photo is made, the photo view with **Save a
    copy**, the list that stays where it was behind it, the line of the
    photos in Settings, and Licences with every part, whose Back closes
    the notice first, and which stays when the phone is turned. It checks
    the words of
    an item, a place and a delete that the disk refuses, a form swiped
    away while its Save still writes, a form on a phone that is turned, a
    form and an open place that come back after Android stopped Shelf, the
    dialog "Place" that comes back with its form and over no other, the
    words about its new photos, a form closed after a turn that does not
    come back, and a form that opens while **Undo** shows and has it on its
    sheet. When an item or a place is deleted elsewhere, its form or its
    question goes. It also checks that the keyboard is asked not to learn
    any field.
  - `ShelfSettingsTest`: the order of the sections, and the rows "Recovery
    key" and "App lock", what each says and opens, and the dialog for the
    moment the recovery key is first needed for the app lock.
  - `ShelfBackupScreensTest`: the section "Backup", which shows only once
    the keys were read, a backup and a restore through the file picker,
    with the words that count the items and photos, the check of the
    photos, photos left out of a backup, one that a restore could not move
    in and that the same backup brings later, a wipe that the storage
    refuses, the items with their photos after a restore, and the dialog
    for the moment the recovery key is first needed, which goes on to the
    file picker.
  - `BackupScreenshotTest`: the screenshots of every dialog of a backup
    and a restore.
  - `ShelfScreenshotTest`: every screen, sheet, dialog and menu in the
    four standard configurations, also with nothing yet, when the database
    cannot be read or refuses a save, with every wrong field, with a photo
    not on this phone, being made, not read or not kept after a stop, with
    the snackbars on the screen and on the sheet, with the questions about
    a damaged, a lost and an empty file, in Settings with a recovery key
    that is set up, not set up, not finished or not readable and with an
    app lock that needs a repair, and with the Licences list and a
    notice. Each screen and form is
    captured to its end. An image waits until the database and the
    services are idle, so each photo is decoded.
  - `CameraProviderTest`: the camera provider of `core/photos`, as
    Shelf's manifest and app class connect it: it opens a capture file
    only while Shelf waits for its camera, only to write or to read and
    write, and no other file.
  - `ShelfManifestTest` names everything Shelf's merged manifest lets
    another app reach: two permissions and none that it defines, no
    receiver, Shelf's screen, with the launcher's intent filter and no
    other, and the eight of `core/security`, and as the only exported
    parts Shelf's screen, the two parts of the handover and the courier
    provider, with the queries for the Sync app's courier. The camera
    provider is not exported.
  - `ShelfAppTest`: the start of the real app class wipes an item that a
    stop left deleted, and nothing else. With a damaged or lost database
    it deletes no photo, and after **Start empty** the photos go aside
    with the database.
- `feature/repairs` has 25 test classes with 601 tests: the schema,
  `secure_delete` on the connection that writes, the folder of the
  photos, and that nothing of a wiped thing, entry or photo stays in any
  file of the database (`RepairsDatabaseTest`); the limits of every
  column, of those that belong together, the texts and the wiped forms
  (`RepairsRulesTest`); the days of an entry, the next one that is filled
  in, and when it has passed or is overdue (`PhoneNowTest`); the rows of
  the lists, their order and the totals (`RowsTest`); the repository, with
  **Log it**, the time that a photo shares with its entry, new photos
  flushed to storage before their Save ends, Undo, the wipe, the sweep,
  and writes that the database refuses (`RepairsRepositoryTest`); photos
  that are really made and encrypted, and the move of the file keys
  (`PhotoFilesTest`); what every start does, the one snackbar with its
  Undo, and when the file keys may be used (`RepairsServicesTest`);
  Things, Next, an open thing with its question, the thing dialog and
  Settings, also while the database cannot be read for a moment
  (`RepairsScreensTest`); the fields of the entry form, with its Save,
  Delete, **Log it** and what Android keeps of it
  (`EntryFormViewModelTest`); and its photos, with the camera, also one
  of each of two forms, the picker, the limits, the photo view and
  **Save a copy** (`EntryFormPhotosTest`). The last three each run once
  with all work on the thread of the press, and once on others. For the reminders: the
  rule of when one shows (`ReminderRuleTest`); the file of what this
  phone remembers, on a disk that can be full (`ReminderFileTest`); the
  words of a notification in some languages (`ReminderTextTest`); the
  reminders on Android's alarms and notifications, from every write to
  every press, with a stop between any two of their steps
  (`RepairsRemindersTest`); and the line about notifications, the question
  for them and a tap on one (`RemindersViewModelTest`). For the screens:
  what they write and TalkBack reads, also with the marks of another
  region and in languages with another calendar (`RepairsFormatTest`), the
  words of each snackbar (`RepairsMessagesTest`), and the licences
  (`LicencesTest`). The table of currencies of `core/money` is checked
  against the one of each data version (`RepairsCurrenciesTest`). The
  tests use a database in memory, but for `RepairsDatabaseTest`. Each
  waits for the state it expects.
  - `RepairsBackupTest`, `RestoredPhotosTest` and `RepairsKeysTest` use
    real keys from `SoftwareKeysApp`, on phones of their own with Repairs'
    real services (`RepairsPhone`), and a second phone with the same
    recovery key.
  - `RepairsBackupContentTest` checks the bytes of the spec's example and
    of the wiped forms, texts and numbers at their limits, the list of
    every record a page at a time, a deleted record that is not wiped,
    which stops a backup, also one that is deleted right before the
    records are read, that no stream goes while a backup is written, every
    value, length and rule that a restore refuses, the newest edit that
    wins, a restore that the database refuses in its last table, and the
    order after the records: the reminders, the photos, the sweep.
  - `RepairsBackupTest` goes through the shared steps of `core/backup`:
    what a backup counts, the wipe and the capture files that come first,
    also refused or with an Undo still open, the photo keys that move to
    the recovery key first, a restore on another phone, byte for byte, one
    that the storage refuses, the files that Repairs does not take, what a
    start finds of a stopped restore, and what follows a restore at once,
    with no new start: the wipe, and the alarm of a reminder, which is set
    before the first photo moves in.
  - `RestoredPhotosTest`: a photo that is missing, cut, damaged or not
    readable is left out of a backup and counted; a restore brings one
    that is missing or that a read found damaged, never a damaged copy,
    and never puts anything in the place of a good one; what could not
    move in is named, and the same backup again brings it.
  - `RemindersAfterARestoreTest`: which entries count from the restore and
    which keep their snooze and notification, a reminder that falls due
    while the restore runs, a stop right after the records, and a full
    disk under the file of the reminders.
  - `RepairsKeysTest`: what Repairs gives the shared rows about the keys,
    with a move of the file keys that ends, waits or cannot go on. While
    it waits, the app lock cannot be turned on.
  - `TwoPhonesBackupTest`: two phones change the same things, entries and
    photos in a random order and restore each other's backups. After each
    restore, every record is there once, with its newest edit, as the test
    works it out itself, and so is the stream of every photo that is not
    deleted.
- `app/repairs` has 15 test classes:
  - `EveryScreenIsBehindTheAppLockTest`, as Meals'. It also locks the app
    over an open thing, Next, the thing dialog, new and to rename, a
    thing's menu, the question of Delete thing, the form, new and to edit,
    its dialog of things, its two date pickers, its time picker and its
    currency dialog, the question before a changed form closes, the photo
    view, its menu and the progress dialog of **Save a copy**, the
    dialogs of backup and restore and the progress dialogs of a backup,
    held open by the test, the question for notifications, Licences with
    the notice of a part, and the two questions about a damaged file. A
    tap on a reminder while Repairs is locked opens the form after the
    prompt, and nothing before it. A backup that outlives its screen shows
    its dialog on the next one only after the prompt.
  - `DamagedFileTest`, as in Meals, with the stream of a photo.
  - `RepairsActivityTest`: the Undo of the snackbar ends when Repairs
    leaves the screen, and the deleted entry is wiped, but a turn of the
    phone keeps it; the file keys may be used only while Repairs is on the
    screen; the day and the phone's language are right when Repairs comes
    back; what another app sends along when it starts Repairs opens
    nothing and does not close Repairs; and what Android kept opens the
    thing and the form.
  - `CameraProviderTest`: the camera provider of `core/photos`, as
    Repairs' manifest and app class connect it: it opens a capture file
    only while Repairs waits for its camera, never to read alone, and no
    other file.
  - `WhoSeesAReminderTest`: with the app lock off, a reminder shows the
    entry and its thing; with it on, open and locked, nothing of them, and
    no button.
  - `RemindersOfRepairsAppTest`: the real app class, with its own threads
    and database, connects its reminders with `core/notify`: the alarm,
    the button, a tap, which opens Repairs with the ID alone, the channel,
    what a start removes, and the text that goes when nobody can tell
    whether the app lock is on.
  - `RepairsManifestTest` names everything Repairs' merged manifest lets
    another app reach: five permissions and none that it defines, the
    three receivers of `core/notify`, not exported, Repairs' screen, with
    the launcher's intent filter and no other, and the eight of
    `core/security`, and as the only exported parts Repairs' screen, the
    two parts of the handover and the courier provider, with the queries
    for the Sync app's courier. The camera provider is not exported.
  - `RepairsAppTest`: the start of the real app class wipes a thing that a
    stop left deleted, with its entry, and nothing else. With a damaged or
    lost database it deletes no photo, and after **Start empty** the
    photos go aside with the database.
  - `RepairsScreensTest`: what the screens do and what TalkBack hears, on
    a phone and on a tablet: Things, a thing in place of the list or
    beside it, with its total and its entries, Other, **New thing**,
    **Rename** and **Delete thing** with **Undo**, the wipe when the
    snackbar goes by itself or another destination opens, Next with what
    is overdue, a new entry as it is typed, the words of wrong fields, to
    which a refused Save scrolls, the question to discard changes, **Log
    it**, the next one with its two pickers, **Remove**, and Settings. It
    checks the words of a thing, an entry and a delete that the disk
    refuses, a form swiped away while its Save still writes, that it shows
    why when it comes back, an Undo that shows under the buttons of a form
    that opens, a form and an open thing on a phone that is turned and
    after Android stopped Repairs, also with a date picker over the form,
    a form that was saved after a turn and does not come back, and that
    two quick presses open one form. When an entry or a thing is deleted
    elsewhere, its form or its question goes with it. It also checks that
    the keyboard is asked not to learn any field.
  - `RepairsPhotosTest`: the photos of the form: the camera through the
    camera provider, also one that crashed after it wrote the photo and
    one that gave none, the picker with the free places, a full entry, a
    file that is no photo, a form that closes or is swiped down while a
    photo is being made, one that comes back after a stop and says that
    its new photos were not kept, the photo view with **Save a copy**, a
    photo found damaged, one that cannot be read for a moment, and one
    whose stream moves in while it shows. After the photo view the list
    behind the form is where it was.
  - `RepairsNotificationsTest`: a tap on a reminder, for an entry in a
    thing, in Other and one that is gone, after a turn of the phone and
    from the recent apps; the line about notifications for each state; and
    the question after a save with a next one.
  - `RepairsSettingsTest`: the order of the sections; the rows "Recovery
    key" and "App lock", what each says and opens, and the dialog for the
    moment the recovery key is first needed for the app lock; Licences
    lists every part, a tap shows its notice and its licence, the notice
    of AndroidX names Repairs, a turn of the phone keeps the open notice,
    and Back closes the notice, then Licences, then Settings.
  - `RepairsBackupScreensTest`: the section "Backup", which shows only
    once the keys were read, a backup and a restore through the file
    picker, with the words that count the entries and the photos, the
    check of the photos before anything is written, photos left out, a
    photo whose key cannot move yet, a tap on a reminder while a backup is
    written, which cuts nothing and opens the entry only after the
    dialog, the list, the entry, its photo and
    its reminder after a restore, an open thing that the restore deletes,
    a photo that comes with the same backup later, and the dialog for the
    moment the recovery key is first needed, which goes on to the file
    picker.
  - `BackupScreenshotTest`: the screenshots of every dialog of a backup
    and a restore.
  - `RepairsScreenshotTest`: the screenshots of every screen, sheet,
    dialog and menu, and of the snackbar, on the screen and on the sheet,
    also when the database cannot be read or refuses a Save, with every
    wrong field, with a photo not on this phone, being made, not read or
    not kept after a stop, with the line and the question about
    notifications, with the questions about a damaged, a lost and an
    empty file, in Settings with a recovery key that is set up, not set
    up, not finished or not readable and with an app lock that needs a
    repair, and with the Licences list and a notice. Each screen and
    form is captured to its end. The date picker shows a month that is
    over, because Material's picker marks the real today in the month it
    shows.
- `feature/drive` has 20 test classes with 213 tests: the schema,
  `secure_delete` on the connection that writes, the folder of the files,
  and that nothing of an erased folder or file stays in any file of the
  database (`DriveDatabaseTest`); the limits of every column, the numbers
  of names that are taken and the wiped forms (`DriveRulesTest`); where
  each folder shows, also in a ring and when its own folder is not there
  (`FoldersTest`); the order of the lists, the search with the part of a
  name that matches, and the details of a folder (`ListsTest`); every
  action of the repository, also what the database refuses, what went away
  meanwhile, a folder that leaves a ring, and the limits of files, folders
  and levels (`DriveRepositoryTest`);
  what Drive answers `core/photos` about its files (`DriveFilesTest`) and
  about those that are added, with real keys (`DriveAddsTest`); what stays
  on this phone only (`DriveOnPhoneTest`); what every start does, and
  how these parts work together, such as the adding, the trash and the
  move of the file keys (`DriveServicesTest`); **Save a copy** with its
  **Stop**, also while a storage app holds it up, and the state of each
  file (`DriveCopiesTest`); the text of a file, also one that is too
  large, damaged or cannot be read, that it is dropped when Drive leaves
  the screen, and that nothing of it is written to the phone
  (`TextFilesTest`), and the rows it is cut into (`TextPiecesTest`); the
  ViewModels: the open folder, the search, the choosing and the order
  (`FilesViewModelTest`), the open file
  (`FileViewModelTest`), the dialog of a name, **Details** and **Move to
  trash** (`ActionsViewModelTest`), the sheet of **Move**
  (`MoveSheetTest`), the trash (`TrashViewModelTest`) and the lines of
  Settings (`SettingsViewModelTest`), each also when the database cannot be
  read, when a write is refused and when what shows goes away; the licences
  (`LicencesTest`); and what the screens write and TalkBack reads, also in
  other languages, zones and clocks (`DriveFormatTest`). The tests use a database in memory,
  but for `DriveDatabaseTest`. Each waits for the state it expects.
- `app/drive` has ten test classes:
  - `EveryScreenIsBehindTheAppLockTest`: each screen shows only the lock
    screen while the app is locked. It also locks the app over an open
    folder, an open file and an open text, every menu, dialog and sheet,
    the line of adding, the trash, the progress dialog of **Save a copy**,
    held open by the test, Licences with the notice of a part, and the
    questions about a damaged file. An open file closes then, and a name
    that was typed goes on after the unlock.
  - `DamagedFileTest`, as in Notes, with the stream of a file.
  - `DriveActivityTest`: the Undo of the snackbar ends when Drive leaves
    the screen, but a turn of the phone keeps it; the file keys may be
    used only while Drive is on the screen; what another app sends along
    when it starts Drive opens no folder and no file and does not close
    Drive; and the phone's language is right when Drive comes back.
  - `DriveScreensTest`: what the screens do and what TalkBack hears, on a
    phone and on a tablet: folders and Back, lists that stay where they
    were, the order, the search, an open file in place of the list or
    beside it, an open text that keeps its place, the choosing of several,
    the dialogs of a name, **Details**, the sheet of **Move**, the end of
    **Undo**, what a turn of the phone and a stop by Android keep, and a
    phone held sideways.
  - `DriveAddingTest`: **Add files** and **Save a copy** with a storage app
    of the test: the dialog about originals, the folder that the files come
    into, also after a stop, **Stop**, **Show** and **Close**, a full phone,
    a damaged file, and a phone with no app for files.
  - `DriveTrashTest`: **Restore**, **Erase now**, **Empty trash** and the
    days left, the lines of Settings, and Licences with every part, whose
    Back closes the notice first, and which stays when the phone is turned.
  - `DriveScreenshotTest`: every screen, sheet, dialog and menu in the four
    standard configurations, also with nothing yet, when the database cannot
    be read, with files that cannot be opened, with a text, while files are
    added and after some were not, with the snackbars, with the questions
    about a damaged, a lost and an empty file, and with the Licences list
    and a notice. Each screen is captured to its end.
  - `DriveManifestTest` names everything Drive's merged manifest lets
    another app reach: two permissions and none that it defines, no
    receiver, Drive's screen, with the launcher's intent filter and no
    other, and the eight of `core/security`, and as the only exported
    parts Drive's screen and the two parts of the handover. Nothing of it
    names the Sync app.
  - `DriveAppTest`: the start of the real app class keeps every file,
    removes what a stop left, and says that files were being added. With a
    damaged or lost database it deletes no file, and after **Start
    empty** the files go aside with the database.
  - `OriginalVideosTest`: Android reads from Drive's list that it takes
    every kind of video as it is, so none is converted for it.
- `feature/photos` has these test classes:
  - `PhotosDatabaseTest`: the schema, `secure_delete` on the connection
    that writes, the folder of the photos, that nothing of an erased
    photo or a deleted album stays in any file of the database, and that
    an open album does not read through every photo.
  - `PhotosRulesTest` and `ClockTimeTest`: the limits of every column, the
    names of albums, the wiped forms, and the clock times at their limits
    and in other time zones.
  - `PhotosListsTest`: the days of the timeline and the order of the
    albums.
  - `PhotosRepositoryTest` and `AlbumsTest`: every action of the
    repository, also what the database refuses, what went away meanwhile,
    what a restore can bring, and the limits of photos and albums.
  - `PhotoFilesTest`: what Photos answers `core/photos` about its photos.
  - `PhotoTimesTest`: the time in a picture, in each of its three places,
    with parts of a second, in a JPEG, a PNG and a raw picture; texts that
    are no time; pictures made to break their reader, or to keep it busy
    for hours; the time of a video, with a stand-in for Android's media
    service, also one that hangs, and **Stop** then; a stored photo that
    cannot be read back; and that nothing of a photo is in the log.
  - `PhotosAddsTest`: the adding, with real keys: each photo byte for byte
    with its time, each reason why one is not added, and the search for an
    exact copy, also while the photo that it is compared with goes to the
    trash, is damaged or cannot be read, and while Photos locks.
  - `PhotosServicesTest`: what every start does, and how these parts work
    together.
  - `PhoneClockTest`: the date and the time that the screens follow, within
    the hour and when Photos comes back.
  - `SquareLooksTest`: what a square shows, with real keys: the picture, a
    photo without one, a photo that is missing or damaged, and locked keys.
  - `TimelineViewModelTest`, `AlbumsViewModelTest`,
    `ActionsViewModelTest`, `TrashViewModelTest` and
    `SettingsViewModelTest`: the choosing, the open album, **Move to
    trash** and **Remove from album** with their **Undo**, **Delete
    album**, the trash and the lines of Settings, each also when the
    database cannot be read, when a write is refused and when what shows
    goes away.
  - `AlbumNamesAndSheetTest`: **New album**, **Rename** and **Add to
    album**, each reason why a name is refused, and a second press.
  - `PhotosFormatTest`: what the screens write and TalkBack reads.
  - `PlacesInTheGridTest`: where **Go to a date** finds a day in the grid.
  - `LicencesTest`: the licences, as in the other apps.

  They use a database in memory, but for `PhotosDatabaseTest`.
  `RealStreams` gives them photos encrypted with real keys. How the line
  of adding goes on, and the trash by age, are tested in `core/photos`.
- `app/photos` has these test classes:
  - `EveryScreenIsBehindTheAppLockTest`: each screen shows only the lock
    screen while the app is locked. It also locks the app over every menu,
    dialog and sheet, the line of adding, the albums, the trash, Licences
    with the notice of a part, and the questions about a damaged file.
  - `DamagedFileTest`, as in Notes, with the stream of a photo.
  - `PhotosActivityTest`, `PhotosManifestTest`, `PhotosAppTest` and
    `OriginalVideosTest`, as in Drive.
  - `PhotosScreensTest`: the timeline and what TalkBack hears: the order of
    the photos, a photo that cannot be opened, the choosing of photos and
    of a whole day, **Go to a date**, the end of **Undo**, and what a turn of
    the phone, a stop by Android and the next day change.
  - `PhotosAlbumsTest`: the albums and an open one, each name, **Add
    photos and videos** in an album, **Add to album**, **Remove from
    album**, **Delete album**, Back, and what a turn of the phone and a
    stop by Android change.
  - `PhotosAddingTest`: **Add photos and videos** with a storage app of the
    test: the dialog about originals, the picker, also after a stop, a photo
    that is here already, **Stop**, **Show** and **Close**, a full phone, a
    phone held sideways, and a phone with no app for files.
  - `PhotosTrashTest`: **Restore**, **Erase now**, **Empty trash** and the
    days left, the lines of Settings, and Licences with every part, whose
    Back closes the notice first, and which stays when the phone is turned.
  - `PhotosScreenshotTest`: every screen, dialog, sheet and menu in the
    four standard configurations, also with nothing yet, when the database
    cannot be read, while photos are added and after some were not, with the
    snackbars, with the questions about a damaged, a lost and an empty
    file, and with the Licences list and a notice. Each screen is captured
    to its end.

### Instrumented tests

Tests that need a real Android run on an emulator, in the job "Emulator"
of CI. Today those are the tests of the hardware keys in `core/crypto`,
the tests of the alarms in `core/notify`, the tests of the courier
interface in `core/sync-client`, the test of Notes at its limits in
`feature/notes`, the tests of the stored photo and of the thumbnails in
`core/photos`, the tests of the time of a photo in `feature/photos`, and
the tests of the courier interface between two apps in `app/sync` and
`app/water`. They cannot run in a cloud session, which has no emulator.
What they are, how they run and what they found is in
[emulator-tests.md](emulator-tests.md).

### Test fixtures

Test helpers that the tests of other modules may use
([ADR 0029](../adr/0029-test-fixtures-for-the-keystore-stand-in.md)).

1. A module that applies `shkriuss.android.test-fixtures` has a folder
   `src/testFixtures/`. Today `core/crypto` and `core/notify` do.
   `core/backup`, `core/security`, `core/photos`, `feature/water`,
   `app/water`, `feature/reminders`, `app/reminders`, `feature/tasks`,
   `app/tasks`, `feature/notes`, `app/notes`, `feature/budget`,
   `app/budget`, `feature/meals`, `app/meals`, `feature/calendar`,
   `app/calendar`, `feature/trades`, `app/trades`, `feature/shelf`,
   `app/shelf`, `feature/repairs`, `app/repairs`, `feature/drive`,
   `app/drive`, `feature/photos` and `app/photos` use those of
   `core/crypto` in their tests, and
   `core/testing` compiles against them
   ([Shared test helpers](#shared-test-helpers)).
   `feature/water`, `app/water`, `feature/reminders`, `app/reminders`,
   `feature/tasks`, `app/tasks`, `feature/calendar`, `app/calendar`,
   `feature/repairs` and `app/repairs` use those of `core/notify` in
   their tests.
2. Code there sees the `internal` declarations of its module. The
   module's own unit tests and emulator tests see what is in the
   fixtures, also what is `internal` there.
3. Another module uses the fixtures in its tests only:
   `testImplementation(testFixtures(project(":core:crypto")))`.
4. The fixtures of `core/crypto` are one package,
   `app.shkriuss.core.crypto.fixtures`, with two classes:
   - `SoftwareHardwareKeys`, the stand-in for the Android Keystore.
   - `SoftwareKeysApp`, which builds a real `ShkCrypto` on the stand-in
     and a folder. A test gives it a recovery key, and then encrypts and
     decrypts as an app does. It can also take a new recovery key beside
     the one it holds, as an app will after a new recovery key, which is
     not built yet.

   For that, the fixtures of `core/crypto` compile against Tink, which
   `core/crypto` already uses. They need nothing that the build does not
   already download.

   The fixtures of `core/notify` are one package,
   `app.shkriuss.core.notify.fixtures`, with one class,
   `NotifyTestDevice`, and the two small classes it returns. It reads
   and changes what Robolectric's Android holds of an app's alarms and
   notifications: what a notification shows, which alarms wait, whether
   notifications are allowed, a channel turned off, an alarm that fires,
   a press of a button, a notification swiped away or still on screen
   a moment after the app asked to remove it, a reboot. Only `core/notify` may name Android's
   alarm and notification classes, also in tests (`NotifyBoundaryTest`),
   so the tests of an app with reminders use it. It needs Robolectric,
   which it takes as compile only: the tests that use it bring
   Robolectric themselves. It needs nothing that the build does not
   already download.
5. Fixtures are never part of an app. For those of `core/crypto` and
   `core/notify`, the APK rules check makes sure
   ([The test fixtures rule](#the-test-fixtures-rule)). A module that adds
   fixtures later needs the same care: a rule of its own in the APK rules
   check, decided with the owner, as for `core/notify`. The
   [logging check](#logging-check) reads every module's fixtures as main
   code, for the case that an app wrongly depends on them (owner's
   decision).
6. Android Gradle Plugin 9.5.1 marks test fixtures as incubating. What
   this project needs works with it:
   - Kotlin code in `src/testFixtures/` compiles with no experimental
     flag.
   - The visibility of point 2 holds, for the unit tests and for the
     emulator tests.
   - Nothing new is downloaded, so test fixtures need no entry in the
     dependency verification file.

### Shared test helpers

`core/testing` holds the helpers that the tests of other modules share.
The build refuses it anywhere but in a test
([Logging check](#logging-check)), so nothing in it reaches an app. It
holds the migration test helpers and the fakes of
[architecture/data.md](../architecture/data.md#migration-tests), the
runner of the tests on an emulator, the check that every screen of
an app is behind the app lock
([security-screens.md](../architecture/security-screens.md#every-screen-is-behind-the-gate)),
the four screenshot configurations with the capture of a whole
screen ([Screenshot tests](#screenshot-tests)), and what the tests of
every app's screens, backup and sync repeat.

`WaitsAndTaps.kt` waits for something to show or to go, and taps. `tap`
taps the one thing that shows a text or has it as its label for
TalkBack, once it shows and is enabled. It leaves out what can be typed
in. In the tests of Water and Sync only a shown text counts: each has a
`tap` of its own on top of the shared one. `FilePicker.kt` sets up the
documents of the system file picker, reads which screen an app opened
for a result, and gives the answer. `FakeSyncApp` is a Sync app that a
test controls. It counts its pokes. `OtherBackups.kt` writes a backup as
another phone, another app, other recovery words or a newer version
would. `TestPhotos.kt` makes images, and a photo as the camera or the
picker gives it, also one that cannot be read. `TestTarget` is a place
for a copy, also one that is full. Both are for `core/photos` and the
apps with photos. `TestPictures.kt` ends an app while it decodes a
picture, as Android does when the picture fills the memory.
`FaultyStorage` reads the streams of files for an app,
fails or damages the reads that a test names, and counts what is open.

`FailedReads.kt` makes a database that cannot be read for a moment, for
the `FailedReadsTest` of an app. `BeforeATransaction` is an SQLite driver
that runs a piece of a test right before a read transaction begins, such
as a deletion right before a backup reads the records. `rename` gives a
table or a column another name, `refuseReadsOfShown` and
`acceptReadsOfShown` do so for the column that every read of a screen
needs, `writeTo` is a write that changes nothing, and
`whileRoomCannotStartToWatch` lets Room fail when it starts to watch the
tables. `DamagedFiles.kt` writes a damaged
database file, lets SQLite find it, puts one aside, or leaves the files
of the records, a write-ahead file or nothing of a database, for the
`DamagedFileTest` and the screenshots of each app. `DamagedFileCheck` is
what each `DamagedFileTest` calls: it starts the app, and fails unless
the question shows with the app's words and nothing of the app's own,
**Start empty** asks first, and all that was left stays as it was. The
app must say which folder holds its files, or that it stores none.
`LicencesCheck` is what each `LicencesTest` calls. It fails unless the
app's list has the parts that ship and no other, each once and sorted by
name; each notice begins with the name of its part, says whose the part
is and where it comes from, and names no other app; and each licence has
the name and the SHA-256 of its source.
`forgetDatabase` of `DamagedFiles.kt` deletes a database with the note
that the app had it. A test that deletes a database and makes it again
under the same name needs it: otherwise the app finds its file lost.
`UnreadableFolder` is a real folder that opens and whose names cannot be
read, for a test of code that lists a folder: `File.listFiles` gives an
empty list for it, and no error.
`StartedModels` holds the ViewModels of a test and stops them at its
end.

The app lock check is three parts:

1. `AppLockCheck.checkEveryScreen` starts every activity of the app's
   merged manifest, except the eight screens of `core/security`, and
   fails unless each shows the lock screen and nothing of its own.
2. `LockedAppForTests` is the app class of that test: real keys on the
   stand-in for the Keystore, with the app lock on and locked before any
   screen starts. `UnlockedAppForTests` is the same with the app lock
   off, for screenshots. Two more have the app lock off too:
   `NewAppForTests` has no recovery key, as right after the app was
   installed, and `StoppedSetupAppForTests` has a setup of the recovery
   key that stopped half way.
3. `MergedManifest` reads the activities of the app's merged manifest,
   as it goes into the APK. The unit-test convention plugin gives an
   app's unit tests the path of that file, in the system property
   `shkriuss.mergedManifest`. Robolectric's own package manager would
   not do: it also lists the screens of the test libraries, such as
   those of `androidx.test`.

The same plugin also gives an app's unit tests the merged manifest of
every variant, debug, preview and release, each in a system property
`shkriuss.mergedManifest.<variant>`. `MergedManifest.byVariant()` reads
them. The `ManifestTest` of Water, Reminders, Tasks, Notes, Budget,
Meals, Calendar, Trades, Shelf, Repairs, Drive, Photos and Sync runs
every test once for each variant.
A manifest test reads
`MergedManifest.byVariant()`, never the debug manifest alone, and the
name of the debug manifest's property is private to `MergedManifest`.
The unit tests run for debug only, so otherwise a manifest of the release
or preview build type could change what ships, such as which parts
another app can reach, and no test would fail.

Each of these tests also calls `LauncherCheck`. It fails unless the app's
screen is in the merged manifest once, exported, with the launcher's
intent filter and no other.

Each variant's name and its manifest are an input pair of the test
task. So the tests run again when one variant's manifest takes on
another's content, for example when the release and preview build types
trade their application ID suffix. `MergedManifestsArgumentTest` in
`build-logic` shows the pairs.

Why the helper lives in `core/testing`:

- It must never reach an app. `core/testing` is already kept out of
  apps by the build. Test fixtures of `core/security` would need a rule
  of their own in the APK rules check ([Test fixtures](#test-fixtures),
  point 5), which is owner-only.
- `core/testing` names `core/design`, `core/security`, the test fixtures
  of `core/crypto`, `core/backup`, `core/sync-client`, `core/photos`,
  Activity Compose, the Compose test library, Lifecycle's ViewModel and
  Robolectric as `compileOnly`. A unit test that uses one of these
  helpers has what that needs at run time already. The tests on an
  emulator, which use `core/testing` too, get none of them from it.
- Activity Compose comes before the Compose test library in its build
  file on purpose. In the other order Gradle reads the metadata of old
  AndroidX versions that `androidx.test:core` 1.5.0 asks for, which no
  other build reads, and dependency verification refuses them. For the
  same reason it holds Espresso at 3.7.0, as the Compose convention
  plugin does for tests: lint of `core/testing` would otherwise read the
  metadata of Espresso 3.5.0. So it downloads no file that the
  verification file does not already list.

Every app has one test that calls the check: Water's
`EveryScreenIsBehindTheAppLockTest`, which every later app copies, with
its own locked app class. Reminders, Tasks, Notes, Budget, Meals,
Calendar, Trades, Shelf, Repairs, Drive and Photos have theirs.

`TestDocuments` stands for the documents of the system file picker in
unit tests. It is a content provider that keeps each
document as a file in a folder of the test. A test sets it up with
`pickerDocuments` or `pickerDocumentsIn`, gets a `content:` URI for a
name, and can make the next open fail, to try a storage app that
refuses. The tests of
`feature/water`, `app/water`, `feature/reminders`, `app/reminders`,
`feature/tasks`, `app/tasks`, `feature/notes`, `app/notes`,
`feature/budget`, `app/budget`, `feature/meals`, `app/meals`,
`feature/calendar`, `app/calendar`, `feature/trades`, `app/trades`,
`feature/shelf`, `app/shelf`, `feature/repairs` and `app/repairs` write
and read backups through it.

### Tests that wait for a background thread

Some screens work on a background thread: the lock screen and the app
lock screen of `core/security` on `Dispatchers.IO`, and Room on a thread
of its own. Compose's `waitForIdle` does not wait for such a thread. A
test that reads a state right after it can run before the thread is
done. On a cold JVM, as in a run without the Gradle daemon, the thread
can be slower than the test, and such a test fails now and then.

1. The fix is in the tests. Each waits, up to five seconds, for the
   state it reads: the prompt is open, the lock screen is gone, the
   settings show.
2. A delay put into the lock screen's background work shows the fault:
   without the waits, tests of `AppLockGateTest` and
   `AppLockActivitiesTest` fail. With the waits, they pass.
3. A new test of a screen does the same: it waits for what it expects
   (`compose.waitUntil`), and does not only call `waitForIdle`. Water's
   screen tests have `waitFor` for it.

### Screenshot tests

Roborazzi takes screenshots on the JVM, through Robolectric.

1. Every screen is captured in four configurations: phone light at font
   scale 1.0, phone dark at 2.0, tablet light at 2.0 and tablet dark at
   1.0. Each device, theme and font scale is in two of them, and each
   pair of them in one. Only a fault that needs one exact device, theme
   and font scale together can pass unseen. A screen taller than the
   window is captured to its end, one window per image: `_part2`,
   `_part3` and so on
   ([design-system.md](design-system.md#screenshots)).
   - Phone: 411 by 914 dp at 420 dpi, close to the Pixel 9 Pro.
   - Tablet: 1280 by 800 dp at 320 dpi in landscape, the Pixel Tablet.
2. The reference images are committed in `src/test/screenshots/` of each
   module. Open them in the pull request's **Files changed** tab, or
   download the new and changed ones as one zip
   ([test-a-pull-request.md](test-a-pull-request.md#look-at-the-screenshots)).
3. `verifyRoborazziDebug` fails when a screenshot differs from its
   reference. It compares only the images that the tests capture. So the
   capture of a screen also fails when the screen ends before its last
   committed image. A screen that no longer scrolls would otherwise pass
   with its first image alone.
4. After an intended UI change, `recordRoborazziDebug` writes new reference
   images. Commit them with the change. If a screen is shorter now, its
   test fails and names the images that are left over. Delete those, then
   record again. Roborazzi keeps a copy of every image in the build folder.
   Without the second recording, a later run puts the deleted ones back.
5. The four configurations (`ScreenshotConfig`) and the capture of a whole
   screen (`captureWholeScreen`), or of a form in its sheet or pane
   (`captureWholeWindows`), are in `core/testing`. The capture scrolls the
   screen, names each image, and asks the test to make it, because only
   the apps have Roborazzi. `CaptureWholeScreen.kt` in the tests of each
   app holds that call. The Catalog's also names the one part that
   scrolls. So a page with no such part, or with two, fails.

The test starts the real activity, so the images show the window theme and
the system bars' space too. Starting the activity through the Compose test
rule waits until drawing is done. A test that draws the screen on its own
can capture an empty image under heavy load.

An image is not drawn anew. It shows the last frame that the window drew.
Android skips a frame that comes less than about two milliseconds after
the one before it. A phone draws it a moment later, Robolectric does not.
On a fast machine an image can then lack what came last, and the test
fails by chance. So a test calls `waitUntilDrawn` (`WaitUntilDrawn.kt` in
`core/testing`) right before an image, not only `waitForIdle`. It lets
every window draw once more, and again if Android skipped that frame too.
After five seconds it fails and says so. `captureWholeScreen` and
`captureWholeWindows` call it before each of their images.

At font scale 2.0 the title grows by about 1.5 times, not 2 times. Android
scales large text less than small text. That is correct.

### Robolectric settings

- Robolectric 4.17 runs the Android 17 image (`android-all-instrumented`
  version `17-robolectric-15733970-i7`).
- Gradle downloads that image like any other dependency, so dependency
  verification checks it. Robolectric runs offline and never downloads
  anything itself.
- On JDK 21, Robolectric 4.17 needs one test JVM flag:
  `--add-exports=java.base/jdk.internal.access=ALL-UNNAMED`. Without it
  every test fails with "Failed to interact with raw FileDescriptor
  internals". The flag `--add-opens=java.base/java.io=ALL-UNNAMED` is not
  needed. Robolectric's beta `4.18-beta-1` is not used: updates skip
  pre-releases (prompt R5 in [PROMPTS.md](PROMPTS.md)).
- Compose UI tests ask for Espresso 3.5. Espresso 3.5 fails on the Android
  17 image (it calls `InputManager.getInstance()`, which Android 17
  removed). A version constraint lifts it to 3.7.0, which works. Espresso
  is not a direct dependency.

## Room schemas

Room writes the schema of each database version to a JSON file. The files
are committed in `schemas/<database class>/<version>.json` of the module
that holds the database. The decision is in
[ADR 0026](../adr/0026-room-build-tools.md).

1. Room's compiler writes a schema file only when the committed one is
   missing or describes a different schema.
2. Room's Gradle plugin would copy that file over the committed one in
   every build. The `shkriuss.android.room` plugin turns the copy off.
3. `checkRoomSchemas`, part of `check`, fails if Room wrote any file that
   is not committed exactly as written: a new schema file that is not
   committed, or a committed file that differs from the schema the code
   produces. CI also fails when a schema file of a released version is
   changed or deleted
   ([ci.md, "Released schemas"](ci.md#released-schemas)). A schema file
   of a version that is not released yet may still be recorded again.
4. `recordRoomSchemas` copies the files Room wrote into `schemas/`. Commit
   them.
5. Unit tests read the committed files as assets, for the migration tests
   in `core/testing`.

The steps for a schema change are in
[architecture/data.md](../architecture/data.md#how-to-change-a-schema).

What it catches: a new database version whose schema file is not
recorded fails `checkRoomSchemas`, which names the file, such as
`2.json`. A committed file that differs from the schema fails it too,
for example a changed `NOT NULL`. A change of spaces only passes
`checkRoomSchemas`, because the schema is the same. A schema file of a
released version that is changed, Water's `1.json` for example, fails
CI's step "Check that no released schema changed", which names the file
and its release tag. That step compares the file itself, so in a
released file a change of spaces fails it too.

## DAO rules check

Records are only marked as deleted, and every write goes through
`RecordWriter`, which stamps the record fields and the change number
([ADR 0027](../adr/0027-record-fields-and-stamping.md)). A DAO only reads.
The task `checkDaoRules` fails the build when code could break that. It
runs in `check` for every module with the `shkriuss.android.room` plugin.

1. It reads every class the module's Kotlin compile tasks write, main and
   tests. Room's annotations stay in the class files, each query is there
   as the compiler joined it, constants included, and so is every method a
   class calls. It needs no library: `CheckDaoRulesTask.kt` reads the class
   file format itself.
2. It fails if:
   - a function is annotated `@Delete` or `@Upsert`,
   - a function is annotated `@Insert` or `@Update`, unless it is in
     `RecordDao` itself,
   - a function is annotated `@Insert` or `@Update` with
     `OnConflictStrategy.REPLACE`, even in `RecordDao`,
   - a function is annotated `@Query` with SQL that contains `INSERT`,
     `DELETE`, `UPDATE`, `REPLACE INTO` or `OR REPLACE`. Comments and text
     in single quotes are not counted. The check reads them in one pass,
     from the start, as SQLite does: a comment marker inside quotes is
     text, and a quote inside a comment is comment. This holds for `'...'`,
     `"..."`, `` `...` `` and `[...]`. Words in a quoted name still count,
   - a class other than `RecordWriter` and its nested classes calls
     `rawInsert` or `rawUpdate`, directly or as a function reference.
3. It checks every class, not only those marked `@Dao`, so a forbidden
   function in a base interface is caught too.
4. A DAO implementation that Room generates calls its own `rawInsert` and
   `rawUpdate`: that is a bridge the Kotlin compiler adds. A class that
   calls its own function of that name is therefore left alone.
5. The one exception: a function marked `@PurgesDeletedRecords` passes if
   its query is `DELETE FROM <table> WHERE deletedAt IS NOT NULL`,
   optionally followed by `AND` and more conditions, with no `OR`. A class
   may have only one. A marked function that is anything else fails.
   There is no other exception (owner's decision).
6. The failure message lists each problem, and says to stop and ask the
   owner. Never change the check to make a build pass.

The report is written to `build/reports/dao-rules/`.

What it cannot see:

- SQL that code runs outside a DAO, through a connection. `RecordWriter`
  raises the change counter that way, because the counter is not a
  record.
- Calls to `rawInsert` or `rawUpdate` from modules without the Room
  plugin, such as app modules.

What it catches, shown with a sample file in the tests of `core/data`:

1. In DAOs and in one base interface without `@Dao`, the sample
   declares `@Delete`, `@Upsert`, `@Insert` and `@Update` with
   `REPLACE`, a plain `@Insert` and a plain `@Update` in a feature DAO,
   `DELETE`, `INSERT` and lower-case `update` queries, `INSERT OR
   REPLACE`, `REPLACE INTO`, a `DELETE` built from two joined constants,
   a marked purge with `OR`, a marked read, and two marked purges in one
   DAO. It also has a repository that calls `rawInsert`, and a function
   reference to `rawUpdate`.
2. `checkDaoRules` fails and names every one, 20 problems in all. The
   `@Insert` and `@Update` with `REPLACE` count twice: once for
   `REPLACE`, and once for being outside `RecordDao`.
3. These pass: a marked purge with quoted names and `AND`, a read with
   `update`, `delete` and `insert` inside quotes and a comment, and a
   repository that only calls `find` and `changedSince`.
4. Without the sample, the check passes on every class of `core/data`,
   including Room's generated DAO implementations.

## Instrumented test suite check

The emulator runs one class of a module: the JUnit suite
`InstrumentedTests` ([emulator-tests.md](emulator-tests.md),
[ADR 0028](../adr/0028-instrumented-tests-own-runner-and-shell-steps.md)).
A test class that the suite does not list is compiled and never runs,
and no red check would say so. The task `checkInstrumentedTestSuite`
fails the build for it. It runs in `check` for every module with the
`shkriuss.android.instrumented-test` plugin. The owner asked for it.

What it compares:

1. Every class with a `@Test` function in the module's `src/androidTest/`
   and `src/sharedTest/` folders.
2. Every class the suite lists in `@Suite.SuiteClasses`.

It fails if:

- a class with `@Test` is not in the suite,
- the suite lists a class that has no `@Test` in those folders,
- no class has `@Test` in those folders. The module has the plugin, so
  it must have tests that run on the emulator,
- there is no class `InstrumentedTests` in the module's package,
- the suite is not in `src/androidTest/`. The job "Emulator" finds a
  module's tests by that folder, so a module whose folder went missing,
  or was renamed, fails here instead of losing its tests on the
  emulator,
- a file with `@Test` holds no class, or more than one, at the left edge
  of the file. Then the check cannot tell which class the tests are in,
- a `.java` file is in those folders.

How it works, and its limits:

- It reads the source text, not compiled classes. So it runs in `check`
  without building a test APK, also in a cloud session.
- Comments and text in quotes are left out before it looks. A `@Test` in
  a comment counts for nothing.
- The full paths of the files are its input. A file has the same path
  inside `src/androidTest/` and inside `src/sharedTest/`, so with paths
  relative to each folder, a suite moved from one to the other would
  leave the check up to date.
- It asks for a simple shape: one test class in a file, and the suite
  names each class as `Name::class`. A test that a class only inherits
  from another class is not seen.
- It does not run the tests. That the listed classes pass is what the
  job "Emulator" shows ([ci.md](ci.md#job-emulator)).

The check is `CheckInstrumentedTestSuiteTask.kt` in `build-logic`. It is an
owner-only file, as are the runner and the plugin that connects them.

What it catches, shown in `core/crypto`:

1. A test class taken out of the suite, such as `TinkOnAndroidTest`: the
   check fails and names it.
2. A new file with one `@Test` in `src/sharedTest/` that is not in the
   suite: the check fails and names it.
3. A class with no test, such as `DeviceApp`, added to the suite: the
   check fails and names it.
4. No suite file: the check fails and says that none of the tests would
   run.
5. A `@Test` written only in a line comment, in a block comment or
   inside quotes: the check passes.
6. The suite moved to `src/sharedTest/`: the check fails and says that it
   must be in `src/androidTest/`.

## Logging check

Hard rule 10: user content must never reach a log. So main code never
logs or prints. The task `checkNoLogging` fails the build when it does.
It runs in `check` for every Android module. The owner asked for it
([threat model](../security/threat-model.md#found-while-writing-this-page),
point 3). It replaced the test `theModuleNeverLogsOrPrints` in
`core/crypto`, which checked that one module only.

What it reads:

1. Every `.kt` and `.java` file in every folder under the module's
   `src/` that is not test code: `main`, `debug`, `release`, `preview`,
   `testFixtures`, and any folder added later.
2. Test code is a folder whose name starts with `test` (such as `test`
   and `testDebug`) but not with `testFixtures`, or starts with
   `androidTest`, and the folder `sharedTest`.

What it forbids: any of these 13 forms, anywhere in the text, comments
and text in quotes included:

- the ten forms of the test it replaced: `android.util.Log`, `Log.`,
  `println`, `print(`, `printStackTrace`, `System.out`, `System.err`,
  `java.util.logging`, `Logger` and `Timber`,
- three more: `Log::` and `::print`, a function reference to a log or
  print function, which names neither `Log.` nor `print(`, and
  `dumpStack`, as in `Thread.dumpStack()`, which prints to the standard
  error.

It reads the text exactly as the replaced test did, so it is never
weaker. A comment that names one of the forms fails too. Write it
another way.

It fails if a module has no main code at all, so it never passes by
reading nothing. The failure message names each file, line and form.
The report is written to `build/reports/no-logging/`.

How it treats each kind of code:

- **Test code** is not checked. It never ships in an app, and it holds
  only test data. Some tests must print or capture the output, such as
  `NoSecretsTest` in `core/crypto`.
- **Test fixtures** are checked as main code. They are meant for tests
  only, but an app that wrongly depends on them would ship them (owner's
  decision). See the limit in [Test fixtures](#test-fixtures), point 5.
- **Catalog** is checked like every app. It ships to users.
- **`core/testing`** is not checked. It is a module of test helpers, and
  its test runner logs on purpose, so that the emulator job's log holds
  each test's result. A rule in `AndroidCommon.kt` makes sure it stays
  test code: if any module declares `core/testing` in a configuration
  whose name does not start with `test` or `androidTest`, every Gradle
  command fails and names the module and the configuration. So
  `core/testing` can never reach an app (owner's decision).
- **Test fixtures** may not declare `core/testing` either, so a
  configuration whose name starts with `testFixtures` fails the rule too.
  An app that wrongly depends on a module's test fixtures would take
  `core/testing` with them (owner's decision). No module declares it
  there.
- **`build-logic`** is not checked. It is the build's own code and never
  part of an app.

Only Android modules are checked. `AndroidCommon.kt` registers the check,
and only the application and library plugins call it. A module that is
not an Android module, such as a plain Kotlin module, would not be
checked. Such a module must not be added without covering it by this
check first (owner's decision).

Its limit: it reads text. A call written so that it shows none of the
forms, for example through reflection, is not seen. Review keeps that.

What it catches:

1. A line such as `android.util.Log.d("probe", title)` in a main file
   fails the check, which names the file, the line and the forms
   `android.util.Log` and `Log.`.
2. The same line in a test file passes.
3. `implementation(project(":core:testing"))` in Catalog's build file
   fails every Gradle command, which names `:app:catalog` and
   `implementation`.
4. `CoreTestingGuardTest` fails if the rule lets `testFixtures`
   configurations declare `core/testing`.
5. `NoLoggingCheckTest` fails in four tests if the check leaves
   `testFixtures` folders out.

## Tests of the build checks

The logging check, the rule that keeps `core/testing` in tests, the
reader of binary resources, APK rules 3 (its manifest part) and 6 to
12, the allow list of rule 2, how the DAO rules check reads SQL and
the instrumented test suite check have unit tests. They show that a
check fails on a sample that breaks its rule, and passes on one that
does not. The owner asked for them.

1. They are in `build-logic/src/test/kotlin/`, and run on the JVM with
   JUnit 4. `build-logic/build.gradle.kts` sets them up. JUnit 4.13.2 is
   the version every module's tests use. It is in the version catalog
   and in the dependency verification, so nothing new is downloaded.
2. `build-logic` is a build of its own, so the main build's `check`
   would not run them. The application plugin makes every app's `check`
   depend on `:build-logic:test`. So CI's `check` runs them on every pull
   request.
3. The tests write their own samples: binary XML, resource tables, dex
   files and APKs, with small writers in the test folder.
   No binary file is in the repository. That the readers also read what
   the real tools write is shown by the checks themselves, on Catalog's
   APKs, on every pull request. A file they cannot read fails the check.
4. The forbidden names, forms and domains are written out in the tests,
   not taken from the checks. So a check with a shorter list fails a
   test.

| Test | What it shows |
|---|---|
| `NoLoggingCheckTest` | Each of the 13 forms fails in main code, also in a comment or in quotes. The ten forms of the replaced test are all there. `main`, `debug`, `release`, `preview`, `testFixtures` and a new folder are main code, and logging in the fixtures fails. The test folders are not checked. A module with no main code is found. |
| `CoreTestingGuardTest` | `core/testing` in `implementation`, `api`, `debugImplementation`, `testFixturesImplementation` or `testFixturesApi` fails. In `testImplementation` and `androidTestImplementation` it passes. |
| `ApkResourceReaderTest` | The reader reads binary XML and every resource table layout it claims to read. A cut-off or wrong file is refused. A compiled XML file is known by its first bytes, and a resource table, a dex file or a text file is not one. Every string value of a table is read, with UTF-8 and UTF-16 strings. |
| `BackupRulesTest` | Catalog's settings pass. Each way to turn backup or transfer on fails and is named: `allowBackup` true, missing or from a resource, a backup agent, no rules, a rules file that is missing, an `<include>`, each of the nine domains missing in each section, `<cross-platform-transfer>`, a missing or doubled section, a wrong root, and a wrong second copy. |
| `WebViewAndCodeLoadingRulesTest` | Each WebView class and each class loader fails as a class and as text. Each of the four calls fails. What today's APKs hold passes: `MimeTypeMap`, `URLUtil`, `loadLibrary`, D8's stub. Every dex file of an APK is read. An APK without a dex file, or with one the reader cannot read, fails. In a compiled XML file, an element named `WebView` or after each WebView class fails, so does a `class` attribute with such a name, and an `android:name` with one. A layout without them passes. Every compiled XML file of an APK is found by its content, also under a short name, and one the reader cannot read fails. Each WebView class as a value in `resources.arsc` fails, and so does a `<fragment>` that names `android.webkit.WebViewFragment` through a string resource. Values without one pass. A resource table the reader cannot read fails. |
| `DaoRulesSqlTest` | The DAO rules check reads comments and quoted text in one pass. A marked purge whose `OR` hides behind `--` or `/*` inside `'...'`, `"..."`, `` `...` `` or `[...]` fails, and so does one behind a quote inside a comment, or behind an escaped quote. A `DELETE` behind `'--'` in a read fails. A purge of deleted rows passes, with quoted names, comments and text. |
| `PermissionAllowListTest` | Rule 2 of the APK rules check, the per-app allow list (owner's request). The five permissions of Water, of Reminders, of Tasks, of Calendar and of Repairs pass, the two of Notes, of Budget, of Meals, of Trades, of Shelf, of Drive and of Photos, and the three of Sync. `INTERNET` fails in all twelve data apps, the three of `core/notify` fail in Notes, Budget, Meals, Trades, Shelf and Drive, `CAMERA` fails in Meals, Shelf, Repairs, Drive and Photos, the permissions for all files and for videos fail in Drive and Photos, those for pictures, for the place in them and for notifications fail in Photos, `READ_CALENDAR` and `WRITE_CALENDAR` fail in Calendar, the permissions of the data apps, `WAKE_LOCK` and `FOREGROUND_SERVICE` fail in Sync, any other permission fails in Water, and every permission fails in an app with no list. An allowed name fails when it is declared, or requested through `<uses-permission-sdk-23>`. A tag with a namespace prefix counts as that tag. The list is written out in the test. Also rule 12 (owner's request): a shared user ID fails in an app whose permissions are all allowed, with an empty value, with a last Android version, under another prefix and in aapt2's private namespace. Other attributes of `<manifest>` pass. |
| `SecurityScreensRuleTest` | Rule 10 of the APK rules check (owner's request). The eight screens of `core/security` with both permissions pass. An app with no screen needs neither. The screens without one permission fail and name it and ADR 0033; without both they fail once for each. Each of the eight screens alone needs both, and so does a new screen of the module: the rule matches every screen by the start of its name. A permission that is declared, or requested any other way, does not count, and neither does one with `android:maxSdkVersion` (at 35, 36 or 37), `minSdkVersion`, `requiredFeature` or `requiredNotFeature`, or with a `<required-feature>` or `<required-not-feature>` inside, unless a full request is there too. A screen or a permission with a namespace prefix counts as Android counts it. A screen of another package with a like name does not count. The names of the screens and of the permissions are written out in the test. |
| `UpgradeKeySetRuleTest` | Rule 11 of the APK rules check (owner's request). A manifest with Notes' kind of parts and no key set passes, also with a `meta-data` entry whose name and value look like the elements. A manifest that names an upgrade key fails once for each of `<key-sets>`, `<key-set>`, `<public-key>` and `<upgrade-key-set>`; each alone fails, and so does one in another namespace. The names of the elements are written out in the test. |
| `InstrumentedTestSuiteCheckTest` | The instrumented test suite check. A suite that lists every test class, in `src/androidTest` and `src/sharedTest`, passes. A module with no tests and no suite fails, and so does one whose suite lists nothing; a `@Test` in a comment does not count. A suite in `src/sharedTest`, tests without a suite, a test class the suite does not list, and a listed class without tests each fail. The source folders are an input with their full paths. |
| `EmojiLoaderRuleTest` | The manifest part of rule 3 of the APK rules check. A manifest that still starts the emoji font loader fails, also when its `<meta-data>` has a namespace prefix. One with no loader, or with another startup entry, passes. The loader's class name is written out in the test. |

The tests catch a weaker check. They fail when `allowBackup` true is
let through, when `WebView` is allowed, when `Runtime.exec` or
`dumpStack` is taken off its list, when rule 10 asks for only one
of the two permissions, and when the DAO rules check removes comments
before it reads quoted text.

The other checks (Room schemas, the rest of the DAO rules, the
graphics path, and APK rules 1 to 5) have no unit tests, except the
allow list of rule 2. Their sections say what each catches.

## Lint

1. Android Lint runs in `check`. Warnings are errors.
2. Lint findings are fixed, not hidden. These single places are
   suppressed, each with its reason next to it:
   - `MissingClass` on two parts that the apps' manifests change or
     remove: `androidx.startup.InitializationProvider` in every app, and
     the receiver of `androidx.profileinstaller` in every app but
     Catalog. Their classes come from libraries Compose uses only at run
     time, so lint cannot see them. They are in the APK. The manifest
     tests of the four data apps and of Sync check in the merged
     manifest that the receiver is gone.
   - `MissingPermission` on the one function that sets an exact alarm,
     `AlarmManagerScheduler.set` in `core/notify`. Lint 32.5.1 does not
     know the permission `USE_EXACT_ALARM`, which the module's manifest
     declares. It accepts only `SCHEDULE_EXACT_ALARM`, which ADR 0010
     rejected. The owner decided this
     ([ADR 0030](../adr/0030-how-core-notify-keeps-alarms.md), point
     10). `ManifestTest` and the emulator tests check the permission
     instead. After an update of the Android Gradle Plugin, the build is
     tried without it (prompt R5 in [PROMPTS.md](PROMPTS.md)).
   - `ExportedContentProvider` on `KeeperStatusProvider` in
     `core/security`'s manifest. Lint asks a content provider for a
     permission or for no export.
     [ADR 0041](../adr/0041-the-handover-between-apps.md) exports it with
     no permission: its own check of the caller is the gate, and its one
     answer is a public short name. The owner decided this.
     `ManifestTest` checks the provider's attributes, and that nothing
     else in that manifest is ignored.
   - `ExportedContentProvider` on `SyncCourierProvider` in Sync's
     manifest, for the same reason: every courier provider is exported
     with no permission, and its own check of the caller is the gate
     ([sync-protocol.md](../architecture/sync-protocol.md#no-permission-of-our-own)).
     The owner decided this. `SyncManifestTest` checks the provider's
     attributes, and that Sync's manifests ignore nothing else.
   - `ExportedContentProvider` on `CourierProvider` in
     `core/sync-client`'s manifest, the courier provider of every data
     app, for the same reason. The owner decided to declare it once
     there. `ManifestTest` of the module checks the provider's
     attributes, and that nothing else in that manifest is ignored.
3. Compose and Activity ask for Lifecycle 2.9. Its built-in lint checks no
   longer load in this version of lint ("Library lint checks reference
   invalid APIs"). A version constraint lifts Lifecycle to 2.11.0, whose
   checks work.
4. Three checks are turned off in every module: `GradleDependency`,
   `NewerVersionAvailable` and `AndroidGradlePluginVersion`.
   - Why: they look up the newest versions online while lint runs. Their
     result depends on the date and the network, not on the code, so the
     same commit could pass today and fail tomorrow. One of them, for
     example, asks `repo.gradle.org` for the newest Gradle release, which
     the cloud environment blocks but GitHub Actions does not.
   - Updates are handled by prompt R5 in [PROMPTS.md](PROMPTS.md) instead.
   - This is the owner's decision. It is not a precedent. Every other lint
     check stays on, and turning off another one needs the owner's
     decision too (hard rule 9).
   - The setting, with the same reason, is in `build-logic`,
     `AndroidCommon.kt`.

## Dependency verification

### How it works

1. Gradle checks every file it downloads, in every build, before it uses it.
2. A file signed with PGP must be signed by a key listed as trusted in
   `android/gradle/verification-metadata.xml`.
3. A file that is not signed must match the SHA-256 checksum listed there.
4. The public keys are committed in `android/gradle/verification-keyring.keys`.
   Key servers are turned off (`<key-servers enabled="false"/>`), so a
   normal build never contacts a key server.
5. A file that fails, or is not listed, stops the build.
6. CI fails if `verification-metadata.xml` stops checking metadata or
   signatures, turns key servers on, or if a `gradle.properties` file
   makes verification lenient or turns it off
   ([ci.md](ci.md#verification-settings)).

The decision is recorded in
[ADR 0020](../adr/0020-dependency-verification.md).

### Where trust comes from

- Each key and checksum was recorded from the first download of its
  file. Gradle fetched the public keys from `keys.openpgp.org` and
  `keyserver.ubuntu.com`. Nothing was checked by hand, apart from the
  two keys of the next two points. That is trust on first use.
- Room, KSP and what they need were added the same way. Gradle could
  not fetch one key, `3288B8BE8512D6C0CA185268C51E6CBC7FF46F0B` (Ron
  Shapiro, Google), from any key server. It signs one parent POM,
  `com.google.auto:auto-parent:7`. Claude fetched the key from
  `keyserver.ubuntu.com`, checked with `gpg` that it made the POM's
  signature, and added it to the keyring. Gradle then recorded the
  signature itself.
- Tink was added the same way. It needed one new key,
  `73976C9C39C1479B84E2641A5A68A2249128E2C6`, "Tink Developers (Signing
  key for Maven artifacts)". It is trusted for `tink-android` 1.24.0
  only. Claude checked with `gpg` that the key in the keyring made the
  signatures of the jar and of the POM. The four libraries Tink brings
  need no entry of their own: Gson and Error Prone are signed by keys
  trusted for their groups, the key of JSR-305 3.0.2 is trusted for
  exactly that version, and Google's key covers `androidx.annotation`.
  The file trusts another key for `tink` 1.7.0, an older artifact that
  the Android Gradle Plugin uses. That entry is separate from the one
  for `tink-android`.
- 60 keys are trusted. Google signs most AndroidX and AGP files, Room 3
  and `androidx.sqlite` included, so those are checked by signature.
- No key is trusted for a pattern of groups (`regex="true"`). A key that
  signs files in several groups is trusted for each of them by name. A
  pattern would also trust it for groups the build does not use. Under
  `com.google`, those include Play services and Firebase, which no app
  may use (hard rule 3 in CLAUDE.md). CI fails on any pattern
  ([ci.md](ci.md#trust-patterns)).
- 488 components are listed one by one.
  - In 46, files that are not signed are checked by checksum only:
    mostly older AndroidX releases, and parent POM files.
  - In 16, a file is checked by a key trusted for that one file.
  - In 441, 442 POM and Gradle module files have a checksum besides the
    key trusted for them. Gradle checks such a file by its signature in
    every build, but does not always find the `.asc` in its cache, and
    then asks the repository again. CI runners get no signature file now
    and then, and the job fails. The checksum covers that case. An
    offline build without the cached `.asc` of these files names every
    file that needs one (see
    [After a dependency change](#after-a-dependency-change), step 5).
- The keyring holds 68 keys.
- Gradle groups a trusted key by Maven group where it can. A new version in
  that group, signed by the same key, is then trusted without a new entry.
- When one key signs new files in several groups that start the same way,
  Gradle can write a pattern instead, such as `^com[.]google($|([.].*))`.
  It trusts the key for every group that starts that way. Step 6 below
  takes it out again.

### After a dependency change

Claude does this in the same pull request as the change to
`libs.versions.toml` (hard rule 5 in CLAUDE.md).

1. Delete the build folders: `build/` in `android/`, in `build-logic/`
   and in every module, and `android/.gradle/configuration-cache/`.
   Without it, tasks that are up to date do not resolve their files, and
   entries go missing. `./gradlew clean` is not enough: it does not clean
   `build-logic`, and it fails when a new Gradle plugin is not in the file
   yet.
2. Run
   `./gradlew --write-verification-metadata sha256,pgp --export-keys help check verifyRoborazziDebug assembleDebug assembleRelease assemblePreview`.
   It runs every task CI runs, so files that are only resolved while a task
   runs (lint, R8, the Robolectric image) are included. In this mode Gradle
   fetches missing keys, even with key servers turned off.
3. Check that `<key-servers enabled="false"/>` is still in the file.
4. Search the file for `ignored-key`. An ignored key means Gradle could not
   fetch it. Run step 2 again with `--refresh-keys`; Gradle remembers a
   failed key lookup for 24 hours. In the cloud environment, key lookups
   fail now and then.
   - If a key still fails, fetch it from `keyserver.ubuntu.com`, check with
     `gpg --verify` that it made the signature of the files it signs, and
     add it to `verification-keyring.keys`. Remove the `ignored-key` entry
     and the checksum entries Gradle wrote instead, then run step 2 for a
     task that resolves those files. Say in the pull request which key it
     was and how it was checked.
5. Read the diff of both files. Every new key and checksum must belong to
   the new dependency. Say in the pull request where it comes from.
   - For a signed POM or Gradle module file, Gradle writes only the key,
     no checksum. Then CI can fail when a runner gets no signature file
     (see [Where trust comes from](#where-trust-comes-from)). To find
     these files:
     1. Run the command of step 2 without `--write-verification-metadata`
        and `--export-keys`, and add `assembleDebugAndroidTest` of each
        module with instrumented tests, which the emulator jobs build.
        This puts every file that CI uses into the Gradle cache. If it
        fails on a file of the instrumented tests, run step 2 again with
        those tasks added.
     2. Delete the build folders again, as in step 1, and the cached
        signatures of POM and Gradle module files:
        `find ~/.gradle/caches/modules-2/files-2.1 \( -name '*.pom.asc' -o -name '*.module.asc' \) -delete`.
     3. Run the same tasks as in 1 again, with `--offline`.
     4. For each file that the report lists with **Checksums are
        missing**, check that its repository serves the same bytes as
        the Gradle cache (for Maven Central, Google's mirror too), and
        that its signature was made by the key trusted for it. Then add
        its SHA-256 next to the key, with the same `origin` and `reason`
        as the entries that are there.
     5. Repeat from 2 until the build passes.
6. Search the file for `regex="true"`. CI fails while one is there
   ([ci.md](ci.md#trust-patterns)). Replace each pattern:
   1. Take the pattern out of its key, and keep the key's other lines.
   2. Run the command of step 2 without `--write-verification-metadata`
      and `--export-keys`. A file that only the pattern covered fails
      with **Key isn't trusted**. The report names its group (see
      [When verification fails](#when-verification-fails)).
   3. Add `<trusting group="..."/>` under that key, for that group only.
   4. Run the command again, until it passes.
   5. If the key is left with no group, delete its line. Gradle trusts
      nothing for a key with no group, and CI refuses it
      ([ci.md](ci.md#trust-patterns)).
7. Gradle also writes `verification-keyring.gpg`. It is ignored by Git.
   Only the `.keys` file is committed.

Gradle adds entries but never removes them. To drop old ones, put back
the files from `main` (or delete them and add the `key-servers` line
back), then run steps 1 and 2. Starting both files again from `main`
keeps a pull request to only the entries its new dependencies need.

### When verification fails

The build stops with "Dependency verification failed" and the name of the
file. Never turn verification off or make it lenient (hard rule 9). Find
out why the file changed. If a dependency was meant to change, follow the
steps above.

The log names the file, but not the reason. Gradle writes the reason into
a report: `dependency-verification-report.html`, in a folder of its own
in `android/build/reports/dependency-verification/`. In CI, the jobs
"Check" and "Emulator" upload that folder when they fail:

1. Open the failed run and go to its **Summary**.
2. Under **Artifacts**, download **dependency-verification-report**. For
   an emulator job the name ends in `-android-<version>`.
3. Open the ZIP file, then the folder whose name starts with `at-`, then
   `dependency-verification-report.html`.

The report lists each file that failed, and what was wrong with it:

- **Incorrect checksum** or **Signature didn't match**. The file is not
  the one the verification file expects. Find out what changed. A job
  that passes when it runs again does not answer that.
- **Key isn't trusted** or **Public key couldn't be found**. The file is
  signed, but not by a key that the verification file trusts, or the key
  is not in the keyring.
- **Checksums are missing**. Nothing in the verification file covers the
  file. For a file that is checked by its signature, this means that
  Gradle had no signature file (`.asc`) for it. The report does not say
  why. Run the failed job again with **Re-run failed jobs**: the file
  must still pass the same check. If it fails the same way again, tell
  Claude in a session. For a POM or Gradle module file, the cure is a
  checksum next to its key
  ([After a dependency change](#after-a-dependency-change), step 5).

This holds for a single diagnostic command too, such as
`./gradlew dependencies` with `--dependency-verification=off` to see
where a version comes from. A Claude session asks the owner before it
runs one (owner's decision).

## Gradle wrapper

- Gradle 9.6.1, the bug-fix release of 9.6. AGP 9.5.1 needs at least
  Gradle 9.6.0.
- `distributionSha256Sum` pins the download. The value comes from Gradle's
  version list at `https://services.gradle.org/versions/all`, which is also
  what Gradle's own wrapper check uses. The download matches it.
- `gradle-wrapper.jar` was made by Gradle 9.6.1 itself, and matches the
  published checksum `497c8c2a…a194a9c7`.
- The cloud environment blocks `downloads.gradle.org`, where the
  `.sha256` files now live. The version list on `services.gradle.org` works.
- CI checks the jar, `distributionUrl` and `distributionSha256Sum` against
  that version list on every pull request
  ([ci.md](ci.md#job-gradle-wrapper)). Each line of
  `gradle-wrapper.properties` must have a plain form that Java's
  `Properties` reads the same way as the check, with each key once. Only
  the keys the wrapper task writes are allowed, and Gradle must stay in
  Gradle's own home folder (`GRADLE_USER_HOME`, `wrapper/dists`), which
  no `gradle.properties` file may move. No folder may be named like a `.jar`
  file, and no `.class` file may be committed. `android/gradlew` can
  still choose another Gradle; that is Open
  ([ci.md](ci.md#verification-settings)). The jar must be the one of the
  version named in `distributionUrl`. The wrapper task writes the jar of
  the Gradle that runs it, so after changing the version, run the wrapper
  task a second time.
- The same job checks which Java runs the build: JDK 21, from the runner,
  never from a download or a folder that the project names. A change of
  the JDK version changes that check in `ci.yml` too, which is
  owner-only.

## Reproducible builds

### What is set and why

1. **Everything is pinned.** Gradle with a checksum, every dependency
   version, the JDK version, the SDK platform and the build tools. The same
   source gives the same inputs.
2. **No version control info.** AGP puts the Git commit ID into release
   APKs by default. That would make the APK depend on the `.git` folder,
   not only on the source files. It is off for `release` and `preview`.
3. **No dependency info block.** AGP would add a list of dependencies to the
   APKs it signs, encrypted so that only Google Play can read it. Nobody
   else can check what is in it. It is off.
4. **Unsigned outputs.** Gradle does not sign `release` or `preview`, so
   the APK that is compared contains no signature.
5. **No caches for release builds.** The comparison runs with
   `--no-build-cache`. The release workflow uses no caches, and runs Gradle
   with `--no-build-cache` and `--no-configuration-cache`
   ([release.md](release.md)).

Gradle, AGP, R8 and the Kotlin compiler already write files in a fixed
order with fixed timestamps. Nothing else is needed.

### How it is checked

The release workflow checks it for every release. Its job "Rebuild and
compare" builds the release APK again on a new runner, in another
folder, in UTC+14 and with the mask `077`, and fails unless the APK and
the mapping file match ([release.md](release.md)).

No other check compares two builds. The `debug` and `preview` APKs are
not compared.

### What it does not cover

- Debug APKs are signed with the machine's own debug key. They only match
  when built on the same machine.
- Builds are compared on Linux only. CI also runs on Linux.

## APK rules check

Every time an APK is assembled, the task `check<Variant>ApkRules` reads it
and fails the build if:

1. it contains a native library (hard rule 2),
2. its manifest declares any permission, or requests one that is not on
   the app's allow list (hard rule 4). The list is per app, by module
   name, the same for every build type. The lists of Water, Reminders,
   Tasks, Calendar and Repairs hold the same five: the three permissions of
   `core/notify`, and the two of `core/security`, `USE_BIOMETRIC` and
   `HIDE_OVERLAY_WINDOWS`. The lists of Notes, Budget, Meals, Trades,
   Shelf, Drive and Photos hold the two of `core/security` only. Every
   other app's list is empty.
   Only the owner changes it ([permissions.md](../security/permissions.md)).
   The report of a build that passes names the allowed permissions,
3. its manifest still starts the emoji font loader (hard rule 3, see below),
4. one of its dex files names a class under `com.google.android.gms`, the
   package of Google Play services (hard rule 3), or it has no dex file
   at all,
5. one of its dex files names a class under
   `app.shkriuss.core.crypto.fixtures`, the test fixtures of
   `core/crypto` ([ADR 0029](../adr/0029-test-fixtures-for-the-keystore-stand-in.md),
   see below), or under `app.shkriuss.core.notify.fixtures`, the test
   fixtures of `core/notify` (owner's decision),
6. Android's own backup or device transfer is not off
   ([The backup rule](#the-backup-rule)),
7. in an APK that ships, its code, one of its compiled XML files, such
   as a layout, or a value of its resource table names a WebView class,
8. in an APK that ships, its code names a class loader that reads code,
9. in an APK that ships, its code calls `System.load`, `Runtime.load`,
   `Runtime.exec` or `ProcessBuilder.start`
   ([The WebView and code loading rules](#the-webview-and-code-loading-rules)),
10. its manifest has a screen of `core/security` and does not request
    both `USE_BIOMETRIC` and `HIDE_OVERLAY_WINDOWS`, on every Android
    version
    ([The security screens rule](#the-security-screens-rule)),
11. its manifest declares key sets for the app's updates: `<key-sets>`,
    `<key-set>`, `<public-key>` or `<upgrade-key-set>`
    ([The key sets rule](#the-key-sets-rule)),
12. its manifest asks for a shared user ID: `android:sharedUserId` or
    `android:sharedUserMaxSdkVersion`
    ([The shared user rule](#the-shared-user-rule)).

The rules that read the manifest find each element by its name in any
namespace. aapt2 keeps an element's name apart from its namespace, and
Android reads only the name, so `<x:uses-permission xmlns:x="...">`
requests a permission as `<uses-permission>` does.

An APK that ships is one of every build type but `debug`: `release` and
`preview` today. The failure message names the app and its application
ID, then each problem.

The report is written to `build/reports/apk-rules/`. A library can add any
of these without anyone noticing. The check makes sure someone does.

### The security screens rule

The owner asked for rule 10
([ADR 0033](../adr/0033-hide-overlay-windows-for-the-security-screens.md),
point 5).

1. A screen of `core/security` is an `<activity>` of the merged manifest
   whose name starts with `app.shkriuss.core.security.`. A new screen of
   the module counts by itself.
2. An app with such a screen must request both permissions with
   `<uses-permission>`. A permission that is declared, or requested
   through `<uses-permission-sdk-23>`, does not count. Rule 2 fails those
   anyway.
3. A request with `android:maxSdkVersion`, `android:minSdkVersion`,
   `android:requiredFeature` or `android:requiredNotFeature`, or with a
   `<required-feature>` or `<required-not-feature>` element inside, does
   not count either. With them, Android requests the permission only on
   some versions or phones, as the SDK's `attrs_manifest.xml` says. The
   screens would stop hiding other apps' windows on the others, and
   nothing else would notice.
4. One problem is reported for each missing or capped permission. It
   names the first screen, says how many more there are, and names
   ADR 0033.
5. An app with no such screen needs neither permission. Catalog's
   manifest removes the eight screens and both permissions, and passes.

Why: without `HIDE_OVERLAY_WINDOWS` a screen still starts, but hides no
other app's window. Without `USE_BIOMETRIC` the system prompt cannot
open. An app's manifest can remove a permission that a library brings,
and nothing else would notice.

What it catches: if Water's manifest removes one of the two
permissions, `:app:water:checkDebugApkRules` fails and names the
permission and ADR 0033. Its tests are in
[Tests of the build checks](#tests-of-the-build-checks).

### The key sets rule

The owner asked for rule 11.

1. With `<key-sets>` and `<upgrade-key-set>`, a manifest names the keys
   that Android accepts for the app's later updates. Once an app with
   such a manifest is installed, Android refuses an update signed with
   the suite key, and accepts one signed with a key the manifest names.
   That update keeps the app's data.
2. The release workflow checks the certificate it signs with. It does
   not read what the manifest asks for later updates. This rule does, on
   the merged manifest of every APK: release, preview and debug.
3. It fails on any of the four elements that aapt2 knows for this,
   `<key-sets>`, `<key-set>`, `<public-key>` and `<upgrade-key-set>`, in
   any namespace. One problem is reported for each kind.
4. The preview workflow also refuses `<key-sets>` and `<upgrade-key-set>`
   in a preview APK
   ([ci.md](ci.md#pr-preview)).

### The shared user rule

The owner asked for rule 12.

1. Apps signed with the same key that name the same
   `android:sharedUserId` run as one Linux user. They can read each
   other's files, and each has the permissions of all of them.
2. One key signs the whole suite. So a data app that shared a user with
   Sync would have the network, with no permission in its own manifest
   for rule 2 to find.
3. The rule fails on `android:sharedUserId` and on
   `android:sharedUserMaxSdkVersion`, whatever their value, on the
   merged manifest of every APK: release, preview and debug. One problem
   is reported for each.
4. It finds the two by their name in any namespace. aapt2 writes the same
   Android attribute for `http://schemas.android.com/apk/res/android` and
   for `http://schemas.android.com/apk/prv/res/android`.
5. The preview workflow also refuses a shared user ID in a preview APK
   ([ci.md](ci.md#job-sign-the-previews)).

### The Play services class rule

The owner asked for rule 4. Tink would use a security provider of Play
services if an app had one
([crypto-design.md](../security/crypto-design.md#no-play-services-provider)).
An app has one only if it holds Play services code.

1. A dex file names every class the APK holds, and every class its code
   refers to, by a descriptor such as `Lcom/google/android/gms/Foo;`. The
   rule searches the bytes of every dex file for
   `Lcom/google/android/gms/` and names each class it finds.
2. It does not search for the dotted form. AndroidX Activity holds the
   plain text `com.google.android.gms.provider.action.PICK_IMAGES`, the
   name of a system action. That is a string, not a class.
3. An APK with no dex file fails. So the rule never passes by reading
   nothing.

How it still finds a class after R8:

1. This build never renames. `-dontobfuscate` is set for `release` and
   `preview` ([R8](#r8)). A class that stays in the APK keeps its real
   name.
2. R8 can only rename a class that is inside the APK. A class the code
   only refers to always keeps its name.
3. One R8 rule keeps every class of that package as it is:
   `-keep class com.google.android.gms.** { *; }` in
   `build-logic/r8/app-rules.pro`. The owner asked for it. Without it R8
   can fold such a class into another one: the name is gone and the
   code stays. "What it catches" below shows this.
4. The same rule runs on the preview APK of every pull request, and on a
   debug APK whenever one is built. R8 never touches a debug APK. CI
   itself builds only `release` and `preview`.

Its limits:

- It depends on `-dontobfuscate` and on the R8 rule of point 3. Comments
  next to both lines in `build-logic/r8/app-rules.pro` say so. If
  renaming is ever turned on, the rule must read the classes before R8
  instead, as the [graphics-path check](#the-graphics-path-check) does.
  That needs `AndroidApplicationConventionPlugin.kt`, which is
  owner-only.
- Without the R8 rule, a Play services library that is added but never
  called would leave no class in a release APK, because R8 removes code
  that nothing uses. The R8 rule keeps its classes, so the release APK
  fails too. A Play services library in an app is always a mistake,
  called or not.

What it catches, shown with a temporary class
`com.google.android.gms.Probe` in Catalog, used by its activity:

1. `assembleDebug`, `assembleRelease` and `assemblePreview` each fail in
   their APK rules check and name the class and the dex file that holds
   it: `classes.dex` in the release and the preview APK, which R8 has
   shrunk.
2. That holds for a class that R8 leaves as it is, and for a class with
   one small function, which R8 would fold into the activity.
3. Without the R8 rule, the small class is found only in the debug APK.
   `assembleRelease` and `assemblePreview` **pass**: R8 folds the class
   into the activity, so no class of that package is named in the APK
   any more.
4. With the use removed and only the class left, `assembleRelease` still
   fails and names the class.
5. Without the probe, all three pass.
6. The release APK of Catalog is the same, byte for byte, with and
   without the R8 rule (SHA-256 compared). In an app with no Play
   services class the rule matches nothing.

CI runs `checkReleaseApkRules` by name for every app, and checks that its
report was written. So removing the check from the build, or turning it
off, fails CI ([ci.md](ci.md#job-check)).

### The test fixtures rule

The owner asked for rule 5. The test fixtures of `core/crypto` hold a
stand-in for the Android Keystore that keeps keys in memory
([Test fixtures](#test-fixtures)). It is for tests only and must never
be in an app.

1. The rule searches the bytes of every dex file for
   `Lapp/shkriuss/core/crypto/fixtures/` and names each class it finds,
   the same way as the Play services class rule.
2. One R8 rule goes with it, in `build-logic/r8/app-rules.pro`:
   `-keep class app.shkriuss.core.crypto.fixtures.** { *; }`. It makes
   sure such a class keeps its name in a `release` and a `preview` APK,
   so that the check can see it. Why it is needed is in "What it
   catches" below.
3. In an app with no fixtures, the R8 rule matches nothing. The release
   APK of Catalog is the same, byte for byte, with and without it
   (SHA-256 compared).
4. An app that only depends on the fixtures and never calls them fails
   too. The R8 rule keeps the classes, where R8 would have dropped them.
   A dependency on the fixtures outside tests is always a mistake.
5. The rule is for app APKs. It does not run for test APKs. The test APK
   of `core/crypto` holds the stand-in, because a test that runs on the
   JVM and on the emulator uses it. Only CI installs that APK, on an
   emulator. The owner decided to leave that as it is.

What it catches, shown with a temporary dependency of Catalog on the
fixtures, `implementation(testFixtures(project(":core:crypto")))`, and
one call to them in its activity:

1. Without the R8 rule, `assembleDebug` fails in its APK rules check
   and names `SoftwareHardwareKeys` and `SoftwareKeysApp`.
   `assembleRelease` and `assemblePreview` **pass**. R8 folds the two
   classes into other classes. No class of the fixtures package is
   named in the APK any more, but the code of the stand-in is in it:
   its own error messages are in the dex file.
2. With the R8 rule, `assembleDebug`, `assembleRelease` and
   `assemblePreview` each fail in their APK rules check and name the two
   classes, in the debug APK and in `classes.dex` of the release and the
   preview APK.
3. With the call removed and only the dependency left, `assembleRelease`
   still fails and names the two classes.
4. Without the probe, all three pass.

What point 1 shows is true for every rule that finds classes by name:
"never rename" is not enough. R8 can fold a class into another one, and
then the name of the first is gone. The Play services class rule reads
names the same way. So the owner decided that it gets an R8 rule of its
own ([The Play services class rule](#the-play-services-class-rule)).

The fixtures of `core/notify` have the same rule (owner's decision):
rule 5 also searches for `Lapp/shkriuss/core/notify/fixtures/`, and one
more R8 rule, `-keep class app.shkriuss.core.notify.fixtures.** { *; }`,
keeps their names. What it catches, shown with a temporary dependency of
Catalog on them, `implementation(testFixtures(project(":core:notify")))`,
and one call to `NotifyTestDevice` in its activity:

1. `assembleDebug` fails in its APK rules check and names
   `NotifyTestDevice`, `ShownNotification` and `SeenChannel`.
2. `assembleRelease` fails earlier, in R8: the fixtures name classes of
   Robolectric, which no app has ("Missing class
   org.robolectric.Shadows"). So a release cannot even be built with
   them. The R8 rule is there for the day that changes.

### The backup rule

Rule 6. [crypto-design.md](../security/crypto-design.md) asks every app
to turn Android's own backup and device transfer off ("Where keys are
stored", point 1). The owner asked for this check
([threat model](../security/threat-model.md#found-while-writing-this-page),
point 1). It reads what ships: the APK itself, not the source files.

What it reads, from each APK:

1. The compiled `AndroidManifest.xml`. In `<application>`:
   - `android:allowBackup` must be the literal `false`. If it is
     missing, the rule fails: Android's default is `true`. A value taken
     from a resource fails too. This attribute stops cloud backup only,
     not a transfer to a new device.
   - `android:backupAgent` must not be set.
   - `android:dataExtractionRules` must name an XML resource. Only these
     rules turn device transfer off.
2. `resources.arsc`, the resource table. It lists every copy of that
   resource, one for each configuration, such as `xml` and `xml-v35`,
   with the file's path in the APK. A release APK keeps its files under
   short names, such as `res/0E.xml`. The table says which is which.
3. Every copy of the rules file. Each must have:
   - the root `<data-extraction-rules>`,
   - exactly one `<cloud-backup>` and one `<device-transfer>`, and
     nothing else. So `<cross-platform-transfer>` fails. Since
     Android 16 QPR2, that section lets an app opt in to a transfer to
     another platform, such as an iPhone,
   - in each section, only `<exclude>`, with
     `<exclude domain="..." path="."/>` for each of the nine domains:
     `root`, `file`, `database`, `sharedpref`, `external`,
     `device_root`, `device_file`, `device_database` and
     `device_sharedpref`.

Why the APK and not the source folders: a library can bring its own copy
of the rules file for one configuration, for example `xml-v36`. The build
keeps it next to the app's copy, and Android 16 would use it. No source
folder of the app holds it. The APK holds every copy.

How it reads them: the APK holds the manifest and the rules as binary
XML, and the resource table in a binary format of its own.
`ApkResourceReader.kt` reads both. It follows AOSP's `ResourceTypes.h`
and needs no library. A file or a layout it cannot read fails the check
with a message, so the rule never passes by reading nothing.

It does not read `android:fullBackupContent`, which Android uses only on
Android 11 and older.

The rule runs on every APK, `debug` too. Catalog passes: its manifest and
`res/xml/data_extraction_rules.xml` turn everything off.

What it catches. Each of these changes to Catalog fails the check, which
names the app and the attribute or the file:

1. `android:allowBackup="true"`. The release and the debug check each
   say "android:allowBackup is true. It must be false".
2. `android:allowBackup` removed.
3. `android:dataExtractionRules` removed.
4. The `<exclude>` of the domain `external` removed from
   `<device-transfer>`.
5. A `<cross-platform-transfer platform="ios">` section added.
6. A second copy in `res/xml-v35/` with an `<include>`. The debug check
   names `res/xml-v35/data_extraction_rules.xml`. The release check
   names the short name of the same file in the release APK, such as
   `res/L6.xml`. Lint also refuses that file in a release build, so the
   release check shows it only when lint is left out.
7. `android:backupAgent` set.

The [tests of the build checks](#tests-of-the-build-checks) cover each
of these, and more, on every pull request.

### The WebView and code loading rules

Rules 7, 8 and 9. Hard rule 1 and
[ADR 0019](../adr/0019-no-webview-no-runtime-code-loading.md): no
WebView, no code loaded at run time. The owner asked for them
([threat model](../security/threat-model.md#found-while-writing-this-page),
point 2).

1. Rule 7, WebView: every class of `android.webkit`, of `androidx.webkit`
   (AndroidX WebKit) and of `org.mozilla.geckoview` (GeckoView, another
   web engine). Two classes of `android.webkit` are allowed, by the
   owner's decision: `MimeTypeMap` and `URLUtil`. They only
   turn text into text and need no WebView. `FileProvider` in
   `androidx.core` uses `MimeTypeMap`.
2. Rule 8, class loaders that read code from a file, from memory or from
   the network: `dalvik.system.DexClassLoader`, `PathClassLoader`,
   `InMemoryDexClassLoader`, `DelegateLastClassLoader`,
   `BaseDexClassLoader` and `DexFile`, and `java.net.URLClassLoader`,
   with their nested classes. A class that extends one of them names it
   as its superclass, so it is caught too.
3. Rule 9, calls that load native code from any path, or run a program:
   `System.load`, `Runtime.load`, `Runtime.exec` and
   `ProcessBuilder.start`. `loadLibrary` is not on the list, by the
   owner's decision. It loads only from the APK's own library
   folder, which rule 2 keeps empty. Compose's graphics-path library
   calls it (see "What today's APKs hold" below).

How rules 7 and 8 search: every dex file is searched for each name in
two forms.

- As a class the dex file names, such as `Landroid/webkit/WebView;`. This
  is the search of [the Play services class rule](#the-play-services-class-rule).
- As dotted text, such as `dalvik.system.DexClassLoader`. That is the
  form code uses to load a class by its name, with `Class.forName`. The
  byte before a match is not looked at, because in a dex file it is often
  the length of the string, which can be any letter. So a longer name
  that ends the same way also fails. That can fail a build that need not
  fail, but it never passes one that must.

All these classes belong to Android or Java and are never inside an APK.
R8 cannot rename them or fold them away, so no R8 rule is needed.

How rule 7 also reads compiled XML files: a layout can hold a WebView,
and Android's inflater makes the view from the name in the file. Then no
WebView class needs to be in a dex file.

1. Every file of the APK that starts as binary XML is read with
   `ApkResourceReader.kt`: the manifest, the layouts and every other
   compiled resource. It goes by the first bytes of a file, not by its
   folder, because a release APK gives resource files short names, such
   as `res/4j.xml`.
2. An element fails if its name is `WebView`, or names a class that rule
   7 refuses in a dex file, such as `android.webkit.WebView` or
   `org.mozilla.geckoview.GeckoView`. The inflater looks for a name
   without a dot in `android.widget`, `android.webkit`, `android.app` and
   `android.view`, and finds `WebView` only in `android.webkit`.
3. A `class` attribute fails with the same names. That is the
   `<view class="...">` form.
4. Any other attribute fails if its text names a class that rule 7
   refuses, such as `android:name` of a `<fragment>`. The search is the
   one for dotted text in a dex file.
5. An attribute can also name a class through a resource, such as
   `<fragment android:name="@string/name">` or a theme attribute. The
   compiled file then holds only a reference, and the name is a value in
   `resources.arsc`. So every string value of `resources.arsc`, in every
   configuration and in styles, fails if it names a class that rule 7
   refuses. That can fail a build that need not fail, but it never passes
   one that must.
6. A compiled XML file or a resource table that the reader cannot read
   fails the check.

How rule 9 searches: `DexMethodReferences.kt` reads the dex file's table
of method references. A method that code calls is always in that table,
so the table decides pass or fail. The reader reads nothing else. To name
the class that makes the call, it would have to read the instructions of
every method, so it leaves the caller out (owner's decision).
The failure message says how to find it: in a cloud session, run the
SDK's `dexdump -d` on that dex file and search for the method. A dex file
the reader cannot read, such as a newer format, fails the check.

Where they run: only on the APKs that ship, every build type but
`debug`, so `release` and `preview` today (owner's decision). R8 has
shrunk those APKs, so they hold only code an app can run. A `debug` APK
holds every class of every library, used or not.

What today's APKs hold. Catalog's three APKs, searched with the SDK's
`dexdump` and a search of the dex bytes, hold these:

| APK | WebView and class loaders | Calls that load or run code |
|---|---|---|
| release | None | `System.loadLibrary` in the static block of `androidx.graphics.path.PathIteratorPreApi34Impl` |
| preview | None | The same |
| debug | `android.webkit.WebView`, in `androidx.core.text.util.LinkifyCompat.findAddress` (`androidx.core`). `android.webkit.MimeTypeMap`, in `androidx.core.content.FileProvider`. | `System.loadLibrary` in the static block of `androidx.graphics.path.PathIteratorImpl` |

No APK calls `System.load`, `Runtime.load`, `Runtime.loadLibrary`,
`Runtime.exec` or `ProcessBuilder.start`. The graphics-path library is
left out of every APK, and the graphics-path check fails the build if any
code can reach it ([Native code from Compose](#native-code-from-compose)).

Limits:

- `Context.createPackageContext` with `CONTEXT_INCLUDE_CODE` gives code
  of another app. It is caught only if the code then names one of the
  class loaders.
- `ClassLoader.defineClass` cannot load code on Android. It throws there.
- A class name put together from pieces at run time is not text in the
  dex file.
- A file that is not compiled XML, such as a text file in `res/raw/` or
  in `assets/`, is not read. Android's inflater cannot make views from
  it. A name that code reads from such a file and then loads is the case
  above: it is not text in the dex file.

What they catch, shown with a temporary file in Catalog with one
function, called from its activity, that makes a `WebView`, makes a
`DexClassLoader`, loads `dalvik.system.InMemoryDexClassLoader` by its
name with `Class.forName`, and calls `Runtime.exec`:

1. The release and the preview check each fail and name all four: the
   class `android.webkit.WebView` (rule 7), the class
   `dalvik.system.DexClassLoader` (rule 8), the name
   `dalvik.system.InMemoryDexClassLoader` as text (rule 8), and a call to
   `java.lang.Runtime.exec` (rule 9).
2. The debug check passes, as decided.

What rule 7 catches in a layout, shown with a temporary layout in
Catalog that holds `<WebView>` and `<view class="android.webkit.WebView">`,
kept in the release APK with `tools:keep` and used by no code: the
release check fails and names both, in `res/1N.xml`, the short name of
the layout. A temporary layout with
`<fragment android:name="@string/probe_fragment">`, whose string is
`android.webkit.WebViewFragment`: the release check fails and names the
value in `resources.arsc`. The release APKs of Catalog and Water pass:
none of their compiled XML files and none of their resource values names
a WebView. Each form is also shown by the
[tests of the build checks](#tests-of-the-build-checks), on every pull
request.

## Native code from Compose

Compose UI depends on `androidx.graphics:graphics-path`. That library
ships a small JNI library, `libandroidx.graphics.path.so`. Hard rule 2
allows no native code outside Grammar.

### The decision

The owner decided to leave the JNI library out, with no second
exception. Reasons:

- The plan allows no C or C++.
- GrapheneOS turns memory tagging on by default only for user-installed
  apps without native libraries.

It is recorded in
[ADR 0011](../adr/0011-no-native-code-grammar-exception.md), point 4.

### What the build does

1. It leaves the library out of every APK (`packaging.jniLibs.excludes`).
2. The APK rules check fails the build if any `.so` file gets in.
3. The graphics-path check fails the build if any code could load the
   library. See below.

### Why leaving it out works, and the risk

Compose loads the library only when code walks through the segments of a
`Path`. That happens through `Path.iterator()`, `PathEasing`,
`PathHitTester`, and the helpers `computeDirection()`, `divide()`,
`reverse()` and `toSvg()`. In the Compose versions used now, no Compose
UI, Foundation, Material 3 or Animation code calls these itself, and no
module in this project does.

If any code did, the app would crash with `UnsatisfiedLinkError` on every
Android version. The library's loader runs all the same, although the
library would never be used: every supported version has Android's own
path iterator. The graphics-path check turns that crash into a build
failure.

### The graphics-path check

The task `check<Variant>GraphicsPathUse` reads every class the app runs:
the app's own classes, every module and every library. It runs before
every `assemble` task, and the `debug` one also runs in `check`.

1. A class fails the check if it refers to the package
   `androidx.graphics.path`, or to one of these:
   - `androidx.compose.ui.graphics.PathIterator`
   - `androidx.compose.ui.graphics.AndroidPathIterator`
   - `androidx.compose.ui.graphics.PathHitTester`
   - `androidx.compose.ui.graphics.PathGeometryKt` (`computeDirection()`,
     `divide()`, `reverse()`)
   - `androidx.compose.ui.graphics.PathSvgKt` (`toSvg()`, `addSvg()`)
   - `androidx.compose.animation.core.PathEasing`
2. Only the classes that define these may refer to them: the classes
   themselves, their nested classes, the package `androidx.graphics.path`,
   and five classes in Compose that belong to the same definitions:
   - `Path` and `Path$DefaultImpls`, which declare `Path.iterator()`.
   - `AndroidPathIterator_androidKt` and its `$WhenMappings`, from the same
     source file as `AndroidPathIterator`. They hold the `PathIterator(...)`
     factory.
   - `PathHitTesterKt`, from the same source file as `PathHitTester`. It
     holds the `PathHitTester(...)` factory.

   Code that calls one of those five still names `PathIterator` or
   `PathHitTester` in its own class file, because a JVM method reference
   carries its return type. So that code is still caught. The owner
   confirmed this list.
3. The failure message lists each class and what it refers to, and says to
   stop and ask the owner. Never add the library back, change the check, or
   work around it to make a build pass.

The report is written to `build/reports/graphics-path-use/`.

CI runs `checkReleaseGraphicsPathUse` by name for every app, and checks
that its report was written, as for the APK rules check
([ci.md](ci.md#job-check)).

What it catches:

1. A file in Catalog that walks through a `Path` and builds a
   `PathEasing` fails `assembleDebug`, which names both uses.
2. A file in `core/design` that builds a `PathHitTester` fails
   `assembleRelease`, which names it.

## Entries removed from library manifests

Libraries add entries to every app's manifest. Catalog's manifest removes
two:

1. **A permission from `androidx.core`**,
   `<app ID>.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`. `androidx.core`
   uses it only on Android 12 and older, below the minimum.
2. **The emoji font loader from `androidx.emoji2`**. At start-up it looks
   for a downloadable emoji font from a system font provider. On most
   phones that provider is Google Play services. Android has its own emoji
   font.

Every new app must remove the same two. The APK rules check fails until it
does. Water removes them too. It keeps the two permissions, the eight
screens and the status provider of `core/security`, which Catalog removes
([permissions.md](../security/permissions.md#water-appshkriusswater)).
Water also removes the receiver of `androidx.profileinstaller`, which is
exported to developer tools. Catalog still has it, until its next change
(owner's decision).

## Known messages in the build log

- "Warning: ... was tagged at AndroidManifest.xml to remove other
  declarations but no other declaration present". This comes from the
  manifest made for unit tests, where the two removed entries above do not
  exist. It is harmless.
- "Unable to strip the following libraries ... libandroidx.graphics.path.so".
  AGP prints this before the library is left out of the APK.

## Open

Nothing decides these yet:

1. **No APK rule checks `directBootAware`.** Nothing fails the build of
   an app whose merged manifest has a part with `directBootAware`, or
   the application with `defaultToDeviceProtectedStorage`. Such a part
   would run before the first unlock, outside the storage that the
   screen lock protects. Only `ManifestTest` in `core/notify` checks
   it, and only for that module's own receivers
   ([permissions.md](../security/permissions.md#receivers)).
2. **`./gradlew check` alone does not run the APK rules check.** The
   task `check<Variant>ApkRules` is not part of `check`
   ([Which check runs where](#which-check-runs-where)). CI runs it by
   name, and it runs before every `assemble` task. A `check` run on its
   own passes without it.
