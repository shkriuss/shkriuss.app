plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
}

android {
    namespace = "app.shkriuss.core.backup"
}

// The Compose BOM, which the Compose plugin adds, is here only for this
// module's own code, tests and lint. An app gets it from its own plugin and
// from core/design. Many modules lead an app to this one, and Water, Notes and
// others name it before core/design. If it brought the BOM too, Gradle would
// take the BOM up again late, and until then read the metadata of older Compose
// libraries (ui 1.0.1, ui-text 1.10.0), which dependency verification does not
// know: the build of those apps would fail.
configurations.implementation {
    dependencies.removeIf { it.name == "compose-bom" }
}

dependencies {
    compileOnly(platform(libs.compose.bom))
    androidTestCompileOnly(platform(libs.compose.bom))

    // Backups shows BackupCrypto, AppName and KeyId of core/crypto, and
    // RecordFields and Clock of core/data, to the modules that use it.
    api(project(":core:crypto"))
    api(project(":core:data"))
    // The section "Backup" of an app's Settings and the dialogs of a
    // backup and a restore, the same in every app: the Shk* components.
    implementation(project(":core:design"))
    // The launchers for the system file picker. At run time core/design and
    // core/security bring it.
    compileOnly(libs.activity.compose)
    // The dialog for the moment the recovery key is first needed, and what
    // the user started with it (RecoveryKeyNeed), with which BackupViewModel
    // goes on once the key is there.
    implementation(project(":core:security"))
    implementation(libs.lifecycle.viewmodel)

    testImplementation(project(":core:testing"))
    // Real keys for the unit tests, where no Android Keystore exists
    // (ADR 0029). Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
    // The activity that the tests of the dialogs show them in.
    testImplementation(libs.activity.compose)
}
