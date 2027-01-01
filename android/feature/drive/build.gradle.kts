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
    // No ViewModel is here yet: they come with the screens. Without this line
    // Gradle reads the metadata of an old Lifecycle, which the verification
    // file does not list, before it settles on the version of the catalog.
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
    // The check that a picked file is a document of another app
    // (BackupDocuments.isFromAnotherApp).
    implementation(project(":core:backup"))
    // The old file keys that were kept for a damaged database go at a start
    // (deleteUnneededFileKeys).
    implementation(project(":core:security"))

    testImplementation(project(":core:testing"))
    // Real keys for the files, where no Android Keystore exists (ADR 0029).
    // Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
