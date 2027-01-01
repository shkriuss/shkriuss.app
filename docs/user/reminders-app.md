# Reminders

Reminders shows a notification with your title at the time you set:
once, or again every day, week, month or year. Everything stays on your
phone, with no account and no network. If you turn on sync, the Sync app
carries your reminders, locked with your recovery key, to your own server
and your other phones.

What happens to reminders of every app after a restart, in Private
Space and in another profile is in
[Reminders and notifications](reminders.md). This page is the guide to
the Reminders app.

## Install it

1. Install it with Obtainium, as [Install with Obtainium](install.md)
   says. In **Filter release titles by regular expression**, type
   `^reminders-v`.
2. Check it with AppVerifier, as [Verify with AppVerifier](verify.md)
   says. Its package name is `app.shkriuss.reminders`.

Reminders needs Android 15 or newer.

## The first start

1. Open Reminders. It opens on **Upcoming**, which says "No reminders
   yet." There is no setup and no welcome screen.
2. Tap **Add a reminder** to make your first one.

Reminders asks for your recovery key only when something needs it: a
backup, a restore, the app lock or sync
([Your recovery key](recovery-key.md)).

Reminders has three places, in a bar along the bottom of the screen:
**Upcoming**, **Past** and **Settings**. On a tablet, or a phone on its
side, the bar is a rail along the side. Each place keeps where you were
when you switch. **Back** from Past or Settings goes to Upcoming.

## Upcoming

**Upcoming** lists the reminders still to come, soonest first. Each row
shows the title, and under it when the reminder shows next and its
repeat:

- "Today, 09:00 · Every day" or "Tomorrow, 09:00 · Every day".
- "Wed 18 Nov, 18:30 · Mon, Wed, Fri". The year shows when it is not
  this year.
- "Snoozed until 09:12": you snoozed it, and the snooze ends before its
  next time.
- "Now": it is due and has not shown yet.

While a reminder is upcoming and Reminders cannot show notifications, a
line at the top says so, with a button:

| The line says | Button |
|---|---|
| "Reminders may not show notifications yet." | **Allow** |
| "Notifications are off for Reminders. Your reminders are silent." | **Open settings** |
| "Reminders are turned off in Android's settings. Your reminders are silent." | **Open settings** |

Tap a row to change the reminder. On a phone the form slides up from the
bottom. On a tablet held sideways it opens beside the list.

## Add a reminder

1. On **Upcoming**, tap **Add a reminder**. The form **New reminder**
   opens, with the keyboard on **Title**.
2. Type the title.
3. Choose the **Repeat**: **Once**, **Every day**, **Every week**,
   **Every month** or **Every year**.
4. For Once, Every month and Every year, tap **Date** to choose the day.
   For Every week, tap the days under **Days**.
5. Tap **Time** to choose the time.
6. The line under it says when the reminder comes next, such as "Next:
   Wed 18 Nov, 18:30".
7. Tap **Save**. A message says "Reminder set for Wed 18 Nov, 18:30."

After a save, while Android has not asked yet whether Reminders may show
notifications, Reminders explains in a dialog, "Allow notifications".
Tap **Continue**. Android then asks. Tap **Allow**. If you tap **Not
now**, the dialog comes again after your next save. The reminder is
saved either way.

Good to know:

- A new reminder starts as Once, today, at the next full hour.
- A title has 1 to 200 characters: "Enter a title." or "A title has at
  most 200 characters."
- Reminders asks your keyboard not to learn the words of a title. The
  keyboard still suggests words.
- A one-time reminder must be later than now: "That time has passed."
- Every week needs at least one day: "Choose at least one day."
- Reminders keeps up to 500 reminders: "Reminders keeps 500 reminders.
  Delete one to add another."
- If a save fails, the form stays open with what you typed, and says
  "Could not save the reminder. Try again."
- A reminder counts from the minute you save it. A daily 09:00 saved at
  09:30 comes first tomorrow.
- Every month on the 31st comes on the last day of a shorter month.
  Every year on 29 February comes on 28 February in a year without it.

