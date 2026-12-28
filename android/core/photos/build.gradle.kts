plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.instrumented-test")
    id("shkriuss.android.test-fixtures")
}

android {
    namespace = "app.shkriuss.core.photos"
}

dependencies {
    // The photo view, and the starts of the camera, the photo picker and
    // "create document". core/design comes first, as in the build files of
    // the features: Gradle must not read the metadata of an old Compose UI,
    // which Activity Compose asks for, before the Compose BOM settles the
    // version.
    implementation(project(":core:design"))
    implementation(libs.activity.compose)
    // The keys and the encrypted streams of the files (FileCrypto,
    // ShkCrypto), and what the move of the file keys asks: DatabaseFile and
    // UndoTurns. An app that uses this module passes them in, so the module
    // shows them.
    api(project(":core:crypto"))
    api(project(":core:data"))
    // BackupDocuments.isFromAnotherApp, the check that a picked photo, or
    // the place of a copy, is a document of another app's provider.
    implementation(project(":core:backup"))

    testImplementation(project(":core:testing"))
    // Real keys for the unit tests, where no Android Keystore exists
    // (ADR 0029). Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))

    // The test fixtures, the images and the places of a copy that a test
    // gives an app, draw nothing. But the Compose compiler of the module
    // compiles them too, and it stops without the Compose runtime.
    testFixturesCompileOnly(platform(libs.compose.bom))
    testFixturesCompileOnly(libs.compose.ui)
}
