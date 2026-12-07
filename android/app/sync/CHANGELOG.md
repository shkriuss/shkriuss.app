# Sync changelog

Sync (`app.shkriuss.sync`) keeps the apps of shkriuss.app the same on
your phones and tablets, through a server in your own Cloudflare
account. It carries only what that server cannot read. Its
specification is [docs/apps/sync/spec.md](../../../docs/apps/sync/spec.md).

## Unreleased

Not released yet.

- Sync's screens:
  - the join steps, before this phone has joined: the server's address,
    a code from another device or a setup code for the Cloudflare
    dashboard, the app with your recovery key that allows the join, and
    the step that asks you to delete the setup code;
  - **Apps**: when this phone last synced, what stops sync with its
    button, **Sync now**, and a row for each app of shkriuss.app that
    says where it stands, with **Compare everything**;
  - **Devices**: the devices that are in, **Add a device**, which shows
    a code for ten minutes, **Rename**, **Remove** and **Leave the
    server**. While the list is read, its words, and when it cannot be
    read, **Try again**, can be scrolled to at any font size, and stay
    clear of **Add a device**;
  - **Settings**: **Files on mobile data**, the server, **Close the
    server**, the version and **Licences**.
- The screens that show a code block screenshots, and the buttons that
  remove, leave or close ignore a tap through another app's window.
- Everything Sync does behind its screens, with tests:
  - joining a server: the address, the server's answer, a setup code
    kept until the join ends, this phone's key, made in the Keystore and
    never leaving it, the join that an app with your recovery key signs,
    and the server's every answer to it;
  - a run: every 15 minutes with a network, soon after an app asks, and
    when you ask. It fetches what changed, sends each app's changes,
    moves files only on Wi-Fi unless **Files on mobile data** is on,
    and compares everything when an app asks. Each step can stop and go
    on at the next run;
  - what stops sync, in the order Sync shows it, and the waits: until
    00:00 UTC after the server's limit for the day, every 4 hours after
    three runs that could not reach the server, and a full server;
  - the list of devices, a new name for this phone, removing a device,
    a code to add a device, leaving the server and closing it. Leaving
    first sends again a removal of another device that did not reach
    the server, so that a lost phone does not stay in. A close
    that got no answer goes again, to the same server, each time Sync
    starts, until the server answers.
- Sync talks only to the server you type: over HTTPS, with the
  authorities built into Android, no redirect, and one `User-Agent` for
  every phone.
- Sync answers and calls only the apps of shkriuss.app signed with its
  own certificate, checked again before every call, and keeps nothing
  of theirs but where each one stands.
- After **Join again**, **Join a server** waits until Sync has deleted
  this phone's old keys, so step 2 opens with the address filled in.
  Back does nothing meanwhile. This holds also when Sync is closed and
  opened again meanwhile, and **Join again** goes on when Sync is closed
  at once.
- Water is the first app that syncs through Sync. Sync carries Water's
  sealed records; Water says in its Settings where sync stands.
