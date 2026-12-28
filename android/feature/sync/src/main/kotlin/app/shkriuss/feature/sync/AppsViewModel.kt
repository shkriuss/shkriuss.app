package app.shkriuss.feature.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.shkriuss.core.security.CourierApp
import app.shkriuss.core.sync.ComparisonState
import app.shkriuss.core.sync.Courier
import app.shkriuss.core.sync.Refusal
import app.shkriuss.core.sync.SendBlock
import app.shkriuss.core.sync.SyncId
import app.shkriuss.core.sync.SyncStatus
import java.text.Collator
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.coroutines.CoroutineContext
import java.util.Locale

/** The first line under an app's name on Apps (docs/apps/sync/spec.md, "Apps", point 5). */
sealed interface AppLine {
    /** "Update both apps, Water and Sync." */
    data object UpdateBoth : AppLine

    /** "Open Water once, so that it can sync again." */
    data object OpenOnce : AppLine

    /** "Water did not answer." */
    data object NoAnswer : AppLine

    /** "Sync is off in Water." */
    data object Off : AppLine

    /** "Water cannot use its keys now. Open Water." */
    data object CannotUseKeys : AppLine

    /** `status` byte 58: "Update Water.", "Enter the new recovery key in Water.", and the two lines of a new recovery key. */
    data class Blocked(val block: SendBlock) : AppLine

    /** A run serves it now: what the run does, and for files how far it got. */
    data class Running(val step: RunStep, val done: Long, val total: Long) : AppLine

    /** "The server could not handle one item of Water. Sync tries again later." */
    data object ItemFailed : AppLine

    /** "Files wait for Wi-Fi." */
    data object FilesWaitForWifi : AppLine

    /** "Comparing everything. It goes on at 04:00.": [until] is 00:00 UTC. */
    data class ComparisonWaits(val until: Long) : AppLine

    /** "Comparing everything." */
    data object Comparing : AppLine

    /** "Has changes to send." */
    data object HasChanges : AppLine

    /** "Has files to move." */
    data object HasFiles : AppLine

    /** "Up to date." */
    data object UpToDate : AppLine
}

/** One data app on Apps. */
data class AppRow(
    val app: CourierApp,
    /** Null while Sync has not asked the app: this phone holds no join to ask for. */
    val line: AppLine?,
    /** Records skipped, for the four reasons of skipping. */
    val skipped: Long = 0,
    /** Records not sent: too large, or refused by the server. */
    val notSent: Long = 0,
    /** Fetched streams that did not match. */
    val filesMismatched: Long = 0,
    /** When a run last ended well for this app, or null for never. */
    val goodAt: Long? = null,
    /** **Compare everything** is offered: sync is on there, it can sync, and no comparison runs. */
    val canCompare: Boolean = false,
    /**
     * The app passed the check of its certificate. One that failed it is
     * listed with "Update both apps", is never called and is not opened:
     * it may be another app under the same name.
     */
    val passed: Boolean = true,
)

/** The line at the top of Apps: what stops sync, or where this phone stands. */
sealed interface DeviceLine {
    data class Problem(val problem: SyncProblem) : DeviceLine

    /** "Syncing". */
    data object Syncing : DeviceLine

    /** "Synced today at 14:05." */
    data class Synced(val at: Long) : DeviceLine

    /** "Not synced yet." */
    data object NotSynced : DeviceLine
}

/** What Apps shows. */
data class AppsScreen(
    val device: DeviceLine = DeviceLine.NotSynced,
    /** A run goes: **Sync now** reads "Syncing" and does nothing. */
    val running: Boolean = false,
    /** The stored state, for the times and the address of the lines. */
    val state: SyncState = SyncState(),
    /** The rows, or null until Sync found the data apps. */
    val rows: List<AppRow>? = null,
    /** "Could not start a run. Try again." under **Sync now**, until a run goes or Android takes the next ask. */
    val runRefused: Boolean = false,
    /** "Sync could not save. Try again." */
    val notSaved: Boolean = false,
    /** The phone's clock, read again each minute while Apps shows. */
    val now: Long = 0,
)

/**
 * The ViewModel of Apps (docs/apps/sync/spec.md, "Apps" and "Problems").
 * When Apps comes to the front ([refresh]), and when a run ends, it asks
 * each data app that a run is not serving for its `status`, a call on the
 * phone with no network. While a run serves an app, its row shows what
 * the run does. None of it is stored. [wait] waits that many
 * milliseconds; tests pass their own.
 */
