plugins {
    id("shkriuss.android.library")
    id("shkriuss.android.compose")
    id("shkriuss.android.unit-test")
}

android {
    namespace = "app.shkriuss.core.money"
}

dependencies {
    // The currency dialog, the same in every app with money: the Shk*
    // components, and its ViewModel. Amounts, currencies and their names
    // need nothing but Android's own ICU.
    implementation(project(":core:design"))
    implementation(libs.lifecycle.viewmodel)

    // The ViewModels of a test (StartedModels).
    testImplementation(project(":core:testing"))
}