## Change or delete a reminder

1. Tap the reminder in **Upcoming** or **Past**. The form **Edit
   reminder** opens.
2. Change it, and tap **Save**. A new date, time or repeat counts from
   now: a snooze ends, and its notification goes. A new title alone
   leaves its notification as it is.
3. Or tap **Delete**. A message says "Reminder deleted". Tap **Undo** to
   bring it back.
4. **Cancel** closes the form and changes nothing. **Back**, a swipe down
   or a tap outside the form does the same. From its next version on,
   Reminders then asks "Discard your changes?" first if you changed
   something, or if the form says that it could not be saved. Tap **Keep
   editing** to go back to the form, or **Discard**. On a wide screen it
   also asks if you tap another reminder while you change one. A tap on
   a notification of Reminders never asks: the open form closes, and
   what you typed is gone.
5. If a delete or an **Undo** fails, for example because the phone's
   storage is full, nothing changes. A message says "Could not change
   your reminders. Try again."

## Past

**Past** lists the one-time reminders whose time has passed, newest
first, such as "Mon 16 Nov, 14:00". One that is snoozed, or due and
not shown yet, stays on Upcoming. Past is not a list of what showed: a
reminder that a restore or sync brought after its time is here too,
though it never showed on this phone. A one-time reminder stays here
until you delete it or give it a new time.

1. Tap one to change it. A new time later than now moves it back to
   Upcoming.
2. To empty the list, tap the bin at the top, **Delete all**. Reminders
   asks "Delete all past reminders?" and says how many it deletes. Tap
   **Delete**. It deletes those that are still past then: one you
   snoozed from its notification meanwhile stays.
3. A message says, for example, "12 reminders deleted". Tap **Undo** to
   bring them back.
4. If **Delete all** or its **Undo** fails, nothing changes. A message
   says "Could not change your reminders. Try again."

## Settings

Reminders has no settings of its own. The snooze is always 10 minutes.

