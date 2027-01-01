# Repairs changelog

Repairs (`app.shkriuss.repairs`) keeps a log of the repairs and services
of your things, with what each one cost, photos if you want them, and a
reminder for the next one. Its specification is
[docs/apps/repairs/spec.md](../../../docs/apps/repairs/spec.md).

## Unreleased

Not released yet.

- **Things** lists your things by name, each with how many entries it has
  and its earliest next one, and **Other** for the entries that name no
  thing. A tap opens a thing: its total for each currency, and its
  entries, the latest first. On a tablet it opens beside the list.
- **New thing** adds a thing. Its menu has **Rename** and **Delete
  thing**, which says first how many entries and photos go with it.
- **Next** lists what is overdue and what is to come, the soonest first.
- **Add an entry** opens the form: what was done, repair or service, the
  thing, the date, the cost and its currency, up to 8 photos, a note, and
  the next one, with its day and time. The form asks before it closes with
  changes, and writes only what you changed. If it cannot be saved, it
  stays or opens again, and shows why.
- **Log it**, on an entry with a next one, opens a new entry that takes
  over from the last one. When you save it, the last one no longer has a
  next one, both in one write.
- A photo comes from the phone's camera app or from Android's photo
  picker. A tap opens it large, with **Save a copy**.
- **Settings** has how many photos Repairs keeps and how much room they
  take, backup and restore, the recovery key, the app lock, the version,
  and **Licences**: the parts made by others that Repairs contains, each
  with its notice and its licence.
- **Make a backup** writes one encrypted file with every thing, entry and
  photo to the place you pick, and reads it again to check it. What you
  deleted before is wiped first, so the new backup does not hold it.
  Before that, Repairs checks every photo. A photo that is missing or
  damaged on this phone, or cannot be read, is not in the backup, and
  Repairs says how many. A backup and a restore go on when you tap a
  reminder meanwhile, and its entry opens after them. If Repairs is
  closed before one is done, it says so when you open it again.
- **Restore a backup** checks the whole file, says when it was made and
  how many entries and photos it holds, and asks. Of each record the newer
  edit stays, so nothing is lost and nothing is there twice, also when you
  restore the same file again. A photo that is missing on this phone, or
  that Repairs found damaged, comes back from the backup. A next one that
  the backup brings reminds from then on, but not for a time that has
  passed. If the records cannot be restored, nothing changes.
- The **recovery key** comes when it is first needed: for a backup, a
  restore or the **app lock**. One made in another app of the suite works
  here too. After that, the keys of your photos are sealed again with keys
  that come from it.
- Everything Repairs stores is on the phone: things, entries and the
  records of their photos in one database, and each photo in a file of its
  own, encrypted with its own key.
- Costs are whole minor units, never floating point, each currency for
  itself.
- If the file with your repairs is damaged or gone, Repairs says so, and
  asks before it starts empty. Then you can restore your latest backup.
- TalkBack reads each thing, entry and next one as one item, with an
  amount and its currency in words.
- An entry can have a next one, with a day and a time, and reminds of it
  with a notification, once, at that time. If the phone was off then, it
  comes late and says "Missed". **Remind me tomorrow** on it brings it
  back a day later at the same time. It goes when you change, log or
  delete the next one. **Undo** of a delete brings the reminder back too.
- A reminder on screen stays until you answer it, also if the phone's
  storage was full and Android stopped Repairs meanwhile.
- A reminder shows what was done and the name of the thing. With the app
  lock on, it shows neither.
- A tap on a reminder opens the entry in its thing. When you first save
  an entry with a next one, Repairs explains what notifications are for,
  and then Android asks. While they are off, Things and Next say that your
  reminders are silent.
- Deleting an entry or a thing offers **Undo**, also under the buttons of
  a form that you open meanwhile. A thing is deleted with its entries and
  their photos. When the Undo ends, what was deleted is wiped, and the
  files of the photos are removed. At every start Repairs wipes what a
  stop left.
- Every screen, sheet, dialog and menu of Repairs is behind the app lock,
  and a test checks it for each. Repairs does not sync yet.
- Permissions: three for the reminders and the two of the app lock's
  screens
  ([permissions.md](../../../docs/security/permissions.md#repairs-appshkriussrepairs)).
  No camera permission, no network, no storage.
- No other app can reach any part of Repairs but its screen, the two parts
  of the handover between apps and the courier provider of sync. The
  handover gives another app of the suite its keys only when you allow it
  on Repairs' screen, and the courier provider answers nothing until
  Repairs syncs. The camera provider is not exported, and opens only the
  file of a camera that you started from the form.
