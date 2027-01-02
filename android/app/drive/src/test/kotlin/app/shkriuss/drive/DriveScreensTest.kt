package app.shkriuss.drive

import android.app.Application
import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.LayoutDirection
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ApplicationProvider
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.photos.files.FilesPicked
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.readsAs
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.drive.DriveOnPhone
import app.shkriuss.feature.drive.FIRST_LEVEL
import app.shkriuss.feature.drive.R
import app.shkriuss.feature.drive.data.FolderEntity
import java.io.FileInputStream
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * **Files**, one file, and what the menus of an item do, as a user sees
 * them (docs/apps/drive/spec.md, "Files", "Search", "A file", "Naming",
 * "Moving" and "The trash").
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = UnlockedDriveApp::class, qualifiers = PHONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DriveScreensTest : DriveScreenTest() {
    private fun labelsOf(start: String): List<String> = compose.actionsOfRow(start).map { it.label }

    private fun assertNo(matcher: SemanticsMatcher) = compose.onNode(matcher).assertDoesNotExist()

    private val isSelected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)

    private val list = hasScrollToNodeAction()

    // Rows and folders.

    @Test
    fun aRowIsOneItemWithItsActions() {
        aFewThings()
        start()
        compose.waitFor(readsAs("Trips, folder, 3 items"))
        compose.waitFor(readsAs("Receipts, folder, Empty"))
        compose.waitFor(readsAs("Garden.jpg, picture, 3.1 megabytes, added November 16, 2026"))
        assertEquals(listOf("Rename", "Move", "Details", "Move to trash", "Choose"), labelsOf("Trips, "))
        assertEquals(listOf("Save a copy", "Rename", "Move", "Details", "Move to trash", "Choose"), labelsOf("Garden.jpg, "))
        compose.openMenuOfRow("Garden.jpg, ")
        listOf(R.string.drive_save_copy, R.string.drive_rename, R.string.drive_move, R.string.drive_details, R.string.drive_move_to_trash).forEach { shows(words(it)) }
    }

    @Test
    fun aFileThatDoesNotOpenHasNoSaveACopy() {
        removeTheStreamOf(file("Map.pdf", 830_000))
        start()
        compose.waitFor(readsAs("Map.pdf, PDF document, Not on this phone"))
        assertEquals(listOf("Rename", "Move", "Details", "Move to trash", "Choose"), labelsOf("Map.pdf, "))
        compose.openFile("Map.pdf")
        compose.waitFor(hasText("Not on this phone"))
        assertNo(hasText(words(R.string.drive_save_copy)))
    }

    @Test
    fun aTextOpensInDriveAndKeepsItsPlace() {
        fileOf("House rules.txt", houseRules())
        start()
        compose.openFile("House rules.txt")
        compose.waitFor(hasText("House rules") and !isHeading())
        compose.onNode(list).performScrollToNode(hasText("60. ", substring = true))
        shows("60. Close the windows when you leave.")
        assertNo(hasText("House rules") and !isHeading())
        // Drive leaves the screen, which drops the text, and comes back.
        scenario.moveToState(Lifecycle.State.CREATED)
        scenario.moveToState(Lifecycle.State.RESUMED)
        shows("60. Close the windows when you leave.")
        scenario.recreate()
        shows("60. Close the windows when you leave.")
        pressBack()
        compose.row("House rules.txt, ").assertIsDisplayed()
    }

    /** As a program writes it. In one row it would be higher than Android can draw. */
    @Test
    fun aTextOfOneLongLineShowsToItsEnd() {
        fileOf("Data.json", ByteArray(999_999) { 'a'.code.toByte() } + 'z'.code.toByte(), "application/json")
        start()
        compose.openFile("Data.json")
        compose.waitFor(hasText("aaa", substring = true))
        compose.onNode(list).performScrollToNode(hasText("az", substring = true))
        compose.onNode(hasText("az", substring = true)).assertIsDisplayed()
    }

    /** A phone in English, and a file in two languages. */
    @Test
    fun eachLineOfATextGoesInItsOwnDirection() {
        fileOf("Prices.txt", "מחיר: 12.50 - iPhone 15, חדש.\nPrice:\t12.50\n".toByteArray())
        start()
        compose.openFile("Prices.txt")
        compose.waitForText("מחיר", substring = true)
        val hebrew = layoutOf(hasText("מחיר", substring = true))
        val english = layoutOf(hasText("Price:    12.50"))
        // What the text is drawn with. Where its letters are, this answer of TalkBack's works out anew, and not as they are drawn.
        assertEquals(LayoutDirection.Rtl to LayoutDirection.Ltr, hebrew.layoutInput.layoutDirection to english.layoutInput.layoutDirection)
        assertEquals("Each row is as wide as the screen", hebrew.size.width, english.size.width)
    }

    private fun layoutOf(text: SemanticsMatcher): TextLayoutResult = mutableListOf<TextLayoutResult>().also { layouts ->
        compose.runOnUiThread { compose.onNode(text).fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) }
    }.single()

    /** That says nothing against the file: the next tap reads it again. */
    @Test
    fun aTextThatTheStorageDoesNotGiveSaysSo() {
        fileOf("House rules.txt", houseRules())
        start()
        testApp.test.openStream = { throw IOException("The storage does not answer") }
        compose.openFile("House rules.txt")
        compose.waitFor(hasText(words(R.string.drive_cannot_show), substring = true))
        pressBack()
        testApp.test.openStream = ::FileInputStream
        compose.openFile("House rules.txt")
        compose.waitFor(hasText("House rules") and !isHeading())
    }

    @Test
    fun aTextThatDriveCannotShowSaysWhy() {
        file("Messages.txt", 1_000_001, "text/plain")
        file("Empty.txt", 0, "text/plain")
        damageTheStreamOf(fileOf("Notes.json", houseRules(), "application/json"))
        removeTheStreamOf(file("Away.txt", 10, "text/plain"))
        start()
        compose.openFile("Messages.txt")
        shows("Text · 1 MB\nThis file is too large to show in Drive.")
        shows(words(R.string.drive_save_copy))
        pressBack()
        compose.openFile("Empty.txt")
        shows("Text · 0 B")
        pressBack()
        compose.openFile("Away.txt")
        shows("Not on this phone")
        pressBack()
        compose.openFile("Notes.json")
        shows("This file is damaged")
        // What can be saved is before the damage, if anything is.
        shows(words(R.string.drive_save_copy))
    }

    @Test
    fun backGoesFromAFolderToTheOneAboveAndAtLastOutOfDrive() {
        aFewThings()
        start()
        assertFalse(pressBack())
        compose.openFolder("Trips")
        compose.openFolder("Norway")
        compose.waitFor(rowMatcher("Map of the harbour.pdf, "))
        assertTrue(pressBack())
        compose.waitFor(title("Trips"))
        // The arrow of the top bar does the same.
        compose.tap(hasContentDescription(words(app.shkriuss.core.design.R.string.shk_back)))
        compose.waitFor(rowOfFolder("Receipts"))
        assertFalse(pressBack())
    }

    @Test
    fun aFolderKeepsItsPlaceWhileOneInItIsOpenAndStartsAtItsTopWhenItIsOpenedAnew() {
        val many = newFolder("Many")
        repeat(40) { file("File ${it + 100}.pdf", 5, place = many) }
        val last = newFolder("Zoo")
        seed { move(listOf(last), many) }
        start()
        compose.openFolder("Many")
        compose.onNode(list).performScrollToNode(rowMatcher("File 130.pdf"))
        compose.waitForGone(rowOfFolder("Zoo"))
        // A file covers the list, and Trash takes its place. Neither moves it.
        compose.openFile("File 130.pdf")
        pressBack()
        compose.row("File 130.pdf").assertIsDisplayed()
        compose.destination(R.string.drive_trash)
        compose.destination(R.string.drive_files)
        compose.row("File 130.pdf").assertIsDisplayed()
        pressBack()
        compose.openFolder("Many")
        compose.row("Zoo, ").assertIsDisplayed()
    }

    /** The folder above is where the user left it. */
    @Test
    fun theFolderAboveIsStillWhereItWas() {
        repeat(40) { newFolder("Folder ${it + 100}") }
        start()
        compose.onNode(list).performScrollToNode(rowMatcher("Folder 139"))
        compose.openFolder("Folder 139")
        pressBack()
        compose.row("Folder 139").assertIsDisplayed()
    }

    @Test
    fun theOrderHoldsInEveryFolder() {
        aFewThings()
        at(november(20)) { file("Aurora.jpg", 5, "image/jpeg") }
        start()
        fun isAbove(one: String, other: String) = compose.row(one).fetchSemanticsNode().boundsInRoot.top < compose.row(other).fetchSemanticsNode().boundsInRoot.top
        at(november(21)) { file("Zebra.jpg", 5, "image/jpeg") }
        compose.waitFor(rowMatcher("Zebra.jpg"))
        assertTrue(isAbove("Aurora.jpg", "Garden.jpg") && isAbove("Garden.jpg", "Zebra.jpg"))
        compose.openMenu()
        compose.tap(R.string.drive_sort_by)
        compose.onNode(hasText(words(R.string.drive_by_name)) and isSelected).assertExists()
        compose.tap(R.string.drive_newest_first)
        isGone(DIALOG)
        compose.waitForTheWork()
        assertTrue(isAbove("Zebra.jpg", "Aurora.jpg") && isAbove("Aurora.jpg", "Garden.jpg"))
    }

    // The search.

    @Test
    fun aSearchShowsThePlaceAndBackClearsIt() {
        aFewThings()
        start()
        compose.type(R.string.drive_search, "harb")
        compose.waitFor(readsAs("Map of the harbour.pdf, PDF document, 830 kilobytes, added November 16, 2026, Files / Trips / Norway"))
        isGone(rowMatcher("Garden.jpg"))
        compose.type(R.string.drive_search, "nowhere")
        compose.waitForText("No files match “nowhere”.")
        assertTrue(pressBack())
        compose.waitFor(rowMatcher("Garden.jpg"))
        assertNo(hasText("nowhere", substring = true))
    }

    @Test
    fun aFolderThatWasFoundOpens() {
        aFewThings()
        start()
        compose.type(R.string.drive_search, "norway")
        compose.openFolder("Norway")
        compose.waitFor(rowMatcher("Map of the harbour.pdf, "))
        pressBack()
        compose.waitFor(title("Trips"))
    }

    /** Without that, the best match could stand far above what shows. */
    @Test
    fun anotherSearchAndAnotherOrderStartAtTheTopOfTheList() {
        repeat(40) { file("File ${it + 100}.pdf", 5) }
        start()
        fun goDown() {
            compose.onNode(list).performScrollToNode(rowMatcher("File 130.pdf"))
            compose.waitForGone(rowMatcher("File 100.pdf"))
        }
        goDown()
        compose.type(R.string.drive_search, "file")
        compose.waitFor(rowMatcher("File 100.pdf"))
        goDown()
        compose.type(R.string.drive_search, "")
        compose.waitFor(rowMatcher("File 100.pdf"))
        goDown()
        compose.openMenu()
        compose.tap(R.string.drive_sort_by)
        compose.tap(R.string.drive_newest_first)
        isGone(DIALOG)
        compose.waitFor(rowMatcher("File 100.pdf"))
    }

    // A file.

    @Test
    fun aFileShowsInPlaceOfTheListOnAPhone() {
        aFewThings()
        start()
        compose.openFile("Insurance 2026.pdf")
        compose.waitFor(hasText("PDF document · 1.2 MB"))
        isGone(rowMatcher("Garden.jpg"))
        assertTrue(pressBack())
        compose.waitFor(rowMatcher("Garden.jpg"))
        assertNo(hasText("PDF document · 1.2 MB"))
    }

    @Test
    @Config(qualifiers = TABLET)
    fun onAWideScreenAFileShowsBesideItsListUntilAnotherFolderOpens() {
        aFewThings()
        start()
        shows(words(R.string.drive_choose_file))
        compose.openFile("Insurance 2026.pdf")
        compose.onNode(rowMatcher("Insurance 2026.pdf, ")).assert(isSelected)
        compose.tap(rowMatcher("Garden.jpg, "))
        compose.waitFor(title("Garden.jpg"))
        compose.destination(R.string.drive_settings)
        compose.destination(R.string.drive_files)
        compose.waitFor(title("Garden.jpg"))
        compose.openFolder("Trips")
        shows(words(R.string.drive_choose_file))
        compose.openFile("ticket.jpg")
        pressBack()
        compose.waitFor(rowOfFolder("Receipts"))
        shows(words(R.string.drive_choose_file))
    }

    @Test
    fun aFileThatGoesToTheTrashClosesAndUndoLeavesItClosed() {
        aFewThings()
        start()
        compose.openFile("Garden.jpg")
        compose.openMenu()
        compose.tap(R.string.drive_move_to_trash)
        compose.waitForText("1 item moved to the trash")
        isGone(title("Garden.jpg"))
        compose.waitFor(rowOfFolder("Receipts"))
        compose.tap("Undo")
        compose.waitFor(rowMatcher("Garden.jpg, "))
        compose.waitForTheWork()
        assertNo(title("Garden.jpg"))
    }

    // Choosing.

    @Test
    fun severalItemsAreChosenAndGoToTheTrashTogether() {
        aFewThings()
        start()
        compose.longPress("Trips, ")
        compose.waitFor(title("1 chosen"))
        // Nothing may change under the choosing.
        compose.onNode(field(words(R.string.drive_search))).assertIsNotEnabled()
        assertNo(hasText(words(R.string.drive_add)))
        compose.onNode(rowMatcher("Trips, ")).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "chosen"))
        compose.onNode(rowMatcher("Garden.jpg, ")).assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "not chosen"))
        compose.tap(rowMatcher("Garden.jpg, "))
        compose.waitFor(title("2 chosen"))
        compose.tap(rowMatcher("Trips, "))
        compose.waitFor(title("1 chosen"))
        compose.tap(rowMatcher("Trips, "))
        compose.tap(hasContentDescription(words(R.string.drive_move_to_trash)))
        compose.waitForText("2 items moved to the trash")
        isGone(rowMatcher("Trips, "))
        isGone(rowMatcher("Garden.jpg, "))
        compose.onNode(title(words(R.string.drive_files))).assertExists()
        compose.tap("Undo")
        compose.waitFor(rowOfFolder("Trips"))
        compose.waitFor(rowMatcher("Garden.jpg, "))
    }

    @Test
    fun chooseAllCancelAndBack() {
        aFewThings()
        start()
        compose.longPress("Trips, ")
        compose.openMenu()
        compose.tap(R.string.drive_choose_all)
        compose.waitFor(title("7 chosen"))
        assertTrue(pressBack())
        compose.waitFor(title(words(R.string.drive_files)))
        compose.longPress("Trips, ")
        compose.tap(hasContentDescription(words(R.string.drive_cancel)))
        compose.waitFor(title(words(R.string.drive_files)))
        compose.onNode(field(words(R.string.drive_search))).assertExists()
    }

    // Naming.

    @Test
    fun aNewFolderComesIntoTheFolderThatShows() {
        val things = aFewThings()
        start()
        compose.openFolder("Trips")
        compose.add(R.string.drive_new_folder)
        compose.waitFor(NAME)
        compose.onNode(NAME).assertIsFocused()
        compose.onNode(NAME).performTextReplacement("norway")
        compose.tap(inTheDialog(R.string.drive_save))
        compose.waitFor(hasError("This folder already has an item with this name."))
        compose.onNode(NAME).performTextReplacement("Denmark")
        assertNo(hasError("This folder already has an item with this name."))
        // Done on the keyboard is Save.
        compose.onNode(NAME).performImeAction()
        isGone(DIALOG)
        compose.waitFor(rowOfFolder("Denmark"))
        assertEquals(listOf("Boat at night.mp4", "Denmark", "Norway", "ticket.jpg"), names(things.trips))
    }

    @Test
    fun cancelAndBackMakeNoFolder() {
        start()
        compose.add(R.string.drive_new_folder)
        compose.waitFor(NAME)
        compose.onNode(NAME).performTextReplacement("Trips")
        compose.tap(inTheDialog(R.string.drive_cancel))
        isGone(DIALOG)
        compose.add(R.string.drive_new_folder)
        compose.waitFor(NAME)
        compose.onNode(NAME).performTextReplacement("Trips")
        pressBackInTheWindowInFront()
        isGone(DIALOG)
        assertEquals(emptyList<String>(), names())
    }

    /** Typing replaces the name and keeps its ending, in a dialog that opens again too. */
    @Test
    fun renameStartsWithTheNameSelectedButForItsEnding() {
        aFewThings()
        start()
        compose.openFile("Garden.jpg")
        compose.openMenu()
        compose.tap(R.string.drive_rename)
        compose.waitFor(NAME)
        compose.onNode(NAME).assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(0, 6)))
        compose.onNode(NAME).performTextInput("Harvest")
        compose.tap(inTheDialog(R.string.drive_save))
        isGone(DIALOG)
        compose.waitFor(title("Harvest.jpg"))
        pressBack()
        compose.actionOfRow("Trips, ", R.string.drive_rename)
        compose.waitFor(NAME)
        compose.onNode(NAME).assert(SemanticsMatcher.expectValue(SemanticsProperties.TextSelectionRange, TextRange(0, 5)))
    }

    @Test
    fun detailsShowsWhatDriveKnows() {
        aFewThings()
        start()
        compose.openFolder("Trips")
        compose.actionOfRow("ticket.jpg, ", R.string.drive_details)
        listOf("Picture", "2.4 MB", "Added November 16, 2026, 12:00", "Changed November 3, 2026, 12:00", "Files / Trips").forEach(::shows)
        compose.tap(inTheDialog(R.string.drive_ok))
        isGone(DIALOG)
    }

    // Moving.

    @Test
    fun theChosenItemsMoveAndBackGoesUpInTheSheetFirst() {
        val things = aFewThings()
        start()
        compose.longPress("Receipts, ")
        compose.tap(rowMatcher("Garden.jpg, "))
        compose.tap(hasContentDescription(words(R.string.drive_move)))
        compose.waitFor(inTheSheet(hasText("Move 2 items")))
        compose.waitFor(inTheSheet(hasText("Trips")))
        assertNo(inTheSheet(hasText("Receipts")))
        compose.onNode(inTheSheet(hasText(words(R.string.drive_move_here)))).assertIsNotEnabled()
        compose.tap(inTheSheet(hasText("Trips")))
        compose.tap(inTheSheet(hasText("Norway")))
        compose.waitFor(inTheSheet(hasText("Files / Trips / Norway")))
        pressBackInTheWindowInFront()
        compose.waitFor(inTheSheet(hasText("Files / Trips")))
        compose.tap(inTheSheet(hasContentDescription(words(R.string.drive_folder_above))))
        compose.waitFor(inTheSheet(hasText("Trips")))
        pressBackInTheWindowInFront()
        isGone(SHEET)
        compose.onNode(title("2 chosen")).assertExists()

        compose.tap(hasContentDescription(words(R.string.drive_move)))
        compose.tap(inTheSheet(hasText("Trips")))
        compose.waitFor(inTheSheet(hasText("Norway")))
        compose.tap(inTheSheet(hasText(words(R.string.drive_move_here))))
        isGone(SHEET)
        compose.waitForText("2 items moved to Trips")
        compose.waitFor(title(words(R.string.drive_files)))
        assertEquals(listOf("Boat at night.mp4", "Garden.jpg", "Norway", "Receipts", "ticket.jpg"), names(things.trips))
    }

    /** The sheet lies over the screen, so it takes the snackbar along, under its buttons. */
    @Test
    fun undoStaysInReachWhileTheSheetOfMoveIsOpen() {
        aFewThings()
        start()
        compose.actionOfRow("Garden.jpg, ", R.string.drive_move_to_trash)
        compose.waitForText("1 item moved to the trash")
        compose.actionOfRow("Receipts, ", R.string.drive_move)
        val undo = inTheSheet(hasText(words(DesignR.string.shk_undo)))
        val moveHere = inTheSheet(hasText(words(R.string.drive_move_here)))
        compose.waitFor(undo)
        listOf(undo, moveHere).forEach { compose.onNode(it).assertIsDisplayed() }
        assertTrue(compose.onNode(undo).fetchSemanticsNode().boundsInRoot.top >= compose.onNode(moveHere).fetchSemanticsNode().boundsInRoot.bottom)

        compose.tap(undo)
        compose.waitUntil(5_000) { "Garden.jpg" in names() }
        compose.onNode(moveHere).assertExists()
    }

    /** The sheet stays in front with the words, and the next press can go well. */
    @Test
    fun aMoveThatIsRefusedSaysSoInTheSheet() {
        aFewThings()
        start()
        compose.actionOfRow("Receipts, ", R.string.drive_move)
        compose.tap(inTheSheet(hasText("Trips")))
        compose.waitFor(inTheSheet(hasText("Norway")))
        refuseWritesTo(FolderEntity.TABLE)
        compose.tap(inTheSheet(hasText(words(R.string.drive_move_here))))
        compose.waitFor(inTheSheet(hasText(words(R.string.drive_could_not_change))))
        acceptWritesTo(FolderEntity.TABLE)
        compose.tap(inTheSheet(hasText(words(R.string.drive_move_here))))
        isGone(SHEET)
        compose.waitForText("1 item moved to Trips")
    }

    // The snackbar, a turn and a stop.

    /** The keys and the files can change while Drive is away. */
    @Test
    fun aRowSaysWhatIsTrueWhenDriveComesBackToTheScreen() {
        val map = at(november(16)) { file("Map.pdf", 830_000) }
        start()
        compose.waitFor(readsAs("Map.pdf, PDF document, 830 kilobytes, added November 16, 2026"))
        scenario.moveToState(Lifecycle.State.CREATED)
        removeTheStreamOf(map)
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor(readsAs("Map.pdf, PDF document, Not on this phone"))
    }

    @Test
    fun anotherDestinationEndsTheUndo() {
        aFewThings()
        start()
        compose.actionOfRow("Garden.jpg, ", R.string.drive_move_to_trash)
        compose.waitFor(hasText("Undo"))
        compose.destination(R.string.drive_files)
        compose.onNode(hasText("Undo")).assertExists()
        compose.destination(R.string.drive_trash)
        isGone(hasText("Undo"))
        compose.waitFor(rowMatcher("Garden.jpg, "))
        assertNull(testApp.test.services.snackbars.current.value)
    }

    @Test
    fun backFromAnotherDestinationGoesToFiles() {
        aFewThings()
        start()
        compose.openFolder("Trips")
        compose.destination(R.string.drive_settings)
        assertTrue(pressBack())
        compose.waitFor(title("Trips"))
    }

    @Test
    fun aTurnKeepsWhatIsOpen() {
        aFewThings()
        start()
        compose.openFolder("Trips")
        compose.longPress("ticket.jpg, ")
        scenario.recreate()
        compose.waitFor(title("1 chosen"))
        pressBack()
        compose.actionOfRow("ticket.jpg, ", R.string.drive_rename)
        compose.waitFor(NAME)
        compose.onNode(NAME).performTextReplacement("flight.jpg")
        compose.waitForIdle()
        scenario.recreate()
        compose.waitFor(NAME and hasText("flight.jpg"))
    }

    @Test
    fun aTurnKeepsWhereTheCursorIsInAName() {
        aFewThings()
        start()
        compose.actionOfRow("Garden.jpg, ", R.string.drive_rename)
        compose.waitFor(NAME)
        compose.onNode(NAME).performTextInput("Harvest")
        compose.waitFor(NAME and hasText("Harvest.jpg"))
        compose.waitForIdle()
        scenario.recreate()
        compose.waitFor(NAME and hasText("Harvest.jpg"))
        compose.onNode(NAME).performTextInput(" of 2026")
        compose.waitFor(NAME and hasText("Harvest of 2026.jpg"))
    }

    /** Android stops Drive in the background. Only which folder, which file and which destination are kept, as `id`s, and no word that was typed. */
    @Test
    fun theOpenFolderAndTheOpenFileComeBackAfterAStop() {
        val things = aFewThings()
        val kept = compose.stoppedByAndroid(
            before = {
                compose.waitForTheWork()
                compose.openFolder("Trips")
                compose.type(R.string.drive_search, "ticket")
                compose.openFile("ticket.jpg")
            },
            after = { activity ->
                compose.waitFor(title("ticket.jpg"))
                compose.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
                compose.waitFor(title("Trips"))
                compose.waitFor(rowMatcher("Boat at night.mp4, "))
            },
        )
        val texts = textsIn(kept)
        assertTrue("$texts", things.ticket in texts && things.trips in texts)
        assertEquals("No name and nothing typed is kept", emptyList<String>(), texts.filter { it.contains("ticket") || it.contains("Trips") })
    }

    /** Every text in [kept], at any depth. */
    private fun textsIn(kept: Any?): List<String> = when (kept) {
        is CharSequence -> listOf(kept.toString())
        is Bundle -> kept.keySet().flatMap { @Suppress("DEPRECATION") textsIn(kept.get(it)) }
        is Map<*, *> -> kept.values.flatMap(::textsIn)
        is Iterable<*> -> kept.flatMap(::textsIn)
        is Array<*> -> kept.flatMap(::textsIn)
        else -> emptyList()
    }

    /** In the low window of a phone held sideways, the line of adding goes up with the rows. Without that, no row would be in reach. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysTheRowsStayInReachWhileFilesAreAdded() {
        aFewThings()
        start()
        testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held))), FIRST_LEVEL)
        shows("Adding 1 of 1")
        compose.onNode(list).performScrollToNode(rowMatcher("Old letters.zip, "))
        compose.onNode(rowMatcher("Old letters.zip, ")).assertIsDisplayed()
        compose.waitUntil(WAIT_MILLIS) { compose.onAllNodes(hasText("Adding 1 of 1")).fetchSemanticsNodes().isEmpty() }
    }

    /** Out of sight, the line would leave the user with the belief that the file was added, and its original could go. */
    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAFileThatWasNotAddedIsSaidWhereverTheListIs() {
        repeat(40) { newFolder("Folder ${it + 100}") }
        start()
        testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held, says = 9_000))), FIRST_LEVEL)
        shows("Adding 1 of 1")
        compose.onNode(list).performScrollToNode(rowMatcher("Folder 130"))
        isGone(hasText("Adding 1 of 1"))
        held.countDown()
        shows("1 file was not added")
        compose.onNode(hasText(words(R.string.drive_show))).assertIsDisplayed()
        compose.onNode(list).performScrollToNode(rowMatcher("Folder 139"))
        compose.onNode(rowMatcher("Folder 139")).assertIsDisplayed()
        shows("1 file was not added")
        compose.tap(R.string.drive_close)
        isGone(hasText("1 file was not added"))
        compose.onNode(rowMatcher("Folder 139")).assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = SIDEWAYS_PHONE)
    fun onAPhoneHeldSidewaysAnAddingThatEndedWithDriveIsSaidWhereverTheListIs() {
        repeat(40) { newFolder("Folder ${it + 100}") }
        val app = ApplicationProvider.getApplicationContext<Application>()
        DriveOnPhone.of(app).files.keepAdding(3)
        runBlocking { testApp.test.services.adds.lookForInterrupted() }
        start()
        val stopped = app.resources.getQuantityString(R.plurals.drive_interrupted, 3, "3")
        shows(stopped)
        compose.onNode(list).performScrollToNode(rowMatcher("Folder 139"))
        shows(stopped)
        testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held))), FIRST_LEVEL)
        shows(stopped)
    }

    /** On a phone held upright it stays in sight, over the field. */
    @Test
    fun theLineOfAddingStaysAboveTheList() {
        repeat(40) { newFolder("Folder ${it + 100}") }
        start()
        testApp.test.services.adds.add(FilesPicked(listOf(HeldFile("Film.mp4", size = 6_000, heldAfter = 3_000, held))), FIRST_LEVEL)
        shows("Adding 1 of 1")
        compose.onNode(list).performScrollToNode(rowMatcher("Folder 139"))
        shows("Adding 1 of 1")
        compose.openFolder("Folder 139")
        shows("Adding 1 of 1")
    }

    @Test
    fun aDatabaseThatCannotBeReadSaysSoAndNotThatThereAreNoFiles() {
        aFewThings()
        start()
        refuseReadsOf("file")
        shows(words(R.string.drive_could_not_open))
        assertNo(hasText(words(R.string.drive_no_files_yet)))
    }
}
