plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.calendar"
}

dependencies {
    // The app class builds CalendarServices with the Clock and the IdSource
    // of core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, the name of the app in keys and backups
    // (CalendarServices.APP_NAME). The app class makes its ShkCrypto with it.
    implementation(project(":core:crypto"))
    // Backup and restore: the shared steps, dialogs and words, which
    // Calendar gives its records and its wipe (CalendarBackupContent,
    // CalendarBackup).
    implementation(project(":core:backup"))
    implementation(libs.lifecycle.viewmodel)
    // The screens: the Shk* components. It comes before core/sync-client,
    // as in the build files of the other features: with core/sync-client
    // first, Gradle reads the metadata of an old Compose UI before the
    // Compose BOM settles the version.
    implementation(project(":core:design"))
    // The sections "Security" and "Damaged file" of Settings, and the words
    // of the damaged file for the question in place of the screens. It
    // comes after core/design, as in the build files of the apps.
    implementation(project(":core:security"))
    // Sync: the seven sync_ tables of calendar.db, there from the first
    // version (ADR 0044), Calendar's records for sync
    // (CalendarSyncContent), and the section "Sync" of Settings, the same
    // in every app that syncs.
    implementation(project(":core:sync-client"))
    // The alarms and the notifications of the events.
    implementation(project(":core:notify"))
    // BackHandler, which the app has already. No navigation library: Calendar
    // has three destinations, a sheet and a form (ADR 0003, point 2).
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    testImplementation(testFixtures(project(":core:notify")))
    // Real keys, where no Android Keystore exists (ADR 0029). Test fixtures
    // are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
