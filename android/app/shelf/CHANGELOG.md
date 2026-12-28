# Shelf changelog

Shelf (`app.shkriuss.shelf`) keeps a list of the things you own and where
each one is, with photos if you want them, and finds them again with
search. Its specification is
[docs/apps/shelf/spec.md](../../../docs/apps/shelf/spec.md).

## Unreleased

Not released yet.

- The app starts, and shows one line: "Shelf's screens are not built
  yet." The screens replace it.
- Everything Shelf stores is in place, behind the screens that come next:
  places, items and their photos, in one database on the phone, and each
  photo in a file of its own, encrypted with its own key.
- Photos are made, encrypted, read and copied with the code that Meals
  uses. No screen adds one yet.
- The rules of the specification work as plain code, with tests: the
  limits of every value; the lists by name, in the order of the phone's
  language; the search in names, spots, notes and place names; and the
  item form, which asks before it closes with changes and writes only what
  you changed.
- An item names its place. If you delete the place, the item stays, under
  No place.
- Deleting an item or a place offers **Undo**. When the Undo ends, what
  was deleted is wiped, and the files of the photos are removed. At every
  start Shelf wipes what a stop left.
- Every screen of Shelf is behind the app lock, and a test checks it for
  every screen, from now on.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#shelf-appshkriussshelf)).
  No camera permission, no network, no notifications, no storage.
- No other app can reach any part of Shelf but its screen, the two parts
  of the handover between apps and the courier provider of sync. The
  handover gives nothing, since Shelf keeps no recovery key yet, and the
  courier provider answers nothing until Shelf syncs. The camera provider
  is not exported, and opens nothing until a screen starts the camera.
