# Reminders changelog

Reminders (`app.shkriuss.reminders`) shows a notification with your
title at the time you set: once, or again every day, week, month or
year. Its specification is
[docs/apps/reminders/spec.md](../../../docs/apps/reminders/spec.md).

## Unreleased

- If a tool gave the phone a language or a calendar that Android's
  settings do not offer, such as Toki Pona or the Chinese calendar,
  Reminders closed each time you opened it, and a reminder came without
  its title. Now both work.
- If you tapped **Save** or **Cancel** twice quickly in the form of a
  reminder, Reminders could stop answering your taps until you turned
  the phone or closed Reminders. Nothing was lost. Now the form always
  closes.
- The same could happen, very rarely, if you swiped the form away while
  Reminders was saving, and the phone refused the save in that very
  moment, as when its storage is full. Now the form comes back and says
  so.
- It could also happen, very rarely, if the keyboard closed just as you
  swiped the form away. Now the form comes back up, and you can swipe it
  away again.
- If the phone's storage fails and Reminders cannot read its keys,
  **Settings** still shows **Backup**, **Sync** and **Security**. The
  row **Recovery key** then says "Could not be read now", and a tap on
  it opens the screen that says what to do. Before, the three sections
  were missing, and nothing said why.
- **Undo** in a message now always brings back the reminders of that
  message. Before, if you deleted two reminders one right after the
  other, **Undo** could, very rarely, bring back the other one, or the
  second message went away at once, with its **Undo**.
- If Android stopped Reminders in the background while you were choosing
  a date or a time, that choice opened again over the next reminder you
  opened. Now it does not.
- If you opened a reminder on a phone right after you deleted another,
  the form covered the message with **Undo** until it was gone. Now the
  message shows under the form, and covers none of its buttons.
- If you changed something in the form of a reminder and then closed it
  with **Back**, a swipe down or a tap outside it, the change was gone
  without a question. That also happened, rarely, if the phone could not
  save it in that moment. Now Reminders asks "Discard your changes?", with
  **Discard** and **Keep editing**. On a wide screen, where the form is
  beside the list, it also asks if you tap another reminder. **Cancel**
  still closes the form at once.
- If a save failed in the form of a reminder on a small screen, or with
  large text, the words "Could not save the reminder. Try again." could
  be out of sight. Now the form scrolls to them.
- If you tapped a reminder while Reminders wrote a backup, the backup
  could stop half way, and nothing said so. An older backup that you
  saved over was then lost. Now Reminders finishes the backup, shows how
  it ended, and then opens the reminder. The same for a restore.
- If Reminders is closed before a backup or a restore is done, for
  example because you swipe it away, it says so when you open it again.
- If a title that you pasted started with an invisible character and a
  space, every backup said "This backup cannot be used" until you found
  it and typed it again. Reminders now keeps such a text as you pasted
  it, mends the ones it stored before when it starts, and restores the
  backups that hold one. One that was left empty and needs a name is
  then called "?".
- If another app cut an emoji in half, and you paste that text,
  Reminders puts a "?" in the place of the half. Before, the character
  after it could change.
- If you turned the phone while you typed the title of a new reminder,
  the cursor jumped to before the first letter, and you went on typing
  there. Now it stands after the text. The same goes for a field that
  the **Next** key of the keyboard takes you to, such as the minute of a
  time.
- On a small phone with large text, the word "Upcoming" at the bottom
  broke into two lines. Now it stays in one.

## 1.1.1 (2026-12-30)

Released as `reminders-v1.1.1`.

