# Meals changelog

Meals (`app.shkriuss.meals`) keeps a log of what you eat, meal by meal,
with photos if you want them, and encrypts every photo on your phone.
Its specification is
[docs/apps/meals/spec.md](../../../docs/apps/meals/spec.md).

## Unreleased

- If Meals is closed before a backup or a restore is done, for example
  because you swipe it away or Android stops it in the background, it
  says so when you open it again. Before, nothing said so.
- If you tapped **Save** or **Cancel** twice quickly in the form of a
  meal, Meals could stop answering your taps until you turned the phone
  or closed Meals. Nothing was lost. Now the form always closes.
- The same could happen, very rarely, if you swiped the form away while
  Meals was saving, and the phone refused the save in that very moment,
  as when its storage is full. Now the form comes back and says so.
- It could also happen, very rarely, if the keyboard closed just as you
  swiped the form away. Now the form comes back up, and you can swipe it
  away again.
- If a name or a note that you pasted started with an invisible
  character and a space, every backup said "This backup cannot be used"
  until you found it and typed it again. Meals now keeps such a text as
  you pasted it, mends the ones it stored before when it starts, and
  restores the backups that hold one.
- If another app cut an emoji in half, and you paste that text, Meals puts
  a "?" in the place of the half. Before, the character after it could
  change.
- A message that showed while a meal's form was open, such as "Meal
  deleted" with **Undo**, covered **Save** and **Cancel** until it was
  gone. Now it shows under the buttons, and covers none of them.
- If you tapped **Save** right after you added a photo, and Android stopped
  Meals in that moment, the form could come back, very rarely, although
  the meal was saved. Another **Save** then added the meal twice. Now the
  form stays closed.
- If the **Next** key of the keyboard took you to a field with text in
  it, such as the note of a meal or the minute of its time, the cursor
  stood before the text. Now it stands after it.
- A small photo can hide a huge second picture, which filled the phone's
  memory when you added the photo, and Android closed Meals. Meals no
  longer opens that second picture. We know of no such case.
- An image may now have up to 210 million pixels. Before, it was 200
  million, and the largest photos of some phones have a little more.

## 1.0.2 (2027-01-01)

Released as `meals-v1.0.2`.

Update Meals on all your phones. The order does not matter: phones with
this version and with older ones go on syncing with each other, and this
version opens the backups of all older ones. If you use sync, a phone
that still has version 1.0.0 needs the update soon: version 1.0.1, below,
says why. Save a meal that you are typing before you update: the update
stops Meals, and photos that you have not saved yet are lost.

- If the phone's storage gave Meals wrong data for one of its key files
  just as Meals started, Meals could, very rarely, delete the phone's own
  key for that file. Without a recovery key, your photos then never
  opened again. Now Meals deletes no key for such a reason.
- If the phone cannot read the recovery key that it keeps, Meals now takes
  your 24 words when they are right, also if another key file of Meals is
  missing or cannot be read. You can also turn on the app lock then.
  Before, Meals could refuse both.
- If you go back while Meals is still adding a photo that you have just
  taken or chosen, it now asks "Discard your changes?" first. Before, a
  form in which you had changed nothing else closed at once, and that
  photo was gone.
- If another app opens a second screen of Meals over the first, and you
  take a photo in a form on each at the same time, each form now gets
  its own photo. Before, both cameras wrote into the same file, so a
  photo could get lost or show in the other form.
- If a tool gave the phone a language or a calendar that Android's
  settings do not offer, such as Toki Pona or the Chinese calendar,
  Meals closed each time you opened it. Now it stays open.
- If another app on your phone starts Meals and sends values along,
  Meals now ignores them. Before, such an app could close Meals at its
  start, or open the form with words that you did not type. It could not
  read anything, and nothing was stored unless you pressed **Save**. With
  the app lock on, that form showed only after you unlocked Meals.
- A day that you closed in **History** stays closed. Before, it could
  open again when you came back after Android had stopped Meals, if you
  had turned the phone while the day was open.
- If you swipe the form away while it saves, and that save fails, the
  form opens again and now scrolls to "Could not save the meal. Try
  again." Before, these words were out of sight on a phone held
  sideways, or with a long note.
- If Android stops Meals in the background while the date or time picker
  of the form is open, the picker is there again when you come back.
  Before, it was gone if the form was not the first one you had opened
  since Meals started. What you had typed in the form itself was kept.

## 1.0.1 (2026-12-29)

Released as `meals-v1.0.1`.

