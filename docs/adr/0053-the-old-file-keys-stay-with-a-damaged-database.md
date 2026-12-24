# 0053 The old file keys stay with a damaged database

- Status: Accepted
- Date: 2026-12-24
- Source: the owner's answer in the session that found the gap: "Keep
  the old key"

## Context

- **Start empty** puts a damaged database aside, with the encrypted files
  that its records name, so that a later version can still rescue them
  ([0051](0051-a-damaged-database-is-kept.md)).
- Each file has its own key, which is in the database, sealed by the
  keyset `file-key`. In an app with no recovery key, that keyset is
  random and exists only on this phone.
- With a recovery key, the app seals the file keys again and then deletes
  the random keyset. After **Start empty** there is no row to seal again,
  so it goes at once. No rescue could then open the files that were put
  aside. The first backup asks for a recovery key, so this can come soon
  after **Start empty**.

## Decision

1. While a damaged database is put aside, the old keys are not deleted
   at the end of the move. They are kept in one more keyset,
   `file-key-kept`. A key that `file-key` still uses is never kept there.
2. It goes when the user deletes the last database that was put aside.
   Only a certain answer that none is there deletes it.
3. The app that runs never uses it. It holds back no backup, no sync and
   no app lock.
4. The Unlocked key wraps it, as it wraps `file-key-old`, also while the
   app lock is on.

The details are in
[crypto-design.md](../security/crypto-design.md#the-keys-of-a-damaged-database).

## Options rejected

- **Leave it as it was.** The files are put aside, but nobody can ever
  open them.
- **Leave the move unfinished while a database is put aside.** The app
  would make no backup, send no files to sync and refuse the app lock,
  just when the user needs a backup.
- **A copy of the keyset file in `shk-keys-set-aside/`.** Turning the app
  lock on deletes the hardware key that wraps it, and nothing could open
  the copy any more.

## Consequences

- With the app lock on, the files that were put aside from before the
  recovery key do not need the system prompt. The records beside them are
  in the clear anyway
  ([threat-model.md](../security/threat-model.md#the-app-lock)).
- No version of an app reads a database that was put aside. This only
  leaves the way open.
- An app that stores files must say, at the end of the move, whether a
  damaged database may be put aside, and must look at each start whether
  the kept keys can go.
