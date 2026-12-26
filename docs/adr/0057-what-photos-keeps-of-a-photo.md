# 0057 What Photos keeps of a photo, and where

- Status: Accepted
- Date: 2026-12-26
- Source: the specification of Photos
  ([spec.md](../apps/photos/spec.md)). On 2026-12-26 the owner decided
  that a photo is kept exactly as it is, with its place, that a copy can be
  saved with or without place and details, that photos come in through the
  file picker, and that a photo can be taken from inside Photos with the
  phone's camera app. The owner also agreed to the plan by which the place
  is never outside the encrypted photo, and a photo's day is the clock time
  stored in it. Claude proposed the rest.

## Context

- A photo file holds more than the picture: when it was taken, often where,
  and with which camera. Some of it cannot be found out later.
- Meals and Shelf store a small new JPEG with none of this. A photo there
  belongs to a meal or a thing. In Photos it is the thing itself, and often
  the only copy once the original is deleted.
- Android has two pickers. Its photo picker takes the place out of a photo,
  gives a number in place of the file name, and gives at most 100 photos.
  Newer versions of it let an app ask for the place, and the user can say
  no. Its file picker gives the file as it is.
- The database is protected by Android's encryption only
  ([0004](0004-room-on-system-sqlite-no-sqlcipher.md)). With the app lock
  on, the photos stay closed to someone who can read the phone's storage,
  and the database does not.
- Cameras write the time as a clock showed it. Many do not write the time
  zone.
- What a stored value means cannot change later without a new data version
  ([backup-format.md](../architecture/backup-format.md#the-data-version)).
- [0056](0056-large-files-and-their-thumbnails.md), point 6, says that no
  plain bytes are on the phone's storage. A camera app can only write a
  photo in plain.

## Decision

1. **The original is kept byte for byte**, as every large file. Photos
   never changes it.
2. **Photos come in through the file picker**, not the photo picker.
3. **The place, the camera and the other details stay inside the encrypted
   photo.** No column, thumbnail, log or error message holds them.
   **Details** reads them from the photo each time.
4. **The time is the one detail that the database holds too**, since the
   timeline needs it. It is a clock time with no time zone, with a mark for
   where it comes from: the photo, the file, the day it was added, or the
   user.
5. **A copy without place and details is a new JPEG made from the
   pixels.** Nothing is cut out of the original's bytes.
6. **A photo from the camera app lies in one private file in plain until
   it is added.** This is the one exception to
   [0056](0056-large-files-and-their-thumbnails.md), point 6. The file is
   cut to zero and deleted only after the encrypted photo and its record
   are safely stored. If the photo cannot be added, the file stays until it
   can, or until the user discards it.

## Options rejected

- **Taking the place out when a photo is added.** The owner chose against
  it: what was taken out cannot come back.
- **The photo picker**, also with its new question for the place. It hides
  the file name, stops at 100, and whether the question is there depends on
  the phone's version of the picker.
- **A column for the place**, for a map or a search. Someone who reads the
  database would see where every photo was taken. A later version that
  wants it needs a decision of its own.
- **The moment in UTC, with or without a zone**, as events have
  ([0055](0055-events-keep-their-clock-time-and-time-zone.md)). A photo
  often holds no zone, so it would have to be guessed. A photo does not
  repeat and reminds of nothing, so the moment is not needed. What the
  photo says about its zone stays in it.
- **Cutting the details out of the file**, to keep the picture as sharp as
  it was. Android can write details only into some kinds of files, not into
  HEIC or video, and a part that was missed would go out unseen.
- **A hash of each photo**, to find copies. It would prove to someone who
  reads the database that a photo they know is there. The size, the time
  and the name only hint at it, strongly. Comparing the bytes needs no
  hash.
- **Deleting the camera's file at the next start**, as Meals does. In
  Photos that file can be the only copy.
- **A camera inside Photos.** It needs the camera permission.

## Consequences

- Sorting by place, a map and a search for a place need a new decision.
- **Details** has to open the photo, so it takes a moment, and it shows
  nothing of the kind for a photo that is not on the phone.
- Photos of a journey are in the order of the clocks, not of the moments.
- A video can only be saved as it is, with the place that it may hold.
- While a photo from the camera is not added, no backup can be made.
- Someone who has a photo already can tell from the size, the time and the
  name in the database, almost for sure, that Photos has it too.
- [data-inventory.md](../security/data-inventory.md) and
  [permissions.md](../security/permissions.md) get the camera's file and
  its provider when Photos is built.