Update Meals on all your phones, and soon if you use sync. If the storage
of one of your phones damaged a photo, sync can put the damaged copy in
the place of a good one, on each phone that still has version 1.0.0. We
know of no such case. After the update, make a new backup: Meals now
checks every photo first, and says how many it had to leave out.

- If two of your phones hold different copies of a photo, because the
  storage of one of them damaged it, sync no longer replaces the copy
  on this phone before Meals has read it. A good copy stays. A damaged
  one is replaced by the one on your server once Meals is open and
  unlocked. Before, a damaged copy could replace the good one, for
  example if one phone was restored from a backup of the other. Version
  1.0.0 still does that on its own phone, so update them all.
- Before it writes a backup, Meals now reads every photo and checks that
  it is whole: "Checking your photos". A photo that is damaged, or that
  the phone cannot read, is left out and counted, and the backup says to
  keep your older ones. Before, one photo that the phone could not read
  stopped every backup, and an older backup that you saved over was lost.
  A damaged photo could go into the backup as a good one.
- A restore now replaces a photo that Meals found damaged with the whole
  one of the backup. Before, the photo could stay damaged.
- Meals now makes sure that new photos are in the phone's storage for
  good when you save a meal. Before, they could be gone if the phone lost
  its power shortly after.
- If the phone cannot read one photo, sync no longer stops for all your
  meals and photos: that photo waits. One case is left with Sync 1.1.0:
  if the phone can no longer read a photo to its end that sync could read
  before, your other photos wait too, and so can meals just after you
  turned sync on. The next version of Sync fixes that.
