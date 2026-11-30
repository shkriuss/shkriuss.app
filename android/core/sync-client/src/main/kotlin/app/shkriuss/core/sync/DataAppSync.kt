package app.shkriuss.core.sync

import android.content.Context
import android.content.Intent
import android.database.SQLException
import app.shkriuss.core.data.Clock
import app.shkriuss.core.security.SyncAppCheck
import app.shkriuss.core.security.syncAppCheck
import app.shkriuss.core.security.syncAppLaunchIntent
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The line under the switch "Sync with your server", the first that
 * applies (docs/apps/water/spec.md, "The line"). Its words name the app
 * the section is in, such as Water, as the words of each case below do.
 */
sealed interface SyncLine {
    /** "Install the Sync app to sync Water." */
    data object InstallSync : SyncLine

    /** "Update both apps, Water and Sync." */
    data object UpdateBoth : SyncLine

    /** "Sync is not running. Open Sync once." */
    data object SyncNotRunning : SyncLine

    /** "Water cannot use its keys now." */
    data object KeysNotNow : SyncLine

    /** "Sync has not joined a server. Open Sync to join one." */
    data object NotJoined : SyncLine

    /** "Water has another recovery key than your server, so nothing of Water syncs." */
    data object OtherKey : SyncLine

    /** "Another phone has a newer Water. Update Water." */
    data object UpdateApp : SyncLine

    /** "The server names a newer recovery key. Enter it in Water." */
    data object EnterNewKey : SyncLine

    /** "Update the Sync app." */
    data object UpdateSyncApp : SyncLine

    /** "Update your server." */
    data object UpdateServer : SyncLine

    /** "This phone's clock is off by 7 minutes. ...": the server's clock minus the phone's. */
    data class ClockOff(val offsetMillis: Long) : SyncLine

    /** "Sync has a fault: the server refused a request. Open Sync." */
    data object Fault : SyncLine

    /** "The server's limit for today is used. Sync goes on at 04:00.": the end of the wait. */
    data class DayLimit(val untilMillis: Long) : SyncLine

    /** "The server is full. Changes wait on this phone." */
    data object Full : SyncLine

    /** "Could not reach the server. Sync tries again later." */
    data object CannotReach : SyncLine

    /**
     * "Files wait for Wi-Fi.": the Sync app's `state` byte 28 says that
     * files wait for a network that is not metered. The Sync app sends that
     * byte to every app, so only an app that has files shows it, and only
     * while its last answer to the Sync app had a stream to move
     * (docs/apps/notes/spec.md, "Sync", settings).
     */
    data object FilesWaitForWiFi : SyncLine

    /** "Comparing everything." */
    data object Comparing : SyncLine

    /** "Has changes to send." */
    data object HasChanges : SyncLine

    /** "Synced today at 14:05.": when a run last ended well for the app. */
    data class Synced(val atMillis: Long) : SyncLine

    /** "Not synced yet." */
    data object NotSynced : SyncLine
}

/** What the Sync section shows: whether sync is on, its line while it is, and whether **Open Sync** shows. */
data class SyncNow(val isOn: Boolean, val line: SyncLine?, val canOpenSync: Boolean)

/** What a data app asks of the Sync app. Android's part; tests pass their own. */
interface SyncApp {
    /** True if the Sync app of the data app's build kind is installed and passes the check of the suite. */
    fun passes(): Boolean

    /** What it says to `state`. */
    fun state(): SyncAppAnswer

    /** Pokes it: it asks Android for a run soon. False if it could not be called. */
    fun poke(): Boolean

    /** The intent that opens it, checked again now, or null. */
    fun openIntent(): Intent?
}

/**
 * Sync in a data app (docs/apps/water/spec.md, "Sync", which every app
 * that syncs follows): the switch, the line under it, and the pokes. The
 * calls of the Sync app go to the courier provider, which answers through
 * the same [client]. Every app that syncs has one, and its Settings shows
 * it with [SyncSectionContent].
 *
 * [poke] runs after each write of the app's own that changed something,
 * off the main thread, and nothing waits for it. What sync itself writes
 * is not poked: it comes in past the app's repository.
 *
 * [clock] and [zone] give the phone's clock and time zone, in which the
 * line's times show. [hasFiles] is true for an app that stores files, as
 * Notes does: only its line can say that files wait for Wi-Fi.
 */
