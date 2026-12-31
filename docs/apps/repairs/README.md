# Repairs

Documents for Repairs (`app.shkriuss.repairs`): keep a log of the
repairs and services of your things, with the cost, photos encrypted on
the phone, and a reminder for the next one.

Pages:

- [Specification](spec.md): every screen, the next one and when it
  reminds, costs, photos, the data and its limits, deleting and the
  wipe, what happens when something goes wrong, backup contents, sync,
  permissions and TalkBack notes, and what is out of scope for
  version 1.

Decisions:

- [ADR 0048](../../adr/0048-money-as-whole-minor-units.md): money as
  whole minor units. Repairs is the second app that follows it.

- [ADR 0042](../../adr/0042-wiping-the-content-of-deleted-records.md):
  the wipe of a deleted record's content.
- [ADR 0046](../../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md):
  a photo of a deleted entry goes with the entry's time.

Code:

- `android/feature/repairs`: the data, the logic with the reminders, and
  the screens. The recovery key and the app lock in Settings, Licences,
  backup and restore, and sync are not built yet.
- `android/app/repairs`: the app, which shows the screens.
- `android/core/money`, `android/core/photos` and `android/core/notify`:
  the code for money, for photos, and for alarms and notifications,
  shared with other apps.
- What changed:
  [CHANGELOG.md](../../../android/app/repairs/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