Answer the reminders on your screen before you update. Android takes an
app's notifications off the screen when the app is updated. A one-time
reminder is then under **Past**, and one that repeats comes again at its
next time
([After an update of an app](../../../docs/user/reminders.md#after-an-update-of-an-app)).

Update Reminders on all your phones. The order does not matter: phones
with this version and with 1.1.0 go on syncing with each other. This
version opens the same backups as 1.1.0, also those of older versions.

- If the phone's storage is full when you save a reminder, and Android
  then stops Reminders, that reminder now shows when its time comes.
  Before, it did not show, and nothing said so. If the phone is off at
  that time, or not unlocked yet after a restart, the reminder can still
  stay silent. So free some room on the phone.
- If the storage is still full when that reminder shows, and Android then
  stops Reminders, it now stays on screen until you answer it. Before, it
  went away when Reminders started again.
- If Android stops Reminders right after a reminder, while the phone's
  storage is full and Reminders cannot read its data, that reminder now
  stays on screen, and its next time comes when it should. Before, it went
  away when Reminders started again, and its next time could come late.
- If Android could not read the key files for a moment while Reminders
  started, Reminders could delete one of them, or the keys of the phone
  that open them. After that, the app lock could be off, a backup could
  fail, or Reminders asked for your 24 recovery words again. Now Reminders
  leaves them as they are.
- If key files of Reminders are missing, for example after a fault of the
  phone's storage, the security screen now always has a button for your
  24 words, and they bring your keys back, also if the files went missing
  before this update. Before, the button was not there if the phone kept
  the recovery key, and Reminders could offer to create a new recovery key
  as in a new app. So if **Make a backup** says "No backup was made" each
  time, open **Recovery key** in Settings: Reminders 1.1.0 and older
  could, very rarely, delete such a file themselves.
- If a key file of Reminders is damaged, your 24 words now repair it
  also when no other key file opens. If the phone cannot read a key file
  any more, the security screen says so, and your 24 words make the file
  again. Before, the right words were refused. This does not help if none
  of them opened any more before this update.
- If key files of Reminders went missing, or the phone's screen lock
  was removed while the app lock was on, and you no longer have your
  24 words, Reminders can now go on with a new recovery key. The
  security screen then has the button **I do not have those words**,
  and warns first. What you typed stays. Before, a new recovery key
  mostly needed clearing Reminders' storage.
- If the phone fails once to open the recovery key that it keeps, or the
  key file of the app lock, Reminders now asks you to try again. Only
  when that fails too does it say that the file is damaged. Before,
  Reminders said so at once.
- If the phone keeps another recovery key than the one Reminders uses,
  **Show the recovery key** now says that these are not the words of this
  app. You can then enter the words of this app, and the phone keeps
  those. Reminders no longer gives another app its keys from the other
  one. This can happen only after key files went missing. Before,
  Reminders showed those words as its own.
- If the phone has no room left while you set up the recovery key, or
  turn the app lock on or off, Reminders now says that it did not
  work, and you can try again. Before, Reminders closed.
- If Android cannot delete what a stopped change of a key file left
  behind, Reminders now opens all the same, and tries again at each
  start. Before, Reminders closed at each start.
- If Reminders locked while its app lock screen was open, that screen now
  asks for the system prompt again when you come back. Before, it stayed
  without a prompt and without its settings until you closed it and opened
  it again.
- If the phone cannot open or make a file of the database, for example
  because it is full, Reminders now says that it could not open your
  reminders. Before, Reminders could close without a message.
- If you had tapped **Start empty** and the phone could not read a folder
  for a moment, Reminders could open your reminders all the same, and put
  them aside at a later start, with what you added since. Now Reminders
  asks again first.

## 1.1.0 (2026-12-26)

Released as `reminders-v1.1.0`.

- If the file with your reminders is damaged, Reminders no longer
  deletes it. It says so in place of its screens, with two buttons.
  **Try again** checks the file once more. **Start empty** puts it
  aside and starts with no reminders, so that you can restore a backup
  or turn on sync. Settings then has the section **Damaged file**,
  where you delete it once you no longer need it. Before, Android
  deleted the damaged file, and Reminders started empty without a
  word.
- If the file with your reminders is empty or gone, but the file with
  your latest changes is still on the phone, Reminders says so, with
  the same two buttons, and keeps what is left. Before, Reminders
  started empty without a word, and the latest changes were deleted.
- If nothing is left of that file either, Reminders now says so too,
  in place of its screens, with the same two buttons. It can tell this
  only after it has opened the file once with this version. Before,
  Reminders started empty without a word.
- **Make a backup** over an older backup file now leaves the older
  file as it is when Reminders cannot read your reminders. Before,
  Reminders emptied it first, and you were left with no backup. When a
  backup fails, the message now says to check such a file before you
  delete it.
- When Reminders cannot read its database, Upcoming and Past now say
  "Could not open your reminders." They try again every two seconds, and
  show their lists as soon as Reminders can. If the message stays, close
  Reminders and open it again. What you typed in the form stays, and a
  tap on a notification opens Upcoming. Before, Reminders closed.
- A save that fails, as when the phone's storage is full, now keeps the
  form open with what you typed, and says "Could not save the reminder.
  Try again." Before, Reminders could close.
- A delete, **Delete all** or an **Undo** that fails, as when the
  phone's storage is full, now changes nothing and says "Could not
  change your reminders. Try again." Before, Reminders could close.
- If you swipe the reminder form away, or close it with Back, while it
  saves, and the save fails, the form now opens again with what you
  typed and says why. This is so when the phone's storage is full, and
  when 500 reminders are kept. Before, what you typed was lost: with a
  full storage, Reminders could close, and with 500 reminders, it did
  not say a word.
- While Reminders cannot read whether the app lock is on, and the phone
  has a screen lock, the row **App lock** in Settings now says "Needs
  repair", as the app lock screen does, and the security screen says
  that Reminders cannot tell. Before, both said that the app lock is
  off, and Reminders opened as if it were.
- When the phone's storage is full, a reminder no longer closes Reminders
  in the background. The notice that a reminder could not be shown
  still comes, and the next reminder is still set. A reminder may then
  show a second time when Reminders starts again. Before, the next reminder
  came only once Reminders was started again.
- With the phone's clock set before 1970 or past the year 9999, today
  is now the nearest day that Reminders can keep: 1 January 1970 or 31
  December 9999. Before, saving a new reminder could close Reminders.
  A new reminder also gets the nearest time that Reminders can keep.
  Before, one that Reminders did save got the clock's time. Each backup
  after it said "Backup written", but could not be restored: Reminders
  said that it cannot read it.
- At each start, Reminders now repairs the reminders that an older
  version saved with the phone's clock set before 1970 or past the year
  9999. A time before 1970 becomes 1 January 1970, and a time past the
  year 9999 becomes the time of the repair, so you can still change or
  delete it later. Nothing else in it changes. Then new backups can be
  restored, and sync sends it to your other phones. A backup with such a
  time, made before the repair, still cannot be restored: make a new
  one.
- With the phone's clock past 31 December 2100, the date picker of a
  reminder now offers today. Before, no date could be chosen.
- **Save** with a wrong title now scrolls to the title and the words
  under it. Before, on a phone held sideways, both could be out of
  sight, and nothing seemed to happen.
- If Android cannot read one of Reminders' key files for a moment,
  Reminders now waits until it can. The security screen says that the
  keys could not be read now. It no longer offers **I do not have those
  words**, which starts the setup over with a new recovery key, and
  turning on the app lock stops before it changes anything. Before,
  starting over could replace keys that were still there, so earlier
  backups no longer opened, and turning on the app lock could delete the
  key of the file it could not read. A read of a key file that fails
  part way is now treated the same way. Before, it closed Reminders.
- While Reminders cannot read for a moment whether this phone keeps the
  recovery key, it no longer says that the phone does not keep it. The
  security screen says that it cannot tell, with **Try again**, and
  **Show the words** asks to try again too. Before, both sent you to
  enter the 24 words. Turning on the app lock says that the phone could
  not read the key it keeps. The list of keys then no longer says "No
  keys yet." either.
- If your recovery key is set up, but this phone cannot keep it just
  then, Reminders now says exactly that and lets you try again. If the
  phone may keep it already, Reminders says that it cannot tell. Before,
  it said that the keys could not be stored, though the words you had
  written down were valid.
- If a damaged key file must be given up before a recovery key can be
  set up or a stopped setup started over, Reminders now says so at once.
  So it does while Android cannot read a key file that the setup needs.
  Before, it said so only after you had written down or typed 24 words.
- If Android cannot read one of Reminders' key files just as a backup
  starts to be written, Reminders now says "No backup was made". Before,
  it closed.
- If the phone is locked before Reminders has checked the backup it just
  wrote, Reminders now says "Backup written, not checked". Before, it
  said "This backup cannot be used", also when the backup was good.
- A backup or a synced change with a reminder whose ID is not of the
  form Reminders makes is now refused, as any record Reminders cannot
  read. Before, such a reminder was taken.
- The check of a backup, right after it is written and before a
  restore, now also reads what each record holds. A backup with
  something this version of Reminders cannot read is found then: "This
  backup cannot be used" after a backup, and "Reminders cannot read this
  backup" before the question of a restore. Before, it was found only
  after you tapped **Restore**.
- A button of a reminder that you swiped away no longer works, if
  another app kept it, such as an app that passes notifications on to a
  watch. Before, it could still mark the reminder done or snooze it.
- A restore now writes the reminders it took and what this phone
  remembers of them in one step. Before, a new time saved between the
  two could count from the restore and not from its save, so a time
  that had just passed could show at once.
- When the app lock starts hiding the text of notifications and Android
  refuses to post one of them again, Reminders now goes on with the others,
  and removes the one it could not hide. Before, the others could keep
  their text and buttons in the notification shade.
- If Reminders cannot read its database, it no longer stops when Android
  starts it in the background, for a reminder, a restart of the phone
  or a change of time. The reminders already set stay, and Reminders asks
  again at its next change.
- If a backup fails, Reminders now leaves its unfinished file in the
  place you chose, and says to delete it. It is never taken for a
  backup. The message "Reminders cannot use its keys now" after a backup
  now says so too. Before, Reminders deleted the file, and if that
  delete failed, Android wrote its name to the phone's log.
- If a key file of Reminders is damaged so that it cannot tell whether
  its app lock is on, Reminders now stays locked until you unlock it
  with your fingerprint or your phone's PIN, pattern or password, and
  shows nothing in the recent apps. The lock screen says why, with a
  button to enter your 24 recovery words. They repair the file and turn
  the app lock off, and Reminders says so. Notifications already showing
  lose their text, and the app lock screen shows no setting until then.
  Before, it opened as if the app lock were off. On a phone without a
  screen lock, the app lock cannot be on, and Reminders opens.
- If Android cannot read a key file of Reminders for a moment, your 24
  recovery words now store nothing, and Reminders says "The keys could
  not be stored now. Unlock the phone and try again in a moment."
  Before, Reminders could write new keys over that file.
- An empty or an error state that is taller than its space, as with long
  words at font scale 2.0 in a short window, now scrolls, so all of its
  words and its button can be reached. Before, it was cut off. On a
  screen with a floating button, the state now ends above the button,
  so its last words are never under it.
- On the security screen, **Open** for the app that keeps the recovery
  key checks that app again when you tap it. If an app signed otherwise
  has taken its place since the screen showed it, nothing opens: such an
  app could ask for your words.
- On the day the clock jumps forward for summer time, a reminder at
  02:30 comes at 03:30. Between 03:00 and 03:30 the form now takes that
  time, the line "Next" says 03:30, and a reminder brought back by
  **Undo**, a restore or sync then still shows at 03:30. Before, the
  form said "That time has passed.", and the reminder did not come.
- When the phone cannot save a press of **Done** or **Snooze 10 min**,
  as on a full disk, the notification now stays with its buttons, so
  you can press it again. Before, it went away, and the press was lost
  when Reminders stopped.
- **Sync**, with the Sync app of shkriuss.app. In Settings, **Sync with
  your server** sends your reminders, sealed with your recovery key,
  through the Sync app to your own server, and takes in what your other
  phones sent. It is off at first. Turning it on asks for the recovery
  key first if Reminders has none. A line under the switch says where
  sync stands, such as "Synced today at 14:05." or what to do, and
  **Open Sync** opens the Sync app. Every phone shows each reminder;
  **Done** and **Snooze 10 min** count only on the phone where you tap
  them. A reminder from another phone counts from the moment this phone
  gets it. Reminders still has no network permission: the Sync app
  carries what syncs.
- A backup is written to, and read from, only a document of another app,
  as the file picker gives it. An app that poses as the picker cannot
  make Reminders write a backup over its own files, or read one of them.
- A restore that the phone has no room to write no longer closes
  Reminders. It says "Not enough room on the phone", and nothing in
  Reminders changes.
- **Licences** on a tablet: a notice opened beside the list starts at
  its top, also after another notice was read to its end.
- When another app asks Reminders for its keys and Android's key store
  cannot answer for a moment, Reminders now says "Try again in a moment".
  Before, it said that it does not keep the recovery key, and sent you
  to enter the 24 words.
- Ready for the Sync app: when Sync asks, Reminders can sign that this
  phone may join your sync server. Reminders shows the server and asks
  you to allow it. If Reminders keeps your recovery key, you confirm
  with your fingerprint or screen lock; if not, you enter the 24 words
  of its own key. Sync gets no keys of Reminders and never the words.
- If the storage app that holds a backup file fails in a way it should
  not while Reminders opens the file, Reminders now says "The backup could not be
  written" or "The file could not be read". Before, Reminders stopped, and
  the phone's log could hold the file's name.
- If Reminders cannot read its own data while it makes a backup, it now
  says "The backup could not be written". Before, Reminders stopped.

## 1.0.1 (2026-11-23)

Released as `reminders-v1.0.1`.

Added:

- **Get the keys from another app.** When another app of the suite on
  this phone keeps your recovery key, Reminders can get its own keys from
  it, with no words to type: on the security screen, and in the dialog
  when a backup, a restore or the app lock first needs the key. That
  app asks you to allow it, then shows the system prompt. Reminders never
  gets the words ([Your recovery key](../../../docs/user/recovery-key.md#get-the-keys-from-another-app)).
- Reminders can give another app of the suite its own keys the same way,
  when it keeps the recovery key. It shows which app asks, and the short
  name of the key, and waits for **Allow** and the system prompt.
- When it does not keep the recovery key, the security screen names the
  app that does: "The recovery key is kept in Water", with **Open
  Water**.
- Entering the words while another app keeps the same key first asks
  **Keep it here too?** After **Not now**, it says which app keeps the
  key.
- Turning on the app lock in an app that does not keep the key can let
  an app that keeps it check four of your words, instead of all 24.
- Two parts of Reminders are open to other apps: the screen that gives
  another app its keys, and a small check that says whether Reminders
  keeps a recovery key, and its short name. Both answer only apps of the
  suite signed exactly like Reminders. Any other app gets nothing.
  Reminders asks for no new permission
  ([permissions](../../../docs/security/permissions.md#the-handover-between-apps)).

Changed:

- **Your keyboard no longer learns titles.** The title field asks the
  keyboard not to learn what you type, so it does not keep the words of
  a title or suggest them in other apps. It still suggests words while
  you type.

Fixed:

- **A form open on a deleted reminder.** If a reminder was open in the
  form of Upcoming and you deleted it from Past, its form stayed open,
  and **Save** closed it without a word. Now the form closes as soon as
  its reminder is deleted.
- **Back right after the last prompt of the app lock.** If you pressed
  Back while Reminders stored the app lock, a reminder already shown
  kept its title until Reminders started again. Now it loses its title
  and text as soon as the app lock is on.
- **Right after the app lock is turned on.** Reminders no longer says
  now and then that the app lock went off. If Reminders locked in that
  moment, it no longer shows its screen for an instant before the lock
  screen.
- **A damaged kept recovery key.** Once the system prompt finds the
  copy of the recovery key that Reminders keeps damaged, Reminders no
  longer says that it keeps the key: not on its security screen, and
  not to the other apps of the suite. So they no longer offer **Not
  now** because Reminders keeps it. Enter the words once to keep it
  here again.
- **Recovery words.** A word field no longer takes a whole word at once
  when a keyboard puts it in place of selected letters, for example
  from its clipboard. Each change takes one letter at most, as typing
  does.
- **A notification after a stop.** If Android stopped Reminders right
  after a restore, a new time, **Done** or **Snooze 10 min**, before it
  took the old notification away, that notification stayed with its
  old title. Now it goes when Reminders starts again.

## 1.0.0 (2026-11-20)

Released as `reminders-v1.0.0`.

The first release of Reminders. How to use it:
[Reminders](../../../docs/user/reminders-app.md).

- Three screens, Upcoming, Past and Settings, in a bar along the bottom
  of a phone and a rail along the side of a tablet.
- Upcoming lists the reminders still to come, soonest first: "Today,
  09:00 · Every day". **Add a reminder** opens the form.
- The form: a title, the repeat (once, every day, every week on the days
  you choose, every month, every year), the date or the days, and the
  time, with a line that says when the reminder comes next. A time that
  has passed, a missing title and a week with no day are refused, with
  words that say why. Delete has Undo.
- Past lists the one-time reminders that have shown, newest first, with
  **Delete all**, which asks first and has Undo.
- On a phone the form slides up from the bottom. On a tablet held
  sideways it opens beside the list.
- Settings has the sections Backup, Security and About, as in Water.
  About shows the version and **Licences**, which lists everything made
  by others that is inside Reminders, with its notice and its licence.
- Each reminder shows as a notification at its minute, with its title
  and its repeat, such as "Every day", and the buttons **Done** and
  **Snooze 10 min**. Each reminder has its own notification, and the
  next time of a reminder replaces the old one.
- A reminder missed while the phone was off or locked, after **Force
  stop**, or in a stopped profile shows late, once: "Missed: 09:00", or
  "Missed: Mon 16 Nov, 09:00" on another day. Older missed times of the
  same reminder are skipped.
- **Snooze 10 min** shows the reminder again 10 minutes later: "Snoozed.
  It was due at 09:00." **Done**, a swipe or no answer: it shows next at
  its next time. A button works once, and only on the newest
  notification of its reminder.
- A tap on a notification opens Reminders, after the app lock, with the
  form of that reminder, on Upcoming or on Past.
- A new date, time or repeat, and a delete, take a reminder's
  notification away. A new title alone leaves it as it is.
- Reminders follow a new time zone and summer time. After the clock is
  set back, a reminder that showed can show again.
- While the app lock hides the text of notifications, a reminder shows
  only "Reminders" and no buttons.
- After every save, while Android has not asked yet, a dialog explains
  that Reminders shows notifications, then Android asks. While a
  reminder is upcoming and notifications cannot show, Upcoming says so,
  with **Allow** or **Open settings**.
- When a reminder could not be shown, a notice takes its place: "A
  reminder could not be shown. Open the app to see it." A tap on it
  starts Reminders anew, with the form of that reminder.
- Everything Reminders stores is on the phone: reminders, with their
  title, date, time, repeat and days of the week, in one database, what
  this phone remembers of each one and of its alarm, in two small files,
  the settings of the app lock, and the keys
  ([data-inventory.md](../../../docs/security/data-inventory.md#reminders-appshkriussreminders)).
  A backup file leaves the phone only when you make one, to the place
  you pick.
- The rules of the specification work as plain code, with tests: when
  a reminder shows, for each repeat; the last day of a shorter month and
  29 February; a missed reminder shown late, once; a snooze; a new time
  zone, summer time, and a clock set back or forward; which reminders
  are upcoming and which are past; and the form: its defaults, the
  limits of the title, a time that has passed, Every week with no day,
  and at most 500 reminders.
- **Make a backup** and **Restore a backup**, as in Water: the file
  picker, a name such as `reminders-2026-11-16.shkbackup`, a check of
  every backup right after it is written, "It holds 42 reminders", the
  question before a restore, and every answer for a file Reminders does
  not take. A backup holds the reminders, deleted ones too, with data
  version 1.
- After a restore, each reminder the restore took counts from that
  moment: a time that passed does not show late, its snooze ends and its
  notification goes. Then the notifications follow.
- **Recovery key** opens the security screen, and **App lock** the app
  lock screen. A backup, a restore and the app lock ask for the recovery
  key when they first need it. The dialog and the security screen say
  how to use a recovery key that Water, or another app of the suite,
  already has: tap **I already have one**, or **I have a recovery key**,
  and enter the same words.
- With the app lock on, Reminders asks for your fingerprint, or your
  phone's PIN, pattern or password, before it shows anything. Its
  notifications go on, in their hidden form.
- Every screen, sheet and dialog of Reminders is behind the app lock,
  and a test checks each one.
- Permissions: the three of reminders, for notifications, exact alarms
  and setting them again after a restart, and the two of the screens of
  the recovery key and the app lock
  ([permissions.md](../../../docs/security/permissions.md#reminders-appshkriussreminders)).
  Reminders asks you for one only: notifications.
- No other app can reach any part of Reminders but its screen.
- A new title alone keeps the reminder's time as it is stored, also a
  time changed meanwhile from the form on the other list. A new time
  alone keeps the title in the same way.
- **Delete all** deletes the reminders that are still past when you tap
  **Delete**. One snoozed from its notification meanwhile stays, and so
  does what you typed in its open form.
- The line "Next:" of the form says when the reminder really shows: a
  snooze, and in the hour that does not exist when the clocks go
  forward, the time it rings, such as 03:30.
- The question for notifications follows every **Save**, also one with
  no change, while Android has not asked.
- **Make a backup** over an old backup file keeps the old file if the
  place cannot be opened for writing. A restore asks again if the file
  changed after the question. A storage app that takes back its access
  ends in "could not be read" or "could not be written", not in a closed
  app.
- "Backup written" comes only if the file read back is the backup just
  written. If a storage app hands back an older copy, Reminders says
  "Backup written, not checked". A backup that holds one reminder twice
  is not taken.
- If the clock is set back in the very moment a reminder is due, it
  shows at its time, not early.
- Turning the app lock on and leaving Reminders in that moment keeps
  it locked, also right after you answer its last prompt. A notification
  already shown is hidden at the next start if the app lock hides the
  text. A long press in the field of a recovery word no longer hands
  the word to Android's text classifier.
- When the text of notifications is hidden, Reminders posts the shown
  ones again a quarter of a second apart, and removes any that Android
  left with its title. Reminders that are due meanwhile still come on
  time. The text is also hidden while Android cannot say whether the key
  file of the app lock is there.
- If Reminders stops right after a reminder is deleted, before its
  notification goes, the next start removes the notification.
- After a restore, the temporary copy of the records is emptied before
  it is deleted, so none is left to read if the delete fails.
- If the screen stops just as Reminders reads your kept recovery key to
  turn the app lock on, the key is not kept, and the prompt asks again
  when you come back.
- If Android says that the key of the app lock can no longer be used,
  Reminders says that the app lock was reset and leads to your 24
  words, instead of offering **Unlock** again and again.
