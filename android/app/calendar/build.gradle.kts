plugins {
    id("shkriuss.android.application")
    id("shkriuss.android.compose")
    id("shkriuss.android.screenshot-test")
}

android {
    namespace = "app.shkriuss.calendar"

    defaultConfig {
        applicationId = "app.shkriuss.calendar"
        // Not released yet. Follows from versionName by the rule in ADR 0021. CI checks it.
        versionCode = 10000101
        versionName = "1.0.0-alpha.1"
    }
}

dependencies {
    // core/design comes before feature/calendar, as in Water's build file:
    // with the feature first, Gradle reads the metadata of an old Compose UI
    // before the Compose BOM settles the version.
    implementation(project(":core:design"))
    implementation(project(":feature:calendar"))
    // The app lock: SecurityHost, AppLockWatcher and AppLockGate. The
    // module adds two permissions, eight screens and a status provider.
    // Only the handover screen and the status provider are exported, and
    // each checks the calling app first (ADR 0041,
    // docs/security/permissions.md).
    implementation(project(":core:security"))
    // Notify, which the app class builds. The module adds three permissions
    // and three receivers that no other app can reach
    // (docs/security/permissions.md).
    implementation(project(":core:notify"))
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
    testImplementation(testFixtures(project(":core:notify")))
    // The words of the backup dialogs, which the tests tap and look for,
    // and backups as another phone, another app or a newer version of
    // Calendar would write them. A module of this project, not a library.
    testImplementation(project(":core:backup"))
}
