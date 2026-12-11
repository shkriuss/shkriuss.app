# Sync

Documents for Sync (`app.shkriuss.sync`): the one app of the suite with
a network. It keeps the other apps the same on your phones and tablets,
through a server in your own Cloudflare account. It carries your items
and files locked, so that the server cannot read them; the server still
sees some facts about them
([privacy.md](../../user/privacy.md#sync-and-your-server)).

Pages:

- [Specification](spec.md): the join steps, the screens Apps, Devices
  and Settings, which networks carry files, what a long transfer shows,
  the problems and what each says, what Sync keeps on the phone, what
  happens when something goes wrong, permissions and TalkBack notes, and
  what is out of scope for version 1.

For users:

- The user guide: [sync.md](../../user/sync.md), with the known
  problems.
- The server: the [self-hosting guide](../../self-hosting/guide.md).
- What Sync stores, and what leaves the phone:
  [data-inventory.md](../../security/data-inventory.md#sync-appshkriusssync).

How sync works:

- The protocol, every call and every rule:
  [sync-protocol.md](../../architecture/sync-protocol.md).
- The decisions: [ADR 0005](../../adr/0005-no-network-permission-in-data-apps.md)
  (no network in the data apps, the courier interface) and
  [ADR 0009](../../adr/0009-sync-protocol-and-server.md) (the protocol
  and the server).
- The server: `backend/` ([backend.md](../../development/backend.md)).
  What each data app does for sync: `android/core/sync-client`.

The app itself is `android/app/sync`, with its screens and everything
behind them in `android/feature/sync`.
