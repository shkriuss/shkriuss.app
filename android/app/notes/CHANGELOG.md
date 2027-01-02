# Notes changelog

Notes (`app.shkriuss.notes`) keeps what you write, with simple
formatting and files you attach, encrypted on your phone, and finds it
again with search. Its specification is
[docs/apps/notes/spec.md](../../../docs/apps/notes/spec.md).

## Unreleased

- If Notes is closed before a backup or a restore is done, for example
  because you swipe it away or Android stops it in the background, it
  says so when you open it again. Before, nothing said so.
- If a title that you pasted started with an invisible character and a
  space, every backup said "This backup cannot be used" until you found
  it and typed it again. Notes now keeps such a text as you pasted it,
  mends the ones it stored before when it starts, and restores the
  backups that hold one. The same goes for the name of a file. A file
  whose name was left empty is then called "?".
- If another app cut an emoji in half, and you paste that text, Notes puts
  a "?" in the place of the half. Before, the character after it could
  change.
- A small image can be made on purpose so that it fills the phone's memory
  when it opens. Android then closed Notes each time you opened the note
  with it. Now Notes does not open the huge second picture that a small
  photo can hide, and shows an image of more than 210 million pixels as a
  file. If an image still closes Notes twice, Notes no longer opens it by
  itself: a tap on its row offers **Save a copy** and **Open anyway**. We
  know of no such case.
- If your keyboard typed a letter and deleted it again in the same
  instant, the letter came back, and one that it deleted and typed again
  could be missing. Notes now keeps both as the keyboard left them.
- After Enter in a list, the mark of the next item could be missing when
  the keyboard ended its word in the same instant. Now it is missing only
  if the keyboard types more in that instant too. Nothing you type is
  lost.

## 1.1.3 (2027-01-01)

Released as `notes-v1.1.3`.

Update Notes on all your phones. The order does not matter: phones with
this version and with 1.1.2 go on syncing with each other. This version
opens the backups of all older ones. If one of your phones still has a
version older than 1.1.2, update it soon: with sync, it can still put a
damaged copy of an attached file in the place of a good one.

- If the phone's storage gave Notes wrong data for one of its key files
  just as Notes started, Notes could, very rarely, delete a key that it
  still needed. Without a recovery key, the files in your notes then
  never opened again. Now Notes deletes no key for that. We know of no
  such case.
- If the phone cannot read the recovery key that it keeps, and another key
  file of Notes is missing or cannot be read either, Notes now takes your
  24 words when they are right. You can also turn on the app lock while
  the phone cannot read that recovery key. Before, Notes could refuse
  both.
- If a tool gave the phone a language or a calendar that Android's
  settings do not offer, such as Toki Pona or the Chinese calendar,
  Notes closed each time you opened it. Now it stays open.
- If the phone's storage fails and Notes cannot read its keys,
  **Settings** still shows **Backup**, **Sync** and **Security**. The
  row **Recovery key** then says "Could not be read now", and a tap on
  it opens the screen that says what to do. Before, the three sections
  were missing, and nothing said why.
- If another app on your phone starts Notes and sends values along,
  Notes now ignores them. Before, such an app could close Notes at its
  start, or make it open a note. It could not read anything, and with
  the app lock on, that note showed only after you unlocked Notes.
- **Delete note**, **Pin** and **Unpin** no longer get lost without a
  word when the screen of Notes closes right after your tap, while Notes
  is still busy with other work. Only if Android ends Notes itself in
  that moment does the note stay as it was.
- If some files cannot move to your recovery key yet, the message "No
  backup was made" now also tells you to remove the files that can no
  longer be opened. Before, it named only the damaged ones.
- With the app lock off, Notes now opens no key for your files after you
  leave it, until you come back. Before, an image that still waited for
  its turn could open one.

## 1.1.2 (2026-12-29)

Released as `notes-v1.1.2`.

Update Notes on all your phones, and soon if you use sync. If the storage
of one of your phones damaged an attached file, sync can put the damaged
copy in the place of a good one, on each phone that still has an older
version. We know of no such case. After the update, make a new backup:
Notes now checks every attached file first, and says how many it had to
leave out.

