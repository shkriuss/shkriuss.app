# Notes

Notes keeps what you write, with simple formatting and files you attach,
and finds it again with search. Everything stays on your phone, with no
account and no network, and every file is encrypted.

## Install it

1. Install it with Obtainium, as [Install with Obtainium](install.md)
   says. In **Filter release titles by regular expression**, type
   `^notes-v`.
2. Check it with AppVerifier, as [Verify with AppVerifier](verify.md)
   says. Its package name is `app.shkriuss.notes`.

Notes needs Android 15 or newer.

## The first start

1. Open Notes. It opens on **Notes**, which says "No notes yet". There
   is no setup and no welcome screen.
2. Tap **New note** to write your first one.

Notes asks for your recovery key only when something needs it: a
backup, a restore, the app lock or sync
([Your recovery key](recovery-key.md)).
Files work without it.

Notes has two places, in a bar along the bottom of the screen: **Notes**
and **Settings**. On a tablet, or a phone on its side, the bar is a rail
along the side. **Back** from Settings goes to Notes.

## Notes

**Notes** lists your notes, the one changed last first.

- With a pinned note, the list has two sections, **Pinned** and **Other
  notes**. Pinned notes come first.
- Each row shows the title, two lines of the text without its marks,
  and when it was last changed, with the number of files: "09:30 · 2
  files" today, "Mon, Nov 16" on another day. A note with no title shows
  its first line as the title. A note with nothing in it shows "Empty
  note".
- Tap a row to open the note. On a phone it opens in place of the list,
  and **Back** goes back. On a tablet it opens beside the list, and its
  row is marked. With none open, that side says "Choose a note."
- Notes keeps 5,000 notes. At 5,000, **New note** says "Notes keeps
  5,000 notes. Delete some to add more."

## Search

1. Type in **Search notes** at the top. The list shows the notes whose
   title, text or file names hold what you typed, as you type.
2. Each row shows the line that matches, with the match in bold, or
   "File: ticket.jpg" for a match in a file's name. You can paste
   several lines: a note matches when its text holds them, and the row
   shows the line where the match starts.
3. Case does not count: "rent" finds "Rent". Nothing else is folded:
   "e" does not find "é".
4. **Back** clears the search. Nothing of a search is stored.

## A note

A note has a **Title** and a **Note**, its text. There is no Save
button: Notes saves by itself a second after you stop typing, at least
every 10 seconds while you type, and when the note closes.

- A new note opens with the keyboard in the text. It is stored only
  once it has a title, a text or a file. A note you leave empty is
  deleted when it closes, unless a file was ever added to it, here or
  on another phone: then it stays as "Empty note", because its files
  may still be on their way.
- A title has at most 200 characters, and a text 100,000. Past that,
  the field keeps what it had and says so under it.
- The menu in the top bar has **Pin** or **Unpin**, and **Delete note**.
  **Delete note** closes the note and says "Note deleted", with
  **Undo**. Its files go with it.
- If a save fails, a line above the title says "Could not save the
  note. Notes tries again." Notes tries at your next change, and when
  the note closes. While the line shows, nothing you typed since the
  last good save is stored. If the note then closes, Notes asks "This
  note is not saved", with **Try again** and **Discard changes**.
  **Back** keeps the note open.

## Formatting

Formatting is made of plain marks in the text, which show as you type.
The marks stay visible, in a lighter colour.

| Type | What you get |
|---|---|
| `# ` at the start of a line | A heading |
| `- ` at the start of a line | A bullet |
| `1. ` at the start of a line | A numbered item |
| `- [ ] ` at the start of a line | A checklist item to do |
| `- [x] ` at the start of a line | A done checklist item, struck through |
| `**bold**` | Bold |
| `*italic*` | Italic |

While you type in the text, a bar above the keyboard has **Heading**,
**Bold**, **Italic**, **Bulleted list**, **Numbered list** and
**Checklist**. Each acts on every line of the selection, or on the line
of the cursor, and a second tap takes the marks away.

- **Enter** at the end of a list item starts the next one: the next
  number, or an empty box. **Enter** on an empty item ends the list.
- Tap the box of a checklist item, `[ ]` or `[x]`, to tick it or open it
  again.

## Files

Tap **Add a file** in the top bar of a note. Android's file picker
opens. Pick one file or several.

- Any kind of file can be added. Notes encrypts each one, with a key of
  its own, and keeps the copy in its own storage. The original stays
  where it was.
