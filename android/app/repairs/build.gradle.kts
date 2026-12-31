plugins {
    id("shkriuss.android.application")
    id("shkriuss.android.compose")
    id("shkriuss.android.screenshot-test")
}

android {
    namespace = "app.shkriuss.repairs"

    defaultConfig {
        applicationId = "app.shkriuss.repairs"
        // Not released yet. Follows from versionName by the rule in ADR 0021. CI checks it.
        versionCode = 10000101
        versionName = "1.0.0-alpha.1"
    }
}

dependencies {
    // core/design comes before feature/repairs, as in Water's build file:
    // with the feature first, Gradle reads the metadata of an old Compose UI
    // before the Compose BOM settles the version.
    implementation(project(":core:design"))
    implementation(project(":feature:repairs"))
    // The app lock: SecurityHost, AppLockWatcher and DataAppGate. The
    // module adds two permissions, eight screens and a status provider.
    // Only the handover screen and the status provider are exported, and
    // each checks the calling app first (ADR 0041,
    // docs/security/permissions.md).
    implementation(project(":core:security"))
    // Notify, which the app class makes. The module adds three permissions
    // and three receivers, none of them exported
    // (docs/security/permissions.md).
    implementation(project(":core:notify"))
    // The camera provider, which the manifest declares: the app class is a
    // CameraHost.
    implementation(project(":core:photos"))
    implementation(libs.activity.compose)

    // The check that every screen of the app is behind the app lock
    // (docs/architecture/security-screens.md, "Every screen is behind the
    // gate"), and its app classes, which need real keys on the stand-in
    // for the Keystore (ADR 0029). Test fixtures are never part of an app.
    testImplementation(project(":core:testing"))
    testImplementation(testFixtures(project(":core:crypto")))
    testImplementation(testFixtures(project(":core:notify")))
    // The words of the backup dialogs, which the tests tap and look for,
    // and backups as another phone would write them. A module of this
    // project, not a library.
    testImplementation(project(":core:backup"))
}
