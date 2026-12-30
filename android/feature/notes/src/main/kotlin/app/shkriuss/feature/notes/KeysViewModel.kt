package app.shkriuss.feature.notes

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The ViewModel of what Settings shows about the keys: the rows "Recovery
 * key" and "App lock", and the note at the top of "Backup"
 * (docs/apps/water/spec.md, "Settings screen", as
 * docs/apps/notes/spec.md, "As in Water and Tasks", says).
 *
 * The screen calls [refresh] each time it starts, which is also the way
 * back from a screen of `core/security`: the keys may have changed there,
 * and the move of the file keys goes on.
 */
class KeysViewModel(
    private val keys: NotesKeys,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val shown = MutableStateFlow<KeysNow?>(null)

    /** The keys as they were read last. Null until they were read for the first time: "Backup" and "Security" show nothing until then. */
    val state: StateFlow<KeysNow?> = shown.asStateFlow()

    /** Reads the keys again. */
    fun refresh() {
        viewModelScope.launch(work) { read() }
    }

    /**
     * Reads the keys again, and returns once that is done. The move of the
     * file keys goes on first, if one is pending. The shared
     * `BackupViewModel` calls it before it goes on after the recovery key
     * was first needed. Keys that cannot be read now leave [state] as it is.
     */
    suspend fun read() {
        shown.value = keys.now() ?: return
    }
}