- If two of your phones hold different copies of an attached file,
  because the storage of one of them damaged it, sync no longer
  replaces the copy on this phone before Notes has read it. A good
  copy stays. A damaged one is replaced by the one on your server once
  Notes is open and unlocked. Before, a damaged copy could replace the
  good one, for example if one phone was restored from a backup of the
  other. An older version still does that on its own phone, so update
  them all.
- Before it writes a backup, Notes now reads every attached file and
  checks that it is whole: "Checking your files". A file that is damaged,
  or that the phone cannot read, is left out and counted, and the backup
  says to keep your older ones. Before, one file that the phone could not
  read stopped every backup, and an older backup that you saved over was
  lost. A damaged file could go into the backup as a good one.
- A restore now replaces an attached file that Notes found damaged with
  the whole one of the backup. Before, the file could stay damaged.
- If the app that you pick a file in hands over fewer bytes than it
  announced, Notes no longer adds the file: "Could not read ticket.jpg.
  Pick it again." Before, Notes kept the incomplete file without a word.
- Notes now makes sure that files you added are in the phone's storage
  for good before the last file of a pick stops saying "Adding". Before,
  they could be gone if the phone lost its power shortly after.
- If the phone cannot read one attached file, sync no longer stops for
  all your notes and files: that file waits. One case is left with Sync
  1.1.0: if the phone can no longer read a file to its end that sync
  could read before, your other files wait too, and so can notes just
  after you turned sync on. The next version of Sync fixes that.
- If the phone could not look at a stored file for a moment, Notes no
  longer calls it missing or damaged.
