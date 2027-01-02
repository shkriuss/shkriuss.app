package app.shkriuss.core.backup

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import app.shkriuss.core.crypto.KeyId
import app.shkriuss.core.testing.tap
import java.time.LocalDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/**
 * The words of each dialog of a backup and a restore, to the letter, in an
 * app named "Lists" that counts lists, and what its buttons do. No screen,
 * no key and no file is needed: a test gives the step. [BackupFlowTest]
 * has the way from one step to the next.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BackupWordsTest {
    private val compose = createAndroidComposeRule<ComponentActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(PlainActivity()).around(compose)

    private var step by mutableStateOf<BackupStep?>(null)
    private var restores = 0
    private var stops = 0
    private var closes = 0

    /** Shows the dialog of [step], on a phone that shows times as in "14:05", or with [clock] "12" as in "2:05 PM". */
    private fun show(clock: String = "24", words: BackupWords = LISTS, hasLargeFiles: Boolean = false) {
        Settings.System.putString(RuntimeEnvironment.getApplication().contentResolver, Settings.System.TIME_12_24, clock)
        compose.setContent {
            WithLists { BackupDialog(step, words, onRestore = { restores++ }, onStop = { stops++ }, onClose = { closes++ }, hasLargeFiles) }
        }
    }

    private fun showStep(next: BackupStep?) {
        step = next
        compose.waitForIdle()
    }

    private fun assertDialogs(count: Int) = compose.onAllNodes(isDialog()).assertCountEquals(count)

    private fun assertButtons(vararg buttons: String) {
        compose.onAllNodes(hasClickAction()).assertCountEquals(buttons.size)
        buttons.forEach { compose.onNode(hasText(it) and hasClickAction()).assertExists() }
    }

    @Test
    fun withNothingToSayNoDialogShows() {
        show()

        assertDialogs(0)
    }

    @Test
    fun eachEndHasItsTitleItsTextAndOneButtonThatClosesIt() = assertEnds(LISTS, ENDS)

    /** Every other end reads as in an app without files. */
    @Test
    fun inAnAppThatStoresFilesTheEndsSayWhatHappenedToThemToo() =
        assertEnds(LISTS_WITH_SCANS, ENDS_WITH_SCANS + ENDS.filterNot { (end) -> end is BackupStep.Written })

    @Test
    fun inAnAppWithLargeFilesAFailedWriteAlsoNamesWhatMemoryCardsRefuse() = assertEnds(LISTS_WITH_SCANS, ENDS_WITH_LARGE_SCANS, hasLargeFiles = true)

    private fun assertEnds(words: BackupWords, ends: List<Triple<BackupStep, String, String>>, hasLargeFiles: Boolean = false) {
        show(words = words, hasLargeFiles = hasLargeFiles)
        ends.forEachIndexed { index, (end, title, text) ->
            showStep(end)

            compose.onNode(hasText(title)).assert(isHeading())
            compose.onNode(hasText(text)).assertExists()
            assertButtons("OK")
            compose.tap("OK")
            assertEquals("OK closes: $end", index + 1, closes)
            showStep(null)
            assertDialogs(0)
        }
        assertEquals(0, restores)
    }

    /** An app that wipes must give its text. One that forgot it still says that there is no backup, and what to do about the file. */
    @Test
    fun aFailedWipeWithoutWordsOfTheAppStillSaysThatNoBackupWasWritten() {
        show(words = BackupWords(LISTS.appName, LISTS.counted, files = null))
        showStep(BackupStep.NotWiped)

        compose.onNode(hasText("The backup could not be written")).assert(isHeading())
        compose.onNode(hasText("An unfinished file is never taken for a backup", substring = true)).assertExists()
        assertButtons("OK")
    }

    @Test
    fun whileTheAppWorksTheDialogHasNoButtonAndBackDoesNotCloseIt() {
        show()
        listOf(
            BackupStep.Writing() to "Writing the backup",
            BackupStep.Checking() to "Checking the backup",
            BackupStep.Restoring() to "Restoring the backup",
        ).forEach { (work, words) ->
            showStep(work)

            compose.onNode(hasText(words)).assertExists()
            assertButtons()
            pressBack()
            assertDialogs(1)
        }
        assertEquals(0, closes)
    }

    /** The circle while the total is not known, then a bar with the percent under it. */
    @Test
    fun inAnAppThatStoresFilesTheWorkShowsItsPercent() {
        show(words = LISTS_WITH_SCANS)
        listOf(
            BackupStep.CheckingFiles() to "Checking your scans",
            BackupStep.CheckingFiles(0) to "Checking your scans",
            BackupStep.Writing(7) to "Writing the backup",
            BackupStep.Checking(99) to "Checking the backup",
            BackupStep.Restoring(100) to "Restoring the backup",
        ).forEach { (work, words) ->
            showStep(work)

            compose.onNode(hasText(words)).assertExists()
            val percents = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).fetchSemanticsNodes()
                .map { it.config[SemanticsProperties.StateDescription] }
            assertEquals(words, listOfNotNull(work.percent?.let { "$it%" }), percents)
            assertButtons()
            pressBack()
            assertDialogs(1)
        }
        assertEquals(0, closes)
    }

    /** A tap by mistake must not end the work of an hour: only the button does. */
    @Test
    fun whileTheWorkCanBeStoppedTheDialogHasStopAndBackDoesNothing() {
        show(words = LISTS_WITH_SCANS, hasLargeFiles = true)
        listOf(
            BackupStep.Writing(canStop = true) to "Writing the backup",
            BackupStep.Writing(29, canStop = true) to "Writing the backup",
            BackupStep.Checking(99, canStop = true) to "Checking the backup",
            BackupStep.Restoring(7, canStop = true) to "Restoring the backup",
        ).forEachIndexed { index, (work, words) ->
            showStep(work)

            compose.onNode(hasText(words)).assert(isHeading())
            val percents = compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.StateDescription)).fetchSemanticsNodes()
                .map { it.config[SemanticsProperties.StateDescription] }
            assertEquals(words, listOfNotNull(work.percent?.let { "$it%" }), percents)
            assertButtons("Stop")
            pressBack()
            assertEquals(index, stops)
            compose.tap("Stop")
            assertEquals(index + 1, stops)
            assertDialogs(1)
        }
        assertEquals("what stopped says so itself", 0, closes)
    }

    /** The start and the end of writing take a moment, and the button stays. Once a restore writes, there is none. */
    @Test
    fun whatCannotBeStoppedNowHasNoButtonThatWorks() {
        show(words = LISTS_WITH_SCANS, hasLargeFiles = true)
        listOf(BackupStep.Writing(), BackupStep.Writing(100)).forEach { work ->
            showStep(work)
            compose.onNode(hasText("Stop")).assertIsNotEnabled()
        }

        listOf(BackupStep.CheckingFiles(50) to "Checking your scans", BackupStep.Restoring(100) to "Restoring the backup").forEach { (work, words) ->
            showStep(work)
            compose.onNode(hasText(words)).assertExists()
            assertButtons()
        }
        assertEquals(0, stops)
    }

    @Test
    fun inAnAppThatStoresFilesTheQuestionCountsThemToo() {
        show(words = LISTS_WITH_SCANS)
        listOf(
            questionWith(1, scans = 1) to "It holds 1 list and 1 scan.",
            questionWith(42, scans = 1_250) to "It holds 42 lists and 1,250 scans.",
            questionWith(2) to "It holds 2 lists and 0 scans.",
        ).forEach { (question, holds) ->
            showStep(question)

            val text = "Made on November 13, 2026, 14:05. $holds A restore cannot undo a deletion or an edit you made after the backup."
            compose.onNode(hasText(text)).assertExists()
            assertButtons("Cancel", "Restore")
        }
    }

    /** In an app such as Drive the files are what the user counts. */
    @Test
    fun anAppCanNameItsFilesFirst() {
        val resources = ListsResources(RuntimeEnvironment.getApplication().resources)
        val scans = checkNotNull(LISTS_WITH_SCANS.files)
        val first = BackupFileWords(scans.counted, scans.checking, scans.leftOut, scans.stillMoving, scans.notMovedIn, first = true)
        val format = BackupWordsFormat(resources, Locale.UK, is24Hour = true)

        assertEquals("1,204 scans and 1 list", format.holds(BackupWords(LISTS.appName, LISTS.counted, files = first), count = 1, files = 1_204))
        assertEquals("1 list and 1,204 scans", format.holds(LISTS_WITH_SCANS, count = 1, files = 1_204))
    }

    @Test
    fun theQuestionSaysWhenTheBackupWasMadeAndHowManyRecordsItHolds() {
        show()
        // The test's phone is set to American English.
        listOf(
            0L to "Made on November 13, 2026, 14:05. It holds 0 lists.",
            1L to "Made on November 13, 2026, 14:05. It holds 1 list.",
            1_250L to "Made on November 13, 2026, 14:05. It holds 1,250 lists.",
        ).forEach { (lists, facts) ->
            showStep(questionWith(lists))

            compose.onNode(hasText("Restore this backup?")).assert(isHeading())
            compose.onNode(hasText("$facts A restore cannot undo a deletion or an edit you made after the backup.")).assertExists()
            assertButtons("Cancel", "Restore")
        }
    }

    @Test
    fun restoreLeavesTheQuestionUntilTheNextStepShows() {
        show()
        showStep(questionWith(2))

        compose.tap("Restore")

        assertEquals(1, restores)
        assertEquals("the restore closes it, not the button", 0, closes)
        assertDialogs(1)
        showStep(BackupStep.Restoring())
        compose.onNode(hasText("Restore this backup?")).assertDoesNotExist()
        compose.onNode(hasText("Restoring the backup")).assertExists()
    }

    @Test
    fun cancelAndBackCloseTheQuestionAndRestoreNothing() {
        show()
        showStep(questionWith(2))
        compose.tap("Cancel")
        assertEquals(1, closes)

        showStep(null)
        showStep(questionWith(2))
        pressBack()

        assertEquals(2, closes)
        assertEquals(0, restores)
    }

    /** Back while a dialog shows: it goes to the dialog's window. */
    private fun pressBack() {
        val window = ShadowDialog.getLatestDialog() as ComponentDialog
        compose.runOnUiThread { window.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test
    @Config(qualifiers = "de-rDE")
    fun aDialogFollowsTheLanguageAndTheClockOfThePhone() {
        show(clock = "12")

        showStep(questionWith(1_250))

        // Android may put a narrow space before "PM".
        val text = compose.onNode(hasText("Made on", substring = true)).fetchSemanticsNode().config[SemanticsProperties.Text].single().text
        assertEquals("Made on 13. November 2026, 2:05 PM. It holds 1.250 lists.", text.replace('\u202f', ' ').substringBefore(" A restore"))
    }

    @Test
    fun datesTimesAndNumbersFollowThePhone() {
        val resources = ListsResources(RuntimeEnvironment.getApplication().resources)
        val made = LocalDateTime.of(2026, 11, 13, 14, 5)
        val uk = BackupWordsFormat(resources, Locale.UK, is24Hour = true)
        val us = BackupWordsFormat(resources, Locale.US, is24Hour = false)

        assertEquals("13 November 2026, 14:05", uk.madeAt(made))
        assertEquals("November 13, 2026, 2:05 PM", us.madeAt(made).replace('\u202f', ' '))
        assertEquals("1,250 lists", uk.counted(LISTS.counted, 1_250))
        assertEquals("1.250 lists", BackupWordsFormat(resources, Locale.GERMANY, is24Hour = true).counted(LISTS.counted, 1_250))
        assertEquals("more than the quantity of a plural can say", "4,294,967,297 lists", uk.counted(LISTS.counted, 4_294_967_297))
    }

    /** The user frees what the dialog says, and it is enough. */
    @Test
    fun theRoomToMakeIsRoundedUpToTwoDigits() {
        val format = BackupWordsFormat(ListsResources(RuntimeEnvironment.getApplication().resources), Locale.UK, is24Hour = true)

        val shown = listOf(1L, 99L, 101L, 999_999L, 12_000_000_000, 12_000_000_001, 12_999_999_999, 99_000_000_001, 1_234_567_890)

        assertEquals(listOf("1 B", "99 B", "110 B", "1 MB", "12 GB", "13 GB", "13 GB", "100 GB", "1.3 GB"), shown.map(format::toFree))
        assertTrue("a storage app can name any length", format.toFree(Long.MAX_VALUE).endsWith(" GB"))
    }

    /** Android's settings do not offer Toki Pona, and `java.time` refuses its patterns. */
    @Test
    fun aLanguageThatNoSettingOffersHasItsTimesToo() {
        val tokiPona = BackupWordsFormat(ListsResources(RuntimeEnvironment.getApplication().resources), Locale.forLanguageTag("tok"), is24Hour = true)

        assertTrue(tokiPona.madeAt(LocalDateTime.of(2026, 11, 13, 14, 5)).endsWith(", #14:05"))
    }

    private companion object {
        fun questionWith(lists: Long, scans: Long = 0) = BackupStep.Question(
            LocalDateTime.of(2026, 11, 13, 14, 5),
            lists,
            BackupSummary(dataVersion = 1, madeAt = 1, records = lists + scans, files = scans, notDeleted = mapOf("list" to lists)),
        )

        /** Each end that an app without files never has, or that reads differently there. */
        val ENDS_WITH_SCANS: List<Triple<BackupStep, String, String>> = listOf(
            Triple(BackupStep.Written(1, files = 1), "Backup written", "The backup is written and checked. It holds 1 list and 1 scan."),
            Triple(BackupStep.Written(2), "Backup written", "The backup is written and checked. It holds 2 lists and 0 scans."),
            Triple(
                BackupStep.Written(1_250, files = 12, leftOut = 1),
                "Backup written",
                "The backup is written and checked. It holds 1,250 lists and 12 scans. 1 scan is not in this backup.",
            ),
            Triple(
                BackupStep.Written(2, files = 0, leftOut = 1_250),
                "Backup written",
                "The backup is written and checked. It holds 2 lists and 0 scans. 1,250 scans are not in this backup.",
            ),
            Triple(
                BackupStep.WrittenNotChecked(leftOut = 2),
                "Backup written, not checked",
                "The backup is written. Lists could not read the file again to check it. To check it, choose Restore a backup, pick the file, " +
                    "and cancel at the question. 2 scans are not in this backup.",
            ),
            Triple(BackupStep.FilesStillMoving, "No backup was made", "Lists cannot move some scans yet."),
            Triple(BackupStep.RestoredFilesLeft, "Backup restored", "For every record, the newest edit stays. Some scans did not come in."),
        )

        /** Each end that only an app with large files has, or that reads differently there. */
        val ENDS_WITH_LARGE_SCANS: List<Triple<BackupStep, String, String>> = listOf(
            Triple(
                BackupStep.NotWritten,
                "The backup could not be written",
                "Writing the file failed, for example because the storage is full. An unfinished file is never taken for a backup, and you can " +
                    "delete it. If you saved over an older backup, check that file with Restore a backup first. " +
                    "Some memory cards take no file over 4 GB.",
            ),
            Triple(
                BackupStep.Stopped,
                "Backup stopped",
                "No backup was made. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, " +
                    "check that file with Restore a backup first.",
            ),
            Triple(BackupStep.RestoreStopped, "Restore stopped", "Nothing in Lists has changed."),
            Triple(
                BackupStep.RestoredKeepBackup,
                "Backup restored",
                "For every record, the newest edit stays. The phone could not confirm that everything is saved. Keep the backup for now.",
            ),
            Triple(
                BackupStep.NotEnoughRoom(12_345_678_901, questionWith(1_250, 12)),
                "Not enough room on the phone",
                "The backup is whole. It was made on November 13, 2026, 14:05, and holds 1,250 lists and 12 scans. A restore needs free room for " +
                    "about the size of the backup. Free 13 GB more, then try again. Nothing in Lists has changed.",
            ),
        )

        /** Each way a backup or a restore can end, with the title and the text of its dialog. */
        val ENDS: List<Triple<BackupStep, String, String>> = listOf(
            Triple(BackupStep.Written(1), "Backup written", "The backup is written and checked. It holds 1 list."),
            Triple(BackupStep.Written(1_250), "Backup written", "The backup is written and checked. It holds 1,250 lists."),
            Triple(
                BackupStep.WrittenNotUsable,
                "This backup cannot be used",
                "Lists wrote the file, but could not read it back as a whole backup. Make the backup again, in another place.",
            ),
            Triple(
                BackupStep.WrittenNotChecked(),
                "Backup written, not checked",
                "The backup is written. Lists could not read the file again to check it. To check it, choose Restore a backup, pick the file, " +
                    "and cancel at the question.",
            ),
            Triple(
                BackupStep.NotWritten,
                "The backup could not be written",
                "Writing the file failed, for example because the storage is full. An unfinished file is never taken for a backup, and you can " +
                    "delete it. If you saved over an older backup, check that file with Restore a backup first.",
            ),
            Triple(BackupStep.NotWiped, "The backup could not be written", "Lists could not finish deleting some lists first."),
            Triple(
                BackupStep.NotFinished,
                "The backup was not finished",
                "Lists may have been closed before the backup was done. Make it again. An unfinished file is never taken for a backup, and you can " +
                    "delete it. If you saved over an older backup, check that file with Restore a backup first.",
            ),
            Triple(
                BackupStep.NoKeys,
                "No backup was made",
                "Lists cannot use its keys now. Open Recovery key in Settings, then try again. An unfinished file is never taken for a backup, " +
                    "and you can delete it. If you saved over an older backup, check that file with Restore a backup first.",
            ),
            Triple(BackupStep.Restored, "Backup restored", "For every record, the newest edit stays."),
            Triple(
                BackupStep.RestoreNotFinished,
                "The restore was not finished",
                "Lists may have been closed before the restore was done. Restore the same backup again. For every record, the newest edit stays.",
            ),
            Triple(
                BackupStep.Refused(BackupAnswer.NotABackup),
                "Not a backup",
                "The file is something else, for example a photo. Pick the backup file. Nothing in Lists has changed.",
            ),
            Triple(
                BackupStep.Refused(BackupAnswer.NewerVersion),
                "Made by a newer version of Lists",
                "The backup comes from a newer version of Lists than the one on this phone. Update Lists, then restore. Nothing in Lists has changed.",
            ),
            Triple(
                BackupStep.Refused(BackupAnswer.OtherApp("notes")),
                "Backup of another app",
                "This is a backup of the app “notes”. Open the app the backup is from. Nothing in Lists has changed.",
            ),
            Triple(
                BackupStep.Refused(BackupAnswer.OtherRecoveryKey(KeyId(0x0a1b2c3d))),
                "Needs another recovery key",
                "The backup was made with other recovery words than Lists has. The short name of the key it needs is 0a1b2c3d. Restore it in an " +
                    "app that is set up with those words. Nothing in Lists has changed.",
            ),
            Triple(
                BackupStep.Refused(BackupAnswer.NoKeysNow),
                "No keys",
                "Lists is not set up with a recovery key yet, or the phone was locked. Set up the recovery key, unlock the phone, and try again. " +
                    "Nothing in Lists has changed.",
            ),
            Triple(
                BackupStep.Refused(BackupAnswer.Damaged),
                "Damaged or changed",
                "The file is cut short or was changed. Use another copy of the backup. Nothing in Lists has changed.",
            ),
            Triple(BackupStep.NotRead, "The file could not be read", "Nothing in Lists has changed. Try again."),
            Triple(
                BackupStep.NoRoom,
                "Not enough room on the phone",
                "A restore needs free room for about the size of the backup. Nothing in Lists has changed.",
            ),
            Triple(
                BackupStep.Unreadable,
                "Lists cannot read this backup",
                "It holds something this version of Lists cannot read. Nothing in Lists has changed.",
            ),
        )
    }
}
