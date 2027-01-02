plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.instrumented-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.photos"
}

dependencies {
    // The app class builds PhotosServices with the Clock and the IdSource of
    // core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, the name of the app in keys and backups
    // (PhotosServices.APP_NAME). The app class makes its ShkCrypto with it,
    // and core/photos gets the keys of the photos from that.
    implementation(project(":core:crypto"))
    implementation(libs.lifecycle.viewmodel)
    // The Compose runtime that the Compose compiler of this module needs, and
    // the Shk* components of the screens. It comes before core/photos, as in
    // the build files of the other features: with that one first, Gradle
    // reads the metadata of an old Compose UI before the Compose BOM settles
    // the version.
    implementation(project(":core:design"))
    // The encrypted streams of the photos, their keys, the adding of picked
    // files and the trash (docs/architecture/large-files.md).
    implementation(project(":core:photos"))
    // The section "Damaged file" of Settings, the words of the damaged file
    // for the question in place of the screens, and the end of the old file
    // keys that were kept for one (deleteUnneededFileKeys).
    implementation(project(":core:security"))
    // SavedStateHandle, in which Android keeps the open album, BackHandler,
    // and the start of Android's file picker. The app has Activity Compose
    // already.
    implementation(libs.activity.compose)
    // The time that a camera wrote into a picture (ADR 0062). Only Photos
    // has it.
    implementation(libs.exifinterface)

    testImplementation(project(":core:testing"))
    // Real keys for the photos, where no Android Keystore exists (ADR 0029).
    // Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
