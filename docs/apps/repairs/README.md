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

Code, once it is built:

- `android/feature/repairs`: the data and logic, the reminders, backup
  and restore, sync, and the screens.
- `android/app/repairs`: the app.
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
