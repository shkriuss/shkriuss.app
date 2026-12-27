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
    // (BudgetServices.APP_NAME). The app class makes its ShkCrypto with it,
    // and BudgetBackups reads the recovery key and the app lock through it.
    implementation(project(":core:crypto"))
    // Backup and restore: Budget's records in a backup (BudgetBackupContent),
    // and Backups, which writes, checks and restores the file the user
    // picks.
    implementation(project(":core:backup"))
    implementation(libs.lifecycle.viewmodel)
    // The screens: the Shk* components, and the Compose runtime that the
    // Compose compiler of this module needs. No navigation library: Budget
    // has three destinations, one open category, a form and its dialogs, as
    // Tasks has (ADR 0003, point 2). It is api, as in the Sync app, so that
    // Gradle meets it before core/money, which is api too, and before
    // core/sync-client: with one of them first, Gradle reads the metadata of
    // an old Compose UI before the Compose BOM settles the version. The app
    // has core/design already.
    api(project(":core:design"))
    // Money: the table of currencies, the reading and showing of amounts,
    // the words under a wrong one, and the currency dialog. An entry and a
    // limit hold a Money, so the module shows core/money to the app.
    api(project(":core:money"))
    // The recovery key and the app lock: Settings opens the screens of
    // core/security through SecurityScreens, and shows its dialog for the
    // moment the recovery key is first needed (ADR 0035). It comes after
    // core/design, as in the build files of the apps.
    implementation(project(":core:security"))
    // Sync: the seven sync_ tables of budget.db, there from the first
    // version (ADR 0044), Budget's records for sync (BudgetSyncContent),
    // and the section "Sync" of Settings, the same in every app that syncs.
    // It comes after core/security, as in the build files of the apps.
    implementation(project(":core:sync-client"))
    // BackHandler, for Back from Entries and Settings to Month. The app has
    // Activity Compose already.
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    // Real keys for the backup round trip, where no Android Keystore
    // exists (ADR 0029). Test fixtures are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
