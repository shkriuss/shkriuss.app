# Photos

Documents for Photos (`app.shkriuss.photos`): keep your photos and videos
encrypted on your phone, by the day they were taken and in albums.

Pages:

- [Specification](spec.md): every screen, how photos come in from the
  file picker and the camera, which day a photo belongs to, its place and
  other details, albums, saving copies, the trash, the data and its
  limits, what happens when something goes wrong, backup contents,
  permissions and TalkBack notes, and what is out of scope for version 1.
- [Large files](../../architecture/large-files.md): how the photos, the
  videos and their thumbnails are stored, as in Drive.

Decisions:

- [ADR 0056](../../adr/0056-large-files-and-their-thumbnails.md): large
  files and their thumbnails.
- [ADR 0057](../../adr/0057-what-photos-keeps-of-a-photo.md): what Photos
  keeps of a photo, and where.
- [ADR 0062](../../adr/0062-androidx-exifinterface-reads-the-time-in-a-picture.md):
  the library that reads the time in a picture.

Code:

- `android/feature/photos`: the data and logic, with the adding of picked
  photos, their time, their thumbnails, the albums and the trash, and the
  screens: the timeline, the trash and Settings. An open photo, the albums,
  the camera, the recovery key and the app lock in Settings, Licences, and
  backup and restore are not built yet.
- `android/app/photos`: the app, which shows the screens.
- `android/core/photos`: the code for encrypted files, shared with other
  apps.
- What changed:
  [CHANGELOG.md](../../../android/app/photos/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