- If key files of Notes go missing, for example after a fault of the
  phone's storage, the security screen now always has a button for your
  24 words, and they bring your keys back, also if the files went missing
  before this update. Before, the button was not there if the phone kept
  the recovery key, and Notes could offer to create a new recovery key as
  in a new app. A new key could then close the files you had attached for
  good. The guide says what to do
  ([If Notes cannot use its keys](../../../docs/user/notes.md#if-notes-cannot-use-its-keys)).
- If a key file of Notes is damaged, your 24 words now repair it also
  when no other key file opens. If the phone cannot read a key file any
  more, the security screen says so, and your 24 words make the file
  again. Before, the right words were refused.
- If key files of Notes went missing, or the phone's screen lock was
  removed while the app lock was on, and you no longer have your 24
  words, Notes can now go on with a new recovery key. The security
  screen then has the button **I do not have those words**, and warns
  first. What you typed stays. Files that do not open now then stay
  closed for good. Before, a new recovery key mostly needed clearing
  Notes' storage.
- If the phone loses its key while files still move to your recovery key,
  your 24 words now open the files that had moved, and you can attach
  files again. For the others, the security screen offers **Give up these
  files**: nothing can open them any more. Before, no file opened, also
  after you entered the words.
- If a key file for files is damaged or goes missing while Notes still
  has its key open, Notes now writes the file again by itself. Before,
  the key could be gone once Notes was closed, and without a recovery key
  your files then stayed closed for good. Also, **Give up these files**
  could close files that still opened.
- If the phone fails once to open the recovery key that it keeps, or the
  key file of the app lock, Notes now asks you to try again. Only when
  that fails too does it say that the file is damaged. Before, Notes
  said so at once.
- If the phone keeps another recovery key than the one Notes uses, **Show
  the recovery key** now says that these are not the words of this app.
  You can then enter the words of this app, and the phone keeps those.
  Notes no longer gives another app its keys from the other one. This can
  happen only after key files went missing. Before, Notes showed those
  words as its own.
- If Notes locked while its app lock screen was open, that screen now asks
  for the system prompt again when you come back. Before, it stayed
  without a prompt and without its settings until you closed it and opened
  it again.
- The words of a deleted note now leave the database file for good once
  the **Undo** has ended. Before, an old copy of a few of them could stay
  in a part of the file that Notes no longer uses. Nobody could see it in
  Notes, and it was in no backup and never synced. The first start after
  the update clears what older versions left. A database of more than
  100 MB is left as it is: that takes several hundred notes of the
  greatest length.
- If the phone cannot open or make a file of the database, for example
  because it is full, Notes now says that it could not open your notes.
  Before, Notes could close without a message, also at its very first
  start.

## 1.1.1 (2026-12-28)

Released as `notes-v1.1.1`.

Update Notes soon. In very rare cases, an older version could lose the
keys of your attached files. Without a recovery key, the files then
never open again. The phone's storage had to fail for a moment, just
while Notes started. We know of no such case. The text of your notes
needs none of these keys. If you have no recovery key yet, set one up
after the update, and make a backup: your 24 words then open your files
again, also if the keys on this phone are ever lost.

- If Android could not read the key files for a moment while Notes
  started, Notes could delete one of them, or the keys of the phone that
  open them. Without a recovery key, the files you had attached could
  then never be opened again. The same goes for files whose keys were
  still moving to a recovery key you had just set up. With a recovery
  key, your 24 words bring the keys back. Until then, your files could
  stay closed, Notes could make no backup or no longer keep your
  recovery key, and the app lock could be off without a word. Now Notes
  leaves the keys as they are. If your files or your backups stopped
  working like this, the guide says what to do
  ([If Notes cannot use its keys](../../../docs/user/notes.md#if-notes-cannot-use-its-keys)).
- If you tapped **Start empty** before you had a recovery key, Notes keeps
  the only keys to the attached files that it put aside. If the phone could
  not read a folder for a moment, Notes could delete those keys. Now it
  deletes them only once it is certain that no damaged file is put aside.
- If you had tapped **Start empty** and the phone could not read a folder
  for a moment, Notes could open your notes all the same, and put them
  aside at a later start, with what you added since. Now Notes asks again
  first.
- If the phone has no room left while you set up the recovery key, or
  turn the app lock on or off, Notes now says that it did not work, and
  you can try again. If it cannot tell whether your recovery key is
  stored, it says that, and to keep the paper with your words. Before,
  Notes closed.
- If Android cannot delete what a stopped change of a key file left
  behind, Notes now opens all the same, and tries again at each start.
  Before, Notes closed at each start.
- If another app opens a second screen of Notes over the first, both
  now work as usual. Before, on the second screen or once you were back
  on the first, files that you added could wait, and a note that you
  opened could show none of its attached files, until you left Notes
  and came back.

## 1.1.0 (2026-12-26)

Released as `notes-v1.1.0`.

- If the file with your notes is damaged, Notes no longer deletes it.
  It says so in place of its screens, with two buttons. **Try again**
  checks the file once more. **Start empty** puts it aside with your
  attached files and starts with no notes, so that you can restore a
  backup or turn on sync. Settings then has the section **Damaged
  file**, where you delete it once you no longer need it. Before,
  Android deleted the damaged file, and Notes started empty without a
  word, and then deleted your attached files.
- If you set up the recovery key after **Start empty**, Notes keeps the
  old key of the attached files that were put aside. It deletes that key
  with the damaged file. No version of Notes can open such a file yet.
- If the file with your notes is empty or gone, but your attached
  files or the file with your latest changes are still on the phone,
  Notes says so, with the same two buttons, and keeps what is left.
  Before, Notes started empty without a word and deleted it.
- If nothing is left of any of these files, Notes now says so too, in
  place of its screens, with the same two buttons. It can tell this
  only after it has opened the file with your notes once with this
  version. Before, Notes started empty without a word.
- **Make a backup** over an older backup file now leaves the older
  file as it is when Notes cannot read your notes. Before, Notes
  emptied it first, and you were left with no backup. When a backup
  fails, the message now says to check such a file before you delete
  it.
- In a long note, "Could not save the note. Notes tries again." now
  stays in sight while you write, and so do the words "A note has at most
  100,000 characters." Before, the first scrolled away with the title,
  and the second stood under the end of the text, so you could miss both.
  Where the note has little room, as on a phone held sideways with the
  keyboard open, they still scroll with it.
- If the phone loses its power just after you set up the recovery key,
  the files you attached before now still open. Before, in rare cases,
  they could no longer be opened, for good.
- After "Could not open your notes.", the list, an open note and the
  section Files of Settings try again every two seconds, and show what
  they hold as soon as Notes can read its database. What you typed in
  the open note stays. If the message stays, close Notes and open it
  again. Before, it stayed in the list and in Settings until Android
  stopped Notes, and in an open note until you closed that note, also
  when only one read had failed.
- A file that says "Not on this phone" now comes back when you restore a
  backup that holds it, also if you removed it, or deleted its note,
  after that backup and tapped **Undo**. Before, Notes said "Backup
  restored", but the file did not come back.
- A file that Notes found damaged is ready again once a restore brings
  back its whole file. Before, it still said "This file is damaged",
  without **Save a copy**, until Android stopped Notes.
- In **Licences**, the notices of the AndroidX libraries and of Jetpack
  Compose and Material 3 now say "In Notes:". Before, they said "In
  Tasks:".
- While Notes cannot read whether the app lock is on, and the phone has
  a screen lock, the row **App lock** in Settings now says "Needs
  repair", as the app lock screen does, and the security screen says
  that Notes cannot tell. Before, both said that the app lock is off,
  and Notes opened as if it were.
- With the phone's clock set before 1970 or past the year 9999, a new
  note or file now gets the nearest time that Notes can keep. Before, it
  got the clock's time. Each backup after it said "Backup written", but
  could not be restored: Notes said that it cannot read it.
- At each start, Notes now repairs the notes and files that version
  1.0.0 saved with the phone's clock set before 1970 or past the year
  9999. A time before 1970 becomes 1 January 1970, and a time past the
  year 9999 becomes the time of the repair, so you can still change or
  delete it later. Nothing else in it changes. Then new backups can be
  restored, and sync sends it to your other phones. A backup with such a
  time, made before the repair, still cannot be restored: make a new
  one.
- If you tap **Remove** on a file and then go to Settings while the
  remove waits for other work of Notes, the file is now removed, and
  deleted for good. Before, it could stay in the note without a word.
- While the keys of the files you added before you had a recovery key
  move to that key, the move now waits while Notes is not on the screen
  or is locked, and goes on when you are back. Before, it could load
  the keys of your files again after Notes left the screen.
- That move now also takes a file with it that was still being added
  when you set up the recovery key. Before, the move stopped there. It
  went on only when you came back to Notes, when you made a backup, when
  an **Undo** ended or when Notes started again. A backup you started
  while the file was still being added was not made.
- If Android cannot read one of Notes' key files for a moment, Notes now
  waits until it can. The security screen says that the keys could not
  be read now. It no longer offers **I do not have those words**, which
  starts the setup over with a new recovery key, and turning on the app
  lock stops before it changes anything. Before, starting over could
  replace keys that were still there, so earlier backups no longer
  opened, and turning on the app lock could delete the key of the file
  it could not read. A read of a key file that fails part way is now
  treated the same way. Before, it closed Notes.
- While Notes cannot read for a moment whether this phone keeps the
  recovery key, it no longer says that the phone does not keep it. The
  security screen says that it cannot tell, with **Try again**, and
  **Show the words** asks to try again too. Before, both sent you to
  enter the 24 words. Turning on the app lock says that the phone could
  not read the key it keeps. The list of keys then no longer says "No
  keys yet." either.
- If your recovery key is set up, but this phone cannot keep it just
  then, Notes now says exactly that and lets you try again. If the phone
  may keep it already, Notes says that it cannot tell. Before, it said
  that the keys could not be stored, though the words you had written
  down were valid.
- If a damaged key file must be given up before a recovery key can be
  set up or a stopped setup started over, Notes now says so at once. So
  it does while Android cannot read a key file that the setup needs.
  Before, it said so only after you had written down or typed 24 words.
- If Android cannot read one of Notes' key files just as a backup starts
  to be written, Notes now says "No backup was made". Before, it closed.
- If the phone is locked before Notes has checked the backup it just
  wrote, Notes now says "Backup written, not checked". Before, it said
  "This backup cannot be used", also when the backup was good.
- While the key of files you added before you had a recovery key moves
  to the new key, and Android cannot read the old key file for a moment,
  Notes now keeps that file and its key. It makes no backup, and the app
  lock cannot be turned on, until Android can read it. Before, turning
  on the app lock then deleted the key of those files, and they could
  never be opened again.
- If Notes leaves the screen, or you switch place, while a note you
  deleted or a file you removed waits for other work of Notes to end,
  such as the clean-up at start, its **Undo** now ends then and Notes
  deletes it for good. Before, "Note deleted" or "File removed" could
  still show with **Undo** afterwards.
- The check of a backup, right after it is written and before a
  restore, now also reads what each record holds. A backup with
  something this version of Notes cannot read is found then: "This
  backup cannot be used" after a backup, and "Notes cannot read this
  backup" before the question of a restore. Before, it was found only
  after you tapped **Restore**.
- A search of several lines, pasted, now finds a note whose text holds
  them. The row shows the line where the match starts. Before, no note
  matched.
- A match that goes on past the part of a line that a row keeps is now
  in bold to the end of that part. Before, it was not in bold at all.
- A search that matches very often in very many notes no longer runs
  Notes out of memory, also when you change only its case. A cleared
  search leaves nothing of itself in memory. Before, a row kept a place
  for each match, and the list kept the last search and its matches
  after you cleared the field.
- If **Save a copy** fails, Notes now deletes nothing in the place you
  chose. A file you chose to replace stays as it was if Notes had not
  started to write it. Otherwise part of the copy, or an empty file, may
  stay. Notes says so, except for an empty file when your storage app
  does not give its size. Before, Notes deleted the document, also a
  file you chose to replace, and if that delete failed, Android wrote
  the file's name to the phone's log.
- If a backup fails, Notes now leaves its unfinished file in the place
  you chose, and says to delete it. It is never taken for a backup. The
  message "Notes cannot use its keys now" after a backup now says so
  too. Before, Notes deleted the file, and if that delete failed,
  Android wrote its name to the phone's log.
- If a save fails and you go to Settings, then keep the note open from
  "This note is not saved", Notes now shows the note again with what you
  typed. Before, the note stayed open behind Settings.
- Selected text in a note has a fainter fill, so a ticked checklist item
  stays easy to read when it is selected.
- While Notes is not on the screen, a file that finishes being added no
  longer loads the keys of your files again, and a read of the open
  note's files that runs as Notes leaves stops after the file it reads.
  The open note reads its files' states when you come back.
- Notes no longer asks Android for a picked file's type in a way that
  can write the file's address, which may hold its name, to the phone's
  log.
- If a key file of Notes is damaged so that it cannot tell whether its
  app lock is on, Notes now stays locked until you unlock it with your
  fingerprint or your phone's PIN, pattern or password, and shows
  nothing in the recent apps. The lock screen says why, with a button to
  enter your 24 recovery words. They repair the file and turn the app
  lock off, and Notes says so. The app lock screen shows no setting
  until then. Before, it opened as if the app lock were off. On a phone
  without a screen lock, the app lock cannot be on, and Notes opens.
- If Android cannot read a key file of Notes for a moment, your 24
  recovery words now store nothing, and Notes says "The keys could not
  be stored now. Unlock the phone and try again in a moment." A file
  cannot be added until then. Before, Notes could write new keys over
  that file, and the files already in your notes would never open
  again.
- "No notes match" for a long search now scrolls when it is taller than
  the space under the search field, as at font scale 2.0, and ends above
  **New note**. Before, it was cut off. The list's other states, and
  every empty, loading or error state that does not fit, scroll the same
  way.
- On the security screen, **Open** for the app that keeps the recovery
  key checks that app again when you tap it. If an app signed otherwise
  has taken its place since the screen showed it, nothing opens: such an
  app could ask for your words.
- When another app asks Notes for its keys and Android's key store
  cannot answer for a moment, Notes now says "Try again in a moment".
  Before, it said that it does not keep the recovery key, and sent you
  to enter the 24 words.
- Ready for the Sync app: when Sync asks, Notes can sign that this phone
  may join your sync server. Notes shows the server and asks you to
  allow it. If Notes keeps your recovery key, you confirm with your
  fingerprint or screen lock; if not, you enter the 24 words of its own
  key. Sync gets no keys of Notes and never the words.
- **Sync**, with the Sync app of shkriuss.app. In Settings, **Sync with
  your server** sends your notes, sealed with your recovery key, and
  your files, still encrypted with their own keys, through the Sync app
  to your own server, and takes in what your other phones sent. It is
  off at first. Turning it on asks for the recovery key first if Notes
  has none. A line under the switch says where sync stands, such as
  "Synced today at 14:05.", "Files wait for Wi-Fi." or what to do, and
  **Open Sync** opens the Sync app. A deleted note or file goes only
  once its **Undo** has ended, already cleared. An open note shows a
  change from another phone at once, unless you typed something that is
  not saved yet. Notes asks Sync to run when a note closes, not while
  you type, and 15 minutes after a saved change if the note is still
  open. A file that comes while the phone is full waits, and goes on
  where it stopped once there is room. Notes still has no network
  permission: the Sync app carries what syncs.
- An image with a very long name, at a large font size, keeps most of
  the screen: the name takes at most two fifths of it, and scrolls there.
- A note you leave empty is no longer deleted when it closes if a file
  was ever added to it: it stays as "Empty note", because with sync its
  files may still be on their way from another phone.
- If the storage app that holds a backup file fails in a way it should
  not while Notes opens the file, Notes now says "The backup could not be
  written" or "The file could not be read". Before, Notes stopped, and
  the phone's log could hold the file's name.
- If Notes cannot read its own data while it makes a backup, it now
  says "The backup could not be written". Before, Notes stopped.
- If some files cannot be moved in after a restore, Notes now says
  "Backup restored" with "Some files could not be moved in. Restore the
  same backup again to bring them.", and still wipes what is deleted,
  as after every restore. Before, it said nothing about those files, or
  said "Nothing in Notes has changed" though the notes were restored.
- If Notes cannot list the folder of its files, it no longer makes a
  backup, as when it cannot remove a file that is no longer needed.
  Before, it went on as if the folder were empty.
- If Notes cannot write when it starts, for example because the phone
  is full, it still moves its write-ahead file into its database and
  cuts that file to zero, as at every start. Before, the content of a
  note or file cleared just before Notes stopped could stay in that
  file until a start where Notes could write.
- It does the same when it cannot read its database just after it
  cleared a note or a file. Before, the cleared content could stay in
  that file until Notes cleared the next one, or started again.
- **Undo** now counts from the moment you tap it. Before, a tap was
  lost if Notes was still busy with something else, such as deleting
  another note, and you left Notes or the next message showed: the note
  or the file stayed deleted.

## 1.0.0 (2026-11-26)

Released as `notes-v1.0.0`.

The first release of Notes. How to use it:
[Notes](../../../docs/user/notes.md).

- An **Undo** that cannot be written, for example on a full phone,
  keeps its **Undo**: "Could not change your notes. Try again." shows
  with the button, so you can press it again. Nothing is deleted for
  good until that message goes.
- With no pinned note, the list has no headings, and its first note
  keeps a gap from the search field.
- A row of the list keeps the first 1,000 characters of its note's
  text, and Notes reads notes and file records a few at a time: in the
  list, a search, a backup and the move of the file keys. So very many
  very long notes, or tens of thousands of files, do not use up its
  memory. TalkBack reads a row with those 1,000 characters at most.
- The list and a search are much faster with long notes. A row is made
  from the start of its note's text, not from the whole of it, and a
  search lower-cases each text once. What they show is the same.
- A message about a file that is still being added, such as "The note
  was deleted. The file was not added.", waits while a message with
  **Undo** shows, and shows after it. So it never ends an **Undo**.

- Settings has the sections Files, Backup, Security and About, as in
  Tasks. About shows the version and **Licences**, which lists
  everything made by others that is inside Notes, with its notice and
  its licence.
- **Make a backup** and **Restore a backup**, as in Tasks: the file
  picker, a name such as `notes-2026-11-24.shkbackup`, a check of every
  backup right after it is written, "It holds 42 notes and 12 files",
  the question before a restore, and every answer for a file Notes does
  not take. A backup holds the notes and the records of their files,
  deleted ones too, and the encrypted bytes of each file that is on the
  phone, with data version 1. A restore refuses a record with any value
  outside its limits, and then changes nothing.
- Before a backup, Notes wipes what is still deleted, so a backup never
  holds a deleted note. If it cannot: "Notes could not finish deleting
  some notes first. Try again." A file that is not on the phone or is
  damaged is left out, and the backup says how many: "2 files are not
  on this phone or are damaged, and are not in this backup."
- While a backup, its check or a restore runs, its dialog shows a
  progress bar and the percent, and the screen stays on. The work goes
  on when Notes leaves the screen.
- After a restore, the files move in, and a file of a note that is
  deleted is deleted and wiped. A note this phone deleted comes back
  only with a later edit from another copy of Notes.
- **Recovery key** opens the security screen, and **App lock** the app
  lock screen. A backup, a restore and the app lock ask for the
  recovery key when they first need it, and offer the keys of another
  app of the suite that keeps them. The keys of files added before the
  recovery key move to it then. A key that cannot move stops a backup:
  "Notes cannot move some files to your recovery key yet. Remove the
  files marked damaged, or open Recovery key in Settings."
- With the app lock on, Notes asks for your fingerprint, or your
  phone's PIN, pattern or password, before it shows anything. Its app
  lock screen has no choice about the text of notifications: Notes
  shows none.
- The user guide, [notes.md](../../../docs/user/notes.md).
- The screens: Notes, with search and one note open, the image view,
  and Settings, in a navigation bar on a phone and a rail on a tablet.
  On a phone a note opens in place of the list, with Back; from 840 dp
  it opens beside the list, with its card marked, or "Choose a note."
  shows there. Turning the phone keeps the open note and the **Undo** of
  a snackbar.
- The list: pinned notes first, under **Pinned** and **Other notes**,
  newest first. Each row shows the title, or the first line of the text,
  two lines of the text without its marks, and the last change with the
  number of files: "09:30 · 2 files", or "Mon, Nov 16" before today.
  TalkBack reads a row as one item. **New note** opens a note with the
  keyboard in the text.
- Search, as you type: the title, the text and the names of files, case
  ignored. A row shows the line that matches, or "File: ticket.jpg",
  with the match in bold. A long line whose match is far from its start
  shows from a word a little before the match, after "…", so the match
  stays in sight. "No notes match “rent”." is announced. Back clears
  the search.
- A note: the title and the text, formatted as you type, with the
  formatting bar above the keyboard: heading, bold, italic, bulleted
  list, numbered list and checklist. Bold and italic on a selection
  over several lines mark each line. A tap on the box of a checklist
  item ticks it; TalkBack offers "Tick" or "Open again". The menu has
  **Pin** or **Unpin**, which a new note offers once it has a title, a
  text or a file, and **Delete note**, with **Undo**. A save that
  fails says so above the title, and closing then asks first.
- Files: **Add a file** opens Android's file picker, several files at
  once, and tries at most 42 of one pick. Notes takes from the picker, and writes a copy to, only a
  document of another app, never a path to its own files. Each file
  shows under the text, under the heading **Files**, with a small
  picture for an
  image, its size, or why it cannot be opened, and **Save a copy** and
  **Remove**, with **Undo**. While a file is added, its row says so,
  with a progress bar once its size is known. An image opens in the image view, which zooms
  from 1× to 5×. **Save a copy** writes the file where you choose, under
  "Saving a copy" with a progress bar.
- Settings: **Files**, how many files Notes keeps and how much of 1 GB
  they take, or "Could not open your notes." when they cannot be
  counted.
- Everything Notes stores is in place: notes, with their title, text
  and pin, and the records of their files, in one database on the
  phone; and each file in a file of its own, encrypted with its own
  key.
- The rules of the specification work as plain code, with tests: the
  limits of every value; how a title, a text, a file name and a type
  are kept from what is typed or picked; the marks of the text, the
  formatting bar, Enter at the end of an item and a tap on a box;
  search, which ignores case and nothing else; and the order of the
  list, pinned notes first.
- Saving: a second after the last change, at least every 10 seconds
  while typing goes on, and when the note closes. A new note writes
  nothing until it has a title, a text or a file, and an empty note is
  deleted when it closes. A save that fails changes nothing, and closing
  then asks first.
- Files: added one at a time, also across notes, and only while Notes
  is on the screen and open; at most 25 MB each, 20 per note and 1 GB in
  all. A file whose note was deleted while it was copied is not added.
  Each file shows whether it can be opened, and **Save a copy** writes
  it out byte for byte, or tries to delete a copy that met damage.
- Deleting a note or removing a file offers **Undo**. When the Undo
  ends, the text, the file names and the keys are wiped and the files
  are removed. At every start Notes wipes what a stop left.
- The keys of files added before the recovery key move to it, without
  changing which edit wins in a restore.
- Every screen, dialog and menu of Notes is behind the app lock, and a
  test checks it for each, from now on.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#notes-appshkriussnotes)).
  No notifications, no network, no storage.
- No other app can reach any part of Notes but its screen and the two
  parts of the handover between apps, which give keys only when you
  allow it, as in Water.
