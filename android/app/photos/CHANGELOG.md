# Photos changelog

Photos (`app.shkriuss.photos`) keeps your photos and videos on your
phone, each one encrypted and exactly as it was, by the day it was taken
and in albums. Its specification is
[docs/apps/photos/spec.md](../../../docs/apps/photos/spec.md).

## Unreleased

Not released yet.

- The app starts, and shows one line: "The screens of Photos are not built
  yet." The screens replace it.
- Everything Photos stores is in place, behind the screens that come next:
  the records of the photos, the albums and what is in them in one
  database on the phone, and each photo or video in a file of its own,
  encrypted with its own key.
- Photos and videos of up to 4 GB can be added, one after the other, with
  how far each one is, and **Stop**. Only a whole file is added, byte for
  byte. Photos says that photos were added once the phone has stored them
  for good. If Android stops Photos before that, Photos says at the next
  start that some may be missing. No screen adds one yet.
- The day of a photo is the time that the camera wrote into it, or else
  when its file last changed. It can be corrected. The place and the other
  details stay inside the encrypted photo, and nothing reads them yet.
- A photo that is in Photos already, byte for byte, is not added again. It
  goes into the album that was open.
- Each photo and video gets a small square picture for the timeline,
  encrypted with a key of its own. It is made on the phone, and goes with
  its photo. No screen shows one yet.
- Albums: making, renaming and deleting one, putting photos in and taking
  them out. A photo can be in several.
- The trash keeps what you move there for 30 days and then erases it. A
  wrong clock does not empty it. **Undo**, restoring, and erasing at once
  are in place too. Erasing clears the record and the photo's places in
  albums, and removes the file.
- Every screen of Photos is behind the app lock, and a test checks it for
  every screen, from now on.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#photos-appshkriussphotos)).
  No network, no storage, no access to the gallery, no camera, no
  notifications.
- No other app can reach any part of Photos but its screen and the two
  parts of the handover between apps, which give nothing, since Photos
  keeps no recovery key yet.
