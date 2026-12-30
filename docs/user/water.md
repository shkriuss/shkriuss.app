# Water

Water helps you drink enough during the day. You log each drink with one
tap and see how close you are to your daily goal. It can remind you
during the hours you choose. Everything stays on your phone, with no
account and no network. If you turn on sync, the Sync app carries your
records, locked with your recovery key, to your own server and your
other phones.

## Install it

1. Install it with Obtainium, as [Install with Obtainium](install.md)
   says. In **Filter release titles by regular expression**, type
   `^water-v`.
2. Check it with AppVerifier, as [Verify with AppVerifier](verify.md)
   says. Its package name is `app.shkriuss.water`.

Water needs Android 15 or newer.

## The first start

1. Open Water. It opens on **Today**. There is no setup and no welcome
   screen.
2. The daily goal is 2,000 ml. The three quick amounts are 150, 250 and
   500 ml. Reminders are off. Change any of them in **Settings**.

Water asks for your recovery key only when something needs it: a
backup, a restore, the app lock or sync
([Your recovery key](recovery-key.md)).

Water has three places, in a bar along the bottom of the screen:
**Today**, **History** and **Settings**. On a tablet, or a phone on its
side, the bar is a rail along the side. Each place keeps where you were
when you switch. **Back** from History or Settings goes to Today.

## Today

At the top: how much you drank today, such as "1,250 ml", and under it
"of 2,000 ml · 62%", with a bar. When you reach your goal, a check and
"Goal reached" appear.

Log a drink:

1. Tap a quick amount, such as **+250 ml**. Water logs it now.
2. A message says "Added 250 ml". Tap **Undo** if it was a mistake.

Log another amount, or a drink from earlier today:

1. Tap **Other amount**. The sheet **Add a drink** opens.
2. Type the amount. Tap the time to change it.
3. Tap **Save**. If the save fails, the sheet comes back with what you
   typed and says "Could not save the drink. Try again."

Below the buttons are today's drinks, newest first, such as "14:05 ·
250 ml". With no drink yet, it says "No drinks yet today."

