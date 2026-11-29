package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.crypto.DeviceNames
import app.shkriuss.core.sync.SyncId
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext

/** The dialog "Add a device" (docs/apps/sync/spec.md, "Devices", point 3). */
sealed interface CodeDialog {
    /** `enrol-code` is on its way. */
    data object Asking : CodeDialog

    /** The code, until [DeviceCode.endsAt]. */
    data class Shown(val code: DeviceCode) : CodeDialog

    /** "This code has ended.", with **New code**. */
    data object Ended : CodeDialog

    /** "Could not get a code. Try again.", with **Try again** and **Cancel**. */
    data object Failed : CodeDialog
}

/** Why **Save** of Rename did not take the name. */
enum class RenameLine {
    /** "Enter a name." */
    ENTER_A_NAME,

    /** "A name has at most 40 characters." */
    TOO_LONG,

    /** "Could not reach the server. Try again." */
    UNREACHABLE,

    /** "Sync could not save. Try again." */
    NOT_SAVED,
}

/** A short message of Devices, shown once. */
enum class DevicesMessage {
    /** "Could not reach the server. Try again." */
    UNREACHABLE,

    /** "Sync could not save. Try again." */
    NOT_SAVED,
}

/** What Devices shows. */
data class DevicesScreen(
    /** The devices that are in, or null until a list was read. */
    val rows: List<DeviceRow>? = null,
    /** The last read failed: "Could not read the list of devices." */
    val readFailed: Boolean = false,
    val code: CodeDialog? = null,
    /** The Rename dialog is open. */
    val renaming: Boolean = false,
    /** The name in the field of Rename. */
    val renameText: String = "",
    val renameLine: RenameLine? = null,
    /** **Save** of Rename, **Leave** or **Remove** goes. */
    val busy: Boolean = false,
    /** "Could not reach the server. Leave anyway? …", with **Leave anyway** and **Cancel**. */
    val leaveAnyway: Boolean = false,
    val message: DevicesMessage? = null,
)

/**
 * The ViewModel of Devices (docs/apps/sync/spec.md, "Devices"). It reads
 * the list when the screen comes to the front, unless the screen shows a
 * list read less than a minute ago. Every action calls [SyncDevices],
 * which writes what "Stopped between two writes" says. An answer that
 * means a problem only closes its dialog: Apps shows the problem. [wait]
 * waits that many milliseconds; tests pass their own.
 */
