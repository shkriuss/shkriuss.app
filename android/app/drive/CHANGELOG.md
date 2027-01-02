# Drive changelog

Drive (`app.shkriuss.drive`) keeps files of any kind in folders on your
phone, each one encrypted. Its specification is
[docs/apps/drive/spec.md](../../../docs/apps/drive/spec.md).

## Unreleased

Not released yet.

- **Files** shows your folders and files, by name in the order of the
  phone's language or the newest first. Folders go 20 levels deep. On a
  tablet an open file shows beside the list. The search looks through the
  names of everything that is not in the trash, in every folder, and says
  where each match is.
- **Add files** takes files of any kind and up to 4 GB from Android's file
  picker, several at once, one after the other, with how far each one is,
  and **Stop**. Before the first time Drive says that the original stays
  where it is. Only a whole file is added. Drive says that files were added
  once the phone has stored them for good, and which were not added and
  why. If Android stops Drive before that, Drive says at the next start
  that some may be missing.
- **New folder**, **Rename**, **Move**, **Details** and **Move to trash**
  are in the menu of each item. A long press chooses several, to move them
  or put them in the trash at once.
- A text of up to 1 MB opens inside Drive. Any other file shows its name,
  its kind and its size when it is open. Drive does not show what is in a
  picture, a video or a PDF yet, and has no thumbnails yet. An open file
  closes when Drive locks.
- **Save a copy** writes a file, decrypted, to the place you pick, with a
  progress bar and **Stop**.
- **Trash** keeps what you move there for 30 days and then erases it. It
  says how long each item still has. **Restore** brings an item back to its
  folder. **Erase now** and **Empty trash** ask first. Erasing clears the
  record and removes the file. A wrong clock does not empty the trash.
- **Undo** brings back what you just moved to the trash.
- **Settings** says how many files there are, how much room they take, how
  much is in the trash and how much room is free on the phone. It has the
  version and **Licences**: the parts made by others that Drive contains,
  each with its notice and its licence.
- If the file with your files and folders is damaged or gone, Drive says
  so, and asks before it starts empty.
- TalkBack reads each item as one: "ticket.jpg, picture, 2.4 megabytes,
  added 16 November 2026".
- Everything Drive stores is on the phone: folders and the records of files
  in one database, and each file in a file of its own, encrypted with its
  own key.
- Every screen, sheet, dialog and menu of Drive is behind the app lock, and
  a test checks it for each. The recovery key, the app lock and backup have
  no place in Settings yet.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#drive-appshkriussdrive)).
  No network, no storage, no camera, no notifications.
- No other app can reach any part of Drive but its screen and the two
  parts of the handover between apps, which give nothing, since Drive
  keeps no recovery key yet.
