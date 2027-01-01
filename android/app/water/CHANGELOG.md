# Water changelog

Water (`app.shkriuss.water`) helps you drink enough during the day: log
each drink with one tap, see how close you are to your daily goal, and
get reminders during the hours you choose. Its specification is
[docs/apps/water/spec.md](../../../docs/apps/water/spec.md).

## Unreleased

- If a tool gave the phone a language or a calendar that Android's
  settings do not offer, such as Toki Pona or the Chinese calendar,
  Water could close each time you opened it or its settings. Now it
  stays open.
- If you tapped **Save** or **Cancel** twice quickly in the sheet of a
  drink, Water could stop answering your taps until you turned the
  phone or closed Water. Nothing was lost. Now the sheet always
  closes.
- The same could happen, very rarely, if the phone refused a save just
  as the sheet had slid away, as when its storage is full. Now the sheet
  comes back and says so.
- It could also happen, very rarely, if the keyboard closed just as you
  swiped the sheet away. Now the sheet comes back up, and you can swipe
  it away again.
- If the phone's storage fails and Water cannot read its keys,
  **Settings** still shows **Backup**, **Sync** and **Security**. The
  row **Recovery key** then says "Could not be read now", and a tap on
  it opens the screen that says what to do. Before, the three sections
  were missing, and nothing said why.
- If Android stopped Water while the time picker of a drink was open, it
  opened by itself over the next **Add a drink** or **Edit drink**. It
  still showed the time you had typed before. Now it goes with its
  sheet. Nothing was saved without your **Save**.
- If you opened the sheet of a drink right after you added or deleted
  another, the sheet covered the message with **Undo** until it was gone.
  Now the message shows under the sheet, and covers none of its buttons.
- If a save failed in the sheet of a drink on a small screen with large
  text, the words "Could not save the drink. Try again." could be out of
  sight. Now the sheet scrolls to them.
- If you tapped a reminder while Water wrote a backup, the backup could
  stop half way, and nothing said so. An older backup that you saved
  over was then lost. Now Water finishes the backup and shows how it
  ended, and the same for a restore.
- If Water is closed before a backup or a restore is done, for example
  because you swipe it away, it says so when you open it again.
- If the **Next** key of the keyboard took you to a field with a number
  in it, such as the minute of a time, the cursor stood before the
  number. Now it stands after it.

## 1.1.1 (2026-12-30)

Released as `water-v1.1.1`.

