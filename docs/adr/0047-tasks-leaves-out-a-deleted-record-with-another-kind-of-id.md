# 0047 Tasks leaves out a deleted record with another kind of ID

- Status: Accepted
- Date: 2026-12-10
- Source: the owner's answer in a session on 2026-12-10. Claude asked
  how Tasks should fix the lists and tasks with an ID that is not a
  version 4 UUID, which Tasks 1.0.0 could store. The owner chose "Copy,
  new ID", which said: "Backups and sync leave out the deleted old ones,
  which no device can read. Nothing is lost, and no ID is changed or
  hard-deleted." Written in Tasks' specification
  ([Backup contents](../apps/tasks/spec.md#backup-contents), point 5,
  and decision 14) in
  [pull request 192](https://github.com/shkriuss/shkriuss.app/pull/192).
  The owner asked for this record on 2026-12-11.

## Context

- A record's own ID is a version 4 UUID
  ([0027](0027-record-fields-and-stamping.md), point 1). It never
  changes ([data.md](../architecture/data.md#record-fields)).
- A deleted record stays as a row with `deletedAt` set. It is the
  deletion marker. Synced records are never hard-deleted
  ([0004](0004-room-on-system-sqlite-no-sqlcipher.md)), and markers are
  never purged in this version
  ([0009](0009-sync-protocol-and-server.md), point 23).
- Every backup holds every record, deleted ones too
  ([0008](0008-backup-file-format.md), point 18;
  [backup-format.md](../architecture/backup-format.md#what-an-app-puts-in),
  point 1). Every record syncs
  ([0009](0009-sync-protocol-and-server.md), point 25), and a deleted
  record goes to every device like any other
  ([sync-protocol.md](../architecture/sync-protocol.md#deletion-markers),
  point 1). The marker is there so that an older copy of the record
  cannot bring it back.
- Tasks 1.0.0 did not check a record's own ID when it restored a
  backup. So a backup made by hand with the user's own keys could bring
  in a list or a task whose ID is not a version 4 UUID. Tasks 1.0.0 had
  no sync.
- Later versions refuse such an ID: at a restore, at the check of a
  backup, and when sync reads a record
  ([Backup contents](../apps/tasks/spec.md#backup-contents), point 2).
- On a phone that holds such a record, every new backup holds it too, so
  its check says "This backup cannot be used". A task saved into such a
  list breaks the limits of its table, and Tasks crashes and closes.
- So, at each start, Tasks gives each such list and task that is not
  deleted a copy with a new ID, and marks the old one deleted
  ([Backup contents](../apps/tasks/spec.md#backup-contents), point 5).
  The old one stays as a deleted row.

## Decision

1. Tasks leaves a deleted list or task whose own ID is not a version 4
   UUID out of every backup it makes (`TaskRules.isLeftOut`, in
   `TasksBackupContent`).
2. Tasks never sends such a record through sync. For its ID, Tasks'
   sync content gives no record, so the ID is taken out of **To send**
   without being sent
   ([sync-protocol.md](../architecture/sync-protocol.md#sending),
   point 3).
3. The row stays on the phone as a deleted record. Nothing is
   hard-deleted, and no ID is changed. So no deletion marker is purged.
4. A list or a task with such an ID that is not deleted is not left
   out. A backup that holds it fails its check, and other devices skip
   it as "not valid".
5. These are the only two exceptions. Every other deleted record, in
   every app, still goes into each backup and to every device.

## Options rejected

- **Keep the deleted old record in backups and sync**, as any other
  deleted record. Not offered: no version after 1.0.0 takes it, from a
  backup or from sync, so in a backup it would only make the check fail
  (Tasks' specification, decision 14).
- **Hard-delete the old record, or change its ID.** Not offered: the
  option the owner chose says that no ID is changed or hard-deleted.
  0004 forbids hard-deleting a synced record, and data.md says that an
  ID never changes.
- **Delete them.** At start, Tasks would delete each such list and
  task, and backups and sync would leave them out too. The owner chose
  the copy. The question named the cost: a task with such an ID
  disappears with its title and dates.
- **Only stop the crash.** Such a list would be hidden and could not be
  chosen, and backups and sync would need no exception. The owner chose
  the copy. The question named the cost: on that phone, every new
  backup still fails its check.

## Consequences

- No copy of such a record can come back on a phone with a later
  version, with or without the marker: the restore and sync both
  refuse its ID, and no version that syncs takes it. Only the restore of
  Tasks 1.0.0 takes it.
- Each phone that holds such a record makes its own copy, with its own
  new ID. Two phones that both hold it end with two copies, once sync
  or a restore brings one phone's copy to the other. A phone still on
  Tasks 1.0.0 that restores a later backup gets the copy, but not the
  marker, so it keeps the old record too. Once it is updated, it copies
  that record, and it also has two copies.
- No byte, data version or reader changes. The backup format and the
  protocol stay as they were.
- [backup-format.md](../architecture/backup-format.md#what-an-app-puts-in)
  (point 1),
  [sync-protocol.md](../architecture/sync-protocol.md#deletion-markers)
  ("Deletion markers", point 1, and "Sending", point 3), Tasks'
  specification ("Backup contents", points 1 and 5, "What syncs",
  point 1, and decision 14) and
  [data-inventory.md](../security/data-inventory.md) name the
  exceptions.
- Water and Reminders have no such copy and no such exception. A
  record of theirs with such an ID is a known limit in each
  specification's Open list.
