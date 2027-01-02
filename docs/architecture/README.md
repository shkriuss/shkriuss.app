# Architecture

How the code and the data formats fit together.

Pages:

- [Modules](modules.md): the modules and how they depend on each other.
- [Data](data.md): how records are stored, the record fields, how writes
  stamp them, the "changed since" query, and how schemas and migrations
  are kept and tested.
- [Backup file format](backup-format.md): the bytes of a backup file,
  what an app puts into it, and how a backup is written, checked and
  restored.
- [Sync protocol](sync-protocol.md): how records and files reach other
  devices through a server that is never trusted: the keys, how a
  device joins, the courier interface between a data app and the Sync
  app, every call of the server, the rules for conflicts, and the
  attacks that were considered. The server is built, and so is what
  each data app does (`core/sync-client`), with the courier provider of
  Water, Reminders, Tasks, Notes, Budget, Meals, Calendar and Trades.
  The Sync app is built and released.
- [Large files](large-files.md): how Drive and Photos keep files of up to
  several gigabytes and their thumbnails: adding, reading from the
  middle, showing without writing them out, room on the phone, and what
  sync needs before it can carry them. Not built.
- [Grammar's engine](grammar-engine.md): the security design of the only
  native code in the suite: the sealed process it runs in, what the app
  believes of its answers, the packages it is made of, how it is built and
  checked, and the attacks that were considered. Not built.
- [Notifications and alarms](notifications.md): how `core/notify` sets
  exact alarms, keeps them right after a reboot, an update and a change
  of the time or the time zone, shows notifications, and what a screen
  shows when the user does not allow them.
- [Recovery key screens and the app lock](security-screens.md): the
  screens of `core/security` that every app uses to create, enter and
  show the recovery key, the security screen, what keeps the words safe,
  and the optional app lock: its gate, when it locks, its screens and
  its settings.

What else belongs here:

- The database schema of each app, when the app exists.

A change to the backup or sync format must update this folder in the same
pull request.
