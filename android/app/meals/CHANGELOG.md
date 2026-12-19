# Meals changelog

Meals (`app.shkriuss.meals`) keeps a log of what you eat, meal by meal,
with photos if you want them, and encrypts every photo on your phone.
Its specification is
[docs/apps/meals/spec.md](../../../docs/apps/meals/spec.md).

## Unreleased

Not released yet.

- The app starts, and shows one line: "Meals' screens are not built
  yet." The screens replace it.
- Everything Meals stores is in place, behind the screens that come
  next: meals and the records of their photos, in one database on the
  phone, and each photo in a file of its own, encrypted with its own
  key.
- A photo is stored shrunk, as a JPEG at most 2,048 pixels on its long
  side, with nothing of the original but its pixels: no place, time or
  camera details. An image of more than 200 million pixels is refused
  before it is read. At most 2 GB of photos in all.
- The rules of the specification work as plain code, with tests: the
  limits of every value; Today, which moves at midnight; History with
  its days; the meal form, which writes only what changed, with up to
  4 photos; the state of each photo and why it cannot be opened; and
  **Save a copy** of a photo.
- Before the recovery key, the keys of photos come from a key on this
  phone only. Once the recovery key is set up, they move to it, one
  photo at a time, while Meals is open.
- Deleting a meal offers **Undo**. When the Undo ends, the meal and its
  photos are wiped. A photo removed in the form is wiped after the
  save. At every start Meals wipes what a stop left, and removes what
  the camera app wrote.
- Every screen of Meals is behind the app lock, and a test checks it
  for every screen, from now on.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#meals-appshkriussmeals)).
  No camera, no notifications, no network, no storage.
- No other app can reach any part of Meals but its screen, the two
  parts of the handover between apps and the courier provider of sync.
  The handover gives nothing, since Meals keeps no recovery key yet,
  and the courier provider answers nothing until Meals syncs.