- A file has at most 25 MB, a note at most 20 files, and Notes at most
  1 GB of files. Notes tries at most 42 files of one pick. It says which
  files were not added, and why.
- While a file is added, its row says "Adding ticket.jpg", with a bar.
- Notes does not add a file that came incomplete from the app you picked
  it in: "Could not read ticket.jpg. Pick it again." If Notes says so
  each time, save the file on the phone first, and add it from there.
- Each file shows under the text, under **Files**: a small picture for
  an image, its name and its size. Its **More** button has **Save a
  copy** and **Remove**. **Remove** says "File removed", with **Undo**.
- Tap an image to open it. Pinch to zoom, up to 5 times, drag to move
  it, and double tap to zoom in or out.
- **Save a copy** opens Android's file picker. Pick a place: Notes
  writes the file there, decrypted, byte for byte as you added it. A
  copy is the only way a file leaves Notes. It holds everything the
  original held, such as where a photo was taken.

A file that cannot be opened says why in its row:

| The row says | What it means | What you can do |
|---|---|---|
| Not on this phone | The file is not here, for example after a restore of a backup that did not hold it, or while sync has not brought it yet | Wait for sync, or restore a backup that holds the file. If a restore said some files could not be moved in, restore it again. **Remove** removes it, on every phone that syncs |
| Notes cannot open its files now. Open Recovery key in Settings. | The app lock was reset, or a key file is damaged or missing | Open **Recovery key** in Settings |
| This file can no longer be opened | Its key was given up, or it needs another recovery key | **Remove** it |
| This file is damaged | Its stored copy, or its key, is cut or changed | First try to get it back, with the steps below. Then **Remove** it, and add it again |

Before you remove a damaged file, try to get it back:

1. Restore a backup that holds it, if you have one. That can bring the
   file back: a good copy in the backup replaces the damaged one while
   the file's row says "This file is damaged". After Notes was closed,
   open the image, or tap **Save a copy**, once first, so that Notes
   finds the damage again.
2. If it still says so and sync is on, tap **Save a copy** for it on
   your other phones. It may be whole there.
3. Then tap **Remove** here, and add the file again, from that copy or
   from the original.

