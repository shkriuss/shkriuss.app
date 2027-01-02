package app.shkriuss.notes

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextInputSelection
import androidx.compose.ui.text.TextRange
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.espresso.Espresso
import app.shkriuss.core.testing.IS_EDITABLE
import app.shkriuss.core.testing.ScreenshotConfig
import app.shkriuss.core.testing.TestDocuments
import app.shkriuss.core.testing.endsTheApp
import app.shkriuss.core.testing.hasError
import app.shkriuss.core.testing.pickerDocuments
import app.shkriuss.core.testing.row
import app.shkriuss.core.testing.rowMatcher
import app.shkriuss.core.testing.tap
import app.shkriuss.core.testing.testPreferences
import app.shkriuss.core.testing.waitFor
import app.shkriuss.core.testing.waitForGone
import app.shkriuss.core.testing.waitForOpened
import app.shkriuss.core.testing.waitForText
import app.shkriuss.core.testing.words
import app.shkriuss.feature.notes.FileState
import app.shkriuss.feature.notes.NoteLimits
import app.shkriuss.feature.notes.NoteRules
import app.shkriuss.feature.notes.NotesServices
import app.shkriuss.feature.notes.OpenNoteViewModel
import app.shkriuss.feature.notes.R
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.testing.pickedAnswer
import app.shkriuss.core.testing.theOpenedScreenCloses

