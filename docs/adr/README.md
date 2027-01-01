# Architecture decision records

One short file per decision that is costly to reverse. Files are numbered,
starting at 0001. Each one says what was decided, why, what was rejected and
what follows from it.

To write a new record, follow [template.md](template.md). Why the project
keeps these records is in
[0001](0001-record-architecture-decisions.md).

Records 0001 to 0018 come from section 18 of the [plan](../plan/PLAN.md),
with reasons and details the owner added in review. Record 0019 covers hard
rule 1 in [CLAUDE.md](../../CLAUDE.md). Record 0020 covers the dependency
verification asked for in section 17 of the plan and in Phase 0, step 3.
Record 0021 covers version codes, from the owner's review of the release
workflow in Phase 0, step 6. Records 0022 and 0023 cover the hub site, from
the owner's prompt for Phase 0, step 7. Record 0024 covers the adaptive
layouts of the design system, from the owner's decisions on pull request
16; it replaces part of 0003. Record 0025 adds secure app spawning to the
GrapheneOS checklist of 0002, from the owner's decision on pull request
19. Records 0026 and 0027 come from Phase 1, step 3: Room's build tools,
which the owner asked for, and how the record fields of 0004 are stored
and stamped, with the change number from the owner's decisions on pull
request 21. Records 0006 and 0007 were completed in Phase 1, step 4, with
the owner's decisions of 2026-11-12. Their detail is in
[crypto-design.md](../security/crypto-design.md). Record 0028 comes from
Phase 1, step 4, session C, with the owner's decisions on pull request
24. Record 0008 was completed in Phase 1, step 5, with the owner's
decisions of 2026-11-12. Its detail is in
[backup-format.md](../architecture/backup-format.md). Record 0029 comes
from the same step: how the tests of other modules get real keys, with
the owner's decisions of 2026-11-12. Record 0030 comes from Phase 1, step 6:
how `core/notify` keeps alarms and what it adds to an app. Claude
proposed it in pull request 26, and the owner accepted it in the review
of that pull request. Record 0031 comes from Phase 1, step 7, session A:
the permission for Android's system prompt, with the owner's decisions of
2026-11-13. Claude proposed it in pull request 28, and the owner accepted
it in the review of that pull request. Record 0032 comes from Phase 1,
step 7, session B: where the settings of the app lock are kept, with the
owner's decision of 2026-11-13. Claude proposed it in pull request 29, and
the owner accepted it in the review of that pull request. Record 0033
comes from Phase 1, step 1.10: hiding other apps' windows over the
security screens, with the owner's decisions of 2026-11-13. Claude
proposed it in pull request 35, and the owner accepted it after the
TalkBack check on that pull request passed. Records 0034, 0035 and 0036
come from Phase 2, step 2.1, the specification of Water
([spec.md](../apps/water/spec.md)): buttons on notifications, the
recovery key when it is first needed, and an app's settings as records.
The owner decided the core of 0034 and 0035 in that session. Claude
proposed the details and 0036 in pull request 36, and the owner accepted
all three in the review of that pull request, on 2026-11-13. 0036
supersedes point 4 of 0004. Records 0037 and 0038 come from Phase 2,
step 2.7, the rehearsal of restoring and rotating the signing key: how a
rotation works, and what to do if the key is stolen. 0037 supersedes
point 7 of 0013. The owner decided the place of the rehearsal, where the
lineage is kept and the answer to a stolen key in that session, on
2026-11-14. Claude proposed the rest. The owner accepted both on
2026-11-14, after parts A and B of the rehearsal passed. Record 0039 says
that no release waits for a manual checklist. It supersedes point 4 of
0002, all of 0025, and the sentence of 0011 on the GrapheneOS checklist.
Record 0040 raises the minimum to Android 15, from the owner's decision
of 2026-11-16. It supersedes point 2 of 0002, the sentence of point 3 of
0006 on Android 13 and 14, and the required emulator checks of 0028.
Record 0041 comes from the step "3.0 Handover": how a keeper app sets up
a second app with its own derived keys. Claude proposed it, and the owner
answered its four questions on 2026-11-21, decided on a review that the
suite defines no permission for it, and agreed to it the same day. It
decides point 12 of 0007 in detail and supersedes its
"signature-protected", decides the fourth choice that point 3 of 0035
left open, and the open point of 0037 on the handover.
Record 0042 comes from the specification of Notes
([spec.md](../apps/notes/spec.md)): wiping the content of a deleted
record. The owner decided on 2026-11-24 that the text and the files of
a deleted note are wiped when its Undo ends. Claude proposed the
details in pull request 109, and the owner accepted them in the review
of that pull request, on 2026-11-24.
Records 0005 and 0009 were completed in Phase 5, step 1, the design of
the sync protocol, with the owner's decisions of 2026-11-26. Their
detail is in [sync-protocol.md](../architecture/sync-protocol.md). 0005
now says how the courier interface is protected, with no permission of
the suite's own, as 0041 found for the handover. 0009 supersedes "never
Sync" in points 1 and 7 of 0041.
Record 0043 comes from Phase 5, step 2, the build of the sync server:
its tools, its tests and its deploy. The owner made its choices and
asked for its workflow on 2026-11-27. Claude proposed the details
in the pull request of that step.

