plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.drive"
}

dependencies {
    // The app class builds DriveServices with the Clock and the IdSource of
    // core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, the name of the app in keys and backups
    // (DriveServices.APP_NAME). The app class makes its ShkCrypto with it,
    // and core/photos gets the keys of the files from that.
    implementation(project(":core:crypto"))
    implementation(libs.lifecycle.viewmodel)
    // The Compose runtime that the Compose compiler of this module needs, and
    // the Shk* components of the screens. It comes before core/photos, as in
    // the build files of the other features: with that one first, Gradle
    // reads the metadata of an old Compose UI before the Compose BOM settles
    // the version.
    implementation(project(":core:design"))
    // The encrypted streams of the files, their keys, the adding of picked
    // files and Save a copy (docs/architecture/large-files.md).
    implementation(project(":core:photos"))
    // The section "Damaged file" of Settings, the words of the damaged file
    // for the question in place of the screens, and the end of the old file
    // keys that were kept for one (deleteUnneededFileKeys).
    implementation(project(":core:security"))
    // SavedStateHandle, in which Android keeps the open folder and the open
    // file, BackHandler, and the starts of the two system screens for files.
    // The app has Activity Compose already.
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    // Real keys for the files, where no Android Keystore exists (ADR 0029).
    // Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