class DevicesViewModel(
    private val services: SyncServices,
    private val work: CoroutineContext = Dispatchers.IO,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) : ViewModel() {
    private val devices = services.devices
    private val clock = services.clock
    private val screen = MutableStateFlow(DevicesScreen())

    /** What Devices shows. */
    val state: StateFlow<DevicesScreen> = screen.asStateFlow()

    /** Counts each change of the joined server or device: a list read for an earlier one is dropped. */
    private var joins = 0L

    /** When the list on the screen was read. */
    private var readAt: Long? = null
    private var reading = false

    /** A read asked for while one went, with the text for an unreadable name: it runs once that one ended. */
    private var readAfter: String? = null

    /** Counts the Renames and Removes that changed the rows shown: a list read while one ended can be older than the rows. */
    private var rowChanges = 0

    /** The dialog's wait for the code, and then for the end of the code shown. */
    private var codeWork: Job? = null

    /**
     * The request for a code, which goes on after **Cancel**: Android
     * cannot take back a request on its way. With the phone's time when it
     * was sent.
     */
    private var codeRequest: Deferred<Pair<DeviceAnswer<DeviceCode>, Long>>? = null

    init {
        viewModelScope.launch {
            var joinedAs = services.store.now().let { it.serverId to it.deviceId }
            services.store.state.collect { state ->
                // A Leave or a new join: the list of the earlier server is not shown again.
                val now = state.serverId to state.deviceId
                if (now != joinedAs) {
                    joins++
                    readAt = null
                    // A code asked for the earlier server is not shown for this one.
                    codeWork?.cancel()
                    codeWork = null
                    codeRequest = null
                    screen.value = DevicesScreen()
                }
                joinedAs = now
            }
        }
    }

    /**
     * Devices comes to the front: the list is read, unless the screen shows
     * one read less than a minute ago. [unreadableName] is what a row says
     * for a name this phone cannot open; the list is sorted with it.
     */
    fun refresh(unreadableName: String) {
        val read = readAt
        val now = clock.nowMillis()
        if (reading) {
            readAfter = unreadableName
            return
        }
        if (screen.value.rows != null && read != null && now >= read && now - read < FRESH_MILLIS) return
        reading = true
        val join = joins
        val changes = rowChanges
        viewModelScope.launch {
            val answer = withContext(work) { devices.list(unreadableName) }
            reading = false
            val again = readAfter
            readAfter = null
            // A Leave or a new join while the list was read: it is the earlier server's. A read asked for meanwhile runs now.
            if (join != joins) {
                again?.let { refresh(it) }
                return@launch
            }
            // A Rename or a Remove ended while the list was read: the list can be older than the rows shown, and would
            // undo them. It is read again.
            if (answer is DeviceAnswer.Done && changes != rowChanges) {
                readAt = null
                refresh(again ?: unreadableName)
                return@launch
            }
            if (answer is DeviceAnswer.Done) {
                readAt = clock.nowMillis()
                screen.update { it.copy(rows = answer.value.rows, readFailed = false) }
                // A list read after the put-back was found: its line on Apps no longer waits. Only this read counts.
                withContext(work) {
                    try {
                        devices.putBackSeen(answer.value.readAt)
                    } catch (_: CouldNotSaveException) {
                        // The next list read clears it.
                    }
                }
            } else {
                screen.update { it.copy(readFailed = true) }
            }
            // A read asked for meanwhile, as Devices came to the front again: after one that failed it reads again;
            // after one that passed, the list is fresh and nothing more is read.
            again?.let { refresh(it) }
        }
    }

    // Add a device.

    /**
     * **Show the code**, or **New code**, or **Try again**: a new code,
     * which voids the one before. One request at a time: a request that
     * **Cancel** left on its way is not sent twice, and its answer is the
     * code the dialog shows, since it is the last one the server got.
     */
    fun showCode() {
        if (screen.value.code == CodeDialog.Asking) return
        codeWork?.cancel()
        screen.update { it.copy(code = CodeDialog.Asking) }
        val pressedIn = services.store.now()
        val request = codeRequest?.takeIf { it.isActive } ?: viewModelScope.async(work) {
            val sentAt = clock.nowMillis()
            devices.deviceCode(pressedIn) to sentAt
        }.also { codeRequest = it }
        codeWork = viewModelScope.launch {
            val (answer, sentAt) = request.await()
            when (answer) {
                is DeviceAnswer.Done -> {
                    // A code lives 10 minutes from when the server made it, after the request left
                    // (sync-protocol.md, "Codes"). The phone's clock only counts the time since then:
                    // one off by up to 5 minutes changes neither the end nor the time shown.
                    val endsAt = sentAt + DEVICE_CODE_LIFE_MILLIS
                    screen.update { it.copy(code = CodeDialog.Shown(answer.value.copy(endsAt = endsAt))) }
                    val left = endsAt - clock.nowMillis()
                    if (left > 0) wait(left)
                    screen.update { if (it.code is CodeDialog.Shown) it.copy(code = CodeDialog.Ended) else it }
                }
                DeviceAnswer.Unreachable, DeviceAnswer.NotSaved -> screen.update { it.copy(code = CodeDialog.Failed) }
                // Any other answer closes the dialog, and Apps shows its problem.
                DeviceAnswer.Problem -> screen.update { it.copy(code = null) }
            }
        }
    }

    /** **Done** or **Cancel** of the code's dialog. */
    fun closeCode() {
        codeWork?.cancel()
        codeWork = null
        screen.update { it.copy(code = null) }
    }

    // Rename.

    /** **Rename** of this phone's row: the field starts with [current]. */
    fun openRename(current: String) {
        screen.update { it.copy(renaming = true, renameLine = null, renameText = current) }
    }

    /** The field of Rename. It takes no typing while **Save** goes, so the name stored is the one it shows. */
    fun setRenameText(text: String) {
        if (screen.value.busy) return
        screen.update { it.copy(renameText = text) }
    }

    /** **Cancel** of Rename, or Back. Not while **Save** goes: the dialog shows how it ended. */
    fun closeRename() {
        if (screen.value.busy) return
        screen.update { it.copy(renaming = false, renameLine = null) }
    }

    /** **Save** of Rename: the name is checked, sealed and sent. The dialog stays open until the server took it. */
    fun rename(typed: String) {
        if (screen.value.busy) return
        val name = typed.trim()
        val line = when {
            name.isEmpty() -> RenameLine.ENTER_A_NAME
            name.codePointCount(0, name.length) > DeviceNames.LONGEST -> RenameLine.TOO_LONG
            !DeviceNames.isValid(name) -> if (name.toByteArray(Charsets.UTF_8).size > MOST_NAME_BYTES) RenameLine.TOO_LONG else RenameLine.ENTER_A_NAME
            else -> null
        }
        if (line != null) {
            screen.update { it.copy(renameLine = line) }
            return
        }
        screen.update { it.copy(busy = true, renameLine = null) }
        val pressedIn = services.store.now()
        val join = joins
        viewModelScope.launch {
            val answer = withContext(work) { devices.rename(name, pressedIn) }
            // A Leave or a new join meanwhile reset the screen: the answer is of the earlier join, and its list is gone.
            if (join != joins) return@launch
            if (answer is DeviceAnswer.Done) rowChanges++
            screen.update {
                when (answer) {
                    is DeviceAnswer.Done -> it.copy(busy = false, renaming = false, rows = it.rows?.map { row -> if (row.thisPhone) row.copy(name = name) else row })
                    DeviceAnswer.Unreachable -> it.copy(busy = false, renameLine = RenameLine.UNREACHABLE)
                    DeviceAnswer.NotSaved -> it.copy(busy = false, renameLine = RenameLine.NOT_SAVED)
                    DeviceAnswer.Problem -> it.copy(busy = false, renaming = false)
                }
            }
        }
    }

    // Remove.

    /** The devices whose removal goes. */
    private val removing = mutableSetOf<String>()

    /** The removals confirmed and not yet ended: a Leave waits for them, so that none is dropped with the server's values. */
    private val removals = mutableSetOf<Deferred<DeviceAnswer<Unit>>>()

    /**
     * **Remove** of another device. One removal at a time for a device:
     * a press while its removal goes, from its dialog opened again, does
     * nothing.
     */
    fun remove(id: SyncId) {
        if (!removing.add(id.hex)) return
        val pressedIn = services.store.now()
        val join = joins
        // On the scope of Sync's services, not this screen's: a removal the user confirmed goes also when the screen
        // is left at once. Only its answer is the screen's.
        val removal = services.scope.async(work) { devices.remove(id, pressedIn) }
        removals += removal
        viewModelScope.launch {
            val answer = try {
                removal.await()
            } finally {
                removing.remove(id.hex)
                removals -= removal
            }
            if (join != joins) return@launch
            if (answer is DeviceAnswer.Done) rowChanges++
            screen.update {
                when (answer) {
                    is DeviceAnswer.Done -> it.copy(rows = it.rows?.filterNot { row -> row.id == id })
                    DeviceAnswer.Unreachable -> it.copy(message = DevicesMessage.UNREACHABLE)
                    DeviceAnswer.NotSaved -> it.copy(message = DevicesMessage.NOT_SAVED)
                    DeviceAnswer.Problem -> it
                }
            }
        }
    }

    // Leave.

    /**
     * **Leave**, or **Leave anyway** with [anyway]: this phone stops
     * syncing, once each removal confirmed before it ended. When it has
     * left, the join steps open.
     */
    fun leave(anyway: Boolean) {
        if (screen.value.busy) return
        screen.update { it.copy(busy = true, leaveAnyway = false) }
        val pressedIn = services.store.now()
        val join = joins
        // On the scope of Sync's services, as a removal: a Leave the user confirmed goes also when the screen is left.
        // It waits for the removals confirmed before it: a Leave forgets the server, and with it what they still send.
        val before = removals.toList()
        val leaving = services.scope.async(work) {
            before.forEach { it.join() }
            devices.leave(anyway, pressedIn)
        }
        viewModelScope.launch {
            val answer = leaving.await()
            if (join != joins) return@launch
            screen.update {
                when (answer) {
                    DeviceAnswer.Unreachable -> it.copy(busy = false, leaveAnyway = true)
                    DeviceAnswer.NotSaved -> it.copy(busy = false, message = DevicesMessage.NOT_SAVED)
                    else -> it.copy(busy = false)
                }
            }
        }
    }

    /** **Cancel** of "Leave anyway?". */
    fun stayJoined() {
        screen.update { it.copy(leaveAnyway = false) }
    }

    /** The screen showed [message]. A newer message that came while it showed stays, to show next. */
    fun messageShown(message: DevicesMessage) {
        screen.update { if (it.message == message) it.copy(message = null) else it }
    }

    private companion object {
        /** A list read less than a minute ago is not read again when the screen comes to the front. */
        const val FRESH_MILLIS = 60_000L

        /** The most bytes of a name in UTF-8. */
        const val MOST_NAME_BYTES = 160

        /** How long a device code lives on the server. */
        const val DEVICE_CODE_LIFE_MILLIS = 10 * 60 * 1000L
    }
}
