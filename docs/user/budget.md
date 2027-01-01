# Budget

Budget keeps what you spend and what you receive, each in a category
and in its own currency, and shows each month against the limits you
plan. Everything stays on your phone, with no account and no network.
Budget never converts one currency into another. If you turn on sync,
the Sync app carries your budget, locked with your recovery key, to
your own server and your other phones.

## Install it

1. Install it with Obtainium, as [Install with Obtainium](install.md)
   says. In **Filter release titles by regular expression**, type
   `^budget-v`.
2. Check it with AppVerifier, as [Verify with AppVerifier](verify.md)
   says. Its package name is `app.shkriuss.budget`.

Budget needs Android 15 or newer.

## The first start

1. Open Budget. It opens on **Month**, which says, for example,
   "Nothing in December 2026. Tap Add an entry to start." There is no
   setup and no welcome screen, and Budget makes no categories for you.
2. Tap **Add an entry** to write down your first amount.

New entries start in the currency of your phone's region, or in US
dollars if Budget does not know it. To change it, see
[Settings](#settings).

Budget asks for your recovery key only when something needs it: a
backup, a restore, the app lock or sync
([Your recovery key](recovery-key.md)).

Budget has three places, in a bar along the bottom of the screen:
**Month**, **Entries** and **Settings**. On a tablet, or a phone on its
side, the bar is a rail along the side. **Back** from Entries or
Settings goes to Month. Back from an open category goes to Month.

## The month

Month and Entries show the same month. The top bar names it, such as
"December 2026".

1. Tap **Previous month** or **Next month** in the top bar to move.
   Month and Entries move together.
2. While another month shows, tap **This month** under the top bar to
   come back.
3. Budget keeps the months from January 1970 to December 2100. At
   either end, the button that would go further is off.

When a new month begins while Budget shows this month, it moves to the
new month by itself. A month you chose stays.

## Month

**Month** shows the month in three parts.

1. **A card for each currency** you used that month: "Spent 1,240.50
   GEL" and "Income 3,000.00 GEL", or "Nothing spent" and "Nothing
   received". The currency of new entries comes first.
2. **Spending**: your spending categories, by name, then **No
   category** if it has spending that month. Under each name:
   - with a limit, the spending against it, "320.50 of 500.00 GEL ·
     179.50 left", or "540.50 of 500.00 GEL · 40.50 over", and a bar,
     full when over;
   - without one, what it spent in each currency, "85.00 GEL · 12.00
     USD", or "Nothing spent";
   - spending in another currency than the limit's after it: "· Also
     40.00 USD".
3. **Income**: your income categories, then **No category** if it has
   income. Under each name, what it received in each currency, or
   "Nothing received".

A part with no row is left out, heading and all. **No category** holds
the entries that are in no category.

Tap a row to open the category. On a narrow screen it opens in place of
Month. On a wide screen, such as a tablet held sideways, it opens beside
Month.

The menu at the top of Month has **New category**.

## A category

An open category shows the same line and bar as its row on Month, and
its entries of the month, the latest day first. A row has the date,
such as "Wed 16 Dec", the note under it and the amount at the end.

A spending category also has the row **Limit**
([Limits](#limits)).

The menu at the top, **More options**, has **Rename** and **Delete
category**. **No category** has no menu.

**Add an entry** in a category makes an entry of the category's kind,
in that category.

## Entries

**Entries** shows every entry of the month, the latest day first, under
a heading for each day, such as "Wednesday 16 December". The year shows
when it is not this year. Within a day, the entry you added last comes
first.

A row has the category, or "No category", the note under it, and the
amount at the end. Spending shows as "12.50 GEL". Income shows with a
plus: "+3,000.00 GEL".

Tap a row to change the entry.

## Add an entry

1. Tap **Add an entry**. The form **New entry** slides up, with the
   keyboard on **Amount**.
2. Choose **Spending** or **Income**.
3. Type the amount, such as "12.50". Type no thousands separator.
4. **Currency** shows the currency, such as "Georgian lari (GEL)". Tap
   it to choose another ([Currencies](#currencies)).
5. **Category**: tap it to choose a category of the entry's kind, or
   **No category**. **New category** there makes one and chooses it.
6. **Date**: tap it to choose another day. A new entry is dated today
   in this month, or on the 1st of the month that shows.
7. **Note**: what it was, if you want, such as "Lunch".
8. Tap **Save**. A message says "Entry added".

Good to know:

- An amount is digits with at most one decimal mark: the one your
  phone uses. A full stop or a comma also works when your phone does
  not use it between thousands. After the mark, type at most as many
  digits as the currency has: 2 for GEL, none for JPY, 3 for KWD.
  "12.5" is 12.50.
- The form says what is wrong under the field: "Enter an amount.",
  "Enter the amount in digits, such as 12.50.", "Enter an amount above
  zero.", "GEL has 2 decimal places.", "JPY has no decimal places." or
  "An amount is at most 9,999,999,999.99 GEL."
- A note has at most 100 characters: "A note has at most 100
  characters."
- Choosing the other kind sets the category to **No category**, since
  a category is for spending or for income, never both.
- The date can be from 1 January 1970 to 31 December 2100.
- Budget keeps up to 100,000 entries: "Budget keeps 100,000 entries.
  Delete some to add more."
- Budget asks your keyboard not to learn what you type in an amount, a
  note, a name or a search. The keyboard still suggests words.
- If a save fails, the form stays open with what you typed, and says
  "Could not save the entry. Try again."

## Change or delete an entry

1. Tap an entry on Entries or in a category. The form **Edit entry**
   opens.
2. Change it, and tap **Save**. **Save** writes only what you changed.
3. Or tap **Delete**. A message says "Entry deleted". Tap **Undo** to
   bring it back.
4. Or tap **Add again**, while you have changed nothing, to make a new
   entry like it, dated today. Nothing is saved until you tap **Save**
   in the new form.
5. **Cancel** closes the form and changes nothing. **Back**, a swipe down
   or a tap outside the form does the same, also for a new entry. From
   its next version on, Budget then asks "Discard your changes?" first if
   you changed something, or if the form says that it could not be saved.
   Tap **Keep editing** to go back to the form, or **Discard**.

## Categories

A category is for spending or for income. That never changes.

1. To make one, open the menu on Month and tap **New category**. Type a
   **Name**, choose **Spending** or **Income**, and tap **Save**. From
   the form, **New category** makes one of the entry's kind.
2. To rename one, open it, open **More options** and tap **Rename**.
3. To delete one, open it, open **More options** and tap **Delete
   category**. Budget asks, for example, "Delete the category Food?",
   and says "Its 23 entries stay, under No category." or "It has no
   entries." Tap **Delete**. The category and all its limits go. Its
   entries stay, under **No category**. A message says "Category
   deleted". Tap **Undo** to bring the category and its limits back,
   with its entries in it again.

Good to know:

- A name has 1 to 40 characters: "Enter a name." or "A name has at
  most 40 characters." Two categories may have the same name.
- Budget keeps up to 100 categories: "Budget keeps 100 categories.
  Delete one to add another."
- If a save fails, the dialog says "Could not save the category. Try
  again."

## Limits

A limit is the most you plan to spend in one spending category in a
month, in one currency.

1. Open a spending category, in this month or a later one.
2. Tap **Limit**. The dialog "Limit for Food" opens.
3. Type the **Amount**, and choose its **Currency**.
4. Tap **Save**. The limit counts from the month that shows, and for
   every month after it, until a later limit.
5. To stop it, tap **No limit** in the same dialog.

Good to know:

- "The limit counts from December 2026. Earlier months keep theirs." A
  change never changes a past month.
- In a past month, the row says "Past months keep their limit." and
  opens nothing.
- If the month ends while the dialog is open, as after midnight on the
  1st, **Save** changes nothing, and a message says "December 2026 has
  ended. Nothing was changed."
- Only spending in the limit's currency counts against it. Spending in
  other currencies shows after it, as "Also".
- If a save fails, the dialog says "Could not save the limit. Try
  again."

## Currencies

Each entry and each limit has its own currency. Budget adds up each
currency on its own, and never converts one into another. It has no
exchange rates and no network.

The **Currency** dialog has a **Search currencies** field. Under **In
use** are the currency of new entries and every currency of your
entries and limits. Under **All currencies** are all the currencies
Budget knows, each with its code, such as "Georgian lari (GEL)". The
search finds a code or a name. With none, it says "No currency
matches."

Budget knows the currencies of the ISO 4217 list, with the decimal
places that list gives them. Amounts show with the code after the
number, never a symbol, so that "$" never means two currencies.

## Settings

**Money**: **Currency**, the currency that new entries and limits start
in. Tap it to choose another. Entries you already made keep theirs. If
the choice cannot be saved, a message says "Could not save the
currency. Try again."

**Backup**: **Make a backup** and **Restore a backup**
([Back up and restore](#back-up-and-restore)).

**Sync**: **Sync with your server**, and **Open Sync**
([Sync](#sync)).

**Security**: **Recovery key** and **App lock**
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

**About**: the version, and **Licences**, which lists everything made by
others that is inside Budget, with its licence.

## Undo, and deleting for good

When the **Undo** of a deleted entry or category ends, Budget deletes
it for good: it clears the amount, the currency, the date, the note and
the name. What is left is a marker that something was deleted, with no
content. The **Undo** ends when its message goes: its time runs out,
another message comes, you switch place, or Budget leaves the screen.

If a delete cannot be written, for example because the phone is full,
Budget says "Could not change your budget. Try again." and nothing is
deleted. If an **Undo** cannot be written, Budget says the same and
keeps **Undo** in that message: tap it again. Nothing is deleted for
good until that message goes. If you switch place or leave Budget
before the failed **Undo** has ended, the message has no **Undo**, and
what you deleted stays deleted.

If Budget stops before it deletes for good, it does so at its next
start.

## Back up and restore

A backup is one file that holds your categories, entries and limits,
and the currency of new entries if you changed it. You choose where it
goes. How backups work for every app is in
[Back up and restore](backup.md).

Make a backup:

1. In **Settings**, tap **Make a backup**.
2. The first time, Budget asks you to set up your recovery key. If
   Water, or another app of the suite, keeps your recovery key on this
   phone, tap **Get the keys from Water**. You type no words
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
   If it has your key but does not keep it, tap **I already have one**
   and enter the same 24 words. Otherwise tap **Create a recovery key**.
3. Android's file picker opens, with a name such as
   `budget-2026-12-16.shkbackup`. Pick a place and tap **Save**.
4. Budget first deletes for good what is still deleted, so that no
   backup holds it. Then it writes the file, reads it again and checks
   it. It says "Backup written" and how many entries the backup holds.

If Budget could not first delete for good what you deleted, it makes no
backup and says "Budget could not finish deleting some entries or
categories first. Try again."

Restore a backup:

1. In **Settings**, tap **Restore a backup**, and pick the file.
2. Budget checks the whole file first. It asks "Restore this backup?",
   with when it was made and how many entries it holds.
3. Tap **Restore**, or **Cancel** to change nothing.

For every category, entry and limit, the newest edit stays. A restore
cannot undo a deletion or an edit you made after the backup. Only an
edit that this phone never had, made on a phone whose clock was ahead,
can win over it
([What a restore does](backup.md#what-a-restore-does)). Month, Entries
and an open category show what the restore brought at once.

Restore on a new phone:

1. Install Budget, open **Settings** and tap **Restore a backup**.
   Budget says "Enter your recovery key first".
2. Tap **Enter the words**, and type your 24 words. The file picker then
   opens by itself.
3. Pick the file, and tap **Restore** at the question. Your budget is
   back.
4. Look at **Currency** in **Settings**. If you never changed it on the
   old phone, new entries now start in the currency of the new phone's
   region. The entries and limits you restored keep theirs.

In Budget's backup: every category, with its name and kind, every
entry, with its kind, amount, currency, category, date and note, every
limit, with its category, its first month, its amount and currency, and
the currency of new entries, once you changed it in **Settings** from
the one Budget started with. Deleted ones are in it only as markers,
with no content. Not in it: the app lock and its settings, and your
recovery key.

## Sync

Sync keeps Budget the same on your phones, through a sync server of
your own and the Sync app of shkriuss.app. It works as
[in Water](water.md#sync).

1. Set up your recovery key in Budget
   ([Your recovery key](recovery-key.md)). If a phone of yours syncs
   already, enter its 24 words. Sync can join only once Budget has the
   key.
2. Install the Sync app, open it and join your server
   ([Sync](sync.md#before-you-start)).
3. In Budget, open **Settings** and turn on **Sync with your server**.
   If Budget has no recovery key yet, it asks you to create one or to
   enter your 24 words first. Every phone that syncs needs the same 24
   words.
4. Do the same on your other phones.

- Your categories, entries and limits sync, and the currency of new
  entries once you change it. Budget locks each one with your recovery
  key before the Sync app takes it. The server never sees an amount, a
  currency, a date, a name or a note. It can see how long each name and
  note is, and when something changes, as
  [Privacy](privacy.md#sync-and-your-server) says. Every amount takes
  the same room, so its size tells nothing.
- A deleted entry or category goes to your other phones only once its
  **Undo** has ended, already cleared. So the deletion holds no amount,
  name or note. Until then, the line under the switch can say "Has
  changes to send."
- If you change one entry, category or limit on two phones at the same
  time, the later change counts, for the whole of it. The other one is
  lost.
- The currency of new entries: the phone with the newest change sets it
  on every phone. Until you change it on one of them, each phone starts
  new entries in the currency of its own region.
- If another phone changes an entry while its form is open here,
  **Save** writes only what you changed here. The amount with its
  currency counts as one change, the kind with its category as one,
  and the date and the note each on their own. So **Save** never brings
  back what the other phone changed in another of them.
- If another phone deletes the entry whose form is open here, the form
  closes. What you typed is lost. **Rename** and the limit dialog close
  the same way when another phone deletes their category.
- An entry can come before its category. It shows under **No
  category** until the category comes, then goes back to it. A limit
  whose category has not come shows nowhere. If you delete a category
  on one phone while you add an entry to it on another, that entry
  stays under **No category** on every phone.
- If another phone set or changed a limit of a category before you
  deleted the category here, and had not sent it yet, the limit shows
  nowhere when it comes, and goes too the next time Budget starts. If it
  did so after your deletion, before it saw it, that newer change stays,
  but the limit shows nowhere ([Your data](#your-data)).
- If another phone renamed a category after you deleted it here, before
  it saw the deletion, the category comes back, without the limits you
  deleted with it. A limit that another phone set before your deletion,
  and sent later, comes back with it if it reaches your phones together
  with the new name. If it comes in an earlier sync, it can be gone by
  then, because Sync starts Budget too. All your phones end the same
  either way.
- Sync can bring more than 100 categories or 100,000 entries. Budget
  keeps them all, and makes no new one until you delete some.
- A later version of Budget can know a currency that an older one does
  not. Its records then carry a newer data version, so a phone with
  the older Budget takes nothing from that phone and sends nothing of
  its own. Its line says "Another phone has a newer Budget. Update
  Budget." Update Budget on every phone.
- The line under the switch, **Open Sync**, turning sync off, and a
  recovery key that is not your server's work as
  [in Water](water.md#sync), with "Budget" for "Water".
- Budget itself still has no network permission. The Sync app moves
  what syncs.

## The recovery key and the app lock

- **Recovery key** opens the security screen. Create your 24 words
  there, enter them, get the keys from another app that keeps them, or
  see them again
  ([Your recovery key](recovery-key.md)). If another app of the suite
  already has your recovery key, tap **I have a recovery key** there and
  enter the same words. Use the same words in every app
  ([One key for every app](recovery-key.md#one-key-for-every-app)).
- **App lock** makes Budget ask for your fingerprint, or your phone's
  PIN, pattern or password, before it shows anything
  ([The app lock](app-lock.md)). It needs the recovery key. Budget
  shows no notifications, so its app lock screen has no choice about
  them.
- A fault of the phone's storage can damage the small files that hold
  Budget's keys, or take them away. Your budget needs none of these keys.
  But a backup does, and says "Budget cannot use its keys now". Then tap
  **Recovery key**: the screen says what is wrong, and has a button for
  your 24 words, which bring the keys back
  ([If a key file is damaged or missing](recovery-key.md#if-a-key-file-is-damaged-or-missing)).

## If the file with your budget is damaged

In Budget 1.0.0, Android deletes a damaged file, and Budget starts empty
without a word. Then only a backup, or your server if you sync, has your
budget. If you still have that version, make a backup now, then update
Budget ([Back up and restore](#back-up-and-restore)).

Budget keeps your budget in one file on the phone. A fault of the phone's
storage can damage it. Budget then shows "The file with your budget is
damaged" in place of its screens. The file is still on the phone, and
nothing was deleted. Until you choose, you cannot use Budget.

1. Tap **Try again**. Budget checks the file once more. If the fault
   passed, Budget opens as usual.
2. If the same screen comes back, restart the phone, open Budget, and
   tap **Try again** once more.
3. If that does not help, tap **Start empty**, and **Start empty** again
   in the question. Budget closes, opens again, and is empty. The
   damaged file is put aside. It is not deleted.
4. In Budget, open **Settings**. Tap **Restore a backup** to bring back
   your latest backup ([Back up and restore](#back-up-and-restore)). Or
   turn sync on again: it is off after this ([Sync](#sync)). What is in
   neither is only in the damaged file.
5. When you have your budget back, delete the damaged file: in
   **Settings**, under **Damaged file**, tap **Delete the damaged
   file**. It holds the budget you had until that day. You cannot undo
   this.

If Budget does not open again by itself after step 3, open it yourself.
With the app lock on, you unlock Budget once more.

A fault can also leave that file empty, or take it away. A second file
often holds your latest changes. Budget moves them into the first file
at each start, before each backup, and each time it clears what you
deleted. If changes are still in the second file, Budget shows "The file
with your budget is empty or gone", and the steps are the same. Budget
deletes nothing. But it cannot open the second file alone. If that one
is empty or gone too, for example because you changed nothing since
then, Budget shows the same screen, and says "Nothing of it is left on
this phone." **Start empty** then leaves nothing to delete in Settings.

Budget knows that it had the file from a small mark in its own storage.
If a fault takes that mark away too, Budget cannot tell this from its
first start, and starts empty. Budget 1.0.0 makes no such mark. Later
versions make it at their first start, so they do not notice a file that
was lost before that.

## TalkBack

- Amounts are read with the currency's full name, such as "1,240.50
  Georgian laris". When Android has no name for a currency, its code is
  read.
- Each card of Month is one item: "Georgian lari, spent 1,240.50
  Georgian laris, received 3,000.00 Georgian laris".
- Each category row is one item, such as "Food, spent 320.50 of 500.00
  Georgian laris, 179.50 left", or "…, 40.50 over the limit". The bar
  is not a second item.
- Each entry row is one item, such as "Food, Lunch, spent 12.50
  Georgian laris". Income reads "received". Its action is "Edit".
- **Spending**, **Income**, **In use**, **All currencies** and the day
  headings of Entries are headings, so you can jump between them. So
  are the section headers of Settings.
- After **Previous month**, **Next month** or **This month**, TalkBack
  says the new month, such as "January 2027".
- The amount field reads the currency's name after the amount, not its
  code.
- "Over" is a word, never a colour alone. Income has a plus and the
  word "received".
- Errors under a field, the line of a failed save and the messages are
  read out, the messages with **Undo** where they have one.

## Permissions

Budget asks Android for two permissions, and no other:

| Permission | What it is for | Who decides |
|---|---|---|
| Use biometric hardware | To show Android's own prompt for the app lock and your recovery key | Android, at install |
| Hide other apps' windows | To hide other apps' windows over the recovery key screens and the lock screen | Android, at install |

Budget has no network permission and no storage permission, and shows
no notifications. It reaches only the one file you pick. The details
are in
[permissions.md](../security/permissions.md#budget-appshkriussbudget).

## Your data

Everything Budget stores stays on your phone, in Budget's own storage,
unless you turn on [sync](#sync). It sends nothing over the network
itself, has no account and tracks nothing. What it stores, file by
file, and what can leave the phone, is in the
[data inventory](../security/data-inventory.md#budget-appshkriussbudget).

A deleted entry, or a deleted category with its limits, is deleted for
good when its **Undo** ends: its content is cleared. In rare cases an old
copy of a few words can stay in Budget's own storage
([Privacy](privacy.md#what-each-app-stores)). A backup you made before
that still holds it. Delete such a backup where you put it. A limit of a
deleted category that comes, through sync or a restore, with the time of
the category's deletion, or a later one, is not removed. That happens
when another phone set or changed it before it knew of the deletion. An
older one goes the next time Budget starts. The one that stays shows
nowhere, but stays stored, syncs and goes into later backups, and
its currency stays under **In use**, until a later version of its
category comes and brings both back.

To delete everything: in Android's Settings, open **Apps**, then
**Budget**, **Storage**, and tap **Clear storage**. That also deletes
Budget's keys. A backup then opens only with your 24 words, or after
another app that keeps your recovery key on this phone gives Budget its
keys
([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

With sync on, your categories, entries and limits also stay on your
server and on your other phones. An entry deleted on another phone is
cleared there when its **Undo** ends, on the server once that phone has
synced again, and on each of your other phones at its next sync after
that; a mark that it was deleted stays.

To delete them everywhere, you delete the whole server. It holds what
every app syncs, not only Budget, and there is no way to delete only
Budget's items from it. So these steps also delete the server's copy of
your drinks, reminders, tasks, notes, files, meals and photos, and stop
sync for every app. Your apps keep what is on your phones. Before you
start, check that each other app's items are on a phone you keep, or in
a backup, and that no file in Notes and no photo in Meals says "Not on
this phone".

1. Close the server from the Sync app.
2. In your Cloudflare account, delete the server's Worker, its
   database and its bucket ([Privacy](privacy.md#sync-and-your-server), point 6).
3. On each phone, clear Budget's storage as above.
4. Delete the backup files you made, where you put them.

## Known problems

Version 1.1.2 has these known problems and limits.

Not known yet:

1. Whether Android has a name for every currency in every language.
   Where it has none, Budget shows and reads the code.
2. Whether TalkBack goes back to the item that opened a sheet or a
   dialog, when it closes. Budget does nothing of its own for it.

Limits of money:

3. Budget never converts. A month with spending in two currencies has
   no total in one currency.
4. A new currency comes only with a new version of Budget. While your
   phones have different versions, the older one does not sync with the
   newer one ([Sync](#sync)).

Limits of the app lock:

5. If you choose a time in **Lock the app** and turn the screen off
   from another app, Budget may stay unlocked until that time has
   passed ([The app lock](app-lock.md#when-the-app-locks)).
6. The app lock hides your budget. It does not encrypt it. Android's
   own encryption protects it, with your screen lock.

Limits of backups:

7. A restore keeps the newest edit of each category, entry and limit.
   It cannot bring back exactly how Budget was on the day of the
   backup.
8. Some storage apps do not let Budget read a file again right away, or
   hand back an older copy. Budget then says "Backup written, not
   checked". Check such a file with **Restore a backup**, and tap
   **Cancel** at the question.
9. A backup made before you deleted an entry or a category still holds
   it.

Limits of deleting:

10. What a deletion clears can stay in blocks the phone's storage
    keeps, under Android's encryption, out of reach of apps.

Other:

11. A keyboard can ignore the request not to learn what you type.
12. When the phone's storage is completely full, a save or a delete can
    fail. What was saved before stays. Free some room on the phone.
13. If you swipe the form away while it saves, and open another form
    before that save fails, Budget does not say that the first save
    failed.
14. Never type your real recovery words into a preview build of a pull
    request. Use test words.
15. No accessibility checks run on an emulator for Budget. A TalkBack
    pass on a phone stands in for them.
16. Two dialogs have no screenshot test, because a test cannot reach
    them: "No backup was made" and the answer "No keys" of a restore.
    Their words were not checked at a large font size.
17. TalkBack reads the code of a currency, not its name, in the words
    under the amount field, such as "GEL has 2 decimal places."
18. If you change the phone's language or number format while a form
    holds an amount, Budget may not take that amount. Type it again.
19. If you paste a text in which another app cut an emoji in half, the
    character after the half can change when Budget saves the text. If
    more emoji follow the half directly, they all change, and so does the
    character after them. From its next version on, Budget puts a "?" in
    the place of the half, and everything else stays.

Not in version 1.1.2:

- Accounts, balances and transfers between accounts.
- Repeating entries and reminders.
- Exchange rates, conversion, and a total in one currency.
- A limit for all spending, a limit for income, limits that carry over,
  and a month that starts on another day than the 1st.
- Charts, trends, reports over more than one month, and search.
- An entry split over several categories, payees, tags, a time of day,
  receipts and photos.
- Currencies of your own, crypto-currencies and prices of assets.
- Changing a category's kind, archived categories, and an order you
  choose by hand.
- Export or import of files such as CSV, and import from a bank.
- Widgets, tiles, shortcuts, a watch app, and other languages than
  English.
