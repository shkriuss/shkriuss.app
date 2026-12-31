plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.repairs"
}

dependencies {
    // RepairsServices takes the Clock and the IdSource of core/data, and
    // the app class passes them, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, for keys and backups (RepairsServices.APP_NAME), and the
    // ShkCrypto whose file keys seal the key of each photo.
    implementation(project(":core:crypto"))
    implementation(libs.lifecycle.viewmodel)
    // The Compose runtime that the Compose compiler of this module needs, and
    // the Shk* components of the screens. As in the other features, it stands
    // before every core module that brings Compose itself: with one of them
    // first, Gradle reads the metadata of an old Compose UI before the
    // Compose BOM settles the version. It is api, as in Budget, because
    // core/money is.
    api(project(":core:design"))
    // The cost of an entry: the table of currencies, what is typed, and the
    // currency dialog (docs/apps/repairs/spec.md, "Money"). What an entry
    // holds names a Money, so the module shows core/money to the app.
    api(project(":core:money"))
    // Backup and restore: the shared steps, dialogs and words, which Repairs
    // gives its records, its photos and its wipe (RepairsBackupContent,
    // RepairsBackup).
    implementation(project(":core:backup"))
    // The reminders of the next ones: alarms and notifications
    // (docs/apps/repairs/spec.md, "When it reminds").
    implementation(project(":core:notify"))
    // The photos: their encrypted streams and keys, the camera, the photo
    // picker and the stored photo (docs/apps/repairs/spec.md, "Photos").
    implementation(project(":core:photos"))
    // The sections "Security" and "Damaged file" of Settings, and the words
    // of the damaged file for the question in place of the screens. And
    // deleteUnneededFileKeys: the file keys that were kept for a damaged
    // database go at a start.
    implementation(project(":core:security"))
    // The seven sync_ tables of repairs.db, there from the first version
    // (ADR 0044).
    implementation(project(":core:sync-client"))
    // SavedStateHandle, in which Android keeps an open form and the open
    // thing, BackHandler, for Back from Next and Settings to Things, and the
    // launchers of the camera, the pickers and Android's question.
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    // Real keys for the photos, where no Android Keystore exists (ADR 0029).
    // Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
    // Android's alarms and notifications, as a test sees and moves them.
    testImplementation(testFixtures(project(":core:notify")))
}
