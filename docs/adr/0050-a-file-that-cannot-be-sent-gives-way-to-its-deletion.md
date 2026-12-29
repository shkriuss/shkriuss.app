# 0050 A file that cannot be sent gives way to its deletion

- Status: Accepted
- Date: 2026-12-15
- Source: the owner's choice "Deletion wins", for the case that
  [pull request 222](https://github.com/shkriuss/shkriuss.app/pull/222)
  left open. For a file whose bytes here do not match (point 2 of the
  decision), the owner's later choice "Keep it until read"

## Context

1. A file's record goes to the server only once the server has the
   file's stream: the chunks of its encrypted bytes
   ([sync-protocol.md](../architecture/sync-protocol.md#sending-a-file),
   point 4). So an honest server never has a record whose file is
   missing.
2. When a phone takes a file's deletion, it removes its own copy of the
   stream. The phone that sent the deletion asks the server to delete
   the chunks.
3. Phone A deletes a file, and its chunks go. At about the same time,
   phone B, which never had the file's bytes, brings the file back, for
   example with **Undo** after **Remove**. In Notes, B shows such a file
   as "Not on this phone". B's version is later, so it wins over A's
   deletion on B
   ([Conflict rules](../architecture/sync-protocol.md#conflict-rules)).
4. B cannot send that version: it has no bytes to send, and no phone
   may have them any more. So the version waited on B for good, and the
   Sync app showed "Has changes to send." until the user removed the
   file again. A's deletion stayed on the server and on every other
   phone.
5. Sending B's version anyway would leave every other phone with a file
   whose bytes no phone has.

## Decision

1. When a file's deletion comes through sync, and the stored version of
   that file on this phone is not deleted and would win, and this phone
   does not hold the file's stream, the stored version gives way: the
   phone takes the deletion as it came, with its own `updatedAt`.
2. "Holds the stream" means: the stream is on this phone and fits the
   record's length and hash. A record with no stream holds it. Where
   the Sync app said that the bytes do not fit their hash, the phone
   hashes them itself before its version gives way, and bytes that
   cannot be read are kept. So a Sync app that was taken over cannot
   make a phone remove a file that it holds.
   A file whose bytes do not match is also kept while the app has not
   yet read it with the file's key. Only a file that the app found
   damaged gives way to the deletion. The bytes here can be the good
   ones, when another phone sent a damaged stream first
   ([sync-protocol.md](../architecture/sync-protocol.md#a-stream-that-does-not-fit)).
3. A phone that holds the stream keeps its version, as before. It sends
   the stream again and then the record, so the file comes back on every
   phone, also on one that took the deletion: its version is later than
   the deletion.
4. The rule holds whatever the stored version is: one that waits in
   **To send**, or one that is already on the server and on the other
   phones. An honest server sends a deletion older than a version it
   has only after its database was put back to an earlier day, when
   every app compares everything
   ([sync-protocol.md](../architecture/sync-protocol.md#attacks-considered)).
   A hostile server can send one at any time (consequence 4).
5. This is conflict rule 14 of the protocol. The order of
   [Conflict rules](../architecture/sync-protocol.md#conflict-rules),
   steps 1 and 2, does not change, and neither does the plaintext's
   format: only the phone whose own version cannot go uses the rule.
6. `RecordWriter.takeFromSync` gets the rule as its `yields` check, so
   that it stays the only way a record from sync is written
   ([data.md](../architecture/data.md#records-from-sync)).
7. The rule acts only when a deletion comes. A version that **Undo**
   brings back after this phone's own deletion already won over the
   other phone's still waits for its stream, as the owner chose in pull
   request 222: no new deletion comes after it, and a phone never
   deletes a record on its own with the time of now
   ([Conflict rules](../architecture/sync-protocol.md#conflict-rules),
   point 10). It waits until the user removes the file again, or until
   **Compare everything**, which fetches every record again
   ([Comparing everything](../architecture/sync-protocol.md#comparing-everything)):
   the deletion then comes again, and the version gives way to it.

## Options rejected

- **Send, let the server decide.** B sends its version. If the server
  says that the bytes are gone, B writes a new deletion; if not, the
  file comes back everywhere. Not chosen by the owner. It needs a new
  column in the sync tables of every app, a schema change, so that a
  hostile server cannot make a phone delete files, and much more code.
- **Tell the user in Notes.** B keeps its version, and the file's row
  says "Removed on another phone", with **Remove**. Not chosen by the
  owner. Sync keeps showing "Has changes to send." until the user taps
  **Remove** on that phone.
- **Keep holding the version back.** What the apps did, by the owner's
  earlier choice in pull request 222, which left this case open. The
  owner then asked for it to be fixed: the version could never go, and
  nothing cleared the line but the user's own **Remove**.

## Consequences

1. Every phone ends with the file deleted, unless a phone that holds its
   bytes brought it back, and then every phone ends with the file. The
   line "Has changes to send." clears, but for the case of point 7,
   which clears with **Compare everything** or the user's **Remove**,
   for a version that a restore brings back (consequence 3), and for one
   whose bytes the app found damaged only after the deletion came. That
   one waits as the version of point 7 does.
2. A file that a phone without its bytes brought back is removed again
   on that phone, even if a third phone with the bytes had brought it
   back too and had not synced yet. Once that third phone syncs, the
   file comes back everywhere.
3. A stored record can now move back to an earlier `updatedAt` by this
   rule, an exception to point 5 of
   [0027](0027-record-fields-and-stamping.md). The next edit on this
   phone still wins over it. So does a restore of a backup made on this
   phone before the deletion came, which holds the version that gave
   way: that version comes back. It then waits for its stream, as in
   point 7 of the decision, and the other phones keep the deletion.
4. A server that sends an old deletion of a file can make a phone that
   does not hold the file's bytes remove the file there, even when the
   file's version is already on the server and on the other phones.
   That phone gets the file back only with the record's next change, or
   with **Compare everything**. The server reaches no bytes, and no
   other phone changes
   ([threat-model.md](../security/threat-model.md#a-compromised-or-curious-sync-server)).
5. The protocol's conflict rules and "Sending a file", data.md, the
   restore rule of backup-format.md, the threat model, Notes'
   specification, its user guide and its changelog say so.
