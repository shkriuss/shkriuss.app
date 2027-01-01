# Shelf changelog

Shelf (`app.shkriuss.shelf`) keeps a list of the things you own and where
each one is, with photos if you want them, and finds them again with
search. Its specification is
[docs/apps/shelf/spec.md](../../../docs/apps/shelf/spec.md).

## Unreleased

Not released yet.

- **Items** lists everything you own by name, each with its first photo,
  where it is and how many there are. The search looks in names, spots,
  notes and the names of places.
- **Places** lists your places with the number of items in each. A tap
  opens a place with its items. On a tablet it opens beside the list. A
  place can be renamed and deleted. If you delete it, its items stay,
  under No place.
- **Add an item** writes an item with its name, its place, the exact spot,
  how many there are, a note and up to 4 photos. A tap on an item opens it
  to change or delete it. The form asks before it closes with changes, and
  writes only what you changed. If it cannot be saved, it stays or opens
  again, and shows why. A new place can be made in the form.
- **Take a photo** uses the phone's camera app, and **Choose photos**
  Android's photo picker. A tap on a photo shows it large, with zoom and
  **Save a copy**. Photos are made, encrypted, read and copied with the
  code that Meals uses.
- **Settings** says how much room the photos take, and has backup and
  restore, the recovery key, the app lock, the version, and **Licences**:
  the parts made by others that Shelf contains, each with its notice and
  its licence.
- **Make a backup** writes one encrypted file with every item, place and
  photo to the place you pick, and reads it again to check it. Shelf first
  checks every photo, and says how many are missing or damaged and so not
  in the backup. What you deleted before is wiped first, so the new backup
  does not hold it. If Shelf is closed before the backup or a restore is
  done, it says so when you open it again.
- **Restore a backup** checks the whole file, says when it was made and
  how many items and photos it holds, and asks. Of each record the newer
  edit stays, so nothing is lost and nothing is there twice, also when you
  restore the same file again. If the file is damaged or there is no room
  for it, nothing changes. A photo that is missing on the phone, or that
  Shelf found damaged, comes back from the backup.
- The **recovery key** comes when it is first needed: for a backup, a
  restore or the **app lock**. One made in another app of the suite works
  here too. The keys of the photos you already have are then moved to it,
  so your backups open on another phone.
- If the file with the items is damaged or gone, Shelf says so, and asks
  before it starts empty. Then you can restore your latest backup.
- TalkBack reads each item and each place as one item: "Folding chair,
  Storage room, Box 3, top shelf, 2 pieces".
- Everything Shelf stores is on the phone: places, items and the records
  of their photos in one database, and each photo in a file of its own,
  encrypted with its own key.
- Items and places are in the order of the phone's language.
- Deleting an item or a place offers **Undo**, also under the buttons of a
  form that you open meanwhile. When the Undo ends, what was deleted is
  wiped, and the files of the photos are removed. At every start Shelf
  wipes what a stop left.
- Every screen, sheet, dialog and menu of Shelf is behind the app lock,
  and a test checks it for each. Shelf does not sync yet.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#shelf-appshkriussshelf)).
  No camera permission, no network, no notifications, no storage.
- No other app can reach any part of Shelf but its screen, the two parts
  of the handover between apps and the courier provider of sync. The
  handover gives another app of the suite its keys only when you allow it
  on Shelf's screen, and the courier provider answers nothing until Shelf
  syncs. The camera provider is not exported, and opens only the file of a
  photo that Shelf waits for.
