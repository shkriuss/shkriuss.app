# Budget changelog

Budget (`app.shkriuss.budget`) keeps what you spend and what you
receive, each in a category and in its own currency, and shows each
month against the limits you plan. Its specification is
[docs/apps/budget/spec.md](../../../docs/apps/budget/spec.md).

## Unreleased

- If a tool gave the phone a language or a calendar that Android's
  settings do not offer, such as Toki Pona or the Chinese calendar,
  Budget closed each time you opened it. Now it stays open.
- If you tapped **Save** or **Cancel** twice quickly in the form of an
  entry, Budget could stop answering your taps until you turned the
  phone or closed Budget. Nothing was lost. Now the form always
  closes.
- The same could happen, very rarely, if you swiped the form away while
  Budget was saving, and the phone refused the save in that very moment,
  as when its storage is full. Now the form comes back and says so.
- It could also happen, very rarely, if the keyboard closed just as you
  swiped the form away. Now the form comes back up, and you can swipe it
  away again.
- If the phone's storage fails and Budget cannot read its keys,
  **Settings** still shows **Backup**, **Sync** and **Security**. The
  row **Recovery key** then says "Could not be read now", and a tap on
  it opens the screen that says what to do. Before, the three sections
  were missing, and nothing said why.
- If Android stopped Budget while the date picker or the category list
  of the entry form was open, it opened by itself over the next entry
  you added or opened. Now it goes with its form. Nothing was saved
  without your **Save**.
- If Budget is closed before a backup or a restore is done, for example
  because you swipe it away, it says so when you open it again. Before,
  nothing said so.
- If a note or a category name that you pasted started with an invisible
  character and a space, every backup said "This backup cannot be used"
  until you found it and typed it again. Budget now keeps such a text as
  you pasted it, mends the ones it stored before when it starts, and
  restores the backups that hold one. One that was left empty and needs
  a name is then called "?".
- If another app cut an emoji in half, and you paste that text, Budget puts
  a "?" in the place of the half. Before, the character after it could
  change.
- If you opened an entry on a phone right after you deleted something,
  the form covered the message with **Undo** until it was gone. Now the
  message shows under the form, and covers none of its buttons.
- If you changed something in the form of an entry and then closed it with
  **Back**, a swipe down or a tap outside it, the change was gone without
  a question. That also happened, rarely, if the phone could not save it
  in that moment. Now Budget asks "Discard your changes?", with
  **Discard** and **Keep editing**. **Cancel** still closes the form at
  once.
- If you swiped the form away while it saved, and the save then failed,
  the form came back at its top. On a small screen, or with large text,
  the words "Could not save the entry. Try again." were out of sight. Now
  the form scrolls to them.
- If you tapped **Add an entry** right after you opened Budget, before the
  month showed, nothing happened. Now the form opens as soon as the month
  is read.
- If you turned the phone while you typed the amount of a new entry, or
  opened a category or a limit to change it, the cursor stood before the
  first letter or digit, and you went on typing there. Now it stands
  after the text. The same goes for a field that the **Next** key of the
  keyboard takes you to.

## 1.1.2 (2026-12-29)

Released as `budget-v1.1.2`.

Update Budget on all your phones: each phone clears old copies of deleted
words only from its own storage. The order does not matter. Phones with
this version and with older ones go on syncing with each other, and this
version opens the backups of all older ones.

- A **Delete** no longer gets lost without a word when its screen closes
  while Budget is still writing another change. Only if Android ends
  Budget in that moment does the entry or category stay.
