plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
    id("shkriuss.android.room")
}

android {
    namespace = "app.shkriuss.feature.trades"
}

dependencies {
    // The app class builds TradesServices with the Clock and the IdSource of
    // core/data, so the module shows core/data to the app.
    api(project(":core:data"))
    // AppName, the name of the app in keys and backups
    // (TradesServices.APP_NAME). The app class makes its ShkCrypto with it.
    implementation(project(":core:crypto"))
    // Backup and restore: the shared steps, dialogs and words, which Trades
    // gives its records and its wipe (TradesBackupContent, TradesBackup).
    implementation(project(":core:backup"))
    implementation(libs.lifecycle.viewmodel)
    // The Compose runtime that the Compose compiler of this module needs, and
    // the Shk* components of the screens. It comes before core/money and
    // core/sync-client, as in the build files of the other features: with
    // one of them first, Gradle reads the metadata of an old Compose UI
    // before the Compose BOM settles the version.
    implementation(project(":core:design"))

    // Money: the table of currencies, the reading of a fee, the decimal
    // marks of the phone and the currency dialog.
    implementation(project(":core:money"))
    // The sections "Security" and "Damaged file" of Settings, and the words
    // of the damaged file for the question in place of the screens. It
    // comes after core/design, as in the build files of the apps.
    implementation(project(":core:security"))

    // Sync: the seven sync_ tables of trades.db, there from the first
    // version (ADR 0044), what TradesSyncContent gives and takes, and the
    // section "Sync" of Settings.
    implementation(project(":core:sync-client"))
    // SavedStateHandle, in which Android keeps an open form and the open
    // trade, and BackHandler, for Back from Results and Settings to Trades.
    // The app has Activity Compose already.
    implementation(libs.activity.compose)

    testImplementation(project(":core:testing"))
    // Real keys, where no Android Keystore exists (ADR 0029). Test fixtures
    // are never part of an app.
    testImplementation(testFixtures(project(":core:crypto")))
}