- If key files of Meals go missing, for example after a fault of the
  phone's storage, the security screen now always has a button for your
  24 words, and they bring your keys back, also if the files went missing
  before this update. Before, the button was not there if the phone kept
  the recovery key, and Meals could offer to create a new recovery key as
  in a new app. A new key could then close your photos for good. The
  guide says what to do
  ([If Meals cannot use its keys](../../../docs/user/meals.md#if-meals-cannot-use-its-keys)).
- If a key file of Meals is damaged, your 24 words now repair it also
  when no other key file opens. If the phone cannot read a key file any
  more, the security screen says so, and your 24 words make the file
  again. Before, the right words were refused.
- If key files of Meals went missing, or the phone's screen lock was
  removed while the app lock was on, and you no longer have your 24
  words, Meals can now go on with a new recovery key. The security
  screen then has the button **I do not have those words**, and warns
  first. What you typed stays. Photos that do not open now then stay
  closed for good. Before, a new recovery key mostly needed clearing
  Meals' storage.
- If the phone loses its key while photos still move to your recovery
  key, your 24 words now open the photos that had moved, and you can add
  photos again. For the others, the security screen offers **Give up
  these files**: nothing can open them any more. Before, no photo opened,
  also after you entered the words.
- If a key file for photos is damaged or goes missing while Meals still
  has its key open, Meals now writes the file again by itself. Before,
  the key could be gone once Meals was closed, and without a recovery key
  your photos then stayed closed for good. Also, **Give up these files**
  could close photos that still opened.
- If the phone fails once to open the recovery key that it keeps, or the
  key file of the app lock, Meals now asks you to try again. Only when
  that fails too does it say that the file is damaged. Before, Meals
  said so at once.
- If the phone keeps another recovery key than the one Meals uses, **Show
  the recovery key** now says that these are not the words of this app.
  You can then enter the words of this app, and the phone keeps those.
  Meals no longer gives another app its keys from the other one. This can
  happen only after key files went missing. Before, Meals showed those
  words as its own.
- If Meals locked while its app lock screen was open, that screen now asks
  for the system prompt again when you come back. Before, it stayed
  without a prompt and without its settings until you closed it and opened
  it again.
- The name and the note of a deleted meal now leave the database file for
  good once the **Undo** has ended. Before, an old copy of a few of them
  could stay in a part of the file that Meals no longer uses. Nobody could
  see it in Meals, and it was in no backup and never synced. The first
  start after the update clears what version 1.0.0 left. A database of
  more than 100 MB is left as it is: that takes tens of thousands of meals
  with long names and notes.
- If the phone cannot open or make a file of the database, for example
  because it is full, Meals now says that it could not open your meals.
  Before, Meals could close without a message, also at its very first
  start.

## 1.0.0 (2026-12-28)

Released as `meals-v1.0.0`.

The first release of Meals. How to use it:
[Meals](../../../docs/user/meals.md).

- Three places: Today, History and Settings. Today lists today's
  meals by time, each with its first photo, its kind, time and number
  of photos. History has one row per day with a meal; a tap opens the
  day, in place on a phone, beside History on a wide screen, such as a
  tablet held sideways.
- **Add a meal** opens the form, a sheet: the kind, what you ate, the
  date and time, up to 4 photos and a note, with **Save**, **Cancel**
  and, on a meal you edit, **Delete** with **Undo**. A wrong field says
  why under it, and a refused **Save** brings the first one into sight.
  A change asks "Discard your changes?" before the form closes without
  **Cancel**. A save that fails keeps the form, with what was typed and
  its photos.
- If the database cannot be read, the screen says "Could not open your
  meals." It tries again every two seconds until it can. If the message
  stays, close Meals and open it again.
- If the file with your meals is damaged, Meals does not delete it. It
  says so in place of its screens, with **Try again** and **Start
  empty**. **Start empty** puts the file aside with your photos.
  Settings then has the section **Damaged file**, where you delete it
  once you no longer need it. If you had no recovery key yet and set
  one up after that, Meals keeps the old key of those photos until you
  delete them there. Meals does the same if that file is empty or gone,
  and says what is left: your photos, the file with your latest
  changes, or nothing.
- **Take a photo** starts the camera app, which writes the photo into
  one private file through Meals' own camera provider. A photo that it
  wrote is added also when the camera app crashes before it comes back,
  and Meals says so if the camera gave an empty file. **Choose
  photos** opens Android's photo picker. While a photo is being made,
  its square shows a progress circle.
- A tap on a photo opens it over the whole window: zoom from 1× to 5×,
  drag, double tap, and **Save a copy** to the place you pick. A photo
  that cannot be opened says why.
- Settings: **Photos**, with how many photos Meals keeps and their
  size, **Backup**, **Sync**, **Security**, **About** with the
  version, and **Licences**.
- **Make a backup** writes one encrypted file to the place you pick,
  and then reads it again to check it. **Restore a backup** checks the
  file first, then asks "Restore this backup?" with when it was made
  and how many meals and photos it holds. A backup holds the meals and
  their photos, and deleted ones only in their wiped form. Before a
  backup, Meals wipes what is still deleted, and makes no backup if it
  cannot. A photo that is not on the phone, or whose stored copy has
  the wrong length, is left out of the file, and the result says how
  many.
- **Recovery key** and **App lock**, as in the other apps. A backup, a
  restore, the app lock or turning on sync asks you to set up the
  recovery key first, if it is not set up yet. A backup first moves the
  keys of the photos made before the recovery key to it, so another
  phone can open them.
- **Licences** lists the open-source parts that ship in Meals, each
  with its licence.
- Meals stores meals and the records of their photos in one database
  on the phone, and each photo in a file of its own, encrypted with its
  own key.
- A photo is stored shrunk, as a JPEG at most 2,048 pixels on its long
  side, with nothing of the original but its pixels: no place, time or
  camera details, and not the second image, the gain map, that an
  "Ultra HDR" photo holds. An image of more than 200 million pixels is
  refused before it is read. At most 2 GB of photos in all.
- Before the recovery key, the keys of photos come from a key on this
  phone only. Once the recovery key is set up, they move to it, one
  photo at a time, while Meals is open.
- Deleting a meal offers **Undo**. When the Undo ends, the meal and its
  photos are wiped. A photo removed in the form is wiped after the
  save. At every start Meals wipes what a stop left, and removes what
  the camera app wrote.
- Every screen of Meals is behind the app lock, also the form, its
  pickers and questions and the photo view.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#meals-appshkriussmeals)).
  No camera permission, no notifications, no network, no storage.
- No other app can reach any part of Meals but its screen, the two
  parts of the handover between apps and the courier provider of sync.
  The handover gives an app of the suite its keys only when you allow
  it in Meals, and the courier provider answers only the Sync app. The
  camera provider is not exported: only the camera app that Meals
  starts can write, into the one capture file, while Meals waits for
  it.
- Sync with your own server, through the Sync app, off at first. Turn
  it on under **Sync** in Settings. Meals and their photos sync, each
  meal locked with your recovery key and each photo still encrypted
  with its own key. A deleted meal goes only once its **Undo** has
  ended and it is wiped, so the deletion holds no name, note or photo.
  A photo whose meal has not come shows nowhere and is not fetched,
  and photos are fetched only within the 2 GB. A photo that comes
  shows at once, also in an open meal. While sync is on, each
  write of Meals, a wipe, a restore and the end of the move of the
  photo keys ask the Sync app to run. The line under the switch says
  where sync stands, also "Files wait for Wi-Fi.", and **Open Sync**
  opens the Sync app.
