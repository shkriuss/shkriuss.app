# 0056 Large files and their thumbnails

- Status: Accepted. One exception to point 6 in
  [0057](0057-what-photos-keeps-of-a-photo.md): a photo that the camera
  app writes for Photos, until it is added.
- Date: 2026-12-26
- Source: the storage design
  ([large-files.md](../architecture/large-files.md)) and the
  specification of Drive ([spec.md](../apps/drive/spec.md)). On
  2026-12-26 the owner decided: no sync in the first version, one file of
  at most 4 GB with no limit on the total but the free space, a trash for
  30 days, and names that only Android's encryption protects. The owner
  also saw the plan that opens a PDF only if its reader can be kept away
  from the keys. Claude proposed the rest.

## Context

- Notes and Meals keep files of at most 25 MB. Drive and Photos keep files
  of several gigabytes, in any number.
- A file stream is encrypted in segments of 1 MiB, each with a check of
  its own ([crypto-design.md](../security/crypto-design.md#kind-2-file-stream)).
  Its format allows a file of any size, and reading from the middle. No
  code does the second yet.
- A list of pictures and videos needs small images. To make them each time
  from files of this size is too slow.
- A large file must not be written out in plain to be shown.
- Android's own page for its PDF renderer advises an isolated process for
  files that are not trusted.
- [0054](0054-repeated-app-code-moves-into-core.md#corephotos-and-later-drive-and-photos)
  left open, for Drive and Photos, how thumbnails are kept, what keeps an
  app running for a long backup, and where the code goes.

## Decision

1. **The encryption does not change.** Every file, whatever its size, is
   one stream of blob kind 2 with one random key.
2. **Reading from the middle** is one more call in `core/crypto`, on
   Tink's own channel for it, over the same bytes.
3. **A file's contents never change.** New contents are a new file, with a
   new key.
4. **A thumbnail is made on each phone.** It is a small encrypted file
   with a key of its own, which it carries wrapped. It is no record, and
   never in a backup or in sync.
5. **A thumbnail's ID** is the file ID with the version digit 8 in place of
   4. Both its blobs are bound to it.
6. **No plain bytes on the phone's storage.** Only **Save a copy** writes
   a file decrypted, to the place the user picked.
7. **A PDF is drawn in an isolated process**, which gets one descriptor to
   read and nothing else. If Android does not allow that, Drive does not
   show PDFs.
8. **Long work has no service**, no notification and no new permission. It
   runs while the app is on the screen, which stays on, and can be
   stopped.
9. **The backup format does not change.** A backup holds every file.
10. The code goes into `core/crypto` and `core/photos`. No module is
    added.

## Options rejected

- **One key for many files, or a new kind of encryption for large ones.**
  The stream of today does all that is needed. A second kind would need
  its own audit and readers for both.
- **A thumbnail as a record**, in the database and in backups. It would
  make every backup and later sync larger, and tie its size and format to
  a data version. It can always be made again.
- **A table for thumbnails that holds no records.** The rules for the
  database allow none, and a lost thumbnail needs no transaction.
- **The key of the file for its thumbnail too.** A key has one purpose.
- **A decrypted temporary file** for a player or the PDF renderer. A stop
  of the app would leave it there.
- **The PDF renderer in the app's own process.** It is simpler, but a
  prepared PDF could then reach the keys.
- **WebView or a PDF library.** Hard rules 1 and 2.
- **A foreground service for long work.** It needs new permissions and a
  notification. It can be added later without a change to what is stored.
- **A backup of only what is new.** A format of its own. It can be added
  later without a change to a stored file.

## Consequences

- Drive and Photos need no change of a format.
- A phone that is restored makes its thumbnails again, as rows show.
- A long backup needs the app on the screen.
- A restore needs free room for the whole backup.
- [permissions.md](../security/permissions.md) gets a service that is not
  exported, when Drive is built.
- [crypto-design.md](../security/crypto-design.md) gets the call and the
  thumbnail's ID, when they are built.
- Before Drive or Photos can sync, the protocol must be able to ask about
  streams with more than 900 chunks
  ([What sync needs first](../architecture/large-files.md#what-sync-needs-first)).
