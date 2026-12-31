plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.unit-test")
}

android {
    namespace = "app.shkriuss.core.testing"
}

dependencies {
    // Shared test helpers. Modules use this only in their tests.
    api(project(":core:data"))
    api(libs.junit)
    api(libs.room.runtime)
    implementation(libs.room.testing)
    implementation(libs.sqlite.framework)
    // The ViewModels that a test stops at its end (StartedModels). Compile
    // only: a module that tests ViewModels has them already.
    compileOnly(libs.lifecycle.viewmodel)

    // The check that every screen of an app is behind the app lock
    // (AppLockCheck). Compile only: the app's own unit tests bring these at
    // run time, so the tests on an emulator that use this module get none
    // of them (docs/development/build.md, "Shared test helpers").
    // Activity Compose comes before the Compose test library on purpose:
    // then the newer AndroidX versions are chosen first, and Gradle never
    // reads the metadata of the old ones that androidx.test:core 1.5.0 asks
    // for, which dependency verification does not know.
    compileOnly(project(":core:security"))
    compileOnly(testFixtures(project(":core:crypto")))
    compileOnly(platform(libs.compose.bom))
    compileOnly(libs.activity.compose)
    compileOnly(libs.compose.ui.test.junit4)
    constraints {
        // As the Compose convention plugin does for tests: the Espresso the
        // Compose test library asks for is 3.5, and lint would read its old
        // metadata, which dependency verification does not know.
        compileOnly(libs.espresso.core)
    }
    // The four screenshot configurations set up Robolectric's screen
    // (ScreenshotConfig), and the file picker of the tests reads what a
    // screen opened (FilePicker). Compile only, for the same reason: every
    // module's unit tests have it already.
    compileOnly(libs.robolectric)
    // A backup of another writer (OtherBackups) and a Sync app that a test
    // controls (FakeSyncApp). Compile only, for the same reason: a module
    // that tests its backup or its sync has these already.
    compileOnly(project(":core:backup"))
    compileOnly(project(":core:sync-client"))
    // The photos and the place of a copy that a test gives an app
    // (TestSource, TestTarget). Compile only, for the same reason: a module
    // that tests its photos has them already.
    compileOnly(project(":core:photos"))
    // An app's list of third-party parts (LicencesCheck). Compile only, for
    // the same reason: a module that has such a list has the screen already.
    compileOnly(project(":core:design"))
}