How a record may be edited or replaced is in point 7 of
[0001](0001-record-architecture-decisions.md).

| No. | Decision | Status |
|---|---|---|
| 0001 | [Record architecture decisions](0001-record-architecture-decisions.md) | Accepted |
| 0002 | [GrapheneOS first, minimum Android 13](0002-grapheneos-first-minimum-android-13.md) | Accepted; point 4 extended by 0025, then superseded by 0039; point 2 superseded by 0040 |
| 0003 | [Kotlin, Compose, Material 3, Navigation 3](0003-kotlin-compose-material-3-navigation-3.md) | Accepted; the adaptive libraries superseded by 0024, AndroidX Biometric by 0031, WorkManager by 0045; Navigation 3 not used by Water (step 2.3) |
| 0004 | [Room on system SQLite, no SQLCipher](0004-room-on-system-sqlite-no-sqlcipher.md) | Accepted; detail in 0026 and 0027; point 4 superseded by 0036 |
| 0005 | [No network permission in data apps, separate Sync app](0005-no-network-permission-in-data-apps.md) | Accepted; detail in sync-protocol.md; WorkManager in point 14 superseded by 0045 |
| 0006 | [Tink and the key hierarchy](0006-tink-and-key-hierarchy.md) | Accepted; detail in crypto-design.md; its sentence on Android 13 and 14 superseded by 0040 |
| 0007 | [Recovery key instead of passwords](0007-recovery-key-instead-of-passwords.md) | Accepted; detail in crypto-design.md; "signature-protected" in point 12 superseded by 0041 |
| 0008 | [Backup file format](0008-backup-file-format.md) | Accepted; detail in backup-format.md; point 18 narrowed by 0047: one kind of deleted Tasks record left out |
| 0009 | [Sync protocol and server](0009-sync-protocol-and-server.md) | Accepted; detail in sync-protocol.md; point 25 narrowed by 0047: one kind of deleted Tasks record not sent |
| 0010 | [Exact alarms and reminder storage](0010-exact-alarms-and-reminder-storage.md) | Accepted |
| 0011 | [No native code, Grammar exception](0011-no-native-code-grammar-exception.md) | Accepted; its sentence on the GrapheneOS checklist superseded by 0039; "no language model" in point 2 narrowed by 0058 |
| 0012 | [No DI framework](0012-no-di-framework.md) | Accepted |
| 0013 | [Signing key custody and rotation](0013-signing-key-custody-and-rotation.md) | Accepted; point 7 superseded by 0037; its "signature-level permission" read as in 0005 |
| 0014 | [Release flow and reproducible builds](0014-release-flow-and-reproducible-builds.md) | Accepted |
| 0015 | [Distribution channels](0015-distribution-channels.md) | Accepted |
| 0016 | [No developer registration with Google for now](0016-no-google-developer-registration-for-now.md) | Accepted |
| 0017 | [Design system tokens](0017-design-system-tokens.md) | Accepted; the colours of marks added by 0060 |
| 0018 | [Licences](0018-licences.md) | Accepted |
| 0019 | [No WebView, no runtime code loading](0019-no-webview-no-runtime-code-loading.md) | Accepted |
| 0020 | [Dependency verification](0020-dependency-verification.md) | Accepted |
| 0021 | [Version names and version codes](0021-version-names-and-version-codes.md) | Accepted |
| 0022 | [Hub site generator](0022-hub-site-generator.md) | Accepted |
| 0023 | [Hub site hosting and deploy](0023-hub-site-hosting-and-deploy.md) | Accepted |
| 0024 | [Own adaptive layouts, no Material 3 adaptive libraries](0024-own-adaptive-layouts.md) | Accepted |
| 0025 | [Secure app spawning in the GrapheneOS checklist](0025-secure-app-spawning-in-grapheneos-checklist.md) | Superseded by 0039 |
| 0026 | [Room's build tools and committed schemas](0026-room-build-tools.md) | Accepted |
| 0027 | [How the record fields are stored and stamped](0027-record-fields-and-stamping.md) | Accepted; exceptions to point 5 in 0049 and 0050 |
| 0028 | [Instrumented tests: own runner, emulator started by shell steps](0028-instrumented-tests-own-runner-and-shell-steps.md) | Accepted; its required emulator checks superseded by 0040 |
| 0029 | [Test fixtures for the Keystore stand-in](0029-test-fixtures-for-the-keystore-stand-in.md) | Accepted |
| 0030 | [How core/notify keeps alarms, and what it adds to an app](0030-how-core-notify-keeps-alarms.md) | Accepted; point 7 extended by 0034; the minimum in point 9 superseded by 0040 |
| 0031 | [The permission USE_BIOMETRIC for the system prompt](0031-use-biometric-for-the-system-prompt.md) | Accepted |
| 0032 | [The settings of the app lock in Android's preferences file](0032-app-lock-settings-in-android-preferences.md) | Accepted; point 4 decided by 0036 |
| 0033 | [The permission HIDE_OVERLAY_WINDOWS for the security screens](0033-hide-overlay-windows-for-the-security-screens.md) | Accepted |
| 0034 | [Buttons on notifications](0034-notification-buttons.md) | Accepted |
| 0035 | [The recovery key comes when it is first needed](0035-recovery-key-when-first-needed.md) | Accepted; point 3 extended by 0041; not for Grammar (0058) |
| 0036 | [An app's settings are records](0036-app-settings-as-records.md) | Accepted |
| 0037 | [Signing key rotation](0037-signing-key-rotation.md) | Accepted |
| 0038 | [A stolen signing key](0038-a-stolen-signing-key.md) | Accepted |
| 0039 | [No manual checklist for a release](0039-no-manual-checklist-for-a-release.md) | Accepted; point 4 decided for Grammar by 0058 |
| 0040 | [Minimum Android 15](0040-minimum-android-15.md) | Accepted |
| 0041 | [The handover between apps](0041-the-handover-between-apps.md) | Accepted; "never Sync" in points 1 and 7 superseded by 0009 |
| 0042 | [Wiping the content of deleted records](0042-wiping-the-content-of-deleted-records.md) | Accepted |
| 0043 | [The sync server's tools, tests and deploy](0043-backend-tools-tests-and-deploy.md) | Accepted |
| 0044 | [Sync's own tables in each data app](0044-sync-tables-in-each-data-app.md) | Accepted |
| 0045 | [The Sync app runs through JobScheduler](0045-sync-runs-through-jobscheduler.md) | Accepted |
| 0046 | [A file of a deleted note goes with the note's time](0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md) | Accepted |
| 0047 | [Tasks leaves out a deleted record with another kind of ID](0047-tasks-leaves-out-a-deleted-record-with-another-kind-of-id.md) | Accepted |
| 0048 | [Money as whole minor units](0048-money-as-whole-minor-units.md) | Accepted |
| 0049 | [The repair of record times outside the limits](0049-repair-of-record-times-outside-the-limits.md) | Accepted |
| 0050 | [A file that cannot be sent gives way to its deletion](0050-a-file-that-cannot-be-sent-gives-way-to-its-deletion.md) | Accepted |
| 0051 | [A damaged database is kept](0051-a-damaged-database-is-kept.md) | Accepted |
| 0052 | [Prices and quantities as whole hundred-millionths](0052-prices-and-quantities-as-hundred-millionths.md) | Accepted |
| 0053 | [The old file keys stay with a damaged database](0053-the-old-file-keys-stay-with-a-damaged-database.md) | Accepted |
| 0054 | [Repeated app code moves into core](0054-repeated-app-code-moves-into-core.md) | Accepted |
| 0055 | [Events keep their clock time and time zone](0055-events-keep-their-clock-time-and-time-zone.md) | Accepted |
| 0056 | [Large files and their thumbnails](0056-large-files-and-their-thumbnails.md) | Accepted; one exception to point 6 in 0057 |
| 0057 | [What Photos keeps of a photo, and where](0057-what-photos-keeps-of-a-photo.md) | Accepted |
| 0058 | [Grammar runs Harper in a sealed process and holds no key](0058-grammar-runs-harper-sealed-and-holds-no-key.md) | Accepted |
| 0059 | [How Grammar's engine is built](0059-how-grammars-engine-is-built.md) | Accepted |
| 0060 | [Eight colours for marks](0060-eight-colours-for-marks.md) | Accepted |
| 0061 | [Texts that SQLite stored in another form](0061-texts-that-sqlite-stored-in-another-form.md) | Accepted |
| 0062 | [AndroidX ExifInterface reads the time in a picture](0062-androidx-exifinterface-reads-the-time-in-a-picture.md) | Accepted |
