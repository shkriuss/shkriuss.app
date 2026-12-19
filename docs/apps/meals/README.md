# Meals

Documents for Meals (`app.shkriuss.meals`): keep a log of what you
eat, meal by meal, with photos encrypted on the phone.

Pages:

- [Specification](spec.md): every screen, how photos are taken, shrunk,
  encrypted and wiped, the data and its limits, what happens when
  something goes wrong, backup contents, sync, permissions and TalkBack
  notes, and what is out of scope for version 1.

Code, once it is built:

- `android/feature/meals`: the data and logic, the photos, backup and
  restore, sync, and the screens.
- `android/app/meals`: the app.
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
