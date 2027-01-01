# Back up and restore

A backup is one file that holds everything one app has stored. You choose
where the file goes. You can restore it later, on the same phone or on
another one.

Water, Reminders, Tasks, Notes, Budget and Meals make backups.

Where the buttons are: open the app's **Settings**. Under **Backup** are
**Make a backup** and **Restore a backup**. Later apps have the same two
buttons in their settings.

## What you need

- The app, set up with your recovery key. The recovery key is the 24
  words you wrote down. A backup is locked with a key made from them.
  If the app has no recovery key yet, it asks you to set it up when you
  make your first backup ([Recovery key](recovery-key.md)).
- A place for the file. It can be the phone's storage, a USB stick, or
  any storage app that shows up in Android's file picker.
- For a restore: the same app, and the recovery key the backup was
  made with: its 24 words, or an app of the suite on this phone that
  already holds it.

The apps ask for no storage permission. They can only reach the one file
you pick.

## What a backup is

1. One file per app. Each app makes its own backup.
2. The file is locked on your phone before it leaves the app. Only your
   recovery key opens it.
3. **Nobody can open a backup without your recovery key.** Not the
   people who make the apps, and not the place where the file is stored.
   An app that already holds the keys of your recovery key on this
   phone opens it without the words. On a new phone, or after the app's
   storage was cleared, the app needs the 24 words, or its keys from
   another app of the suite that keeps your recovery key on that phone
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
   If you lose the words and every phone whose apps hold your recovery
   key, the backup is lost too
   ([Recovery key](recovery-key.md#what-it-is)).
4. Inside are the app's records and its files. Records you deleted are
   inside too, marked as deleted, so that a restore does not bring them
   back by mistake.

What is not in a backup:

- Your recovery key. It is never written into a backup. A phone can
  keep a copy of it behind your fingerprint or your PIN, in the app's
  own storage, to [show you the words again](recovery-key.md#see-the-words-again).
- The app lock.
- Files that are not on this phone. If the app knows of files that it
  has not fetched to this phone, it cannot put them in. It tells you how
  many files are not in the backup. In Notes, a file that sync brought
  before its note is in neither the backup nor that count until its
  note is here, and in Meals, a photo that came before its meal.
- In Notes from version 1.1.2 on, and in Meals from version 1.0.1 on:
  files and photos that are damaged on this phone, or that it cannot
  read. The app reads and checks every file before it writes the backup,
  and counts those it leaves out. Keep your older backups then: they may
  still hold them.

Which settings of each app are in its backup: each app's own guide says
so. For Water, see [Back up and restore](water.md#back-up-and-restore) in
its guide. For Reminders, see
[Back up and restore](reminders-app.md#back-up-and-restore) in its
guide. For Tasks, see [Back up and restore](tasks.md#back-up-and-restore)
in its guide. For Notes, see
[Back up and restore](notes.md#back-up-and-restore) in its guide. For
Budget, see [Back up and restore](budget.md#back-up-and-restore) in its
guide. For Meals, see [Back up and restore](meals.md#back-up-and-restore)
in its guide.

What the file shows to anyone who has it, without the words:

- Which app it is from.
- A short name of your recovery key. It is not secret and opens nothing.
- How large it is.

## Make a backup

1. Open the app's settings and tap **Make a backup**.
2. If the app has no recovery key yet, it says "Set up your recovery key
   first". If another app of the suite keeps your recovery key on this
   phone, tap **Get the keys from** that app, for example **Get the keys
   from Water**. You type no words
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
   Otherwise tap **Create a recovery key**, or **I already have one** if
   you have the 24 words of another app of the suite. When that is done,
   the app goes on by itself.
3. Android's file picker opens. Choose a folder.
4. The app suggests a name, for example `water-2026-11-12.shkbackup`.
   You may change it.
5. Tap **Save**.
6. Wait. The app says "Writing the backup" and then "Checking the
   backup". An app with files, such as Notes or Meals, shows a bar and
   the percent, and keeps the screen on until it is done. Notes, from
   version 1.1.2 on, checks your files first: "Checking your files".
   Meals does the same with your photos from version 1.0.1 on:
   "Checking your photos". Stay in the app meanwhile. If you leave it,
   or it locks, the check waits until you are back and have unlocked it.
7. The app says **Backup written**, and how many records the backup
   holds. In Water: "The backup is written and checked. It holds 42
   drinks." If some files are not in this backup, an app with files says
   how many.

**The app checks every backup by itself.** Right after it has written
the file, it reads the file again, from the first byte to the last. It
checks that the file is whole, that it is a backup of this app, that
your recovery key opens it, and that the app can read every record in
it. A backup that cannot be restored is then found on the day you make
it. You do not have to ask for the check.

| The app says | What it means | What to do |
|---|---|---|
| Backup written | The file is written and passed the check. | Nothing. |
| This backup cannot be used | The file was written, but the app could not read it back as a whole backup that it can restore. | Make the backup again, in another place. Delete the file that cannot be used. If an app says so every time, see [Known problems](#known-problems). |
| Backup written, not checked | The file is written. The storage app did not let the app read it again, or it gave back another file, such as an older copy. Or the phone was locked before the check ended. | To check it: tap **Restore a backup**, pick the file, and tap **Cancel** when the app asks. |
| The backup could not be written | Writing failed, for example because the storage is full. | Make room, or choose another place, and try again. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with **Restore a backup** first. |
| The backup was not finished | The app was closed before the backup was done, for example because you swiped it away or Android stopped it. It says so when you open it again. | Make the backup again. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with **Restore a backup** first. |
| No backup was made | The app cannot use its keys now. | Open **Recovery key** in the app's settings, then try again. An unfinished file is never taken for a backup, and you can delete it. If you saved over an older backup, check that file with **Restore a backup** first. |
| No backup was made, "cannot move some files to your recovery key yet" or "some photos" | An app with files or photos has some whose keys could not move to the recovery key yet. | First try to get back the ones that are damaged, with the steps in the guide of [Notes](notes.md#files) or [Meals](meals.md#photos). Then remove those that are still damaged or can no longer be opened, or open **Recovery key** in the app's settings. |
| The backup could not be written, "could not finish deleting some notes first", "some entries or categories first" or "some meals first" | Notes, Budget or Meals could not first delete for good what you deleted, so that no backup holds it. | Try again. |

The apps say "The backup was not finished" from their next version on.
Until you tap **OK**, an app then also says at each start how the last
backup or restore ended. If one failed and you did not tap **OK**, it says
that it was not finished. An older version says nothing after it was
closed: if you did not see **Backup written**, make the backup again. In
an older version of Water, Reminders or Tasks, do not tap a reminder of
that app while it writes a backup: that can end the backup too.

If you saved over an older backup and no new one was made, the older one
may still be whole: when an app cannot read its own data, it stops
before it touches the file. Check the file before you delete it.

To check an older backup file: tap **Restore a backup**, pick the file,
and read what the app says. If it asks "Restore this backup?", the file
is whole, your recovery key opens it, and the app can read every record
in it. Tap **Cancel**, and nothing changes.

## Restore a backup

1. Install the app.
2. Open the app's settings and tap **Restore a backup**.
3. If the app has no recovery key yet, it says "Enter your recovery key
   first". Tap **Enter the words** and type the 24 words the backup was
   made with. Or, if another app of the suite on this phone keeps that
   recovery key, tap **Get the keys from** that app, for example **Get
   the keys from Water**. A new recovery key cannot open an old backup.
   When that is done, the app goes on by itself.
4. Android's file picker opens. Choose the backup file.
5. The app reads and checks the whole file first: "Checking the
   backup". Until the whole file has passed, nothing in the app changes.
6. The app asks **Restore this backup?** It says when the backup was
   made and how many records it holds, in Water for example "Made on 13
   November 2026, 14:05. It holds 42 drinks." **Cancel** changes
   nothing.
7. Tap **Restore**. The app takes the records and files, and says
   **Backup restored**. If the file changed since the question, for
   example because a storage app synced a newer backup into it, the app
   changes nothing. It checks that file as in step 5, then asks again,
   with what the file holds now.

A restore needs free room on the phone for about the size of the backup.

After a restore, Water's reminders follow the restored settings at once.
If reminders are on in the backup and this phone does not allow Water's
notifications, the reminder line on **Today** says so, with a button:

- **Allow**, if Water has not asked on this phone yet. Tap it, and
  answer the question.
- **Open settings**, if you said no before, or turned **Drink
  reminders** off in Android's settings. Tap it, and turn on Water's
  notifications and **Drink reminders** there.

After a restore in Reminders, each reminder the restore took counts from
that moment: a time that passed before the restore does not show late.
On the night the clocks go back, after a restore in the hour that
repeats (02:00 to 03:00 in Central Europe), a reminder whose time in
that hour already went by once can show at once as "Missed"
([Reminders' known problems](reminders-app.md#known-problems), point 8).
Its snooze ends, and its notification goes. If this phone does not
allow Reminders' notifications, and a reminder is still to come,
**Upcoming** says so, with **Allow** or **Open settings** as in Water.
A one-time reminder whose time passed before the restore goes to
**Past** without showing.

After a restore in Tasks, each task the restore took counts from that
moment, as in Reminders: a reminder time that passed before the restore
does not show late. On the night the clocks go back, after a restore
in the hour that repeats (02:00 to 03:00 in Central Europe), a task
whose time in that hour already went by once can remind at once as
"Missed"
([Tasks' known problems](tasks.md#known-problems), point 7). Its snooze
ends, and its notification goes. If this phone does not allow Tasks'
notifications, and a task has a reminder still to come, **Today** says
so, with **Allow** or **Open settings** as in Water.

After a restore in Notes, the files of the backup move in. A file that
says "Not on this phone" comes back if the backup holds it, also if you
removed it after the backup and tapped **Undo**. From version 1.1.2 on,
so does a file that says "This file is damaged"
([Files](notes.md#files)). In Meals, a photo that says "This photo is
damaged" does too, from version 1.0.1 on ([Photos](meals.md#photos)). A
file of a note that is deleted, and older than the deletion, is deleted
for good, as at every start of Notes. A file with the deletion's time or
a later one stays: it shows nowhere, but stays stored and goes into
later backups, until a later version of its note comes
([Your data](notes.md#your-data)). Meals does the same with the photos
of a deleted meal ([Your data](meals.md#your-data)), and Budget with the
limits of a deleted category ([Your data](budget.md#your-data)).

## What a restore does

For every record, the newest edit wins. Newest means the time that the
clock of the phone that made the edit gave it. A change on this phone
always gets a later time than every version this phone held. So only an
edit that this phone never had can win over a later change here, when
the clock of the phone that made it was ahead.

- A record that is in the backup and not in the app is added.
- A record that is in both: the one that was changed last stays.
- A record that is in the app and not in the backup stays as it is.
- Restoring the same backup twice changes nothing the second time.

**A restore cannot undo a deletion or an edit that you made after the
backup.** The later change is the newer edit, so it stays. Only an edit
that this phone never had, made on a phone whose clock was ahead, can
win over it. If you deleted
something by mistake after your last backup, restoring that backup into
the same app does not bring it back.

Into an app with no data, for example on a new phone, a restore gives
you exactly what the backup holds.

## If the app does not take a file

| The app says | What it means | What to do |
|---|---|---|
| Not a backup | The file is something else, for example a photo. | Pick the backup file. |
| Made by a newer version of the app | The backup comes from a newer version than the one on this phone. | Update the app, then restore. |
| Backup of another app | For example a backup of Notes picked in Water. | Open the app the backup is from. |
| Needs another recovery key | The backup was made with other recovery words than this app has. The app shows the short name of the key the backup needs. | Restore it in an app that is set up with those words. |
| No keys | The app is not set up with a recovery key yet, or the phone was locked. | Set up the recovery key, unlock the phone, and try again. |
| Damaged or changed | The file is cut short or was changed. | Use another copy of the backup. |

In every one of these cases, nothing in the app has changed.

If the app was closed after you tapped **Restore** and before the restore
was done, it says **The restore was not finished** when you open it
again, from its next version on. Restore the same backup again: for every
record, the newest edit stays.

Three more, when something goes wrong on the phone. Nothing in the app
has changed after these either:

| The app says | What it means | What to do |
|---|---|---|
| The file could not be read | Reading the file failed, for example because the storage was taken out. | Try again. |
| Not enough room on the phone | The app could not put the backup aside before the restore, or could not write what the backup holds. | Free room for about the size of the backup, then try again. |
| The app cannot read this backup | The file is a whole backup, but holds something this version of the app cannot read. | Update the app, then try again. See also [Known problems](#known-problems). |

## Keep your backups safe

1. Keep more than one backup, and keep one somewhere else than on the
   phone.
2. Keep the paper with your 24 words safe, and not in the same place as
   your only backup.
3. An older backup stays a good backup. The app cannot tell you whether
   a newer one exists.
4. You may rename a backup file. The app does not look at the name.
5. Android's own backup is turned off for these apps. A backup file
   that you make yourself is the only backup.

## Known problems

1. **Water and Reminders: a record whose ID is not of the form the app
   makes.** The apps never make such a record. Water 1.0.2, Reminders
   1.0.1 and their older versions took one from a backup made with your
   own keys, outside the apps. Later versions refuse such a record, as
   any record they cannot read. While the phone holds one, deleted or
   not:
   - each backup the app makes says "This backup cannot be used";
   - a backup that holds it cannot be restored: the app says that it
     cannot read this backup;
   - your other phones skip it in sync.

   Deleting the record does not help: a deleted record stays in the
   app, marked as deleted.
2. **Tasks: a backup of Tasks 1.0.0 with a list or a task whose ID is
   not of the form Tasks makes.** Tasks never makes such a list or
   task. Tasks 1.0.0 took one from a backup made with your own keys,
   outside the apps. Later versions refuse it in a backup, so a backup
   that Tasks 1.0.0 made, and that holds one, cannot be restored: the
   app says that it cannot read this backup. On the phone, your lists
   and tasks stay. When the new version starts, it gives each such list
   and task that is not deleted a copy with a new ID, and deletes the
   old one. The copy keeps its name, or its title, dates and reminder,
   and its place on the screens. A reminder of the old task that is on
   screen goes, and does not show again. The old ones, and those of
   this kind that were deleted before, stay on the phone, marked as
   deleted, but go into no backup and no sync. A list or task that
   breaks a limit of Tasks, such as a title over 200 characters, is not
   copied.
   Open Tasks once after the update, then make a new backup: it can be
   restored, unless Tasks holds such a list or task that is not
   deleted. If two of your phones held the same list or task, each
   makes its own copy. After sync, or a restore of the other phone's
   backup, you have it twice.
3. **Reminders, Tasks, Notes, Budget and Meals: a text that starts with
   an invisible character.** A name, a title or a note that you copied
   from a file or a web page can start with one. If a space follows it,
   the app stores that text with a space at its start. If nothing
   follows it, a name or a title that must not be empty is stored empty.
   From then on each backup says "This backup cannot be used", and your
   other phones skip that one in sync. To mend it, open it, delete the
   text, type it again and save. Do not delete a reminder, a task or a
   list for this: the app keeps the title or name of a deleted one, and
   you can no longer open it. In Notes, remove a file with such a name.

   From their next versions on, these apps keep such a text as you
   pasted it. When they start, they mend the texts that are stored
   already, and one that is empty but needs a name is then called "?".
   They also restore the backups that hold such a text.