- The amount, the note and the name of what you deleted now leave the
  database file for good once the **Undo** has ended. Before, an old copy
  of a few of them could stay in a part of the file that Budget no longer
  uses. Nobody could see it in Budget, and it was in no backup and never
  synced. The first start after the update clears what older versions
  left. [Privacy](../../../docs/user/privacy.md#what-each-app-stores)
  names the rare cases in which a copy can still stay.
- When another phone set or changed a limit of a category before you
  deleted the category here, Budget now deletes that limit too, the next
  time it starts, also if it came with a restore. Before, it stayed: no
  screen showed it, but its currency stayed under **In use**, and it went
  into every backup and to your other phones. The first start after the
  update deletes such limits that older versions left. If the other phone
  changed the limit after your deletion, that newer change still stays.
- If key files of Budget are missing, for example after a fault of the
  phone's storage, the security screen now always has a button for your
  24 words, and they bring your keys back, also if the files went missing
  before this update. Before, the button was not there if the phone kept
  the recovery key, and Budget could offer to create a new recovery key
  as in a new app. So if **Make a backup** says "No backup was made" each
  time, open **Recovery key** in Settings: Budget 1.1.0 and 1.0.0 could,
  very rarely, delete such a file themselves.
- If a key file of Budget is damaged, your 24 words now repair it also
  when no other key file opens. If the phone cannot read a key file any
  more, the security screen says so, and your 24 words make the file
  again. Before, the right words were refused.
- If key files of Budget went missing, or the phone's screen lock was
  removed while the app lock was on, and you no longer have your 24
  words, Budget can now go on with a new recovery key. The security
  screen then has the button **I do not have those words**, and warns
  first. What you typed stays. Before, a new recovery key mostly needed
  clearing Budget's storage.
- If the phone fails once to open the recovery key that it keeps, or the
  key file of the app lock, Budget now asks you to try again. Only when
  that fails too does it say that the file is damaged. Before, Budget
  said so at once.
- If the phone keeps another recovery key than the one Budget uses, **Show
  the recovery key** now says that these are not the words of this app.
  You can then enter the words of this app, and the phone keeps those.
  Budget no longer gives another app its keys from the other one. This
  can happen only after key files went missing. Before, Budget showed
  those words as its own.
- If Budget locked while its app lock screen was open, that screen now
  asks for the system prompt again when you come back. Before, it stayed
  without a prompt and without its settings until you closed it and opened
  it again.
- If the phone cannot open or make a file of the database, for example
  because it is full, Budget now says that it could not open your
  budget. Before, Budget could close without a message, also at its very
  first start.

## 1.1.1 (2026-12-27)

Released as `budget-v1.1.1`.

- Budget no longer closes by itself as soon as an amount shows, which
  it did on phones in some languages: in English with most euro
  countries as region, such as Germany or Austria, but not Ireland, in
  Turkish, and in Portuguese and Kabuverdianu with Cape Verde as region.
  With an amount in euros, it also happened in English with some other
  regions, such as Switzerland or Sweden. Your entries were kept.
- If the phone has no room left while you set up the recovery key, or
  turn the app lock on or off, Budget now says that it did not work, and
  you can try again. Before, Budget closed.
- If Android cannot delete what a stopped change of a key file left
  behind, Budget now opens all the same, and tries again at each start.
  Before, Budget closed at each start.
- If Android could not read the key files for a moment while Budget
  started, Budget could delete one of them, or the keys of the phone
  that open them. After that, the app lock could be off, a backup could
  fail, or Budget needed your 24 recovery words again. Now Budget leaves
  them as they are.
- If you had tapped **Start empty** and the phone could not read a folder
  for a moment, Budget could open your budget all the same, and put it
  aside at a later start, with what you added since. Now Budget asks again
  first.

## 1.1.0 (2026-12-27)

Released as `budget-v1.1.0`.

- If the file with your budget is damaged, Budget no longer deletes
  it. It says so in place of its screens, with two buttons. **Try
  again** checks the file once more. **Start empty** puts it aside and
  starts with no entries, so that you can restore a backup or turn on
  sync. Settings then has the section **Damaged file**, where you
  delete it once you no longer need it. Before, Android deleted the
  damaged file, and Budget started empty without a word.
- If the file with your budget is empty or gone, but the file with
  your latest changes is still on the phone, Budget says so, with the
  same two buttons, and keeps what is left. Before, Budget started
  empty without a word, and the latest changes were deleted.
- If nothing is left of that file either, Budget now says so too, in
  place of its screens, with the same two buttons. It can tell this
  only after it has opened the file once with this version. Before,
  Budget started empty without a word.
- **Save** with a wrong amount now scrolls to the amount and the words
  under it. Before, on a phone held sideways, both could be out of
  sight, and nothing seemed to happen.
- **Make a backup** over an older backup file now leaves the older
  file as it is when Budget cannot read your budget. Before, Budget
  emptied it first, and you were left with no backup. When a backup
  fails, the message now says to check such a file before you delete
  it.
- After "Could not open your budget.", Month, Entries, an open category,
  the entry form and Settings try again every two seconds, and show what
  they hold as soon as Budget can read its database. What you typed in
  the form stays. If the message stays, close Budget and open it again.
  Before, it stayed until Android stopped Budget, or in an open category
  until another month was shown, also when only one read had failed.
- While Month or Entries says "Could not open your budget.", **Previous
  month**, **Next month** and **This month** stay, and a press of one
  reads the database again at once. Before, they were gone.
- After a read of the database failed once, the entry form, **Rename**
  and the limit dialog still close when what they are open on is
  deleted, for example by sync, and **No limit** still follows the
  limit. Before, one that was open at that read no longer did, until you
  closed it and opened it again.
- When the wipe at start fails, the end of the next **Undo** now always
  tries it again. Before, an **Undo** that ended just after that wipe
  failed could miss it, and the deleted records waited, not yet wiped,
  for a later **Undo** or the next start.
- If Budget cannot save that you turned sync on or off, for example
  because the phone's storage is full, the switch now always goes back
  to what is stored. Before, it could stay where you had put it, also
  while Budget went on syncing.
- While Budget cannot tell whether its app lock is on, because a key
  file is damaged or cannot be read, the security screen now says so.
  Before, it said "The app lock is off.", while Budget locked as if it
  were on.
- While Budget cannot read for a moment whether this phone keeps the
  recovery key, it no longer says that the phone does not keep it. The
  security screen says that it cannot tell, with **Try again**, and
  **Show the words** asks to try again too. Before, both sent you to
  enter the 24 words. Turning on the app lock says that the phone could
  not read the key it keeps. The list of keys then no longer says "No
  keys yet." either.
- If your recovery key is set up, but this phone cannot keep it just
  then, Budget now says exactly that and lets you try again. If the
  phone may keep it already, Budget says that it cannot tell. Before, it
  said that the keys could not be stored, or that Android could not make
  a key, though the words you had written down were valid.
- If a damaged key file must be given up before a recovery key can be
  set up or a stopped setup started over, Budget now says so at once. So
  it does while Android cannot read a key file that the setup needs.
  Before, it said so only after you had written down or typed 24 words.
- If Android cannot read one of Budget's key files just as a backup
  starts to be written, Budget now says "No backup was made". Before, it
  closed.
- If the phone is locked before Budget has checked the backup it just
  wrote, Budget now says "Backup written, not checked". Before, it said
  "This backup cannot be used", also when the backup was good.

## 1.0.0 (2026-12-18)

Released as `budget-v1.0.0`.

The first release of Budget. How to use it:
[Budget](../../../docs/user/budget.md).

- Three places: Month, Entries and Settings. Month shows a card for
  each currency, with what was spent and received, and each category
  with its spending against its monthly limit, as a line and a bar.
  Entries shows the month's entries by day, the latest first.
  **Previous month**, **Next month** and **This month** move both.
- A tap on a category opens it, with its limit and its entries: in
  place on a phone, beside Month on a wide screen, such as a tablet
  held sideways. Its menu has **Rename**
  and **Delete category**.
- **Add an entry** opens the form: spending or income, the amount,
  its currency, a category, the day and a note. On an entry, **Add
  again** opens a new form like it, dated today. A wrong amount says
  why under the field.
- **New category**, the limit of a category from this month on, and the
  currency dialog, with a search and the currencies in use first.
- Settings: the currency that new entries and limits start in,
  **Backup**, **Sync**, **Security**, **About** with the version, and
  **Licences**.
- **Make a backup** writes one encrypted file to the place you pick,
  and then reads it again to check it. **Restore a backup** checks the
  file first, then asks "Restore this backup?" with when it was made
  and how many entries it holds. A backup holds the categories, the
  entries, the monthly limits and the settings, and deleted ones only
  in their wiped form. Before a backup, Budget wipes what is still
  deleted, and makes no backup if it cannot.
- **Recovery key** and **App lock**, as in the other apps. A backup, a
  restore, the app lock or turning on sync asks you to set up the
  recovery key first, if it is not set up yet.
- **Licences** lists the open-source parts that ship in Budget, each
  with its licence.
- TalkBack reads each card, row and entry as one item, with amounts in
  words and the currency's full name, and announces the new month
  after a move. The keyboard is asked not to learn amounts, notes,
  names or searches.
- Categories, entries, monthly limits and the settings currency are
  kept in one database on the phone.
- Money is whole minor units, never floating point: an amount is read
  from what is typed, summed, compared with a limit and shown with
  integer arithmetic only. The table of 155 currencies has the decimal
  places of ISO 4217, not Android's.
- The rules of the specification work as plain code, with tests: the
  limits of every value; the cards, sections and lines of Month, with
  what is left of a limit or how far it is over; the entries by day;
  the shown month that Month and Entries share, which follows the clock
  on the 1st; the limit that counts in a month; the entry form, which
  writes only what changed; and the category, limit and currency
  dialogs.
- Deleting an entry, or a category with its limits, offers **Undo**.
  When the Undo ends, what is still deleted is wiped. At every start
  Budget wipes what a stop left.
- Every screen of Budget is behind the app lock, and a test checks it
  for every screen, from now on.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#budget-appshkriussbudget)).
  No notifications, no network, no storage.
- No other app can reach any part of Budget but its screen, the two
  parts of the handover between apps and the courier provider of sync.
  The handover gives an app of the suite its keys only when you allow
  it in Budget, and the courier provider answers only the Sync app.
- Sync with your own server, through the Sync app, off at first. Turn
  it on under **Sync** in Settings. Categories, entries, monthly limits
  and the settings currency sync, each locked with your recovery key.
  A deleted entry or category goes only once its **Undo** has ended
  and it is wiped, so the deletion holds no amount, name or note.
  While sync is on, each write of Budget, a wipe and a restore ask the
  Sync app to run. The line under the switch says where sync stands,
  and **Open Sync** opens the Sync app.
- The user guide, [budget.md](../../../docs/user/budget.md).