Answer the reminder on your screen before you update. Android takes an
app's notifications off the screen when the app is updated. The next
reminder then comes at its time
([After an update of an app](../../../docs/user/reminders.md#after-an-update-of-an-app)).

Update Water on all your phones. The order does not matter: phones with
this version and with 1.1.0 go on syncing with each other. This version
opens the same backups as 1.1.0, also those of older versions.

- If Android stops Water right after a reminder, while the phone's storage
  is full and Water cannot read its data, the next reminder now comes at
  its time. Before, it could come late.
- If Android could not read the key files for a moment while Water
  started, Water could delete one of them, or the keys of the phone that
  open them. After that, the app lock could be off, a backup could fail,
  or Water asked for your 24 recovery words again. Now Water leaves them
  as they are.
- If key files of Water are missing, for example after a fault of the
  phone's storage, the security screen now always has a button for your
  24 words, and they bring your keys back, also if the files went missing
  before this update. Before, the button was not there if the phone kept
  the recovery key, and Water could offer to create a new recovery key as
  in a new app. So if **Make a backup** says "No backup was made" each
  time, open **Recovery key** in Settings: Water 1.1.0 and older could,
  very rarely, delete such a file themselves.
- If a key file of Water is damaged, your 24 words now repair it also
  when no other key file opens. If the phone cannot read a key file any
  more, the security screen says so, and your 24 words make the file
  again. Before, the right words were refused. This does not help if none
  of them opened any more before this update.
- If key files of Water went missing, or the phone's screen lock was
  removed while the app lock was on, and you no longer have your 24
  words, Water can now go on with a new recovery key. The security
  screen then has the button **I do not have those words**, and warns
  first. What you typed stays. Before, a new recovery key mostly needed
  clearing Water's storage.
- If the phone fails once to open the recovery key that it keeps, or the
  key file of the app lock, Water now asks you to try again. Only when
  that fails too does it say that the file is damaged. Before, Water
  said so at once.
- If the phone keeps another recovery key than the one Water uses, **Show
  the recovery key** now says that these are not the words of this app.
  You can then enter the words of this app, and the phone keeps those.
  Water no longer gives another app its keys from the other one. This can
  happen only after key files went missing. Before, Water showed those
  words as its own.
- If the phone has no room left while you set up the recovery key, or
  turn the app lock on or off, Water now says that it did not work, and
  you can try again. Before, Water closed.
- If Android cannot delete what a stopped change of a key file left
  behind, Water now opens all the same, and tries again at each start.
  Before, Water closed at each start.
- If Water locked while its app lock screen was open, that screen now asks
  for the system prompt again when you come back. Before, it stayed
  without a prompt and without its settings until you closed it and opened
  it again.
- If the phone cannot open or make a file of the database, for example
  because it is full, Water now says that it could not open your drinks.
  Before, Water could close without a message.
- If you had tapped **Start empty** and the phone could not read a folder
  for a moment, Water could open your drinks all the same, and put them
  aside at a later start, with what you added since. Now Water asks again
  first.

## 1.1.0 (2026-12-26)

Released as `water-v1.1.0`.

- If the file with your drinks is damaged, Water no longer deletes it.
  It says so in place of its screens, with two buttons. **Try again**
  checks the file once more. **Start empty** puts it aside and starts
  with no drinks, so that you can restore a backup or turn on sync.
  Settings then has the section **Damaged file**, where you delete it
  once you no longer need it. Before, Android deleted the damaged
  file, and Water started empty without a word.
- If the file with your drinks is empty or gone, but the file with
  your latest changes is still on the phone, Water says so, with the
  same two buttons, and keeps what is left. Before, Water started
  empty without a word, and the latest changes were deleted.
- If nothing is left of that file either, Water now says so too, in
  place of its screens, with the same two buttons. It can tell this
  only after it has opened the file once with this version. Before,
  Water started empty without a word.
- **Make a backup** over an older backup file now leaves the older
  file as it is when Water cannot read your drinks. Before, Water
  emptied it first, and you were left with no backup. When a backup
  fails, the message now says to check such a file before you delete
  it.
- When Water cannot read its database, Today, History, an open day and
  Settings now say "Could not open your drinks." They try again every
  two seconds, and show what they hold as soon as Water can. If the
  message stays, close Water and open it again. In Settings, Backup,
  Security and About stay in reach meanwhile. Sync can be missing there
  until you come back to Water. Before, Water closed.
- When Water cannot save, for example because the phone's storage is
  full, it now says so, and nothing changes. After **Save** in **Add a
  drink** or **Edit drink**, the sheet comes back with what you typed
  and says "Could not save the drink. Try again." After a quick amount,
  **Delete** or **Undo**, a message says "Could not change your drinks.
  Try again." After a change in Settings, a message says "Could not save
  the setting. Try again.", and the old value stays. Before, Water
  closed.
- While Water cannot read whether the app lock is on, and the phone has
  a screen lock, the row **App lock** in Settings now says "Needs
  repair", as the app lock screen does, and the security screen says
  that Water cannot tell. Before, both said that the app lock is off,
  and Water opened as if it were.
- When the phone's storage is full, a reminder no longer closes Water
  in the background. The notice that a reminder could not be shown
  still comes, and the next reminder is still set. A reminder may then
  show a second time when Water starts again. Before, the next reminder
  came only once Water was started again.
- With the phone's clock set before 1970 or past the year 9999, today
  is now the nearest day that Water can keep: 1 January 1970 or 31
  December 9999. Today shows that day, and a drink or a goal is saved
  on it. What you save also gets the nearest time that Water can keep.
  Before, it got the clock's day and time. Each backup after it said
  "Backup written", but could not be restored: Water said that it
  cannot read it.
- At each start, Water now repairs what an older version saved with the
  phone's clock set before 1970 or past the year 9999. A time before
  1970 becomes 1 January 1970, and a time past the year 9999 becomes
  the time of the repair, so you can still change or delete it later.
  The day of a drink or a goal moves to 1 January 1970 or 31 December
  9999. Then new backups can be restored, and sync sends it to your
  other phones. A backup with such a time, made before the repair, still
  cannot be restored: make a new one.
- If Android cannot read one of Water's key files for a moment, Water
  now waits until it can. The security screen says that the keys could
  not be read now. It no longer offers **I do not have those words**,
  which starts the setup over with a new recovery key, and turning on
  the app lock stops before it changes anything. Before, starting over
  could replace keys that were still there, so earlier backups no longer
  opened, and turning on the app lock could delete the key of the file
  it could not read. A read of a key file that fails part way is now
  treated the same way. Before, it closed Water.
- While Water cannot read for a moment whether this phone keeps the
  recovery key, it no longer says that the phone does not keep it. The
  security screen says that it cannot tell, with **Try again**, and
  **Show the words** asks to try again too. Before, both sent you to
  enter the 24 words. Turning on the app lock says that the phone could
  not read the key it keeps. The list of keys then no longer says "No
  keys yet." either.
- If your recovery key is set up, but this phone cannot keep it just
  then, Water now says exactly that and lets you try again. If the phone
  may keep it already, Water says that it cannot tell. Before, it said
  that the keys could not be stored, though the words you had written
  down were valid.
- If a damaged key file must be given up before a recovery key can be
  set up or a stopped setup started over, Water now says so at once. So
  it does while Android cannot read a key file that the setup needs.
  Before, it said so only after you had written down or typed 24 words.
- If Android cannot read one of Water's key files just as a backup
  starts to be written, Water now says "No backup was made". Before, it
  closed.
- If the phone is locked before Water has checked the backup it just
  wrote, Water now says "Backup written, not checked". Before, it said
  "This backup cannot be used", also when the backup was good.
- A backup or a synced change with a record whose ID is not of the form
  Water makes is now refused, as any record Water cannot read. Before,
  such a record was taken.
- The check of a backup, right after it is written and before a
  restore, now also reads what each record holds. A backup with
  something this version of Water cannot read is found then: "This
  backup cannot be used" after a backup, and "Water cannot read this
  backup" before the question of a restore. Before, it was found only
  after you tapped **Restore**.
- A button of a reminder that you swiped away no longer works, if
  another app kept it, such as an app that passes notifications on to a
  watch. Before, it could still add a drink or put the reminder off.
- When the app lock starts hiding the text of notifications and Android
  refuses to post one of them again, Water now goes on with the others,
  and removes the one it could not hide. Before, the others could keep
  their text and buttons in the notification shade.
- A reminder posted in the last moment before midnight now still goes
  at midnight. Before, it could stay, with yesterday's amounts.
- If Water cannot read its database, it no longer stops when Android
  starts it in the background, for a reminder, a restart of the phone
  or a change of time. The reminders already set stay, and Water asks
  again at its next change.
- If a backup fails, Water now leaves its unfinished file in the place
  you chose, and says to delete it. It is never taken for a backup. The
  message "Water cannot use its keys now" after a backup now says so
  too. Before, Water deleted the file, and if that delete failed,
  Android wrote its name to the phone's log.
- If a key file of Water is damaged so that it cannot tell whether its
  app lock is on, Water now stays locked until you unlock it with your
  fingerprint or your phone's PIN, pattern or password, and shows
  nothing in the recent apps. The lock screen says why, with a button to
  enter your 24 recovery words. They repair the file and turn the app
  lock off, and Water says so. Notifications already showing lose their
  text, and the app lock screen shows no setting until then. Before, it
  opened as if the app lock were off. On a phone without a screen lock,
  the app lock cannot be on, and Water opens.
- If Android cannot read a key file of Water for a moment, your 24
  recovery words now store nothing, and Water says "The keys could
  not be stored now. Unlock the phone and try again in a moment."
  Before, Water could write new keys over that file.
- An empty or an error state that is taller than its space, as with long
  words at font scale 2.0 in a short window, now scrolls, so all of its
  words and its button can be reached. Before, it was cut off.
- On the security screen, **Open** for the app that keeps the recovery
  key checks that app again when you tap it. If an app signed otherwise
  has taken its place since the screen showed it, nothing opens: such an
  app could ask for your words.
- **Sync**, with the Sync app of shkriuss.app. In Settings, **Sync with
  your server** sends your drinks, goals and settings, sealed with your
  recovery key, through the Sync app to your own server, and takes in
  what your other phones sent. It is off at first. Turning it on asks
  for the recovery key first if Water has none. A line under the switch
  says where sync stands, such as "Synced today at 14:05." or what to
  do, and **Open Sync** opens the Sync app. Water still has no network
  permission: the Sync app carries what syncs.
- A backup is written to, and read from, only a document of another app,
  as the file picker gives it. An app that poses as the picker cannot
  make Water write a backup over its own files, or read one of them.
- A restore that the phone has no room to write no longer closes
  Water. It says "Not enough room on the phone", and nothing in
  Water changes.
- **Licences** on a tablet: a notice opened beside the list starts at
  its top, also after another notice was read to its end.
- Two changes in Settings made one right after the other are written in
  the order you made them. On a busy phone the older of two changes of
  the same setting could be the one that stayed.
- When another app asks Water for its keys and Android's key store
  cannot answer for a moment, Water now says "Try again in a moment".
  Before, it said that it does not keep the recovery key, and sent you
  to enter the 24 words.
- Ready for the Sync app: when Sync asks, Water can sign that this phone
  may join your sync server. Water shows the server and asks you to
  allow it. If Water keeps your recovery key, you confirm with your
  fingerprint or screen lock; if not, you enter the 24 words of its own
  key. Sync gets no keys of Water and never the words.
- If the storage app that holds a backup file fails in a way it should
  not while Water opens the file, Water now says "The backup could not be
  written" or "The file could not be read". Before, Water stopped, and
  the phone's log could hold the file's name.
- If Water cannot read its own data while it makes a backup, it now
  says "The backup could not be written". Before, Water stopped.

## 1.0.2 (2026-11-22)

Released as `water-v1.0.2`.

Added:

- **Get the keys from another app.** When another app of the suite on
  this phone keeps your recovery key, Water can get its own keys from
  it, with no words to type: on the security screen, and in the dialog
  when a backup, a restore or the app lock first needs the key. That
  app asks you to allow it, then shows the system prompt. Water never
  gets the words ([Your recovery key](../../../docs/user/recovery-key.md#get-the-keys-from-another-app)).
- Water can give another app of the suite its own keys the same way,
  when it keeps the recovery key. It shows which app asks, and the short
  name of the key, and waits for **Allow** and the system prompt.
- When it does not keep the recovery key, the security screen names the
  app that does: "The recovery key is kept in Reminders", with **Open
  Reminders**.
- Entering the words while another app keeps the same key first asks
  **Keep it here too?** After **Not now**, it says which app keeps the
  key.
- Turning on the app lock in an app that does not keep the key can let
  an app that keeps it check four of your words, instead of all 24.
- Two parts of Water are open to other apps: the screen that gives
  another app its keys, and a small check that says whether Water keeps
  a recovery key, and its short name. Both answer only apps of the suite
  signed exactly like Water. Any other app gets nothing. Water asks for
  no new permission
  ([permissions](../../../docs/security/permissions.md#the-handover-between-apps)).

Changed:

- **"Set up your recovery key first"**, the dialog when a backup or the
  app lock first needs the recovery key, says one more sentence under
  its reason: "If another shkriuss app already has your recovery key,
  tap I already have one and enter the same words." With no recovery
  key, the security screen says the same, with the name of its own
  button, **I have a recovery key**.

Fixed:

- **One screen after the recovery key.** Right after the recovery key
  was set up or entered for a backup, a restore or the app lock, a tap
  on another row of Settings could open a second screen. Now only the
  screen you started opens.
- **The notice "A reminder could not be shown."** A tap on it starts
  Water anew on Today, as a tap on a reminder does. Before, when Water
  was open, it opened a second Water screen on top of it.
- **Make a backup over an old backup file.** If the place you picked
  cannot be opened for writing, the old file stays as it was. Before,
  Water deleted it, though nothing was written to it.
- **Restore a backup.** If the file changes after Water asked "Restore
  this backup?", for example because a storage app synced a newer one,
  Water changes nothing and asks again with what the file holds now.
  Before, it restored the newer file.
- **A file Water may no longer read.** If the storage app takes back
  Water's access during a backup or a restore, Water says the file
  could not be read or written. Before, Water closed.
- **Turning the app lock on.** If you leave Water at the moment the
  app lock is turned on, also right after you answer its last prompt,
  Water stays locked. Before, it could open without the prompt. If the
  screen stops just as Water reads your kept recovery key, the key is
  not kept, and the prompt asks again when you come back.
- **A reset app lock.** If Android says that the key of the app lock
  can no longer be used, Water says that the app lock was reset and
  leads you to your 24 words. Before, it offered **Unlock** again and
  again.
- **Notifications after a stop.** If Water stopped right after the app
  lock was turned on, or "Show the text in notifications" was turned
  off, a reminder already shown kept its text. Water now hides it when
  it starts again. It also hides the text while the app lock's key
  file cannot be read, or while Android cannot say whether it is there.
- **Recovery words.** A long press in the field of a recovery word no
  longer hands the word to Android's text classifier. Water's own keys
  are no longer deleted at a start when Android cannot list or read
  their files.
- **Backup written.** Water says "Backup written" only if the file it
  reads back is the backup it just wrote. If a storage app hands back
  an older copy, Water says "Backup written, not checked". Before, it
  said "Backup written", with the older file's count of drinks.
- **Restore a backup.** A backup that holds one drink, goal or setting
  twice is not taken. Before, the restore could end with fewer drinks
  than the question said.
- **Undo.** Undo on "Added 150 ml" takes back that drink, also when
  you added another one right after it. Before, it could take back the
  newer drink.
- **Later on a reminder.** Water stores the snooze and takes the
  reminder away in one step. Before, if Water stopped or could not read
  its settings in between, the reminder went and no snooze came.
- **A button pressed after midnight.** **Drank** or **Later** on a
  reminder of an earlier day, for example from a watch that hands the
  press over late, only takes the reminder away. Before, **Drank**
  added the drink to the new day.
- **Amounts in your phone's digits.** An amount typed in other digits,
  such as Arabic-Indic digits, is taken. Before, Water said it was
  outside the limits.
- **The night the clocks change.** Reminders count real minutes from
  the start of the day. In the hour that comes twice when summer time
  ends, an interval and the 15 minutes of **Later** are real time, so a
  reminder turned on or snoozed in that hour no longer comes too early.
  A drink you log in that hour still counts as the first of the two
  hours ([Known problems](../../../docs/user/water.md#known-problems)).
  On the day the clocks go forward, reminder hours shorter
  than one interval of real time have no reminder. On every other day
  nothing changes.
- **A clock set back at the moment of a reminder.** The reminder comes at
  its time. Before, it came a few minutes early, and not at its time.
- **A reminder that could not be shown.** If Water cannot read its data
  for a reminder, a late press on the reminder before it no longer
  removes the notice "A reminder could not be shown".
- **A new day while a reminder shows.** If the clock or the time zone
  moves past midnight, the reminder with yesterday's total goes. If it
  is still today, it is shown again, with no new sound, with today's
  numbers and the same amount on **Drank**, and it ends at midnight,
  also when the clock was only moved within the day. A button a watch
  kept from before logs what its label said. A reminder left on screen
  when Water stopped before it showed the next one goes when Water
  starts again. The notice "A reminder could not be shown" stays until
  the next reminder.
- **Hiding the text of reminders.** Reminders that are due meanwhile
  are not held up.
- **Restore a backup.** The temporary copy of the drinks is emptied
  before it is deleted, so none is left to read if the delete fails.
- **Back right after the last prompt of the app lock.** If you pressed
  Back while Water stored the app lock, a reminder already shown kept
  its text until Water started again. Now it loses its text as soon as
  the app lock is on.
- **Right after the app lock is turned on.** Water no longer says now
  and then that the app lock went off. If Water locked in that moment,
  it no longer shows its screen for an instant before the lock screen.
- **A damaged kept recovery key.** Once the system prompt finds the
  copy of the recovery key that Water keeps damaged, Water no longer
  says that it keeps the key: not on its security screen, and not to
  the other apps of the suite. So they no longer offer **Not now**
  because Water keeps it. Enter the words once to keep it here again.
- **Recovery words.** A word field no longer takes a whole word at once
  when a keyboard puts it in place of selected letters, for example
  from its clipboard. Each change takes one letter at most, as typing
  does.

## 1.0.1 (2026-11-17)

Released as `water-v1.0.1`.

Changed:

- **Water needs Android 15 or newer**
  ([ADR 0040](../../../docs/adr/0040-minimum-android-15.md)).

Fixed:

- **Settings in fluid ounces.** Saving the daily goal or the quick
  amounts without changing them no longer changes them. A goal of 2,000
  ml stays 2,000 ml. Before, it became 2,011 ml.
- **Drank on a reminder.** If Water cannot save the drink, the reminder
  stays, so that you can press **Drank** again. Before, the reminder
  went away and no drink was saved.
- **A button of an older reminder.** A button that is pressed late, for
  example while the phone unlocks, no longer acts as the button of the
  reminder that came after it. It does nothing.
- **While the app lock hides the text of reminders,** no button of a
  reminder works, also not one that another app with notification
  access kept.
- **Which day is today.** Today, History, an open day, Settings and the
  reminder line now always agree. After a change of the phone's clock
  or time zone they follow within a minute. A day that stays open in
  History is no longer called today after midnight.
- **After the phone's clock was set back,** the next reminder is no
  longer lost.
- **Restore.** Water refuses a backup that holds a date, or a time of a
  record, outside its limits. It says that it cannot read this backup,
  and nothing changes. Such a backup could stop Water from starting, or
  bring a deleted drink back.
- **The app lock.** If Water leaves the screen in the moment you answer
  the system prompt, it stays locked and asks again on the way back.
- **Show the recovery words.** If you leave the screen in the moment
  you answer the system prompt, the words do not show on the way back.
  A new prompt shows them.
- **The field for a recovery word.** No menu for copy and paste shows.
  Copy, cut and paste do nothing, also from a keyboard and from
  TalkBack.

## 1.0.0 (2026-11-15)

Released as `water-v1.0.0`.

The first release of Water. From pull requests
[36](https://github.com/shkriuss/shkriuss.app/pull/36) (the
specification), [40](https://github.com/shkriuss/shkriuss.app/pull/40)
to [44](https://github.com/shkriuss/shkriuss.app/pull/44), and the pull
request of step 2.6, which set the version and changed nothing else in
the app. How to use it: [Water](../../../docs/user/water.md).

Start:

- Water opens on **Today**, with no setup and no account. The recovery
  key comes only when something needs it: a backup, a restore or the
  app lock.
- Three destinations: **Today**, **History** and **Settings**, in a bar
  along the bottom of a phone, and a rail on a tablet or a phone on its
  side. Each keeps its place when you switch. Back from History or
  Settings goes to Today.

Today:

- The total of today, how much of the goal it is, a progress bar, and
  "Goal reached" with a check once the goal is met.
- Three buttons add a quick amount, such as "+250 ml". **Other amount**
  opens the sheet **Add a drink**. After each new drink, "Added 250 ml"
  offers **Undo**.
- The drinks of today, newest first. At midnight Today moves to the new
  day by itself. On a tablet the drinks are in a pane of their own.
- A reminder line, while reminders are on: when the next reminder comes,
  that the goal is reached, or that none comes today. When notifications
  are not allowed, it says that reminders are silent, with **Allow** or
  **Open settings**.

Add and edit a drink:

- The amount, with the unit after it, and the time. An amount outside 1
  to 3,000 ml, or a time later than now on today, is named and not
  saved.
- A drink's time can be changed, its day cannot. **Delete** offers
  **Undo**.

History:

- One row per day since the first drink, with the total, the goal that
  day had, and "Goal reached". A tap opens the day, where drinks can be
  added and changed. On a tablet the day opens beside the list.
- A change of the goal counts from today. Past days keep theirs.

Settings:

- **Drinking**: the daily goal, the unit (millilitres or US fluid
  ounces) and the three quick amounts. A value outside its limits is
  named in the dialog, which stays open.
- **Reminders**: the switch **Remind me to drink**, **Every** (30
  minutes to 3 hours), **From** and **Until**. "Until" must be at least
  30 minutes after "From". A line says when no reminder fits between
  them.
- **Backup**: **Make a backup** and **Restore a backup**.
- **Security**: **Recovery key** and **App lock**.
- **About**: the version and **Licences**.

Reminders:

- Every interval you chose, between **From** and **Until**, counted
  from your last drink, and none once the goal is met.
- The first time you turn reminders on, Water explains, in the dialog
  "Allow notifications", and then Android asks. **Not now** keeps
  reminders on. After one "no", Water never asks again.
- A reminder says "Time for some water" and today's total and goal.
  **Drank 150 ml** (your first quick amount) logs that drink. **Later**
  reminds you again in 15 minutes. On the lock screen, a button asks you
  to unlock first. A tap opens Today. At midnight the reminder goes
  away.
- A missed reminder, for example while the phone was off, is skipped. A
  reminder whose time came while Android started Water, or in the same
  seconds as a change, still comes, up to a minute late.
- If a reminder cannot be shown, the notice "A reminder could not be
  shown. Open the app to see it." comes in its place, and the next
  reminder still comes.

Backup and restore:

- A backup is one file that you put where you choose, with Android's
  file picker. Water suggests a name such as
  `water-2026-11-13.shkbackup`. It holds the drinks, the goals and the
  settings, and is locked with your recovery key
  ([Back up and restore](../../../docs/user/backup.md)).
- Right after it has written the file, Water reads it again and checks
  it to its last byte. Then it says "Backup written" and how many drinks
  the backup holds, or why the file cannot be used.
- **Restore a backup** checks the whole file first, then asks "Restore
  this backup?", with when the backup was made and how many drinks it
  holds. **Cancel** changes nothing. For every record, the newest edit
  stays.
- When Water does not take a file, it says why, and nothing in Water has
  changed.
- After a restore, the reminders follow the restored data at once.

Recovery key and app lock:

- **Recovery key** opens the security screen ([Your recovery
  key](../../../docs/user/recovery-key.md)). **Make a backup** and **App
  lock** first say "Set up your recovery key first", and **Restore a
  backup** says "Enter your recovery key first". When the key is set up,
  Water goes on by itself with what you tapped.
- With the app lock on, Water asks for your fingerprint, or the phone's
  PIN, pattern or password, before it shows anything. A reminder then
  shows only "Drink reminders" and "The app lock hides this
  notification. Open the app to see it.", with no buttons
  ([The app lock](../../../docs/user/app-lock.md)).

Licences:

- **Licences** lists the seven third-party parts that ship in Water,
  with each one's notice and the full text of its licence
  ([third-party.md](../../../docs/development/third-party.md)).

TalkBack:

- Amounts are read with the unit in words, such as "250 millilitres".
  The summary is one item, and so is each drink and each day of
  History. Section headers are headings.

Permissions and version:

- Five permissions, and no other: `POST_NOTIFICATIONS`, which Android
  asks you for, and `USE_EXACT_ALARM`, `RECEIVE_BOOT_COMPLETED`,
  `USE_BIOMETRIC` and `HIDE_OVERLAY_WINDOWS`, which Android grants at
  install. They are Water's allow list in the APK rules check
  ([permissions.md](../../../docs/security/permissions.md#water-appshkriusswater)).
- No network permission and no storage permission. Android backup and
  device-to-device transfer are off. Only Water's own screen can be
  opened by another app.
- What Water stores, and what leaves the phone:
  [data-inventory.md](../../../docs/security/data-inventory.md#water-appshkriusswater).
- Version code 10000900, from the version code rule in
  [ADR 0021](../../../docs/adr/0021-version-names-and-version-codes.md).
  No earlier version was released.

Inside the APK:

- The seven parts of Licences: the AndroidX libraries, the BIP-39
  English word list, Jetpack Compose and Material 3, the Kotlin standard
  library, kotlinx.coroutines, Tink and the Protocol Buffers inside it.
  R8 removes seven more libraries that Water does not use
  ([third-party.md](../../../docs/development/third-party.md#on-the-class-path-not-in-the-apk)).

Known problems: see
[Known problems](../../../docs/user/water.md#known-problems) in the user
guide.