class AppsViewModel(
    private val services: SyncServices,
    private val work: CoroutineContext = Dispatchers.IO,
    private val wait: suspend (millis: Long) -> Unit = { delay(it) },
) : ViewModel() {
    /** What each app last answered to `status`, by package name, with the join it was asked in. */
    private val answers = MutableStateFlow<Map<String, Asked>>(emptyMap())

    /** An answer to `status`, asked in the join of [join]. A row shows it only in that join. */
    private class Asked(val join: Pair<SyncId?, SyncId?>, val answer: CourierAnswer<SyncStatus>?)

    /** Whether the last status of each app that this screen saw said that sync is on, by package name. */
    private val seenOn = ConcurrentHashMap<String, SeenOn>()

    /** What the last status of an app said about sync being on, in the join of [server] and [device]. */
    private data class SeenOn(val server: SyncId?, val device: SyncId?, val on: Boolean)
    private val found = MutableStateFlow<FoundApps?>(null)
    private val flags = MutableStateFlow(Flags())
    private val now = MutableStateFlow(services.clock.nowMillis())

    /** The apps Sync found, those that pass and those that fail only the comparison of certificates. */
    private class FoundApps(val passed: List<CourierApp>, val signedOtherwise: List<CourierApp>)

    /** [comparing]: the apps whose `compare` goes, until their next `status` is in. */
    private data class Flags(val runRefused: Boolean = false, val notSaved: Boolean = false, val comparing: Set<String> = emptySet())

    /** The `status` asks of each app, so that an answer older than the one shown is dropped. */
    private val statusAsks = StatusAsks()

    /** One refresh at a time. One asked for while one goes runs after it, once. */
    private var refreshing = false
    private var again = false

    /** What Apps shows. */
    val state: StateFlow<AppsScreen> = combine(
        combine(services.store.state, services.run.isRunning, services.run.now) { state, running, progress -> Triple(state, running, progress) },
        answers,
        found,
        flags,
        now,
    ) { (state, running, progress), answers, found, flags, now ->
        AppsScreen(
            device = deviceLine(state, running, now),
            running = running,
            state = state,
            rows = found?.let { rows(it, answers, state, progress, now) }?.map { row ->
                if (row.app.packageName in flags.comparing) row.copy(canCompare = false) else row
            },
            runRefused = flags.runRefused,
            notSaved = flags.notSaved,
            now = now,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AppsScreen(state = services.store.now(), now = now.value))

    init {
        // A new join, after Leave or Join again, is asked for its status by the screen: Apps shows again only after the
        // join steps, and asks when it opens. Answers of the earlier join are not shown in it (rows).
        viewModelScope.launch {
            var wasRunning = services.run.isRunning.value
            services.run.isRunning.collect { running ->
                // A run goes, so Android no longer refuses one: "Could not start a run." is no longer true.
                if (running) flags.update { it.copy(runRefused = false) }
                // A run that ended changed what the apps have to do.
                if (wasRunning && !running) refresh()
                wasRunning = running
            }
        }
        viewModelScope.launch {
            while (true) {
                wait(MINUTE_MILLIS - services.clock.nowMillis().mod(MINUTE_MILLIS))
                now.value = services.clock.nowMillis()
            }
        }
    }

    /** Apps comes to the front: the clock is read again, and each app that a run is not serving is asked for its `status`. */
    fun refresh() {
        now.value = services.clock.nowMillis()
        if (refreshing) {
            // A run may have ended meanwhile: its app, which this refresh skipped, is asked next.
            again = true
            return
        }
        refreshing = true
        again = false
        viewModelScope.launch {
            try {
                withContext(work) {
                    val apps = services.couriers.find()
                    found.value = FoundApps(apps.passed, apps.signedOtherwise)
                    apps.passed.forEach { app ->
                        if (services.run.now.value?.app == app.name.value) return@forEach
                        askStatus(app)
                    }
                    // An app that is gone keeps no answer, and nothing of what it said.
                    answers.update { all -> all.filterKeys { name -> apps.passed.any { it.packageName == name } } }
                    seenOn.keys.retainAll(apps.passed.map { it.packageName }.toSet())
                }
            } finally {
                refreshing = false
            }
            if (again) refresh()
        }
    }

    /**
     * Asks [app] for its `status` and keeps the answer, in the join it was
     * asked in. An answer that comes after Leave and a new join is of the
     * join before, and is dropped: the next refresh asks again.
     */
    private fun askStatus(app: CourierApp) {
        val asked = joinNow()
        val number = statusAsks.start(app.packageName)
        val answer = services.statusOf(app)
        // An answer that took longer than a later ask's, such as the one right after Compare, is of before it: dropped.
        synchronized(statusAsks) {
            if (joinNow() == asked && statusAsks.take(app.packageName, number)) record(app.packageName, answer, asked)
        }
    }

    /** The `status` asks of each app, numbered in the order they start, and the latest whose answer a row shows. */
    private class StatusAsks {
        private val started = mutableMapOf<String, Long>()
        private val shown = mutableMapOf<String, Long>()

        @Synchronized
        fun start(app: String): Long = ((started[app] ?: 0L) + 1).also { started[app] = it }

        /** True when no later ask of [app] has its answer shown: the answer of ask [number] is then the one shown. */
        @Synchronized
        fun take(app: String, number: Long): Boolean {
            if (number < (shown[app] ?: 0L)) return false
            shown[app] = number
            return true
        }
    }

    /** The server ID and device ID of the join stored now. */
    private fun joinNow(): Pair<SyncId?, SyncId?> = services.store.now().let { it.serverId to it.deviceId }

    /**
     * Keeps [answer] for the row of [packageName], and what a status said
     * last about sync being on, in [join]: no answer after a status that
     * said so is "Open Water once" (docs/apps/sync/spec.md, "Apps", point 5).
     */
    private fun record(packageName: String, answer: CourierAnswer<SyncStatus>?, join: Pair<SyncId?, SyncId?>) {
        when (answer) {
            is CourierAnswer.Done -> seenOn[packageName] = SeenOn(join.first, join.second, answer.value.isOn)
            is CourierAnswer.Refused -> if (answer.refusal == Refusal.OFF) seenOn[packageName] = SeenOn(join.first, join.second, false)
            CourierAnswer.NoAnswer, null -> Unit
        }
        answers.update { it + (packageName to Asked(join, answer)) }
    }

    /**
     * **Sync now**. While a run goes it does nothing, and once sync stopped
     * too: a stop cancelled the jobs, and a run would do nothing.
     */
    fun syncNow() {
        if (services.run.isRunning.value || services.store.now().stage != Stage.JOINED) return
        viewModelScope.launch {
            val asked = withContext(work) { services.syncNow() }
            flags.update { it.copy(runRefused = !asked) }
        }
    }

    /** **Try again** of a problem. */
    fun tryAgain() {
        viewModelScope.launch {
            val asked = withContext(work) { services.tryAgain() }
            flags.update { it.copy(runRefused = !asked) }
        }
    }

    /**
     * **Compare** in the question of an app's dialog. One `compare` at a
     * time: the press does nothing while one goes for that app, or when its
     * row no longer offers it. The app's `status` is asked right after, so
     * its row shows the comparison before the button could come back.
     */
    fun compare(app: CourierApp) {
        val name = app.packageName
        val row = state.value.rows?.firstOrNull { it.app.packageName == name }
        if (row == null || !row.canCompare || name in flags.value.comparing) return
        flags.update { it.copy(comparing = it.comparing + name) }
        val pressedIn = joinNow()
        viewModelScope.launch {
            val result = withContext(work) {
                // Sync stopped, or the join changed, since the press: no comparison for a join that no run can serve.
                val same = services.store.now().stage == Stage.JOINED && joinNow() == pressedIn
                if (same) services.compare(app).also { askStatus(app) } else null
            }
            flags.update {
                // Only a run that Android took or refused says anything new of runs; a compare that asked for none keeps the line.
                val refused = when (result) {
                    CompareResult.RUN_REFUSED -> true
                    CompareResult.STARTED -> false
                    CompareResult.NOT_TAKEN, null -> it.runRefused
                }
                it.copy(runRefused = refused, comparing = it.comparing - name)
            }
        }
    }

    /** **Done** of a line to delete a setup code. */
    fun setupCodeDeleted(address: String) {
        val made = services.join.setupCodesMade(address)
        viewModelScope.launch {
            val saved = withContext(work) { services.join.setupCodeDeleted(address, made) }
            flags.update { it.copy(notSaved = !saved) }
        }
    }

    /** The screen showed "Sync could not save. Try again." */
    fun notSavedShown() {
        flags.update { it.copy(notSaved = false) }
    }

    /** "Sync could not save. Try again.", for an action of Apps that another model does, such as **Join again**. */
    fun showNotSaved() {
        flags.update { it.copy(notSaved = true) }
    }

    private fun deviceLine(state: SyncState, running: Boolean, now: Long): DeviceLine {
        problemOf(state, now)?.let { return DeviceLine.Problem(it) }
        if (running) return DeviceLine.Syncing
        return state.syncedAt?.let(DeviceLine::Synced) ?: DeviceLine.NotSynced
    }

    private fun rows(found: FoundApps, answers: Map<String, Asked>, state: SyncState, progress: RunProgress?, now: Long): List<AppRow> {
        val join = state.serverId to state.deviceId
        val metered = services.network.isMetered()
        val rows = found.passed.map { app ->
            val seen = seenOn[app.packageName]?.takeIf { it.server == state.serverId && it.device == state.deviceId }
            // An answer of another join, before Leave and a new join, says nothing of this one.
            val answer = answers[app.packageName]?.takeIf { it.join == join }?.answer
            rowOf(app, answer, state, progress?.takeIf { it.app == app.name.value }, metered, now, seen?.on == true)
        } + found.signedOtherwise.map { app -> AppRow(app.copy(label = suiteLabel(app)), AppLine.UpdateBoth, passed = false) }
        val collator = Collator.getInstance()
        return rows.sortedWith(compareBy(collator) { row: AppRow -> row.app.label }.thenBy { it.app.packageName })
    }

    companion object {
        /**
         * The name of an app that failed the check of its certificate, from
         * its app name in the suite, as `water` gives "Water": its own label
         * could be any name, such as that of another app.
         */
        fun suiteLabel(app: CourierApp): String = app.name.value.replaceFirstChar { it.titlecase(Locale.ROOT) }

        private const val MINUTE_MILLIS = 60_000L

        /**
         * The row of [app], from its [last] answer to `status` (null when
         * Sync did not ask it), what Sync knows of it in [state], what a run
         * does for it now ([progress]), whether the network is [metered],
         * at [now]. [seenOn] is true when the last status this screen saw
         * said that sync is on. The first line that applies, in the spec's order.
         */
        fun rowOf(
            app: CourierApp,
            last: CourierAnswer<SyncStatus>?,
            state: SyncState,
            progress: RunProgress?,
            metered: Boolean,
            now: Long,
            seenOn: Boolean = false,
        ): AppRow {
            val known = state.app(app.name.value)
            // An app that a run serves now answers the run, with sync on and its keys at hand:
            // an earlier "no answer", refusal or status that said otherwise is over.
            val answer = if (progress != null && last !is CourierAnswer.Done) null else last
            val status = (answer as? CourierAnswer.Done)?.value
            val gate = status?.takeIf { progress == null }
            val running = progress?.let { AppLine.Running(it.step, it.done, it.total) }
            val line: AppLine? = when {
                answer is CourierAnswer.Refused && answer.refusal == Refusal.UPDATE -> AppLine.UpdateBoth
                gate != null && gate.courierVersion != Courier.VERSION -> AppLine.UpdateBoth
                answer is CourierAnswer.NoAnswer -> if (known.on || seenOn) AppLine.OpenOnce else AppLine.NoAnswer
                answer is CourierAnswer.Refused && answer.refusal == Refusal.OFF -> AppLine.Off
                gate != null && !gate.isOn -> AppLine.Off
                answer is CourierAnswer.Refused -> AppLine.CannotUseKeys
                gate != null && !gate.canSyncNow -> AppLine.CannotUseKeys
                status != null && status.sendBlock != SendBlock.NONE -> AppLine.Blocked(status.sendBlock)
                running != null -> running
                status == null -> null
                known.failed > 0 -> AppLine.ItemFailed
                status.hasStreamsToMove && !state.filesOnMobile && metered -> AppLine.FilesWaitForWifi
                status.comparison != ComparisonState.NONE && comparisonsWait(state, now) -> AppLine.ComparisonWaits(state.dayWaitUntil ?: 0)
                status.comparison != ComparisonState.NONE -> AppLine.Comparing
                status.hasOrdinaryChanges || status.hasComparisonRecords -> AppLine.HasChanges
                status.hasStreamsToMove -> AppLine.HasFiles
                else -> AppLine.UpToDate
            }
            val counts = status?.counts
            return AppRow(
                app = app,
                line = line,
                skipped = counts?.let { it.anotherRecoveryKey + it.damaged + it.newer + it.notValid } ?: 0,
                notSent = counts?.let { it.tooLarge + it.refusedByTheServer } ?: 0,
                filesMismatched = counts?.wrongStreams ?: 0,
                goodAt = known.goodAt,
                // Only while this phone is joined: a stopped phone serves no comparison. Not while a run compares it either,
                // over a status from before: a compare would start the comparison again.
                canCompare = state.stage == Stage.JOINED && status != null && status.courierVersion == Courier.VERSION && status.isOn &&
                    status.canSyncNow && status.comparison == ComparisonState.NONE && progress?.step != RunStep.COMPARING,
            )
        }

        /** `07 01` holds: only the batches of a comparison wait, until 00:00 UTC. */
        private fun comparisonsWait(state: SyncState, now: Long): Boolean {
            val until = state.dayWaitUntil ?: return false
            return state.dayWait == DayWait.COMPARISONS && now < until && until - now <= SyncRun.DAY_MILLIS
        }
    }
}
