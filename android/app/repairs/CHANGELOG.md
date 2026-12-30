# Repairs changelog

Repairs (`app.shkriuss.repairs`) keeps a log of the repairs and services
of your things, with what each one cost, photos if you want them, and a
reminder for the next one. Its specification is
[docs/apps/repairs/spec.md](../../../docs/apps/repairs/spec.md).

## Unreleased

Not released yet.

- The app starts, and shows one line: "Repairs' screens are not built
  yet." The screens replace it.
- Everything Repairs stores is in place, behind the screens that come
  next: things, entries and their photos, in one database on the phone,
  and each photo in a file of its own, encrypted with its own key.
- Costs are typed and added up with the code that Budget uses: whole
  minor units, each currency for itself. Photos are made, encrypted, read
  and copied with the code that Meals uses. No screen uses either yet.
- The rules of the specification work as plain code, with tests: the
  limits of every value; the lists of things, of a thing's entries and of
  what comes next, with what is overdue; the totals of a thing; and the
  entry form, which asks before it closes with changes and writes only
  what you changed.
- **Log it** opens a new entry that takes over from the last one. When
  you save it, the last one no longer has a next one, both in one write.
- An entry can have a next one, with a day and a time, and reminds of it
  with a notification, once, at that time. If the phone was off then, it
  comes late and says "Missed". **Remind me tomorrow** on it brings it
  back a day later at the same time. It goes when you change, log or
  delete the next one. **Undo** of a delete brings the reminder back too.
- A reminder on screen stays until you answer it, also if the phone's
  storage was full and Android stopped Repairs meanwhile.
- A reminder shows what was done and the name of the thing. With the app
  lock on, it shows neither.
- The reminders wait for the screens: nothing can be typed yet, no screen
  asks Android for notifications, and a tap on one only opens Repairs.
- Deleting an entry or a thing offers **Undo**. A thing is deleted with
  its entries and their photos. When the Undo ends, what was deleted is
  wiped, and the files of the photos are removed. At every start Repairs
  wipes what a stop left.
- Every screen of Repairs is behind the app lock, and a test checks it for
  every screen, from now on.
- Permissions: three for the reminders and the two of the app lock's
  screens
  ([permissions.md](../../../docs/security/permissions.md#repairs-appshkriussrepairs)).
  No camera permission, no network, no storage.
- No other app can reach any part of Repairs but its screen, the two parts
  of the handover between apps and the courier provider of sync. The
  handover gives nothing, since Repairs keeps no recovery key yet, and the
  courier provider answers nothing until Repairs syncs. The camera
  provider is not exported, and opens nothing until a screen starts the
  camera.
