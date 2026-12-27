plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.instrumented-test")
}

android {
    namespace = "app.shkriuss.feature.sync"
}

dependencies {
    // The screens: the Shk* components, and BackHandler from Activity
    // Compose, which the app has already. No navigation library: Sync has
    // three destinations and the join steps before them (ADR 0003,
    // point 2).
    // It comes first, and as api, so that Gradle meets it before
    // core/sync-client, which is api too, as in the build files of the
    // apps. With core/sync-client first, Gradle reads the metadata of an
    // old Compose UI (1.0.1, asked for by Activity Compose) before the
    // Compose BOM settles the version, and dependency verification
    // refuses it for the unit tests' class path. The versions resolved are
    // the same either way, and the Sync app has core/design already.
    api(project(":core:design"))
    // The names and layouts of the courier interface, which every data app
    // shares (Courier, StatusLayout, StreamListLayout, ExportedBatch,
    // SyncAppState), and the server's pages and answers to a batch, read
    // as a data app reads them. With it come core/crypto, for the device
    // key, the name key and the setup code (SyncKeys), and the Clock of
    // core/data. Sync holds no records: it uses none of the module's
    // tables, and R8 leaves out what Sync does not reach.
    api(project(":core:sync-client"))
    implementation(libs.lifecycle.viewmodel)
    // The data apps on this phone and the check of each one
    // (courierApps, courierPeer), and "Sign a device" (SignDeviceCall,
    // signingApps). It comes after core/design, as in the build files of
    // the apps.
    implementation(project(":core:security"))
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    // Real keys for the unit tests, where no Android Keystore exists
    // (ADR 0029): the device key, the name key and a data app that signs a
    // join. Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
