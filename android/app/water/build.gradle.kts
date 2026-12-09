plugins {
    id("shkriuss.android.application")
    id("shkriuss.android.compose")
    id("shkriuss.android.screenshot-test")
    // Tests on the emulator that run inside Water and call the Sync app
    // that the job "Emulator" installs beside it
    // (docs/development/emulator-tests.md, "Between two apps").
    id("shkriuss.android.instrumented-test")
}

android {
    namespace = "app.shkriuss.water"

    defaultConfig {
        applicationId = "app.shkriuss.water"
        // Follows from versionName by the rule in ADR 0021. CI checks it.
        versionCode = 10002900
        versionName = "1.0.2"
    }
}

dependencies {
    // core/design comes before feature/water on purpose. With feature/water
    // first, Gradle reads the metadata of an old Compose UI (1.0.1, asked
    // for by Activity Compose) before the Compose BOM settles the version,
    // and dependency verification refuses it. The versions resolved are the
    // same either way.
    implementation(project(":core:design"))
    implementation(project(":feature:water"))
    // Reminders: the app class is a NotifyHost and builds the one
    // Notify. The module adds three permissions and three receivers, none
    // exported (docs/security/permissions.md).
    implementation(project(":core:notify"))
    // The recovery key and the app lock: SecurityHost, AppLockWatcher and
    // AppLockGate. The module adds two permissions, eight screens and a
    // status provider. Only the handover screen and the status provider
    // are exported, and each checks the calling app first (ADR 0041,
    // docs/security/permissions.md).
    implementation(project(":core:security"))
    implementation(project(":core:sync-client"))
    implementation(libs.activity.compose)

    // The check that every screen of the app is behind the app lock
    // (docs/architecture/security-screens.md, "Every screen is behind the
    // gate"), and its app classes, which need real keys on the stand-in
    // for the Keystore (ADR 0029). Test fixtures are never part of an app.
    testImplementation(project(":core:testing"))
    // What the reminders show and which alarms wait, on Robolectric's
    // Android, without naming Android's alarm or notification classes.
    testImplementation(testFixtures(project(":core:notify")))
    testImplementation(testFixtures(project(":core:crypto")))
    // Backups that Water does not take, written as another app, other
    // recovery words or a newer version would write them, for the
    // screenshots of the answers. A module of this project, not a library.
    testImplementation(project(":core:backup"))
}