class DataAppSync(
    private val client: SyncClient,
    private val app: SyncApp,
    private val scope: CoroutineScope,
    private val work: CoroutineContext,
    private val clock: Clock,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val hasFiles: Boolean = false,
) {
    /**
     * What the Sync section shows now. It asks the package manager and,
     * with [withLine], the Sync app, so it runs on [work]. Without
     * [withLine] it reads only what is on this phone, quickly, and gives
     * no line. Null if the app's database cannot be read now: the section
     * keeps what it showed.
     */
    suspend fun now(withLine: Boolean = true): SyncNow? = withContext(work) {
        val look = try {
            client.look()
        } catch (_: SQLException) {
            return@withContext null
        }
        val canOpen = app.passes()
        SyncNow(look.isOn, if (look.isOn && withLine) lineOf(look, app.state()) else null, canOpen)
    }

    /** The last write of the switch that [setOnInOrder] started. The next one waits for it. */
    private var lastWrite: Job? = null
    private val writes = Any()

    /**
     * [setOn] in the app's own [scope], once the writes that this started
     * before have ended: so taps are written in the order they were made,
     * and a tap is written even when the screen is left at once (spec, "On
     * and off", point 7).
     */
    fun setOnInOrder(on: Boolean): Deferred<Boolean> = synchronized(writes) {
        val before = lastWrite
        scope.async(work) {
            before?.join()
            setOn(on)
        }.also { lastWrite = it }
    }

    /**
     * Turns sync on or off on this phone, and pokes the Sync app when it
     * turned on. False if the database refused the write: the switch then
     * shows what is stored.
     */
    suspend fun setOn(on: Boolean): Boolean = withContext(work) {
        try {
            client.setOn(on)
        } catch (_: SQLException) {
            return@withContext false
        }
        if (on) app.poke()
        true
    }

    /** Pokes the Sync app if sync is on, off the main thread. A poke that is lost loses nothing. Nothing needs to wait for it. */
    fun poke(): Job =
        scope.launch(work) {
            val on = try {
                client.isOn()
            } catch (_: SQLException) {
                false
            }
            if (on) app.poke()
        }

    /** The intent that opens the Sync app, checked again now, or null: then nothing opens. */
    suspend fun openSyncIntent(): Intent? = withContext(work) { app.openIntent() }

    /** Today, on the phone's clock: for "today" and "yesterday" in the line. */
    fun today(): LocalDate = local(clock.nowMillis()).toLocalDate()

    /** The moment [millis], in milliseconds since 1970, on the phone's clock. */
    fun local(millis: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(millis), zone())

    private fun lineOf(look: SyncLook, answer: SyncAppAnswer): SyncLine = when (answer) {
        SyncAppAnswer.NotInstalled -> SyncLine.InstallSync
        SyncAppAnswer.UpdateBoth -> SyncLine.UpdateBoth
        SyncAppAnswer.NoAnswer -> SyncLine.SyncNotRunning
        is SyncAppAnswer.Answered -> lineOf(look, answer.state)
    }

    private fun lineOf(look: SyncLook, state: SyncAppState): SyncLine = when {
        !look.canSyncNow -> SyncLine.KeysNotNow
        !state.joined -> SyncLine.NotJoined
        look.otherKey -> SyncLine.OtherKey
        look.stop == SendBlock.UPDATE_THE_APP -> SyncLine.UpdateApp
        look.stop == SendBlock.ENTER_THE_NEW_RECOVERY_KEY -> SyncLine.EnterNewKey
        else -> stopLineOf(state) ?: when {
            hasFiles && state.filesWaitForUnmetered && look.streamsToMove == true -> SyncLine.FilesWaitForWiFi
            look.comparing -> SyncLine.Comparing
            look.hasChanges -> SyncLine.HasChanges
            state.goodAt > 0 -> SyncLine.Synced(state.goodAt)
            else -> SyncLine.NotSynced
        }
    }

    private fun stopLineOf(state: SyncAppState): SyncLine? = when (state.stop) {
        SyncStop.NONE, SyncStop.NOT_JOINED -> null
        SyncStop.UPDATE_SYNC -> SyncLine.UpdateSyncApp
        SyncStop.UPDATE_THE_SERVER -> SyncLine.UpdateServer
        SyncStop.CLOCK -> SyncLine.ClockOff(state.value)
        SyncStop.FAULT -> SyncLine.Fault
        SyncStop.DAY_LIMIT -> SyncLine.DayLimit(state.value)
        SyncStop.FULL -> SyncLine.Full
        SyncStop.CANNOT_REACH -> SyncLine.CannotReach
    }
}

/**
 * [SyncApp] as Android gives it: the check of `core/security`, and the
 * calls of `core/sync-client`, which call only a Sync app that passes it
 * and declares its authority.
 */
class AndroidSyncApp(private val context: Context) : SyncApp {
    private val calls = SyncAppCalls(context)

    override fun passes(): Boolean = syncAppCheck(context) == SyncAppCheck.PASSED

    override fun state(): SyncAppAnswer = calls.state()

    override fun poke(): Boolean = calls.poke()

    override fun openIntent(): Intent? = syncAppLaunchIntent(context)
}