While reminders are on, a line says when the next one comes, such as
"Next reminder at 14:30". If Water cannot show reminders, the line says
why, with a button to fix it ([Reminders](#reminders)).

At midnight Today moves to the new day by itself. After a change of the
phone's clock or time zone, every screen follows within a minute.

If the phone's clock shows a date before 1970 or after the year 9999,
Today shows 1 January 1970 or 31 December 9999, and what you log is
saved on that day. Until you set the time in Android's settings,
reminders may not come.

## Change or delete a drink

1. Tap the drink in the list. The sheet **Edit drink** opens.
2. Change the amount or the time, and tap **Save**.
3. Or tap **Delete**. A message says "Drink deleted". Tap **Undo** to
   bring it back.

Good to know:

- If a quick amount, **Delete** or **Undo** cannot be written, a message
  says "Could not change your drinks. Try again." and nothing changes.
- An amount must be from 1 to 3,000 ml (1 to 101 fl oz).
- On today, a time later than now is refused: "That time has not come
  yet."
- A drink's day cannot be changed. To move it, first add it on the
  other day, then delete it. History opens only the days from your first
  drink to today, so a drink cannot go on a day before your first one.

## History

**History** lists every day since your first drink, newest first. Each
row shows the day, such as "Yesterday" or "Thu, 12 Nov", how much you
drank and that day's goal, such as "1,800 of 2,000 ml", and "Goal
reached" when you reached it. A day with no drink shows "0 of" its
goal, such as "0 of 2,000 ml".

1. Tap a day. It opens, with its drinks.
2. Tap **Add a drink** to add a drink on that day. The time starts at
   12:00.
3. Tap a drink to change or delete it.

On a tablet, the day opens beside the list.

A day keeps the goal it had. When you change your goal, it counts from
today. Past days do not change.

## Settings

Tap an item to change it. A change takes effect at once. If it cannot be
saved, a message says "Could not save the setting. Try again." and the
old value stays.

**Drinking**

- **Daily goal**: from 500 to 10,000 ml. The new goal counts from
  today.
- **Unit**: **Millilitres (ml)** or **US fluid ounces (fl oz)**. Water
  keeps every amount in millilitres, so changing the unit changes
  nothing you logged.
- **Quick amounts**: the three buttons of Today. The first one is also
  the amount of a reminder's **Drank** button.
- In fluid ounces, a goal or a quick amount that you leave as it is in
  its dialog stays exactly as it was.

**Reminders**

- **Remind me to drink**: turns reminders on and off.
- **Every**: 30 minutes, 45 minutes, 1 hour, 1 hour 30 minutes, 2 hours
  or 3 hours.
- **From** and **Until**: the hours when reminders may come. "Until"
  must be at least 30 minutes after "From". They cannot cross midnight.
  A reminder comes one interval after **From** at the earliest, so the
  hours must hold one whole interval. If they do not, Settings says "No
  reminder fits between From and Until. Choose a shorter interval or
  longer hours." Then no reminder comes on any day.

**Backup**: **Make a backup** and **Restore a backup**
([Back up and restore](#back-up-and-restore)).

**Sync**: **Sync with your server**, and **Open Sync**
([Sync](#sync)).

**Security**: **Recovery key** and **App lock**
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

**About**: the version, and **Licences**, which lists everything made by
others that is inside Water, with its licence.

## Reminders

1. In **Settings**, set **Every**, **From** and **Until**.
2. Turn on **Remind me to drink**.
3. The first time, Water explains in a dialog, "Allow notifications".
   Tap **Continue**. Android then asks. Tap **Allow**.

When reminders come:

- On the first whole interval that is still to come, counted from the
  latest of **From**, your last drink of today, the last reminder and
  the last **Later**, and never after **Until**. So the first one of a
  day comes one interval after **From**, or later.
- At their minute, also while the screen is off.
- None once you reached today's goal.
- A reminder says "Time for some water" and how much you drank, such as
  "1,250 of 2,000 ml today".

The two buttons:

- **Drank 150 ml** logs a drink of your first quick amount, now. The
  next reminder then comes one interval after it. If Water cannot save
  the drink, the reminder stays, and you can press **Drank** again.
- **Later** reminds you again in 15 minutes. If that is after
  **Until**, no more reminder comes today.
- On the lock screen, a button first asks you to unlock the phone.
  Before the unlock it does nothing.
- To undo **Drank**, open Water, tap the drink at the top of Today, and
  tap **Delete**.

A tap on the reminder opens Today.

If notifications are not allowed, or **Drink reminders** is turned off
in Android's settings, Water still keeps time but shows nothing. The
line on Today says so, and its button opens the right page of Android's
settings. A reminder that was due while notifications were off counts
as shown: the next one comes one interval after it.

What happens when the phone was off, after a restart, in Private Space
or in another user profile is in
[Reminders and notifications](reminders.md). In short: a missed reminder
is skipped, never shown late, and Water names the next one.

When you update Water, Android takes its reminder off the screen. The
next one comes at its time. So answer the reminder first
([After an update of an app](reminders.md#after-an-update-of-an-app)).

Who else can see a reminder:

- On the lock screen, Android shows its text only if your phone's
  setting allows it.
- A reminder's text and buttons reach another app only if you gave that
  app notification access. Such an app can pass them on to a watch. It
  can also press the buttons, without the phone's unlock, while the
  reminder shows.
- With the app lock on, a reminder shows only "Drink reminders" and "The
  app lock hides this notification. Open the app to see it.", without
  amounts and without buttons. Unless you turn on **Show the text in
  notifications** on the app lock screen.

## Back up and restore

A backup is one file that holds your drinks, your goals and your
settings. You choose where it goes. How backups work for every app is in
[Back up and restore](backup.md).

Make a backup:

1. In **Settings**, tap **Make a backup**.
2. The first time, Water asks you to set up your recovery key. Tap
   **Create a recovery key**, or **I already have one**. If another app
   of the suite keeps your recovery key on this phone, you can tap **Get
   the keys from** that app instead, and type no words
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
3. Android's file picker opens, with a name such as
   `water-2026-11-15.shkbackup`. Pick a place and tap **Save**.
4. Water writes the file, reads it again and checks it. It says "Backup
   written" and how many drinks the backup holds.

Restore a backup:

1. In **Settings**, tap **Restore a backup**, and pick the file.
2. Water checks the whole file first. It asks "Restore this backup?",
   with when it was made and how many drinks it holds.
3. Tap **Restore**, or **Cancel** to change nothing.

For every drink and goal, the newest edit stays. The settings of
**Drinking** and **Reminders**, apart from the goal, stay together: the
copy with the newest change of any of them comes back whole. A restore
cannot undo a deletion or an edit you made after the backup. Only an
edit that this phone never had, made on a phone whose clock was ahead,
can win over it
([What a restore does](backup.md#what-a-restore-does)).

Restore on a new phone:

1. Install Water, and tap **Restore a backup**. Water says "Enter your
   recovery key first".
2. Tap **Enter the words**, and type your 24 words. The file picker then
   opens by itself.
3. Pick the file, and tap **Restore** at the question. Your drinks,
   goals and settings are back.
4. If reminders were on, the line on Today says "Reminders are on, but
   Water may not show notifications yet." Tap **Allow**, then
   **Continue**, then **Allow** in Android's question.

In Water's backup: every drink, every goal, and the settings of
**Drinking** and **Reminders**. Not in it: the app lock and its
settings, the times of past reminders, and your recovery key.

## Sync

Sync keeps Water the same on your phones, through a sync server of your
own and the Sync app of shkriuss.app. Water 1.0.2 and older cannot sync,
and cannot allow a phone to join a server: update Water first.

1. Set up your recovery key in Water
   ([Your recovery key](recovery-key.md)). If a phone of yours syncs
   already, enter its 24 words. Sync can join once Water has the key.
2. Install the Sync app, open it and join your server
   ([Sync](sync.md#before-you-start)).
3. In Water, open **Settings** and turn on **Sync with your server**.
   If Water has no recovery key yet, it asks you to create one or to
   enter your 24 words first. Every phone that syncs needs the same 24
   words.
4. Do the same on your other phones.

- Your drinks, goals and settings sync, deleted drinks too. The reminder
  settings sync, so each phone with reminders on reminds you. **Drank**
  on one phone does not take away a reminder that shows on another.
- The settings of **Drinking** and **Reminders**, apart from the goal,
  sync together: the phone with the newest change of any of them sets
  all of them. So if you turn reminders on on one phone, and later
  change a quick amount on another before it has synced, reminders are
  off again on both.
- Water seals each record with your recovery key before the Sync app
  takes it. The server never sees an amount or the time of a drink. It
  can see when a record changes, as [Privacy](privacy.md#sync-and-your-server)
  says.
- Use the same 24 words on every phone. If Water asks for a recovery
  key when you turn on sync, tap **I already have one** and enter the
  words your other apps use, or **Get the keys from** an app that keeps
  them.
- If the line says "Water has another recovery key than your server, so
  nothing of Water syncs.", check that before you delete anything. The
  line also shows when Water could not read its keys at Sync's last run.
  1. Open Sync, tap **Sync now**, and wait until "Syncing" at the top
     goes. Then look at Water's own row. "Synced" at the top does not
     mean that Water synced.
  2. If the row says anything but "Enter the new recovery key in
     Water.", Water's words can be right. Do what the row says
     ([Apps](sync.md#apps)), and tap **Sync now** again.
  3. If it says that, compare the short names of the recovery keys. In
     Water, open **Settings** and tap **Recovery key**: it says "Its
     short name is", then eight letters and digits. Look at the same
     screen of an app that syncs, on this phone or another.
  4. If the two are the same, Water has the right words. Do not clear
     its storage.
  5. If they differ, Water has its own words, and cannot change them
     today. To sync it, clear Water's storage and enter the 24 words of
     the app that syncs. That deletes Water's drinks on this phone: they
     come back from the server only if another phone synced them. A
     backup made before then is locked with Water's old words, so it
     cannot bring those drinks into a Water that syncs.
- The line under the switch says where sync stands, such as "Synced
  today at 14:05.", or what to do, such as "Sync has not joined a
  server. Open Sync to join one."
- **Open Sync** shows while the Sync app is installed and signed like
  Water, and opens it.
- Turning sync off stops Water on this phone. What is on the server and
  on your other phones stays.
- Water itself still has no network permission. The Sync app moves what
  syncs.

## The recovery key and the app lock

- **Recovery key** opens the security screen. Create your 24 words
  there, enter them, get the keys from another app that keeps them, or
  see them again
  ([Your recovery key](recovery-key.md)).
- **App lock** makes Water ask for your fingerprint, or your phone's
  PIN, pattern or password, before it shows anything
  ([The app lock](app-lock.md)).
- A fault of the phone's storage can damage the small files that hold
  Water's keys, or take them away. Your drinks need none of these keys.
  But a backup does, and says "Water cannot use its keys now". Then tap
  **Recovery key**: the screen says what is wrong, and has a button for
  your 24 words, which bring the keys back
  ([If a key file is damaged or missing](recovery-key.md#if-a-key-file-is-damaged-or-missing)).

## If Water cannot open your drinks

"Could not open your drinks." means that Water could not read them just
now. Water tries again every two seconds, and shows them as soon as it
can. In **Settings**, the section **Sync** can be missing until you leave
Water and come back. If the message stays for more than a few seconds, swipe Water away
in the list of recent apps, and open it again.

## If the file with your drinks is damaged

In Water 1.0.2 and older, Android deletes a damaged file, and Water
starts empty without a word. Then only a backup has your drinks. If you
still have such a version, make a backup now, then update Water
([Back up and restore](#back-up-and-restore)).

Water keeps your drinks in one file on the phone. A fault of the phone's
storage can damage it. Water then shows "The file with your drinks is
damaged" in place of its screens. The file is still on the phone, and
nothing was deleted. Until you choose, you cannot use Water, and reminders may not come.

1. Tap **Try again**. Water checks the file once more. If the fault
   passed, Water opens as usual.
2. If the same screen comes back, restart the phone, open Water, and tap
   **Try again** once more.
3. If that does not help, tap **Start empty**, and **Start empty** again
   in the question. Water closes, opens again, and is empty. The damaged
   file is put aside. It is not deleted.
4. In Water, open **Settings**. Tap **Restore a backup** to bring back
   your latest backup ([Back up and restore](#back-up-and-restore)). Or
   turn sync on again: it is off after this ([Sync](#sync)). What is in
   neither is only in the damaged file.
5. When you have your drinks back, delete the damaged file: in
   **Settings**, under **Damaged file**, tap **Delete the damaged
   file**. It holds the drinks you had until that day. You cannot undo
   this.

If Water does not open again by itself after step 3, open it yourself.
With the app lock on, you unlock Water once more.

A fault can also leave that file empty, or take it away. A second file
often holds your latest changes. If that one is still on the phone,
Water shows "The file with your drinks is empty or gone", and the steps
are the same. Water deletes nothing. But it cannot open the second file
alone. If that one is empty or gone too, Water shows the same screen,
and says "Nothing of it is left on this phone." **Start empty** then
leaves nothing to delete in Settings.

Water knows that it had the file from a small mark in its own storage.
If a fault takes that mark away too, Water cannot tell this from its
first start, and starts empty. Water 1.0.2 and older make no such mark.
Water 1.1.0 makes it at its first start, so it does not notice a file
that was lost before that.

## TalkBack

- Amounts are read with the unit in words, such as "250 millilitres" or
  "8 fluid ounces".
- The summary of Today is read as one item, such as "1,250 of 2,000
  millilitres today, 62 percent".
- Each drink and each day of History is one item.
- The messages after a new drink or a deletion are read, with their
  **Undo**.
- Section headers are headings, so you can jump between them.

## Permissions

Water asks Android for five permissions, and no other:

| Permission | What it is for | Who decides |
|---|---|---|
| Notifications | To show reminders | You. Android asks the first time you turn on reminders. |
| Alarms at an exact time | To remind you at the right minute | Android, at install |
| Run at start-up | To set the next reminder again after a restart | Android, at install |
| Use biometric hardware | To show Android's own prompt for the app lock and your recovery key | Android, at install |
| Hide other apps' windows | To hide other apps' windows over the recovery key screens and the lock screen | Android, at install |

Water has no network permission and no storage permission. It reaches
only the one file you pick. The details are in
[permissions.md](../security/permissions.md#water-appshkriusswater).

## Your data

Everything Water stores stays on your phone, in Water's own storage. It
sends nothing over the network, has no account and tracks nothing. With
sync on, it hands its records, sealed, to the Sync app on the same
phone. What it stores, and what can leave the phone, is in
[Privacy](privacy.md).

To delete everything: in Android's Settings, open **Apps**, then
**Water**, **Storage**, and tap **Clear storage**. That also deletes
Water's keys. A backup then opens only with your 24 words, or
after another app that keeps your recovery key on this phone gives
Water its keys
([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

With sync on, your drinks, goals and settings also stay on your server
and on your other phones. Deleting a drink on another phone keeps it
there, and on the server, as deleted, with its amount.

To delete them everywhere, you delete the whole server. It holds what
every app syncs, not only Water, and there is no way to delete only
Water's items from it. So these steps also delete the server's copy of
your reminders, tasks, notes, files, budget, meals and photos, and stop
sync for every app. Your apps keep what is on your phones. Before you
start, check that each other app's items are on a phone you keep, or in
a backup, and that no file in Notes and no photo in Meals says "Not on
this phone".

1. Close the server from the Sync app.
2. In your Cloudflare account, delete the server's Worker, its
   database and its bucket ([Privacy](privacy.md#sync-and-your-server), point 6).
3. On each phone, clear Water's storage as above.
4. Delete the backup files you made, where you put them.

## Known problems

Version 1.1.1 has these known problems and limits.

Not checked on a phone yet:

1. How TalkBack reads "ml" and "fl oz" on the buttons of a reminder.
2. Whether TalkBack goes back to the item that opened a sheet or a
   dialog, when it closes. Water does nothing of its own for it.

Limits of reminders:

3. No reminder comes after a restart until you unlock the phone once.
   Water cannot run before that.
4. A missed reminder is skipped, never shown late. A reminder can come
   up to a minute late.
5. No reminder comes while Water's profile or Private Space is stopped,
   or after **Force stop**, until you open Water again.
6. A reminder's text and buttons reach apps you gave notification
   access. Such an app can pass them on to a watch, and can press the
   buttons without the phone's unlock. Water does not
   mark its reminders "local only". Whether it should, or offers a
   setting, is not decided yet.
7. With the app lock off, the lock screen shows a reminder's text if
   your phone's setting allows it.
8. When the clocks go back at the end of summer time, one hour of the
   night comes twice. A drink you log in the second of the two counts
   as if you logged it in the first, so the next reminder can come up
   to an hour early, that one night.

Limits of the recovery key:

9. Water sees only the apps of the suite that keep your recovery key
   and are signed like it. If another app has your key but does not
   keep it on this phone, tap **I already have one** yourself, and enter
   the same words. If it keeps it, Water offers **Get the keys from**
   that app ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

Limits of the app lock:

10. If you choose a time in **Lock the app** and turn the screen off
    from another app, Water may stay unlocked until that time has passed
    ([The app lock](app-lock.md#when-the-app-locks)).
11. The app lock hides your drinks. It does not encrypt them. Android's
    own encryption protects them, with your screen lock.

Limits of backups:

12. A restore keeps the newest edit of each drink and goal, and the
    newest copy of the settings as a whole. It cannot bring back
    exactly how Water was on the day of the backup.
13. Some storage apps do not let Water read a file again right away,
    or hand back an older copy. Water then says "Backup written, not
    checked". Check such a file with **Restore a backup**, and tap
    **Cancel** at the question.
14. A drink, a daily goal or the settings stored with an ID that is not
    of the form Water makes. Water never makes one, but Water 1.0.2 and
    older took one from a backup made with your own keys, outside the
    apps. Later versions refuse it. While Water holds one, deleted or
    not, each backup says "This backup cannot be used", a backup that
    holds it cannot be restored, and your other phones skip it in sync.
    Deleting it does not help
    ([Back up and restore](backup.md#known-problems), point 1).

Other:

15. When the phone's storage is completely full, a new drink or a change
    can fail. What was saved before stays. A restore says "Not enough
    room on the phone" and changes nothing. A snooze can be lost when
    Water stops. Free some room on the phone.
16. Never type your real recovery words into a preview build of a pull
    request. Use test words.
17. No accessibility checks run on an emulator for Water. A TalkBack
    pass on a phone stands in for them.
18. Two dialogs have no screenshot test, because a test cannot reach
    them: "No backup was made" and the answer "No keys" of a restore.
    Their words were not checked at a large font size.
19. A drink logged while the phone's clock showed a date long past, such
    as 1970, fills **History** with every day since then, thousands of
    empty ones. Nothing is lost. To delete the drink, scroll to the end
    of History, tap the last day, then the drink, and tap **Delete**.

Not in version 1.1.1:

- Kinds of drinks, such as coffee or tea, charts and statistics.
- UK fluid ounces, litres or cups.
- Reminder hours that cross midnight, or different hours on different
  days.
- Widgets and a watch app.
- Other languages than English.
