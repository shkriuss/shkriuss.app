package app.shkriuss.core.sync

import android.app.Application

/**
 * The app class of the test APK. It is a [CourierHost], as a data app's is,
 * so the courier provider would reach [courier] once its gate let a caller
 * through. The tests' calls must never get that far: [courier] notes that
 * it was reached, and fails the call.
 */
class CourierTestApp : Application(), CourierHost {
    override val courier: CourierAnswers
        get() {
            reached = true
            error("The courier provider's gate let a caller through")
        }

    companion object {
        /** True once the provider asked for the answers: its gate let a caller through. */
        @Volatile
        var reached: Boolean = false
    }
}
