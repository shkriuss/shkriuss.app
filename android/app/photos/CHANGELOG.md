# Photos changelog

Photos (`app.shkriuss.photos`) keeps your photos and videos on your
phone, each one encrypted and exactly as it was, by the day it was taken
and in albums. Its specification is
[docs/apps/photos/spec.md](../../../docs/apps/photos/spec.md).

## Unreleased

Not released yet.

- **Photos** shows your photos and videos as a grid of squares, under the
  day they were taken, the latest first. **Go to a date** in the menu jumps
  to a day. A tap does not open a photo yet.
- **Add photos and videos** takes photos and videos of up to 4 GB from
  Android's file picker, several at once, one after the other, with how far
  each one is, and **Stop**. Before the first time Photos says that the
  original stays where it is. Only a whole file is added, byte for byte.
  Photos says that photos were added once the phone has stored them for
  good, and which were not added and why. If Android stops Photos before
  that, Photos says at the next start that some may be missing.
- The day of a photo is the time that the camera wrote into it, or else
  when its file last changed. The place and the other details stay inside
  the encrypted photo, and nothing reads them yet. Android's file picker
  can take the place out of a photo or a video before Photos gets it.
- A photo that is in Photos already, byte for byte, is not added again.
- Each photo and video gets a small square picture for the grid, encrypted
  with a key of its own. It is made on the phone, and goes with its photo.
  A picture that was made to fill the memory of the phone, and ended
  Photos twice, is not tried again by itself.
- A long press chooses photos, one by one or a whole day with the check at
  its heading, to move them to the trash or add them to an album at once.
  **Undo** brings back what went to the trash.
- **Albums** shows your albums by name, each with its newest photo and how
  many photos it has. **New album** makes one, with a name of up to 100
  characters that no other album has. An open album shows its photos by
  day, as **Photos** does. What you add there goes into the album too. A
  photo can be in several albums, and adding it again changes nothing.
- **Remove from album** takes photos out of an album, with **Undo**.
  **Delete album** asks first. Both leave the photos in Photos.
- **Trash** keeps what you move there for 30 days and then erases it. It
  says how long each photo still has. **Restore** brings a photo back.
  **Erase now** and **Empty trash** ask first. Erasing clears the record and
  the photo's places in albums, and removes the file. A wrong clock does not
  empty the trash.
- **Settings** says how many photos and videos there are, how much room they
  take, how much is in the trash and how much room is free on the phone. It
  has the version and **Licences**: the parts made by others that Photos
  contains, each with its notice and its licence.
- If the file with your photos is damaged or gone, Photos says so, and asks
  before it starts empty.
- TalkBack reads each photo as one, "Photo, 24 December 2026, 14:05", and
  each album too: "Trips, album, 214 photos".
- Everything Photos stores is on the phone: the records of the photos in one
  database, and each photo or video in a file of its own, encrypted with its
  own key.
- Another time for a photo is in place behind the screens that come next.
- Every screen, dialog, sheet and menu of Photos is behind the app lock, and a test
  checks it for each. The recovery key, the app lock and backup have no
  place in Settings yet.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#photos-appshkriussphotos)).
  No network, no storage, no access to the gallery, no camera, no
  notifications.
- No other app can reach any part of Photos but its screen and the two
  parts of the handover between apps, which give nothing, since Photos
  keeps no recovery key yet.
