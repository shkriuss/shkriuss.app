package app.shkriuss.catalog

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue

/** The groups the start screen lists the pages in, in this order. */
enum class CatalogGroup(
    /** The heading of the group on the start screen. */
    @param:StringRes val title: Int,
) {
    Tokens(R.string.catalog_group_tokens),
    Components(R.string.catalog_group_components),
    Screens(R.string.catalog_group_screens),
}

/**
 * The pages of the design gallery, in the order the start screen lists
 * them. The pages of the components come first; the screens that every
 * app shares come after them.
 */
enum class CatalogPage(
    /** The page's name, on the start screen and as the page's title. */
    @param:StringRes val title: Int,
    /** One line under the name on the start screen. */
    @param:StringRes val summary: Int,
    /** The group the start screen lists it in. */
    val group: CatalogGroup,
) {
    Colors(R.string.page_colors_title, R.string.page_colors_summary, CatalogGroup.Tokens),
    Type(R.string.page_type_title, R.string.page_type_summary, CatalogGroup.Tokens),
    Shape(R.string.page_shape_title, R.string.page_shape_summary, CatalogGroup.Tokens),
    Spacing(R.string.page_spacing_title, R.string.page_spacing_summary, CatalogGroup.Tokens),
    Buttons(R.string.page_buttons_title, R.string.page_buttons_summary, CatalogGroup.Components),
    FloatingActionButtons(R.string.page_fab_title, R.string.page_fab_summary, CatalogGroup.Components),
    Chips(R.string.page_chips_title, R.string.page_chips_summary, CatalogGroup.Components),
    TextFields(R.string.page_text_fields_title, R.string.page_text_fields_summary, CatalogGroup.Components),
    SelectionControls(R.string.page_selection_title, R.string.page_selection_summary, CatalogGroup.Components),
    Sliders(R.string.page_sliders_title, R.string.page_sliders_summary, CatalogGroup.Components),
    ProgressBars(R.string.page_progress_bars_title, R.string.page_progress_bars_summary, CatalogGroup.Components),
    Cards(R.string.page_cards_title, R.string.page_cards_summary, CatalogGroup.Components),
    Lists(R.string.page_lists_title, R.string.page_lists_summary, CatalogGroup.Components),
    ContentStates(R.string.page_states_title, R.string.page_states_summary, CatalogGroup.Components),
    TopBars(R.string.page_top_bars_title, R.string.page_top_bars_summary, CatalogGroup.Components),
    Navigation(R.string.page_navigation_title, R.string.page_navigation_summary, CatalogGroup.Components),
    ListDetail(R.string.page_list_detail_title, R.string.page_list_detail_summary, CatalogGroup.Components),
    Dialogs(R.string.page_dialogs_title, R.string.page_dialogs_summary, CatalogGroup.Components),
    BottomSheets(R.string.page_sheets_title, R.string.page_sheets_summary, CatalogGroup.Components),
    Snackbars(R.string.page_snackbars_title, R.string.page_snackbars_summary, CatalogGroup.Components),
    Menus(R.string.page_menus_title, R.string.page_menus_summary, CatalogGroup.Components),
    DatePickers(R.string.page_date_pickers_title, R.string.page_date_pickers_summary, CatalogGroup.Components),
    MonthGrids(R.string.page_month_grids_title, R.string.page_month_grids_summary, CatalogGroup.Components),
    SquareGrids(R.string.page_square_grids_title, R.string.page_square_grids_summary, CatalogGroup.Components),
    TimePickers(R.string.page_time_pickers_title, R.string.page_time_pickers_summary, CatalogGroup.Components),
    RecoveryKeyScreens(R.string.page_recovery_key_title, R.string.page_recovery_key_summary, CatalogGroup.Screens),
    AppLockScreens(R.string.page_app_lock_title, R.string.page_app_lock_summary, CatalogGroup.Screens),
    RecoveryKeyFirstNeed(R.string.page_first_need_title, R.string.page_first_need_summary, CatalogGroup.Screens),
    LicencesScreen(R.string.page_licences_title, R.string.page_licences_summary, CatalogGroup.Screens),
}

/**
 * The whole Catalog app: the start screen, or the page the user opened.
 * Back returns from a page to the start screen.
 *
 * The open page survives rotation and the process being stopped. There is
 * no navigation library in the build yet, so the open page is simply
 * saved state here.
 */
@Composable
fun CatalogApp() {
    var page by rememberSaveable { mutableStateOf<CatalogPage?>(null) }
    BackHandler(enabled = page != null) { page = null }
    when (page) {
        null -> CatalogScreen(onOpenPage = { page = it })
        CatalogPage.Colors -> ColorsPage()
        CatalogPage.Type -> TypePage()
        CatalogPage.Shape -> ShapePage()
        CatalogPage.Spacing -> SpacingPage()
        CatalogPage.Buttons -> ButtonsPage()
        CatalogPage.FloatingActionButtons -> FloatingActionButtonsPage()
        CatalogPage.Chips -> ChipsPage()
        CatalogPage.TextFields -> TextFieldsPage()
        CatalogPage.SelectionControls -> SelectionControlsPage()
        CatalogPage.Sliders -> SlidersPage()
        CatalogPage.ProgressBars -> ProgressBarsPage()
        CatalogPage.Cards -> CardsPage()
        CatalogPage.Lists -> ListsPage()
        CatalogPage.ContentStates -> ContentStatesPage()
        CatalogPage.TopBars -> TopBarsPage()
        CatalogPage.Navigation -> NavigationPage()
        CatalogPage.ListDetail -> ListDetailPage()
        CatalogPage.Dialogs -> DialogsPage()
        CatalogPage.BottomSheets -> BottomSheetsPage()
        CatalogPage.Snackbars -> SnackbarsPage()
        CatalogPage.Menus -> MenusPage()
        CatalogPage.DatePickers -> DatePickersPage()
        CatalogPage.MonthGrids -> MonthGridsPage()
        CatalogPage.SquareGrids -> SquareGridsPage()
        CatalogPage.TimePickers -> TimePickersPage()
        CatalogPage.RecoveryKeyScreens -> RecoveryKeyScreensPage()
        CatalogPage.AppLockScreens -> AppLockScreensPage()
        CatalogPage.RecoveryKeyFirstNeed -> RecoveryKeyFirstNeedPage()
        CatalogPage.LicencesScreen -> LicencesScreenPage()
    }
}
