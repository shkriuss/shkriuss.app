# Drive

Documents for Drive (`app.shkriuss.drive`): keep files of any kind in
folders on your phone, each one encrypted, and open many of them inside
the app.

Pages:

- [Specification](spec.md): every screen, how files are added, opened,
  saved, moved and erased, the trash, the data and its limits, what
  happens when something goes wrong, backup contents, permissions and
  TalkBack notes, and what is out of scope for version 1.
- [Large files](../../architecture/large-files.md): how the files and
  their thumbnails are stored. Photos will use the same.

Decisions:

- [ADR 0056](../../adr/0056-large-files-and-their-thumbnails.md): large
  files and their thumbnails.

Code:

- `android/feature/drive`: the data, the logic and the screens, with the
  adding of files and the trash. Of the files only a text opens. The
  pictures, the thumbnails, the player, the PDF process, the recovery key
  and the app lock in Settings, and backup and restore are not built yet.
- `android/app/drive`: the app, which shows the screens.
- `android/core/photos`: the code for encrypted files, shared with other
  apps.
- What changed:
  [CHANGELOG.md](../../../android/app/drive/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