Keep this order. **Remove** is a newer change than anything in the
backup, so a restore after it does not bring the file back
([What a restore does](backup.md#what-a-restore-does)). With sync on, it
also deletes the file on your other phones and on your server.

## Undo, and deleting for good

When the **Undo** of a deleted note or a removed file ends, because its
message went, another message came, you switched place or Notes left
the screen, Notes deletes it for good: it clears the title, the text,
the file names and keys, and removes the files. What is left is a
marker that something was deleted, with no content.

If an **Undo** cannot be written, for example because the phone is
full, Notes says "Could not change your notes. Try again." and keeps
**Undo** in that message. Tap it again. Nothing is deleted for good
until that message goes.

A message about a file that is still being added, such as "The note was
deleted. The file was not added.", never ends an **Undo**. It waits,
and shows after the message with **Undo** has gone.

## Settings

**Files**: how many files Notes keeps and how much of 1 GB they take,
such as "12 files, 120 MB of 1 GB".

**Backup**: **Make a backup** and **Restore a backup**
([Back up and restore](#back-up-and-restore)).

**Sync**: **Sync with your server**, and **Open Sync** ([Sync](#sync)).

**Security**: **Recovery key** and **App lock**
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

**About**: the version, and **Licences**, which lists everything made by
others that is inside Notes, with its licence.

## Back up and restore

A backup is one file that holds your notes and their files. You choose
where it goes. How backups work for every app is in
[Back up and restore](backup.md).

Make a backup:

1. In **Settings**, tap **Make a backup**.
2. The first time, Notes asks you to set up your recovery key. If Water,
   or another app of the suite, keeps your recovery key on this phone,
   tap **Get the keys from Water**. You type no words
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
   If it has your key but does not keep it, tap **I already have one**
   and enter the same 24 words. Otherwise tap **Create a recovery key**.
3. Android's file picker opens, with a name such as
   `notes-2026-11-24.shkbackup`. Pick a place and tap **Save**.
4. Notes first reads every file and checks that it is whole: "Checking
   your files". If you leave Notes or it locks meanwhile, it waits, and
   goes on when you are back and have unlocked it.
5. Notes writes the backup, reads it again and checks it, with a bar and
   the percent. The screen stays on meanwhile. It says "Backup written",
   and how many notes and files the backup holds.

- Before a backup, Notes deletes for good what is still deleted, so a
  backup never holds a deleted note. If it cannot, no backup is made:
  "Notes could not finish deleting some notes first. Try again."
- A file that is not on this phone, that is damaged, or that the phone
  cannot read, is left out of the backup. The note keeps it, and the
  dialog says how many files are not in the backup. If you see that
  count, keep your older backups: they may still hold the file. Save the
  new backup beside them, not over one of them.
- A file that sync brought before its note is in neither the backup nor
  that count until its note is here: wait for the note before you rely on
  such a backup.
- Version 1.1.1 and older ones did not check the files first, so their
  backups can hold a damaged file as a good one. Make a new backup after
  the update.
- A backup holds all your files, so it is about as large as they are:
  1 GB of files makes a backup of about 1 GB. Writing and checking it
  takes a while. Keep Notes open until it is done. If Android stops
  Notes meanwhile, no backup was made: make it again.

Restore a backup:

1. In **Settings**, tap **Restore a backup**, and pick the file.
2. Notes checks the whole file first. It asks "Restore this backup?",
   with when it was made and how many notes and files it holds.
3. Tap **Restore**, or **Cancel** to change nothing. If some files
   could not be moved in, Notes says so after "Backup restored":
   restore the same backup again to bring them. A file whose bytes the
   backup does not hold comes only by sync, from another backup that
   holds it, or from its original.

For every note and every file, the newest edit stays. A restore cannot
undo a deletion or an edit you made after the backup. Only an edit that
this phone never had, made on a phone whose clock was ahead, can win
over it
([What a restore does](backup.md#what-a-restore-does)). A note you
deleted comes back only if the backup holds a later edit of it, made in
Notes on another phone, and then only with the files that phone added
later. Adding a file, or bringing one back, counts as an edit of its
note.

Restore on a new phone:

1. Install Notes, open **Settings** and tap **Restore a backup**. Notes
   says "Enter your recovery key first".
2. Tap **Enter the words**, and type your 24 words. The file picker then
   opens by itself.
3. Pick the file, and tap **Restore** at the question. Your notes and
   their files are back.

In Notes' backup: every note, with its title, text and pin, every file,
with its name, type, size and key, and the encrypted copy of each file,
and the deleted ones, marked as deleted, with no content. Not in it: the
app lock and its settings, and your recovery key.

## Sync

Sync keeps Notes the same on your phones, through a sync server of your
own and the Sync app of shkriuss.app. Notes 1.0.0 cannot sync, and
cannot allow a phone to join a server: update Notes first. It works as
[in Water](water.md#sync).

1. Set up your recovery key in Notes
   ([Your recovery key](recovery-key.md)). If a phone of yours syncs
   already, enter its 24 words. Sync can join once Notes has the key.
2. Install the Sync app, open it and join your server
   ([Sync](sync.md#before-you-start)).
3. In Notes, open **Settings** and turn on **Sync with your server**. If
   Notes has no recovery key yet, it asks you to create one or to enter
   your 24 words first. Every phone that syncs needs the same 24 words.
4. Do the same on your other phones.

- Your notes and their files sync. Notes locks each note with your
  recovery key before the Sync app takes it, and each file stays
  encrypted with its own key, as it is stored. The server never sees a
  title, a text, a file or a file's name. It can see how long each title
  and text is, how long a file's name and type are together, how large
  each file is, and when something changes, as
  [Privacy](privacy.md#sync-and-your-server) says.
- A deleted note or file goes to your other phones only once its
  **Undo** has ended, already cleared. So the deletion holds none of its
  text, names or files. It replaces the version on the server, and the
  server deletes the file's bytes. A note or file that synced before you
  deleted it was on the server, locked. A server that does not delete
  what it is asked to can keep that version.
- If you change one note on two phones at the same time, the later
  change counts, for the whole note. The other one is lost.
- A note that is open on this phone shows a change from another phone
  at once, unless you have typed something that is not saved yet: then
  what you typed stays, and it is saved over the other change. If the
  other phone deleted the note, it closes instead, and what you typed
  that was not saved yet is lost: at most the last 10 seconds, or, while
  "Could not save the note. Notes tries again." shows, everything since
  the last good save.
- While you type in a note, Notes does not ask Sync to run at once. It
  does when you close the note or leave Notes, and 15 minutes after a
  change was saved if the note is still open then. So a note you leave
  open goes to your other phones within about 15 minutes.
- A file can come before its note, or come later than its record. Until
  its note is here, it shows nowhere, and Sync does not fetch it. Until
  its file is here, its row says "Not on this phone".
- Sync fetches files only while the files on this phone stay within
  Notes' limit of 1 GB. A file past it says "Not on this phone" until
  you remove other files and their **Undo** has ended; then it comes at
  Sync's next run.
- If another phone added a file to a note before you deleted the note
  here, and had not sent it yet, the file goes too, once the note is
  deleted for good. If that phone added a file or changed the note after
  your deletion, before it saw it, the note comes back: adding a file
  counts as a change of its note. Whether a file added before your
  deletion comes back with it depends on which of the two reached your
  phone first; all your phones end the same either way.
- If you bring back a file that is "Not on this phone", for example
  with **Undo** after **Remove**, while another phone deletes it, the
  deletion wins on this phone when it comes: the file goes here too.
  This phone has no copy of the file to send. If a phone that has the
  file brought it back too, the file comes back on every phone once
  that phone syncs.
- If your phone is full while a file comes, the file waits. Sync goes
  on where it stopped at a later run, once there is room.
- If the phone cannot read one of your files, that file waits. Your
  other files and what you write still sync. Update Sync for that: with
  Sync 1.1.0 and older, your other files can wait too, and so can notes
  while Notes compares everything, as after you turned sync on.
- If two of your phones hold different copies of one file, the storage of
  one of them has damaged it. Notes keeps the copy on this phone until it
  has read it, while it is open and unlocked. A good copy stays. A
  damaged one is replaced by the one on your server.
- **Update Notes on all your phones.** A phone with version 1.1.1 or
  1.1.0 does not check its copy first: there, sync can put a damaged copy
  in the place of a good one.
- When Notes has files to move and Sync waits for Wi-Fi, the line under
  the switch says "Files wait for Wi-Fi.". Turn on **Files on mobile
  data** in the Sync app to move them now.
- The line under the switch, **Open Sync**, turning sync off, and a
  recovery key that is not your server's work as
  [in Water](water.md#sync), with "Notes" for "Water".
- Notes itself still has no network permission. The Sync app moves what
  syncs.

## The recovery key and the app lock

- **Recovery key** opens the security screen. Create your 24 words
  there, enter them, get the keys from another app that keeps them, or
  see them again
  ([Your recovery key](recovery-key.md)). If another app of the suite
  already has your recovery key, tap **I have a recovery key** there and
  enter the same words. Use the same words in every app
  ([One key for every app](recovery-key.md#one-key-for-every-app)).
- Files added before the recovery key are encrypted with a key that
  exists only on this phone. Once Notes has your recovery key, it moves
  their keys to it by itself. Until that is done, Notes makes no backup
  and cannot turn on the app lock. If the key of a file is damaged, or
  was given up before you had a recovery key, the move waits. Then try
  to get back the files that are damaged ([Files](#files)). After that,
  remove those that still say "This file is damaged" or "This file can
  no longer be opened".
- Set up the recovery key early if you attach files you need. Without
  it, only the key on this phone opens them, and you can make no backup.
  If a fault of the phone's storage takes that key away, they never open
  again.
- Update Notes if your version is older than 1.1.3. In very rare cases,
  older versions could delete a key themselves, when the phone's storage
  failed for a moment, or gave wrong data, while Notes started
  ([If Notes cannot use its keys](#if-notes-cannot-use-its-keys)).
- **App lock** makes Notes ask for your fingerprint, or your phone's
  PIN, pattern or password, before it shows anything
  ([The app lock](app-lock.md)). It needs the recovery key. Notes shows
  no notifications, so its app lock screen has no choice about them.

## If the file with your notes is damaged

In Notes 1.0.0, Android deletes a damaged file. Notes then starts empty
without a word, and deletes your attached files too. Then only a backup
has them. If you still have that version, make a backup now, then update
Notes ([Back up and restore](#back-up-and-restore)).

Notes keeps your notes in one file on the phone. A fault of the phone's
storage can damage it. Notes then shows "The file with your notes is
damaged" in place of its screens. The file is still on the phone, and
nothing was deleted. Until you choose, you cannot use Notes.

1. Tap **Try again**. Notes checks the file once more. If the fault
   passed, Notes opens as usual.
2. If the same screen comes back, restart the phone, open Notes, and tap
   **Try again** once more.
3. If that does not help, tap **Start empty**, and **Start empty** again
   in the question. Notes closes, opens again, and is empty. The damaged
   file is put aside. It is not deleted. Your attached files are put
   aside with it.
4. In Notes, open **Settings**. Tap **Restore a backup** to bring back
   your latest backup ([Back up and restore](#back-up-and-restore)). Or
   turn sync on again: it is off after this ([Sync](#sync)). What is in
   neither is only in the damaged file.
5. When you have your notes back, delete the damaged file: in
   **Settings**, under **Damaged file**, tap **Delete the damaged
   file**. It holds the notes and the attached files you had until that
   day. You cannot undo this.

If Notes does not open again by itself after step 3, open it yourself.
With the app lock on, you unlock Notes once more.

A fault can also leave that file empty, or take it away. If your
attached files are still on the phone, Notes then shows "The file with
your notes is empty or gone", and the steps are the same. Notes deletes
nothing. But it cannot open the attached files that are left: each one
needs its note, which a backup or sync brings back together with its
files.

A second file often holds your latest changes. Notes moves them into the
first file at each start, before each backup, and each time it clears
what you deleted. If only the second file is left, with changes in it,
Notes shows the same screen, and cannot open it alone either. If that
one is empty or gone too, for example because you changed nothing since
then, Notes shows the same screen, and says "Nothing of it is left on
this phone." **Start empty** then leaves nothing to delete in Settings.

Notes knows that it had the file from a small mark in its own storage.
If a fault takes that mark away too, Notes cannot tell this from its
first start, and starts empty. Notes 1.0.0 makes no such mark. A newer
version makes it at its first start, so it does not notice a file that
was lost before that.

## If Notes cannot use its keys

Notes keeps its keys in a few small files on this phone. A fault of the
phone's storage can damage them or take them away, and in very rare cases
Notes 1.1.2 and older versions could delete a key themselves. The text of
your notes needs none of these keys. You notice it when:

- each file says "Notes cannot open its files now. Open Recovery key in
  Settings.", or
- **Make a backup** ends with "No backup was made" and "Notes cannot use
  its keys now."

First restart the phone and open Notes again. If the fault passed,
everything works as usual. If not, update Notes if there is a newer
version: version 1.1.1 and older ones do not always have a button for the
24 words.

If you had a recovery key, your 24 words bring the keys back:

1. If the phone has no screen lock, set one first: without it, the button
   for the words can be missing. Then, in **Settings**, tap **Recovery
   key**.
2. If the screen says that this phone still keeps the words, and you do
   not find your paper, tap **Show the recovery key** and write them
   down.
3. Tap the button for the words, and type them. It is **Enter the
   words**, **Enter the words to finish**, **Enter the words to repair**
   or **Enter the words to keep it here**. If the screen has **Get the
   keys from** another app, that works too, with no words to type.
4. If the screen says that Notes has no recovery key yet, tap **I have a
   recovery key**, and type your words. Do not tap **Create a recovery
   key**: a new key does not open your old files.
5. Your files open again, and backups work again. If the app lock is off,
   turn it on again.

Only files whose keys Notes was still moving to your recovery key can
stay closed
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

If you do not find the words, look first whether another app of ours can
show them ([See the words again](recovery-key.md#see-the-words-again)).
If no app can, Notes can mostly go on with a new recovery key: tap **I
do not have those words**. Your notes stay. Files that do not open now
then stay closed for good.
[If you no longer have the words](recovery-key.md#if-you-no-longer-have-the-words)
says when that button is missing. Do not clear Notes' storage without the
words: no backup opens without them, so you would lose everything.

If you had no recovery key, the files you had attached never open again.
If the screen behind **Recovery key** has **Give up these files**, tap it
first. Then set up your recovery key. If another app of ours has one, use
the same 24 words
([One key for every app](recovery-key.md#one-key-for-every-app)). The old
files then say "This file can no longer be opened". Remove them, and add
them again from their originals. New files open as usual.

What the screen says in each case, and what to do if a key file is
damaged or cannot be read, is in
[If a key file is damaged or missing](recovery-key.md#if-a-key-file-is-damaged-or-missing).

## TalkBack

- Each note row is one item, such as "Trip, pinned, changed Monday 16
  November, 2 files, Passport, Tickets". It ends with the start of the
  note's text, 1,000 characters at most. Open the note to hear all of
  it. **Pinned**, **Other notes** and **Files** are headings, and so
  are the section headers of Settings.
- The buttons of the formatting bar have their names, and say whether
  they are on for the line of the cursor. On a checklist item, the text
  has the action "Tick" or "Open again".
- TalkBack reads the text as it is stored, marks too, such as "- [ ]".
- Each file row is one item, such as "ticket.jpg, image, 2.4
  megabytes", with the actions "Open" for an image, "Save a copy" and
  "Remove". The image view has "Zoom in" and "Zoom out".
- The progress of a backup reads its percent. Errors, the line of a
  failed save, the messages and "No notes match" are read out.

## Permissions

Notes asks Android for two permissions, and no other:

| Permission | What it is for | Who decides |
|---|---|---|
| Use biometric hardware | To show Android's own prompt for the app lock and your recovery key | Android, at install |
| Hide other apps' windows | To hide other apps' windows over the recovery key screens and the lock screen | Android, at install |

Notes has no network permission, no storage permission and no camera
permission, and shows no notifications. It reaches only the files you
pick. The details are in
[permissions.md](../security/permissions.md#notes-appshkriussnotes).

## Your data

Everything Notes stores stays on your phone, in Notes' own storage,
unless you turn on [sync](#sync). It sends nothing over the network
itself, has no account and tracks nothing. What
it stores, file by file, and what can leave the phone, is in the
[data inventory](../security/data-inventory.md#notes-appshkriussnotes).

A deleted note or file is deleted for good when its **Undo** ends: its
content is cleared and its file removed. In rare cases an old copy of a
few words can stay in Notes' own storage
([Privacy](privacy.md#what-each-app-stores)). A backup you made before
that still holds it. Delete such a backup where you put it. A file of a
deleted note that comes with the time of the note's deletion, or a
later one, is not removed. If a restore brought it, it shows nowhere,
but stays stored and goes into later backups. If sync brought it, only
its record is stored, not its bytes, which stay on the server: a later
backup counts it among the files that are not in the backup. Either
way it stays until a later version of its note comes and brings both
back.

To delete everything: in Android's Settings, open **Apps**, then
**Notes**, **Storage**, and tap **Clear storage**. That also deletes
Notes' keys. A backup then opens only with your 24 words, or
after another app that keeps your recovery key on this phone gives
Notes its keys
([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

With sync on, your notes and files also stay on your server and on your
other phones. A note deleted on another phone is cleared there when its
**Undo** ends, on the server once that phone has synced again, and on
each of your other phones at its next sync after that; a mark that it
was deleted stays.

To delete them everywhere, you delete the whole server. It holds what
every app syncs, not only Notes, and there is no way to delete only
Notes' items from it. So these steps also delete the server's copy of
your drinks, reminders, tasks, budget, meals and photos, and stop sync
for every app. Your apps keep what is on your phones. Before you start,
check that each other app's items are on a phone you keep, or in a
backup, and that no photo in Meals says "Not on this phone".

1. Close the server from the Sync app.
2. In your Cloudflare account, delete the server's Worker, its
   database and its bucket ([Privacy](privacy.md#sync-and-your-server), point 6).
3. On each phone, clear Notes' storage as above.
4. Delete the backup files you made and the copies you saved with
   **Save a copy**, where you put them.

## Known problems

Version 1.1.3 has these known problems and limits.

Not known yet:

1. How TalkBack reads the marks in the text, such as "- [ ]".
2. Whether the keyboard, which is asked not to learn what you type,
   makes long texts too hard to type.
3. How fast the list and a search are with very many very long notes.
   A search reads every title, text and file name. Notes reads them a
   few at a time, so it does not run out of memory, but nobody has
   measured the time on a phone at 5,000 notes with 100,000 characters
   each.
4. Whether TalkBack goes back to the item that opened a dialog or a
   menu, when it closes. Notes does nothing of its own for it.

Limits of files:

5. A file that a restore could not bring shows "Not on this phone".
   If the restore could not move it in, restoring the same backup again
   brings it. If the backup does not hold its bytes, it comes only by
   sync, from another backup that holds it, or from its original.
6. A copy you save holds everything the original held, such as where a
   photo was taken. Notes never reads or changes that.
7. A copy that was cut short, for example because the phone stopped,
   stays where you saved it. Notes cannot tell. Save it again.
8. If a copy fails, Notes deletes nothing in the place you chose. A
   file you chose to replace stays as it was if Notes had not started
   to write it. Otherwise part of the copy, or an empty file, may stay
   there. Notes says so, except for an empty file when your storage app
   does not give its size. Delete it with your files app.

Limits of the app lock:

9. If you choose a time in **Lock the app** and turn the screen off
   from another app, Notes may stay unlocked until that time has passed
   ([The app lock](app-lock.md#when-the-app-locks)).
10. The app lock hides your notes. It does not encrypt their text.
    Android's own encryption protects them, with your screen lock. The
    files are encrypted by Notes as well.

Limits of backups:

11. A restore keeps the newest edit of each note and file. It cannot
    bring back exactly how Notes was on the day of the backup.
12. Some storage apps do not let Notes read a file again right away, or
    hand back an older copy. Notes then says "Backup written, not
    checked". Check such a file with **Restore a backup**, and tap
    **Cancel** at the question.
13. A backup made before you deleted a note still holds that note and
    its files.
14. If Android stops Notes while it writes a large backup in the
    background, no backup was made, and Notes shows nothing about it.
    Make it again, with Notes on the screen. From its next version on,
    Notes says so when you open it again.
15. A restore replaces a damaged file only if Notes has found the damage
    since it was opened: when its row says "This file is damaged"
    ([Files](#files)). Removing the file and restoring again does not
    bring it back, because the removal is the newer edit.
16. Notes reads each file once more while it writes a backup. If the
    phone's storage hands over a wrong byte just then, a damaged copy
    goes into the backup, and Notes does not notice.

Limits of deleting:

17. What a deletion clears can stay in blocks the phone's storage
    keeps, under Android's encryption, out of reach of apps.

Other:

18. When the phone's storage is completely full, a save or an added
    file can fail. What was saved before stays. Free some room on the
    phone.
19. Never type your real recovery words into a preview build of a pull
    request. Use test words.
20. Two dialogs have no screenshot test, because a test cannot reach
    them: "No backup was made" when Notes cannot use its keys, and the
    answer "No keys" of a restore. Their words were not checked at a
    large font size.
21. Where the note has little room, as on a phone held sideways with the
    keyboard open, "Could not save the note. Notes tries again." scrolls
    away with the title. So it is out of sight while you write at the end
    of a long note. "A note has at most 100,000 characters." scrolls
    there too: it stands under the end of the text.
22. If you paste a text in which another app cut an emoji in half, the
    character after the half can change when Notes saves the text. If
    more emoji follow the half directly, they all change, and so does the
    character after them. From its next version on, Notes puts a "?" in
    the place of the half, and everything else stays.
23. If a damaged copy of a file reached your server before a good one,
    sync can bring the damaged copy to a phone that has none. A phone
    that has the good copy keeps it. [Files](#files) says how to get the
    file back from there.
24. A small image can be made on purpose so that it fills the phone's
    memory when it opens. Android then closes Notes, each time you open
    the note. Nothing stored is lost. Before it closes, you have a second
    or two to tap the image's **More** and then **Remove**, or to delete
    the note. From its next version on, Notes no longer opens such an
    image by itself after it was closed twice: its row shows the icon of
    a file, and a tap on it offers **Save a copy** and **Open anyway**.
    That version also shows an image of more than 210 million pixels as a
    file.
25. If a letter is typed and deleted again within about a hundredth of a
    second, it can come back. One that is deleted and typed again so fast
    can be missing. A keyboard can be that fast when it corrects a word
    by itself. You see it in the note at once, and can correct it. From
    its next version on, Notes keeps both as the keyboard left them.
26. After Enter in a list, the mark of the next item can be missing when
    the keyboard ends its word, or types more, within about a hundredth
    of a second. Nothing you type is lost. From its next version on, the
    mark is missing only when the keyboard types more that fast.

Not in version 1.1.3:

- Folders, tags, colours, an order you choose, and a grid.
- Links, tables, code, quotes, nested lists, more heading levels,
  images inside the text, and hiding the marks.
- An undo of typing beyond the keyboard's own, and versions of a note.
- **Open with** another app, sharing a note or a file, taking shares
  from other apps, exporting notes as text files, and printing.
- Taking a photo in Notes, sound, drawing, and renaming a file.
- A trash, a lock for one note, reminders, widgets, tiles, shortcuts,
  and a watch app.
- Other languages than English.
