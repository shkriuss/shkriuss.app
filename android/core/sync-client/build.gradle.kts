plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.instrumented-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.core.sync"
}

dependencies {
    // The sealed record holds a backup's record entry, so SyncContent shows
    // BackupRecord of core/backup, and with it KeyId and RecordSealer of
    // core/crypto and RoomDatabase, RecordFields and Clock of core/data.
    api(project(":core:backup"))
    // The section "Sync" of a data app's Settings, the same in every app that syncs (SyncSectionContent): the Shk*
    // components, and its ViewModel. core/design comes before core/security, as in the build files of the apps:
    // Gradle must not read the metadata of an old Compose UI, which Activity Compose asks for, before the Compose BOM
    // settles the version.
    implementation(project(":core:design"))
    implementation(libs.lifecycle.viewmodel)
    // The check of the Sync app, the one rule of the suite for who may call a courier provider and be called
    // (docs/architecture/sync-protocol.md, "No permission of our own"), which the handover uses too; and the first-need
    // dialog for sync.
    implementation(project(":core:security"))

    // The test database, with record tables of a made-up app and the sync tables.
    kspTest(libs.room.compiler)
    testImplementation(project(":core:testing"))
    // Real keys for the unit tests, where no Android Keystore exists
    // (ADR 0029). Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