**Backup**: **Make a backup** and **Restore a backup**
([Back up and restore](#back-up-and-restore)).

**Sync**: **Sync with your server**, and **Open Sync**
([Sync](#sync)).

**Security**: **Recovery key** and **App lock**
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

**About**: the version, and **Licences**, which lists everything made by
others that is inside Reminders, with its licence.

## Notifications

Each reminder shows at its minute, also while the screen is off. The
notification has the reminder's title and two buttons, **Done** and
**Snooze 10 min**. Its text is the repeat, such as "Every day" or "Every
Mon, Wed, Fri". A one-time reminder has none.

- Each reminder has its own notification. Several can show at once.
- The next time of a reminder replaces its old notification.
- A notification stays until you answer it, swipe it away, or it is
  replaced. When you update Reminders, Android takes it off the screen
  too. So answer your reminders first
  ([After an update of an app](reminders.md#after-an-update-of-an-app)).

The two buttons:

1. **Done**: the reminder shows next at its next time.
2. **Snooze 10 min**: it shows again 10 minutes later, with "Snoozed. It
   was due at 09:00." If the reminder's next time comes first, it shows
   at that time instead, and the snooze ends. For example, you snooze
   yesterday's "Pills" at 08:55, and today's comes at 09:00: nothing
   more shows at 09:05.
3. A swipe, or no answer: it shows next at its next time, as after
   **Done**.
4. On the lock screen, a button first asks you to unlock the phone.
   Before the unlock it does nothing.
5. A button works once, and only on the newest notification of its
   reminder.

A tap on the notification opens Reminders, after the app lock, with the
form of that reminder, on **Upcoming** or **Past**. If you deleted the
reminder, Reminders opens on **Upcoming**.

A missed reminder shows late, once: "Missed: 09:00", or "Missed: Mon 16
Nov, 09:00" when it was another day. If several times of one reminder
were missed, only the latest shows. This happens after the phone was
off, after a restart before you unlocked it, after **Force stop**, and
while Private Space or the profile was stopped
([Reminders and notifications](reminders.md#what-reminders-does)).

Times are the phone's local time:

- After a change of time zone, 09:00 stays 09:00 on the phone's clock.
- When the clock jumps forward for summer time, a time that does not
  exist that day comes later by the jump: 02:30 comes at 03:30. Until
  03:30 it is still to come, so you can still set it at 03:10. When the
  clock goes back, a time that happens twice comes once.
- After you set the clock back, a reminder that showed can show again.

If notifications are not allowed, or **Reminders** is turned off in
Android's settings, Reminders still keeps time: a reminder that repeats
moves on to its next time, and none shows later. Upcoming says that your
reminders are silent, and its button opens the right page of Android's
settings.

If a reminder cannot be shown, a notice comes in its place: "A reminder
could not be shown. Open the app to see it." A tap on it opens the form
of that reminder.

Who else can see a reminder:

- On the lock screen, Android shows its title only if your phone's
  setting allows it.
- A reminder's title and buttons reach another app only if you gave that
  app notification access. Such an app can pass them on to a watch. It
  can also press the buttons, without the phone's unlock, while the
  reminder shows.
- With the app lock on, a reminder shows only "Reminders" and "The app
  lock hides this notification. Open the app to see it.", without its
  title and without buttons. Unless you turn on **Show the text in
  notifications** on the app lock screen.
- If you turned on Android's notification history, Android keeps the
  notifications of the last 24 hours there, with their titles, also
  after you deleted the reminder.

## Back up and restore

A backup is one file that holds your reminders. You choose where it
goes. How backups work for every app is in
[Back up and restore](backup.md).

Make a backup:

1. In **Settings**, tap **Make a backup**.
2. The first time, Reminders asks you to set up your recovery key. If
   Water, or another app of the suite, keeps your recovery key on this
   phone, tap **Get the keys from Water**. You type no words
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
   If it has your key but does not keep it, tap **I already have one**
   and enter the same 24 words. Otherwise tap **Create a recovery key**.
3. Android's file picker opens, with a name such as
   `reminders-2026-11-16.shkbackup`. Pick a place and tap **Save**.
4. Reminders writes the file, reads it again and checks it. It says
   "Backup written" and how many reminders the backup holds.

Restore a backup:

1. In **Settings**, tap **Restore a backup**, and pick the file.
2. Reminders checks the whole file first. It asks "Restore this
   backup?", with when it was made and how many reminders it holds.
3. Tap **Restore**, or **Cancel** to change nothing.

For every reminder, the newest edit stays. A restore cannot undo a
deletion or an edit you made after the backup. Only an edit that this
phone never had, made on a phone whose clock was ahead, can win over it
([What a restore does](backup.md#what-a-restore-does)).

After a restore, each reminder the restore took counts from that moment.
A time that passed before the restore does not show late, and a
one-time reminder whose time passed is under Past. Its snooze ends, and
its notification goes.

Restore on a new phone:

1. Install Reminders, open **Settings** and tap **Restore a backup**.
   Reminders says "Enter your recovery key first".
2. Tap **Enter the words**, and type your 24 words. The file picker then
   opens by itself.
3. Pick the file, and tap **Restore** at the question. Your reminders
   are back.
4. If a reminder is still to come, Upcoming says "Reminders may not
   show notifications yet." Tap **Allow**, then **Continue**, then
   **Allow** in Android's question. With none to come, Upcoming shows
   no line: Reminders asks when you next save a reminder.

In Reminders' backup: every reminder, with its title, date, time, repeat
and days of the week, and the deleted ones, marked as deleted. Not in
it: the app lock and its settings, what this phone remembers of each
reminder, such as a snooze, and your recovery key.

## Sync

Sync keeps Reminders the same on your phones, through a sync server of
your own and the Sync app of shkriuss.app. Reminders 1.0.1 and older
cannot sync, and cannot allow a phone to join a server: update Reminders
first. It works as [in Water](water.md#sync).

1. Set up your recovery key in Reminders
   ([Your recovery key](recovery-key.md)). If a phone of yours syncs
   already, enter its 24 words. Sync can join once Reminders has the
   key.
2. Install the Sync app, open it and join your server
   ([Sync](sync.md#before-you-start)).
3. In Reminders, open **Settings** and turn on **Sync with your
   server**. If Reminders has no recovery key yet, it asks you to create
   one or to enter your 24 words first. Every phone that syncs needs the
   same 24 words.
4. Do the same on your other phones.

- Your reminders sync, deleted ones too, with their titles. Reminders
  locks each one with your recovery key before the Sync app takes it.
  The server never sees a title or a time. It can see how long each
  title is, and when a reminder changes, as
  [Privacy](privacy.md#sync-and-your-server) says.
- Every phone with Reminders shows each reminder. **Done** or **Snooze
  10 min** on one phone does nothing on the others: the reminder still
  shows there. To keep one phone quiet, turn off Reminders'
  notifications on that phone in Android's settings.
- A reminder that comes from another phone counts from the moment this
  phone gets it. If its time has already passed by then, it does not
  show on this phone. A reminder you set on your tablet for two
  minutes from now may come to your phone too late to show there.
- A new date, time or repeat from another phone ends a snooze on this
  phone, as a change you make here does. A new title alone changes
  nothing more.
- The line under the switch, **Open Sync**, turning sync off, and a
  recovery key that is not your server's work as
  [in Water](water.md#sync), with "Reminders" for "Water".
- Reminders itself still has no network permission. The Sync app moves
  what syncs.

## The recovery key and the app lock

- **Recovery key** opens the security screen. Create your 24 words
  there, enter them, get the keys from another app that keeps them, or
  see them again
  ([Your recovery key](recovery-key.md)). If another app of the suite
  already has your recovery key, tap **I have a recovery key** there and
  enter the same words. Use the same words in every app
  ([One key for every app](recovery-key.md#one-key-for-every-app)).
- **App lock** makes Reminders ask for your fingerprint, or your phone's
  PIN, pattern or password, before it shows anything
  ([The app lock](app-lock.md)). It needs the recovery key. Reminders
  still shows your reminders at their time while it is locked.
- A fault of the phone's storage can damage the small files that hold
  Reminders' keys, or take them away. Your reminders need none of these
  keys. But a backup does, and says "Reminders cannot use its keys now".
  Then tap **Recovery key**: the screen says what is wrong, and has a
  button for your 24 words, which bring the keys back
  ([If a key file is damaged or missing](recovery-key.md#if-a-key-file-is-damaged-or-missing)).

## If Reminders cannot open your reminders

"Could not open your reminders." means that Reminders could not read
them just now. It tries again every two seconds, and shows them as soon
as it can. If the message stays for more than a few seconds, swipe
Reminders away in the list of recent apps, and open it again.

## If the file with your reminders is damaged

In Reminders 1.0.1 and older, Android deletes a damaged file, and
Reminders starts empty without a word. Then only a backup has your
reminders. If you still have such a version, make a backup now, then
update Reminders ([Back up and restore](#back-up-and-restore)).

Reminders keeps your reminders in one file on the phone. A fault of the phone's
storage can damage it. Reminders then shows "The file with your reminders is
damaged" in place of its screens. The file is still on the phone, and
nothing was deleted. Until you choose, you cannot use Reminders, and reminders may not come.

1. Tap **Try again**. Reminders checks the file once more. If the fault
   passed, Reminders opens as usual.
2. If the same screen comes back, restart the phone, open Reminders, and
   tap **Try again** once more.
3. If that does not help, tap **Start empty**, and **Start empty** again
   in the question. Reminders closes, opens again, and is empty. The
   damaged file is put aside. It is not deleted.
4. In Reminders, open **Settings**. Tap **Restore a backup** to bring
   back your latest backup ([Back up and
   restore](#back-up-and-restore)). Or turn sync on again: it is off
   after this ([Sync](#sync)). What is in neither is only in the damaged
   file.
5. When you have your reminders back, delete the damaged file: in
   **Settings**, under **Damaged file**, tap **Delete the damaged
   file**. It holds the reminders you had until that day. You cannot
   undo this.

If Reminders does not open again by itself after step 3, open it yourself.
With the app lock on, you unlock Reminders once more.

A fault can also leave that file empty, or take it away. A second file
often holds your latest changes. If that one is still on the phone,
Reminders shows "The file with your reminders is empty or gone", and the
steps are the same. Reminders deletes nothing. But it cannot open the
second file alone. If that one is empty or gone too, Reminders shows the
same screen, and says "Nothing of it is left on this phone." **Start
empty** then leaves nothing to delete in Settings.

Reminders knows that it had the file from a small mark in its own
storage. If a fault takes that mark away too, Reminders cannot tell this
from its first start, and starts empty. Reminders 1.0.1 and older make
no such mark. Reminders 1.1.0 makes it at its first start, so it does
not notice a file that was lost before that.

## TalkBack

- Each row of Upcoming and Past is one item, such as "Pills, tomorrow at
  09:00, every day", or "Pills, snoozed until 09:12". Its action is
  "Edit".
- A day of the week in the form reads the whole day: "Monday, selected".
- The errors of the form are read out.
- The line about notifications and its button come before the list.
- The buttons of a notification have only their visible text.
- The messages after a save or a deletion are read out. The one after a
  deletion has its **Undo**.
- Section headers of Settings are headings, so you can jump between
  them.

## Permissions

Reminders asks Android for five permissions, and no other:

| Permission | What it is for | Who decides |
|---|---|---|
| Notifications | To show each reminder | You. Reminders explains after your first save, then Android asks. |
| Alarms at an exact time | To show a reminder at its minute | Android, at install |
| Run at start-up | To set the reminders again after a restart | Android, at install |
| Use biometric hardware | To show Android's own prompt for the app lock and your recovery key | Android, at install |
| Hide other apps' windows | To hide other apps' windows over the recovery key screens and the lock screen | Android, at install |

Reminders has no network permission and no storage permission. It
reaches only the one file you pick. The details are in
[permissions.md](../security/permissions.md#reminders-appshkriussreminders).

## Your data

Everything Reminders stores stays on your phone, in Reminders' own
storage. It sends nothing over the network, has no account and tracks
nothing. With sync on, it hands your reminders, locked with your
recovery key, to the Sync app ([Sync](#sync)). What it stores, file by file, and what can leave the phone, is
in the
[data inventory](../security/data-inventory.md#reminders-appshkriussreminders).

A deleted reminder stays as a marked row, with its title, until you
clear Reminders' storage. Backups you make after the deletion hold it
too, marked as deleted.

To delete everything: in Android's Settings, open **Apps**, then
**Reminders**, **Storage**, and tap **Clear storage**. That also deletes
Reminders' keys. A backup then opens only with your 24 words, or
after another app that keeps your recovery key on this phone gives
Reminders its keys
([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

With sync on, your reminders, deleted ones too, also stay on your
server and on your other phones. Deleting them on another phone keeps
them there, and on the server, as deleted, with their titles.

To delete them everywhere, you delete the whole server. It holds what
every app syncs, not only Reminders, and there is no way to delete only
Reminders' items from it. So these steps also delete the server's copy
of your drinks, tasks, notes, files, budget, meals and photos, and stop
sync for every app. Your apps keep what is on your phones. Before you
start, check that each other app's items are on a phone you keep, or in
a backup, and that no file in Notes and no photo in Meals says "Not on
this phone".

1. Close the server from the Sync app.
2. In your Cloudflare account, delete the server's Worker, its
   database and its bucket ([Privacy](privacy.md#sync-and-your-server), point 6).
3. On each phone, clear Reminders' storage as above.
4. Delete the backup files you made, where you put them.

## Known problems

Version 1.1.1 has these known problems and limits.

Not known yet:

1. How TalkBack reads "Snooze 10 min" on the button of a notification.

Limits of reminders:

2. Android shows at most 50 notifications of one app at a time. With
   about that many reminders on the screen, the next one does not show,
   and Reminders cannot tell. It counts it as shown: a one-time reminder
   goes to **Past**, and one that repeats waits for its next time. So
   swipe away the reminders you have seen, and look at **Past** after
   the phone was off for long.
3. No reminder comes after a restart until you unlock the phone once.
   Reminders cannot run before that. Then a missed reminder shows late.
4. No reminder comes while Reminders' profile or Private Space is
   stopped, or after **Force stop**, until Reminders runs again. Then a
   missed reminder shows late, once.
5. After you set the clock back, or move to a time zone further west, a
   reminder that showed can show again.
6. A reminder's title and buttons reach apps you gave notification
   access. Such an app can pass them on to a watch, and can press the
   buttons without the phone's unlock. Reminders does not mark its
   reminders "local only". Whether it should is not decided yet.
7. With the app lock off, the lock screen shows a reminder's title if
   your phone's setting allows it.
8. On the night the clocks go back, a reminder you save or restore in
   the hour that repeats (02:00 to 03:00 in Central Europe) can show at
   once as "Missed", if its time in that hour already went by once.
9. With Android's notification history on, a reminder's title stays
   there for 24 hours, also after you delete the reminder. Turn the
   history off in Android's notification settings if you do not want
   that.
10. A keyboard can ignore the request not to learn the words of a title.

Limits of the recovery key:

11. Reminders sees only the apps of the suite that keep your recovery
    key and are signed like it. If another app has your key but does not
    keep it on this phone, tap **I already have one** yourself, and enter
    the same words. If it keeps it, Reminders offers **Get the keys from**
    that app ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

Limits of the app lock:

12. If you choose a time in **Lock the app** and turn the screen off
    from another app, Reminders may stay unlocked until that time has
    passed ([The app lock](app-lock.md#when-the-app-locks)).
13. The app lock hides your reminders. It does not encrypt them.
    Android's own encryption protects them, with your screen lock.

Limits of backups:

14. A restore keeps the newest edit of each reminder. It cannot bring
    back exactly how Reminders was on the day of the backup.
15. Some storage apps do not let Reminders read a file again right away,
    or hand back an older copy. Reminders then says "Backup written, not
    checked". Check such a file with **Restore a backup**, and tap
    **Cancel** at the question.
16. A deleted reminder stays in Reminders' storage, with its title,
    marked as deleted, until you clear Reminders' storage. Backups you
    make after the deletion hold it too. Clearing the storage does not
    change backup files you already made: delete those where you put
    them. Reminders cannot yet remove deleted reminders for good.
17. A reminder stored with an ID that is not of the form Reminders
    makes. Reminders never makes one, but Reminders 1.0.1 and older took
    one from a backup made with your own keys, outside the apps. Later
    versions refuse it. While Reminders holds one, deleted or not, each
    backup says "This backup cannot be used", a backup that holds it
    cannot be restored, and your other phones skip it in sync. Deleting
    it does not help
    ([Back up and restore](backup.md#known-problems), point 1).

Other:

18. When the phone's storage is completely full, a save, a delete or an
    **Undo** can fail. Reminders says so, and what was saved before
    stays. A restore says "Not enough room on the phone" and changes
    nothing. **Done** and **Snooze 10 min** then do nothing, and the
    notification stays, so you can press them again. A reminder that
    showed can show a second time when Reminders starts again. A reminder
    that you saved then may not show late if the phone was off at its
    time. A change in the app lock's settings can be lost when Reminders
    stops. Free some room on the phone.
19. Never type your real recovery words into a preview build of a pull
    request. Use test words.
20. If you swipe the form away while it saves, and open another form
    before that save fails, Reminders does not say that the first save
    failed, and what you typed in the first form is gone.

Not in version 1.1.1:

- Lists, due dates and checklists: they belong to Tasks. A note, a
  place, a colour or a picture: a reminder has only a title.
- Every N days, weeks or months, an end date, several times a day, "the
  last Friday", pausing, other snooze lengths, and a time zone for each
  reminder.
- Alarms that ring until you stop them.
- Widgets, tiles, shortcuts, a watch app and search.
- Other languages than English.
