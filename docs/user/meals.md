# Meals

Meals keeps a log of what you eat, meal by meal, with photos if you
want them, and shows each day's meals. Everything stays on your phone,
with no account and no network, and every photo is encrypted. If you
turn on sync, the Sync app carries your meals and photos, locked with
your recovery key, to your own server and your other phones.

## Install it

1. Install it with Obtainium, as [Install with Obtainium](install.md)
   says. In **Filter release titles by regular expression**, type
   `^meals-v`.
2. Check it with AppVerifier, as [Verify with AppVerifier](verify.md)
   says. Its package name is `app.shkriuss.meals`.

Meals needs Android 15 or newer.

## The first start

1. Open Meals. It opens on **Today**, which says "No meals yet today."
   There is no setup and no welcome screen.
2. Tap **Add a meal** to log your first one.

Meals asks for your recovery key only when something needs it: a
backup, a restore, the app lock or sync
([Your recovery key](recovery-key.md)). Photos work without it.

Meals has three places, in a bar along the bottom of the screen:
**Today**, **History** and **Settings**. On a tablet, or a phone on its
side, the bar is a rail along the side. **Back** from History or
Settings goes to Today.

## Today

**Today** lists the meals of today, earliest first.

- Each row shows the meal's first photo, what you ate, and under it the
  kind, the time and the number of photos: "Lunch · 13:05 · 2 photos".
  A meal with no name shows its kind as the title. The note does not
  show.
