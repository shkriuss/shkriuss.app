package app.shkriuss.catalog

import android.provider.Settings
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasParent
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isHeading
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.toSize
import app.shkriuss.core.design.R as DesignR
import app.shkriuss.core.design.ShkSpacing
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Opens each component page the way a user does and checks the components
 * on it as they are laid out there: what TalkBack hears, that touch
 * targets do not overlap, that every state is shown, and that the
 * components under "Try it" respond. Graphics run natively, so text is
 * measured with the real font.
 *
 * How each component behaves on its own is checked in `core/design`, by
 * `ShkComponentsTest`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComponentPagesTest {
    @get:Rule
    val compose = createAndroidComposeRule<CatalogActivity>()

    @Test
    fun everyComponentHasALabelARoleAndATouchTargetOfItsOwn() {
        COMPONENT_PAGES.forEach { page ->
            open(page)
            val components = compose.onAllNodes(IS_COMPONENT).fetchSemanticsNodes()
            assertTrue("${page.name} shows no components", components.size > 1)
            components.forEach { node ->
                val label = node.config.getOrElse(SemanticsProperties.ContentDescription) { emptyList() } +
                    node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text }
                assertTrue("${page.name}: a component has no label for TalkBack", label.any { it.isNotBlank() })
                // TalkBack calls a text field an edit box and a slider a
                // slider from what they are; everything else needs a role.
                val kind = SemanticsProperties.Role in node.config ||
                    SemanticsProperties.EditableText in node.config ||
                    SemanticsProperties.ProgressBarRangeInfo in node.config
                assertTrue("${page.name}: ${label.joinToString()} has no role for TalkBack", kind)
            }
            val targets = components.map { touchTarget(it) }
            targets.forEachIndexed { index, target ->
                targets.drop(index + 1).forEach { other ->
                    assertFalse("${page.name}: two touch targets overlap, $target and $other", target.overlaps(other))
                }
            }
            // A tick box takes the taps on it from inside its row's target, and reaches no other.
            compose.onAllNodes(IS_TICK_BOX).fetchSemanticsNodes().forEach { node ->
                val box = touchTarget(node)
                val holders = targets.filter { it.overlaps(box) }
                assertEquals("${page.name}: the tick box $box is in one row's target, and in no other", 1, holders.size)
                assertTrue("${page.name}: the tick box $box reaches out of its row, ${holders.single()}", holders.single().holds(box))
            }
            back()
        }
    }

    @Test
    fun everyComponentThatCanBeTurnedOffIsShownTurnedOff() {
        // Buttons: filled, tonal, text and icon. Chips: two filter chips and
        // one assist chip. Floating action buttons have no disabled state.
        // Selection controls: two each of checkbox, switch and radio button,
        // off and on. Progress bars cannot be turned off. Lists: one list item. Cards, and the buttons of the
        // empty and error states, have no disabled state. Top bars: one
        // action. Destinations and the list and detail have none. Dialogs:
        // the confirm button turned off. Menus: one row. Date pickers: OK
        // while nothing is chosen. Month grids: the two days after the last
        // one that can be chosen. Grids of squares have none. Time pickers: OK while the time is
        // impossible. Sheets and snackbars have no disabled state.
        val expected = mapOf(
            CatalogPage.Buttons to 4,
            CatalogPage.FloatingActionButtons to 0,
            CatalogPage.Chips to 3,
            CatalogPage.TextFields to 1,
            CatalogPage.SelectionControls to 6,
            CatalogPage.Sliders to 1,
            CatalogPage.ProgressBars to 0,
            CatalogPage.Cards to 0,
            CatalogPage.Lists to 1,
            CatalogPage.ContentStates to 0,
            CatalogPage.TopBars to 1,
            CatalogPage.Navigation to 0,
            CatalogPage.ListDetail to 0,
            CatalogPage.Dialogs to 1,
            CatalogPage.BottomSheets to 0,
            CatalogPage.Snackbars to 0,
            CatalogPage.Menus to 1,
            CatalogPage.DatePickers to 1,
            CatalogPage.MonthGrids to 2,
            CatalogPage.SquareGrids to 0,
            CatalogPage.TimePickers to 1,
        )
        assertEquals("every component page is checked", COMPONENT_PAGES.toSet(), expected.keys)
        expected.forEach { (page, count) ->
            open(page)
            val disabled = compose.onAllNodes(IS_COMPONENT and isNotEnabled()).fetchSemanticsNodes()
            assertEquals("disabled components on ${page.name}", count, disabled.size)
            back()
        }
    }

    @Test
    fun filterChipsToTrySelectAndClear() {
        open(CatalogPage.Chips)
        // "Done" is only under "Try it".
        compose.onNode(hasText(compose.activity.getString(R.string.sample_done)) and hasClickAction())
            .performScrollTo()
            .assertIsNotSelected()
            .performClick()
            .assertIsSelected()
            .performClick()
            .assertIsNotSelected()
    }

    @Test
    fun checkboxesAndSwitchesToTryTurnOnAndOff() {
        open(CatalogPage.SelectionControls)
        // "Repeat every week" and "Sound" are only under "Try it".
        listOf(R.string.sample_repeat_weekly, R.string.sample_sound).forEach { id ->
            compose.onNode(hasText(text(id)) and hasClickAction())
                .performScrollTo()
                .assertIsOff()
                .performClick()
                .assertIsOn()
                .performClick()
                .assertIsOff()
        }
    }

    @Test
    fun radioButtonsToTrySelectOneAndClearTheOthers() {
        open(CatalogPage.SelectionControls)
        fun option(id: Int) = compose.onNode(hasText(text(id)) and hasClickAction() and hasParent(IS_GROUP))

        option(R.string.sample_millilitres).performScrollTo().assertIsSelected()
        option(R.string.sample_cups).performScrollTo().assertIsNotSelected().performClick().assertIsSelected()
        option(R.string.sample_millilitres).assertIsNotSelected()
        option(R.string.sample_ounces).assertIsNotSelected()
    }

    @Test
    fun textFieldToTryTakesTypingAndShowsItsError() {
        open(CatalogPage.TextFields)
        // Only the field to try has this help, and no other field holds "Tamar".
        compose.onNode(IS_TEXT_FIELD and hasText(text(R.string.sample_name_limit)))
            .performScrollTo()
            .performTextInput("Tamar")
        val field = compose.onNode(IS_TEXT_FIELD and hasText("Tamar", substring = true))
        field.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))

        field.performTextInput(" and a name that is too long")
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, text(R.string.sample_name_too_long)))
    }

    @Test
    fun textFieldToTryKeepsWhatIsTypedOutOfTheSavedState() {
        open(CatalogPage.TextFields)
        compose.onNode(IS_TEXT_FIELD and hasText(text(R.string.sample_name_limit)))
            .performScrollTo()
            .performTextInput("Tamar")

        // Android saves the state and makes the screen again, as after it reclaimed the app.
        compose.activityRule.scenario.recreate()

        compose.onNode(IS_TEXT_FIELD and hasText(text(R.string.sample_name_limit))).performScrollTo()
        compose.onAllNodes(hasText("Tamar", substring = true)).assertCountEquals(0)
    }

    @Test
    fun textFieldToTryCountsAnEmojiAsOneCharacter() {
        open(CatalogPage.TextFields)
        val grinning = "\uD83D\uDE00"
        compose.onNode(IS_TEXT_FIELD and hasText(text(R.string.sample_name_limit)))
            .performScrollTo()
            .performTextInput(grinning.repeat(20))
        // Twenty emoji take 40 UTF-16 units, but they are 20 characters: no error yet.
        val field = compose.onNode(IS_TEXT_FIELD and hasText(grinning.repeat(20), substring = true))
        field.assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.Error))

        field.performTextInput(grinning)
        field.assert(SemanticsMatcher.expectValue(SemanticsProperties.Error, text(R.string.sample_name_too_long)))
    }

    @Test
    fun sliderToTryMovesAndSaysItsValue() {
        open(CatalogPage.Sliders)
        // The slider to try is the last one on the page.
        val slider = compose.onAllNodes(IS_SLIDER).onLast().performScrollTo()
        slider.performSemanticsAction(SemanticsActions.SetProgress) { setProgress -> setProgress(3f) }

        val three = compose.activity.resources.getQuantityString(R.plurals.sample_glasses, 3, 3)
        slider.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, three))
    }

    @Test
    fun progressBarToTryFillsAndSaysItsValueInWords() {
        open(CatalogPage.ProgressBars)
        // The bar to try is the last bar on the page, above the circle, and starts empty.
        val bar = compose.onAllNodes(IS_PROGRESS_BAR and !IS_TURNING).onLast()
        val zero = compose.activity.resources.getQuantityString(R.plurals.sample_percent_spoken, 0, 0)
        bar.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, zero))

        compose.onNode(hasText(text(R.string.sample_add_ten_percent))).performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.sample_add_ten_percent))).performClick()
        val twenty = compose.activity.resources.getQuantityString(R.plurals.sample_percent_spoken, 20, 20)
        bar.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, twenty))
        bar.assert(SemanticsMatcher.expectValue(SemanticsProperties.ProgressBarRangeInfo, ProgressBarRangeInfo(0.2f, 0f..1f)))

        compose.onNode(hasText(text(R.string.sample_reset))).performClick()
        bar.assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, zero))
    }

    @Test
    fun sectionHeadersAreHeadingsAndTheLoadingStateIsReadWithItsText() {
        open(CatalogPage.Lists)
        // "Tomorrow" is only a section header.
        compose.onNode(hasText(text(R.string.sample_tomorrow))).performScrollTo().assert(isHeading())
        back()

        open(CatalogPage.ContentStates)
        val inProgress = SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo,
            ProgressBarRangeInfo.Indeterminate,
        )
        compose.onNode(hasText(text(R.string.sample_loading_notes))).performScrollTo().assert(inProgress)
    }

    @Test
    fun theListItemsWithATickBoxSayTheirStateAndOfferTheTick() {
        open(CatalogPage.Lists)
        compose.onAllNodes(IS_TICK_BOX).assertCountEquals(3)
        listOf(
            // The one with a mark after its box.
            Triple(R.string.sample_calendar_work, DesignR.string.shk_ticked, DesignR.string.shk_clear_tick),
            Triple(R.string.sample_buy_bread, DesignR.string.shk_not_ticked, DesignR.string.shk_tick),
            Triple(R.string.sample_call_dentist, DesignR.string.shk_ticked, DesignR.string.shk_clear_tick),
        ).forEach { (headline, state, action) ->
            val row = compose.onAllNodes(hasText(text(headline)) and SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))
                .fetchSemanticsNodes()
                .single()
            assertEquals(text(state), row.config[SemanticsProperties.StateDescription])
            assertEquals(listOf(text(action)), row.config[SemanticsActions.CustomActions].map { it.label })
        }
    }

    @Test
    fun theListItemWithAProgressBarIsOneItemWithoutABar() {
        open(CatalogPage.Lists)
        // The row's words say how far it is: the bar under them is no TalkBack item, and no progress bar to TalkBack.
        val row = compose.onNode(hasText(text(R.string.sample_food))).performScrollTo().fetchSemanticsNode()
        assertEquals(
            listOf(text(R.string.sample_food), text(R.string.sample_food_spent)),
            row.config[SemanticsProperties.Text].map { it.text },
        )
        // The page has no other bar.
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo), useUnmergedTree = true)
            .assertCountEquals(0)
    }

    @Test
    fun theSelectedCardIsReadAsSelected() {
        open(CatalogPage.Cards)
        // One sample is selected. The other cards say nothing about it.
        val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        compose.onAllNodes(selected and hasClickAction()).assertCountEquals(1)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertCountEquals(1)
    }

    @Test
    fun theSelectedListItemIsReadAsSelected() {
        open(CatalogPage.Lists)
        // One sample is selected. The other list items say nothing about it.
        val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        compose.onAllNodes(selected and hasClickAction()).assertCountEquals(1)
        compose.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Selected)).assertCountEquals(1)
    }

    @Test
    fun onlyTheEmptyStateThatAnswersASearchIsAnnounced() {
        open(CatalogPage.ContentStates)
        // "No results" answers a search, so it is announced. "No notes yet"
        // is what a screen shows when it opens, so it is not.
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNode(hasText(text(R.string.sample_no_results))).performScrollTo().assert(polite)
        compose.onNode(hasText(text(R.string.sample_no_notes)))
            .performScrollTo()
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
    }

    @Test
    fun statesToTrySwapAndAreAnnouncedPolitely() {
        open(CatalogPage.ContentStates)
        // These words are only under "Try it".
        val error = hasText(text(R.string.sample_try_error))
        val loading = hasText(text(R.string.sample_try_loading))
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNode(error).performScrollTo().assert(polite)
        compose.onAllNodes(loading).assertCountEquals(0)

        // "Try again" is on three error states; the one to try is the last.
        compose.onAllNodes(hasText(text(R.string.sample_try_again)) and hasClickAction())
            .onLast()
            .performScrollTo()
            .performClick()
        compose.onNode(loading).assert(polite)
        compose.onAllNodes(error).assertCountEquals(0)

        compose.onNode(hasText(text(R.string.sample_show_loading)) and hasClickAction())
            .performScrollTo()
            .assertIsOn()
            .performClick()
        compose.onNode(error).assert(polite)
    }

    @Test
    fun navigationToTrySelectsTheDestinationTapped() {
        open(CatalogPage.Navigation)
        val search = text(R.string.sample_search)
        // The one to try is the last sample on the page. The others show
        // the first destination, Today, as their title.
        compose.onAllNodes(hasText(search) and isHeading()).assertCountEquals(0)
        compose.onAllNodes(hasText(search) and hasClickAction())
            .onLast()
            .performScrollTo()
            .assertIsNotSelected()
            .performClick()
            .assertIsSelected()
        compose.onAllNodes(hasText(search) and isHeading()).assertCountEquals(1)
    }

    @Test
    fun listAndDetailToTryOpensANoteAndBackReturnsToTheList() {
        open(CatalogPage.ListDetail)
        // Only the one to try opens "Call the dentist". It is the last
        // sample on the page, and the test window is narrow: one pane.
        val dentist = text(R.string.sample_call_dentist)
        val openNote = hasText(dentist) and isHeading()
        fun openTheNote() {
            compose.onAllNodes(hasText(dentist) and hasClickAction()).onLast().scrollPageTo().performClick()
            compose.onNode(openNote).assertExists()
        }
        compose.onAllNodes(openNote).assertCountEquals(0)

        // The back gesture closes the note, and leaves the page open.
        openTheNote()
        back()
        compose.onAllNodes(openNote).assertCountEquals(0)
        compose.onNode(hasText(text(R.string.page_list_detail_title)) and isHeading()).assertExists()

        // Back in the note's top bar closes it too. The one to try is last.
        openTheNote()
        compose.onAllNodes(hasContentDescription(text(DesignR.string.shk_back))).onLast().performClick()
        compose.onAllNodes(openNote).assertCountEquals(0)
    }

    @Test
    fun dialogToTryOpensInItsWindowAndSaysHowItWasAnswered() {
        open(CatalogPage.Dialogs)
        // The sample with two buttons asks the same question, in place.
        val question = hasText(text(R.string.sample_delete_note_question)) and isHeading()
        fun openTheDialog() {
            compose.onAllNodes(hasText(text(R.string.sample_delete_the_note)) and hasClickAction())
                .onLast()
                .performScrollTo()
                .performClick()
            // In its window it is a pane that TalkBack announces by its title.
            compose.onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, text(R.string.sample_delete_note_question)))
                .assertExists()
            compose.onAllNodes(question).assertCountEquals(2)
        }
        compose.onAllNodes(question).assertCountEquals(1)

        openTheDialog()
        // Its buttons come after every sample's on the page.
        compose.onAllNodes(hasText(text(R.string.sample_delete)) and hasClickAction()).onLast().performClick()
        compose.onAllNodes(question).assertCountEquals(1)
        compose.onNode(hasText(text(R.string.sample_answer_deleted))).assertExists()

        openTheDialog()
        compose.onAllNodes(hasText(text(R.string.sample_cancel)) and hasClickAction()).onLast().performClick()
        compose.onAllNodes(question).assertCountEquals(1)
        compose.onNode(hasText(text(R.string.sample_answer_closed))).assertExists()
    }

    @Test
    fun sheetToTryClosesWithTheRowTapped() {
        open(CatalogPage.BottomSheets)
        compose.onNode(hasText(text(R.string.sample_open_sheet)) and hasClickAction()).performScrollTo().performClick()
        compose.onNode(hasContentDescription(text(DesignR.string.shk_drag_handle))).assertExists()

        compose.onAllNodes(hasText(text(R.string.sample_duplicate)) and hasClickAction()).onLast().performClick()
        compose.onAllNodes(hasContentDescription(text(DesignR.string.shk_drag_handle))).assertCountEquals(0)
        val chosen = compose.activity.getString(R.string.sample_you_chose, text(R.string.sample_duplicate))
        compose.onNode(hasText(chosen)).assertExists()
    }

    @Test
    fun sheetWithASnackbarShowsTheMessageOnTheSheet() {
        open(CatalogPage.BottomSheets)
        compose.onNode(hasText(text(R.string.sample_open_sheet_snackbar)) and hasClickAction()).performScrollTo().performClick()
        compose.onNode(hasText(text(R.string.sample_show_message)) and hasClickAction()).performClick()

        // In the sheet's window, and announced.
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        val onTheSheet = hasAnyAncestor(hasAnyDescendant(hasContentDescription(text(DesignR.string.shk_drag_handle))))
        compose.onNode(polite and hasAnyDescendant(hasText(text(R.string.sample_sheet_message))) and onTheSheet).assertIsDisplayed()
    }

    @Test
    fun snackbarToTryIsAnnouncedAndUndoTakesTheNoteAway() {
        open(CatalogPage.Snackbars)
        fun notes(count: Int) = compose.activity.resources.getQuantityString(R.plurals.sample_note_count, count, count)
        compose.onNode(hasContentDescription(text(R.string.sample_new_note))).performScrollTo().performClick()
        compose.onNode(hasText(notes(1))).assertExists()

        // Material 3's host makes the snackbar a polite live region.
        val polite = SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
        compose.onNode(polite and hasAnyDescendant(hasText(text(R.string.sample_note_added)))).assertExists()
        // The samples above have Undo too. The snackbar's is the last.
        compose.onAllNodes(hasText(text(R.string.sample_undo)) and hasClickAction()).onLast().performClick()
        compose.onNode(hasText(notes(0))).assertExists()
        compose.onAllNodes(hasText(text(R.string.sample_note_added))).assertCountEquals(0)
    }

    @Test
    fun menuToTryOpensFromTheTopBarAndClosesWithTheRowTapped() {
        open(CatalogPage.Menus)
        val sortByDate = hasText(text(R.string.sample_sort_by_date)) and hasClickAction()
        // Only the menu samples on the page have "Sort by date": the text only one.
        compose.onAllNodes(sortByDate).assertCountEquals(1)
        compose.onNode(hasContentDescription(text(DesignR.string.shk_more_options))).performScrollTo().performClick()
        compose.onAllNodes(sortByDate).assertCountEquals(2)

        compose.onAllNodes(sortByDate).onLast().performClick()
        compose.onAllNodes(sortByDate).assertCountEquals(1)
        val chosen = compose.activity.getString(R.string.sample_you_chose, text(R.string.sample_sort_by_date))
        compose.onNode(hasText(chosen)).assertExists()
    }

    @Test
    fun datePickerToTryChoosesTheDateTyped() {
        open(CatalogPage.DatePickers)
        compose.onNode(hasText(text(R.string.sample_choose_due_date)) and hasClickAction()).performScrollTo().performClick()
        // The test window is 320dp wide, too narrow for the month, so the
        // picker offers typing the date. The field is the last on the page.
        compose.onAllNodes(IS_TEXT_FIELD).onLast().performTextReplacement("03202026")
        compose.onAllNodes(hasText(text(DesignR.string.shk_ok)) and hasClickAction()).onLast().performClick()

        val due = LocalDate.of(2026, 3, 20).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG).withLocale(Locale.US))
        compose.onNode(hasText(compose.activity.getString(R.string.sample_due_on, due))).assertExists()
    }

    @Test
    fun monthGridToTryChoosesTheDayTapped() {
        open(CatalogPage.MonthGrids)
        // The grid to try is the last on the page. The samples above it show the same month.
        fun day(words: String) = compose.onAllNodes(hasContentDescription(words)).onLast()
        val selected = SemanticsMatcher.expectValue(SemanticsProperties.Selected, true)
        val silent = SemanticsMatcher.keyNotDefined(SemanticsProperties.Selected)

        day("Thursday, March 12, 3 events").performScrollTo().assert(selected)
        day("Tuesday, March 3, public holiday").performScrollTo().assert(silent).performClick().assert(selected)
        day("Thursday, March 12, 3 events").assert(silent)
    }

    @Test
    fun squareGridToTryChoosesPhotosAndWholeDays() {
        open(CatalogPage.SquareGrids)
        // The grid to try is the last on the page. The samples above it show the same photos.
        fun photo(number: Int) = compose.onAllNodes(hasContentDescription(compose.activity.getString(R.string.sample_photo_spoken, number))).onLast()
        fun day(words: Int) = compose.onAllNodes(hasContentDescription(text(words)) and hasClickAction()).onLast()
        fun says(words: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, words)
        val silent = SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription)

        photo(1).scrollPageTo().assert(silent).performTouchInput { longClick() }
        photo(1).assert(says("chosen"))
        photo(3).assert(says("not chosen")).performClick().assert(says("chosen"))
        day(R.string.sample_all_of_newest).assert(says("not chosen")).performClick().assert(says("chosen"))
        photo(4).assert(says("chosen"))
        day(R.string.sample_all_of_newest).performClick()
        photo(4).assert(silent)
    }

    @Test
    @Config(qualifiers = "w600dp-h960dp-xhdpi")
    fun monthGridsStayInsideAMediumWindow() {
        open(CatalogPage.MonthGrids)
        val aDay = SemanticsMatcher("is a day") { node ->
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { "day, " in it }
        }
        val days = compose.onAllNodes(aDay and hasClickAction()).fetchSemanticsNodes()
        val window = compose.onRoot().fetchSemanticsNode().size.width

        assertTrue("Only ${days.size} days", days.size >= 3 * 28)
        days.forEach { day ->
            val right = day.positionInRoot.x + day.size.width
            assertTrue("${day.config[SemanticsProperties.ContentDescription]} ends at $right of $window", right <= window)
        }
    }

    @Test
    fun aMarkIsNoItemOfItsOwnAndEveryColourHasItsName() {
        open(CatalogPage.SelectionControls)
        listOf(R.string.color_mark_teal, R.string.color_mark_grey).forEach { name ->
            compose.onNode(hasText(text(name)) and hasClickAction() and hasParent(IS_GROUP))
                .performScrollTo()
                .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ContentDescription))
                .performClick()
                .assertIsSelected()
        }
        compose.onNode(hasText(text(R.string.color_mark_teal)) and hasClickAction()).assertIsNotSelected()
    }

    @Test
    fun timePickerToTryChoosesTheTimeTyped() {
        open(CatalogPage.TimePickers)
        compose.onNode(hasText(text(R.string.sample_choose_time)) and hasClickAction()).performScrollTo().performClick()
        val ok = compose.onAllNodes(hasText(text(DesignR.string.shk_ok)) and hasClickAction()).onLast()

        // The test runs with the 12-hour clock. Its fields are the last on the page.
        val hour = compose.onAllNodes(IS_TEXT_FIELD and hasText(text(DesignR.string.shk_hour), substring = true)).onLast()
        hour.performTextReplacement("13")
        hour.assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Error))
        ok.assertIsNotEnabled()

        hour.performTextReplacement("7")
        compose.onAllNodes(IS_TEXT_FIELD and hasText(text(DesignR.string.shk_minute), substring = true)).onLast()
            .performTextReplacement("05")
        compose.onAllNodes(hasText("PM") and hasClickAction()).onLast().performClick()
        ok.assertIsEnabled().performClick()

        compose.onNode(hasText("7:05", substring = true) and hasText("PM", substring = true)).assertExists()
    }

    @Test
    fun timePickerToTryShowsTheTimeWithThePhonesTwentyFourHourClock() {
        Settings.System.putString(compose.activity.contentResolver, Settings.System.TIME_12_24, "24")
        open(CatalogPage.TimePickers)
        compose.onNode(hasText(text(R.string.sample_choose_time)) and hasClickAction()).performScrollTo().performClick()
        val ok = compose.onAllNodes(hasText(text(DesignR.string.shk_ok)) and hasClickAction()).onLast()

        compose.onAllNodes(IS_TEXT_FIELD and hasText(text(DesignR.string.shk_hour), substring = true)).onLast()
            .performTextReplacement("19")
        compose.onAllNodes(IS_TEXT_FIELD and hasText(text(DesignR.string.shk_minute), substring = true)).onLast()
            .performTextReplacement("05")
        ok.assertIsEnabled().performClick()

        // English (United States) with the 24-hour clock on: as the picker showed it, not "7:05 PM".
        compose.onNode(hasText(compose.activity.getString(R.string.sample_reminder_at, "19:05"))).assertExists()
    }

    private fun text(id: Int): String = compose.activity.getString(id)

    private fun open(page: CatalogPage) {
        compose.onNode(hasText(compose.activity.getString(page.title))).performScrollTo().performClick()
    }

    private fun back() {
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    /**
     * Scrolls the page until this node is a third of the way down the
     * window. `performScrollTo` scrolls only the closest part that
     * scrolls, which for a node in a sample that scrolls inside the page,
     * such as a pane of a list and detail, is the sample, not the page.
     */
    private fun SemanticsNodeInteraction.scrollPageTo(): SemanticsNodeInteraction {
        val page = compose.onNode(hasScrollAction() and !hasAnyAncestor(hasScrollAction()))
        val window = page.fetchSemanticsNode()
        val offset = fetchSemanticsNode().positionInRoot.y - window.positionInRoot.y - window.size.height / 3f
        page.performSemanticsAction(SemanticsActions.ScrollBy) { scrollBy -> scrollBy(0f, offset) }
        compose.waitForIdle()
        return this
    }

    /** True if [other] lies inside this, give or take half a pixel for rounding. */
    private fun Rect.holds(other: Rect): Boolean =
        other.left >= left - HALF_PIXEL && other.top >= top - HALF_PIXEL && other.right <= right + HALF_PIXEL && other.bottom <= bottom + HALF_PIXEL

    /**
     * The area a touch on [node] lands in: the component as drawn, grown
     * to at least 48 by 48 dp around its centre, as Android does. Measured
     * unclipped, so components below the window count too, but not past the
     * end of a list that scrolls inside the page: there it takes no touch.
     */
    private fun touchTarget(node: SemanticsNode): Rect {
        val drawn = Rect(node.positionInRoot, node.size.toSize())
        val minimum = with(compose.density) { ShkSpacing.MinTouchTarget.toPx() }
        val width = maxOf(drawn.width, minimum)
        val height = maxOf(drawn.height, minimum)
        val target = Rect(
            left = drawn.center.x - width / 2,
            top = drawn.center.y - height / 2,
            right = drawn.center.x + width / 2,
            bottom = drawn.center.y + height / 2,
        )
        val list = generateSequence(node.parent) { it.parent }.firstOrNull { SemanticsProperties.CollectionInfo in it.config }
        return if (list == null) target else target.intersect(Rect(list.positionInRoot, list.size.toSize()))
    }

    private companion object {
        val COMPONENT_PAGES = CatalogPage.entries.filter { it.group == CatalogGroup.Components }

        val IS_TEXT_FIELD = SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText)
        val IS_SLIDER = SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress)
        val IS_PROGRESS_BAR = SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo)
        val IS_TURNING = SemanticsMatcher.expectValue(
            SemanticsProperties.ProgressBarRangeInfo,
            ProgressBarRangeInfo.Indeterminate,
        )
        val IS_GROUP = SemanticsMatcher.keyIsDefined(SemanticsProperties.SelectableGroup)

        /**
         * The tick box of a list item: a touch target of its own, inside its
         * row's, that TalkBack skips. The row says its state and offers the
         * tick, so it is checked as part of its row.
         */
        val IS_TICK_BOX = hasClickAction() and SemanticsMatcher.keyIsDefined(SemanticsProperties.HideFromAccessibility)

        /**
         * Anything the user acts on: what is tapped (buttons, chips and the
         * rows of selection controls), text fields and sliders.
         */
        val IS_COMPONENT = (hasClickAction() and !IS_TICK_BOX) or IS_TEXT_FIELD or IS_SLIDER

        /** Half a pixel, for the rounding of positions. */
        const val HALF_PIXEL = 0.5f
    }
}
