# Drive changelog

Drive (`app.shkriuss.drive`) keeps files of any kind in folders on your
phone, each one encrypted. Its specification is
[docs/apps/drive/spec.md](../../../docs/apps/drive/spec.md).

## Unreleased

Not released yet.

- The app starts, and shows one line: "Drive's screens are not built
  yet." The screens replace it.
- Everything Drive stores is in place, behind the screens that come next:
  folders and the records of files in one database on the phone, and each
  file in a file of its own, encrypted with its own key.
- Files of any kind and up to 4 GB can be added, one after the other, with
  how far each one is, and **Stop**. Only a whole file is added. Drive
  says that files were added once the phone has stored them for good. If
  Android stops Drive before that, Drive says at the next start that some
  may be missing. No screen adds one yet.
- Folders go 20 levels deep. Renaming, moving several items at once, and
  names that are taken work as the specification says.
- The trash keeps what you move there for 30 days and then erases it. A
  wrong clock does not empty it. **Undo**, restoring, and erasing at once
  are in place too. Erasing clears the record and removes the file.
- The order of the lists, by name or the newest first, and the search in
  all folders work as plain code, with tests.
- Every screen of Drive is behind the app lock, and a test checks it for
  every screen, from now on.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#drive-appshkriussdrive)).
  No network, no storage, no camera, no notifications.
- No other app can reach any part of Drive but its screen and the two
  parts of the handover between apps, which give nothing, since Drive
  keeps no recovery key yet.
