package app.shkriuss.feature.drive

import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The language of the phone, whose order the names of files and folders
 * follow. It can change while Drive runs. Android then makes the screen
 * anew, but the lists live on, so the activity calls [check].
 */
class PhoneLanguage(private val read: () -> Locale = Locale::getDefault) {
    private val last = MutableStateFlow(read())

    /** The language as it was read last. */
    val current: StateFlow<Locale> = last.asStateFlow()

    /** Reads the language again. Call it each time a screen comes to the front. */
    fun check() {
        last.value = read()
    }
}
