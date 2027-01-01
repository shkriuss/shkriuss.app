# 0062 AndroidX ExifInterface reads the time in a picture

- Status: Accepted
- Date: 2027-01-01
- Source: the specification of Photos
  ([spec.md](../apps/photos/spec.md#the-time-of-a-photo)), which left the
  reader open. On 2027-01-01 the owner chose the library.

## Context

- Photos puts a picture on the day it was taken. Cameras write the time
  into the picture as Exif: in JPEG, PNG, WebP, HEIC and AVIF, and in the
  raw formats of several camera makers, each at another place.
- Android has a reader for it, `android.media.ExifInterface`. Android Lint
  refuses it and asks for the AndroidX one: a fault in Android's own class
  is fixed only with an update of the phone. Lint is not weakened here
  (rule 9 of [CLAUDE.md](../../CLAUDE.md)).
- A picture can come from anyone, and can be made to break its reader. The
  reader runs in the process of Photos, which also holds the keys while
  Photos is open.
- `androidx.exifinterface` 1.4.2 is Java only. It asks for no permission,
  has no screen, service or provider, and needs only
  `androidx.annotation` and `org.jspecify`, which every app of the suite
  has already. Google signs it with the same key as the other AndroidX
  libraries.
- Read in its source: it takes a failed read for the end of the picture.
  A picture can be made so that it runs out of memory or out of stack, or
  copies the same piece of it for hours. Then it asks for no more bytes,
  and nothing can end it. Its `getLatLong()` writes a place that it cannot
  read to the phone's log. While it opens a picture it logs only what is
  wrong with the structure, such as an impossible size in pixels. It logs
  more on a phone where a developer has turned that on for this library.

## Decision

1. Photos uses `androidx.exifinterface:exifinterface`, version 1.4.2. No
   other module does.
2. Only `PhotoTimes` in `feature/photos` calls it, when a photo is added
   and for **Use the time in the photo**. It reads the three times and
   their parts of a second, and nothing else.
3. It gets the decrypted bytes as a stream, never a file. A failed read of
   the storage is kept beside it, so it never counts as "no time".
4. Whatever the picture does to it, also running out of memory or stack,
   the picture has no time and is added all the same. It runs on a thread
   of its own, and Photos waits for it at most 10 seconds, and no longer
   than until **Stop**. A thread that is left behind gets no more bytes of
   the picture. It works on, behind everything else, until it is done or
   Photos ends. It also keeps what it copied out of the picture, and a
   small one can be made so that this fills the memory of Photos. Then
   Android may end Photos. Nothing that is stored is lost by it, and the
   next start says that some photos may be missing. Android's reader of
   videos gets the same thread and the same wait.
5. **Details** may use it too. It must not call `getLatLong()`: it takes
   the raw values and reads the place itself, since nothing of a photo
   may be in the log.
6. It writes nothing. A copy without details is made from the pixels
   ([0057](0057-what-photos-keeps-of-a-photo.md), point 5).

## Options rejected

- **Android's own class, with Lint told to be silent.** It weakens Lint,
  and a fault in it stays on a phone that gets no updates.
- **A reader of our own.** Some hundred lines for JPEG alone, more for
  each other format, and all of it reads files from strangers. Raw
  pictures and HEIC would have no time at first.
- **No time from a picture.** The file's time is wrong as soon as a
  picture was copied, sent or downloaded, so old photos would all show on
  the day they came to the phone. Photos would lose its order.

## Consequences

- Photos ships one more library. Its Licences screen names it, as every
  other.
- A new version of it is looked at as every dependency: what it logs, and
  that points 3 and 4 still hold. Tests of `PhotoTimes` cover both, with
  pictures made to break it.
- Photos compares a picked picture only with stored ones that hold the
  same time, or whose time came from elsewhere. If a new version reads
  another time in the same picture, an exact copy of a picture that was
  added before can be added once more. Nothing is lost by that.
- The time of a video needs no library. Android's `MediaMetadataRetriever`
  reads it in a process of its own. The library also uses it for HEIC and
  AVIF.