- Tap a row to open the meal in [the form](#a-meal).
- At midnight, Today moves to the new day.
- Meals keeps 50,000 meals. At 50,000, **Add a meal** says "Meals keeps
  50,000 meals. Delete some to add more."

## History

**History** has one row for each day with a meal, newest first. Days
with no meal are left out.

- Each row shows the first photo of the day, the day, such as "Today",
  "Yesterday" or "Thu, 12 Nov", with its year when it is not this year,
  and under it "3 meals · 2 photos".
- Tap a row to open the day. On a phone it opens in place of History,
  and **Back** goes back. On a wide screen, such as a tablet held
  sideways, it opens beside History. With none open, that side says
  "Choose a day."
- An open day shows its meals as Today does. **Add a meal** there
  starts a meal on that day at 12:00. On today, it starts at the
  current minute.

## A meal

**Add a meal** opens the form, a sheet from the bottom of the screen,
"New meal". A tap on a meal opens it as "Edit meal".

- **Breakfast**, **Lunch**, **Dinner** or **Snack**: a new meal takes
  the kind of its time. From 05:00 to 10:59 it is breakfast, from 11:00
  to 15:59 lunch, from 18:00 to 22:59 dinner, and snack at any other
  time. Tap another to change it.
- **What you ate**: one line, at most 100 characters. It can stay empty.
  The keyboard does not open by itself, so you can take a photo first.
- **Date** and **Time**: a new meal starts today at the current minute.
  A time that has not come yet is refused: "That time has not come
  yet."
- **Photos**: up to 4 ([Photos](#photos)).
- **Note**: as many lines as it needs, at most 500 characters.
- **Save** stores the meal and says "Meal added" for a new one. A meal
  needs only its kind, date and time. **Cancel** closes the form and
  stores nothing.
- If you changed something, or a new meal could not be saved, **Back**,
  a swipe down or a tap outside the form asks "Discard your changes?",
  with **Discard** and **Keep editing**. From its next version on, Meals
  asks also while a photo is still being added. Until then, wait for the
  photo before you go back: a form with no other change closes at once,
  and the photo is not kept.
- **Delete**, on a meal you edit, closes the form and says "Meal
  deleted", with **Undo**. Its photos go with it.
- If a save fails, the form stays as it is and says "Could not save the
  meal. Try again." above its buttons.

The name and the note ask the keyboard not to learn what you type.

## Photos

In the form, tap **Take a photo** or **Choose photos**.

- **Take a photo** starts your phone's camera app. It takes the photo
  and hands it to Meals through a private file that only that camera
  app may write to, while Meals waits for it. Meals itself has no
  camera permission. With no camera app, Meals says "No camera app can
  take a photo. Choose a photo instead."
- If the camera app crashes after it handed over the photo, Meals still
  adds it. For the same reason, a photo can show in the form although
  you left the camera without it: take it out with **Remove**. If the
  camera app hands over an empty file, Meals says "The camera gave no
  photo. Take it again."
- **Choose photos** opens Android's photo picker, for as many photos as
  the meal has room for.
- A meal holds at most 4 photos, and Meals at most 2 GB of photos. A
  photo past either says why it was not added, such as "A meal holds at
  most 4 photos. 2 photos were not added."
- While a photo is made, its square shows a turning circle, and "Adding
  a photo" shows under the buttons. One photo is made at a time.
- Meals keeps each photo shrunk, as a JPEG at most 2,048 pixels on its
  long side, and encrypts it with a key of its own. It keeps nothing of
  the original but its pixels: no place, time or camera details. The
  original stays where it was. An image of more than 200 million pixels
  is refused: "This photo is too large."
- A new photo is stored only when you tap **Save**. **Cancel** or
  **Delete** drops it.
- The **Remove** button at the corner of a photo takes it out of the
  meal. There is no **Undo** for it: **Cancel** keeps the photo.
- Tap a photo to open it over the whole screen, "Photo 2 of 3". Pinch
  to zoom, up to 5 times, drag to move it, and double tap to zoom in or
  out. **Back** goes back to the form.
- **Save a copy**, in the menu of the photo view, opens Android's
  "create document" screen with a name such as
  `meal-2026-12-16-1305-2.jpg`. Pick a place: Meals writes the photo
  there, decrypted, as it keeps it. A copy is the only way a photo
  leaves Meals.

A photo that cannot be opened says why, in its square in the form. A
row then shows no image.

| The photo says | What it means | What you can do |
|---|---|---|
| Not on this phone | The photo is not here, for example after a restore of a backup that did not hold it, or while sync has not brought it yet | Wait for sync, or restore a backup that holds the photo. If a restore said some photos could not be moved in, restore it again. **Remove** removes it, on every phone that syncs |
| Meals cannot open its photos now. Open Recovery key in Settings. | The app lock was reset, or a key file is damaged or missing | Open **Recovery key** in Settings |
| This photo can no longer be opened | Its key was given up, or it needs another recovery key | **Remove** it |
| This photo is damaged | Its stored copy, or its key, is cut or changed | First try to get it back, with the steps below. Then **Remove** it, and add it again |

Before you remove a damaged photo, try to get it back:

1. Restore a backup that holds it, if you have one. That can bring the
   photo back: a good copy in the backup replaces the damaged one while
   the photo says "This photo is damaged". After Meals was closed, tap
   the photo in the form once first, so that Meals finds the damage
   again.
2. If it still says so and sync is on, open the photo on your other
   phones. It may be whole there. Tap **Save a copy** there.
3. Then tap **Remove** here, and add the photo again.

Keep this order. **Remove** is a newer change than anything in the
backup, so a restore after it does not bring the photo back
([What a restore does](backup.md#what-a-restore-does)). With sync on, it
also deletes the photo on your other phones and on your server.

Such a photo still counts in the 4 photos of its meal and in the 2 GB
until you remove it.

If the photo view says "Could not open this photo.", tap **Try again**.
The phone could not read the photo just now. That does not mean that it
is damaged: do not remove it.

## Undo, and deleting for good

When the **Undo** of a deleted meal ends, Meals deletes it for good: it
clears the kind, what you ate, the date, the time and the note, clears
the keys of its photos and removes the photos. What is left is a
marker that something was deleted, with no content. The **Undo** ends
when its message goes: its time runs out, another message comes, you
switch place, or Meals leaves the screen. A photo removed in the form
is deleted for good right after **Save**.

If a delete cannot be written, for example because the phone is full,
Meals says "Could not change your meals. Try again." and nothing is
deleted. If an **Undo** cannot be written, Meals says the same and
keeps **Undo** in that message: tap it again. Nothing is deleted for
good until that message goes.

If Meals stops before it deletes for good, it does so at its next
start.

## Settings

**Photos**: how many photos Meals keeps and how much of 2 GB they take,
such as "310 photos, 160 MB of 2 GB", or "No photos".

**Backup**: **Make a backup** and **Restore a backup**
([Back up and restore](#back-up-and-restore)).

**Sync**: **Sync with your server**, and **Open Sync** ([Sync](#sync)).

**Security**: **Recovery key** and **App lock**
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

**About**: the version, and **Licences**, which lists everything made by
others that is inside Meals, with its licence.

## Back up and restore

A backup is one file that holds your meals and their photos. You choose
where it goes. How backups work for every app is in
[Back up and restore](backup.md).

Make a backup:

1. In **Settings**, tap **Make a backup**.
2. The first time, Meals asks you to set up your recovery key. If Water,
   or another app of the suite, keeps your recovery key on this phone,
   tap **Get the keys from Water**. You type no words
   ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
   If it has your key but does not keep it, tap **I already have one**
   and enter the same 24 words. Otherwise tap **Create a recovery key**.
3. Android's file picker opens, with a name such as
   `meals-2026-12-16.shkbackup`. Pick a place and tap **Save**.
4. Meals first reads every photo and checks that it is whole: "Checking
   your photos". If you leave Meals or it locks meanwhile, it waits, and
   goes on when you are back and have unlocked it.
5. Meals writes the backup, reads it again and checks it, with a bar and
   the percent. The screen stays on meanwhile. It says "Backup written",
   and how many meals and photos the backup holds.

- Before a backup, Meals deletes for good what is still deleted, so a
  backup never holds a deleted meal. If it cannot, no backup is made:
  "Meals could not finish deleting some meals first. Try again."
- A photo that is not on this phone, that is damaged, or that the phone
  cannot read, is left out of the backup. The meal keeps it, and the
  dialog says how many photos are not in the backup. If you see that
  count, keep your older backups: they may still hold the photo. Save the
  new backup beside them, not over one of them.
- A photo that sync brought before its meal is in neither the backup nor
  that count until its meal is here: wait for the meal before you rely on
  such a backup.
- Version 1.0.0 did not check the photos first, so its backups can hold a
  damaged photo as a good one. Make a new backup after the update.
- A backup holds all your photos, so it is about as large as they are:
  2 GB of photos makes a backup of about 2 GB. Keep Meals open until it
  is done. If Android stops Meals meanwhile, no backup was made: make
  it again.

Restore a backup:

1. In **Settings**, tap **Restore a backup**, and pick the file.
2. Meals checks the whole file first. It asks "Restore this backup?",
   with when it was made and how many meals and photos it holds.
3. Tap **Restore**, or **Cancel** to change nothing. If some photos
   could not be moved in, Meals says so after "Backup restored":
   restore the same backup again to bring them.

For every meal and every photo, the newest edit stays. A restore cannot
undo a deletion or an edit you made after the backup. Only an edit that
this phone never had, made on a phone whose clock was ahead, can win
over it
([What a restore does](backup.md#what-a-restore-does)). Adding or
removing a photo counts as an edit of its meal. A form whose meal the
restore deleted closes.

Restore on a new phone:

1. Install Meals, open **Settings** and tap **Restore a backup**. Meals
   says "Enter your recovery key first".
2. Tap **Enter the words**, and type your 24 words. The file picker then
   opens by itself.
3. Pick the file, and tap **Restore** at the question. Your meals and
   their photos are back.

In Meals' backup: every meal, with its kind, what you ate, its date,
time and note, every photo, with its size and key, and the encrypted
copy of each photo, and the deleted ones, marked as deleted, with no
content. Not in it: the photos of a form you have not saved, the app
lock and its settings, and your recovery key.

## Sync

Sync keeps Meals the same on your phones, through a sync server of your
own and the Sync app of shkriuss.app. It works as
[in Water](water.md#sync).

1. Set up your recovery key in Meals, or in another app of the suite
   on this phone ([Your recovery key](recovery-key.md)). If a phone of
   yours syncs already, enter its 24 words. Sync can join only once an
   app on the phone has the key.
2. Install the Sync app, open it and join your server
   ([Sync](sync.md#before-you-start)).
3. In Meals, open **Settings** and turn on **Sync with your server**. If
   Meals has no recovery key yet, it asks you to create one or to enter
   your 24 words first. Every phone that syncs needs the same 24 words.
4. Do the same on your other phones.

- Your meals and their photos sync. Meals locks each meal with your
  recovery key before the Sync app takes it, and each photo stays
  encrypted with its own key, as it is stored. The server never sees
  what you ate, when, a note or a photo. It can see how long each name
  and note is, how large each photo is, and when something changes, as
  [Privacy](privacy.md#sync-and-your-server) says.
- The photos of a form you have not saved do not sync. They go with
  **Save**.
- A deleted meal goes to your other phones only once its **Undo** has
  ended, already cleared. So the deletion holds none of what you ate,
  your notes or your photos. It replaces the version on the server, and
  the server deletes the photos' bytes. A meal or photo that synced
  before you deleted it was on the server, locked. A server that does
  not delete what it is asked to can keep that version.
- If you change one meal on two phones at the same time, the later
  change counts, for the whole meal. The other one is lost.
- If another phone changes a meal while its form is open here, the
  photos that come show in the form at once. **Save** writes only what
  you changed here, so it never brings back what the other phone
  changed in another field. The date and the time count as one field: if
  you change only the time, **Save** also writes the date that this form
  shows. So if the other phone moved the meal, close the form and open
  it again before you change either. If the other phone deleted the
  meal, the form closes, and what you changed in it is lost.
- A photo can come before its meal, or come later than its record.
  Until its meal is here, it shows nowhere, and Sync does not fetch it.
  Until the photo itself is here, it says "Not on this phone".
- Sync fetches photos only while the photos on this phone stay within
  Meals' limit of 2 GB. A photo past it says "Not on this phone" until
  you remove other photos or delete meals and their **Undo** has ended;
  then it comes at Sync's next run.
- If another phone added a photo to a meal before you deleted the meal
  here, and had not sent it yet, the photo goes too, once the meal is
  deleted for good. If that phone added a photo or changed the meal
  after your deletion, before it saw it, the meal comes back: adding a
  photo counts as a change of its meal. Whether a photo added before
  your deletion comes back with it depends on which of the two reached
  your phone first; all your phones end the same either way.
- If **Undo** brings back a meal with a photo that is "Not on this
  phone", while another phone removes that photo from the meal, the
  removal wins on this phone when it comes: the photo goes here too. This phone has no
  copy of the photo to send. If a phone that has the photo brought it
  back too, the photo comes back on every phone once that phone syncs.
- If your phone is full while a photo comes, the photo waits. Sync goes
  on where it stopped at a later run, once there is room.
- If the phone cannot read one of your photos, that photo waits. Your
  other photos and what you write still sync. Update Sync for that: with
  Sync 1.1.0 and older, your other photos can wait too, and so can meals
  while Meals compares everything, as after you turned sync on.
- If two of your phones hold different copies of one photo, the storage
  of one of them has damaged it. Meals keeps the copy on this phone until
  it has read it, while it is open and unlocked. A good copy stays. A
  damaged one is replaced by the one on your server.
- **Update Meals on all your phones.** A phone with version 1.0.0 does
  not check its copy first: there, sync can put a damaged copy in the
  place of a good one.
- When Meals has photos to move and Sync waits for Wi-Fi, the line
  under the switch says "Files wait for Wi-Fi.". Turn on **Files on
  mobile data** in the Sync app to move them now.
- The line under the switch, **Open Sync**, turning sync off, and a
  recovery key that is not your server's work as
  [in Water](water.md#sync), with "Meals" for "Water".
- Meals itself still has no network permission. The Sync app moves what
  syncs.

## The recovery key and the app lock

- **Recovery key** opens the security screen. Create your 24 words
  there, enter them, get the keys from another app that keeps them, or
  see them again
  ([Your recovery key](recovery-key.md)). If another app of the suite
  already has your recovery key, tap **I have a recovery key** there and
  enter the same words. Use the same words in every app
  ([One key for every app](recovery-key.md#one-key-for-every-app)).
- Photos added before the recovery key are encrypted with a key that
  exists only on this phone. Once Meals has your recovery key, it moves
  their keys to it by itself, while Meals is open. Until that is done,
  Meals makes no backup and cannot turn on the app lock, and the
  records of those photos wait to sync. If the key of a photo is
  damaged, or was given up before you had a recovery key, the move
  waits. Then try to get back the photos that are damaged
  ([Photos](#photos)). After that, remove those that still say "This
  photo is damaged" or "This photo can no longer be opened".
- Set up the recovery key early if you keep photos you need. Without it,
  only the key on this phone opens them, and you can make no backup. If
  a fault of the phone's storage takes that key away, they never open
  again.
- **App lock** makes Meals ask for your fingerprint, or your phone's
  PIN, pattern or password, before it shows anything
  ([The app lock](app-lock.md)). It needs the recovery key. Meals shows
  no notifications, so its app lock screen has no choice about them.
  While the camera is open, Meals has left the screen, so what you chose
  in **Lock the app** counts. With **When it leaves the screen**, Meals
  asks when you come back, and then adds the photo. With a time, whoever
  comes back before it has passed is in Meals without the prompt. The
  photo picker opens over Meals, and Meals does not lock behind it:
  whoever closes it is in Meals without the prompt. If the phone's
  screen turns off, Meals locks there too
  ([Pickers](app-lock.md#pickers)).

## If the file with your meals is damaged

Meals keeps your meals in one file on the phone. A fault of the phone's
storage can damage it. Meals then shows "The file with your meals is
damaged" in place of its screens. The file is still on the phone, and
nothing was deleted. Until you choose, you cannot use Meals.

1. Tap **Try again**. Meals checks the file once more. If the fault
   passed, Meals opens as usual.
2. If the same screen comes back, restart the phone, open Meals, and tap
   **Try again** once more.
3. If that does not help, tap **Start empty**, and **Start empty** again
   in the question. Meals closes, opens again, and is empty. The damaged
   file is put aside. It is not deleted. Your photos are put aside with
   it.
4. In Meals, open **Settings**. Tap **Restore a backup** to bring back
   your latest backup ([Back up and restore](#back-up-and-restore)). Or
   turn sync on again: it is off after this ([Sync](#sync)). What is in
   neither is only in the damaged file.
5. When you have your meals back, delete the damaged file: in
   **Settings**, under **Damaged file**, tap **Delete the damaged
   file**. It holds the meals and the photos you had until that day. You
   cannot undo this.

If Meals does not open again by itself after step 3, open it yourself.
With the app lock on, you unlock Meals once more.

A fault can also leave that file empty, or take it away. If your photos
are still on the phone, Meals then shows "The file with your meals is
empty or gone", and the steps are the same. Meals deletes nothing. But
it cannot open the photos that are left: each one needs its meal, which
a backup or sync brings back together with its photos.

A second file often holds your latest changes. Meals moves them into the
first file at each start, before each backup, and each time it clears
what you deleted. If only the second file is left, with changes in it,
Meals shows the same screen, and cannot open it alone either. If that
one is empty or gone too, for example because you changed nothing since
then, Meals shows the same screen, and says "Nothing of it is left on
this phone." **Start empty** then leaves nothing to delete in Settings.

Meals knows that it had the file from a small mark in its own storage.
If a fault takes that mark away too, Meals cannot tell this from its
first start, and starts empty.

## If Meals cannot use its keys

Meals keeps its keys in a few small files on this phone. A fault of the
phone's storage can damage them or take them away. What you wrote in your
meals needs none of these keys. You notice it when:

- each photo says "Meals cannot open its photos now. Open Recovery key
  in Settings.", or
- **Make a backup** ends with "No backup was made" and "Meals cannot use
  its keys now."

First restart the phone and open Meals again. If the fault passed,
everything works as usual. If not, update Meals if there is a newer
version: version 1.0.0 does not always have a button for the 24 words.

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
4. If the screen says that Meals has no recovery key yet, tap **I have a
   recovery key**, and type your words. Do not tap **Create a recovery
   key**: a new key does not open your old photos.
5. Your photos open again, and backups work again. If the app lock is
   off, turn it on again.

Only photos whose keys Meals was still moving to your recovery key can
stay closed
([The recovery key and the app lock](#the-recovery-key-and-the-app-lock)).

If you do not find the words, look first whether another app of ours can
show them ([See the words again](recovery-key.md#see-the-words-again)).
If no app can, Meals can mostly go on with a new recovery key: tap **I
do not have those words**. Your meals stay. Photos that do not open now
then stay closed for good.
[If you no longer have the words](recovery-key.md#if-you-no-longer-have-the-words)
says when that button is missing. Do not clear Meals' storage without the
words: no backup opens without them, so you would lose everything.

If you had no recovery key, the photos you had never open again. If the
screen behind **Recovery key** has **Give up these files**, tap it first.
Then set up your recovery key. If another app of ours has one, use the
same 24 words
([One key for every app](recovery-key.md#one-key-for-every-app)). The old
photos then say "This photo can no longer be opened". Remove them, and
add again those that you still have somewhere else. A photo from **Take a
photo** was only in Meals, unless you saved a copy. New photos open as
usual.

What the screen says in each case, and what to do if a key file is
damaged or cannot be read, is in
[If a key file is damaged or missing](recovery-key.md#if-a-key-file-is-damaged-or-missing).

## TalkBack

- Each meal row is one item, such as "Khachapuri, lunch at 13:05, 2
  photos", with the action "Edit". Each day row of History is one item,
  such as "Yesterday, 3 meals, 2 photos".
- The kind buttons read their names and whether they are chosen.
- In the form, **Photos** is a heading. Each photo is one item, such as
  "Photo 1 of 2", with the action "Open", and its button reads "Remove
  photo 1". "Adding a photo" is read out.
- The photo view reads "Photo 2 of 3", with "Zoom in" and "Zoom out".
- The section headers of Settings are headings. The progress of a
  backup reads its percent. Errors, the line of a failed save and the
  messages are read out.

## Permissions

Meals asks Android for two permissions, and no other:

| Permission | What it is for | Who decides |
|---|---|---|
| Use biometric hardware | To show Android's own prompt for the app lock and your recovery key | Android, at install |
| Hide other apps' windows | To hide other apps' windows over the recovery key screens and the lock screen | Android, at install |

Meals has no camera permission, no network permission and no storage
permission, and shows no notifications. The camera app takes a photo
with its own permission. Meals reaches only the photos you pick, and
the files you pick for a copy, a backup or a restore. The details are
in
[permissions.md](../security/permissions.md#meals-appshkriussmeals).

## Your data

Everything Meals stores stays on your phone, in Meals' own storage,
unless you turn on [sync](#sync). It sends nothing over the network
itself, has no account and tracks nothing. What it stores, file by
file, and what can leave the phone, is in the
[data inventory](../security/data-inventory.md#meals-appshkriussmeals).

A photo you take waits in a private file of Meals, not encrypted, from
the moment the camera app writes it until Meals has made its stored
photo. Then Meals clears that file and deletes it. If Meals stops
before that, its next start deletes it.

A deleted meal is deleted for good when its **Undo** ends: its content
is cleared and its photos removed. In rare cases an old copy of a few
words can stay in Meals' own storage
([Privacy](privacy.md#what-each-app-stores)). A backup you made before
that still holds it. Delete such a backup where you put it. A photo of a
deleted meal that comes with the time of the meal's deletion, or a later one,
is not removed. If a restore brought it, it shows nowhere, but stays
stored and goes into later backups. If sync brought it, only its record
is stored, not its bytes, which stay on the server: a later backup
counts it among the photos that are not in the backup. Either way it
stays until a later version of its meal comes and brings both back.

To delete everything: in Android's Settings, open **Apps**, then
**Meals**, **Storage**, and tap **Clear storage**. That also deletes
Meals' keys. A backup then opens only with your 24 words, or after
another app that keeps your recovery key on this phone gives Meals its
keys
([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).

With sync on, your meals and photos also stay on your server and on
your other phones. A meal deleted on another phone is cleared there
when its **Undo** ends, on the server once that phone has synced again,
and on each of your other phones at its next sync after that; a mark
that it was deleted stays.

To delete them everywhere, you delete the whole server. It holds what
every app syncs, not only Meals, and there is no way to delete only
Meals' items from it. So these steps also delete the server's copy of
your drinks, reminders, tasks, notes, files and budget, and stop sync
for every app. Your apps keep what is on your phones. Before you start,
check that each other app's items are on a phone you keep, or in a
backup, and that no file in Notes says "Not on this phone".

1. Close the server from the Sync app.
2. In your Cloudflare account, delete the server's Worker, its
   database and its bucket ([Privacy](privacy.md#sync-and-your-server), point 6).
3. On each phone, clear Meals' storage as above.
4. Delete the backup files you made and the copies you saved with
   **Save a copy**, where you put them.

## Known problems

Version 1.0.1 has these known problems and limits.

Not known yet:

1. Which camera apps work. Android starts only a camera app that came
   with the system for **Take a photo**: on GrapheneOS, its own Camera.
   A camera app that gives back only a small preview adds nothing.
2. How fast Today and History are with thousands of photos. Each row
   with a photo decrypts and shrinks it each time it shows. Nobody has
   measured it on a phone.
3. Whether TalkBack goes back to the item that opened a sheet or a
   dialog, when it closes. Meals does nothing of its own for it.

Limits of photos:

4. Meals keeps photos shrunk, at most 2,048 pixels on their long side.
   It never keeps the original, and the wide colours of some cameras
   are lost.
5. If Android stops Meals while the form or the camera is open, the new
   photos of the form are lost. When the form comes back, it says
   "Meals was stopped, so the new photos were not kept. Add them
   again."
6. A photo that a restore could not bring shows "Not on this phone".
   If the restore could not move it in, restoring the same backup again
   brings it. If the backup does not hold its bytes, it comes only by
   sync, or from another backup that holds it.
7. A copy that was cut short, for example because the phone stopped,
   stays where you saved it. Meals cannot tell. Save it again.
8. If a copy fails, Meals deletes nothing in the place you chose. Part
   of the copy may stay there. Meals says so: delete it with your files
   app.

Limits of the app lock:

9. If you choose a time in **Lock the app** and turn the screen off
   from another app, Meals may stay unlocked until that time has passed
   ([The app lock](app-lock.md#when-the-app-locks)).
10. The app lock hides your meals. It does not encrypt what you wrote.
    Android's own encryption protects it, with your screen lock. The
    photos are encrypted by Meals as well.

Limits of backups:

11. A restore keeps the newest edit of each meal and photo. It cannot
    bring back exactly how Meals was on the day of the backup.
12. Some storage apps do not let Meals read a file again right away, or
    hand back an older copy. Meals then says "Backup written, not
    checked". Check such a file with **Restore a backup**, and tap
    **Cancel** at the question.
13. A backup made before you deleted a meal still holds that meal and
    its photos.
14. If Android stops Meals while it writes a large backup in the
    background, no backup was made, and Meals shows nothing about it.
    Make it again, with Meals on the screen.
15. A restore replaces a damaged photo only if Meals has found the damage
    since it was opened: when the photo says "This photo is damaged"
    ([Photos](#photos)). Removing the photo and restoring again does not
    bring it back, because the removal is the newer edit.
16. Meals reads each photo once more while it writes a backup. If the
    phone's storage hands over a wrong byte just then, a damaged copy
    goes into the backup, and Meals does not notice.

Limits of deleting:

17. What a deletion clears can stay in blocks the phone's storage
    keeps, under Android's encryption, out of reach of apps.

Other:

18. A keyboard can ignore the request not to learn what you type.
19. When the phone's storage is completely full, a save or an added
    photo can fail. What was saved before stays. Free some room on the
    phone.
20. If you swipe the form away while it saves, and that save fails, the
    form opens again at its top. On a phone held sideways, or with a long
    note, "Could not save the meal. Try again." is then out of sight:
    scroll down to see it. From its next version on, Meals scrolls there
    for you. If you open another form before that save fails, Meals does
    not say that the first save failed. What you typed in it, and its new
    photos, are not kept. The same can happen if Android stops Meals
    while the form saves, and you open another form right after Meals
    starts again.
21. Never type your real recovery words into a preview build of a pull
    request. Use test words.
22. No accessibility checks run on an emulator for Meals. A TalkBack
    pass on a phone stands in for them.
23. A message that shows while a meal's form is open, such as "Meals
    cannot read this photo.", covers the bottom of the form, with
    **Save** and **Cancel**. Wait a few seconds until it goes.
24. If "Could not open your meals." stays for more than a few seconds,
    swipe Meals away in the list of recent apps, and open it again.
25. If you paste a text in which another app cut an emoji in half, the
    character after the half can change when Meals saves the text. If
    more emoji follow the half directly, they all change, and so does the
    character after them. From its next version on, Meals puts a "?" in
    the place of the half, and everything else stays.
26. Another app can open a second screen of Meals over the first. If you
    then tap **Take a photo** in a form on each, both cameras write into
    the same file. A photo can get lost, or show in the other form. Meals
    says "The camera gave no photo. Take it again." Use one camera at a
    time. Photos that a form or a meal already shows are safe. From its
    next version on, Meals gives each camera a file of its own, and each
    form gets its own photo.
27. If a damaged copy of a photo reached your server before a good one,
    sync can bring the damaged copy to a phone that has none. A phone
    that has the good copy keeps it. [Photos](#photos) says how to get
    the photo back from there.

Not in version 1.0.1:

- Calories, nutrients, portions, a food database, barcodes, goals and
  charts.
- Recipes, a meal plan, a shopping list, favourites, and adding a meal
  again.
- Search, tags, ratings, places, and the time zone of a meal.
- Reminders.
- The original photo, editing a photo, video, and swiping between
  photos.
- **Open with** another app, sharing, taking shares from other apps,
  and export.
- Widgets, tiles, shortcuts, a watch app, and other languages than
  English.
