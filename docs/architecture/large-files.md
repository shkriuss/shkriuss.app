# Large files

How an app keeps files of up to several gigabytes: how they are
encrypted, added, read, shown, backed up and erased, and how their
thumbnails are kept.

- Status: agreed for Drive and Photos. Drive builds it, and Photos then
  uses the same code. Built so far, in the shared modules: reading from
  the middle, the adding of picked files one after the other, the trash
  that empties itself, the progress of **Save a copy**, the thumbnails,
  and the opening of a picture. Drive uses the adding, the trash and the
  progress. Photos uses all of them but the progress and the opening.
- Decision: [ADR 0056](../adr/0056-large-files-and-their-thumbnails.md).
- The bytes of a file stream and of a wrapped file key are in
  [crypto-design.md](../security/crypto-design.md#kind-2-file-stream).
  This page changes neither. Its two new uses,
  [reading from the middle](#reading-from-the-middle) and
  [the thumbnail's ID](#the-bytes-of-a-thumbnail), are on that page too.
- What one app shows, its limits and its words are in its specification,
  [Drive's](../apps/drive/spec.md) or [Photos'](../apps/photos/spec.md).

## At a glance

| Part | Choice |
|---|---|
| Encryption | As for every file today: one random key for each file, one stream in segments of 1 MiB |
| New cryptography | None. One new way to read, which Tink offers for the same bytes. |
| On the phone | One file for each stream, in the app's no-backup files folder |
| Memory | A few megabytes, whatever the size of the file |
| Reading | From the start, or from any place in the middle |
| Thumbnails | Small encrypted pictures beside the streams, each with its own key. Made on each phone, never in a backup. |
| Plain bytes on the phone's storage | Never, but for a photo that the camera app writes for Photos, until it is added. A file is decrypted in memory only, but for the copies that the user saves. |
| PDF | Drawn in a process of its own, with no keys, no files and no permissions |
| Contents | Never change. New contents are a new file. |
| Long work | While the app is on the screen, which stays on. No service, no new permission. |
| Backup | The backup file of the suite, with every stream in it |
| Sync | Not yet. [What it needs first](#what-sync-needs-first) is listed. |

## Words used on this page

- **Stream.** The encrypted bytes of one file: blob kind 2.
- **Segment.** One piece of a stream, about 1 MiB, with a check of its own.
- **File key.** The random key of one file. **Wrapped**: sealed by the
  app's `file-key` keyset, as blob kind 4.
- **File ID.** The `id` of the file's record.
- **Part.** A file that is still being written, `<id>.part`.

## Rules

1. All cryptography is in `core/crypto`. No code
   outside it sees a key.
2. A file is encrypted once. Its stream, its key and its length never
   change after its record is written.
3. No function takes or gives a whole file in memory. A length is a
   64-bit number. The two exceptions are a text that is shown, and a
   picture that is shown, whose time is read or whose thumbnail is made.
   Each has a limit in the app's specification.
4. Plain bytes are never written to the phone's storage, also not to a
   cache or a temporary file. **Save a copy** writes them only to the
   place the user picked. The one exception is a photo that the camera app
   writes for Photos: it lies in one private file until it is added
   ([Photos](../apps/photos/spec.md#taking-a-photo)).
5. The database is the truth. A stream is written before its record, and
   removed after its record is wiped.
6. Nothing is shown before the segment it came from was checked.
7. No name, no content and no address of a picked file is in a log or an
   error message.

## A file on the phone

1. The streams are in one folder of the app's no-backup files folder. A
   stream has the file ID as its name. Android does not back that folder
   up, and other apps cannot read it.
2. The stream of a file of P bytes is 45 + P + 16 for each segment long
   ([Kind 2](../security/crypto-design.md#kind-2-file-stream)). A file of
   4,000,000,000 bytes has a stream of 4,000,061,085.
3. A stream of another length than its record's size gives is damaged.
   The app sees that without reading it.
4. The wrapped file key is in the file's record. So a stream without its
   record opens nowhere.

## Adding a file

1. The app takes only a `content:` address of another app's provider, as
   [a backup does](backup-format.md#the-system-file-picker), point 4.
2. It looks at the free room first ([Room](#room)).
3. It reserves the file's `id`, makes and wraps a file key for it, and
   encrypts what it reads into `<id>.part`. It counts the bytes. That
   count is the size, not the one the picker gave.
4. It stops, and deletes the part, when the count passes the app's limit,
   when the free room gets too small, when a read or a write fails, or
   when the user stops it.
5. If the picker gave a size and the bytes end before it, the file came
   incomplete. The part is deleted and the file is not added. The user may
   delete the original after adding, so a file cut short must never count
   as added. More bytes than the picker said are taken.
6. It closes the stream, flushes it to the storage, renames it to `<id>`
   and flushes the folder. Only then does one transaction write the
   record.
   - Before the flush, the app may read the whole part, decrypted in
     memory with the key that is still there, also if it locked meanwhile.
     So Photos finds the time of a photo. It can also find that it has the
     same file already, but only while it may open that one: it must not
     wait for an unlock there. If it does not want the file, the part is
     deleted.
7. That transaction is not flushed by itself: after a power loss the
   record can be gone, and the next start would remove the stream. So the
   app flushes the database, with a checkpoint of the write-ahead file,
   after the last file of a pick, and also when the user stops. Only then
   does it say that the files were added, since the user may delete the
   originals next. A checkpoint that cannot finish is tried again. If it
   still fails, the app says that the originals must stay for now.
8. A new file key is made only while the app is on the screen and not
   locked. A file whose key is made is finished also when the app locks
   or leaves the screen
   ([Keys in memory](../security/crypto-design.md#keys-in-memory), point
   5). The files after it wait.

## Reading from the middle

A video that starts at minute 40, or a page at the end of a PDF, needs
bytes from the middle of a stream.

1. `core/crypto` has one more call on a file key,
   `FileKey.decryptingChannel`. It takes the file ID, the size in the
   file's record and a channel that can move to any place of the stream,
   and gives a channel of the plain bytes that can do the same. Inside is
   Tink's `StreamingAead.newSeekableDecryptingChannel`, over the same
   bytes, the same key and the same associated data as a read from the
   start.
2. It loads and checks one segment at a time, and gives out bytes only of
   a segment that passed. The number of a segment is in its nonce, so a
   segment in the wrong place does not pass.
3. Tink works out the length of the file from the length of the stream,
   without a check. Two things make it sure, both inside the call: it
   compares the stream's length with the size in the record, and it reads
   the last segment before it gives out anything. Only the true last
   segment passes as the last.
4. So a stream that is cut or longer is refused when it is opened. A
   segment that is damaged in the middle is found when it is reached, and
   what was shown before it was right. The app then says that the file is
   damaged.
5. A failed read of the storage stays a failed read, as in the stream
   that reads from the start. It is not turned into "damaged".
6. An open channel holds two segments in memory, one encrypted and one
   plain, about 2 MiB in all.
7. **Save a copy**, a picture and a text read from the start to the end,
   as today.

## Showing a file without writing it out

| What | How | Where Android decodes it |
|---|---|---|
| Picture | The whole file in memory, then `ImageDecoder`, at the size it shows at | In the app |
| Video and sound | `MediaPlayer` on a `MediaDataSource` that reads [from the middle](#reading-from-the-middle) | In Android's own media processes, outside the app |
| Text | The whole file in memory, as UTF-8 | In the app |
| The time, the place and the camera of a photo | A picture: the AndroidX `ExifInterface` ([ADR 0062](../adr/0062-androidx-exifinterface-reads-the-time-in-a-picture.md)), which reads as much as it needs, at most the whole file. A video: `MediaMetadataRetriever`. Both [from the middle](#reading-from-the-middle). | In the app, and for a video, HEIC and AVIF in Android's own media processes |
| PDF | [The PDF process](#the-pdf-process) | In that process |

1. Android's media processes ask the app for the bytes they need. They
   get plain bytes of the file that plays, and no key.
2. Everything decoded is dropped when the file closes, when the app
   leaves the screen and when it locks.
3. A file that Android cannot show is not an error of the file. The app
   says so and offers **Save a copy**.

### A picture that fills the memory

A small picture can be made so that it takes gigabytes of memory to
decode. Android then ends the app. Nothing stored is lost by that.

1. Every picture is decoded in one place, `decodePicture` of
   `core/photos`. It refuses a picture that Android says has more than 210
   million pixels. It does not decode the gain map of an "Ultra HDR"
   photo, a second picture inside it: that can be huge in a small photo,
   and Android does not say how large it is.
2. That does not find every such picture. A raw picture (DNG) and an icon
   file (ICO) can hold much more than the size that Android says, and no
   check of the app finds all of it. An ordinary picture within the limit
   can take a lot too: a progressive JPEG with four colours, or an
   interlaced PNG with 16 bits a colour, about 1.6 GB.
3. A row or a view that decodes such a picture by itself would end the
   app each time it shows. So an app that shows the files it was given
   keeps on the phone, from before a picture is decoded until that has
   really ended, its file ID and how often its decoding began and did not
   end (`PictureTries`). It is a number in the app's own preferences file,
   `picture-` and the file ID.
4. Once that is two times, only the user can ask for the picture. Its row
   shows the icon, and its view says that the app closed while it opened
   this picture, with **Save a copy** and **Open anyway**. Two times and
   not one, because a swipe that closes the app or an empty battery ends a
   decoding too.
5. Once the picture was decoded, or Android refused it, the number goes.
   The number of a file that was erased goes at the next start.
6. An app that makes its own small photo from a picked one, as Meals
   does, needs no number: it decodes the picked picture once, when it is
   picked, and after that only what it made itself.

### A picture that shows

1. It is decoded for the size it shows at, in the one place that the
   section above names. What is transparent is white. Of an animation it
   is the first image.
2. One picture is decoded at a time, for a thumbnail, to show it, or for a
   copy that the app makes from it. The app waits at most 20 seconds for
   it. Nothing can end a decoder: one that was given up, because its time
   was over, its view closed, its copy was stopped or the app locked,
   works on and keeps its memory until it is done. Meanwhile the
   thumbnails wait. A picture that the user opens, and one for a copy,
   wait too, so that a swipe past many photos decodes one and not all of
   them at once. But they wait at most 5 seconds for each decoder, since
   one can hang for hours. The same picture waits for its own decoder for
   up to 20 seconds, and the others go on meanwhile.
3. A video needs no number. Android decodes it outside the app and scales
   its first image down there.

### The PDF process

A PDF can hold almost anything, and a program that reads it can have a
fault that a prepared file uses. Android's own page for `PdfRenderer`
advises to run it in an isolated process for files that are not trusted.

1. The app has one service for it, with `android:isolatedProcess="true"`,
   not exported, with no intent filter. Android gives such a process a
   user ID of its own, with no permission of the app and no access to its
   files, its database or its keys.
2. The app opens the stream from the middle and hands the process one
   file descriptor, read only, from
   `StorageManager.openProxyFileDescriptor`. Each read of the process
   comes back to the app, which decrypts just those bytes. Nothing is
   written to the storage.
3. The process opens the file with Android's `PdfRenderer` and gives
   back the number of pages, their sizes and each page as a picture.
4. The app trusts none of these answers: it holds the number of pages,
   the sizes and the pictures to limits.
5. The process serves one file. It ends when the file closes. If it
   crashes or does not answer, the app goes on, and says that it cannot
   show the file.
6. The app class of the app runs in this process too. It must start
   nothing there: no database, no keys, no lock, no sweep.
7. The renderer is part of Android, not of the app. No native library
   ships in the APK (hard rule 2).

That Android lets an isolated process read such a descriptor is read in
the source of Android 15, in its access rules for apps. Emulator tests
must show it. If it turns out not to work, a PDF is a file that the app
cannot show, and the question goes back to the owner. The PDF is never
drawn in the app's own process.

## Thumbnails

1. A thumbnail is a small picture of a picture or of the first image of
   a video, WebP, quality 80. The app's specification says its size: in
   Drive at most 320 pixels on its long side, in Photos the middle square,
   at most 360 by 360. It is never enlarged. What is transparent is white.
   It holds no details such as place or time.
2. It lies in a folder of its own, beside the folder of the streams, with
   the file ID as its name. It is not a record, and no table names it.
3. The app makes it right after the file is added, or later when a row
   first needs it. The next file of a pick is read only after that, so
   that two large pictures are not in memory at the same time. A **Stop**
   does not wait for it. One is made at a time, only while the app is on
   the screen and not locked. One that is being made when that ends is
   given up, and made when a row needs it. It is not flushed to the
   storage, because a lost one is made again.
   - A picture is read into memory for it, up to the limit in the app's
     specification. One that Android says has more than 210 million pixels
     gives none, and neither does a file that Android cannot decode. The
     gain map of an "Ultra HDR" photo, a second picture inside it, is not
     decoded: it can be huge in a small photo, and Android does not say how
     large it is.
   - Android's own media processes look for the first image of a video,
     and decode a HEIC or AVIF picture, as
     [for their time](#showing-a-file-without-writing-it-out).
   - A file can be made to keep Android busy for hours. So the app waits
     at most 20 seconds for it. Then the file gives none.
   - A small picture can be made so that it takes more than a gigabyte to
     decode, and one that was given up keeps that until it ends. Until
     then no other picture is decoded for a thumbnail, and the rows wait.
     Stored thumbnails show meanwhile, and a video is decoded outside the
     app.
   - The limit counts the size that Android says. A raw picture (DNG) and
     an icon file (ICO) can hold much more than that. So one that is made
     for it can still [fill the memory](#a-picture-that-fills-the-memory).
4. It is never in a backup, and will not sync. Another phone makes its
   own from the file. So a change of its size or its format is never a
   change of a format of the suite.
5. A thumbnail that is missing or damaged is no error: the app deletes it
   and makes it again. One whose key cannot be opened now, because the app
   is locked, stays. A file that gives none shows its icon. The app
   remembers that in memory only and tries again after its next start, or
   when a restore moves another stream in.
6. It goes with its file: right after the stream is removed, and in the
   sweep at every start, which removes every thumbnail whose file has no
   record or a deleted one, and every part. A file that is erased while
   its thumbnail is written leaves none: once it is written, the app looks
   whether the stream is still there.
7. When [the file keys move](../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key),
   the app does not seal the keys of the thumbnails again. It deletes
   every thumbnail right before it ends the move, and stores none until
   the move has ended. If one cannot be deleted, the move ends later.
8. When a damaged database is put aside, the streams go with it, as in
   [Notes](../apps/notes/spec.md#as-in-water-and-tasks). The thumbnails
   stay behind, and the sweep of the next start deletes them, since no
   record names their files any more.

### The bytes of a thumbnail

| Offset | Size | Content |
|---|---|---|
| 0 | 2 | n, the length of the wrapped key, 1 to 1,024, big-endian |
| 2 | n | The thumbnail's file key, wrapped: blob kind 4 |
| 2 + n | ... | The thumbnail, encrypted with that key: blob kind 2 |

1. Every thumbnail has a random key of its own, made new each time it is
   made. The key of the file is never used for anything but the file.
2. Both blobs are bound to the **thumbnail's ID**: the file ID with its
   version digit, the 13th hex digit, changed from 4 to 8. For the file
   `7c9e6679-7425-40de-944b-e07fc1f90ae7` it is
   `7c9e6679-7425-80de-944b-e07fc1f90ae7`.
3. Version 8 is the one that RFC 9562 leaves to applications. Every
   record has a version 4 ID. So a thumbnail's ID is never the ID of a
   record, and it still says which file it belongs to.
4. What this stops: a thumbnail put in the place of another one, or of a
   file, does not open.
5. The wrapped key is in the thumbnail, not in the database, because
   every table of the suite holds records or belongs to a shared module
   ([data.md](data.md#rules-for-daos)). With the app lock on, it needs
   the system prompt like every file key.

## Keys and the app lock

1. With the app lock on, files and thumbnails open only after the system
   prompt. What stays readable without it is what the database holds: the
   names, the folders, the types, the sizes and the times
   ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)).
2. A file that is open when the app locks closes. A file that is being
   added or saved as a copy is finished.

## Room

1. The total of all files has no limit but the phone's free room. The app
   keeps 500 MB free: 500,000,000 bytes. A phone with a full storage works
   badly, and SQLite needs room to write a deletion.
2. Before a file is added, its size, if the picker gives one, must fit
   above that. While it is written, the app looks again after every 64
   MiB.
3. A backup goes to a place the user picks. If that is the phone's own
   storage, it needs as much room again as all the files.
4. A restore first puts the whole backup aside
   ([Staging](backup-format.md#staging)), then moves the files in
   without a copy. So it needs free room for the whole backup, also when
   the files are on the phone already. Before anything is put aside, the
   app compares the backup's length with the free room, and keeps the
   500 MB. It does so once the backup was read and is good, and again
   when the restore begins: if it does not fit then, the app reads it
   again. So a damaged backup is called damaged on a full phone too, and
   for a good one the app says when it was made and what it holds:
   whoever erases files to make room must see which backup holds them.
   If the place does not tell the length, the restore stops when the
   room ends. Nothing in the app has changed then.

## Long work

Adding, saving a copy, writing, checking and restoring a backup can take
many minutes.

1. The screen stays on while such work runs and the app shows.
2. There is no service and no notification for it, so no new permission.
3. When the user leaves the app, the work goes on as long as Android lets
   it. Android can pause an app that is not on the screen, or stop it. A
   paused one goes on when the user comes back. After a stop:
   - a file that was being added is not added, nor are those that waited,
     and its part goes at the next start. The app then says that some may
     be missing: it keeps on the phone, from before the first file until
     the user was told the end, how many files it was asked to add;
   - of many copies that were being saved, those written so far stay, and
     the last may be cut short. The app says so at the next start, in the
     same way;
   - a backup was not made. The unfinished file has no End and is never
     taken for a backup. The app says at the next start that the backup
     was not finished, or, after a stop while it was checked, that it is
     not checked ([Work that goes on](backup-format.md#work-that-goes-on));
   - a restore changed nothing, or all records are there and the next
     restore of the same backup brings the files that are missing
     ([backup-format.md](backup-format.md#changing-the-app)). The app
     says at the next start that the restore was not finished.
4. Every such work can be stopped by the user, but for the last step of
   a restore, once it writes, and two short ones of a backup: what the app
   does before it writes, and the very end
   ([Work that goes on](backup-format.md#work-that-goes-on), point 5).
   While a file is added, **Stop** does not wait until the app is
   unlocked, nor for the storage app that gives the file. The app asks
   that one on a thread of its own, and leaves the thread to close the
   file once an answer comes.
5. A backup or a restore starts only when no file is being added or saved
   as a copy, and none of these starts while it runs.

## Backup

1. The format does not change. A File entry holds a length of 64 bits, and
   the reader never holds a file in memory
   ([File](backup-format.md#file)).
2. Every backup holds every file again. A backup of only what is new
   would be a format of its own. It can come later without a change to a
   stored file, because each stream stands for itself already.
3. Where the user saves a backup must take one file of that size. Some
   memory cards and sticks take no file over 4 GB.
4. **A restore moves a stream in for every file that is not deleted after
   the transaction and has no whole stream on the phone**, whichever
   record won, as in every app with files
   ([the restore rule](backup-format.md#the-restore-rule), point 5). Whole
   means as long as the size in the record says, and so must the stream be
   that moves in. It is right because a file ID has one key and one
   content for good (rule 2), and only its name, its place and the trash
   change. Without it, a file that is missing here and was renamed after
   the backup could never come back.
5. **A stream that the app found damaged while it read it is not whole**
   either, until the app's next start. The app remembers its file ID in
   memory only. A restore replaces such a stream, and a backup leaves it
   out and counts it, as one that is missing. So a new backup does not
   pass damaged bytes on as good ones. A failed read is not damage.
6. **"Restored" comes after a flush.** The staged streams are flushed
   already ([Staging](backup-format.md#staging)). When they have moved in,
   the app flushes their folder, and the database with a checkpoint. Only
   then does it sweep and say that the backup was restored, since the user
   may delete the backup next. Without the flush, a power loss could take
   the records, and the next start would remove the streams. If the
   checkpoint still fails after it was tried again, the app says that the
   backup must stay for now.

## Erasing

1. Erasing wipes the record, which holds the only copy of the file's key
   on the phone, and then removes the stream and the thumbnail.
2. What it cannot reach is as in
   [ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md): a
   backup made before, a copy saved elsewhere, the original that the user
   picked, and old blocks of the flash storage, which are under Android's
   file-based encryption.

## Attacks considered

| Attack | What happens |
|---|---|
| Someone with a phone that was unlocked once, and a tool that reads its storage | With the app lock on and the app locked, they get names, folders, types, sizes and times, but no contents and no thumbnails. With it off, the files are protected as long as the phone is locked ([crypto-design.md](../security/crypto-design.md#file-keys)). |
| A stream is cut, changed, or put in the place of another | It does not open, or stops at the changed segment |
| A thumbnail is put in the place of another | It does not open and is made again |
| A picked file is a prepared PDF | A fault in the renderer gives the attacker a process with one open file, which it holds already, and nothing else of the app |
| A picked file is a prepared picture | Android decodes it in the app, as in Notes and Meals. A fault there reaches the app. Memory tagging on GrapheneOS and Android's updates are the defence. |
| A picked file is a prepared video | Android decodes it in its own media processes |
| An app poses as the picker and names one of the app's own files | Refused: only addresses of another app's provider are taken |
| A provider ends a file early | The file is not added, if the provider gave the size. If it gave none, nobody can tell. |
| A provider never ends | It stops at the app's limit for one file |
| Someone reads the phone's storage while a photo from the camera is not added yet | They get that one photo. With the app lock on, it lasts at least until the user unlocks Photos, and as long as the photo cannot be added ([Photos](../apps/photos/spec.md#taking-a-photo), point 7). |
| The folder picked for many copies holds other files | The app could read them while it has access. It only makes new files, and the access ends with the screen that saves ([Photos](../apps/photos/spec.md#saving-many), point 2). |
| The storage app of that folder answers with the address of one of the app's own files | Refused: the app writes only to an address of the folder's own provider, and only into a new, empty file ([Photos](../apps/photos/spec.md#saving-many), point 4) |

## What sync needs first

Drive and Photos start without sync. Nothing that is stored has to
change for it: the length and the hash of a stream are worked out from
the stream when sync first needs them
([Files](sync-protocol.md#files), point 3). To decide before:

1. **More than 900 chunks.** A chunk is 4,194,304 bytes. `files/have`
   counts the chunks of a file with one call each, and one request stops
   at 900 calls. So a stream over 3,774,873,600 bytes can never be asked
   about. One of 4 GB has 954 chunks.
2. **A hash for each chunk.** Today a wrong stream is found only at its
   end, after gigabytes ([Open questions](sync-protocol.md#open-questions),
   question 7).
3. **Room on the server.** The free plan of Cloudflare holds 10 GB.
4. **Room on each phone.** Which files a phone with less room fetches, and
   what it shows for the others. The thumbnails of files that are not on
   the phone belong to this.
5. **Two phones that move folders** into each other, and one that erases a
   folder while another adds a file to it.
6. The limits against a server that hands out old files, as Notes has with
   its 1 GB.
7. **Erasing by age.** It is not the user's own action, so it may not write
   with the time of now
   ([Conflict rules](sync-protocol.md#conflict-rules), point 10). With
   that time, a phone that is offline would erase a file that another
   phone took out of the trash the day before, and its later write would
   win everywhere. To decide: which time such an erase gets, and how the
   files in a folder that was brought back are kept, since **Restore**
   writes only the folder.
8. **Photos added on two phones.** The same photo added on both is there
   twice, since an exact copy is looked for only when a photo is added.
   And one phone that erases a photo or an album while another puts that
   photo into it leaves an entry that shows nowhere.

## Where the code goes

| Part | Module |
|---|---|
| Reading from the middle | `core/crypto`, beside `FileKey` |
| The folder of streams, the writing of a new one, the states of a file, the move of the file keys, **Save a copy** | The file part of `core/photos` ([ADR 0054](../adr/0054-repeated-app-code-moves-into-core.md#corephotos-and-later-drive-and-photos)). It stays in that module. |
| A picked file with its facts, counting against the size the picker gave, the check of the free room, stopping, and progress | The file part of `core/photos` (`PickedFile`, `PickedFileWriter`), with the limits that the app names |
| The picker with the check of what it gave, the names and types, the line of files that are added one after the other with its **Stop** and the flush at its end, and what the phone keeps of it | The file part of `core/photos` (`FilePicker`, `FileNames`, `FileAdds`, `FilesOnPhone`). The app answers what differs: `FilesToAdd`. |
| The trash that empties itself after 30 days, also with a wrong clock | The file part of `core/photos` (`TrashByAge`). The app erases. |
| The places of an open file, for a player and a PDF | The file part of `core/photos` (`OpenPlaces`) |
| The folder of the thumbnails, with their bytes and the rules above for when they go | The file part of `core/photos` (`ThumbnailStore`). It belongs to the folder of streams, so no app can forget it. |
| Making a thumbnail, and its image for a row | `core/photos`, beside its photo part (`Thumbnails`). The app says the size and the shape (`ThumbnailLook`). |
| The player for video and sound | `core/photos`, beside its photo part |
| The check of the room before a restore, and **Stop** in the backup dialogs | `core/backup` |
| The PDF process | `feature/drive`. Photos does not need it. |

What Photos takes over as it is: the streams, the adding, the trash,
reading from the middle, the thumbnails, the player, the rules for room
and long work.
[Its specification](../apps/photos/spec.md) says what is its own: the time
and the place in a photo, the photo from the camera, exact copies, and
many copies into one folder.

## What the tests must cover

1. Reading from the middle: at the first and the last byte, across the
   border of two segments, past the end, in an empty file, and in random
   order, against the same bytes read from the start.
2. A cut stream, a longer one, swapped segments, a changed byte in the
   first, a middle and the last segment, another file's stream, another
   file ID and another key: each refused, and no byte of a bad segment
   given out.
3. A place beyond 2,147,483,647 bytes, so that no length is a 32-bit
   number. If a real file of that size takes more than about a minute in
   CI, a cheaper proof is used.
4. A file larger than the memory the test may use: added, saved as a copy,
   backed up and restored.
5. A failed read that stays a failed read.
6. Adding: a provider that ends early, one that gives no size, one that
   gives more, one that never ends, a full storage, **Stop**, and a stop
   of the app between each two writes. The database is flushed before the
   app says that files were added, and a flush that fails says so. After
   a stop, the next start says that files may be missing.
7. Thumbnails: the bytes above against a fixed example, one in the place
   of another, a damaged one, one of a file that is gone, and all of them
   gone after the move of the file keys.
8. On the emulator: a PDF through the descriptor in the isolated process,
   with a check that this process cannot open the app's database, a file
   of the app or the Android Keystore; a crash of the process; and a
   video that starts in the middle.
9. A restore of a file whose stream is missing or cut here, with a record
   that is the same, older and newer than the backup's, and renamed,
   moved or trashed since: the stream moves in. For a file that was erased
   it does not, and a whole stream here stays. A stream of the right
   length that was found damaged is replaced, and a backup leaves it out
   and counts it. The database is flushed before the app says that the
   backup was restored, and a flush that fails says so.
10. That no plain bytes are left in any folder of the app after a file was
   shown.
11. The photo from the camera: a stop of the app before, while and after
   the camera writes, and between each two writes that follow; a full
   storage; a cancel with an empty file, and one with a photo in it; and an
   answer that a photo was taken, with an empty file, which the user is
   told. No photo is lost or there twice, and the plain file is gone once
   the photo is added, and not before the database was flushed. A photo
   that was discarded never comes back, also after a stop between each two
   writes, and when the capture file cannot be removed.
12. Many copies into one folder: a folder that refuses a file, with no name
   in the log of the app; two photos with one name; a storage app that
   names the same file twice, one that is not empty, a `file:` address, a
   file of the app itself or a file of another provider, into none of which
   a byte is written; a damaged photo, which leaves no file; a stop; and a
   stop of the app behind the folder picker, which is told. On the
   emulator: after the end the app has no access to the folder any more.
13. An exact copy: not added again; a photo of the same size with one
   other byte, added; and a photo that goes into the trash after the
   bytes were compared, and before the record is written: the new one is
   added, with a whole stream.

## Assumptions

Choices this page made without a decision by the owner on that point.

1. A picture is decoded in the app, as in Notes and Meals, not in the
   isolated process: Android decodes some kinds, such as HEIC, through its
   media processes, which an isolated process may not reach.
2. The thumbnail's ID is the file ID with another version digit.
3. Thumbnails are WebP, quality 80, of 320 pixels in Drive and a square
   of 360 in Photos.
4. 500 MB stay free.
5. The file part stays in `core/photos`. No module is added.

## Open

1. **A backup of only what is new**, for people with very many files.
2. **A restore on a phone that has the files already** puts them all aside
   again. The records come before the files in a backup, so an app could
   say which streams it needs. That would change `core/backup`, not the
   format.
3. **How long** adding, a backup and a restore of many gigabytes take. Not
   measured.
4. **Work that goes on when the user leaves**, with a service, a
   notification and a new permission. It would need its own decision
   record.
