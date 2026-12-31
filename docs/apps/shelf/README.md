# Shelf

Documents for Shelf (`app.shkriuss.shelf`): keep a list of the things
you own and where each one is, with photos encrypted on the phone.

Pages:

- [Specification](spec.md): every screen, how items name their places,
  how photos are taken, encrypted and wiped, the data and its limits,
  what happens when something goes wrong, backup contents, sync,
  permissions and TalkBack notes, and what is out of scope for version
  1.

Decisions:

- [ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md):
  the wipe of a deleted record's content.
- [ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md):
  a photo of a deleted item goes with the item's time.

Code:

- `android/feature/shelf`: the data, the logic and the screens. The
  recovery key and the app lock in Settings, Licences, backup and restore,
  and sync are not built yet.
- `android/app/shelf`: the app, which shows the screens.
- `android/core/photos`: the code for photos, shared with Meals.
- What changed:
  [CHANGELOG.md](../../../android/app/shelf/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
