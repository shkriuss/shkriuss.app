plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.instrumented-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.meals"
}

dependencies {
    // The app class builds MealsServices with the Clock and the IdSource of
    // core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // The photos: FileCrypto makes and seals the key of each photo and
    // encrypts its stream, and KeySetup says when the file keys move to the
    // recovery key (docs/apps/meals/spec.md, "Photos"). Also AppName, the
    // name of the app in keys and backups (MealsServices.APP_NAME). The
    // app class makes its ShkCrypto with it. Cryptography only through
    // core/crypto (CLAUDE.md).
    implementation(project(":core:crypto"))
    // Backup and restore: Meals' records and photos in a backup
    // (MealsBackupContent), and Backups, which writes, checks and restores
    // the file the user picks. Also BackupDocuments.isFromAnotherApp, the
    // check that a picked photo, or the place of a copy, is a document of
    // another app's provider, which Meals' own pickers share.
    implementation(project(":core:backup"))
    implementation(libs.lifecycle.viewmodel)
    // The design system, for the screens, and the Compose runtime that the
    // Compose compiler of this module needs. It comes before
    // core/sync-client, as in the build files of the other features: with
    // core/sync-client first, Gradle reads the metadata of an old Compose UI
    // before the Compose BOM settles the version.
    implementation(project(":core:design"))
    // The recovery key and the app lock: Settings opens the screens of
    // core/security through SecurityScreens, and shows its dialog for the
    // moment the recovery key is first needed (ADR 0035). It comes after
    // core/design, as in the build files of the apps.
    implementation(project(":core:security"))
    // Sync: the seven sync_ tables of meals.db, there from the first
    // version (ADR 0044), Meals' records and photos for sync
    // (MealsSyncContent), and the section "Sync" of Settings, the same in
    // every app that syncs.
    implementation(project(":core:sync-client"))
    // SavedStateHandle, with which the form and History outlive a stop of
    // Meals in the background, and the launchers of the camera and the
    // pickers. In the catalog already, as in Notes.
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    // Real keys for the photos and the backup round trip, where no Android
    // Keystore exists (ADR 0029).
    // Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