/**
 * What Notes' screens do, and what TalkBack hears, on a phone and on a
 * tablet (docs/apps/notes/spec.md, "Screens", "Saving", "Formatting",
 * "Files" and "TalkBack"). Each test starts the real activity with the app
 * lock off, on a database in memory. A tap is TalkBack's, on the one item
 * that holds the words; a picked document comes from the test's file
 * picker.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = UnlockedNotesApp::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NotesScreensTest(private val config: ScreenshotConfig) {
    private val compose = createEmptyComposeRule()

    @get:Rule
    val rules: RuleChain = RuleChain.outerRule(config.rule()).around(compose)

    private lateinit var scenario: ActivityScenario<NotesActivity>

    private val onTablet: Boolean
        get() = config.device == ScreenshotConfig.Device.Tablet

    @After
    fun closeTheScreen() {
        if (::scenario.isInitialized) scenario.close()
    }

    // New note and saving.

    @Test
    fun aNewNoteOpensWithTheKeyboardInTheTextAndSavesWhatIsTyped() {
        start()
        compose.tap(R.string.notes_new_note)
        val text = textEditor()
        compose.waitUntil(WAIT) { runCatching { text.assertIsFocused() }.isSuccess }

        text.performTextInput("Passport")
        compose.waitUntil(WAIT) { storedNotes().singleOrNull()?.body == "Passport" }

        closeTheNote()
        compose.waitFor(rowMatcher("Passport"))
    }

    /** Keyboards send more than one change before the next frame. What is stored is what the keyboard has in the end. */
    @Test
    fun aLetterDeletedOrTypedAgainWithinTheSameFrameIsStoredSo() {
        seed { addNote("Trip", "Passport") }
        start()
        openNote("Trip")

        for (field in listOf("Trip", "Passport")) {
            compose.editor(field).performClick()
            compose.waitForIdle()
            val end = field.length
            sendInOneFrame({ setSelection(end, end) }, { commitText("s", 1) }, { deleteSurroundingText(1, 0) })
            compose.waitFor(IS_EDITABLE and hasText(field))
            sendInOneFrame({ deleteSurroundingText(1, 0) }, { commitText(field.takeLast(1), 1) })
            compose.waitFor(IS_EDITABLE and hasText(field))
            sendInOneFrame({ commitText("x", 1) }, { deleteSurroundingText(1, 0) }, { commitText("s", 1) })
            compose.waitFor(IS_EDITABLE and hasText(field + "s"))
        }

        compose.waitUntil(WAIT) { storedNotes().single().let { it.title == "Trips" && it.body == "Passports" } }
        closeTheNote()
        compose.waitFor(rowMatcher("Trips"))
        assertEquals("Passports", storedNotes().single().body)
    }

    @Test
    fun aNewNoteThatStaysEmptyIsGoneWhenItCloses() {
        start()
        compose.tap(R.string.notes_new_note)
        compose.waitFor(hasContentDescription(words(R.string.notes_add_file)))

        closeTheNote()

        compose.waitForText(words(R.string.notes_no_notes))
        assertTrue(storedNotes().isEmpty())
    }

    @Test
    fun aRefusedSaveAsksBeforeTheNoteClosesAndDiscardKeepsWhatWasSaved() {
        val shopping = seed { addNote("Shopping", "Bread") }
        start()
        openNote("Shopping")
        refuseWrites()
        compose.editor("Bread").performTextInput(" and milk")
        compose.waitForText(words(R.string.notes_save_failed))

        compose.tap(R.string.notes_settings)
        compose.waitFor(isDialog())
        compose.onNode(hasText(words(R.string.notes_not_saved))).assertExists()
        compose.tap(R.string.notes_discard)

        compose.waitForGone(isDialog())
        assertEquals("Bread", storedNotes().single { it.id == shopping }.body)
    }

    @Test
    fun aDismissedQuestionOverSettingsShowsTheNoteAgainWithWhatIsTyped() {
        val shopping = seed { addNote("Shopping", "Bread") }
        start()
        openNote("Shopping")
        refuseWrites()
        compose.editor("Bread").performTextInput(" and milk")
        compose.waitForText(words(R.string.notes_save_failed))

        compose.tap(R.string.notes_settings)
        compose.waitFor(isDialog())
        Espresso.pressBack()

        compose.waitForGone(isDialog())
        compose.waitFor(IS_EDITABLE and hasText(" and milk", substring = true))
        assertEquals("Nothing was saved", "Bread", storedNotes().single { it.id == shopping }.body)
    }

    // The list and search.

    @Test
    fun aRowIsReadAsOneItemWithItsPinItsLastChangeAndItsText() {
        clockAt(NOV_16_14_05)
        seed {
            val id = addNote("Shopping", "- [ ] Bread\n**Milk**")
            check(setPinned(id, false))
        }
        clockAt(THE_TIME.toInstant(java.time.ZoneOffset.UTC).toEpochMilli())
        start()

        val row = compose.row("Shopping").fetchSemanticsNode()
        assertEquals(
            listOf("Shopping, pinned, changed Monday, November 16, Bread Milk"),
            row.config[SemanticsProperties.ContentDescription],
        )
        compose.onNode(hasText(words(R.string.notes_pinned))).assertExists()
    }

    @Test
    fun aSearchFiltersTheListAndBackClearsIt() {
        seed {
            addNote("Trip", "- [ ] Passport")
            addNote("Shopping", "Bread")
        }
        start()

        searchField().performTextInput("pass")
        compose.waitForGone(rowMatcher("Shopping"))
        compose.row("Trip").assertExists()

        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitFor(rowMatcher("Shopping"))
        assertEquals("", searchField().fetchSemanticsNode().config[SemanticsProperties.EditableText].text)
    }

    @Test
    fun noMatchIsSaidAndAnnounced() {
        seed { addNote("Trip", "Passport") }
        start()

        searchField().performTextInput("rent")

        val words = words(R.string.notes_no_match, "rent")
        compose.waitForText(words)
        val announced = compose.onNode(hasText(words)).fetchSemanticsNode().config[SemanticsProperties.LiveRegion]
        assertEquals(LiveRegionMode.Polite, announced)
    }

    @Test
    fun pinMovesTheNoteToPinnedAndUnpinBack() {
        seed {
            addNote("Trip", "Passport")
            addNote("Shopping", "Bread")
        }
        start()
        openNote("Trip")

        compose.tap(DesignR.string.shk_more_options)
        compose.tap(R.string.notes_pin)

        compose.waitUntil(WAIT) { storedNotes().single { it.title == "Trip" }.pinned }
        compose.tap(DesignR.string.shk_more_options)
        compose.tap(R.string.notes_unpin)
        compose.waitUntil(WAIT) { !storedNotes().single { it.title == "Trip" }.pinned }
    }

    @Test
    fun deleteNoteClosesItAndUndoBringsItBack() {
        seed { addNote("Trip", "Passport") }
        start()
        openNote("Trip")

        compose.tap(DesignR.string.shk_more_options)
        compose.tap(R.string.notes_delete_note)

        compose.waitForText(words(R.string.notes_note_deleted))
        compose.waitUntil(WAIT) { storedNotes().isEmpty() }
        compose.tap(DesignR.string.shk_undo)
        compose.waitUntil(WAIT) { storedNotes().size == 1 }
        compose.waitFor(rowMatcher("Trip"))
    }

    @Test
    fun turningThePhoneKeepsTheUndoOfADeletedNote() {
        seed { addNote("Trip", "Passport") }
        start()
        openNote("Trip")
        compose.tap(DesignR.string.shk_more_options)
        compose.tap(R.string.notes_delete_note)
        compose.waitForText(words(R.string.notes_note_deleted))

        scenario.recreate()

        compose.tap(DesignR.string.shk_undo)
        compose.waitUntil(WAIT) { storedNotes().singleOrNull()?.body == "Passport" }
    }

    @Test
    fun aFileThatFindsItsNoteDeletedDoesNotEndTheUndoAndSaysSoAfterIt() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        openNote("Trip")
        compose.tap(DesignR.string.shk_more_options)
        compose.tap(R.string.notes_delete_note)
        compose.waitForText(words(R.string.notes_note_deleted))

        // A file that was picked for the note comes to its turn now: its add finds the note deleted, and says so.
        val adds = testApp.test.services.adds
        adds.add(trip, listOf(BytesPick("plan.pdf", "application/pdf", ByteArray(FILE_BYTES))))
        compose.waitUntil(WAIT) { !adds.isAddingTo(trip) }
        compose.waitForIdle()

        compose.onNode(hasText(words(R.string.notes_note_deleted))).assertExists()
        assertFalse("Nothing is wiped", NoteRules.isWiped(everyNote().single { it.record.id == trip }))
        compose.tap(DesignR.string.shk_undo)
        compose.waitUntil(WAIT) { storedNotes().size == 1 }
        compose.waitForText(words(R.string.notes_note_gone))
        assertTrue("The file was not added", storedFiles().isEmpty())
    }

    @Test
    fun goingToSettingsEndsTheUndoAndTheDeletedNoteIsWiped() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        openNote("Trip")
        compose.tap(DesignR.string.shk_more_options)
        compose.tap(R.string.notes_delete_note)
        compose.waitForText(words(R.string.notes_note_deleted))

        compose.tap(R.string.notes_settings)

        compose.waitForGone(hasText(words(R.string.notes_note_deleted)))
        compose.waitUntil(WAIT) { NoteRules.isWiped(everyNote().single { it.record.id == trip }) }
    }

    @Test
    fun leavingNotesEndsTheUndoAndTheDeletedNoteIsWiped() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        openNote("Trip")
        compose.tap(DesignR.string.shk_more_options)
        compose.tap(R.string.notes_delete_note)
        compose.waitForText(words(R.string.notes_note_deleted))

        // Notes leaves the screen, as when another app comes to the front.
        scenario.moveToState(Lifecycle.State.CREATED)

        compose.waitUntil(WAIT) { NoteRules.isWiped(everyNote().single { it.record.id == trip }) }
        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitForGone(hasText(words(R.string.notes_note_deleted)))
        assertTrue(storedNotes().isEmpty())
    }

    /** Android stops Notes in the background, and brings it back later with its saved state alone. */
    @Test
    fun anOpenNoteComesBackAfterAStop() {
        seed { addNote("Trip", "Passport") }
        val state = whatAndroidKeepsOf("Trip")

        Robolectric.buildActivity(NotesActivity::class.java).setup(state).use { compose.waitFor(IS_EDITABLE and hasText("Passport")) }
    }

    /** Android keeps the state of before the turn beside the one of after it, so a closed note must not look like one that says nothing. */
    @Test
    fun aNoteClosedAfterATurnStaysClosedAfterAStop() {
        seed { addNote("Trip", "Passport") }
        val first = Robolectric.buildActivity(NotesActivity::class.java).setup()
        openNote("Trip")
        first.recreate()
        compose.waitFor(IS_EDITABLE and hasText("Passport"))
        closeTheNote()
        compose.waitForGone(IS_EDITABLE and hasText("Passport"))

        Robolectric.buildActivity(NotesActivity::class.java).setup(stateAfterAStopOf(first)).use {
            compose.waitFor(rowMatcher("Trip"))
            compose.waitForIdle()
            compose.onNode(IS_EDITABLE and hasText("Passport")).assertDoesNotExist()
        }
    }

    @Test
    fun aPickerThatAStopLeavesOpenAnswersToItsNoteAndOpensOverNoOther() {
        pickerDocuments()
        TestDocuments.file("one.txt").writeText("one")
        val trip = seed {
            addNote("Shopping", "Bread")
            addNote("Trip", "Passport")
        }
        val first = Robolectric.buildActivity(NotesActivity::class.java).setup()
        openNote("Trip")
        compose.tap(R.string.notes_add_file)
        val picker = pickerOver(first)

        val second = Robolectric.buildActivity(NotesActivity::class.java).setup(stateAfterAStopOf(first))
        second.use {
            compose.waitFor(IS_EDITABLE and hasText("Passport"))
            val answer = pickedAnswer(TestDocuments.uri("one.txt"))
            compose.runOnUiThread { second.get().activityResultRegistry.dispatchResult(picker, Activity.RESULT_OK, answer) }
            compose.waitUntil(WAIT) { storedFiles().size == 1 }
            assertEquals(trip, storedFiles().single().noteId)

            closeTheNote()
            openNote("Shopping")
            compose.waitForIdle()
            assertNull("No picker opens by itself", shadowOf(second.get()).peekNextStartedActivityForResult())
            compose.tap(R.string.notes_add_file)
            pickerOver(second)
        }
    }

    @Test
    fun theSectionsAreHeadingsAndARowReadsHowManyFilesItsNoteHas() {
        val trip = seed {
            addNote("Shopping", "Bread")
            addNote("Trip", "Passport").also { check(setPinned(it, false)) }
        }
        start()
        compose.addFiles(trip, BytesPick("plan.pdf", "application/pdf", ByteArray(FILE_BYTES)), BytesPick("map.pdf", "application/pdf", ByteArray(FILE_BYTES)))

        compose.waitFor(hasContentDescription("2 files", substring = true))
        val spoken = compose.row("Trip").fetchSemanticsNode().config[SemanticsProperties.ContentDescription].single()
        assertTrue(spoken, spoken.startsWith("Trip, pinned, changed ") && spoken.endsWith(", 2 files, Passport"))
        listOf(R.string.notes_pinned, R.string.notes_other_notes).forEach { compose.onNode(hasText(words(it))).assert(isHeading()) }

        openNote("Trip")
        compose.waitFor(rowMatcher("plan.pdf"))
        compose.onNode(hasText(words(R.string.notes_files))).assert(isHeading())
    }

    // What another app sends along when it starts Notes.

    @Test
    fun valuesOfTheWrongKindFromAnotherAppDoNotCloseNotes() {
        seed { addNote("Trip", "Passport") }
        val names = everyValueOf(whatAndroidKeepsOf("Trip")).keySet()

        start(extras = Bundle().apply { names.forEach { putBundle(it, Bundle()) } })
    }

    @Test
    fun valuesFromAnotherAppOpenNoNote() {
        val trip = seed { addNote("Trip", "Passport") }
        val kept = everyValueOf(whatAndroidKeepsOf("Trip"))
        assertTrue("Android did not keep the note", trip in kept.toString())

        start(extras = kept)

        compose.waitFor(rowMatcher("Trip"))
        compose.waitForIdle()
        compose.onNode(IS_EDITABLE and hasText("Passport")).assertDoesNotExist()
    }

    // Formatting.

    @Test
    fun theBarSaysWhatIsOnAndTalkBackTicksTheItemTheCursorIsOn() {
        start()
        compose.tap(R.string.notes_new_note)
        textEditor().performTextInput("Passport")

        compose.tap(R.string.notes_checklist)
        compose.waitFor(IS_EDITABLE and hasText("- [ ] Passport"))
        assertEquals(words(R.string.notes_on), barState(R.string.notes_checklist))
        assertEquals(words(R.string.notes_off), barState(R.string.notes_heading))

        compose.runAction(IS_EDITABLE and hasText("- [ ] Passport"), words(R.string.notes_tick))
        compose.waitFor(IS_EDITABLE and hasText("- [x] Passport"))
        compose.runAction(IS_EDITABLE and hasText("- [x] Passport"), words(R.string.notes_open_again))
        compose.waitFor(IS_EDITABLE and hasText("- [ ] Passport"))
    }

    @Test
    fun theTitleTheTextAndTheSearchAskTheKeyboardNotToLearn() {
        start()
        searchField().performClick()
        assertNoLearning("search")
        compose.tap(R.string.notes_new_note)
        compose.waitFor(IS_EDITABLE and hasText(words(R.string.notes_title_hint)))
        compose.editor(words(R.string.notes_title_hint)).performClick()
        assertNoLearning("title")
        textEditor().performClick()
        assertNoLearning("text")
    }

    // Files.

    @Test
    fun aFileRowIsReadAsOneItemWithItsActionsAndOpenShowsTheImage() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(trip, BytesPick("ticket.png", "image/png", pngBytes()))
        openNote("Trip")
        val size = storedFiles().single().size

        compose.waitFor(hasContentDescription("ticket.png, image", substring = true))
        val row = compose.row("ticket.png").fetchSemanticsNode()
        val spokenSize = "%.1f kilobytes".format(size / 1000.0)
        assertEquals(listOf("ticket.png, image, $spokenSize"), row.config[SemanticsProperties.ContentDescription])
        assertEquals(
            listOf(words(R.string.notes_open), words(R.string.notes_save_copy), words(R.string.notes_remove)),
            row.config[SemanticsActions.CustomActions].map { it.label },
        )

        compose.runAction(rowMatcher("ticket.png"), words(R.string.notes_open))
        val image = hasContentDescription("ticket.png") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions)
        compose.waitFor(image)
        assertEquals(
            listOf(words(R.string.notes_zoom_in), words(R.string.notes_zoom_out)),
            compose.onNode(image).fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label },
        )
        compose.runAction(image, words(R.string.notes_zoom_in))

        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitFor(rowMatcher("ticket.png"))
    }

    @Test
    fun anImageThatEndedNotesOpensOnlyWhenTheUserAsksAndItsNoteStays() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(trip, BytesPick("sunset.dng", "image/x-adobe-dng", pngBytes()))
        val file = storedFiles().single()
        val kept = testPreferences(NotesServices.PHONE_FILE)
        endsTheApp(file.id, times = 2, kept)
        openNote("Trip")

        // Its row has all actions of an image. Nothing was decoded for it: the number would be gone.
        compose.waitFor(hasContentDescription("sunset.dng, image", substring = true))
        assertEquals(
            listOf(words(R.string.notes_open), words(R.string.notes_save_copy), words(R.string.notes_remove)),
            compose.row("sunset.dng").fetchSemanticsNode().config[SemanticsActions.CustomActions].map { it.label },
        )
        assertEquals(mapOf("picture-${file.id}" to 2), kept.all)

        compose.tap(rowMatcher("sunset.dng"))
        compose.waitForText(words(R.string.notes_closed_by_image))
        compose.onNode(hasText(words(R.string.notes_save_copy)) and hasClickAction()).assertExists()
        assertEquals(mapOf("picture-${file.id}" to 2), kept.all)

        compose.tap(R.string.notes_open_anyway)
        compose.waitFor(hasContentDescription("sunset.dng") and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
        assertEquals("It showed, so it counts no more", emptyMap<String, Any>(), kept.all)
        assertEquals(listOf(file), storedFiles())
    }

    @Test
    fun aFileThatCannotBeOpenedSaysWhyAndOffersOnlyRemove() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(trip, BytesPick("map.png", "image/png", pngBytes()))
        // Its stream goes, as after a restore whose file has not moved in yet.
        testApp.test.services.repository.store.remove(storedFiles().single().id)
        openNote("Trip")

        val state = words(R.string.notes_not_on_phone)
        compose.waitFor(rowMatcher("map.png, $state"))
        val row = compose.row("map.png").fetchSemanticsNode()
        assertEquals("Its state, in place of its size, and not as an image", listOf("map.png, $state"), row.config[SemanticsProperties.ContentDescription])
        assertEquals(
            "No Open and no Save a copy",
            listOf(words(R.string.notes_remove)),
            row.config[SemanticsActions.CustomActions].map { it.label },
        )

        // A tap opens its menu, which has Remove alone.
        compose.tap(rowMatcher("map.png"))
        compose.waitFor(hasText(words(R.string.notes_remove)) and hasClickAction())
        compose.onNode(hasText(words(R.string.notes_save_copy))).assertDoesNotExist()
        compose.tap(R.string.notes_remove)
        compose.waitUntil(WAIT) { storedFiles().isEmpty() }
        compose.waitForText(words(R.string.notes_file_removed))
    }

    @Test
    fun anOpenNoteReadsItsFilesAgainOnlyOnceNotesIsBackOnTheScreen() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(trip, BytesPick("plan.pdf", "application/pdf", ByteArray(FILE_BYTES)))
        openNote("Trip")
        compose.waitUntil(WAIT) { openFileState() == FileState.READY }

        // Notes leaves the screen. The app lock is off, so the gate stays open.
        scenario.moveToState(Lifecycle.State.CREATED)
        // A fetch of sync ends in the background: the stream changed, as after a restore whose file has not moved in yet.
        val file = storedFiles().single()
        testApp.test.services.repository.store.remove(file.id)
        testApp.test.services.reader.streamMovedIn(file.id)

        // Away, the row is not read again: a read loads the file's key (crypto-design.md, "Keys in memory", point 5).
        val until = System.nanoTime() + AWAY_NANOS
        while (System.nanoTime() < until) {
            assertEquals(FileState.READY, openFileState())
            Thread.sleep(AWAY_STEP_MILLIS)
        }

        scenario.moveToState(Lifecycle.State.RESUMED)
        compose.waitFor(rowMatcher("plan.pdf, ${words(R.string.notes_not_on_phone)}"))
    }

    @Test
    fun theLineOfAFailedSaveIsAnnounced() {
        seed { addNote("Shopping", "Bread") }
        start()
        openNote("Shopping")
        refuseWrites()

        compose.editor("Bread").performTextInput(" and milk")

        val words = words(R.string.notes_save_failed)
        compose.waitForText(words)
        assertEquals(LiveRegionMode.Polite, compose.onNode(hasText(words)).fetchSemanticsNode().config[SemanticsProperties.LiveRegion])
    }

    @Test
    fun theLineOfAFailedSaveIsInSightAtTheEndOfALongNote() {
        saveFailsAtTheEndOf(LONG_TEXT)

        compose.onNode(IS_EDITABLE and hasText("Trip")).assertIsNotDisplayed()
        compose.onNode(hasText(words(R.string.notes_save_failed))).assertIsDisplayed()
    }

    @Test
    fun onAPhoneHeldSidewaysTheLineOfAFailedSaveIsInSightAtTheEndOfALongNote() {
        RuntimeEnvironment.setQualifiers(SIDEWAYS_PHONE)
        saveFailsAtTheEndOf(LONG_TEXT)

        compose.onNode(IS_EDITABLE and hasText("Trip")).assertIsNotDisplayed()
        compose.onNode(hasText(words(R.string.notes_save_failed))).assertIsDisplayed()
    }

    /** The keyboard leaves a phone held sideways little room. There the line stays above the title, and the text keeps the room. */
    @Test
    fun inALowWindowTheLineOfAFailedSaveScrollsWithTheNote() {
        RuntimeEnvironment.setQualifiers(LOW_WINDOW)
        saveFailsAtTheEndOf(LONG_TEXT)

        val line = compose.onNode(hasText(words(R.string.notes_save_failed)))
        line.assertIsNotDisplayed()
        line.performScrollTo().assertIsDisplayed()
    }

    @Test
    fun theWordsOfATextTooLongAreInSightAtTheTopOfALongNoteAndTalkBackHearsThem() {
        textTooLongInALongNote()

        compose.onNode(hasText(TEXT_TOO_LONG)).assertIsDisplayed()
        compose.onNode(IS_EDITABLE and hasError(TEXT_TOO_LONG)).assertExists()
    }

    @Test
    fun inALowWindowTheWordsOfATextTooLongScrollWithTheNoteAndTalkBackHearsThem() {
        RuntimeEnvironment.setQualifiers(LOW_WINDOW)
        textTooLongInALongNote()

        compose.onNode(hasText(TEXT_TOO_LONG)).assertDoesNotExist()
        compose.onNode(IS_EDITABLE and hasError(TEXT_TOO_LONG)).assertExists()
    }

    @Test
    fun removeShowsFileRemovedAndUndoBringsTheFileBack() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(trip, BytesPick("plan.pdf", "application/pdf", ByteArray(FILE_BYTES)))
        openNote("Trip")

        compose.runAction(rowMatcher("plan.pdf"), words(R.string.notes_remove))

        compose.waitForText(words(R.string.notes_file_removed))
        compose.waitUntil(WAIT) { storedFiles().isEmpty() }
        compose.tap(DesignR.string.shk_undo)
        compose.waitUntil(WAIT) { storedFiles().size == 1 }
        compose.waitFor(rowMatcher("plan.pdf"))
    }

    @Test
    fun theMenuOfAFileStaysWithItsFileWhenARowBeforeItGoes() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(
            trip,
            BytesPick("one.pdf", "application/pdf", ByteArray(FILE_BYTES)),
            BytesPick("two.pdf", "application/pdf", ByteArray(FILE_BYTES)),
        )
        openNote("Trip")
        // A tap on a file that is no image opens its menu.
        compose.tap(rowMatcher("two.pdf"))
        compose.waitForText(words(R.string.notes_save_copy))

        scenario.onActivity { activity ->
            val note = checkNotNull(ViewModelProvider(activity)[OpenNoteViewModel::class.java].open.value).model
            note.removeFile(note.state.value.files.first { it.file.name == "one.pdf" }.file)
        }
        compose.waitUntil(WAIT) { storedFiles().size == 1 }
        compose.waitForIdle()

        // The menu that is still open is the one of two.pdf: its Remove removes two.pdf.
        compose.tap(R.string.notes_remove)
        compose.waitUntil(WAIT) { storedFiles().isEmpty() }
    }

    @Test
    fun addAFileOpensOnePickerForAnyTypeAndAddsEveryFilePicked() {
        pickerDocuments()
        TestDocuments.file("one.txt").writeText("one")
        TestDocuments.file("two.txt").writeText("two")
        seed { addNote("Trip", "Passport") }
        start()
        openNote("Trip")

        compose.tap(R.string.notes_add_file)
        compose.tap(R.string.notes_add_file)
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_OPEN_DOCUMENT }
        assertEquals("*/*", picker.type)
        assertTrue(picker.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertTrue(picker.hasCategory(Intent.CATEGORY_OPENABLE))

        compose.theOpenedScreenCloses(scenario, pickedAnswer(TestDocuments.uri("one.txt"), TestDocuments.uri("two.txt")))

        compose.waitUntil(WAIT) { storedFiles().size == 2 }
        scenario.onActivity { activity ->
            assertEquals("A second press opened no second picker", null, shadowOf(activity).peekNextStartedActivityForResult())
        }
    }

    @Test
    fun saveACopyWritesTheFileByteForByteWhereTheUserChose() {
        pickerDocuments()
        val bytes = ByteArray(FILE_BYTES) { (it * 7).toByte() }
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(trip, BytesPick("plan.pdf", "application/pdf", bytes))
        openNote("Trip")

        compose.runAction(rowMatcher("plan.pdf"), words(R.string.notes_save_copy))
        val picker = compose.waitForOpened(scenario) { it.action == Intent.ACTION_CREATE_DOCUMENT }
        assertEquals("plan.pdf", picker.getStringExtra(Intent.EXTRA_TITLE))
        assertEquals("application/pdf", picker.type)
        compose.theOpenedScreenCloses(scenario, TestDocuments.uri("plan.pdf"))

        compose.waitForText(words(R.string.notes_copy_saved))
        assertArrayEquals(bytes, TestDocuments.file("plan.pdf").readBytes())
    }

    // Two panes, and Settings.

    @Test
    fun fromEightHundredFortyTheNoteOpensBesideTheListAndAnotherNoteTakesItsPlace() {
        seed {
            addNote("Trip", "Passport")
            addNote("Shopping", "Bread")
        }
        start()
        if (!onTablet) return
        compose.waitForText(words(R.string.notes_choose_a_note))

        openNote("Trip")
        compose.row("Shopping").assertExists()
        compose.editor("Passport").performTextInput("Tickets ")
        openNote("Shopping")

        compose.waitUntil(WAIT) { storedNotes().single { it.title == "Trip" }.body == "Tickets Passport" }
        compose.editor("Bread").assertExists()
    }

    @Test
    fun settingsCountsTheFilesThatAreNotDeleted() {
        val trip = seed { addNote("Trip", "Passport") }
        start()
        compose.addFiles(trip, BytesPick("plan.pdf", "application/pdf", ByteArray(FILE_BYTES)), BytesPick("map.pdf", "application/pdf", ByteArray(FILE_BYTES)))

        compose.tap(R.string.notes_settings)

        compose.waitForText("2 files, 4.8 MB of 1 GB")
    }

    /** Starts Notes. With [extras], another app starts it, and sends them along. */
    private fun start(extras: Bundle = Bundle()) {
        use24HourClock()
        scenario = ActivityScenario.launch(Intent(ApplicationProvider.getApplicationContext(), NotesActivity::class.java).putExtras(extras))
        compose.waitFor(hasContentDescription(words(R.string.notes_new_note)) or hasText(words(R.string.notes_new_note)))
    }

    /** What Android keeps of Notes while the note [title] is open, when it stops Notes in the background. */
    private fun whatAndroidKeepsOf(title: String): Bundle {
        val state = Bundle()
        Robolectric.buildActivity(NotesActivity::class.java).setup().use { first ->
            openNote(title)
            compose.waitForIdle()
            first.saveInstanceState(state)
        }
        return state
    }

    /** Android stops Notes in the background: the activity goes, and this state is all that is left of it. */
    private fun stateAfterAStopOf(activity: ActivityController<NotesActivity>): Bundle = Bundle().also {
        activity.pause().stop().saveInstanceState(it).destroy()
    }

    /** Waits until [activity] has opened the file picker, and returns the code that its answer comes with. */
    private fun pickerOver(activity: ActivityController<NotesActivity>): Int {
        compose.waitUntil(WAIT) { shadowOf(activity.get()).peekNextStartedActivityForResult() != null }
        val opened = shadowOf(activity.get()).nextStartedActivityForResult
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, opened.intent.action)
        return opened.requestCode
    }

    /** The state the open note holds for its one file, read from its ViewModel: the screen does not draw while Notes is away. */
    private fun openFileState(): FileState? {
        var state: FileState? = null
        scenario.onActivity { activity ->
            state = ViewModelProvider(activity)[OpenNoteViewModel::class.java].open.value?.model?.state?.value?.files?.singleOrNull()?.state
        }
        return state
    }

    private fun openNote(title: String) {
        compose.tap(rowMatcher(title))
        compose.waitFor(IS_EDITABLE and hasText(title))
    }

    /** Opens a note with the text [body], types at its end, and waits until the save has failed. */
    private fun saveFailsAtTheEndOf(body: String) {
        seed { addNote("Trip", body) }
        start()
        openNote("Trip")
        refuseWrites()
        val text = compose.editor(body)
        text.performTextInputSelection(TextRange(body.length))
        text.performTextInput("Tickets")
        compose.waitForText(words(R.string.notes_save_failed))
    }

    /** Opens a long note at its top, and pastes more there than a note can have. */
    private fun textTooLongInALongNote() {
        seed { addNote("Trip", LONG_TEXT) }
        start()
        openNote("Trip")
        compose.editor(LONG_TEXT).performTextInput("x".repeat(NoteLimits.MOST_BODY))
        compose.waitFor(hasError(TEXT_TOO_LONG))
    }

    /** Back on the open note: its Back button under 840dp, or Settings beside the list, which closes it too. */
    private fun closeTheNote() {
        if (onTablet) compose.tap(R.string.notes_settings) else compose.tap(DesignR.string.shk_back)
        if (onTablet) compose.tap(R.string.notes_notes)
    }

    private fun textEditor() = compose.editor(words(R.string.notes_text_hint)).also { compose.waitFor(IS_EDITABLE and hasText(words(R.string.notes_text_hint))) }

    private fun searchField() = compose.onNode(IS_EDITABLE and hasText(words(R.string.notes_search)))

    /** What TalkBack reads for the state of the bar's button [label]. */
    private fun barState(label: Int): String =
        compose.onNode(hasContentDescription(words(label))).fetchSemanticsNode().config[SemanticsProperties.StateDescription]

    /** The field that has the focus tells the keyboard not to learn what is typed. */
    private fun assertNoLearning(what: String) {
        compose.waitForIdle()
        val info = EditorInfo()
        compose.runOnUiThread { checkNotNull(textEditor(scenario)).onCreateInputConnection(info) }
        assertTrue("The $what does not ask the keyboard not to learn", info.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
    }

    /** The keyboard of the field that has the focus sends all of [changes] before the next frame. */
    private fun sendInOneFrame(vararg changes: InputConnection.() -> Unit) {
        val view = checkNotNull(textEditor(scenario))
        compose.runOnUiThread {
            val keyboard = checkNotNull(view.onCreateInputConnection(EditorInfo()))
            changes.forEach { it(keyboard) }
        }
        compose.waitForIdle()
    }

    private fun textEditor(scenario: ActivityScenario<NotesActivity>): View? {
        var found: View? = null
        scenario.onActivity { found = editorIn(it.window.decorView) }
        return found
    }

    private fun editorIn(view: View): View? {
        if (view.onCheckIsTextEditor()) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) editorIn(view.getChildAt(index))?.let { return it }
        }
        return null
    }

    companion object {
        private const val WAIT = 30_000L
        private const val FILE_BYTES = 2_400_000

        /** A text that is taller than every window of these tests. */
        private val LONG_TEXT = "Passport\n".repeat(60)
        private const val TEXT_TOO_LONG = "A note has at most 100,000 characters."

        /** A phone of 360 by 800 dp, held sideways. */
        private const val SIDEWAYS_PHONE = "w800dp-h360dp-normal-long-notround-land-420dpi"

        /** What the keyboard leaves of the window of that phone. */
        private const val LOW_WINDOW = "w800dp-h200dp-normal-long-notround-land-420dpi"

        /** How long a test watches that nothing reads a file while Notes is away, and how often it looks. */
        private const val AWAY_NANOS = 1_000_000_000L
        private const val AWAY_STEP_MILLIS = 20L

        /** Monday 16 November 2026 at 14:05 UTC. */
        private val NOV_16_14_05 = java.time.LocalDateTime.of(2026, 11, 16, 14, 5).toInstant(java.time.ZoneOffset.UTC).toEpochMilli()

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun configs(): List<ScreenshotConfig> = listOf(ScreenshotConfig.all()[0], ScreenshotConfig.all()[3])
    }
}

