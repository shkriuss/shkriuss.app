# Design system

The colours, type, shapes and spacing every app uses, the `Shk*`
components built from them, and how both are checked. They live in
`android/core/design`. The decision on the tokens and its reasons are
in [ADR 0017](../adr/0017-design-system-tokens.md). The components:

- Buttons, floating action buttons and chips.
- The inputs: the text field, checkbox, switch, radio button and
  slider.
- The progress bar.
- The card, list item, row of a setting, divider and section header, the
  empty, loading and error states, and the error line.
- The top bar, the navigation bar and rail that switch by window size,
  and the list-and-detail scaffold.
- The dialog and the progress dialog, the bottom sheet, the snackbar,
  the menu, and the date and time pickers.
- The month grid.

See [Components](#components), [Window sizes](#window-sizes) and
[Windows of their own](#windows-of-their-own). Some components have
optional parts that Water uses
([Optional parts for Water's screens](#optional-parts-for-waters-screens),
[parts for backup and the recovery key](#optional-parts-for-backup-and-the-recovery-key)).

## Rules

1. Draw every screen inside `ShkTheme`.
2. Only `core/design` imports Material 3. Apps and features use the `Shk*`
   components and the tokens below ([CLAUDE.md](../../CLAUDE.md),
   "Architecture rules").
3. Never write a colour, text size, corner radius or spacing value in an
   app or feature. Use a token. If no token fits, ask the owner.
4. No dynamic colour. Every screen has the light theme and the true-black
   dark theme. Both follow the system setting.
5. No shadows. A raised surface is a surface colour plus a 1dp outline,
   in both themes.
6. Text uses `ShkText` and one of the six styles. The system font only.
7. Anything that can be touched is at least 48 by 48 dp.
8. Write dates and times in the phone's language with
   `shkDateTimeFormatter`. Never give Android's pattern
   (`DateFormat.getBestDateTimePattern`) to `java.time` yourself: with
   Toki Pona, or the Chinese calendar in the language, `java.time`
   refuses it and the app closes. Android's settings offer neither, but a
   tool can set them. `DateTimeFormatter.ofLocalizedDate` is safe too.

## What is in `core/design`

| File | What it holds |
|---|---|
| `ShkTheme.kt` | `ShkTheme`, the theme every screen is drawn in, and `ShkTheme.colors`. It also sets up Material 3 from the tokens. |
| `ShkColors.kt` | `ShkColors`, the colour tokens, and their light and dark values. |
| `ShkMark.kt` | `ShkMark`, the eight colours of a mark by name, and `RowMark`, the dot at the start of a row, internal to `core/design`. |
| `ShkText.kt` | `ShkText` and `ShkTextStyle`, the six text styles. `ShkText` can stop at a number of lines with "…", and draw ranges bold. |
| `ShkShapes.kt` | `ShkShapes`, the four shapes. |
| `ShkSpacing.kt` | `ShkSpacing`, the spacing steps, screen margins and the touch target. |
| `ShkContrast.kt` | `contrastRatio`, the WCAG contrast formula. |
| `ShkScreen.kt` | `ShkScreen`, one screen: its background, its top bar, its content in the screen margins, clear of the system bars, its floating action button and its snackbars. |
| `ShkWindowWidth.kt` | `ShkWindowWidth`, the three window widths the layouts switch at, and `ShkWindowWidth.current`, the width of the app's window. |
| `ShkTopBar.kt` | `ShkTopBar` and `ShkTopBarAction`, the bar at the top of a screen and one action in it. The bar's menu of more options is a `ShkMenu`. |
| `ShkNavigation.kt` | `ShkNavigationScaffold` and `ShkDestination`: the navigation bar or rail, by window width, and one place in it. |
| `ShkListDetailScaffold.kt` | `ShkListDetailScaffold`, a list and the detail of one item, in one pane or two, by window width. |
| `ShkButtons.kt` | `ShkFilledButton`, `ShkTonalButton`, `ShkTextButton` and `ShkIconButton`. |
| `ShkFloatingActionButton.kt` | `ShkFloatingActionButton` and `ShkExtendedFloatingActionButton`. |
| `ShkChips.kt` | `ShkFilterChip` and `ShkAssistChip`. |
| `ShkTextField.kt` | `ShkTextField`, and `TextFieldInStyle`, the same field with typed text in another style, for the time picker. The second is internal to `core/design`, and so is `NoLearningKeyboard`, which asks the keyboard not to learn. |
| `ShkTextEditor.kt` | `ShkTextEditor`, a place to write long text with no box, `ShkTextLook` and `ShkTextRange`, the looks of ranges of its text, and `ShkEditorAction`, an action TalkBack offers on it. |
| `ShkSelectionControls.kt` | `ShkCheckbox`, `ShkSwitch`, `ShkRadioButton` and `ShkRadioGroup`. |
| `ShkSlider.kt` | `ShkSlider`. |
| `ShkProgressBar.kt` | `ShkProgressBar`, and `drawProgressBar`, its drawing, internal to `core/design`. |
| `ShkProgressCircle.kt` | `ShkProgressCircle`, a turning circle for work under way in a small place. |
| `ShkCard.kt` | `ShkCard`, with and without `onClick`. |
| `ShkLists.kt` | `ShkListItem`, `ShkSettingRow`, the row of a setting with its value, `ShkDivider` and `ShkSectionHeader`. |
| `ShkContentStates.kt` | `ShkEmptyState`, `ShkLoadingState`, `ShkErrorState`, and `ShkStateAction`, the button of a state. |
| `ShkErrorLine.kt` | `ShkErrorLine`, one line that says what went wrong. |
| `ShkLicencesScreen.kt` | `ShkLicencesScreen`, the whole screen Licences, and `ShkLicensedPart`, one part in its list. |
| `ShkDialog.kt` | `ShkDialog` and `ShkDialogAction`, a question in a window and one of its buttons, up to three. `ShkProgressDialog`, a dialog with a progress circle, or a bar and the percent, and no button. `DialogPanel` and `DialogButtons`, the panel and the buttons of every dialog, the pickers included, are internal to `core/design`. |
| `ShkBottomSheet.kt` | `ShkBottomSheet`. |
| `ShkSnackbar.kt` | `ShkSnackbarHostState`, `rememberShkSnackbarHostState` and `ShkSnackbarResult`. `ShkScreen` shows the snackbars. `ShkUndoSnackbar`, which shows the snackbar an app holds, with **Undo**, and tells the app how it went. |
| `ShkMenu.kt` | `ShkMenu` and `ShkMenuItem`. |
| `ShkDatePicker.kt` | `ShkDatePicker`. |
| `ShkMonthGrid.kt` | `ShkMonthGrid`, a month of days with one chosen, `ShkMonthDay`, one of its days, and `ShkMonthGridMinWidth`, the narrowest window it fits in. |
| `ShkSquareGrid.kt` | `ShkSquareGrid`, many pictures as squares that scroll, `ShkSquare`, one of them, `ShkSquareGridHeading`, the heading of a day with its check, and `shkGridRow`, which adds a row as wide as the grid. |
| `ShkDateTimeFormat.kt` | `shkDateTimeFormatter`, which writes dates and times in the phone's language, in every language. |
| `ShkSizeFormat.kt` | `ShkSizeFormat`, which writes the size of a file as it shows, "2.4 MB", and as TalkBack reads it, "2.4 megabytes". |
| `ShkTimePicker.kt` | `ShkTimePicker`, and `TimeFields`, the rules of its fields, internal to `core/design`. |
| `ShkInPlace.kt` | `ShkInPlace`, the opt-in that marks the functions that draw a dialog, a sheet, a snackbar, a menu or a picker in place on a page. Only the Catalog uses them. See [Windows of their own](#windows-of-their-own). |
| `ShkRows.kt` | `shkRow`, the layout of every row that is one touch target: a list item and the row of a checkbox, switch or radio button. `reachPastEdges`, which the grid of squares uses too. Internal to `core/design`. |
| `ShkIconSize.kt` | `iconSizeNextToText`, the size of an icon next to text at the user's font size. Internal to `core/design`. |
| `res/drawable/shk_icon_check.xml` | The check mark on a selected filter chip and on the thumb of a switch that is on. |
| `res/drawable/shk_icon_error.xml` | The circle with an exclamation mark at the top of an error state. |
| `res/drawable/shk_icon_back.xml` | The arrow of the Back button in a top bar. It points the other way in right-to-left languages. |
| `res/drawable/shk_icon_cancel.xml` | The cross of the Cancel button in a top bar, in the place of Back while the user chooses items. |
| `res/drawable/shk_icon_more.xml` | The three dots of the "More options" button in a top bar. |
| `res/values/strings.xml` | The words `core/design` shows or TalkBack reads: "Back", "More options", "Drag handle", the labels, help and errors of the time picker, "Cancel" and "OK" of the pickers, "No date chosen", the name and the value of a setting as TalkBack reads them, the words for choosing squares of a grid, "Undo", and the units of a file's size. |

## Colour

Read colours with `ShkTheme.colors`, for example
`ShkTheme.colors.accent`. The value follows the theme in use.

| Token | Light | Dark | Use |
|---|---|---|---|
| `background` | `#FFFFFF` | `#000000` | Behind everything on a screen. |
| `surface` | `#F3F4F2` | `#0D0E0E` | Cards and grouped content on the background. |
| `surfaceHigh` | `#E7E9E6` | `#191B1A` | Content on a surface, or that must stand out more: sheets, dialogs, menus. |
| `text` | `#131514` | `#ECEEEC` | Normal text and icons. |
| `textSecondary` | `#4A4F4C` | `#A9AEAA` | Less important text: hints, captions, secondary lines. |
| `outline` | `#7A807C` | `#6F7571` | Borders of raised surfaces, fields and other controls. Never text. |
| `divider` | `#B8BCB9` | `#3B3F3D` | Lines that only separate content, such as a divider between list items. Lighter than the outline. Never text, never the border of a control. |
| `accent` | `#00695C` | `#5FD6C2` | Main actions, selection, links and focus. |
| `textOnAccent` | `#FFFFFF` | `#00201B` | Text and icons on a filled accent area. |
| `error` | `#B3261E` | `#FFB4AB` | Errors and destructive actions. |
| `success` | `#1B6E3C` | `#7FDB9A` | Something worked or is in a good state. |
| `warning` | `#7A5800` | `#F2C24B` | Something needs attention but is not an error. |

The values are from ADR 0017. The "Use" column is the starting guidance;
the components may refine it.

The owner confirmed the teal accent as it is
([ADR 0017](../adr/0017-design-system-tokens.md), point 1).

### Which colours may be text, and on what

- Text colours: `text`, `textSecondary`, `accent`, `error`, `success`,
  `warning`. Each may be used on `background`, `surface` and `surfaceHigh`.
- `textOnAccent` is only for text on `accent`.
- `outline` is never text. It needs 3:1 against the three backgrounds.
- `divider` is never text, and never the border of a control. It is
  decorative, so WCAG asks no contrast of it. It needs at least 1.5:1
  against the three backgrounds, so it stays visible, and less than the
  outline, so it stays quieter (owner decision,
  [ADR 0017](../adr/0017-design-system-tokens.md), point 13).
- Status colours are for text and icons. Where Material 3 fills an area
  with the error colour, its text is the background colour: 6.54:1 in the
  light theme, 12.37:1 in the dark theme.

The lowest text pair is `success` on `surfaceHigh` in the light theme,
5.15:1. The lowest outline pair is `outline` on `surfaceHigh` in the light
theme, 3.30:1. The lowest divider pair is `divider` on `surfaceHigh` in
the light theme, 1.57:1. The Catalog's Colours page shows every pair with
its contrast.

### Marks

A mark is a small round dot that shows at a glance which group a thing
belongs to, such as the calendar of an event. It has one of eight colours
([ADR 0060](../adr/0060-eight-colours-for-marks.md)):

| `ShkMark` | Light | Dark |
|---|---|---|
| `Teal` | `#00695C` | `#5FD6C2` |
| `Blue` | `#1F5FD1` | `#78AAFC` |
| `Purple` | `#6A1B9A` | `#AC6BF7` |
| `Pink` | `#C2188B` | `#F06AB8` |
| `Red` | `#BA1A1A` | `#E93D2B` |
| `Orange` | `#C96200` | `#F2A34B` |
| `Green` | `#388E3C` | `#9BE85A` |
| `Grey` | `#3F4244` | `#868B8A` |

1. Pass a name to a component, such as `mark = ShkMark.Blue`. The
   component draws the dot in the value of the theme.
2. Never use these colours for text, for a fill or for a line. Each is at
   least 3:1 on the three backgrounds, which is enough for a mark and not
   for text. The lowest is orange on `surfaceHigh` in the light theme,
   3.29:1.
3. Never let the colour be the only sign. Say in words beside it what it
   stands for. TalkBack reads nothing for a mark.

## Type

Six styles, all in the system font. The owner confirmed them as they are
([ADR 0017](../adr/0017-design-system-tokens.md), point 6).

Use them through `ShkText`:

```kotlin
ShkText(text = stringResource(R.string.title), style = ShkTextStyle.Headline)
```

| Style | Size | Line height | Weight | Use |
|---|---|---|---|---|
| `Headline` | 24 sp | 32 sp | Regular | The title at the top of a screen. |
| `Title` | 20 sp | 28 sp | Regular | The title of a dialog, a sheet or a large section. |
| `Subtitle` | 16 sp | 24 sp | Medium | The heading of a group, or the main line of a list item. |
| `Body` | 14 sp | 20 sp | Regular | Normal text. The default. |
| `Label` | 14 sp | 20 sp | Medium | Text on buttons, chips and tabs. |
| `Caption` | 12 sp | 16 sp | Regular | Small notes, such as a time or a count. |

- Sizes are in sp, so text grows with the user's font size. Android grows
  large text less than small text, so at font scale 2.0 the headline
  grows by about 1.5 times.
- Letter spacing is 0. Extra line height is shared evenly above and below
  the text, as in Material 3.
- `ShkText` uses the current content colour. Pass `color` to pick another
  token, for example `ShkTheme.colors.textSecondary`.

## Shape

| Token | Corners | Use |
|---|---|---|
| `ShkShapes.Pill` | Fully rounded ends | Buttons and chips. |
| `ShkShapes.Field` | 12 dp (`FieldCorner`) | Text fields and other inputs. |
| `ShkShapes.Card` | 16 dp (`CardCorner`) | Cards and other raised surfaces. |
| `ShkShapes.Sheet` | 28 dp (`SheetCorner`) | Bottom sheets and dialogs. |

Buttons and chips are pills at their normal height of one line. When
large text wraps them onto more lines, their corners keep the radius of
one line: 20 dp for buttons, 16 dp for chips. A fully rounded end on a
taller button would cut off the corners of the text. This is what "pill
buttons" means in ADR 0017, point 3 (owner decision). See
[Large text](#large-text).

The floating action buttons use `ShkShapes.Card`, 16 dp corners, as
Material 3 does (owner decision).

## Spacing

Compact density on a 4dp grid. Spacing does not change with the font
size; text does.

| Token | Size | Use |
|---|---|---|
| `ShkSpacing.ExtraSmall` | 4 dp | Between an icon and its label, or lines that belong together. |
| `ShkSpacing.Small` | 8 dp | Between items in a group. |
| `ShkSpacing.Medium` | 12 dp | Inside small controls, and between related groups. |
| `ShkSpacing.Large` | 16 dp | Inside cards and list items. |
| `ShkSpacing.ExtraLarge` | 24 dp | Between sections of a screen. |
| `ShkSpacing.MinTouchTarget` | 48 dp | The smallest width and height of anything that can be touched. |

Screen margins:

- `ShkSpacing.ScreenMargin`, 16 dp, in a window narrower than 600 dp: a
  phone held upright.
- `ShkSpacing.ScreenMarginWide`, 24 dp, in a window at least 600 dp wide
  (`ShkSpacing.WideWindowWidth`): a tablet, an open foldable, or a phone
  held sideways. 600 dp is where Android's medium window size class
  starts.
- `ShkSpacing.screenMargin(windowWidth)` picks the right one. `ShkScreen`
  uses it.

## Window sizes

Layouts adapt by window size class (CLAUDE.md, "UI and accessibility").
`ShkWindowWidth` holds Android's three classes for width. They are the
window's width, not the screen's: a split screen or a resized window
counts.

| Class | Width | Devices | Navigation | List and detail |
|---|---|---|---|---|
| `Compact` | under 600 dp | A phone held upright. | Bar along the bottom | One pane |
| `Medium` | 600 to 839 dp | A tablet held upright, an open foldable. | Rail along the start edge | One pane |
| `Expanded` | 840 dp and wider | A tablet or a phone held sideways. | Rail along the start edge | Two panes |

- 600 dp is `ShkSpacing.WideWindowWidth`, where the wide screen margin
  starts too. 840 dp is `ShkWindowWidth.ExpandedMinWidth`.
- `ShkWindowWidth.current` is the class of the app's window. It changes
  when the phone turns, a foldable opens or the window is resized.
- The navigation and the list and detail switch at the same widths as
  Material 3's adaptive layouts.
- A screen's margin follows the width the screen is given. In one pane
  of two, the pane is the screen. So a 360 dp list pane has the narrow
  margin, beside a detail pane with the wide one.
- Each part keeps clear of the system bars and the camera cut-out on its
  own side only. The bar keeps clear of the bottom, the rail of the start
  side, a top bar of the top, and each pane of its own side. So nothing
  is padded twice.
- When the window changes class, the content keeps its state: the screen
  inside the navigation, and the list and the open detail. The list also
  keeps its scroll position while the detail covers it in one pane.

The suite builds these layouts itself, from Material 3's own parts and
Compose. It does not use Material 3's adaptive libraries
(`material3-adaptive`, `material3-adaptive-navigation-suite` and
`material3-window-size-class`), because fewer dependencies is a goal of
the project (owner decision). Why, what that leaves
out, such as support for the hinge of a foldable, and when to look again
are in [ADR 0024](../adr/0024-own-adaptive-layouts.md).

## How Material 3 is set up

The `Shk*` components are built on Material 3. `ShkTheme` sets up
Material 3 so that it can only use the suite's tokens. Apps never see
this.

### Colour roles

Every one of Material 3's 48 colour roles is set to a token of the same
theme. Material's constructor has no defaults, so a role added by a
Material 3 update stops the build until it is mapped.

| Material 3 roles | Token |
|---|---|
| `primary`, `primaryContainer`, `secondary`, `tertiary`, and all six `*Fixed` and `*FixedDim` roles | `accent` |
| `onPrimary`, `onPrimaryContainer`, `onSecondary`, `onTertiary`, and all `on*Fixed` and `on*FixedVariant` roles | `textOnAccent` |
| `secondaryContainer`, `tertiaryContainer`, `errorContainer`, `surfaceVariant`, `surfaceContainerHigh`, `surfaceContainerHighest` | `surfaceHigh` |
| `surfaceContainer`, `surfaceContainerLow` | `surface` |
| `background`, `surface`, `surfaceContainerLowest`, `surfaceTint`, `onError`, `inverseOnSurface` | `background` |
| `onBackground`, `onSurface`, `onSecondaryContainer`, `onTertiaryContainer`, `inverseSurface` | `text` |
| `onSurfaceVariant` | `textSecondary` |
| `outline`, `outlineVariant` | `outline` |
| `error`, `onErrorContainer` | `error` |
| `inversePrimary` | The other theme's `accent` |
| `surfaceDim` | Light: `surfaceHigh`. Dark: `background`. |
| `surfaceBright` | Light: `background`. Dark: `surfaceHigh`. |
| `scrim` | Black |

The `divider` token has no Material 3 role. Material 3 draws dividers in
its "outline variant" role, but also the borders of chips, outlined
buttons and outlined icon buttons, which need 3:1. So that role stays
the outline, and only `ShkDivider` uses the divider colour.

`surfaceTint` is the background, so Material 3's tonal elevation changes
no colour. Raised surfaces use a surface token and an outline instead.

### Text styles

| Material 3 styles | Suite style |
|---|---|
| `display*`, `headline*` | `Headline` |
| `titleLarge` | `Title` |
| `titleMedium` | `Subtitle` |
| `titleSmall`, `labelLarge` | `Label` |
| `bodyLarge`, `bodyMedium` | `Body` |
| `bodySmall`, `labelMedium`, `labelSmall` | `Caption` |

So a Material 3 text field uses `Body`, 14 sp, not Material's 16 sp.

### Shapes

| Material 3 size | Suite shape |
|---|---|
| `extraSmall`, `small` | `Field`, 12 dp |
| `medium`, `large` | `Card`, 16 dp |
| `extraLarge` | `Sheet`, 28 dp |

Components set their shape themselves; this mapping is the fallback.
Buttons and chips use the pill described under [Shape](#shape), the
floating action buttons and cards `ShkShapes.Card`. The text field's box
and the pressed state of a checkbox, switch or radio button row, or of a
list item, use `ShkShapes.Field`.

## Components

Each component is one function in `core/design`, built on Material 3.
Apps call these, never Material 3. `ShkListItem`, `ShkSectionHeader`
and the three states are laid out by `core/design` itself, from
Material 3's text, icons, pressed state, progress circle and tonal
button. That way the text of list items and section headers lines up
with the rest of the screen, as the rows of a checkbox, switch or radio
button do (see [Rows](#rows)).

The top bar, the navigation bar and rail, and the list and detail are
laid out by `core/design` itself too, from Material 3's text, icons,
icon buttons and pressed state. Material 3's
small top app bar is made for one line of title at a fixed height, and a
title that wraps at font scale 2.0 needs the bar to grow. The bar and the
rail are laid out here so that their icons grow with the text, as the
icon rule asks, and the rail grows with its labels.

### Which one to use

| Component | Use it for | Not for |
|---|---|---|
| `ShkFilledButton` | The main action of a screen, such as "Save". At most one on a screen. | Every action. Too many filled buttons and none stands out. |
| `ShkTonalButton` | An action that matters, but less than the main one, such as "Share" next to "Save". | Sheets and dialogs. They are already `surfaceHigh`, so its fill would not show. Use a text button there. |
| `ShkTextButton` | Actions in dialogs and sheets ("Cancel", "Delete"), in cards and lists, and the less common action next to a filled button. | The main action of a screen. |
| `ShkIconButton` | A common action whose icon is clear on its own, such as search in a top bar. | An action whose icon needs explaining. Use a button with text. |
| `ShkFloatingActionButton` | The one positive action a screen is for, such as adding a note. It floats in the bottom end corner. | Delete, or a second action on the same screen. |
| `ShkExtendedFloatingActionButton` | The same, with text, when the icon alone is not clear. It can collapse to its icon while a list scrolls (`expanded = false`). | The same as above. |
| `ShkFilterChip` | Turning a filter on or off, such as "Done" above a list of tasks. Several sit in a group. | Actions. Use an assist chip or a button. |
| `ShkAssistChip` | A small, optional action related to the content near it, such as "Add a reminder" under a task. | The main action. Use a button. |
| `ShkTextField` | Typing text, such as a name, an amount or a short note. | Choosing from a few fixed options. Use radio buttons. |
| `ShkTextEditor` | Writing long text, such as the text and the title of a note, with no box around it. The app can style ranges, take taps on some and offer one TalkBack action. | A value with a label, such as a name. Use a text field. |
| `ShkCheckbox` | An option in a form that is saved later, such as "Remind me" in a new task. Several in a group can each be on. | A setting that takes effect at once. Use a switch. |
| `ShkSwitch` | A setting that takes effect as soon as it changes, such as "Daily reminder" on a settings screen. | An option in a form that is saved later. Use a checkbox. |
| `ShkRadioButton` | One choice out of a few that are all shown, such as the unit "Millilitres" or "Ounces". Put them in a `ShkRadioGroup`. | More than about six options, or options that change. Use a list. |
| `ShkSlider` | A value in a range where the exact number matters less than where it sits, such as a daily goal. | A value that must be exact. Use a text field. |
| `ShkProgressBar` | How far something has got, such as how much of a daily goal is drunk. | Picking a value: use a slider. A wait whose end is not known: use a loading state. |
| `ShkProgressCircle` | Work under way in a small place with no room for words, such as the square of a photo while it is made. | A screen or list whose content is on its way: use a loading state, which says what is loading. |
| `ShkCard` | One item set apart from the things around it, such as a note in a list of notes. Give it `onClick` when tapping it opens the item, and `selected` when it is the item open beside the list. | Rows of things that look alike. Use list items. |
| `ShkListItem` | One row in a list of things that look alike, such as tasks or files. Give it `onClick` when tapping it opens or changes something, `selected` when it is the item open beside the list, `onCheckedChange` for a tick box at its start, such as the box of a task, and `onLongClick` when several rows can be chosen. | A setting with a value: use a setting row. A setting that turns on and off: use a switch. |
| `ShkSettingRow` | A setting that shows its value under its name, such as "App lock" and "On". A tap opens what changes it. | A setting that turns on and off in place. Use a switch. |
| `ShkSectionHeader` | The heading of a group on a screen, such as "Today" above a list of tasks. | The title of a screen. Each screen has one title. |
| `ShkDivider` | A line between groups, where space alone does not show where one ends. | Between every two list items. Most lists need no line. |
| `ShkEmptyState` | What a screen or list shows when it has nothing yet, such as "No notes yet", or no results. | Content that is still loading. |
| `ShkLoadingState` | What a screen or list shows while its content is on its way, when the wait is long enough to notice. | A short wait. Show nothing; a flash of it is worse. |
| `ShkErrorState` | What a screen or list shows when its content could not be shown, such as "Could not open the backup". | A wrong value the user typed. Use the text field's error. |
| `ShkErrorLine` | One line in a form or on a screen that still shows its content: that a field without an error of its own was refused, such as "Choose at least one day.", or that a save failed. It stands beside what it is about, only while it is true. | The error of a text field: give it to the field. Content that could not be shown: use an error state. |
| `ShkScreen` | Every screen: its background, its top bar, and its content in the margins. | Part of a screen. |
| `ShkTopBar` | The top of every screen: its title, Back when it was opened from another screen, and up to three actions for the whole screen, such as search. Pass it as the `topBar` of `ShkScreen`. | An action that needs words. Use a button in the content. |
| `ShkNavigationScaffold` | Switching between the three to five main places of an app, such as Today, History and Settings. It wraps all of the app's screens. | Going deeper, from a list to one item. Use `ShkListDetailScaffold` and Back. An app with one place needs none. |
| `ShkListDetailScaffold` | A list and one item from it, such as notes and the open note. | A list whose items do not open. Use list items on a `ShkScreen`. |
| `ShkLicencesScreen` | The screen that Settings opens under **Licences**, in every app. The app gives its name, its own list of parts and what Back does. Each part is a `ShkLicensedPart`, with its notice and its licence text as files of the app ([third-party.md](third-party.md)). The row in Settings has the same words, `shk_licences`. | Anything else. It is one whole screen, not a component. |
| `ShkDialog` | A question to answer before going on, such as "Delete this note?" before something that cannot be undone. | News that needs no answer: use a snackbar. More than a few choices or fields: use a sheet or a screen. |
| `ShkProgressDialog` | Work the user started, must wait for and cannot stop, such as "Writing the backup". | Content that is on its way: use a loading state in the screen. Work the user may stop: use a dialog with a way out. |
| `ShkBottomSheet` | A few actions or a short form about what is on the screen, such as what to do with a note. Actions that need a second line of text. | A question that needs an answer: use a dialog. A few short actions: a menu is lighter. |
| Snackbar (`ShkSnackbarHostState`) | A short message about something that just happened, with at most one action, such as "Note deleted" with Undo. | Something that went wrong with what a screen shows: use an error state. A question: use a dialog. Anything that must not be missed: it goes away by itself. |
| `ShkUndoSnackbar` | Every snackbar that can have **Undo**. The app holds which snackbar shows, and hears once whether **Undo** was tapped or the snackbar went away. All of it must be said, without a default: the words, whether there is an **Undo**, and what follows either way. | A message without **Undo** on a screen that never shows one: `show` of `ShkSnackbarHostState` is enough. |
| `ShkMenu` | A short list of actions that opens from a button, such as Rename and Delete behind "More options" in a top bar (`menuItems`). | More than about six actions, or actions that need a second line: use a sheet. The main action of a screen. |
| `ShkDatePicker` | Choosing one day, such as when a task is due. | A range of days. It picks one. |
| `ShkMonthGrid` | What a month holds, day by day, and a way to go to one of its days, as in Calendar. | Picking a date for a form: use the date picker. A window narrower than 336 dp: show a list of days. |
| `ShkSquareGrid` | Many pictures that the user looks through, such as photos under the day they are from, or albums. | A few lines of text with a small picture each: use `ShkListItem` with `image`. |
| `ShkTimePicker` | Choosing a time of day, such as when a reminder rings. | A length of time, such as 20 minutes: use a text field or a slider. |

Material 3 also has input chips (a removable tag) and suggestion chips.
They are built when the first app needs them, not before (owner
decision).

The inputs leave out these parts of Material 3: the checkbox with a
third, mixed state, the range slider and the vertical slider, and text
field icons, prefixes and placeholders. They are built when the first
app needs them, not before (owner decision). The text field has a
suffix, because Water needed one for its amounts
([Optional parts for Water's screens](#optional-parts-for-waters-screens)).

The card, the list item, the divider and the states leave out, in the
same way: the elevated and the filled card, a card that can be
selected, a list item with a third "overline" line or with an image, a
control or an icon button at the end of a list item, the vertical
divider, and a progress circle that shows how far it has got. A row
with a switch at its end is a `ShkSwitch`.

The top bar, the navigation and the list and detail leave out: Material
3's medium and large top bars, a top bar that shrinks or changes colour
while the content scrolls, badges on destinations, a disabled
destination, the navigation drawer, moving or animating between panes,
and panes the user can resize. They are built when the first app needs
them. The top bar's menu of more actions is its `menuItems`, a
`ShkMenu`. Where the floating action button goes in these layouts is in
[Floating action button and snackbar](#floating-action-button-and-snackbar).

The dialog, the sheet, the snackbar, the menu and the pickers leave
out, until an app needs them: Material 3's full-screen dialog, the date
range picker, a sheet with a half-open step or one that stays on the
screen without dimming it, a snackbar that stays until it is closed or
has a close button, and menus with sub-menus, rows that can be checked,
dividers or text at the end of a row.

The time picker is built from the suite's own parts, not from Material
3's (owner decision). Material 3's AM and PM buttons are 40 dp tall,
under the 48 dp of rule 7, and the touch targets of the numbers on its
clock face lie on top of each other, most of all in the two rings of the
24-hour clock. The suite's time picker has a field for the hour and one
for the minute, with large numbers and the number keyboard, and AM and
PM as radio buttons, only with the 12-hour clock. It has no clock face.
This record is enough; the decision needs no ADR (owner decision).

A list item can be selected, for the list and detail (owner decision).
See [How they look](#how-they-look).

### How they look

| Component | Fill | Text and icon | Outline | Shape | Drawn size |
|---|---|---|---|---|---|
| Filled button | `accent` | `textOnAccent` | None | Pill, 20 dp | 40 dp tall |
| Tonal button | `surfaceHigh` | `text` | None | Pill, 20 dp | 40 dp tall |
| Text button | None | `accent` | None | Pill, 20 dp | 40 dp tall |
| Icon button | None | The current content colour | None | Circle | 40 by 40 dp |
| Floating action button | `accent` | `textOnAccent` | None | `Card`, 16 dp | 56 by 56 dp |
| Extended floating action button | `accent` | `textOnAccent` | None | `Card`, 16 dp | 56 dp tall |
| Filter chip, not selected | None | `text` | `outline` | Pill, 16 dp | 32 dp tall |
| Filter chip, selected | `accent` | `textOnAccent`, with a check mark | None | Pill, 16 dp | 32 dp tall |
| Assist chip | None | `text`, icon in `accent` | `outline` | Pill, 16 dp | 32 dp tall |

The inputs:

| Component | Off, or not focused | On, selected or focused | Shape | Drawn size |
|---|---|---|---|---|
| Text field | Box outlined in `outline`, 1 dp. Label above and help under in `textSecondary`. Text in `text`. | Box outlined in `accent`, 2 dp, and label in `accent`. In error, the box, the label and the line under the box are `error`. | `Field`, 12 dp | Box 56 dp tall at one line, with the label above it and the help under it |
| Checkbox | Box outlined in `textSecondary` | Box filled with `accent`, check mark in `textOnAccent` | Square, 2 dp corners | 20 dp box, in a row at least 48 dp tall. It grows with the font size. |
| Switch | Track `surfaceHigh`, outlined in `outline`. Thumb `outline`. | Track `accent`. Thumb `textOnAccent`, with a check mark in `accent`. | Fully round | 52 by 32 dp, at the end of a row at least 48 dp tall |
| Radio button | Ring in `textSecondary` | Ring and dot in `accent` | Circle | 20 dp, in a row at least 48 dp tall. It grows with the font size. |
| Slider | Track after the thumb in `outline`, its step marks in `background` | Track before the thumb, and the thumb, in `accent`. Its step marks in `textOnAccent`. | Rounded track | Track 16 dp tall, thumb 4 by 44 dp |

The progress bar:

| Component | The part not yet reached | The part reached | Shape | Drawn size |
|---|---|---|---|---|
| Progress bar | `outline` | `accent`, from the start edge, so from the right in right-to-left languages | Round ends | 8 dp tall, as wide as the space it is given |

- It uses the slider's pair of colours: the outline is at least 3:1 on
  every background, as WCAG asks for the parts of a control.
- It is drawn with Foundation's canvas, not Material 3's linear
  indicator, which leaves a gap between the two parts and draws a dot at
  the end.

The card, the list item, the section header, the divider, the states and
the error line. The row of a setting is a list item:

| Component | Fill | Text and icon | Outline | Shape | Size |
|---|---|---|---|---|---|
| Card | `surface` | `text`, unless the content picks another | `outline`, 1 dp | `Card`, 16 dp | Fills the width. Content 16 dp in from the edges. |
| List item | None. Selected: `surfaceHigh`, with a bar in `accent` at its start edge. | Main line `text` in `Subtitle`. Second line `textSecondary` in `Body`. Text at the end `textSecondary` in `Caption`. Icon `textSecondary`. | None | Pressed and selected: `Field`, 12 dp. The bar: 4 dp wide, rounded ends. | Fills the width, at least 48 dp tall. Content at the edges; touch target, pressed state and selected mark 8 dp past them. See [Rows](#rows). |
| Section header | None | `accent`, in `Subtitle` | None | None | Fills the width. 24 dp above, 8 dp below. Text at the start edge. |
| Divider | `divider` | None | None | None | 1 dp tall, fills the width. |
| Empty state | None | Title `text` in `Title`, centred. Body `textSecondary` in `Body`, centred. Icon `textSecondary`. A tonal button. | None | None | Fills the width, 24 dp above and below. Icon 48 dp. Centred in the height it is given; when its content is taller, it scrolls. In a list or a screen that scrolls, it takes the height of its content. |
| Loading state | None | A turning circle in `accent`, 4 dp wide. Text `textSecondary` in `Body`, centred. | None | Circle | Circle 40 dp. Fills the width, 24 dp above and below. Centred in the height it is given; when its content is taller, it scrolls. In a list or a screen that scrolls, it takes the height of its content. |
| Error state | None | As the empty state, with the suite's error icon in `error`. | None | None | As the empty state. |
| Error line | None | `error`, in `Body` | None | None | As its text. It brings no space of its own. |

The top bar, the navigation and the list and detail:

| Component | Fill | Text and icon | Line | Shape | Size |
|---|---|---|---|---|---|
| Top bar | None: it is part of the screen | Title `text` in `Headline`. Icons `text`. | None | None | Fills the width, at least 64 dp tall. Title at the screen margin; the icons of Back and of the last action on the margins. |
| Navigation bar | `surface` | Label `textSecondary` in `Label`, centred under the icon. Icon `textSecondary`. | `divider`, 1 dp, along its top | None | Fills the width. Destinations side by side, each as wide as the others, or wider if one of its words needs it ([Large text](#large-text)). 80 dp tall at font scale 1.0. |
| Navigation rail | `surface` | As the bar | `divider`, 1 dp, along its end | None | Fills the height. 80 dp wide at font scale 1.0. Destinations from the top, 4 dp apart. |
| Selected destination | Pill in `accent` behind the icon | Label `text`. Icon `textOnAccent`. | None | Pill, 56 by 32 dp at font scale 1.0 | As the others |
| List and detail, two panes | None: each pane is a screen | None | `divider`, 1 dp, between the panes | None | List pane 360 dp wide, the detail the rest. |

The dialog, the sheet, the snackbar, the menu and the pickers:

| Component | Fill | Text and icon | Line | Shape | Size |
|---|---|---|---|---|---|
| Dialog | `surfaceHigh` | Title `text` in `Title`. Text `textSecondary` in `Body`. Buttons are text buttons in `accent`, or `error` for one that deletes. | `outline`, 1 dp, all round | `Sheet`, 28 dp | 280 to 560 dp wide, 24 dp padding, at least 16 dp from the edges of the window. |
| Bottom sheet | `surfaceHigh` | Title `text` in `Title`. The handle is a bar in `outline`, 32 by 4 dp. | `outline`, 1 dp, along the top and down the sides | `Sheet`, 28 dp, at the top only | Fills the width, at most 640 dp, in the middle. As tall as its content, at most the window. Content at the screen margin. |
| Snackbar | `text` (Material 3's inverse surface) | Message `background` in `Body`. The action is a text button in the other theme's `accent`. | None | `Field`, 12 dp | Fills the width inside the screen margins, at most 600 dp, in the middle. At least 48 dp tall. |
| Menu | `surfaceHigh` | Rows `text` in `Label`, icons `textSecondary`. A row that deletes is `error`. | `outline`, 1 dp | `Card`, 16 dp | As wide as its widest row, 112 to 280 dp. Rows at least 48 dp tall. |
| Date picker | `surfaceHigh`, as a dialog | Title `textSecondary` in `Label`. The chosen date `text` in `Headline`. Days `text`; the chosen day `textOnAccent` on a circle in `accent`; today ringed in `accent`. | As a dialog, and a line in `divider` under the date | `Sheet`, 28 dp | 360 dp wide, the width Material 3's month needs. |
| Month grid | None: it is part of the screen | Numbers `text` in `Body`, in the months beside it `textSecondary`. The chosen day `textOnAccent` on a circle in `accent`. Names of the weekdays and the "+" `textSecondary`. Dots in the colours of the marks. | Today's ring `accent`, 2 dp. The line across a day `textSecondary`, 3 dp. | Circle. Pressed: `Field`, 12 dp. | Seven equal columns, each at least 48 dp. A day is 53 dp tall at font scale 1.0. Circle 28 dp, ring 36 dp, growing with the text. Dots and "+" 6 dp, 8 dp at most. |
| Time picker | `surfaceHigh`, as a dialog | Title `text` in `Title`. The hour and the minute `text` in `Headline`, in text fields. AM and PM are radio buttons. | As a dialog | `Sheet`, 28 dp | 280 to 560 dp wide. |

- Every pair in the six tables is one the contrast tests already check,
  except the dot at the end of a slider's track (below). The snackbar's
  pairs are Material 3's inverse roles: "inverseOnSurface on
  inverseSurface" and "inversePrimary on inverseSurface" in
  `ShkThemeMaterialTest`.
- No component has a shadow, in any state. Material 3's elevation is
  turned off, also for a mouse hovering and a chip being dragged
  (ADR 0017, point 5).
- A text field's label sits above its box, never in its border. Material
  3 puts the label in the border once the field has text, and it keeps
  room there for one short line only. A label that wraps at a large font
  size would stick out above the field and cover what is there.
  Material 3 1.4 offers a label above only for its newer field that
  takes a `TextFieldState`. `ShkTextField` takes a `String` and
  `onValueChange` instead, which fits the one immutable state a view
  model exposes (CLAUDE.md, "Architecture rules"). It draws the label
  above the box itself, inset 4 dp, in `Caption`, as Material 3 does
  (owner decision).
- A text field that gets the focus without a tap, from its screen or from
  the keyboard's **Next** key, has the cursor after its text. Compose's own
  field that takes a `String` puts it before the first letter, where
  nobody goes on typing. A tap puts the cursor where the finger is.
  Without the focus a long text shows from its start.
- The box of a checkbox and the ring of a radio button that are off are
  `textSecondary`, as in Material 3. That is stronger than the outline
  (8.35:1 against 4.03:1 on the light background), because they are small
  and thin.
- Material 3 draws the check mark on a switch's thumb in its "on primary
  container" colour. This theme maps that role to `textOnAccent`, the
  thumb's own colour, so the mark would not show. `ShkSwitch` draws it in
  `accent`.
- The track after a slider's thumb is `outline` (owner decision).
  Material 3 uses the higher surface colour there, which is 1.22:1 on
  the background. WCAG asks for 3:1 for the parts of a control, and the
  outline is at least 3.30:1 on all three backgrounds. The step marks on
  it are the background colour, so they stand out from the track by the
  same pair.
- Material 3 marks the end of a slider's track with a dot in the accent.
  On the outline it is 1.64:1 in the light theme and 2.67:1 in the dark
  one. It repeats what the track already shows, where the range ends.
- A selected filter chip is filled with the accent colour, because the
  accent is the colour of selection (owner decision).
  Material 3's default, the higher surface colour, is hard to tell from
  not selected. It also shows a check mark, so the state does not depend
  on colour alone.
- A card is drawn the way every raised surface is: the surface colour
  and a 1 dp outline, no shadow (rule 5 and ADR 0017, point 5). It is
  Material 3's outlined card, with its shadow turned off in every state,
  also while it is dragged.
- The main line of a list item and a section header both use `Subtitle`,
  as the type table says. The section header is in the accent colour, so
  it does not look like the first list item under it (owner decision).
  Android's own settings draw their group headings in the accent colour
  too.
- A list item's icon takes as much space as a checkbox, with the same gap
  to its text, so their text lines up.
- A divider is the `divider` colour, lighter than the outline of a
  control, because it is decorative (owner decision). See
  [Colour](#colour).
- The text of the states is centred, because it stands alone in the
  middle of a screen. Text everywhere else starts at the start edge.
- The title of a top bar is in `Headline`, because the type table makes
  that the style of a screen's title (owner decision).
  Material 3's small top app bar uses its "title large" style, which
  this theme maps to `Title`.
- A top bar's title starts at the screen margin, where the content under
  it starts. The icons of the Back button and of the last action sit on
  the margins; only their touch targets reach past them, as those of
  rows do ([Rows](#rows)). Beside a button, the title starts where the
  button's touch target ends, 12 dp from its icon, the gap between a list
  item's icon and its text.
- The selected destination's icon sits on a pill in the accent colour,
  because the accent is the colour of selection, as on a selected filter
  chip (owner decisions). Material 3's default, the higher surface
  colour, is 1.11:1 on the bar's surface in the light theme, and hard to
  tell from not selected. The accent pill is 5.99:1 there, and 10.94:1
  in the dark theme. The pill is there or not, so the choice does not
  rely on colour alone.
- The bar and the rail are the surface colour, with a line in the
  divider colour on the side of the content (owner decision). In the
  dark theme the surface is close to black, so the line is what sets
  them apart. The line only separates, so it is the divider colour, as
  between two panes.
- The list pane is 360 dp wide, as in Material 3's list and detail
  (owner decision). That is about the width of a phone, so a list looks
  the same in a pane as on a phone.
- The space under a top bar is the screen margin, 16 or 24 dp, as on
  every side of a screen (owner decision). Material 3 leaves none above
  a list.
- A selected list item marks the item that is open beside the list, in
  two panes. It must show with more than a change of colour (owner
  decision). So besides the higher surface colour over its pressed
  area, it has a bar in the accent colour along its start edge: 4 dp
  wide, in the 8 dp before the text, so the text does not move, and
  12 dp short of the top and the bottom, clear of the rounded corners.
  The bar is accent on the higher surface, which the contrast tests
  already check, 4.5:1 or more. The fill alone is 1.22:1 on the
  background, too little to show a state by itself.
- Text on buttons, chips and floating action buttons uses the `Label`
  style. The text of a checkbox, switch, radio button or slider uses
  `Body`, and so does the text typed in a field. The label above a text
  field and the line under it use `Caption`, as in Material 3.
- Disabled components use Material 3's disabled colours: text and icons in
  the `text` colour at 38 % opacity, fills in the `text` colour at 10 to
  12 %. The text next to a disabled checkbox, switch, radio button or
  slider dims the same way. WCAG does not ask for contrast on a control
  that is turned off.
- The dialog, the sheet, the menu and the pickers are raised surfaces,
  so they are the higher surface colour with a 1 dp outline and no shadow
  (rule 5). Material 3's shadows on them are turned off. The dialog and
  both pickers share one panel.
- A sheet's bottom sits on the edge of the window, so its outline runs
  along the top and down the sides only. Material 3 draws a sheet's
  modifier where the sheet would be before it slides up, so the suite
  draws the outline and the handle inside the sheet itself.
- The snackbar is the suite's own. Material 3's draws a shadow that
  cannot be turned off. It is drawn in the inverse colours that
  `ShkTheme` already maps for snackbars: the text colour as its fill, so
  it stands out on every surface in both themes without an outline
  (owner decision).
- A menu has the `Card` corners of a raised surface, 16 dp. Material 3
  gives menus its smallest corners, which this theme maps to `Field`,
  12 dp (owner decision).
- A row of a menu uses `Label`, as Material 3 does, because each row is
  an action.
- The date picker is Material 3's, in the suite's panel, with the suite's
  title and headline. Material 3's headline keeps the date to one line,
  which cuts off a long date at font scale 2.0; the suite's wraps. The
  line under the headline only separates, so it is the divider colour.

#### Rows

A list item, a section header, and the row of a checkbox, switch or
radio button follow one rule (owner decision):

1. Their content starts and ends at the edges of the space they are
   given. That is where the page title and all other text start, so the
   text of rows lines up with everything else on the screen.
2. Only the touch target, the pressed state and the selected mark of a
   row, a rounded `Field`, reach 8 dp (`ShkSpacing.Small`) past those
   edges, on both sides. The bar of a selected list item sits in that
   space before the text. TalkBack's focus box covers the same area. So the highlight
   never touches the text.
3. A section header cannot be touched, so nothing of it reaches past
   the edges.

The screen margins (16 and 24 dp) and the padding of a card (16 dp) are
wider than 8 dp, so the highlight stays inside them. Inside anything
that leaves less than 8 dp at its sides and cuts off what reaches past
it, the highlight would be cut. Rows side by side need at least 16 dp
between them, so their touch targets do not overlap. The Catalog's
columns are 16 dp apart.

`shkRow` in `ShkRows.kt` does this, for every row.

### Windows of their own

The dialog, the sheet, the menu and the two pickers open in a window of
their own, over the screen. An app shows a dialog or a picker while its
state says so, and stops showing it in `onDismissRequest`. A menu and a
sheet stay in the screen, and are shown by their state: `expanded` and
`visible`.

1. A tap on an action of a dialog, a picker or a menu calls it, then
   `onDismissRequest`. A tap outside it and Back call only
   `onDismissRequest`. So the app writes one line to close it.
2. A sheet's content is the app's own, so a tap on a row only calls the
   row. The row closes the sheet by setting `visible` to false. The sheet
   then slides down before it goes, as it does for a swipe, a tap above
   it, Back and TalkBack's "Dismiss" (owner decision). A finger that
   holds the sheet only delays that.
   Set `visible` to true again while it slides, or leave it true in
   `onDismissRequest`, and it slides back up.
3. The dialog and the pickers keep 16 dp from the edges of the window.
   When they are taller than the window, as at font scale 2.0 on a phone
   held sideways, everything above their buttons scrolls, and the buttons
   stay in reach. A sheet's content scrolls in the same way.
4. The date picker's month needs 360 dp. In a narrower window the 16 dp
   beside it shrink first. In a window narrower than 360 dp, as on a
   phone with a large display size, Material 3 would cut off the last
   days of each week, so the picker offers typing the date only.

A window cannot be drawn on a page beside others, so the Catalog could
not show every state of these components at once. Each has a second
function that draws the same panel in place, without the window, the
dimmed screen or any motion: `ShkDialogInPlace`, `ShkBottomSheetInPlace`,
`ShkSnackbarInPlace`, `ShkMenuInPlace`, `ShkDatePickerInPlace` and
`ShkTimePickerInPlace`. They carry the `ShkInPlace` opt-in, at the error
level: a module that calls one without `@OptIn(ShkInPlace::class)` does
not build. Only the Catalog opts in. A panel in place is no pane, so
TalkBack does not announce every sample on a page.

Material 3 marks its date picker, its bottom sheet and parts of them as
experimental. `core/design` opts in where it uses them, and only there.
An update of Material 3 may change them; the tests and screenshots show
it if so. The owner accepted this, and the date picker offering typing
only in a window narrower than 360 dp (owner decision).

### Floating action button and snackbar

`ShkScreen` takes `floatingActionButton` and `snackbarHostState`.

1. The button sits in the bottom end corner of the screen, on the screen
   margins, above the content. It stays there while the content scrolls.
2. A scrolling screen leaves room at the end of its content, as tall as
   the button and the margin, so the last item can scroll clear of it.
3. On a screen with the button, an empty, loading or error state takes
   the space above it:
   `Modifier.weight(1f).padding(bottom = button height + ShkSpacing.Large)`.
   The screen measures the button with `onSizeChanged` on the button's
   modifier. So the state is centred above the button. Scrolled to its
   end, its last words and its own button, if it has one, stay clear of
   the floating button.
4. A snackbar appears at the bottom, inside the margins and 16 dp above
   the button. The button does not move.
5. The button belongs to the screen at every window width. With a
   navigation bar it sits above the bar; beside a rail it sits in the
   screen's corner, not in the rail. In a list and detail it belongs to
   the screen of its pane.

This place for the button is the owner's decision. Material 3 puts it
in the rail on wide windows; keeping it in the screen keeps one rule for
every width and keeps the rail unchanged.

### Optional parts for Water's screens

Four components have a part that Water's screens use. Each is optional,
and its default leaves every other use as it is (owner's decision). Each
has a sample at the end of its component's page in the Catalog.

| Component | Part | What it does |
|---|---|---|
| `ShkDialog` | `ShkDialogAction(closesDialog = false)` | A tap only calls the action, and the dialog stays open. Use it for Save in a dialog with a field: when the value is refused, show the reason as the field's `errorText`, which TalkBack announces, and stop showing the dialog once the value is taken. |
| `ShkTimePicker` | `refuse` | "OK" asks it first. When it returns words, such as "Until must be at least 30 minutes after From.", the dialog stays open, keeps the time typed, and shows the words under the fields in `error`, as a polite live region that TalkBack announces. Typing hides them. |
| `ShkTextField` | `suffix` and `suffixDescription` | A short unit after the typed text, inside the box, such as "ml", in `textSecondary`. TalkBack reads `suffixDescription`, such as "millilitres", with the label, or the suffix itself without one. |
| `ShkListItem` | `trailingIcon` | A decorative icon at the very end of the row, after the trailing text, in `textSecondary`, such as a check next to "Goal reached". It grows with the text. Say in the text what it shows. |

### Optional parts for backup and the recovery key

Water's backup and restore, and the dialog for the moment the recovery
key is first needed, use two parts of the dialog (owner's decision).
Each has a sample at the end of the Dialogs page in the Catalog.

| Component | Part | What it does |
|---|---|---|
| `ShkDialog` | `otherAction` | An optional third button, for a question with two answers and a way out, such as "Create a recovery key", "I already have one" and "Not now". It sits between the way out and the confirm button. When the buttons do not fit side by side, they go one above the other: the confirm button on top, the way out lowest. Two buttons are easier to choose from, so use it rarely. Its default is none, which leaves every other dialog as it is. |
| `ShkProgressDialog` | New | A dialog that only says what the app is doing, with a turning circle, while the user waits: "Writing the backup". It has no button. A tap outside it and Back do nothing. The caller stops showing it when the work has ended, and then says how it ended, for example in a `ShkDialog`. It looks like every dialog: the higher surface colour, a 1 dp outline, 280 to 560 dp wide. Its words wrap. |

1. TalkBack reads the words of a progress dialog and "in progress" as
   one item, and announces them when the dialog opens. The dialog has no
   title of its own, so the words are announced once, not twice.
2. Neither part changes a dialog that does not use it.
3. Open: how TalkBack announces the progress dialog on a real phone. A
   unit test shows what it would read, not that it speaks.

### Optional part for Tasks' screens

Tasks' rows use one part of the list item
([Tasks' specification](../apps/tasks/spec.md#changes-to-shared-modules)).
Its default, none, leaves every other row as it is. It has samples on
the Lists page of the Catalog.

| Component | Part | What it does |
|---|---|---|
| `ShkListItem` | `checked`, `onCheckedChange`, `checkedDescription` and `checkActionLabel` | With `onCheckedChange`, a tick box at the start of the row, such as the box of a task, ticked while `checked` is true. The box is a touch target of its own, at least 48 dp, beside the row's tap: from the start of the row's touch target to where the text starts. Its box is drawn where the box of a `ShkCheckbox` is, grows with the text and dims with the row. TalkBack skips the box and still reads the row as one item: its text, then `checkedDescription`, such as "not done", and it offers the tick as an action named `checkActionLabel`, such as "Mark as done". Without them it says "Ticked" or "Not ticked", and "Tick" or "Clear the tick". |

### Parts for Notes' screens

Notes' screens use a new component and five parts of others
([Notes' specification](../apps/notes/spec.md#changes-to-shared-modules)).
Each part's default leaves every other use as it is. Each has a sample
in the Catalog: the text editor on the Text fields page, the image on
the Lists page, the selected card on the Cards page, the progress
dialog with a bar on the Dialogs page, and the two parts of text on the
Type page.

| Component | Part | What it does |
|---|---|---|
| `ShkTextEditor` | New | A place to write long text with no box: the text sits on the screen in its style, `Body` or `Title`, at least 48 dp tall. Its hint shows in `textSecondary` while it is empty. TalkBack reads the hint as its label, also once it has text, and reads the text as it is. `looks` style ranges of the text, `ShkTextLook`: `Quiet` in `textSecondary`, `Heading` in the size and weight of `Subtitle`, `Bold`, `Italic`, `StruckThrough`. Showing never changes the text, and a range that does not fit is left out. A tap on one of `tapRanges`, such as the box `[ ]` of a checklist item, calls `onTapRange` and neither moves the cursor nor opens the keyboard. Each range is a touch target at least 48 by 48 dp around its characters; where two overlap, as for the boxes of two items one under the other, a tap goes to the nearer one. `action` is one action TalkBack offers on it, such as "Tick". `errorText` shows under it in `error` and is announced once, as the field's error. Selected text is filled with `accent` at 30%, fainter than Material 3's 40%, so that `text` and `textSecondary` keep 4.5:1 on it over `background`, where the editor is drawn. `keyboardLearns = false` asks the keyboard not to learn, as the text field does. It keeps the keyboard's composing region while the caller gives back the text and selection it reported, so a word being typed is not cut off. Each change goes to `onChange` with the text it was made on, `madeOn`, also when the keyboard makes several before the next frame. When both texts are the same, only the cursor or the selection moved, and the caller keeps the text it holds. |
| `ShkListItem` | `image` | A small picture at the start of the row, in place of `icon`, such as an image that a file of a note holds. It is drawn as it is, not tinted, cut to a 40 dp square with `Field` corners, and grows with the text as an icon does. `shkListItemImageSide()` gives the side it shows at, so a caller decodes a photo at that size. It is decorative: TalkBack reads nothing for it. |
| `ShkCard` | `selected` | With `onClick`, the card is marked as the one that is open, such as the note beside the list in two panes: filled with `surfaceHigh`, with a bar in the accent colour along its start edge, as a selected list item has, clear of the card's 16 dp corners. TalkBack reads "selected". Cards that are not selected say nothing about it. |
| `ShkProgressDialog` | `fraction` | For work that says how far it has got, such as a copy of a file: the words, a `ShkProgressBar` and the percent under it, in the phone's number format, in place of the circle. TalkBack announces the words when the dialog opens, and reads the bar as the words and the percent. Null, the default, shows the circle. |
| `ShkText` | `maxLines` and `bold` | `maxLines` stops the text at that many lines with "…", only for a preview of something that opens whole elsewhere, such as the first lines of a note in the list. `bold` draws ranges of the text bold, such as what matches a search. TalkBack reads the text as it is. |

1. The selected card and the two parts of `ShkText` are the owner's
   decisions for the screens of Notes: the open note is marked from
   840 dp, and the rows of the list are cut at two lines and show the
   match of a search in bold.

### Optional parts for Budget's screens

Budget's screens use one part of the list item and one of the top bar
([Budget's specification](../apps/budget/spec.md#changes-to-shared-modules)).
Each part's default leaves every other use as it is. Each has a sample
in the Catalog: the progress bar on the Lists page, the announced title
on the Top bars page.

| Component | Part | What it does |
|---|---|---|
| `ShkListItem` | `progress` | A bar under the text of the row, from 0 to 1, such as a category's spending against its limit: drawn as a `ShkProgressBar` is, 8 dp tall with 8 dp above it, as wide as the text, full past 1 and dimmed with the row. TalkBack still reads the row as one item, its text only: the bar is neither an item nor a progress bar. Say in the text how far it is. |
| `ShkTopBar` | `announceTitle` | The title is a polite live region as well as a heading, so TalkBack announces a new title when it changes, such as the month after **Next month**. Use it only for a title that changes on the screen. |

### Parts for Meals' screens

Meals' form shows a photo that is being made as a square with a turning
circle in it, and shows its snackbars on its sheet (owner's decisions,
[Meals' specification](../apps/meals/spec.md#changes-to-shared-modules)).
Each has a sample in the Catalog: the circle at the end of the Progress
bars page, the sheet with a snackbar, in room of its own, at the end of
the Bottom sheets page.

| Component | Part | What it does |
|---|---|---|
| `ShkProgressCircle` | New | A circle in `accent` that turns while work is under way, 40 dp at every font size, as the loading state's circle. TalkBack reads its `label`, such as "Adding a photo", and "in progress" as one item. It is not a live region: the screen says in words, once, what has started. |
| `ShkBottomSheet` | `snackbarHostState` | While the sheet is open, the snackbars of that state show at its bottom, inside the margins and clear of the navigation bar and the keyboard, as on a screen: over its content, or under it with `roomForSnackbar`. For a tall sheet, such as a form, whose messages would otherwise show under it. Pass the state to the sheet only while it is visible, and not to the screen under it then, so each snackbar shows in one place and TalkBack announces it once. The default, none, leaves every other sheet as it is. |
| `ShkBottomSheet` | `roomForSnackbar` | Set it in every sheet that has a `snackbarHostState`. A snackbar then shows under the content, in room that the sheet makes for it, so that **Undo** never lies over **Save** and no snackbar hides a field that is typed in. The sheet grows by that room; one that fills the window already gives its content less height, and the content scrolls. The room goes with the snackbar. It is off by default only for the sheets that still show a snackbar over their content. |

### Parts for Calendar's screens

Calendar's screens use a new component and one part of two others
([Calendar's specification](../apps/calendar/spec.md#changes-to-shared-modules)).
Without a mark, every row is as it was. Each has a sample in the Catalog:
the grid on its own page, the marks on the Lists, Selection controls and
Colours pages.

| Component | Part | What it does |
|---|---|---|
| `ShkMonthGrid` | New | The names of the weekdays, and under them a row for each week of a month. The app gives whole weeks of `ShkMonthDay`, from the first day of the week where the phone is, and changes the chosen day when a tap calls `onChoose`. Under its number a day has a dot for each of its first three `marks`, a "+" with `hasMore`, and a line across it with `hasLine`. Today has a ring, the chosen day is filled, and a day that is both shows both. The grid knows no event and no holiday: `spoken` is all that TalkBack reads of a day, in the app's words. |
| `ShkListItem` | `mark` | A round dot before the text, and after a tick box, such as the colour of an event's calendar. 12 dp, growing with the text as an icon does. |
| `ShkRadioButton` | `mark` | The same dot between the button and its text, for a choice of a colour. The text names the colour. |

1. The grid reaches 8 dp past the edges of its space, as rows do. In a
   window under 352 dp it reaches further, up to the edges of the window at
   336 dp, so that seven days keep 48 dp each. Show a list of days in a
   narrower one.
2. The names of the weekdays are short, "Mon". Where the short names don't
   fit side by side, all are one letter. TalkBack skips them: the words of
   each day name its weekday.
3. The line follows the dots, or the number when there are none, so it is
   always nearer to its own day than to the day below.

### Optional parts for Drive's screens

Drive's lists, where several rows can be chosen, a search that shows its
match, and the renaming of a file use parts of three components
([Drive's specification](../apps/drive/spec.md#changes-to-shared-modules)).
None of them knows what a file is, and each part's default leaves every
other use as it is. Each has a sample in the Catalog: on the Lists, Top
bars and Text fields pages.

| Component | Part | What it does |
|---|---|---|
| `ShkListItem` | `onLongClick` and `longClickLabel` | A long press on the row, such as one that chooses it among several. It needs `onClick`. TalkBack offers it in the words of `longClickLabel`, such as "Choose". Nobody sees that a row has a long press, so offer the same in a menu or with a button. |
| `ShkListItem` | `bold` | Ranges of the headline drawn bold, such as what matches a search, as in `ShkText`. |
| `ShkTopBar` | `onCancel` | A cross in the place of Back, which TalkBack reads as "Cancel", while rows are chosen: the title says "3 chosen", with `announceTitle`, and the actions are for what is chosen. Cancel ends the choosing, and so must the system Back. |
| `ShkTextField` | `selectedAtStart` | The characters that are selected when the field first shows, such as the name of a file without its ending, so that typing replaces them. Give the field the focus too. An empty range selects nothing. |

While rows are chosen, give every row its tick box (`onCheckedChange`),
with "chosen" and "not chosen" as its `checkedDescription`.

### Parts for Photos' screens

Photos shows its photos, its albums and its trash as squares
([Photos' specification](../apps/photos/spec.md#changes-to-shared-modules)).
The parts know no photo: the app gives the pictures and the words. Their
samples are on the Catalog's page Grids of squares.

| Component | What it does |
|---|---|
| `ShkSquareGrid` | A grid that scrolls. A row holds as many squares of at least `minSquareSize` as fit, 112 dp by default, `spacing` apart, 2 dp by default. They share the width that is left. Only what shows is composed, so it can hold a hundred thousand squares. |
| `shkGridRow` | A row as wide as the grid: a heading, a line of text above the squares, or the room under the last ones. |
| `ShkSquare` | A picture, cut to a square. Without one, a quiet colour, and an `icon` in the middle if there is one, such as for a photo that cannot be opened. `sign` is a small icon in the bottom end corner, such as for a video. `title` and `line` stand under the square. |
| `ShkSquareGridHeading` | The heading of a group, such as a day. While squares are being chosen it has a check that chooses the whole group. |

1. The squares reach 8 dp past the edges of the space that the grid is
   given, as the touch targets of rows do ([Rows](#rows)). So three
   squares of 112 dp fit on a phone 360 dp wide. What a `shkGridRow` holds
   starts at the edges, where all other text starts.
2. A long press starts choosing (`onChoose`). From then on the app passes
   `chosen` for every square and `allChosen` for every heading, and a tap
   chooses a square or leaves it out. The top bar is as for the rows of a
   list, with [`onCancel`](#optional-parts-for-drives-screens).
3. Every square then has a mark in its top start corner: an empty ring, or
   a check on the accent colour. A chosen one also has a frame in the
   accent colour, 3 dp wide, with the picture smaller inside it.
4. The mark and the sign stand on a disc in the background's colour,
   24 dp wide, so that they can be seen on a white picture and on a black
   one. They have no text beside them, so they keep their size.
5. A heading keeps the room for its check, so nothing moves when choosing
   starts or ends, at any text size.
6. A square with words under it has the round corners of a `Field`. One
   without has none, so that many of them stand close together.
7. Give each square a `key`, such as the photo's `id`. Without one, a
   finger that is down while a photo comes in or goes opens or chooses
   another photo than the one it touched.
8. With a keyboard, the square that has the focus has a ring in the text's
   colour, 3 dp wide, with a rim of 2 dp in the background's colour inside
   it. On a dark or a light picture Material 3's light layer alone can
   hardly be seen.

### Optional part for the user's own text

Reminders' title field, and Tasks' title and list name fields, use one
part of the text field (owner's decisions). It changes nothing on
screen, so the Catalog has no sample.

| Component | Part | What it does |
|---|---|---|
| `ShkTextField` | `keyboardLearns = false` | The field asks the keyboard not to learn what is typed (`IME_FLAG_NO_PERSONALIZED_LEARNING`), so the keyboard does not keep the words in its own dictionary. It still suggests and corrects. A keyboard can ignore the request. Use it for the user's own text, such as a reminder's title or a list's name. The default, `true`, leaves every other field as it is. |

### States

| State | Which components |
|---|---|
| Enabled | All. |
| Disabled (`enabled = false`) | All but the floating action buttons. When the action of a floating action button is not possible, leave the button out. |
| Pressed and focused | All. Material 3 draws a light layer of the component's text colour over it. Touch and hold to see it. A checkbox, switch or radio button shows it on its whole row. A focused text field is the one being typed in: its box and label turn `accent`. |
| Selected (`selected = true`) | Filter chip, radio button, list item. A list item is selected when it is the item open beside the list. |
| On (`checked = true`) | Checkbox, switch. |
| Error (`errorText` given) | Text field. |
| With steps (`steps` more than 0) | Slider. |
| Past its end (`value` more than 1) | Progress bar: it shows full. Below 0 it shows empty. |
| With a unit after the text (`suffix` given) | Text field. |
| Refusing a time (`refuse` gives words) | Time picker: it stays open and shows the words under the fields. |
| Keeping the dialog open (`closesDialog = false`) | A button of a dialog: a tap only calls it. |
| With an icon at the end (`trailingIcon` given) | List item. |
| With a mark (`mark` given) | List item, radio button. |
| Today, chosen, of another month, with dots, a "+" and a line, not to be chosen (`enabled = false`) | A day of the month grid. |
| With a bar under the text (`progress` given) | List item. Past 1 the bar shows full. |
| Collapsed (`expanded = false`) | Extended floating action button. |
| Tappable (`onClick` given) | Card, list item. A card that can be tapped has no disabled state: when it cannot be opened, leave out `onClick` (owner decision). |
| With supporting or trailing text, with an icon | List item. |
| Announced (`announce = true`) | Empty state, when it answers something the user just did. Loading and error states are always announced. See [TalkBack](#talkback). |
| With a button (`action` given) | Empty state, error state. `action` is a `ShkStateAction`: the words on the button and what a tap does, together, so a state cannot show a button that does nothing (owner decision). |
| With a second button (`secondAction` given) | Error state, for the rare problem with another way out, such as "Start empty". It is a text button under the first one, which weighs less. |
| With Back (`onBack` given), with actions (`actions` given) | Top bar. Each action is a `ShkTopBarAction`: its icon, its label and what a tap does. An action can be turned off (`enabled = false`). |
| Announcing its title (`announceTitle = true`) | Top bar. |
| Selected (`selectedIndex`) | One destination of the navigation. A destination has no disabled state: leave out a place that is not there. |
| Bar or rail (`windowWidth`) | Navigation. It follows the window; the Catalog passes `windowWidth` to show both. |
| One pane or two (`windowWidth`), detail open (`detailOpen = true`) | List and detail. It follows the window; the Catalog passes `windowWidth` to show both. |
| With text, with content | Dialog. The content is the app's, such as a radio group or a text field. |
| Turned off (`enabled = false`) | A dialog's action, a menu row. |
| Deletes (`destructive = true`) | A dialog's action, a menu row: in the error colour. |
| Shown (`visible = true`) | Bottom sheet. It slides up, and slides down when it turns false. |
| With a title | Bottom sheet. |
| With an action (`actionText`) | Snackbar. A long message puts the action under it. |
| With icons | Menu rows. |
| Nothing chosen, a date chosen, earliest and latest dates (`earliestDate`, `latestDate`), typing | Date picker. "OK" is off while nothing is chosen. |
| 12-hour or 24-hour clock, an impossible time | Time picker. It follows the phone's setting. "OK" is off while a field is empty or wrong. |
| With a floating action button, with snackbars | `ShkScreen`. |

The states themselves cannot be turned off. Their button is a
`ShkTonalButton` that is always enabled (owner decision): when its
action is not possible, leave the button out.

### Touch targets

Buttons and chips are drawn smaller than 48 dp, in the compact density of
ADR 0017. Material 3 reserves at least 48 by 48 dp of space around each
one, and a touch anywhere in that space counts. So rule 7 holds without
making the components look bigger. Floating action buttons are 56 dp.

A card that can be tapped is one touch target, as large as the card and
at least 48 dp tall. A list item that can be tapped is one touch target,
at least 48 dp tall, text included, as the row of a checkbox is. The
button of an empty or error state is a tonal button, and the second
button of an error state is a text button. A card without `onClick`, the
section header, the divider and the loading state cannot be touched.

A checkbox, switch or radio button sits in a row with its text. The
whole row is one touch target, at least 48 dp tall, so a tap on the text
works too. A row's touch target is as wide as the space it is given and
8 dp more on each side ([Rows](#rows)). A text field is at
least 56 dp tall, and a tap anywhere on it, its label included, focuses
it. A slider is drawn 44 dp tall, and Material 3 reserves 48 dp of space
around it. A progress bar cannot be touched, so it has no touch target.

The Back button and the actions of a top bar are icon buttons: each has
48 by 48 dp of space, side by side without overlap. Each destination in
the bar or the rail is one touch target, the whole destination: as wide
as its share of the bar or as the rail, and at least 64 dp tall. Only
its pill shows that it is pressed, as in Material 3. The list and detail
has no touch targets of its own.

The buttons of a dialog, a snackbar and the pickers are text buttons,
each with 48 by 48 dp of space. In a dialog they sit 8 dp apart, side by
side or one above the other. Each row of a menu is one touch target, as
wide as the menu and at least 48 dp tall. The handle of a sheet is a
strip 48 dp tall across its top. Each day of the date picker, and each
button of its month, is 48 by 48 dp, as Material 3 makes them. The time
picker's fields are at least 56 dp tall, and AM and PM are rows of radio
buttons, at least 48 dp tall. The "More options" button of a top bar is
an icon button. A square of a grid is one touch target with the words
under it, 2 dp from the next. The check of a heading in a grid is 48 dp
wide and as tall as the heading, at least 56 dp.

### Large text

- Text wraps onto more lines. Nothing is cut off or shortened with "…".
- Buttons and chips keep the corner radius of one line when they grow.
  See [Shape](#shape).
- Wrapped text keeps space above and below it, so it never touches the
  edge of a chip or a floating action button.
- An icon next to text grows with the font size, so it keeps its
  proportion to the text (owner decision). See [Icons](#icons).
- A text field's label and help wrap above and below its box. A field of
  one line scrolls sideways when the text is wider than the box, as every
  text field does.
- The text of a checkbox, switch or radio button wraps beside the
  control, which stays centred on it. The text of a slider's label wraps
  beside its value.
- The box of a checkbox and the ring of a radio button grow with the font
  size, by the rule for an icon next to text (owner decision). See
  [Icons](#icons).
- The switch and the slider keep their size at every font size (owner
  decisions). The slider's track already fills the width. So does the
  progress bar, which keeps its 8 dp.
- The text of a card, a list item, a section header and the states
  wraps. In a list item, the text at the end keeps its place beside the
  main lines, which wrap, and the icon stays centred on them.
- The icon of a list item, and of an empty state, grows with the font
  size, by the rule for an icon next to text. The error icon grows the
  same way. The loading circle keeps its size: it is not next to text in
  a line, and it shows only that something is happening.
- A top bar's title wraps between its buttons, and the bar grows taller,
  up to two fifths of the window's height. A longer title, such as a
  file's name of 255 letters, scrolls in that place, so the screen keeps
  the rest of the window. TalkBack reads it whole. The buttons stay
  centred on the title and keep their size.
- A destination's label wraps under its icon, centred. Its icon grows
  like 24 sp text, to 36 dp at font scale 2.0, and its pill grows with
  it. Destinations in the bar stay side by side and as tall as the
  tallest. They are as wide as each other. If a word is wider than that,
  each gets what its longest word needs, and the same part of the rest.
  If the window has no room for that, they stay as wide as each other,
  and the word breaks onto the next line. Labels of one short word fit
  best.
- The rail grows wider as 14 sp text grows, from 80 dp to about 149 dp at
  font scale 2.0. So a label keeps the room it has at the default size.
  If its destinations are taller than the window, as on a phone held
  sideways at a large font size, the rail scrolls.
- The text of a dialog wraps. Its buttons go one above the other when
  they do not fit side by side, the confirm button on top, and a long
  label wraps inside its button.
- A dialog, a picker or a sheet taller than its window scrolls; see
  [Windows of their own](#windows-of-their-own).
- A snackbar's action sits beside a message of one line, and under a
  longer message, at the end. The message wraps.
- A menu row's text wraps once the menu is 280 dp wide. Its icon grows
  like 24 sp text, as a list item's does.
- The date picker's chosen date wraps. Material 3's days and their
  numbers grow inside cells of 48 dp.
- The hour and the minute of the time picker are in `Headline`. Their
  help and errors wrap under each field.

### TalkBack

- A button or chip with text is read by its text, then "button". A filter
  chip is also read as selected or not.
- An icon button and a floating action button have no text, so
  `contentDescription` is a required argument. Say what the button does,
  for example "Search" or "New note".
- An extended floating action button is read by its text, also while it
  is collapsed. Material 3 1.4 hides that text from TalkBack, so
  `ShkExtendedFloatingActionButton` sets it as the button's label.
- Icons inside buttons and chips are decorative. TalkBack skips them.
- A text field is read with its label and its help. `label` is a required
  argument. An error is read once, as the field's error. Material 3 1.4
  reads every error as "Invalid input", so `ShkTextField` gives TalkBack
  `errorText` itself, and hides the line under the box from TalkBack so
  the error is not read twice.
- A checkbox, switch or radio button is read as one item with its row:
  its text, its role ("checkbox", "switch" or "radio button"), and whether
  it is checked, on or selected. Radio buttons inside a `ShkRadioGroup`
  are read as one group.
- A slider is read by its label and its value in words, for example
  "Daily goal, 8 glasses". `valueText` is a required argument, so
  TalkBack never reads a bare number or a percentage. The label and the
  value shown above the slider are hidden from TalkBack, so they are not
  read twice.
- A progress bar is read by its label and its value in words, for example
  "Water today, 62 percent", as a slider is. `valueText` is required.
  Where the screen already says the same in an item read as one, such as
  Water's summary, the screen clears the bar's own words, so TalkBack
  does not read them twice.
- A card that can be tapped is read as one item: all the text in it,
  then "button". So it must hold text, and no button or other control of
  its own. Material 3 gives it no role, so `ShkCard` sets "button". A
  card without `onClick` is read one item at a time, and its buttons are
  read as buttons.
- A list item is read as one item: its main line, its second line and
  the text at the end, in that order. With `onClick` it is also read as
  "button". Its icon is decorative. A selected list item is also read as
  "selected". Rows that are not selected say nothing about it, so a list
  where nothing can be open never mentions selection. A bar under its
  text, `progress`, is not read: the text says how far it is.
- The row of a setting is read as its name, a short stop, its value, then
  "button": "App lock, On". `spokenValue` is read in place of a value with
  a short unit, such as "2,000 millilitres" for "2,000 ml".
- A section header is read as a heading, so TalkBack users can jump from
  group to group.
- A divider is not read.
- The title and the body of an empty or an error state are read as one
  item, then the button on its own. The icons are decorative.
- A loading state is read as its text and "in progress", as one item.
  Material 3 makes the circle an item of its own, which TalkBack would
  read as "in progress" without saying what is loading. So
  `ShkLoadingState` hides the circle and says "in progress" with the
  text. `text` is a required argument.
- A loading state and an error state are status messages (WCAG 2.2,
  success criterion 4.1.3). TalkBack announces them when they appear,
  politely: after what it is saying, without moving its focus (owner
  decision). The loading state announces its text, the error state its
  title and body, not its button. They are polite live regions, as
  Material 3's snackbar is.
- An error line is announced in the same way when it appears.
- An empty state is announced the same way only with `announce = true`.
  Turn it on when the state answers something the user just did, such as
  a search or a filter that found nothing: then it is a status message.
  Leave it off, the default, when the state is simply what a screen shows
  when it opens, such as "No notes yet" (owner decision).
- A top bar's title is read as a heading, so TalkBack users can jump to
  it. With `announceTitle` it is also a polite live region, so a new
  title is announced when it changes. The Back button is read as "Back", then "button". Each action is
  read by its label; `ShkTopBarAction` takes the label with the icon, so
  an action cannot be shown without one.
- Each destination is read as its label, "tab", and whether it is
  selected. The destinations are one group. Their icons are decorative.
- The navigation and the list and detail add nothing else for TalkBack.
  Their content is read as it is.
- A dialog and both pickers are panes. TalkBack announces their title
  when they open, and reads it as a heading. Each button is read by its
  text.
- A sheet's title is a heading. Its handle is read as "Drag handle", and
  offers TalkBack's "Dismiss", which slides the sheet down.
- A snackbar is a polite live region, so TalkBack reads it when it
  appears. Material 3's host gives it "Dismiss", and lets it show longer
  when the phone's accessibility setting "Time to take action" asks for
  more time. Without an action it shows for 4 seconds, with one for 10.
- Each menu row is read by its text, then "button". Material 3 gives
  menu rows no role, so `ShkMenu` sets it. Icons are decorative.
- The date picker reads each day in full, such as "Friday, March 20,
  2026", as Material 3 does. The chosen date is read in full and is a
  polite live region, so TalkBack announces a new choice.
- Each field of the time picker is read with its label, its number and
  the range it takes, such as "Hour, 09, from 1 to 12", or its error
  instead of the range. AM and PM are radio buttons in one group.
- A square of a grid is read as the words the app gives, `spoken`, then
  "button": "Video, 24 December 2026, 14:05". Its sign, its icon and the
  words under it are not read, so `spoken` must say them too. It offers
  "Choose" and the app's `actions`. While squares are being chosen it is
  read as "chosen" or "not chosen", and a double tap offers "Choose" or
  "Leave out". The heading of a group is read as a heading. Its check is
  an item of its own, in the app's words, such as "All of 24 December".
- The "More options" button of a top bar is read as "More options".
- A disabled component is read as "disabled".

### Back

- In one pane, the detail of a list and detail is given a Back action.
  Pass it to the detail's top bar. The back gesture does the same: it
  closes the detail and shows the list again.
- In two panes, the detail gets no Back action, so its top bar shows no
  Back button. The list is already beside it. The back gesture leaves the
  screen as usual.
- `ShkListDetailScaffold` uses AndroidX Activity's `BackHandler` for the
  back gesture. `core/design` declares Activity Compose for this. It is
  the version the apps already use; Material 3 brings an older one at run
  time anyway. Activity Compose is already part of the stack, so this
  needs no ADR of its own (owner decision).

### Icons

1. Components take an icon as a Compose `Painter`. In an app, pass
   `painterResource(R.drawable.<icon>)` with a vector drawable.
2. There is no icon library in the build. Material's icon library would be
   a new dependency, which needs an ADR (hard rule 5 in CLAUDE.md).
3. `core/design` needs five icons of its own, drawn for the suite. The
   check mark on a selected filter chip and on the thumb of a switch that
   is on is one stroke (`shk_icon_check.xml`). The error icon of an error
   state is a circle and a line in one stroke, and a dot
   (`shk_icon_error.xml`). The Back arrow of a top bar is one stroke
   (`shk_icon_back.xml`), mirrored in right-to-left languages. The "More
   options" button of a top bar is three dots, one above the other
   (`shk_icon_more.xml`). Its Cancel button, while the user chooses items,
   is a cross of two strokes (`shk_icon_cancel.xml`). Material 3's date
   picker draws its own arrows, pencil and calendar. The
   Catalog's sample icons (plus, search, a clock and a note) are drawn the
   same way and live in the Catalog.
4. An icon is a vector drawable on a 24 dp grid, drawn in black. The
   component replaces the colour and sets the size.
5. Size at the default font size, as in Material 3: 18 dp in buttons and
   chips, 24 dp elsewhere, a list item included. The icon at the top of an
   empty or an error state is 48 dp, because it stands for the whole
   screen (owner decision).
6. An icon next to text grows when the user makes text larger. It grows
   the way text of its own size grows: an 18 dp icon like 18 sp text,
   along Android's own font size curve. At font scale 2.0 an 18 dp icon
   is 30 dp, and at 1.3 it is 21.6 dp. It never gets smaller than its
   size at the default font size.
   - This covers icons in buttons, in chips and in the extended floating
     action button. The extended one keeps the grown icon while it is
     collapsed, so the icon does not jump when the button shrinks.
   - An icon with no text next to it, in an icon button or a floating
     action button, keeps its size. So at large font sizes a collapsed
     extended floating action button shows a larger icon than a floating
     action button.
   - The box of a checkbox and the ring of a radio button follow the same
     rule (owner decision). Both are 20 dp at the default font size and
     grow like a 20 dp icon: 34 dp at font scale 2.0. Material 3 draws
     them at a fixed size, so `ShkCheckbox` and `ShkRadioButton` scale
     the drawing about its centre and make room for it. Their strokes
     grow with them, as an icon's strokes do.
   - The switch keeps its size, and so does the check mark on its thumb,
     Material 3's 16 dp.
   - The icon of a list item grows like 24 sp text, to 36 dp at font
     scale 2.0. The icon of an empty or an error state grows like 48 sp
     text. Android's curve grows large text less, so it is about 54 dp at
     font scale 2.0.
   - The icon of a destination has its label under it, so it grows like
     the icon of a list item. The icons of a top bar's buttons have no
     text next to them, so they keep their size.
   - The icon of a menu row grows like 24 sp text, as a list item's
     does.
   - `iconSizeNextToText` in `ShkIconSize.kt` does this. Use it for every
     new component that puts an icon next to text.

## Tests

### Contrast

`ShkColorsContrastTest` in `core/design` computes the contrast of every
pair with the WCAG 2.2 formula, in both themes:

1. Every text colour on `background`, `surface` and `surfaceHigh`: at
   least 4.5:1.
2. `textOnAccent` on `accent`: at least 4.5:1.
3. `text` and `textSecondary` on the selection of `ShkTextEditor`,
   `accent` at 30% over `background`: at least 4.5:1.
4. `outline` on `background`, `surface` and `surfaceHigh`: at least 3:1.
5. `divider` on `background`, `surface` and `surfaceHigh`: at least 1.5:1,
   and less than the outline on the same background.
6. Each of the eight marks on `background`, `surface` and `surfaceHigh`: at
   least 3:1. No two are the same.

It also checks the formula against known values (black on white is 21:1,
`#767676` on white is 4.54:1), and that every colour token is in one of
its groups. A new token fails the test until it is added to a group.

`ShkThemeMaterialTest` checks the Material 3 set-up:

1. Every Material 3 colour is a token of the same theme.
2. Material 3's text and icon colours keep 4.5:1 on the colours it draws
   them on, and its outlines 3:1.
3. Every Material 3 text style is one of the six, and every corner size
   one of the four shapes.
4. The six styles have the sizes of ADR 0017.

Both run in `./gradlew check`. When one fails, its message lists every
pair under the limit. Never lower a limit or skip a pair (hard rule 9 in
CLAUDE.md). The palette is fixed by ADR 0017, so changing a colour needs
the owner.

### Component tests

`ShkComponentsTest` in `core/design` draws every button, floating action
button, chip, checkbox, switch and radio button, the card and the list
item that can be tapped, and the button of the empty and the error
state, on its own, at font scale 1.0 and 2.0, with and without an icon,
and checks:

1. The space it takes is at least 48 by 48 dp.
2. TalkBack hears its label exactly once, and its role: button, checkbox,
   switch or radio button. A filter chip is a checkbox to TalkBack. A
   filter chip and a radio button also say whether they are selected, a
   checkbox and a switch whether they are on.
3. A tap calls its action. Turned off, it ignores taps and is read as
   disabled.
4. A long label in a space 200 dp wide wraps onto more lines, is not cut
   by its own layout, and all four corners of the text lie inside the
   component's shape.
5. An icon next to text is its Material 3 size at font scale 1.0 and
   larger at 2.0, but never more than twice that size. An icon alone
   keeps its size. The test passes an icon that records the size it is
   drawn at.

It runs with real fonts (Robolectric's native graphics). With fully
rounded ends instead of the capped pill, check 4 fails for every button
and chip at font scale 2.0. With icons that do not grow, check 5 fails
for every component with an icon next to text.

`ShkIconSizeTest` checks the icon size rule itself at font scales 0.85,
1.0, 1.3 and 2.0: the same size up to 1.0, and larger above it.

`ShkTextFieldTest` checks the text field at font scale 1.0 and 2.0:

1. It is at least 48 by 48 dp.
2. TalkBack hears its label and its help exactly once each. An error is
   heard once, as the field's error, and replaces the help.
3. Typing reaches the caller. Turned off, it is read as disabled.
4. A long label and long help in a space 200 dp wide wrap, are not cut,
   lie inside the field, and leave at least 48 dp between them for the
   box. With Material 3's own field, which puts the label in the border,
   this check fails at both font scales: the label sticks out above the
   field. The error check fails too: Material 3 reads "Invalid input".
5. With `keyboardLearns = false` it asks the keyboard not to learn
   (`IME_FLAG_NO_PERSONALIZED_LEARNING`) and keeps its suggestions. By
   default it does not ask.
6. With `selectedAtStart` those characters are selected, typing replaces
   them, and the caller still decides what the field holds. By default
   nothing is selected.
7. Without a tap the cursor starts after the text, also when the caller
   changes the text then. A tap puts it where the finger is, also before
   the first letter.
8. Through the keyboard's own connection: no change is lost when several
   come before the next frame, each new text is told once, a word is
   composed over many frames, and the same text again is told after the
   caller emptied the field.

`ShkProgressCircleTest` checks the progress circle at font scale 1.0 and
2.0:

1. TalkBack reads its label and "in progress" as one item.
2. It is not a live region.
3. It is 40 dp at every font size.

`ShkProgressBarTest` checks the progress bar at font scale 1.0 and 2.0:

1. TalkBack hears its label and its value in words, and gets how far it
   is, from 0 to 1.
2. A value below 0 shows empty, and 1 or more shows full.
3. It fills the width it is given and is 8 dp tall at every font size.
4. The part reached is drawn in proportion from the start edge, on the
   right in right-to-left languages, with round ends. The drawing is
   checked pixel by pixel on a plain image.

The dialog's third button and the progress dialog
([parts for backup and the recovery key](#optional-parts-for-backup-and-the-recovery-key)) are
checked in `ShkDialogTest`, at font scale 1.0 and 2.0: the third button
is read once, as a button, calls its action and closes the dialog; side
by side it sits between the way out and the confirm button, and one
above the other it sits in the middle; three touch targets do not
overlap. The progress dialog is one item for TalkBack, with its words,
has no button, stays open after Back, and its long words wrap inside
the dialog. With a fraction, its bar is read with the words and the
percent, the words are announced once, and the percent under the bar is
not read again.

The four optional parts for Water's screens
([Optional parts for Water's screens](#optional-parts-for-waters-screens))
are checked where their component is:

1. `ShkDialogTest`: a button with `closesDialog = false` keeps the dialog
   open, and the error that the caller then shows under the field is the
   field's error, which TalkBack announces. By default every button
   closes the dialog.
2. `ShkTimePickerTest`: a refused time keeps the dialog open, does not
   reach the caller, keeps the time typed, and shows its words as a
   polite live region, which TalkBack announces. Typing hides them. By
   default every time is taken.
3. `ShkTextFieldTest`: the suffix is drawn inside the box, TalkBack hears
   its words with the label and not the short unit as well, and an error
   is still read once as the error.
4. `ShkComponentsTest`: a list item with an icon at the end, like every
   other component there: 48 dp, read once, and the icon grows with the
   text.

`ShkSliderTest` checks the slider at font scale 1.0 and 2.0:

1. It takes at least 48 dp under its text.
2. TalkBack hears its label and its value in words, from the slider. The
   same words shown above it are hidden from TalkBack.
3. Moving it reaches the caller, at a step. Turned off, it is read as
   disabled.
4. A long label wraps, is not cut, and leaves room for the value beside
   it.

`ShkSelectionControlSizeTest` checks, at font scale 1.0 and 2.0, how wide
the checkbox, the radio button and the switch are drawn in their rows.
The checkbox and the radio button take Material 3's 24 dp at 1.0 and
grow like a 20 dp icon above it, to 40.8 dp at 2.0. The switch keeps
52 dp. Without the growing, the test fails for both at 2.0.

`ShkRadioGroupTest` checks that a `ShkRadioGroup` tells TalkBack its radio
buttons belong to one group.

`ShkContentComponentsTest` checks the card, the list item, the row of a
setting, the section header, the divider, the states and the error line
at font scale 1.0 and 2.0. It runs on the screen of the screenshot
phone, because at font scale 2.0 the long samples are taller than
Robolectric's own small screen. It checks:

1. A list item is at least 48 dp tall. TalkBack reads it as one item, with
   all its text in order, and as a button when it can be tapped. Turned
   off, it is read as disabled. Its icon is not read. Selected, it is
   read as selected, and still as a button; a row that is not selected
   says nothing about it.
2. A section header is read as a heading. A divider is 1 dp tall, fills
   the width and is not read.
3. A card without `onClick` holds a button that is its own touch target,
   and the card's text is not part of the button.
4. The title and the body of an empty or an error state are read as one
   item, and the button on its own. No icon is read. Without an action
   there is no button.
5. A loading state is read as its text and "in progress", as one item,
   and there is no second "in progress" item. With Material 3's circle
   left as it is, this check fails.
6. The loading state and the error state are polite live regions, on the
   item that holds their words, so TalkBack announces those words when
   they appear. There is one live region for each, so nothing is
   announced twice. An empty state is a polite live region only with
   `announce = true`.
7. Long text in a list item, a section header, a card and the three
   states, in a space 200 dp wide, wraps, is not cut by its own layout and
   stays inside the component. The text at the end of a list item stays
   beside the main lines. The text of the states stays centred, line by
   line, and the button sits under it.
8. An empty state that fits is centred in the height it is given. It
   offers no scroll, so TalkBack and a screen that scrolls around it do
   not take it for a list. An error state with long words in a space
   120 dp tall scrolls, so its button can be scrolled to. A loading state
   with long words in the same space scrolls to its last line, which
   shows whole, and is still read as one item and announced once. When
   the words of an error state change after they were scrolled, the new
   words start at their top. In a column that scrolls itself, a state
   takes the height of its content, and the column's scroll reaches its
   button. Given a least height there, a state takes that height and is
   centred in it.
9. The row of a setting is one button, at least 48 dp tall, read as its
   name, a comma and its value, or the words given for the value. It shows
   both, the value under the name, and calls the app once for a tap. An
   error line is a polite live region in the error colour. Long text wraps
   in both.

`ShkRowEdgeTest` checks the [Rows](#rows) rule at font scale 1.0 and 2.0,
in a space with a margin around it, as on a screen. The text of a list
item, a section header and a switch row starts at the edge of the space.
The touch target of a list item that can be tapped, and of the row of a
checkbox, switch and radio button, starts 8 dp before the space and ends
8 dp after it. With rows that do not reach past their edges, the second
check fails.

`ShkSelectedMarkTest` draws the mark of a selected list item onto an
image and checks its pixels: the accent bar along the start edge, the
fill after it and under the text, the fill above and below the bar where
the corners round, and the bar on the right in right-to-left languages.
Without the bar, the mark would be a change of colour only, and the test
fails. On a card, the bar keeps clear of the card's larger corners.
`ShkContentComponentsTest` checks that a selected card is read as
selected and stays a button, and that other cards say nothing about it.

`ShkListItemTickBoxTest` checks the tick box of a list item at font
scale 1.0 and 2.0. A real touch on the box ticks it and does not open
the row; a touch on the text opens the row and does not tick. The box is
at least 48 dp wide and tall, starts where the row's touch target starts
and ends where the text starts, on the right in right-to-left languages.
TalkBack skips the box and reads the row as one item, with "Not ticked"
or "Ticked", or the app's own words, after its text, and offers "Tick" or
"Clear the tick", or the app's own words, as an action. A row turned off
ignores a touch on its box and offers no action. A row without
`onCheckedChange` has no box, no state and no action.

`ShkTextEditorTest` checks the text editor
([Parts for Notes' screens](#parts-for-notes-screens)) at font scale 1.0
and 2.0. It is at least 48 by 48 dp. TalkBack reads its hint once, as
its label, also once it has text, and its text as it is, with the
styles of its ranges changing nothing of it. Typing reaches the caller with the new
selection, and the editor shows what the caller keeps. A real touch on
a range to tap calls the caller with that range, and neither focuses
the editor nor moves its cursor; a touch beside the ranges focuses it.
TalkBack offers the caller's action by its label, and announces the
error once, as the error. Asked to, it tells the keyboard not to learn.
No change that the keyboard makes within one frame is lost, and each
comes with the text it was made on, also after one that the caller
refused and after an arrow key.

`ShkTextPartsTest` checks the two parts of `ShkText` at font scale 1.0
and 2.0: with `maxLines` a long text stops at that many lines and ends
with "…", and without it the same text wraps on; `bold` draws its ranges
bold, leaves out a range that does not fit, and TalkBack reads the text
as it is.

`ShkListItemLongPressTest` checks the long press of a list item and its
bold ranges at font scale 1.0 and 2.0. A long press and a tap each call
their own, and a press on the tick box calls neither. TalkBack reads the
row as a button and offers the long press by its label. A row turned off
ignores both, and a row without `onLongClick` offers none.

`ShkListItemImageTest` checks the small image of a list item at font
scale 1.0 and 2.0: it comes before the text, is at least 40 dp, and
grows with the text; TalkBack reads the row as one item, its text only.

`ShkListItemProgressTest` checks the bar of a list item at font scale
1.0 and 2.0: TalkBack reads the row as one item, its text only, and no
part of it is a progress bar; the bar takes 16 dp under the text and
nothing else moves; it is drawn as wide as the text, filled in
proportion from the start, and full past the end. The row is drawn in
software and checked pixel by pixel.

`ShkMarkTest` checks the marks at font scale 1.0 and 2.0: each is drawn in
its colour, 12 dp wide and growing with the text, before the text of a
list item, after its tick box, and between a radio button and its text. It
dims with its row, TalkBack hears nothing of it, and a row without one
starts where it did.

`ShkMonthGridTest` checks the month grid at font scale 1.0 and 2.0:

1. Each day is at least 48 by 48 dp in a window of 336 dp, inside the
   window, and no two overlap. In a wider one the grid reaches 8 dp past
   its space.
2. TalkBack reads each day as one button with the app's words, only the
   chosen one as selected, and neither the numbers nor the names of the
   weekdays.
3. A tap chooses a day, also one of the month beside it, and not one that
   is turned off.
4. The fill, the ring, both together, the dots in their order, the "+" and
   the line are drawn on their days only, and inside them. From right to
   left, the dots begin at the right.
5. All days are equally tall. The names of the weekdays are short, and one
   letter where the short ones don't fit, as in French at 2.0 in 336 dp.

`ShkSquareGridTest` checks the grid of squares at font scale 0.85, 1.0 and 2.0:

1. In windows from 320 to 800 dp, a row holds as many squares of 112 dp as
   fit. They are as tall as wide, 2 dp apart, and fill the width, 8 dp past
   the margins. The heading starts at the margin.
2. Of 100,000 squares only those that show are composed, also after a jump
   to the last one.
3. TalkBack reads a square as one button with the app's words and nothing
   of what is under it, and offers "Choose" and the app's actions. While
   squares are being chosen it says "chosen" or "not chosen".
4. A tap and a long press each do their own. The long press that starts the
   choosing is no tap as well. After it, a tap chooses.
5. The ring, the check, the frame and the ring of the focus are drawn on a
   black and on a white picture, the sign on its disc, and the icon only
   without a picture. A wide picture fills its square. The words under a
   square wrap and are not cut.
6. The check of a heading is there only while squares are being chosen. It
   is at least 48 by 48 dp, over no square, and nothing moves when it
   comes.
7. From right to left, all of it is mirrored.

`ShkWindowWidthTest` checks that window widths split at 600 and 840 dp,
and that `ShkWindowWidth.current` follows the window: compact on the
screenshot phone, medium on the tablet held upright, expanded on the
tablet held sideways.

`ShkTopBarTest` checks the top bar at font scale 1.0 and 2.0:

1. TalkBack reads the title as a heading, Back as "Back" and each action
   by its label, each once, as buttons. A tap calls each one. An action
   turned off is read as disabled.
2. The bar is at least 64 dp tall. In a space under 600 dp and one from
   600 dp, the title starts at the margin, 16 or 24 dp in. The icons of
   Back and of the last action sit on the margins, and beside Back the
   title starts where Back's touch target ends. With `onCancel`, "Cancel"
   is where Back is.
3. A long title in a space 300 dp wide wraps between the buttons, is not
   cut, and makes the bar taller. The buttons stay centred on it.
4. In a window of 320 by 480 dp, a title of 255 wide letters takes at
   most two fifths of the window's height and can scroll, and Back stays
   on the screen.
5. Only a title with `announceTitle` is a polite live region, and it
   is still a heading.

`ShkNavigationScaffoldTest` checks the navigation at font scale 1.0 and
2.0, in a space the size of the screenshot phone:

1. Compact: the destinations are a bar under the content, side by side,
   each as wide and as tall as the others, from edge to edge.
2. Medium and expanded: a rail before the content, the destinations one
   under the other. It is 80 dp wide at font scale 1.0 and grows as 14 sp
   text does.
3. Each destination is at least 48 by 48 dp, read as its label once, as
   a tab that is selected or not, in one group. Its icon is not read. A
   tap calls `onSelect` with its index.
4. A long label wraps inside its destination, in the bar and in the
   rail, and is not cut. Of four short labels no word breaks in a bar 360
   or 411 dp wide: the bar gives the longer ones more room.
5. The content keeps its remembered state when the bar becomes a rail
   and back.

`ShkListDetailScaffoldTest` checks the list and detail:

1. Compact and medium: the list, or the detail in its place while it is
   open. The detail gets a Back action, and the Back button in its top
   bar closes it.
2. The back gesture closes the detail in one pane. With the list shown,
   or in two panes, the scaffold leaves the back gesture alone.
3. Expanded: the list, 360 dp wide, then the detail filling the rest,
   both as tall as the space. The detail gets no Back action and shows
   no Back button.
4. The list keeps its saved state while the detail covers it, and when
   the window changes between one pane and two. An open detail keeps its
   state when the window changes, and starts fresh when opened again.
   With the list composed in place, without moving its state, the
   one-pane-to-two-panes check fails.

`ShkLicencesScreenTest` checks the Licences screen, with sample parts:

1. The list names the app, and each part with its licence, in the order
   that the app gives.
2. Compact and medium: a tap shows the notice and the full licence text
   in place of the list, each under a heading. Back closes the notice
   first, and then the screen.
3. Expanded: the notice opens beside the list, at its top, and its part
   is marked in the list. Back closes the screen.
4. An open part stays open when Android makes the screen again. A part
   that an update took out of the list does not.

The tests of the dialog, the sheet, the snackbar, the menu and the
pickers run at font scale 1.0 and 2.0, on the screen of the screenshot
phone:

- `ShkDialogTest`: the dialog is a pane announced by its title, which is
  a heading. Each button is read once, as a button, and their 48 dp touch
  targets do not overlap, side by side or one above the other. A tap on a
  button calls it, then `onDismissRequest`; one turned off ignores taps.
  Short buttons sit side by side at the end; long ones go one above the
  other, the confirm button on top, and their text stays inside them. A
  dialog taller than the window scrolls and keeps its buttons on the
  screen. Drawn in place, it is no pane.
- `ShkBottomSheetTest`: the title is a heading. The handle is read as
  "Drag handle", is 48 dp tall, and its "Dismiss" closes the sheet. The
  title and a row's text start at the screen margin. Content taller than
  the window scrolls to its last row. When a row sets it not visible, it
  is seen part of the way down before it goes; with a sheet that simply
  leaves, this check fails. Shown again on the way down, it comes back
  up. Closed just after it opened, with a double tap, or while a finger
  holds it, it goes all the same. After a swipe, a tap above it, Back or
  "Dismiss", it comes back up and takes taps if its screen keeps it
  visible or shows it again, in whichever frame that is. Each of them
  calls the newest `onDismissRequest`. A screen that answers a frame
  late does not see it come up in between, and a swipe that catches it
  on its way up closes it. It stays open when its content changes its
  height in the very frame in which it stops, and comes back up when the
  keyboard goes in the last frame of a swipe. With a snackbar state, a
  snackbar shows at the bottom of the part of the sheet that shows, on
  the margins, over content taller than the window, as a polite live
  region. With room for it, the snackbar shows under the content and
  covers none of it, also in a sheet that fills the window, above a
  navigation bar, and while a field is in use, which stays in sight. The
  room comes in one step, stays while one snackbar takes the place of
  another, and goes with the last, or once the sheet no longer has the
  state: the sheet is then as before.
- `ShkSnackbarTest`: a snackbar is a polite live region, goes away by
  itself and says it was dismissed. A tap on its action says it was
  performed. The action sits beside a short message and under a long
  one, which wraps and is not cut. On a screen, the floating action
  button sits on the margins in the bottom end corner, a snackbar appears
  above it without moving it, and a scrolling screen lets its last line
  scroll clear of the button.
- `ShkUndoSnackbarTest`: **Undo** is there exactly when the app offers it.
  The app hears once, with the snackbar that showed, that **Undo** was
  tapped, or that the snackbar went away, which is later with **Undo**
  than without. Another snackbar, or none, takes its place at once, and
  the app hears nothing of the first. The same words shown again have
  their own time and their own **Undo**, and new words under a snackbar
  that shows do not start its time again.
- `ShkMenuTest`: each row is read once, as a button, without its icon,
  and is 48 dp tall. A tap closes the menu, then calls the row; a row
  turned off ignores taps. Long text wraps inside 280 dp. The top bar's
  "More options" opens its menu.
- `ShkDatePickerTest`: the picker is a pane announced by its title. "OK"
  is off until a date is chosen. A day tapped is the date given, after
  the dialog closes, and the chosen date is a polite live region read in
  full. Days outside the earliest and latest date are off. Every day of
  the month is 48 by 48 dp and no two overlap. In a window 320 dp wide
  there is no month, and a typed date is the date given. With the Chinese
  calendar in the phone's language, the month keeps its name and year, and
  a date can still be typed.
- `ShkDateTimeFormatTest`: `shkDateTimeFormatter` writes a date and a time
  in every language that Android knows. The text is the one of Android's
  pattern as it is, wherever `java.time` takes that. A calendar in the
  language changes no text, and a pattern that cannot be read gives way
  to the one of no language.
- `ShkSizeFormatTest`: a size has steps of 1,000, one decimal under 10 and
  the number of the phone's language, and never shows 1,000 of a unit that
  has a larger one. TalkBack reads the unit in full, one or many.
- `ShkTimePickerTest`: the picker is a pane announced by its title. Each
  field is read with its label, its number and its range, and is 48 dp
  tall or more. With the 12-hour clock, AM and PM are radio buttons in
  one group; with the 24-hour clock there are none. An impossible hour
  gives the field an error and turns "OK" off; letters and a third digit
  cannot be typed. "OK" gives the time typed, after the dialog closes.
- `TimeFieldsTest` checks the rules of the time picker's fields without
  drawing anything: the hours of each clock, the minutes, 12 AM and
  12 PM, empty fields, what may be typed, and digits of other scripts,
  such as Arabic-Indic.

`ComponentPagesTest` in the Catalog opens each component page and checks
the components where they sit: each has a label and a role, no two touch
targets overlap, and every component that can be turned off is shown
turned off. On Lists, a section header is read as a heading. On Empty,
loading and error, the loading state is read with "in progress", "No
results" is announced and "No notes yet" is not, and the states under
"Try it" swap and are polite live regions. It also tries
the components under "Try it": the filter
chips select and clear, the checkboxes and switches turn on and off, a
radio button clears the others in its group, the text field takes typing
and shows its error past 20 characters, the slider moves and says its
new value, and the progress bar fills and empties and says its value in
words. On Cards, exactly one card, the selected sample, is read as
selected. On Lists, exactly one list item, the selected sample, is
read as selected, the rows with a tick box say "Not ticked" or
"Ticked" and offer "Tick" and "Clear the tick", and the row with a
progress bar is one item with no progress bar in it. A tick box is checked as
part of its row: its touch target is inside its row's and in no other.
A text editor has no label: what TalkBack reads for it is its hint
while it is empty, then its text. On Navigation, a tap selects a
destination and shows its name as the title. On List and detail, a tap on
a note opens it in place of the list, and the back gesture, then Back in
its top bar, closes it and leaves the page open. On Month grids, a tap on a
day chooses it. On Grids of squares, a long press chooses a photo, a tap
then another one, and the check of a day all of it. On Dialogs, Bottom
sheets, Snackbars, Menus, Date pickers and Time pickers, it opens each
component under "Try it" in its window and uses it: the dialog's Delete
and Cancel, a row of the sheet, the snackbar's Undo, a row of the top
bar's menu, a date typed in the date picker (the test window is too
narrow for the month), and an impossible hour, then a time, in the time
picker. Every page is also opened and closed with
the back gesture by `CatalogScreenTest`, so no sample on a page takes
the back gesture for itself.

### Catalog

The Catalog app shows every token and every component, and the screens
that every app shares. Its start screen lists its pages in three groups.

Tokens:

1. **Colours**: every token with its code name and value, then every text
   colour and the outline on each background with its contrast, then text
   on accent, and the eight marks on each background.
2. **Type**: each style shown in itself, with its use, size, line height
   and weight; then a text cut at two lines, and a range in bold.
3. **Shape**: each shape as a raised surface, with its use and radius.
4. **Spacing**: each step as a bar of its width, the screen margins, and
   a 48 dp touch target.

Components:

5. **Buttons**: the filled, tonal and text buttons enabled, with an icon,
   disabled and with a long label, and the icon button enabled and
   disabled.
6. **Floating action buttons**: the floating action button, and the
   extended one expanded, collapsed and with a long label.
7. **Chips**: the filter chip not selected, selected, disabled, selected
   and disabled, and with a long label, then three filter chips to try.
   The assist chip with and without an icon, disabled and with a long
   label.
8. **Text fields**: the text field empty, with text, with help, in
   error, disabled, with several lines, and with a long label and long
   help, then one to try, and one with a unit; then the text editor
   empty, with styled ranges, with a selection over a done item, in
   error, and one to try, whose boxes a tap ticks.
9. **Selection controls**: the checkbox, the switch and the radio button,
   each off, on, disabled, on and disabled, and with a long label, then a
   few of each to try, and the eight marks as a choice.
10. **Sliders**: the slider without steps, with steps, disabled and with
    a long label, then one to try.
11. **Progress bars**: the progress bar empty, part of the way, full and
    past its end, then one to try, with **Add 10%** and **Reset**, and
    the progress circle.
12. **Cards**: the card that cannot be tapped, alone and with a button,
    and the card that can be tapped, with short and long text, and
    selected.
13. **Lists**: the list item with one line, with supporting text, with an
    icon, with trailing text, tappable, disabled, selected, with long
    text, with an icon at the end, with a tick box open and ticked,
    with a small image, with a progress bar under the text, and with a
    mark, alone and after a tick box; the row of a setting with its
    value, with a short unit that TalkBack reads in words, and with long
    text; the section header with one line, with
    long text and above list items; the divider between list items.
14. **Empty, loading and error**: the empty state with an icon and a
    button, answering a search (announced), with a title only and with
    long text; the
    loading state with short and long text; the error state with a
    button, with two buttons, without a button and with long text; then
    an error state to try,
    which turns into a loading state (owner decision); the error line
    with one line and with long text.
15. **Top bars**: the top bar with a title only, with Back, with actions,
    with Back and an action, with an action turned off, with a title
    that TalkBack says each time it changes, and with a long title. Each
    is in a frame that stands for the top of a screen.
16. **Navigation**: the bar and the rail, each with short labels and with
    a long one, then one to try. Each is in a frame that stands for a
    window. The samples are drawn for a fixed window width, so the bar
    and the rail show on every device. The one to try follows the window.
17. **List and detail**: one pane showing the list, and showing a note
    with Back. In a window at least 840 dp wide, also two panes with
    nothing open and with a note open, which is selected in the list; in
    a narrower one, a line says where to see them. Then one to try, which
    follows the window.

18. **Dialogs**: the dialog with text and two buttons, with one button,
    with a choice, with its confirm button turned off and with long text,
    then one to try, one that stays open with an error under its
    field, one with a third button, a progress dialog, and a progress
    dialog with a bar.
19. **Bottom sheets**: the sheet with a title, without one and with long
    text, then one to try, and one with a snackbar.
20. **Snackbars**: the snackbar with a message only, with an action and
    with long text, then a screen to try, whose floating action button
    shows a snackbar above itself.
21. **Menus**: the menu with text only, with icons, with a row turned
    off, with a row that deletes and with long text, then a top bar to
    try, with its "More options".
22. **Date pickers**: the picker with nothing chosen, with a date chosen,
    with an earliest and a latest date, typing the date, and with a long
    title, each on March 2026, then one to try.
23. **Month grids**: March 2026 with today, another day chosen, dots, a "+"
    and lines, December 2100 with today chosen and days that cannot be
    chosen, then one to try.
24. **Grids of squares**: two days of photos that the Catalog draws, with a
    video, one that cannot be shown and one on its way; the same while
    some are chosen; albums with a name and a line; squares with a line;
    then one to try. Each is in a frame that stands for a window.
25. **Time pickers**: the picker with the 12-hour clock, with the 24-hour
    clock, with an impossible time and with a long title, then one to
    try, which follows the phone's clock setting, and last a time refused
    with its reason.

Shared screens:

26. **Recovery key screens**: every state of the screens of
    `core/security`, with sample words that are no real key: the
    security screen with no key yet, set up and kept with keys in
    StrongBox, with no screen lock and keys in software, and with a setup
    that stopped, damaged key files and the warning of a preview build;
    creating a key, from the screen before the words to done; entering
    the words, with suggestions, which can be typed into; words that
    could start over; and the words shown again. Each opens full window,
    and Back returns to the list. A switch blocks screenshots as in an
    app; it is off by default
    ([security-screens.md](../architecture/security-screens.md#catalog)).
27. **App lock screens**: every state of the lock screen, the app lock
    screen, its dialogs, the notices, and turning the app lock on, with
    sample data
    ([security-screens.md](../architecture/security-screens.md#catalog)).
28. **Recovery key when first needed**: the four forms of the dialog an
    app shows when a backup, a restore or the app lock first needs the
    recovery key: for a backup, for the app lock, for a restore, and
    after a setup that stopped. Each opens on a screen of its own, drawn
    in place, and Back returns to the list. Their buttons do nothing:
    Catalog holds no keys
    ([security-screens.md](../architecture/security-screens.md#the-recovery-key-when-first-needed)).
29. **Licences screen**: the Licences screen of every app, with three
    parts, notices and licences that are made up. It opens full window,
    and Back returns to the page. It does not show what Catalog itself
    contains ([third-party.md](third-party.md#open)).

The samples of pages 18 to 22 and 25 are drawn in place
([Windows of their own](#windows-of-their-own)); only the one under "Try
it" opens a window. The date picker samples show a month in the past, so
they do not change with today's date, and no day in them is marked as
today. Material 3 keeps the date picker's state inside it, so its days
respond to taps; its buttons do nothing.

The sample of one pane with a note open draws the note's screen as the
scaffold shows it, without the scaffold. In one pane the scaffold takes
the back gesture while a note is open, so a sample that is always open
would keep the back gesture from leaving the page.

Each component page names a component, says when to use it, then shows
each state under a caption. Only the components under "Try it" respond
to a tap, typing or dragging, so every other sample always shows the
state its caption names. A text field that is not under "Try it" can
still be focused, but it keeps its text.

Open a page by tapping it. Go back with the back gesture. In a window at
least 600 dp wide, the pages lay their items out in two or three columns.

The token pages read their numbers from the tokens, so they cannot drift
from the code. TalkBack reads each sample as one item, and each contrast
as "Text, contrast 18.34 to 1".

### Screenshots

Every Catalog page has screenshot tests in the four standard
configurations: phone light at font scale 1.0, phone dark at 2.0, tablet
light at 2.0 and tablet dark at 1.0 ([build.md](build.md#screenshot-tests)).
A page taller than the window is captured to its end: the first image is
`<Page>_<config>.png`, and each further window is
`<Page>_<config>_part2.png`, `_part3.png` and so on. Each next image
repeats the last 48 dp of the one before, so a line cut at an edge shows
whole in the next. It scrolls the page itself, the outermost part that
scrolls: a rail or a pane in a sample can scroll inside the page.

The frames of the list-and-detail samples grow as body text grows, so at
font scale 2.0 they still show all their notes. The frame to try keeps
its height, and its panes scroll, as on a phone.

Compose tests stop animations that never end, so the screenshots show the
loading circle as it starts: a short arc at its top. On a phone it turns.

`SecurityScreensScreenshotTest` opens each state of the recovery key
screens from its page, the way the owner does, and captures it to its end
in the four standard configurations: `RecoveryKey<State>_<config>.png`.

`FirstNeedScreenshotTest` opens each of the four forms from the page
"Recovery key when first needed" and captures it in the four standard
configurations: `FirstNeedBackup`, `FirstNeedAppLock`, `FirstNeedRestore`
and `FirstNeedFinish`. The page itself is
`RecoveryKeyFirstNeedPage_<config>.png`.

`LicencesScreenshotTest` opens the Licences screen from its page, and
captures the list and the notice of one part to their ends in the four
standard configurations: `LicencesList` and `LicencesNotice`. The page
itself is `LicencesScreenPage_<config>.png`.

`OpenComponentsScreenshotTest` opens the dialog, the sheet, the menu,
the pickers and the snackbar from "Try it", the way a user does, and
captures the whole screen with its window, in the four standard
configurations: `DialogOpen`, `BottomSheetOpen`, `MenuOpen`,
`DatePickerOpen` and `TimePickerOpen`, `SnackbarShown`, the snackbar
above its floating action button, and `BottomSheetSnackbar`, the snackbar
under the rows of a sheet. They show where each window sits and
that nothing in it is cut off at font scale 2.0. The clock stands still
while the snackbar shows, so it does not go away before the capture.

## How to check it on a phone

1. Install the Catalog preview from the pull request
   ([test-a-pull-request.md](test-a-pull-request.md)).
2. Open each page. Check that nothing is cut off or overlaps.
3. Turn dark theme on in the system settings and look again. The
   background must be true black.
4. Set the font size to the largest in the system settings and look
   again.
5. Turn on TalkBack and swipe through a page. Each sample is read as one
   item.
6. On the component pages, touch and hold a button or chip to see it
   pressed. Under "Try it", tap the chips to select and clear them.
7. With TalkBack on, swipe through a component page. Each component is
   read with its label and "button", or for a filter chip whether it is
   selected. Disabled ones are read as "disabled".
8. On Text fields, tap the field under "Try it" and type. Its border and
   label turn the accent colour. Type more than 20 characters to see the
   error, then delete some to clear it. The last sample shows "ml" after
   the number, inside the box; TalkBack reads it as "millilitres".
9. On Selection controls, tap the rows under "Try it", on the text as
   well as on the control. The checkboxes and radio buttons start at the
   left edge of the page title, and the switches end at the right edge of
   the text above them. The pressed highlight reaches a little past both. With TalkBack on, each row is read once, with
   its text, its role and its state. At the largest font size, the boxes
   of the checkboxes and the rings of the radio buttons are larger, and
   the switches keep their size.
10. On Sliders, drag the slider under "Try it". The number of glasses
    changes. With TalkBack on, the slider is read as "Daily goal" and the
    number of glasses, not a percentage.
11. On Progress bars, tap **Add 10%** a few times under "Try it": the
    bar fills from the left, and the line above it counts up. Past 100%
    the bar stays full. Tap **Reset**. With TalkBack on, the bar is read
    as "Water today" and the percent in words. The progress circle at
    the end turns, and is read as "Adding a photo, in progress".
12. On Cards, touch and hold the tappable cards to see them pressed. With
    TalkBack on, a tappable card is read as one item with all its text,
    then "button". In the card with a button, the card's text and the
    Edit button are read one at a time.
13. On Lists, the text of every list item and section header starts at
    the left edge of the page title. Touch and hold the tappable list
    items and the setting rows: only the highlight reaches past that
    edge. The dividers are a lighter grey than the outlines of the
    cards. With TalkBack on, each list item is read as one item with all
    its text, the disabled one as "disabled", and the selected one as
    "selected". The selected one has a short bar in the accent colour
    before its text. The last list item has a check at its end, after
    "Done"; TalkBack reads only the text. The goal in a setting row is
    read as "Daily goal, 2,000 millilitres". Set TalkBack's reading
    control to "Headings": moving by heading then stops at each section
    header.
14. On Empty, loading and error, check that the loading circles turn.
    With TalkBack on, a loading state is read as its text and "in
    progress", and the title and body of each empty and error state as
    one item. Under "Try it", tap Try again: TalkBack announces "Loading
    the list". Then turn the switch off: TalkBack stays on the switch and
    announces "Could not load the list" and the line under it.
15. On Colours, each background lists the divider with its contrast,
    between 1.5:1 and the outline's.
16. On Top bars, in each frame, a title without an arrow starts as far
    in from the frame's left edge as the arrows do, and the last icon
    ends as far in from the right edge. With TalkBack on, each title is read
    as a heading, the arrow as "Back, button", and the clock as "Add a
    reminder", and "disabled" where it is grey.
17. On Navigation, the selected destination has a filled pill. Under
    "Try it", tap Notes and Search: the pill moves and the title changes.
    With TalkBack on, each destination is read as its name, "tab", and
    "selected" for the one with the pill.
18. Turn the phone sideways, or open Navigation on the tablet: the one to
    try becomes a rail. At the largest font size the rail is wider and
    the labels wrap; nothing is cut off.
19. On List and detail, under "Try it", tap a note. On a phone held
    upright it opens in place of the list. Use the back gesture: the list
    shows again, and the page stays open. Open a note again and tap the
    arrow: the same. Use the back gesture once more: the start screen
    shows.
20. Turn the phone sideways, or open List and detail on the tablet held
    sideways. The two-pane samples show, and under "Try it" a tapped note
    opens beside the list, with no arrow in its top bar. The open note is
    marked in the list, with a bar before its text, and TalkBack reads it
    as "selected". On the tablet held upright there is still one pane.
21. On Dialogs, under "Try it", tap "Delete the note". The dialog opens
    over the dimmed page, 16 dp from the edges. Tap Delete: the line
    under the button says so. Open it again and tap outside it, then go
    back: each closes it. With TalkBack on, the title is announced when
    it opens. At the largest font size, the buttons of the long sample
    are one above the other, Delete on top. The last sample shows a
    dialog that stays open, with its error under the field.
22. On Bottom sheets, under "Try it", tap "Show the actions". The sheet
    slides up; its title and rows start where the page title does. Tap a
    row: the sheet slides down and the line under the button names the
    row.
    Open it again and swipe it down. With TalkBack on, find "Drag handle"
    and use "Dismiss" from TalkBack's actions. Then tap "Show the sheet
    with a snackbar", and in it "Show a message": the sheet makes room for
    the snackbar under its rows, and TalkBack reads it. Once it is gone,
    the sheet is as before.
23. On Snackbars, under "Try it", tap the plus. "Note added" shows above
    it, with Undo, and the plus does not move. Tap Undo: the count goes
    back. Tap the plus and wait: the snackbar goes away by itself. With
    TalkBack on, "Note added" is announced.
24. On Menus, under "Try it", tap the three dots. The menu opens over
    them. Tap "Sort by date": the menu closes and the line under the top
    bar says so. Delete is red in the samples.
25. On Date pickers, under "Try it", tap "Choose a due date". March 2026
    opens, with the 12th chosen. Tap another day and OK. Tap the pencil to
    type a date instead. With TalkBack on, each day is read in full.
26. On Month grids, under "Try it", tap a day: the filled circle moves to
    it, and today keeps its ring. With TalkBack on, each day is read as one
    item, such as "Thursday 12 March, 3 events, button, selected". The dots
    and the lines are not read.
27. On Time pickers, under "Try it", tap "Choose a reminder time". Type 13
    as the hour: an error shows under it and OK turns off. Type 7, choose
    PM and tap OK: the line under the button says 7:05 PM or the time you
    typed. Turn on "Use 24-hour format" in the system settings, open it
    again: AM and PM are gone, and the hour takes 0 to 23. The last
    sample shows a refused time, with its reason in red under the fields.
28. Set the display size to the largest in the system settings and open
    the date picker under "Try it". If the window is too narrow for the
    month, it offers typing the date, with no pencil. Nothing is cut off.

## Open

- The "Use" columns above are starting guidance, which the components
  may refine.
- A shared icon set for the apps. Each icon is drawn for the suite until
  then.
- Focus uses Material 3's light state layer. Only a square of a grid has a
  separate focus ring for keyboards
  ([Parts for Photos' screens](#parts-for-photos-screens)).
- When to look again at the suite's own adaptive layouts, for example for
  foldable devices: see [ADR 0024](../adr/0024-own-adaptive-layouts.md).
  Water, the first app, does not use Navigation 3
  ([ADR 0003](../adr/0003-kotlin-compose-material-3-navigation-3.md),
  point 2).
- What the top bar, the navigation and the list and detail leave out
  (see [Components](#components)), until an app needs it.
- A month that fits a window narrower than 360 dp would need the
  suite's own date picker. Until then the date picker offers typing
  there (accepted by the owner).
- What the dialog, the sheet, the snackbar, the menu and the pickers
  leave out (see [Components](#components)), until an app needs it.
