# Meals

Documents for Meals (`app.shkriuss.meals`): keep a log of what you
eat, meal by meal, with photos encrypted on the phone.

Pages:

- [Specification](spec.md): every screen, how photos are taken, shrunk,
  encrypted and wiped, the data and its limits, what happens when
  something goes wrong, backup contents, sync, permissions and TalkBack
  notes, and what is out of scope for version 1.

For users:

- The user guide: [meals.md](../../user/meals.md), with the known
  problems.
- What Meals stores, and what leaves the phone:
  [data-inventory.md](../../security/data-inventory.md#meals-appshkriussmeals).

Code:

- `android/feature/meals`: the data and logic, with the records of the
  photos, backup and restore, the recovery key and the app lock, sync,
  and the screens.
- `android/core/photos`: the making, the encryption and the reading of
  photos, the camera, the photos of an open form and the photo view,
  shared with other apps.
- `android/app/meals`: the app, which shows the screens.
- What changed: [CHANGELOG.md](../../../android/app/meals/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
