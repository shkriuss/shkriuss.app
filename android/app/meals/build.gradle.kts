plugins {
    id("shkriuss.android.application")
    id("shkriuss.android.compose")
    id("shkriuss.android.screenshot-test")
}

android {
    namespace = "app.shkriuss.meals"

    defaultConfig {
        applicationId = "app.shkriuss.meals"
        // Follows from versionName by the rule in ADR 0021. CI checks it.
        versionCode = 10001900
        versionName = "1.0.1"
    }
}

dependencies {
    // core/design comes before feature/meals, as in Water's build file:
    // with the feature first, Gradle reads the metadata of an old Compose UI
    // before the Compose BOM settles the version.
    implementation(project(":core:design"))
    implementation(project(":feature:meals"))
    // The app lock: SecurityHost, AppLockWatcher and AppLockGate. The
    // module adds two permissions, eight screens and a status provider.
    // Only the handover screen and the status provider are exported, and
    // each checks the calling app first (ADR 0041,
    // docs/security/permissions.md).
    implementation(project(":core:security"))
    // The camera provider, which the manifest declares: the app class is a
    // CameraHost.
    implementation(project(":core:photos"))
    // Sync: the app class is a CourierHost. The module adds the courier
    // provider, exported, which answers only the Sync app, and <queries>
    // for the Sync app's courier (docs/security/permissions.md).
    implementation(project(":core:sync-client"))
    implementation(libs.activity.compose)

    // The check that every screen of the app is behind the app lock
    // (docs/architecture/security-screens.md, "Every screen is behind the
    // gate"), and its app classes, which need real keys on the stand-in
    // for the Keystore (ADR 0029). Test fixtures are never part of an app.
    testImplementation(project(":core:testing"))
    testImplementation(testFixtures(project(":core:crypto")))
    // The words of the backup dialogs, which the tests tap and look for.
    // And backups that Meals does not take, written as another app, other
    // recovery words or a newer version would write them, for the
    // screenshots of the answers. A module of this project, not a library.
    testImplementation(project(":core:backup"))
}
