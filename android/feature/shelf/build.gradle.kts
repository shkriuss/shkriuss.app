plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.shelf"
}

dependencies {
    // The app class builds ShelfServices with the Clock and the IdSource of
    // core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, the name of the app in keys and backups
    // (ShelfServices.APP_NAME). The app class makes its ShkCrypto with it,
    // and core/photos gets the keys of the photos from that.
    implementation(project(":core:crypto"))
    // Backup and restore: the shared steps, dialogs and words, which Shelf
    // gives its records and photos, its wipe, the move of its photo keys and
    // its look at every photo (ShelfBackupContent, ShelfBackup).
    implementation(project(":core:backup"))
    implementation(libs.lifecycle.viewmodel)
    // The Compose runtime that the Compose compiler of this module needs, and
    // the Shk* components of the screens. It comes before core/photos and
    // core/sync-client, as in the build files of the other features: with
    // one of them first, Gradle reads the metadata of an old Compose UI
    // before the Compose BOM settles the version.
    implementation(project(":core:design"))
    // The photos: their encrypted streams and keys, the camera, the photo
    // picker and the stored photo (docs/apps/shelf/spec.md, "Photos").
    implementation(project(":core:photos"))
    // The sections "Security" and "Damaged file" of Settings, the words of
    // the damaged file for the question in place of the screens, and the end
    // of the old file keys that were kept for one (deleteUnneededFileKeys).
    implementation(project(":core:security"))
    // The seven sync_ tables of shelf.db, there from the first version
    // (ADR 0044).
    implementation(project(":core:sync-client"))
    // SavedStateHandle, in which Android keeps an open form and the open
    // place, and BackHandler, for Back from a search, Places and Settings.
    // The app has Activity Compose already.
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    // Real keys for the photos, where no Android Keystore exists (ADR 0029).
    // Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
