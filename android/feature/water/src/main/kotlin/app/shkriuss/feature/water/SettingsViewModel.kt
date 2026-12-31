package app.shkriuss.feature.water

import android.database.SQLException
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus

/**
 * What the sections "Drinking" and "Reminders" of Settings show
 * (docs/apps/water/spec.md, "Settings screen"). The reminder line under
 * the hours is [RemindersViewModel]'s, shared with Today. What "Backup"
 * and "Security" show is `KeysViewModel`'s, of `core/security`.
 */
data class SettingsScreen(
    /** False until a read of the database worked. */
    val loaded: Boolean,
    /**
     * True while the database cannot be read: "Could not open your drinks."
     * in place of the sections Drinking and Reminders. It is read again
     * until that works. The settings and the goal stay as they were read
     * last, so a dialog that is open goes on in its unit.
     */
    val failed: Boolean = false,
    /** The settings in use. */
    val settings: WaterSettings = WaterSettings(),
    /** The goal of today, in millilitres. It follows the date. */
    val goalMl: Int = GoalRules.DEFAULT_GOAL_ML,
    /** The snackbar after a change that the database refused, while it shows. */
    val notSaved: SettingNotSaved? = null,
) {
    /** True when no reminder fits between "From" and "Until": a line says so. It blocks nothing. */
    val noReminderFits: Boolean
        get() = !settings.reminderFits
}

/**
 * "Could not save the setting. Try again.": a change of a setting that the
 * database refused, as on a full disk. The old value stays. Each refusal
 * is equal only to itself, so a second one shows again.
 */
class SettingNotSaved

/**
 * The ViewModel of Settings. A change takes effect at once: there is no
 * Save button. Each change checks what was typed first and says whether it
 * was taken, so that the dialog can name what is wrong and keep the old
 * value. A change that the database refuses keeps the old value too, and
 * the screen says so. The goal it shows and the goal it saves are those of
 * the date of [today], the one source of today's date.
 */
