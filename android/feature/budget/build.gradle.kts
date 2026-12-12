plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.budget"
}

dependencies {
    // The app class builds BudgetServices with the Clock and the IdSource of
    // core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, the name of the app in keys and backups
    // (BudgetServices.APP_NAME). The app class makes its ShkCrypto with it.
    implementation(project(":core:crypto"))
    implementation(libs.lifecycle.viewmodel)
    // The screens: the Shk* components, and the Compose runtime that the
    // Compose compiler of this module needs. No navigation library: Budget
    // has three destinations, one open category, a form and its dialogs, as
    // Tasks has (ADR 0003, point 2). It comes before
    // core/sync-client, as in the build files of the other features: with
    // core/sync-client first, Gradle reads the metadata of an old Compose UI
    // before the Compose BOM settles the version.
    implementation(project(":core:design"))
    // Sync: the seven sync_ tables of budget.db, there from the first
    // version (ADR 0044).
    implementation(project(":core:sync-client"))
    // BackHandler, for Back from Entries and Settings to Month. The app has
    // Activity Compose already.
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
}
