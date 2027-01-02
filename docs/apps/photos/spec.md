# Photos: specification

What Photos does, screen by screen, what it stores, how photos come in
and go out, what happens to their time and place, what happens when
something goes wrong, and what goes into its backup. Most parts were
decided for another app first. This page links to them and says only what
differs:

- [Drive](../drive/spec.md): adding files, the trash, a full phone, and
  most of what can go wrong.
- [Large files](../../architecture/large-files.md): how files of this
  size and their thumbnails are stored, read, shown and erased. This page
  does not repeat it.
- [Water](../water/spec.md), [Notes](../notes/spec.md) and
  [Meals](../meals/spec.md): the settings, the backup screens, the states
  of a file and the camera.

If this page is wrong, or silent on something that is not small, the fix
is a change to this page first, agreed with the owner.

- Package `app.shkriuss.photos`. App name in keys and backups: `photos`.
  Modules `android/feature/photos` and `android/app/photos`.
- Two decision records come from this page:
  [0057](../../adr/0057-what-photos-keeps-of-a-photo.md) and
  [0062](../../adr/0062-androidx-exifinterface-reads-the-time-in-a-picture.md).
- The page ends with what the owner [decided](#decided-by-the-owner),
  every [assumption](#assumptions) and what is still [open](#open).

## What Photos is for

Photos keeps your photos and videos on your phone, each one encrypted and
exactly as it was, by the day it was taken and in albums. It has no
account and no network.

## At a glance

| Part | Choice |
|---|---|
| Screens | Photos, the timeline, with one photo open; Albums; Trash; Settings |
| Stored | Photos, albums, and which photo is in which album, in three tables, `photo`, `album` and `album_photo`. Each photo and video as an encrypted stream of its own. |
| Coming in | Through Android's file picker, many at once, at most 4 GB each. Or a photo from the phone's camera app. |
| Kept | The original, byte for byte. An exact copy is not added twice. |
| Its day | The clock time stored in the photo. Without one, the file's time. You can correct it. |
| Its place | Stays inside the encrypted photo. **Details** shows it. It is never in the database. |
| Leaving Photos | Only with **Save a copy** and **Save copies**, through Android's pickers: as it is, or without place and details |
| Deleting | Into the trash. Erased after 30 days, or at once by hand. |
| Protection | Photos, videos and thumbnails: Photos' own encryption. Dates, file names and album names: Android's, as the text in every app. |
| Reminders | None |
| Backup | Data version 1. Three record types and every photo, also those in the trash. |
| Sync | Not in version 1 ([Sync](#sync)) |
| Permissions | The two of `core/security`. No camera, no notifications, no network, no storage. |

## As in the other apps

| Part | What differs in Photos |
|---|---|
| [Navigation](../water/spec.md#navigation) | The activity is `PhotosActivity`. [Saving many copies](#saving-many) has one of its own, `SaveCopiesActivity`, behind the same app lock. Four destinations: **Photos** (the start), **Albums**, **Trash** and **Settings**. Back goes from an open photo to where it was opened, from an album to **Albums**, from another destination to **Photos**, and from there it leaves the app. |
| [Settings screen](../water/spec.md#settings-screen) | The section [Photos](#settings), then Backup, Security and About. No section Sync. |
| [Backup and restore screens](../water/spec.md#backup-and-restore-screens) | "Water" becomes "Photos": "It holds 1,241 photos and videos, and 12 albums.", with those in the trash. The file: `photos-2026-12-26.shkbackup`. The progress bar, **Stop** and its words are [Drive's](../drive/spec.md#writing). |
| [Licences](../water/spec.md#licences), [Every screen](../water/spec.md#every-screen) | Nothing. Photos keeps its own list and texts. |
| [The database](../water/spec.md#the-database) | `photos.db`, version 1, the tables [`photo`](#table-photo), [`album`](#table-album), [`album_photo`](#table-album_photo) and `change_counter`. No `sync_` tables. No repair of record times: no version of Photos stamped a time outside the limits. |
| [A damaged file](../water/spec.md#a-damaged-file) | As in [Drive](../drive/spec.md#as-in-the-other-apps). "Drive" becomes "Photos", and "files and folders" and "files" become "photos". "Start empty?" says "Photos starts with no photos and no albums." |
| [Files](../water/spec.md#files) | Replaced by [Coming in](#coming-in). Photos never finishes a pending file key move at once. |
| [Asking for notifications](../water/spec.md#asking-for-notifications) | Nothing: Photos shows none. |

## Words used on this page

- **Photo.** A photo or a video: one record of the table `photo` with its
  stream. Where the two differ, the page says **picture** or **video**.
- **Shown.** Not deleted, and not in the trash.
- **The clock time** of a photo: a date and a time as a clock showed them,
  with no time zone ([The time of a photo](#the-time-of-a-photo)).
- **The details** of a photo: what the camera wrote into the file beside
  the picture, such as the time, the place and the camera.
- **The capture file.** The file into which the camera app writes a photo
  for Photos.
- **Trashed**, **erase**, **stream**, **part** and **thumbnail**, as in
  [Drive](../drive/spec.md#words-used-on-this-page).
- **Characters** are Unicode code points.

## Screens

### Photos, the timeline

1. Top bar: "Photos", with a menu: **Go to a date**.
2. Every shown photo as a square with its
   [thumbnail](#thumbnails), by its clock time, the latest first. Ties:
   the latest `createdAt`, then `id`. A row holds as many squares of at
   least 112dp as fit, 2dp apart.
3. Above the photos of each day, the day: "Today", "Yesterday", "Thursday
   24 December", or "24 December 2024" when it is not this year. "Today"
   is the phone's date.
4. A video has a small play sign in a corner. A photo that
   [cannot be opened](#photos-that-cannot-be-opened) and has no thumbnail
   shows a sign for that.
5. **Go to a date** opens `ShkDatePicker`. The timeline goes to that day,
   or to the next older day that has photos, or else to the oldest one.
6. A tap opens [the photo](#one-photo).
7. **Choosing several.** A long press chooses a photo. While something is
   chosen, a tap chooses or leaves out a photo, each day has a check that
   chooses or leaves out the whole day, and the top bar says "3 chosen",
   with **Move to trash** and **Cancel**, and a menu with **Add to
   album**, **Save copies** and **Choose all**. Back also ends it.
8. A floating button, **Add**, with a menu: **Add photos and videos** and
   **Take a photo**. While something is chosen, it is not there.
9. With nothing in Photos: "No photos yet", "Tap Add to put photos and
   videos into Photos."
10. While photos are added, and after some were not,
    [the line of adding](#the-line-of-adding) is above the timeline, and
    in an open album.

### One photo

It covers the window, on every size of screen.

1. Top bar: Back; the day and the time, "24 December 2026, 14:05"; and a
   menu: **Save a copy**, **Add to album**, **Details** and **Move to
   trash**, and in an album also **Remove from album**.
2. **A picture**, at most 100,000,000 bytes and 210 million pixels, shows
   as in [Notes' image view](../notes/spec.md#the-image-view), point 2.
   When it is zoomed and rests, Photos decodes it again, at most 4,096
   pixels on its long side, so that it stays sharp. Of an animation, the
   first frame.
3. **A video** shows as in [Drive](../drive/spec.md#a-file): **Play** or
   **Pause**, a slider, and "0:42 of 3:10". It starts with a tap on
   **Play**, and stops and pauses when Drive's does.
4. A swipe to the side shows the next or the one before, in the order of
   the timeline or the album it was opened from. A zoomed picture moves
   instead. A video stops when another photo shows.
5. While it loads: `ShkLoadingState`. When Android cannot show it: "Photos
   cannot show this photo." or "Photos cannot show this video." A picture
   past the limits: "This photo is too large to show in Photos." Each with
   **Save a copy**. If Photos ended twice while it decoded the picture:
   "Photos closed while it opened this photo.", with **Save a copy** and
   **Open anyway**
   ([large-files.md](../../architecture/large-files.md#a-picture-that-fills-the-memory)).
   Until the picture showed, its square has the sign of one that gives no
   thumbnail.
6. A photo that is found damaged while it is read: "This photo is
   damaged."
7. After **Move to trash**, the next older photo shows, or else the next
   newer one. With none left, the view closes. The same after **Remove
   from album**.
8. Only the photo that shows and the ones beside it are decoded. All of
   it is dropped when the view closes, when Photos leaves the screen and
   when it locks.

### Details

A dialog with **Change time** and **OK**. Photos reads the photo when it
opens, and keeps what it read only while it is open. A line with nothing
to say is left out.

| Line | Shows |
|---|---|
| Time | "24 December 2026, 14:05", and under it where it comes from: "From the photo", "From the file. The photo holds no time.", "The day it was added. No other time is known." or "Set by you" |
| Place | "41.71510, 44.82710", latitude and longitude, or "No place in this photo". For a video: "No place in this video". There is no map. |
| Camera | "Google Pixel 9 Pro" |
| File | The name, the kind ("JPEG picture", or the type as stored), "4,080 × 3,072", and for a video its length |
| Size | "3.2 MB" |
| Added | "26 December 2026, 16:20" |
| Albums | "Trips, Tbilisi", the albums it is in, by name |

If the photo cannot be read, the lines from the record show, and under
them its [state](#photos-that-cannot-be-opened).

**Change time** opens `ShkDatePicker`, from 1 January 1800 to today, and
then `ShkTimePicker`. Then the photo has the chosen date and minute. If
the minute is the same as before, its seconds stay, so that photos of one
minute keep their order. Nothing in the photo itself changes. Choosing
what it has already writes nothing. The picker opens at the photo's day,
or at today if that day is later. If the photo holds a time of its own and
another one counts (`takenFrom` is not 0), there is one more button, **Use
the time in the photo**.

### Albums

1. Top bar: "Albums". The albums as squares of at least 160dp, by name, in
   the phone's language order; ties by `id`. Each shows the thumbnail of
   its newest shown photo, its name, and "214 photos" or "Empty".
2. A floating button, **New album**. With no album: "No albums yet",
   "Make one, then choose photos and add them to it."
3. A tap opens the album in place of the list. Top bar: Back, its name,
   and a menu: **Go to a date**, **Rename** and **Delete album**. Under it
   its shown photos, as in [the timeline](#photos-the-timeline), with the
   days. While something is chosen, the menu also has **Remove from
   album**. The floating button, **Add photos and videos**, puts what it
   adds into this album too. In an empty album: "This album is empty."
4. **New album** and **Rename** are a dialog with one field, **Name**,
   with **Save** and **Cancel**. A name has 1 to 100 characters, on one
   line. Line breaks and control characters become spaces and spaces at
   the ends go, when it is saved. "Enter a name." "Use at most 100
   characters." "There is already an album with this name." Two names are
   the same when they are equal after lower-casing by Unicode's rules.
   The field asks the keyboard not to learn. Save with no change writes
   nothing.
5. **Delete album** asks "Delete the album “Trips”?", "Its 214 photos stay
   in Photos. You cannot undo this, and restoring a backup here does not
   bring the album back.", with **Delete** and **Cancel**.
6. **Add to album** opens a bottom sheet, "Add 3 to an album", with **New
   album** first and then the albums. A tap adds them and closes it. The
   snackbar: "3 added to Trips", or "2 added to Trips, 1 was there
   already".
7. **Remove from album** takes the photos out of this album only. The
   snackbar: "3 removed from Trips", with **Undo**, which puts them back.
8. A photo can be in several albums, or in none. A photo in the trash
   shows in no album, and is in its albums again when it is restored.

### Trash

As [Drive's](../drive/spec.md#trash), with this:

1. The line under the top bar: "Photos erases what is here after 30 days."
2. Squares with the thumbnail, the latest trashed first (`trashedAt`, then
   `id`), and under each "12 days left" or "Less than a day left".
3. A tap opens a menu: **Restore** and **Erase now**. Nothing opens. Several
   can be chosen, with the same two.
4. **Restore**: the photo is back on its day and in its albums. The
   snackbar: "3 restored".
5. **Erase now** and **Empty trash** ask "Erase 3 photos?", "This erases 3
   photos, 24 MB. You cannot undo this, and restoring a backup here does
   not bring them back. A backup you made before still holds them.", with
   **Erase** and **Cancel**. Videos are counted by themselves: "2 photos
   and 1 video".

### Settings

Section **Photos**: lines that are not buttons.

- "1,204 photos and 37 videos, 12.4 GB", or "No photos": the shown ones.
- "In the trash: 14, 1.2 GB", only while there are some.
- "48 GB free on this phone".

Then Backup, with the note of [Water](../water/spec.md#settings-screen),
Security and About.

## Coming in

### Adding photos and videos

As [Large files](../../architecture/large-files.md#adding-a-file) and
[Drive's adding](../drive/spec.md#adding-files) say, with "Photos" for
"Drive", and with this:

1. **Add photos and videos** opens Android's "open document" screen for
   the types `image/*` and `video/*`, several allowed. It is not Android's
   photo picker: that one takes the place out of a photo, hides its name
   and gives at most 100
   ([ADR 0057](../../adr/0057-what-photos-keeps-of-a-photo.md)).
2. The first time, a dialog before the picker: "Photos keeps an encrypted
   copy", "The original stays where it is, for example in your gallery. If
   you delete it there, Photos has the only copy until you make a
   backup.", with **Continue**. It shows once.
3. The type is found as in Drive. If it starts with neither `image/` nor
   `video/`, the file is not added.
4. The name is made as in Drive. One that is then empty, `.` or `..`
   becomes "Photo". Two photos can have the same name.
5. When the part is whole, and before it gets its name, Photos reads
   [the time](#the-time-of-a-photo) from it and looks for
   [an exact copy](#an-exact-copy). Both read the encrypted part, in
   memory.
6. One transaction writes the record, and with it the entry in the album
   that was open. In it, Photos looks at the album again: if it is gone,
   the photo is added without it.
7. **Nothing is said to be added, or to be here already, before the
   database is flushed.** The user may delete the originals next.
8. After a stop, the next start says "Photos stopped while it added 300
   photos and videos. Some may be missing. Add them again before you
   delete the originals. Photos skips those it has.", with **Close**.
9. The words for a photo that was not added are
   [Drive's](../drive/spec.md#adding-files), point 10, but for the limit,
   and with two more:

   | Why | The dialog says |
   |---|---|
   | 100,000 photos are in Photos | "Photos keeps 100,000 photos and videos." |
   | Another type | "Not a photo or a video." |
   | No bytes | "The file is empty." |

### The line of adding

As [Drive's](../drive/spec.md#the-line-of-adding). When all were added:
the snackbar "12 added". With copies: "9 added, 3 were here already", or
"12 were here already". When some were not: "2 were not added", with
**Show** and **Close**, where the dialog says first how many were added and
how many were here already.

### An exact copy

1. A picked file is an exact copy when a shown photo has the same size and
   every byte is the same. Photos compares by reading both. It stores no
   hash, which would prove to someone who reads the database that a photo
   they know is here. The size, the time and the name already hint at it
   ([The place and the other details](#the-place-and-the-other-details),
   point 3).
2. An exact copy is not added. One transaction looks again that the photo
   that is there is still shown and, if an album was open, puts it into
   that album. **Only after that is the part of the copy deleted.** If the
   photo is not shown any more, the part is still there, and the new photo
   is added as any other.
3. A photo in the trash does not count, nor one whose stream is missing or
   damaged. So picking a lost photo again brings it back, as a new photo.
4. **In doubt, it is added.** If Photos cannot compare, as when it locked
   meanwhile, the photo is added.
5. The same picture in another size, another format or without its details
   is another photo.
6. A restore compares no contents. Photos that were added again after a
   backup can be there twice after it is restored.

### Taking a photo

As [in Meals](../meals/spec.md#taking-a-photo), points 1 to 4 and 6: the
empty capture file, the provider that serves only that file and only for
that one start, no camera permission, the words when there is no camera
app, and the lock. "Photos" stands for "Meals", and the authority is
`app.shkriuss.photos.camera`. But Photos keeps what the camera wrote, and
does not lose it when it stops:

1. **Before the camera opens**, Photos looks at the free room: at least
   100 MB more than the 500 MB that stay free. Else: "Not enough room.
   Photos keeps 500 MB of the phone free." Then it notes on this phone
   that it waits for the camera (`camera` 1), and flushes that. If it
   cannot, no camera opens: "Could not be saved. The phone may be full."
2. The provider opens the capture file only while `camera` is 1. That
   holds also when Android stopped Photos behind the camera, and starts it
   again when the camera writes.
3. **When the camera returns with a photo**, Photos encrypts the capture
   file byte for byte, as a picked file: with the time in it, the search
   for a copy, the type `image/jpeg`, and the name
   `IMG_20261224_140512.jpg`, from when the camera wrote the file. Only
   when the record is written and the database is flushed does it note that
   the capture file can go (`camera` 2), cut it to zero and delete it. Then
   the note goes (`camera` 0), and the snackbar says "1 added".
4. **The file decides, not the camera's answer.** Android also says
   "cancelled" when the camera app crashes. So a capture file that holds
   something is added, whatever the answer: better one photo too many than
   one lost. An empty one goes, with the note. If the camera said that it
   took a photo, a snackbar says "The camera gave no photo. Take it
   again." After **Cancel**, nothing is said.
5. **When Android stopped Photos meanwhile**, Photos does the same when it
   next shows and is not locked. If the camera's answer is lost and the
   capture file is empty, a line says "Photos stopped while the camera was
   open. If you took a photo, it is not here.", with **Close**. With
   `camera` 2, only the capture file goes. **Start empty** after a damaged
   database does not touch the capture file.
6. **When it cannot be added**, as with a full phone, the capture file is
   the only copy, so it stays. A line above the timeline says "The photo
   you took is not added yet. The phone may be full.", or "... Open
   Recovery key in Settings.", with **Try again** and **Discard**.
   **Discard** asks "Discard this photo?", "It is the only copy.", with
   **Discard** and **Cancel**. Photos then notes first that the capture
   file can go (`camera` 2), as in point 3, so a photo that you discarded
   never comes back. While a photo waits, no other can be taken, and no
   backup or restore starts: "First add or discard the photo you took. It
   waits above your photos."
7. **Until it is added, the photo is not encrypted by Photos.** It lies in
   Photos' private folder, under Android's encryption only. With the app
   lock on, that lasts at least until you unlock Photos, and as long as the
   photo cannot be added (point 6). This is the one exception to the rule
   that no plain bytes are on the storage
   ([Large files](../../architecture/large-files.md#rules), rule 4).
8. Whether the photo holds a time or a place is up to the camera app.
   Photos adds none and asks for no location.

## The time of a photo

1. The time is **a clock time**: the date and the time that a clock showed
   where the photo was taken, with no time zone. A photo taken in Tokyo at
   18:00 shows at 18:00 on that day, wherever the phone is later.
2. It is found once, when the photo is added. The first that gives a time
   from 1 January 1800 to 31 December 9999 counts:

   | Order | Where | `takenFrom` |
   |---|---|---|
   | 1 | A picture: its Exif time, `DateTimeOriginal`, else `DateTimeDigitized`, else `DateTime`, with the part of a second if it is there. They are clock times already. | 0 |
   | 1 | A video: the time that Android's `MediaMetadataRetriever` gives. It is in UTC, so it is changed to the clock of the phone's zone. A time before 1970 counts as none: files without a time say 1904. | 0 |
   | 2 | When the file last changed, after 1970, changed to the clock of the phone's zone. The picker says it, and for a photo from the camera the capture file. | 1 |
   | 3 | Now, on the phone's clock | 2 |

3. A picture over 100,000,000 bytes is not read for its time.
4. **Change time** writes another clock time with `takenFrom` 3. **Use the
   time in the photo** reads it again from the photo.
5. GrapheneOS's camera takes the time and the place out of a photo unless
   its settings say otherwise. Then the file's time counts, which for a
   photo that never left the phone is when it was taken.
6. Nothing judges a time. A camera with a wrong clock gives a wrong day,
   which you can correct.

## The place and the other details

1. **They stay inside the photo**, which is encrypted. Photos writes no
   place, no camera and none of the other details into the database, a
   thumbnail, a log or an error message. The one exception is the time,
   which the timeline needs.
2. Photos reads them only for **Details**, and forgets them when it
   closes.
3. So the place is as safe as the photo: with the app lock on and Photos
   locked, nobody reads it from the phone's storage. The time, the file
   name, the type, the size in bytes and the album names can be read there
   ([Keys and the app lock](../../architecture/large-files.md#keys-and-the-app-lock)).
   Someone who has a photo already can tell from these, almost for sure,
   that it is here too.
4. A copy that is saved **as it is** holds all of it. One that is saved
   **without place and details** holds none ([Going out](#going-out)).

## Thumbnails

As [Large files](../../architecture/large-files.md#thumbnails) says. In
Photos a thumbnail is the middle square of the picture, or of the first
image of the video, at most 360 by 360 pixels, never enlarged.

## Going out

### As it is, or without place and details

**Save a copy** and **Save copies** first ask, in a dialog with two rows
and **Cancel**. Nothing is chosen before, and nothing is remembered.

| Row | Under it | What is written |
|---|---|---|
| **As it is** | "The original. It can hold the time, the place and the camera." | The photo, byte for byte, with its name |
| **Without place and details** | "A new JPEG of the picture. A little less sharp. No time, no place, no camera." | A new picture |

1. The new picture is made from the pixels alone: decoded upright, in
   sRGB, at most 50 million pixels, transparent parts white, of an
   animation the first frame, and written as a JPEG at quality 95. Nothing
   else of the original is kept. The original in Photos does not change.
2. Its name tells no time either: `photo.jpg`, or `photo-001.jpg` and so
   on when several are saved, in the order of their clock times. The
   storage app gives the file the day it was saved.
3. **A video can only be saved as it is.** For one video, the second row is
   off and says "Not for videos." Among several, the videos are left out,
   and the end says so ([Saving many](#saving-many), point 8).
4. A picture that Android cannot decode, or past the limits of
   [One photo](#one-photo), can only be saved as it is.

### Saving one

As [Drive's Save a copy](../drive/spec.md#saving-a-copy).

### Saving many

1. **Save copies** opens `SaveCopiesActivity`, and this at once Android's
   "open a folder" screen (`ACTION_OPEN_DOCUMENT_TREE`). Photos takes only
   the address of another app's provider, as for every picker. Android
   refuses some folders, such as Downloads itself. A folder inside it
   works. Leaving the picker closes the activity. If Android stopped
   Photos behind the picker, Photos no longer knows which photos you chose.
   It makes no copy, and says "No copies were saved. Choose the photos
   again."
2. Android gives Photos access to all that is in the folder. **Photos only
   makes new files there.** It never lists the folder, and never reads,
   changes or deletes what was there. It keeps no lasting permission.
   **The access ends with `SaveCopiesActivity`**, which closes when the
   saving has ended. That is why it is an activity of its own: Android ties
   the access to the activity that asked, and an app cannot give it back in
   another way. If Photos stops before, the activity closes when Photos
   shows again, and Android ends the access at the latest when the phone
   restarts.
3. The copies are written one at a time, the oldest photo first. **No name
   is asked for twice** in one saving: the second `IMG_0042.jpg` is
   `IMG_0042 (2).jpg`, as in
   [Drive](../drive/spec.md#names-that-are-taken). If the folder has a file
   of that name already, the storage app gives the new one another name.
4. **Photos writes only into a new, empty file of that storage app.** For
   each copy, the storage app answers with the address of the new file.
   Photos takes it only if it is a `content:` address of the same provider
   as the folder. Any other could name one of Photos' own files, such as
   its database. If the address is another one, or names a file that Photos
   wrote before in this saving, or one that the storage app says is not
   empty, Photos opens nothing for writing, and saving stops.
5. **Nothing is made for a photo that cannot be opened.** Before a file is
   made, the stream is opened, and its length and its last part are
   checked. A new JPEG without details is whole in memory first. A copy
   counts as saved when it was written to its end, flushed where the
   storage app allows it, and closed without an error.
6. **Photos writes no name into the phone's log when a file is refused**
   (hard rule 10). Android's own call for a new file,
   `DocumentsContract.createDocument`, would do that: it logs the storage
   app's error for the app that calls, with the photo's name and the
   folder. So Photos keeps that error away from the call: it gives the call
   a `ContentResolver` around a small provider of its own, which passes the
   call on and keeps a failure to itself. The storage app may still write
   the name into the log itself. Photos cannot prevent that.
7. `SaveCopiesActivity` shows "Saving copies", with "3 of 120", a progress
   bar and **Stop**. Back does nothing while copies are written. The screen
   stays on. As with adding, the next copy starts only while Photos is on
   the screen and not locked. A copy that was started is finished also when
   it is not.
8. If all were saved, the activity closes, and a snackbar says "120 copies
   saved". Else it shows a dialog with **OK**, with each photo that was not
   saved and why, and closes after it:

   | What happened | Title, and why |
   |---|---|
   | Some could not be saved | "118 of 120 copies saved". Each name with its [state](#photos-that-cannot-be-opened), "Photos can save this video only as it is." or "Photos can save this photo only as it is." |
   | A photo turned out to be damaged while it was written | As above: "This photo is damaged. Part of it may be in the folder. Delete it there." Photos goes on with the next one. |
   | The folder refused a file or the write failed | "Saving stopped". "41 of 120 copies are saved. The folder may be full. Part of IMG_0042.jpg may be there. Delete it there." Photos does not try the rest. The last two sentences only show if a file was made. |
   | The storage app named a file that Photos does not take (point 4) | "Saving stopped". "41 of 120 copies are saved. This folder does not give new files. Choose another folder." |
   | **Stop** | "Saving stopped", with the same words but for the folder |

9. If Photos stops meanwhile, the copies written so far stay, and the last
   may be cut short. So Photos keeps on this phone how many copies it was
   asked for (`saving`), from before the first until the end was shown. If
   it is not 0 at a start, a line says "Photos stopped while it saved 120
   copies. Some may be missing, and one may be cut short. Save them again
   before you erase anything here.", with **Close**.
10. A time that you set, or that came from the file, is not in the copy
   ([Open](#open), point 2).

## Photos that cannot be opened

As in [Drive](../drive/spec.md#files-that-cannot-be-opened): "Not on this
phone", "Photos cannot open its photos now. Open Recovery key in
Settings.", "This photo can no longer be opened" and "This photo is
damaged". The words show in place of the photo, with **Move to trash**.
Such a photo can be put into albums, trashed and get another time.

The [file key move](../notes/spec.md#before-the-recovery-key-the-file-key-move)
is as in Drive, for the table `photo`. The capture file has no key, so the
move does not wait for it.

## The trash

As [Drive's](../drive/spec.md#the-trash), all seven points, without what
they say about folders, and with this:

1. **Move to trash** changes only `trashedAt`. The photo's entries in
   albums stay as they are.
2. **Erasing** a photo deletes and wipes its record and all its entries in
   albums, in one transaction.
3. An album is never in the trash. **Delete album** deletes and wipes the
   album and its entries at once.
4. **Remove from album** deletes and wipes the entries. **Undo** makes new
   ones, for the photos and the album that are still there, once.
5. Nothing is erased by age while copies are saved: then right after.

## Data

### Table `photo`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | The file name, with its ending | As in [Drive](../drive/spec.md#naming), rule 1 |
| `mimeType` | `TEXT NOT NULL` | Its type, such as `image/jpeg` | As in [Drive](../drive/spec.md#table-file), and it starts with `image/` or `video/` |
| `size` | `INTEGER NOT NULL` | Its length in bytes, before encryption | 1 to 4,000,000,000 |
| `takenAt` | `INTEGER NOT NULL` | Its clock time: the milliseconds from 1970-01-01 00:00 to that date and time, counted as if there were no time zones | -5,364,662,400,000 to 253,402,300,799,999, the years 1800 to 9999 |
| `takenFrom` | `INTEGER NOT NULL` | Where the time comes from: 0 the photo, 1 the file, 2 the day it was added, 3 set by hand | 0 to 3 |
| `trashedAt` | `INTEGER` | When it was moved to the trash, in milliseconds since 1970 UTC, or null | Null, or 0 to 253,402,300,799,999 |
| `wrappedKey` | `BLOB NOT NULL` | Its file key, wrapped | 50 to 1,024 bytes, starting with `53 48 4B 01 04` |

The name, the type, the size and the file key never change, but for the
seal of the key in the file key move. The day it was added is its
`createdAt`. Indexes on `takenAt`, `trashedAt` and `size`.

### Table `album`

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `name` | `TEXT NOT NULL` | The name | 1 to 100 characters, on one line, no control character, no space at either end |

### Table `album_photo`

One entry: this photo is in this album.

| Column | SQL type | What it holds | Limits |
|---|---|---|---|
| `albumId` | `TEXT NOT NULL` | The `id` of the album | 36 characters, lower case, a version 4 UUID |
| `photoId` | `TEXT NOT NULL` | The `id` of the photo | The same |

An entry is made or deleted, never edited. Indexes on `albumId` and on
`photoId`.

### Which photos an album shows

A restore keeps the newest edit of each record on its own. So it can bring
an entry whose album or photo is not here, or a second entry for the same
two. These rules write nothing.

1. A photo is in an album if there is an entry for the two, and the entry,
   the album and the photo are stored and not deleted.
2. It shows there if it is also not in the trash.
3. Several entries for the same two count as one. **Remove from album**
   deletes all of them.

### The wiped form

| Table | Wiped content |
|---|---|
| `photo` | `name` `""`, `mimeType` `""`, `size` 0, `takenAt` 0, `takenFrom` 0, `trashedAt` null, `wrappedKey` empty |
| `album` | `name` `""` |
| `album_photo` | `albumId` `""`, `photoId` `""` |

None is within the limits above. So a record that is not deleted is never
in it, and a deleted one always is.

### On this phone only

| What | Where |
|---|---|
| The streams, named by the photo's `id`, and `<id>.part` while one is written | The folder `files/` in Photos' no-backup files folder |
| The thumbnails, named the same way | The folder `thumbnails/` beside it |
| The capture file. **Not encrypted by Photos.** | One at a time, in the folder `camera/` of the same no-backup files folder, with a new random name for each start of the camera. So a camera that was started before cannot write into the file of a later one. |
| When Photos last looked at the trash (`trashSeen`), from when it may erase by age (`trashFrom`), whether the dialog about originals was shown (`originals`), and how many photos it was asked to add (`adding`), all as in [Drive](../drive/spec.md#on-this-phone-only); how many copies it was asked to save (`saving`, 0 to 1,000,000); the pictures that were being decoded (`picture-` and the photo's `id`), as in Drive; and where a photo from the camera stands (`camera`: 0 none, 1 it waits for the camera, 2 the photo is added or discarded, and the capture file can go) | One preferences file, `app.shkriuss.photos`, in Photos' private storage. No name of a file or an album. A value that cannot be read or is outside its limits counts as missing: as in Drive, and no line speaks of copies. A missing `camera` counts as 0, but a capture file that holds something is still added. |

The files of `core/security`, `core/crypto` and `core/backup` are as in
Water.

## Limits, defaults and units

| What | Limit or default |
|---|---|
| One photo or video | At most 4 GB: 4,000,000,000 bytes |
| All of them | No limit. 500 MB of the phone stay free: 500,000,000 bytes. |
| Photos and videos | At most 100,000, with those in the trash |
| Albums | At most 1,000: "Photos keeps 1,000 albums." |
| Photos in an album, albums of a photo | No limit |
| Photos of one pick | At most 1,000, as in Drive |
| A picture that shows | At most 100,000,000 bytes and 210 million pixels |
| A picture whose time is read | At most 100,000,000 bytes |
| Name of an album | 1 to 100 characters |
| Trash | 30 days, of 24 hours each. Fixed. |

A count is not a limit of a value: a restore can bring more. The counts
stop only **Add photos and videos**, **Take a photo** and **New album**.
**Restore** and **Undo** always work. Sizes, dates and times show as in
[Drive](../drive/spec.md#limits-defaults-and-units).

## Reminders

None. Photos uses no alarm and shows no notification.

## When things go wrong

### Every stored value has limits

Every column has its limits in its table, and one rule joins values: a
deleted record is exactly in its wiped form, and only a deleted one.
Photos never writes a value outside them. A restore refuses a record with
a value outside them and rolls back
([Reading data version 1](#reading-data-version-1)).

### Stopped between two writes

As in [Drive](../drive/spec.md#stopped-between-two-writes), with "photo"
for "file": adding, moving to the trash, **Undo**, **Restore**, erasing, a
look at the trash, the file key move, a single copy and a restore. And:

| Action | Writes, in order | If Photos stops in between |
|---|---|---|
| New album, rename, delete an album, add to an album, remove from it, **Undo**, change the time | One transaction | Nothing is half done. |
| Take a photo | `camera` 1; the capture file; then the part, the rename, the record, the thumbnail and the flush of the database; `camera` 2; the end of the capture file; `camera` 0 | The next start goes on with the capture file. If its record was written already, it finds the exact copy and adds nothing. After a power loss, a photo that the camera app had not flushed can be gone. |
| Add an exact copy | The part; the transaction that looks again; the end of the part | The next start removes the part. The photo that was there is still there. |
| Discard the photo of the camera | `camera` 2; the end of the capture file; `camera` 0 | Before the first, the photo still waits. After it, the next start removes the capture file and adds nothing. |
| Save copies | `saving`; for each photo the document; `saving` again when the end was shown | The next start says that some may be missing ([Saving many](#saving-many), point 9). |

### A write fails

As in [Drive](../drive/spec.md#a-write-fails), with "Could not change your
photos. Try again." and "Could not open your photos." And:

| What fails | What follows |
|---|---|
| A new album or a new name | Nothing changes. The dialog stays with what was typed: "Could not save the name. Try again." |
| Another time | Nothing changes: "Could not change your photos. Try again." |
| The note before the camera or before copies | No camera opens, and no copy is made: "Could not be saved. The phone may be full." |
| Adding the photo of the camera | The capture file stays ([Taking a photo](#taking-a-photo), point 6). |
| The note that the photo of the camera is discarded | The photo still waits: "Could not change your photos. Try again." |
| Removing the capture file after its photo was added or discarded | Tried again at the next start, and before the next photo or backup. |
| Making or writing one of many copies | Saving stops ([Saving many](#saving-many), point 8). |
| Reading the details | The time comes from the next place in [the order](#the-time-of-a-photo). In **Details**, the line is left out. |

### A press twice or late

As in [Drive](../drive/spec.md#a-press-twice-or-late), and:

| Press | What follows |
|---|---|
| **Take a photo** twice | One camera. |
| **Save copies** twice, or while a copy is saved | One at a time. |
| A tap on an album in **Add to album**, twice | One press at a time. A photo that is there already gets no second entry. |
| **Add to album** after the album was deleted | "Could not change your photos. Try again." |
| **Undo** of **Remove from album** after the photo was added again | Nothing more is added. |
| **OK** for a time after the photo went into the trash | The time is saved. |
| **OK** for a time after the photo was erased | Nothing. The view is closed. |
| **Make a backup** or **Restore a backup** while photos are added or copies are saved | "Photos is busy. Try again when it is done." |
| The same while a photo from the camera is not added yet | "First add or discard the photo you took. It waits above your photos." |

### The clock or the time zone changes

| Change | What follows |
|---|---|
| Another time zone | No photo moves to another day or time. "Today" follows the phone. When a photo was added shows in the new zone. |
| A video, or a photo without a time of its own, is added in another zone than it was taken in | It gets the clock time of the phone's zone at that moment. You can correct it. |
| A clock set ahead or back | The trash is safe as in [Drive](../drive/spec.md#the-clock-or-the-time-zone-changes). |
| A photo from the camera, or one with no time at all, added under a wrong clock | It gets the wrong day, which you can correct. |
| Midnight while the timeline is open | "Today" becomes "Yesterday" within the hour. |

## The recovery key

As in [Drive](../drive/spec.md#the-recovery-key). Until Photos has a
backup in another place, a lost or broken phone means lost photos, and so
does removing the app. The user guide says so at its top.

## Backup contents

Photos follows [backup-format.md](../../architecture/backup-format.md).
**It writes and reads data version 1**, and raises it as
[the format says](../../architecture/backup-format.md#the-data-version).
Three types, named after their tables. The record fields travel in the
container. Deleted records are there only wiped. Numbers are big-endian.
An ID is 16 bytes, as the
[container writes one](../../architecture/backup-format.md#record), and 16
zero bytes for `""`. A null time is -1. Each stream is a File entry under
its photo's `id`, byte for byte.

`photo`, 30 + t + n + k bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 8 | `size`, int64 |
| 8 | 8 | `takenAt`, int64 |
| 16 | 1 | `takenFrom`, `00` to `03` |
| 17 | 8 | `trashedAt`, int64 |
| 25 | 1 | t, the type's length, 7 to 127, or 0 when wiped |
| 26 | t | `mimeType`, in ASCII |
| 26 + t | 2 | n, the name's length in bytes, 1 to 1,020, or 0 when wiped |
| 28 + t | n | `name`, in UTF-8 |
| 28 + t + n | 2 | k, the wrapped key's length, 50 to 1,024, or 0 when wiped |
| 30 + t + n | k | `wrappedKey`, exactly as in the row |

`album`, 2 + n bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 2 | n, the name's length in bytes, 1 to 400, or 0 when wiped |
| 2 | n | `name`, in UTF-8 |

`album_photo`, 32 bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 16 | `albumId` |
| 16 | 16 | `photoId` |

`IMG_0042.jpg` of 3,250,000 bytes, taken on 24 December 2026 at
14:05:12.345 by the photo itself (the wrapped key, 173 bytes, cut short
here); the album "Trips", with the ID
`6f1c2b3a-4d5e-4f60-8a7b-9c0d1e2f3a4b`; and the entry of the photo
`7c9e6679-7425-40de-944b-e07fc1f90ae7` in it:

```text
0000000000319750 000001a2a85ec319 00 ffffffffffffffff 0a 696d6167652f6a706567 000c 494d475f303034322e6a7067 00ad 53484b010401…
0005 5472697073
6f1c2b3a4d5e4f608a7b9c0d1e2f3a4b 7c9e6679742540de944be07fc1f90ae7
```

Wiped, a photo, an album and an entry:

```text
0000000000000000 0000000000000000 00 ffffffffffffffff 00 0000 0000
0000
00000000000000000000000000000000 00000000000000000000000000000000
```

### Writing

As [Drive's writing](../drive/spec.md#writing), with one read of the
database for all three tables. An entry goes in also when its album or its
photo is not here. The capture file is never in a backup: no backup starts
while there is one.

### Reading data version 1

As in [Drive](../drive/spec.md#reading-data-version-1), with "photo" for
"file" and the limits of [these tables](#data). An entry that names an
album or a photo that is not in the backup is no reason to refuse:
[Which photos an album shows](#which-photos-an-album-shows) has a rule for
it.

### After a restore

As in [Drive](../drive/spec.md#after-a-restore), and: a photo that was
erased here stays erased. If another copy of Photos changed it after that,
the restore brings it back, but not its entries in albums that were wiped
here.

### Size

The record of `IMG_0042.jpg` takes 39 + 5 + 225 = 269 bytes in the body.
Its File entry takes 25 bytes and the stream, 3,250,109. An entry of an
album takes 39 + 11 + 32 = 82 bytes.

## Sync

As in [Drive](../drive/spec.md#sync): not in version 1, by the owner's
decision, and then for both apps together. The Sync app does not list
Photos.

## Permissions

| Permission | From | Why |
|---|---|---|
| `android.permission.USE_BIOMETRIC` | `core/security` | The system prompt ([ADR 0031](../../adr/0031-use-biometric-for-the-system-prompt.md)) |
| `android.permission.HIDE_OVERLAY_WINDOWS` | `core/security` | The security screens ([ADR 0033](../../adr/0033-hide-overlay-windows-for-the-security-screens.md)) |

1. No other permission: no network (hard rule 4), no storage, no photos
   and videos, no location, no notifications, no camera, no foreground
   service. Photos never declares the camera permission
   ([Meals](../meals/spec.md#taking-a-photo), point 3).
2. The manifest rules of Water: `DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`
   and the receiver of `androidx.profileinstaller` removed, Android's own
   backup and device transfer off.
3. The manifest says that Photos plays every kind of video that Android
   can convert, HEVC and HDR
   (`android.media.PROPERTY_MEDIA_CAPABILITIES`). Without it, Android may
   hand Photos a converted video in place of the original.
4. Exported: `PhotosActivity`, and the handover screen and status provider
   of `core/security`, authority `app.shkriuss.photos.keeper`
   ([ADR 0041](../../adr/0041-the-handover-between-apps.md)).
   `PhotosActivity` has no intent filter but the launcher's, and takes no
   photo from another app.
5. Not exported: `SaveCopiesActivity`; the camera provider, with
   `grantUriPermissions`; and two receivers registered at runtime, as in
   Drive: the screen-off receiver of the app lock, and one that hears that
   headphones were pulled out, only while a video plays.
6. The app lock screen leaves out "Show the text in notifications", as in
   Notes.

## TalkBack

As in Water and Notes, and:

1. A square is one item: "Photo, 24 December 2026, 14:05" or "Video, ...",
   with its state, and in the trash with the days left. Its actions are
   "Choose" and "Move to trash", and in the trash those of its menu.
2. The days are headings, so TalkBack can go from day to day. **Go to a
   date** goes further.
3. While something is chosen, a square says "chosen" or "not chosen", the
   check of a day says "All of 24 December", and the number in the top bar
   is announced as it changes.
4. An album is one item: "Trips, album, 214 photos".
5. An open photo reads "Photo, 24 December 2026, 14:05", with the actions
   "Next", "Previous", "Zoom in" and "Zoom out". The controls of a video
   are as in [Drive](../drive/spec.md#talkback), point 4.
6. Photos does not know what is in a picture and does not guess.
7. "Adding 3 of 12" is announced when a photo starts. The progress dialogs
   read their percent, or "3 of 120".
8. Errors under a field, the lines above the timeline and the snackbars
   are announced.

## Changes to shared modules

| Module | Change |
|---|---|
| `core/photos` | The camera part keeps a photo as the camera wrote it, and keeps it over a stop, as an option that the app names. Meals and Shelf do not change. The thumbnail's size and shape come from the app. The photo view gets swiping to the next one. |
| `core/design` | A grid of squares with headings of days and choosing several. An icon for each new action. |
| `core/crypto`, `core/backup` | Nothing beyond what [Drive](../drive/spec.md#changes-to-shared-modules) brings |
| `android/settings.gradle.kts` | The include lines of Photos' two modules, with the owner's sentence |
| The APK rules check | Photos' allow list of the two permissions, with the owner's sentence |

1. What only Photos does stays in `feature/photos`: reading the time and
   the place, comparing copies, the picture without details and saving
   many into a folder
   ([ADR 0054](../../adr/0054-repeated-app-code-moves-into-core.md#the-rule)).
2. Samples in the Catalog, tests and screenshots, as for every component.
   For the apps that are there, nothing changes.
3. Photos is built after Drive, whose code for large files, thumbnails,
   the player and the trash it needs. What both hold of the trash moves
   into `core` then, by the same rule.

## Out of scope for version 1

- Sync, and photos that are only on the server.
- Adding new photos by itself, and watching the gallery. That needs a
  storage permission.
- Deleting the original after adding it.
- Taking a video, taking a photo without the camera app.
- Sharing, **Open with**, taking shares from other apps, and being a
  picker for other apps.
- Editing: turning, cropping, filters. Changing or removing details in the
  original. A video without its place.
- A map, a search for a place, faces, things or text. Search by file name.
- Favourites, tags, captions, ratings, hidden photos, a lock for one
  album, a cover you choose, an own order in an album, albums inside
  albums.
- Changing the time of several photos at once.
- The moving part of a motion photo, animations, slide shows, casting.
  The whole file is kept, so a saved copy still has them.
- Finding photos that are alike but not the same.
- The length of a video on its square, a slider for the timeline, views by
  month or year.
- A backup of only what is new, long work that goes on when you leave.
- Widgets, wallpapers, Wear OS, Georgian, "restore as it was".

## Decided by the owner

The app's rules are those of
[Drive](../drive/spec.md#decided-by-the-owner), whose four answers hold
here too: no sync in version 1, 4 GB for one file, a trash for 30 days,
and names under Android's own encryption. And four answers for Photos:

1. **The place stays in the photo**, encrypted, and the photo is kept
   exactly as it is. A copy can be saved as it is or without place and
   details. Photos come in through the file picker, many at once.
2. **One timeline by day, and albums.** A photo can be in several.
3. **A photo can be taken from inside Photos**, with the phone's camera
   app. Photos only, no videos. The owner accepted that it lies in Photos'
   private folder without Photos' own encryption until you come back and
   unlock Photos.
4. **Many photos can be saved at once**, into one folder picked in
   Android's picker. The owner accepted that Android lets Photos see what
   is in that folder. Photos only writes new files there and gives the
   access back.

The plan that came with these questions, and that the owner agreed to,
also had: photos and videos; the timeline, one photo with swiping, the
albums, the trash and Settings; the time stored in the photo, else the
file's, which can be corrected by hand; the place never outside the
encrypted photo; an exact copy not added again; originals that stay until
you delete them, "added" only once they are safely stored, and word of an
import that was cut off; one backup file with everything; no storage and
no camera permission; and what is left out.

## Assumptions

Choices this page made without a decision by the owner on that point.

1. Limits: 100,000 photos, 1,000 albums, 1,000 photos of a pick, a name of
   100 characters for an album, 100 MB and 210 million pixels for a
   picture that shows.
2. The time has no time zone. Photos of a journey are in the order of the
   clocks where they were taken, not of the real moments.
3. A video's time is changed to the zone the phone has when it is added.
4. An exact copy is found by comparing bytes, and no hash is stored.
5. A photo of the camera is added also after **Cancel**, if the camera left
   one, and one that cannot be added stays until you decide.
6. The dialog of a copy preselects nothing, since either mistake can hurt:
   the place in a copy that was not meant to have it, or a smaller picture
   as the only one left.
7. The picture without details has at most 50 million pixels, at quality
   95, and a name that tells no time.
8. Saving many stops at the first write that fails, but not at a photo
   that cannot be opened.
9. An album is deleted for good, after a question. Its photos stay.
10. The trash shows thumbnails, unlike Drive's, since a file name does not
    say which photo it is.
11. A thumbnail is a square of at most 360 pixels.
12. The file name of a photo cannot be changed, and two can be the same.
13. A fixed binary content. The type names are the table names.
14. The words of every screen, dialog and snackbar.

## Open

1. **Read in Android's source, and to be shown on the emulator:** that the
   access to a folder ends with `SaveCopiesActivity`, and that the file
   picker leaves the place in a photo. If the access does not end, the
   question goes back to the owner. A storage app that takes the place out
   by itself cannot be noticed.
2. **A time that only Photos knows**, set by hand or taken from the file,
   is lost in a saved copy. It is in every backup. To put it into the copy,
   Photos would have to change the file.
3. **Large RAW photos** past 100 MB show only their thumbnail's sign, and
   are saved as they are.
4. **Speed at the limits.** A timeline of 100,000 photos, and their
   thumbnails after a restore, are not measured.
5. **Memory.** A picture of 100 MB is read whole to show it. On a phone
   with little memory it may not show. Not measured.
6. **Drive's open points** 4 to 8
   ([Open](../drive/spec.md#open)): the room a damaged database takes,
   damage that nobody has seen, backups made before an erase, one ID in two
   record types, and a new recovery key.
