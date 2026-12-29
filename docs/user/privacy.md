# Privacy

What the apps of the suite store, what leaves your phone, and what nobody
else sees. In plain words.

The same, file by file and checked against the code, is in the
[data inventory](../security/data-inventory.md). Every permission of
every app is in [Permissions](../security/permissions.md).

## In short

- **No account.** You never sign up and never sign in.
- **No tracking.** No analytics, no ads, no crash reports, no
  advertising ID, and no Google Play services. The apps do not count or
  report how you use them.
- **No network in the data apps.** Every app that holds your data has no
  permission to use the network. Android does not let such an app reach
  the internet, and the build of each app fails if it asks for that
  permission.
- **Your data stays on your phone**, in each app's own storage, which
  Android encrypts with your screen lock. It leaves the app only when
  you make a backup, when you save a copy of a file in Notes or of a
  photo in Meals, which is not locked, when a reminder shows in a
  notification, or when you turn on sync, locked ([What leaves your phone](#what-leaves-your-phone)).

## What each app stores

If the file with an app's data is damaged and you tap **Start empty**,
the app puts that file aside and keeps it, in its own storage. It holds
what the app held until then, also what was deleted but not yet cleared.
It goes when you delete it in the app's Settings, under **Damaged
file**, or clear the app's storage. Water, Reminders, Tasks, Notes and
Budget do this from version 1.1.0 on, and Meals in every version. In
older versions of the first five, Android deletes a damaged file, and
the app starts empty. So update the app.

In Notes, Budget and Meals, what you delete is cleared from that file
once its **Undo** ends. In rare cases an old copy of a few words can stay
in the file. The app shows that copy nowhere. It is in no backup and is
not synced. Notes clears such copies too, from version 1.1.2 on, Meals
from version 1.0.1 on, and Budget from its next version on. After that,
one can stay only while the file is larger than 100 MB, while the phone
is nearly full, while the file has a fault, or after the app stopped
three times in a row while it cleared the file.

### Catalog

Catalog is a gallery of the design components, for development. It
stores nothing.

### Water

Water is released ([Apps](apps.md)). On your phone, it stores:

- your drinks: the amount, the day and the time of each;
- your daily goal, and the day each goal counts from;
- your settings: the unit, the three quick amounts, and the reminders;
- the times of its reminders, for example when the last one showed;
- the settings of its app lock;
- whether sync is on, and where it stands: numbers and record IDs, no
  amount and no time of a drink;
- its keys. Android's Keystore holds the main keys, in the phone's
  secure hardware where it has some, and they cannot be read out. The
  other keys are stored only locked by those.

It stores no name, no text you write, no location and no health data
from other apps. A deleted drink stays as a marked row until you clear
Water's storage.

### Reminders

Reminders is released ([Apps](apps.md)). On your phone, it stores:

- your reminders: the title, the date, the time, the repeat and the days
  of the week of each;
- for each reminder, times only: when it was last dealt with, the end of
  a snooze, and the times of its alarm and its notification;
- the settings of its app lock;
- whether sync is on, and where it stands: numbers and record IDs, no
  title;
- its keys, kept as Water's are.

The titles are text you write. Reminders keeps them in its own storage,
on one line and without spaces at either end. A deleted reminder stays
as a marked row, with its title, until you clear Reminders' storage.
Backups you make after the deletion hold it too, marked as deleted.
Clearing the storage does not change backup files you already made:
delete those where you put them. Reminders stores no name, no location
and no data from other apps.

Your keyboard sees what you type into a title, as in any app. Reminders
asks it not to learn the words of a title, so that it does not keep them
or suggest them in other apps. A keyboard can ignore this.

### Tasks

On your phone, Tasks stores:

- your lists, with their names;
- your tasks: the title, the list, the due date, the repeat, the days of
  the week, the day the repeat counts from, the reminder time, and when
  each was done;
- for each task with a reminder, times and numbers only: when its
  reminder was last dealt with, the end of a snooze, and the times of
  its alarm and its notification;
- the settings of its app lock;
- whether sync is on, and where it stands: numbers and record IDs, no
  title and no name of a list;
- its keys, kept as Water's are.

The titles and the names of lists are text you write. Tasks keeps them
in its own storage, on one line and without spaces at either end. A
deleted task stays as a marked row, with its title, and a deleted list
with its name, until you clear Tasks' storage. Backups you make after
the deletion hold them too, marked as deleted. Clearing the storage does
not change backup files you already made: delete those where you put
them. Tasks stores no name of yours, no location and no data from other
apps.

Your keyboard sees what you type into a title or the name of a list, as
in any app. Tasks asks it not to learn those words, so that it does not
keep them or suggest them in other apps. A keyboard can ignore this.

### Notes

On your phone, Notes stores:

- your notes: the title, the text with its marks, and whether it is
  pinned;
- your files: each one's name, type and size, and a copy of it,
  encrypted with a key of its own;
- the settings of its app lock;
- whether sync is on, and where it stands: numbers and record IDs, no
  title, text or name;
- its keys, kept as Water's are.

The titles, the texts and the names of files are what you write or
pick. A deleted note or file is deleted for good once its **Undo** ends:
its title, text, name and key are cleared, and its file is removed.
What stays is a marked row with no content. A backup you made before
that still holds it: delete such a backup where you put it. One
exception: a file that comes after its note was deleted, and is as new
as that deletion or newer. If a restore brings it, it stays on the phone
and shows nowhere. If sync brings it, only its name, type and size stay
on the phone, and the file itself stays on your server, locked
([Your data](notes.md#your-data)). Notes stores no name of yours, no
location and no data from other apps, and it never reads what a file
holds, such as where a photo was taken.

Your keyboard sees what you type into a title or a text, as in any app.
Notes asks it not to learn those words. A keyboard can ignore this.

### Sync

Sync keeps none of your items. In its own storage, it keeps:

- the address of your server, and the server's ID;
- this phone's name, and this phone's key for the server, which never
  leaves the phone;
- a key that seals the names of your devices, so that the server cannot
  read them, until this phone leaves the server or stops for good;
- while you join with a setup code, that code, until the join ends or
  you cancel it;
- the addresses of the servers whose setup code you still have to
  delete;
- the IDs of the devices that were removed from your server, and of
  those this phone removed that the server has not confirmed yet;
- the setting **Files on mobile data**;
- where this phone and each app stand with the server, such as when
  each last synced and what stops sync.

Android's backup is off for Sync too. **Leave the server** deletes what
Sync keeps of the server, and its keys. It keeps the setting, and the
address of each server whose setup code you still have to delete.
Clearing Sync's storage, or uninstalling it, deletes everything
([Sync](sync.md#your-data)).

### Budget

On your phone, Budget stores:

- your categories: the name of each, and whether it is for spending or
  for income;
- your entries: whether each is spending or income, the amount, the
  currency, the category, the date and the note;
- your monthly limits: the category, the month each counts from, the
  amount and the currency;
- the currency that new entries start in;
- the settings of its app lock;
- whether sync is on, and where it stands: numbers and record IDs, no
  amount, name or note;
- its keys, kept as Water's are.

The names and the notes are text you write. A deleted entry, or a
deleted category with its limits, is deleted for good once its **Undo**
ends: its content is cleared. What stays is a marked row with no content.
A backup you made before that still holds it: delete such a backup where
you put it. A limit can still come after its category was deleted,
through sync or a restore. If it is older than that deletion, it is
deleted for good too, the next time Budget starts. One exception: if it is
as new as that deletion or newer, it stays on the phone, shows nowhere
and goes into later backups, and with sync on, it is on your server too,
locked ([Your data](budget.md#your-data)). Budget stores no name of
yours, no location, no bank data and no data from other apps. It has no
exchange rates.

Your keyboard sees what you type into an amount, a note, a name or a
search, as in any app. Budget asks it not to learn them. A keyboard can
ignore this.

### Meals

On your phone, Meals stores:

- your meals: the kind, what you ate, the date and time, and the note;
- your photos: each one's size, and a copy of it, shrunk and encrypted
  with a key of its own;
- a photo the camera app just took, not encrypted, only until Meals has
  made its own copy of it;
- the settings of its app lock;
- whether sync is on, and where it stands: numbers and record IDs, no
  name, note or photo;
- its keys, kept as Water's are.

What you ate and the notes are text you write. A photo keeps nothing of
the original but its pixels: no place, time or camera details. A
deleted meal is deleted for good once its **Undo** ends: its content is
cleared and its photos are removed. What stays is a marked row with no
content. A backup you made before that still holds it: delete such a
backup where you put it. One exception: a photo that comes after its
meal was deleted, and is as new as that deletion or newer. If a restore
brings it, it stays on the phone and shows nowhere. If sync brings it,
only a row without the picture stays on the phone, and the photo itself
stays on your server, locked ([Your data](meals.md#your-data)). Meals
stores no name of yours, no location and no data from other apps.

Your keyboard sees what you type into what you ate or a note, as in
any app. Meals asks it not to learn those words. A keyboard can ignore
this. The camera app sees the photo it takes, as it would for any app.

### Later apps

Each app adds its part to this page before its first release.

## What leaves your phone

### Backups that you make

A backup is one file. You choose where it goes, for example a USB stick
or a cloud storage app. It is locked with your recovery key: nobody can
open it without your 24 words.

Without the words, whoever has the file can still see:

- which app it is from;
- the short name of your recovery key, which is the same in all your
  backups;
- roughly how much it holds, from its size;
- the date, from the name the app suggests, unless you change it.

[Back up and restore](backup.md) has the details.

### Copies of files that you save

In Notes, **Save a copy** writes a file you attached to the place you
pick, as it was before Notes encrypted it. The copy is not locked. It
holds everything the original held, such as where a photo was taken.

In Meals, **Save a copy** writes a photo to the place you pick, as
Meals keeps it, decrypted. The copy is not locked. It holds no place,
time or camera details: Meals never kept them.

### Notifications

The reminders of Water, Reminders and Tasks show on your phone, like
every notification. A reminder of Reminders or of Tasks shows your
title.

- On the lock screen, Android shows their text only if your phone's
  setting allows it.
- A reminder's text and buttons reach another app only if you gave that
  app notification access. Such an app can pass them on to a watch.
- Water, Reminders and Tasks do not mark their reminders "local only".
  That mark would not hide them from apps with notification access. It
  only asks apps that pass notifications to a watch not to pass them
  on. Whether the apps mark them, or offer a setting, is not decided
  yet.
- With the app lock on, a reminder shows only "Drink reminders" in
  Water, "Reminders" in Reminders or "Task reminders" in Tasks, and "The
  app lock hides this notification. Open the app to see it.", without
  amounts or titles and without buttons. Unless you turn on **Show the
  text in notifications** ([The app lock](app-lock.md)).
- If you turned on Android's notification history, Android keeps the
  notifications of the last 24 hours there, with their text: in
  Reminders and Tasks, the title. It keeps them also after you deleted
  the reminder or the task.

### Nothing else

- No data app sends anything over the network. Sync sends only to your
  own server ([Sync and your server](#sync-and-your-server)).
- Android's own backup and device-to-device transfer are turned off in
  every app. Your data does not go to Google or to a phone maker's cloud
  that way.
- The data apps put nothing on the clipboard themselves. A text field,
  such as a reminder's title, offers the usual copy and paste: what you
  copy goes to the clipboard. Sync puts a setup code there only when you
  tap **Copy** ([Sync and your server](#sync-and-your-server), point 7).
- The apps share nothing with other apps, with five exceptions, all
  only for apps of the suite signed exactly like themselves. Any other
  app gets nothing.
  - An app of the suite that keeps your recovery key can give another
    app of the suite on the same phone that app's own keys, after you
    tap **Allow** and answer the system prompt. It never gives the 24
    words
    ([Get the keys from another app](recovery-key.md#get-the-keys-from-another-app)).
  - When the Sync app asks, an app can sign that this phone may join
    your sync server, after you tap **Allow** and answer the system
    prompt or enter your 24 words. Sync gets that signature and a key
    that only seals the names of your devices, never the words and
    never the app's own keys.
  - An app tells these apps whether it keeps a recovery key, and the
    short name of the key its keys come from.
  - With sync turned on in it, an app hands its records to the Sync
    app, each locked with your recovery key, and takes locked records
    from it. Today Water, Reminders, Tasks, Notes, Budget and Meals
    can. Notes and Meals hand over their files and photos too, still
    locked.
  - The Sync app tells such an app whether this phone has joined a
    server, when that app last synced, what stops sync, and whether
    that app's files wait for a network that is not metered. While
    **Files on mobile data** is off, that last point also tells it
    whether the phone's network is metered now.
- The apps write no logs of what you enter.

## Sync and your server

Water, Reminders, Tasks, Notes, Budget and Meals sync through the Sync
app, each only while you turn sync on in its Settings. Water, Reminders,
Tasks and Notes can sync from version 1.1.0 on, and Budget and Meals in
every version.

1. Only the Sync app uses the network. The data apps hand it their data
   already locked, and it cannot open it. A data app hands it only to
   the Sync app of shkriuss.app, signed like the app itself.
2. The server runs in your own Cloudflare account. Nobody else runs a
   server for you.
3. The server stores your items and files only locked. Without your 24
   words, it cannot read what is in them. It can still see the facts in
   point 4.
4. The server, and Cloudflare, which runs it, can still see:
   - when each of your devices connects, and from which network address;
   - when each device was added;
   - which of the apps you sync;
   - how many items you sync, how large each is, and how often each
     changes; so for a reminder or a task, how long its title is, for
     a list or a category, how long its name is, for a note, how long
     its title and its text are, for a file in Notes, how long its name
     and its type are together, for an entry of Budget, how long its
     note is, and for a meal, how long what you ate and its note are;
   - which items are files or photos, and how large each one is;
   - most of the time, that an item was deleted;
   - which device sent what;
   - the short name of your recovery key, which ties all your synced
     data together;
   - each device's public key, and how long each device's name is.

   It cannot see what is in an item or a file, the name of a file, or
   the names you give your devices.
5. A new device needs your 24 words and a one-time code. The code comes
   from a device that already syncs, or from your own Cloudflare
   account. The words alone do not add a device.
6. To delete your data from the server, you close the server from the
   Sync app, and then delete the server and its storage in your
   Cloudflare account. This deletes what every app synced, and ends sync
   for all of them. Nothing on your phones is deleted by this.
7. When you join the first device with a setup code, **Copy** puts that
   code on the clipboard, marked so that Android does not show it. Sync
   takes it off again when you come back to Sync. A keyboard that keeps
   a history of what you copy can keep its own copy.

## The website and the downloads

- This website has no cookies, no JavaScript, no analytics and no fonts
  from other sites. Cloudflare serves it, and sees each visitor's
  network address and the time, as any web server does.
- The apps come from GitHub, through Obtainium. GitHub sees what any web
  server sees when you download them ([Install with Obtainium](install.md)).

## Delete your data

1. In Android's Settings, open **Apps**, then the app, then **Storage**.
2. Tap **Clear storage**. Everything the app stored goes, its keys too.
   Uninstalling the app does the same.
3. Backup files stay where you put them. Delete them there. The copies
   that you saved from Notes or Meals with **Save a copy** stay too, and
   they are not locked. Delete them as well.
4. If you turned on sync, your items are also on your other phones, and
   locked on your server. Do steps 1 to 3 on each phone. The server
   holds what every app syncs, and you can delete only all of it
   ([Sync and your server](#sync-and-your-server), point 6). So first
   check that the items of your other apps are on a phone you keep, or
   in a backup. The steps for one app are in its guide, for example
   [Notes](notes.md#your-data) or [Meals](meals.md#your-data).

## Questions

Found a problem with privacy or security? Please report it privately, as
the [security policy](../../SECURITY.md) explains.