class SettingsViewModel(
    private val repository: WaterRepository,
    private val today: WaterToday,
    private val work: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    private val notSaved = MutableStateFlow<SettingNotSaved?>(null)

    /** What the screen shows. */
    val state: StateFlow<SettingsScreen> = combine(repository.settings(), repository.goals(), today.date, ::Triple)
        .runningFold(SettingsScreen(loaded = false)) { before, (readSettings, readGoals, dateToday) ->
            val settings = readSettings.getOrNull()
            val goals = readGoals.getOrNull()
            if (settings == null || goals == null) {
                before.copy(failed = true)
            } else {
                SettingsScreen(loaded = true, settings = settings, goalMl = goals.goalOf(dateToday.asWaterDay()))
            }
        }.combine(notSaved) { screen, shown -> screen.copy(notSaved = shown) }
        .stateIn(viewModelScope + work, SharingStarted.Eagerly, SettingsScreen(loaded = false))

    private val settings: WaterSettings get() = state.value.settings

    /** The write this screen started last. The next one waits for it ([inOrder]). The screen calls from the main thread only. */
    private var lastWrite: Job? = null

    /**
     * The daily goal dialog: [text] in [unit]. False if it is not a whole
     * number from 500 to 10,000 ml (17 to 338 fl oz): then the field says
     * "Enter a goal from 500 to 10,000 ml." in that unit, and nothing is
     * written. The new goal counts from today. Past days keep theirs.
     *
     * [unit] is the one the dialog opened with. Sync can change the unit
     * of the settings while the dialog is open, and a number typed as
     * fluid ounces must not be read as millilitres.
     *
     * [openedMl] is the goal the dialog opened with. A field that still
     * shows it was not changed, and nothing is written ([amountOf]), also
     * if today's goal is another one by now, because the date changed
     * while the dialog was open.
     */
    fun setGoal(text: String, openedMl: Int, unit: WaterUnit): Boolean {
        val amount = amountOf(text, openedMl, unit, unit.goalLimits) ?: return false
        if (amount != openedMl) {
            // The day of the press: the write can wait for one before it, and midnight can pass meanwhile.
            val day = today.date.value
            inOrder { repository.setGoal(day, amount) }
        }
        return true
    }

    /** The unit dialog. Quick amounts that are still the defaults become those of the new unit. */
    fun setUnit(unit: WaterUnit) = change { SettingsRules.withUnit(it, unit) }

    /**
     * The quick amounts dialog: three [texts] in [unit], the one the dialog
     * opened with as in [setGoal], first to third. Returns the places (0 to
     * 2) of the fields that are not a whole number from 1 to 3,000 ml (1 to
     * 101 fl oz). Only if it is empty are the amounts written. [openedMl]
     * are the three amounts the dialog opened with. A field that still
     * shows its amount was not changed ([amountOf]): the stored amount
     * stays, also if sync brought another one while the dialog was open.
     */
    fun setQuickAmounts(texts: List<String>, openedMl: List<Int>, unit: WaterUnit): List<Int> {
        require(texts.size == 3 && openedMl.size == 3) { "Three quick amounts" }
        val amounts = texts.mapIndexed { place, text -> amountOf(text, openedMl[place], unit, unit.drinkLimits) }
        val wrong = amounts.indices.filter { amounts[it] == null }
        if (wrong.isEmpty()) {
            change { current ->
                val (first, second, third) = current.quickAmountsMl.mapIndexed { place, stored ->
                    amounts[place]!!.takeIf { it != openedMl[place] } ?: stored
                }
                current.copy(cup1Ml = first, cup2Ml = second, cup3Ml = third)
            }
        }
        return wrong
    }

    /**
     * The switch "Remind me to drink". It takes effect at once, and
     * [onSaved] runs once it is stored. Turning it on may start the
     * question for notifications, which
     * [RemindersViewModel.remindersTurnedOn] decides. A switch that could
     * not be stored must not ask.
     */
    fun setRemindersOn(on: Boolean, onSaved: () -> Unit = {}) = inOrder {
        repository.changeSettings { it.copy(remindersOn = on) }
        onSaved()
    }

    /** "Every": one of [SettingsRules.INTERVALS]. It can be changed while reminders are off. */
    fun setInterval(minutes: Int) {
        require(minutes in SettingsRules.INTERVALS) { "One of the six intervals" }
        change { it.copy(intervalMinutes = minutes) }
    }

    /**
     * "From". False if "Until" would then be less than 30 minutes after it:
     * the dialog says "Until must be at least 30 minutes after From." and
     * the old time stays, as for a change of "Until" (spec, "Settings
     * screen").
     */
    fun setFrom(minute: Int): Boolean {
        if (!SettingsRules.hoursAllowed(minute, settings.untilMinute)) return false
        change { current -> current.copy(fromMinute = minute).takeIf(SettingsRules::isValid) ?: current }
        return true
    }

    /** "Until". False if it is less than 30 minutes after "From": the old time stays. */
    fun setUntil(minute: Int): Boolean {
        if (!SettingsRules.hoursAllowed(settings.fromMinute, minute)) return false
        change { current -> current.copy(untilMinute = minute).takeIf(SettingsRules::isValid) ?: current }
        return true
    }

    /**
     * The amount in millilitres that a field of a dialog holds, or null if
     * it is refused. A field that still shows [openedMl], the stored amount
     * the dialog opened with, keeps it, as the drink sheet does. In fluid
     * ounces the text is rounded: 2,000 ml shows as 68 fl oz, and 68 fl oz
     * read anew would be 2,011 ml.
     */
    private fun amountOf(text: String, openedMl: Int, unit: WaterUnit, limits: IntRange): Int? =
        if (text.trim() == AmountInput.textOf(openedMl, unit)) openedMl else AmountInput.millilitres(text, unit, limits)

    /**
     * Writes [change] of the settings in use. The hours are checked again
     * against the stored settings, in case they changed since this screen
     * read them: a change that no longer fits keeps them as they are.
     */
    private fun change(change: (WaterSettings) -> WaterSettings) {
        inOrder { repository.changeSettings(change) }
    }

    /**
     * Starts [write] once every write this screen started before it has
     * ended. Each write is a coroutine of its own, and nothing else keeps
     * two of them in line: on a busy phone a change made an instant after
     * another could reach the database first, and the older change would
     * then be the one that stays. If the database refuses [write], the old
     * value stays, and the snackbar says so.
     */
    private fun inOrder(write: suspend () -> Unit) {
        val before = lastWrite
        lastWrite = viewModelScope.launch(work) {
            before?.join()
            try {
                write()
            } catch (_: SQLException) {
                notSaved.value = SettingNotSaved()
            }
        }
    }

    /** The snackbar [shown] went away. A newer one stays. */
    fun notSavedDismissed(shown: SettingNotSaved) {
        notSaved.compareAndSet(shown, null)
    }
}
