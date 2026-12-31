# Sync changelog

Sync (`app.shkriuss.sync`) keeps the apps of shkriuss.app the same on
your phones and tablets, through a server in your own Cloudflare
account. It carries your items and files locked, so that the server
cannot read them; the server still sees some facts about them. Its
specification is [docs/apps/sync/spec.md](../../../docs/apps/sync/spec.md).

## Unreleased

- If a tool gave the phone a language or a calendar that Android's
  settings do not offer, such as Toki Pona or the Chinese calendar, Sync
  closed each time you opened it. Now it stays open.

## 1.1.1 (2026-12-29)

Released as `sync-v1.1.1`.

Update Sync on all your phones. The order does not matter: phones with
this version and with older ones go on syncing with each other. Your
server stays as it is. Update your apps too: only Notes from version
1.1.2 on and Meals from version 1.0.1 on keep a good file when sync
brings a damaged copy of it.

- If Android cannot read Sync's own settings file at a start, Sync now
  keeps this phone's keys, and goes on at a later start that can read it.
  Before, Sync deleted them, and this phone had to join the server again.
  At a start that cannot read the file, Sync still opens on the join
  steps. The guide says what to do then
  ([Known problems](../../../docs/user/sync.md#known-problems), point
  13).
- If Android cannot read Sync's key files for a moment while Sync starts,
  Sync now leaves them as they are. Before, it could delete one of them,
  or the keys of the phone that open them, and you then had to join the
  server again on this phone.
- One item that the server cannot handle no longer stops the sync of your
  other apps. Sync leaves out only the app it belongs to, says so under
  that app on **Apps**, and tries again later. Before, Sync ended the
  whole run there, so the apps after it in the list did not sync.
- A file or photo that the phone cannot read to its end no longer holds
  up the others of its app. Before, they could wait too, and so could the
  notes or meals that sync still compared, as after you turned sync on.
- If the server does not answer when you close it, Settings now says that
  the close waits for the server, with **Cancel**. Before, nothing showed
  that Sync would send it again, and only leaving the server stopped it.
- When the phone's clock is very far off, for example by a year, Sync
  now names it. Android then refuses the server's certificate, because
  by the phone's clock it has expired or is not valid yet. Sync says so,
  and asks you to set the clock if it is off. Before, it said only that
  it could not reach the server, or, while you join, that the
  certificate is not one this phone trusts. The certificate is refused
  as before.
- If Android cannot delete what a stopped change of a key file left
  behind, Sync now opens all the same, and tries again at each start.
  Before, Sync closed at each start.

## 1.1.0 (2026-12-26)

Released as `sync-v1.1.0`.

- If Android cannot read Sync's key file for a moment, Sync now leaves
  the file as it is and tries again later. Before, Sync could close.
- **Sync now**, **Try again** and **Compare everything** now go through
  every app that syncs. Before, a run you asked for could pass over an
  app whose change Sync had not heard of, for example a restored backup,
  until the first run of the next day.
- With a phone clock before 1970 or past the year 9999, Sync no longer
  closes. Before, it could.
- Sync no longer closes when Android's key storage or the phone's
  storage fails for a moment: after **Try again** under "Update your
  server.", while Devices asks the server, or after you leave the
  server. It keeps going, and tries again later.
- While you join, Sync now scrolls to the line that says what went
  wrong, for example why an app did not allow it. Before, the line could
  be outside the visible part of the screen, for example on a phone held
  sideways.

## 1.0.0 (2026-12-11)

Released as `sync-v1.0.0`.

The first release of Sync. How to use it:
[Sync](../../../docs/user/sync.md). How to run its server:
[the self-hosting guide](../../../docs/self-hosting/guide.md).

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
- The steps and the dialog that show or take a code block screenshots,
  and their buttons and the buttons that remove, leave or close ignore a
  tap through another app's window.
- TalkBack reads the lines of the join steps that come while you wait,
  and reads sizes in words, also in an app's dialog.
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
    three runs that could not reach the server, which ends as soon as a
    request reaches it, and a full server;
  - the list of devices, a new name for this phone, removing a device,
    a code to add a device, leaving the server and closing it. Sync
    keeps a removal that got no answer apart from the confirmed ones, so
    that only a device the server once removed and lists again means the
    server was put back. Leaving first sends again a removal of another
    device that did not reach the server, so that a lost phone does not
    stay in, and **Leave anyway** says when such a removal still waits.
    A close that got no answer goes again, to the same server, each time
    Sync starts, until the server answers.
- Sync talks only to the server you type: over HTTPS, with the
  authorities built into Android, no redirect, and one `User-Agent` for
  every phone.
- Sync answers and calls only the apps of shkriuss.app signed with its
  own certificate, checked again before every call, and keeps nothing
  of theirs but where each one stands.
- A phone that leaves deletes its keys. A phone that another device
  removed deletes its device key. A phone that stops for good, for any
  reason but a version, also deletes the key that opens the names of the
  devices.
- After **Join again**, **Join a server** waits until Sync has deleted
  this phone's old keys, so step 2 opens with the address filled in.
  Back does nothing meanwhile. This holds also when Sync is closed and
  opened again meanwhile, and **Join again** goes on when Sync is closed
  at once.
- Water, Reminders, Tasks and Notes sync through Sync, and Notes' files
  too. Sync carries their sealed records and files; each app says in its
  Settings where sync stands.
