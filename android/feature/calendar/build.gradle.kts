plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.calendar"
}

dependencies {
    // The app class builds CalendarServices with the Clock and the IdSource
    // of core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, the name of the app in keys and backups
    // (CalendarServices.APP_NAME). The app class makes its ShkCrypto with it.
    implementation(project(":core:crypto"))
    implementation(libs.lifecycle.viewmodel)
    // The Compose runtime that the Compose compiler of this module needs, and
    // the Shk* components of the screens. It comes before core/sync-client,
    // as in the build files of the other features: with core/sync-client
    // first, Gradle reads the metadata of an old Compose UI before the
    // Compose BOM settles the version.
    implementation(project(":core:design"))
    // The seven sync_ tables of calendar.db, there from the first version
    // (ADR 0044).
    implementation(project(":core:sync-client"))
    // The alarms and the notifications of the events.
    implementation(project(":core:notify"))

    testImplementation(project(":core:testing"))
    testImplementation(testFixtures(project(":core:notify")))
}
