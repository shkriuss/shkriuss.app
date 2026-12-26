# Grammar: specification

What Grammar does, screen by screen, which text it sees and what happens
to that text, what it stores, and what happens when something goes wrong.
Two other pages say the rest, and this page does not repeat them:

- [Grammar's engine](../../architecture/grammar-engine.md): Harper, the
  sealed process it runs in, how it is built, and its tests. It is the
  security design of this app.
- [Water](../water/spec.md): the settings, the Licences screen, a damaged
  file, and the rules for every screen.

If this page is wrong, or silent on something that is not small, the fix
is a change to this page first, agreed with the owner.

- Package `app.shkriuss.grammar`. Modules `android/feature/grammar` and
  `android/app/grammar`, the only module of the suite with native code.
- Two decision records come from this page:
  [0058](../../adr/0058-grammar-runs-harper-sealed-and-holds-no-key.md) and
  [0059](../../adr/0059-how-grammars-engine-is-built.md).
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Grammar is for

Grammar marks mistakes in an English text that you give it, and suggests
corrections that you take or ignore one by one. It works on the phone, has
no account and no network, and keeps nothing of the text.

## At a glance

| Part | Choice |
|---|---|
| Screens | Check, Own words, Settings. And the same Check for a text that another app hands over. |
| Language | English only: American, British, Canadian, Australian or Indian |
| Which text it sees | Only what you type, paste or share, or select in another app and send with **Check grammar**. It is not a spell checker of the phone and never sees what you type elsewhere. |
| What it keeps of a text | Nothing. The text is only in memory. |
| Stored | Your own words and two settings, in two tables, `word` and `settings` |
| Engine | Harper, in a [sealed process](../../architecture/grammar-engine.md#the-sealed-process) with no permission, no network and no files |
| Recovery key, encrypted backup, app lock, sync | None. Grammar never holds a key of the suite. |
| Own words on another phone | As a plain text file, saved and read through Android's pickers |
| Reminders, notifications | None |
| Permissions | None |

## As in the other apps

| Part | What differs in Grammar |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `GrammarActivity`. Three destinations: **Check** (the start), **Own words** and **Settings**. Nothing is inside `AppLockGate`. Back from another destination goes to Check, and from there it leaves the app. [A text from another app](#a-text-from-another-app) has an activity of its own, `CheckTextActivity`. |
| [Settings screen](../water/spec.md#settings-screen) | The same layout and dialogs. The sections are [Checking and About](#settings). No Backup, no Sync, no Security. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | None |
| [Licences](../water/spec.md#licences) | Grammar's own list. The packages of the engine follow the other parts under a header of their own ([The licences](../../architecture/grammar-engine.md#the-licences)). |
| [Every screen](../water/spec.md#every-screen) | Nothing. |
| [The database](../water/spec.md#the-database) | `grammar.db`, version 1, the tables [`word`](#table-word), [`settings`](#table-settings) and `change_counter`. No `sync_` tables. No repair of record times: no version of Grammar stamped a time outside the limits. |
| [A damaged file](../water/spec.md#a-damaged-file) | "The file with your drinks" becomes "The file with your words", and no words name reminders, a backup or sync. "Start empty?" says "Grammar starts with none of your own words and with its first settings. If you saved your words to a file, read them again in Own words." There is no lock in front of it. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Grammar shows none. |

## Words used on this page

- **Text.** What is being checked.
- **The engine.** Harper with the small part around it, in its sealed
  process.
- **Finding.** One place in the text that the engine marks, with a kind, a
  message and up to five suggestions.
- **Own word.** A word that you told Grammar to accept.
- **The whole word** around a finding: the letters, digits, marks of letters
  and apostrophes that stand together there, without apostrophes at the
  ends, with each typographic apostrophe as a straight one, and in
  Unicode's composed form.
- **Characters** are Unicode code points.

## Screens

### Check

1. Top bar: "Check", with **Copy**, and a menu: **Clear**.
2. **The text**: a `ShkTextEditor` that fills the width, with the hint
   "Type or paste English text". It holds 0 to 20,000 characters. A change
   that would go past that is not taken, and under the text it says
   "Grammar checks at most 20,000 characters.", until the next change. The
   field asks the keyboard not to learn.
3. While the text is empty, a button **Paste** is under it. Grammar reads
   the clipboard only when you tap it. With no text there: "There is no
   text to paste."
4. **The marks.** Each finding is underlined in the text: a mistake in the
   error colour, a point of style in the accent colour. The finding whose
   card shows has a background too. A finding that marks only spaces has
   the background, since a line under a space is hard to see.
5. **The card** shows one finding at a time ([The card](#the-card)). Under
   840dp it is at the bottom of the window, above the keyboard and the
   navigation bar, at most half as high as the room there, and scrolls
   inside. From 840dp it is beside the text, 360dp wide.
6. Placing the cursor in a marked place shows its finding in the card.
   Choosing another finding in the card scrolls the text to it, and moves
   no cursor.
7. **Copy** puts the whole text on the clipboard. Android shows that it
   did. With no text it is off.
8. **Clear** empties the text at once. A snackbar says "Text cleared", with
   **Undo**, which goes with the next change of the text. With no text
   **Clear** is off.
9. When more than half of the letters are not Latin letters, a line under
   the text says "Grammar checks only English."

### The card

What it says, from top to bottom:

| When | The card |
|---|---|
| No text | None |
| Nothing is checked yet | "Checking" with `ShkLoadingState`, after 300 ms |
| Findings | The finding, as below. While a newer check runs, it stays. |
| No finding | "Nothing found. Grammar does not find every mistake." |
| The check failed | "Grammar could not check this text.", with **Try again** ([The engine fails](#the-engine-fails)) |
| The own words could not be read | Above any of these: "Your own words could not be read. They may be marked." |

A finding:

1. Its kind, "Spelling", "Grammar", "Punctuation" or "Style"; its place in
   the order of the text, "2 of 7"; and **Previous** and **Next**. After
   the last comes the first.
2. The words it marks, in quotation marks, at most 100 characters and then
   "…". Spaces that are marked show as "2 spaces".
3. The engine's message, in English, as plain text.
4. **The suggestions**, at most five, each a button with the words that
   would stand there, such as "a lot". One that takes the words out:
   "Remove". The same suggestion shows once. A tap changes the text and
   shows the next finding. A snackbar says "Changed", with **Undo**, which
   puts the words back. It goes with the next change of the text.
5. **Ignore.** The finding goes, and with it every other one with the same
   words and the same message, until this text is cleared or closed.
   Nothing of it is stored. A snackbar says "Ignored", with **Undo**.
6. **Add to own words**, for a finding of the kind Spelling that lies inside
   [one word that Grammar can keep](#own-words). It adds the whole word,
   without 's at its end, also where the engine marks only a part. A snackbar says "Added to
   your words", with **Undo**. The findings for this word go, as
   [How a text is checked](#how-a-text-is-checked), point 7, says.

With more findings than the engine gives ([How a text is
checked](#how-a-text-is-checked), point 5), a line under the last one says
"There is more. Correct these first."

### A text from another app

**Check grammar** is Grammar's entry in two places of Android: the menu
that shows when you select text, and the list of apps when you share text.
Both open `CheckTextActivity`.

1. It is Check with no destinations. Top bar: **Close**, "Check grammar",
   **Copy**, and **Replace** where it is allowed (point 5). No **Clear**
   and no **Paste**.
2. The text in it is the one that was handed over: the selected text, or
   the text that was shared. Colours, links and other formatting are
   gone. Files and a subject that come with a share are not read.
3. **It is never mixed with the text on Check**, and two texts from other
   apps are never mixed. Each has a screen of its own.
4. With no text, or one that cannot be read: "There is no text to check."
   With more than 20,000 characters: "This text is too long. Grammar checks
   at most 20,000 characters. Select a part of it." Each with **Close**.
   Grammar never cuts a text.
5. **Replace** gives the corrected text back to the app it came from, which
   puts it in place of the selection. It is plain text. So bold, links and
   other formatting of the selected words are lost there. Grammar gets
   only plain words and cannot know that there were any. Where the button
   shows, a line under the text says "Replace puts in plain text. Bold,
   links and other formatting are lost." **Replace** shows only when three
   things hold: the text came from the menu of selected text; that app
   waits for an answer; and it did not say that its text cannot be changed.
   In every other case there is only **Copy**. An answer holds the text and
   nothing else. It is given only on a tap on **Replace**.
6. **Close** or Back, after you changed something and neither copied nor
   replaced the result: "Close without your changes?", "The corrected text
   is only here.", with **Close** and **Keep checking**.
7. **After it is closed** the screen is gone from the list of recent apps
   too, with the text that Android held for it.
8. If Android ended Grammar while this screen was behind another app, it
   opens again with the text as it was handed over. Android kept that text.
   What you changed is gone.
9. Any app can open this screen with any text. That app sees nothing of
   Grammar, not your own words either, and gets a text back only as point 5
   says.

### Own words

1. Top bar: "Own words", with a menu: **Save to a file** and **Read from a
   file**. The words, in the phone's language order; ties by `id`. With
   none: "No own words yet", "Add names and words that Grammar should
   accept."
2. A floating button, **Add a word**, opens a dialog with one field,
   **Word**, and **Save** and **Cancel**. The field asks the keyboard not to
   learn.
3. **What a word can be:** 1 to 50 characters, each a letter, a digit, a
   mark that belongs to a letter, or an apostrophe, and at least one
   letter. A typographic apostrophe becomes a straight one, spaces and
   apostrophes at the ends go, and the letters are brought into Unicode's
   composed form (NFC). The errors: "Enter a word." "Use at most 50
   characters." "Use only letters, digits and apostrophes. Add the parts of
   a word with a hyphen one by one." "This word is there already."
4. **Capitals.** A word with only small letters is accepted in every form:
   "tbiliso" also accepts "Tbiliso" and "TBILISO". A word with a capital is
   accepted only as you wrote it. A line in the dialog says so: "Small
   letters accept every form. With a capital, only this form." Each word is
   also accepted with 's at its end: "Shkriuss" accepts "Shkriuss's".
5. A row has the word and **Remove**, an icon button. A snackbar says "Word
   removed", with **Undo**. When it ends, the word is wiped
   ([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).
6. Grammar keeps 2,000 words. At 2,000: "Grammar keeps 2,000 words. Remove
   some to add more."
7. After each change, Check shows the findings that are left, or that are
   there again.

**Save to a file.** A dialog first: "Save your words to a file?", "The file
is plain text. Whoever opens it can read your words.", with **Continue**
and **Cancel**. Then Android's "create document" screen, with the name
`grammar-words-2026-12-26.txt`. The file is UTF-8, one word on each line,
in the order of the list, each line ended by a line feed. "2,000 words
saved", or "Could not write the file. A part of it may be there. Delete
it." With no words, the menu entry is off.

**Read from a file.** Android's "open document" screen for text files. The
words of the file are added to yours, and none is removed.

1. The file has at most 1,000,000 bytes and is UTF-8. Else nothing is
   added: "This file is too large.", "This file is not plain text." or
   "Could not read the file."
2. Each line is one word, by the rule above. Empty lines are skipped. A
   mark for the byte order at the start is skipped.
3. All words are added in one transaction, or none.
4. Then a dialog says what happened: "118 words added.", "12 were here
   already.", "3 lines are not a word.", "40 did not fit. Grammar keeps
   2,000 words." A line with nothing to say is left out.
5. Grammar opens only an address of another app's provider, as for every
   picker of the suite
   ([backup-format.md](../../architecture/backup-format.md#the-system-file-picker)).

### Settings

**Checking**

| Item | Shows | Opens |
|---|---|---|
| English | "American" | A dialog with five choices: American, Australian, British, Canadian, Indian |
| Style suggestions | A switch, with "Also mark wording that is not wrong but could be better." | Nothing |

**About**

| Item | Shows |
|---|---|
| Your text | "Grammar sees only text that you give it, and keeps none of it." |
| Engine | "Harper 3.2.0" |
| Memory tagging | "On", "Not on. This phone has none, or it is turned off for Grammar.", or "Not known yet" until the engine ran once since Grammar started ([Memory tagging](../../architecture/grammar-engine.md#memory-safety)) |
| Version, Licences | As in Water |

The first choice for **English** follows the phone's languages: the first
English one among them decides. Britain and Ireland: British. Australia and
New Zealand: Australian. Canada: Canadian. India: Indian. Any other, or no
English one: American.

## What happens to a text

1. **Grammar never writes a text to the phone's storage**: not to its
   database, a file, a cache, or the state that Android saves for a screen.
   Android keeps such a state outside the app, so no field of Grammar for a
   text uses it.
2. **It is gone** when you tap **Clear** and the **Undo** has gone, when
   you close Grammar in the list of recent apps, when Android ends Grammar
   while you are in another app, and when the phone restarts. Turning the
   phone keeps it. Leaving Check with Back or for another app keeps it
   while Android lets Grammar live. A text from another app goes when you
   close its screen. Until then Android holds the text that was handed over
   in its own memory.
3. **The engine** gets the text to check it, in a
   [sealed process](../../architecture/grammar-engine.md#the-sealed-process)
   for that one screen. Its memory goes with that process. The process ends
   when the screen closes, when a cleared text can no longer be brought
   back, 5 seconds after the screen has gone from view, and with Grammar.
4. **Grammar logs nothing of a text**, also not when the engine fails.
5. **The list of recent apps** shows an empty picture for every screen of
   Grammar, always. Screenshots are allowed.
6. **What Grammar cannot prevent.** The keyboard sees what you type in
   Grammar, as in every app. **Copy** puts the text on the clipboard, where
   the app in front and the keyboard can read it. The app that handed a
   text over has it anyway. An accessibility service that you turned on
   can read every screen, and the phone's assistant app can read the one
   that shows when you call it. After some faults of the engine, Android
   writes a crash report that can hold small parts of a text
   ([When the engine fails](../../architecture/grammar-engine.md#when-the-engine-fails)).

## How a text is checked

1. **When.** 700 ms after the last change of the text, after a change of
   **English**, and when a screen shows with a text that was not checked
   yet. An empty text is not checked. A change of the own words, of **Style
   suggestions** or of what you ignored needs no new check: point 7 is done
   again with the last answer.
2. **One at a time.** The engine cannot be stopped in the middle. If the
   text changes meanwhile, the answer is dropped when it comes, and the
   newest text is checked. No answer is ever applied to a text that it was
   not made for.
3. **What the engine gets:** the text and the kind of English. Nothing
   says which app a text came from. Your own words stay in the app.
4. **What is taken out first.** Each run of more than 100 characters with
   no space in it is handed over as spaces, one for each character, so that
   every place stays the same. The engine would need very much memory for a
   word of thousands of letters. Half of a pair of UTF-16 units becomes
   U+FFFD. In the text that you see, a line break of another system becomes
   a line feed, and a control character other than a line feed and a tab
   becomes a space, when the text comes in.
5. **What comes back:** at most 1,000 findings, in the order of the text,
   and whether there were more. Grammar checks the answer before it uses it
   ([The answer](../../architecture/grammar-engine.md#the-answer)).
6. **The kinds.** The engine has 21. Grammar shows four:

   | Shown | The engine's kinds |
   |---|---|
   | Spelling | Spelling, Typo |
   | Punctuation | Capitalization, Formatting, Punctuation |
   | Style | Enhancement, Readability, Redundancy, Regionalism, Style, WordChoice |
   | Grammar | Agreement, BoundaryError, Eggcorn, Grammar, Malapropism, Miscellaneous, Nonstandard, Repetition, Usage, WordOrder |

   Which of its rules are on is the engine's own choice. Grammar changes
   none of them. A kind that a later version of the engine adds stops the
   build until it has a place in this table.
7. **What is left out**, in this order:
   - Findings of the kind Style while **Style suggestions** is off.
   - Those that touch a run of point 4.
   - Those inside one of your own words. The whole word around the finding
     counts, with or without 's at its end. The engine's kind
     Capitalization is the exception, so a small letter at the start of a
     sentence stays marked.
   - Those you ignored.
   - Of two that overlap, one. The one that the engine calls more important
     stays; if both are equal, the one that starts first; then the shorter
     one; then the first in the answer. The other one shows after a later
     check, if it still holds.
8. **While you type**, before the next answer: a finding before the change
   stays, one after it moves along, and one that the change touches goes.
9. The marks and the backticks that the engine puts around words in a
   message show as quotation marks.

## Data

Grammar follows [data.md](../../architecture/data.md). The database is
opened with `secure_delete` on
([ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md)).

### Table `word`

| Column | SQL type | What it holds | Limits | Wiped |
|---|---|---|---|---|
| the record fields and `changeNumber` | | [data.md](../../architecture/data.md#record-fields) | | Stay |
| `text` | `TEXT NOT NULL` | The word | 1 to 50 characters, by the rule of [Own words](#own-words), point 3 | `""` |

Rules that join values: no two records that are not deleted have the same
`text`, compared letter by letter. A deleted record is wiped once its
**Undo** has ended. A record that is not deleted never holds `""`.

### Table `settings`

One record, as [ADR 0036](../../adr/0036-app-settings-as-records.md) says.
Until the first change there is none, and the defaults count.

| Column | SQL type | What it holds | Limits | Default |
|---|---|---|---|---|
| the record fields and `changeNumber` | | [data.md](../../architecture/data.md#record-fields) | | |
| `english` | `INTEGER NOT NULL` | 0 American, 1 Australian, 2 British, 3 Canadian, 4 Indian | 0 to 4 | From the phone's languages ([Settings](#settings)) |
| `style` | `INTEGER NOT NULL` | **Style suggestions** | 0 or 1 | 1 |

### Limits and defaults

| What | Limit |
|---|---|
| A text | 20,000 characters |
| A run with no space that is checked | 100 characters |
| Findings of one check | 1,000 |
| Suggestions of a finding | 5 |
| Own words | 2,000 |
| An own word | 50 characters |
| A file with words | 1,000,000 bytes |
| The wait after the last change | 700 ms |
| The time for one check | 20 seconds |
| The engine's process, after its screen has gone from view | 5 seconds |

## When things go wrong

### The engine fails

1. The engine's process can end by itself, as after a fault in Harper, or
   give no answer within 20 seconds. Then Grammar ends that process, and
   the card says "Grammar could not check this text.", with **Try again**.
   The text stays as it is, and so do Copy and Replace.
2. Grammar does not try again by itself with the same text. The next
   change, or **Try again**, starts a new process. So a text that always
   makes the engine fail never makes Grammar start it over and over.
3. An answer that breaks a rule of
   [The answer](../../architecture/grammar-engine.md#the-answer) counts as
   a failure. Nothing of it is used.
4. A phone without the memory for the engine is the same case.

### Every stored value has limits

Each column has its limits in its table. Grammar never writes a value
outside them. There is no backup and no sync, so no value comes from
elsewhere but the lines of a file with words, which follow the rule of
[Own words](#own-words), point 3.

### Stopped between two writes

| Action | Writes, in order | If Grammar stops in between |
|---|---|---|
| Add a word, remove one, **Undo**, a setting | One transaction | Nothing is half done. |
| Read from a file | One transaction | All words of the file are added, or none. |
| The wipe of a removed word | One transaction, then the cut of the write-ahead file | The next start does the rest. |
| Save to a file | The document only | A file cut short stays where you chose. Grammar cannot tell. Save it again. |

### A write fails

| What fails | What follows |
|---|---|
| Adding a word | Nothing changes. The dialog stays with what was typed: "Could not save the word. Try again." From the card: a snackbar with the same words. |
| Removing a word, **Undo**, a setting | Nothing changes: "Could not change your words. Try again." or "Could not save the setting. Try again." After an **Undo** that failed, that snackbar keeps **Undo**. |
| Reading from a file | None is added: "Could not save the words. Try again." |
| The wipe, or the cut of the write-ahead file | Tried again at the next start. |
| Reading the database for a screen | Own words and Settings show `ShkErrorState`: "Could not open your words." Check goes on without them and says so ([The card](#the-card)), with the last settings it read, or else the defaults. |

### A press twice or late

| Press | What follows |
|---|---|
| A suggestion twice | One change. The finding is gone after the first. |
| A suggestion after the text changed | It acts only if the words it marks are still there and unchanged. Else nothing happens. |
| **Undo** of a suggestion after another change | The snackbar is gone. A press that comes in that moment does nothing. |
| **Undo** of **Clear** after a new text was typed or pasted | The snackbar is gone. A press that comes in that moment does nothing, so the new text stays. |
| **Add to own words** twice, or for a word that is there | One word. No error. |
| **Save** in a dialog twice | One change. |
| **Undo** of a removed word after the same word was added again | The word is there already, so nothing is brought back. |
| **Replace** twice | One answer. |
| **Save to a file** or **Read from a file** twice | One picker. |

### The clock or the time zone changes

Nothing follows. Only the record times and the name of a saved file use the
clock. The waits of a check use the time since the phone started.

## Permissions

**None.** Grammar asks Android for nothing, and its allow list in the
[APK rules check](../../development/build.md#apk-rules-check) is empty.

1. No network (hard rule 4), no storage, no notifications, no system
   prompt, no permission to see other apps.
2. The manifest removes what libraries add: the two permissions, the eight
   screens, the status provider and the `<queries>` of `core/security`, as
   the Sync app does, and `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION` and the
   receiver of `androidx.profileinstaller`, as Water does. Android's own
   backup and device transfer are off.
3. Exported: `GrammarActivity`, with the launcher's intent filter only, and
   `CheckTextActivity`, with two: `PROCESS_TEXT` and `SEND`, both for
   `text/plain`. Neither has a permission. What they take is a text, with
   the limits of [A text from another app](#a-text-from-another-app).
4. Not exported: the service of the
   [sealed process](../../architecture/grammar-engine.md#the-sealed-process).
5. Grammar is no data app in the sense of the
   [handover](../../adr/0041-the-handover-between-apps.md) and of
   [sync](../../architecture/sync-protocol.md): it has no keys to hand over
   or to get, and the other apps do not list it.

## TalkBack

As in Water, and:

1. When a check ends and the number of findings changed: "7 findings" or
   "Nothing found" is announced, once.
2. The card is one group. Its first line reads "Spelling, 2 of 7". Then
   come the marked words, the message, and each suggestion as "Change to a
   lot" or "Remove the words". **Previous** and **Next** say which finding
   they show.
3. A suggestion that differs only in a sign is read with the name of the
   sign, such as "Change to comma".
4. After a suggestion was taken, the focus stays in the card, on the next
   finding.
5. The text field offers "Next finding" and "Previous finding" as actions,
   which show the finding in the card. The marks in the text are not read
   by themselves.
6. A word in the list reads "Shkriuss", with the action "Remove".
7. The lines under the text, the errors and the snackbars are announced.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/design` | Two looks for a range of `ShkTextEditor`: an underline in the error colour and one in the accent colour, and a background. More than one action of the editor for TalkBack. An icon for each new action. |
| `core/security` | The words for a damaged file can leave out backup, sync and reminders. Grammar uses only this part of the module, and not the shared gate `DataAppGate`, which has the lock. The rest of the module, and the keys behind it, are cut from the app when it is built, and a check looks for that. |
| `core/data` | The check that a picked address belongs to another app moves here from `core/backup`, which Grammar does not use. |
| `android/settings.gradle.kts` | The include lines of Grammar's two modules, with the owner's sentence |
| The APK rules check | Grammar's own rules for its library ([The checks of the APK](../../architecture/grammar-engine.md#the-checks-of-the-apk)), with the owner's sentence. Its list of permissions is empty. |

What the build of the engine adds outside the Gradle project is in
[Owner-only files](../../architecture/grammar-engine.md#owner-only-files).
Samples in the Catalog, tests and screenshots, as for every component. For
the apps that are there, nothing changes.

## What the tests must cover

The engine's tests are on [its page](../../architecture/grammar-engine.md#tests).
The tests of `feature/grammar` use a stand-in for the engine.

1. No text in the saved state of any screen, in the database or in any file
   of the app, after typing, turning the phone, a check and a failed check.
2. The places of findings in a text with characters of two UTF-16 units,
   joined signs and a line break of another system.
3. An answer for an older text is dropped, in many random orders of typing
   and answering. Marks move with a change and never cover other words than
   before.
4. Every rule of [The answer](../../architecture/grammar-engine.md#the-answer),
   each with an answer that breaks it.
5. **Replace** shows in the one case of
   [A text from another app](#a-text-from-another-app), point 5, and not
   when one of the three things is missing. No answer goes out without a
   tap.
6. An intent with no text, a text of another kind, one that is too long, a
   share with a file, and one whose extras cannot be read.
7. The rule for a word, a file with every kind of bad line, one at each
   limit, and one that is not UTF-8. An own word in a text in every case of
   letters, with 's, in quotation marks, with a typographic apostrophe,
   with a digit first, and with its accent as a sign of its own. After **Add
   to own words** for each of these, the word is not marked any more, also
   without its 's.
8. A stop between each two writes, each write that fails, and each press
   that comes twice.
9. The merged manifest: no permission, the two exported screens, the sealed
   service, `autoRemoveFromRecents` on `CheckTextActivity`, and none of the
   parts of `core/security`.

## Out of scope for version 1

- Other languages, Georgian too. Harper knows only English.
- A spell checker of the phone that marks mistakes while you type in other
  apps, a keyboard, an accessibility service. Each would see far more than
  the text you choose.
- **Check grammar** inside Notes and the other apps of the suite. Today
  they show no entry of another app when text is selected. It needs a
  change to each app. Also, the version of Compose they use hands a text
  over but takes none back, so **Copy** would be the way.
- Rewriting, translating, tone, and anything that needs a language model
  that writes text.
- An encrypted backup, sync, the recovery key, the app lock.
- A list of texts, a history, opening and saving text files.
- Turning single rules on and off, own rules, synonyms, the meaning of a
  word.
- Formatted text and Markdown. Signs of formatting are read as text.
- Ignoring a finding for good, but for an own word.
- "Correct all".
- Widgets, a tile, Wear OS, Georgian words of the screens.

## Decided by the owner

Before this page: Grammar uses Harper, runs on the phone, is the only app
with native code, and is built last
([ADR 0011](../../adr/0011-no-native-code-grammar-exception.md)). Then five
answers, given knowing that Harper checks only English:

1. **Grammar sees only what you hand to it.** It is not the phone's spell
   checker.
2. **It keeps no text.** The text is only in memory and gone when Grammar
   closes. The owner accepted that Android can also close Grammar by itself
   while another app is in front.
3. **It gets no recovery key.** So it has no encrypted backup and no app
   lock. It stores settings and own words only, and the words can be saved
   to a plain text file. The owner accepted that whoever holds the unlocked
   phone can open Grammar and see the words.
4. **Harper is taken as it is published**, at one fixed version, with every
   package pinned by its checksum and listed, and all of it built from
   source. The owner accepted its very small trained model, which finds
   groups of words and writes no text.
5. **The owner tries Grammar on the Pixel 9 Pro before its first release**,
   for about five minutes, with a short list
   ([The owner's try](../../architecture/grammar-engine.md#the-owners-try)).

The plan that came with these questions, and that the owner agreed to, also
had: one page with the text, the mistakes marked and suggestions taken or
ignored one by one; the own words and Settings; the five kinds of English;
the sealed process; no network and no log of a text; **Copy** always and
**Replace** where the other app allows it; a release that builds the engine
twice and compares; and what is left out.

## Assumptions

Choices this page made without a decision by the owner on that point.

1. Limits: 20,000 characters for a text, 2,000 own words of 50 characters,
   100 characters for a run with no space, 1,000 findings, five
   suggestions, 20 seconds.
2. A text is checked by itself after a short pause. There is no button for
   it.
3. One finding at a time in a card, not a list of all.
4. Four kinds in place of the engine's 21, and one switch, for style.
5. **Check grammar** is also in the list for sharing text.
6. A corrected text that you neither copied nor replaced is asked about
   before a text from another app closes. On Check nothing is asked, since
   the text stays.
7. The picture in the list of recent apps is always empty, as there is no
   app lock to choose it with.
8. The own words and the settings are records, as in every app, though
   nothing backs them up or syncs them. If the owner ever wants that, the
   data is ready for it.
9. The settings are not in the file with words.
10. Copying does not mark the text as sensitive for Android's preview.
11. New Zealand starts with Australian English, and Ireland with British.
12. The words of every screen, dialog and snackbar.

## Open

1. **Speed and memory on a phone.** Not measured. On a computer, the engine
   needs about half a second to start, about 200 MB of memory and under a
   second for 20,000 characters. The Pixel 6a is slower, and memory tagging
   costs time. If a check of a long text takes more than a few seconds
   there, the limit of a text goes down.
2. **Texts that the engine is slow with.** On a computer, 20,000 brackets
   or emoji take it about nine seconds. Many different words that it does
   not know take about as long, 3 to 4 ms for each, so a text in another
   language with Latin letters takes up to a few seconds. On a phone such a
   text can end at the 20 seconds. The build measures these on the Pixel 6a
   too.
3. **Which apps take a corrected text back.** Android's classic text fields
   do. Apps made with Compose, as read in the source of version 1.12.1, do
   not wait for an answer, so there is only **Copy**. Each browser decides
   for itself.
4. **How good Harper's findings are.** It marks some things that are right
   and misses some that are wrong. The build tries it on real texts and
   says what it found.
