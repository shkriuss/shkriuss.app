# Sync

Sync keeps the apps of shkriuss.app the same on your phones and
tablets, through a server that you run in your own Cloudflare account.
It carries your items and files locked, so that the server cannot read
them, and holds no data of its own. The server can still see some
facts about them, such as which apps you sync and how large each item
is ([Privacy](privacy.md#sync-and-your-server)). Sync is the only app of the
suite with network access.

## Install it

1. Install it with Obtainium, as [Install with Obtainium](install.md)
   says. In **Filter release titles by regular expression**, type
   `^sync-v`.
2. Check it with AppVerifier, as [Verify with AppVerifier](verify.md)
   says. Its package name is `app.shkriuss.sync`.

Sync needs Android 15 or newer.

## Before you start

Sync can join a server only through an app that can allow a join. Water,
Reminders, Tasks and Notes can from version 1.1.0 on, and Budget and
Meals in every version. Older versions of the first four cannot: update
them ([Known problems](#known-problems), point 11).

1. Deploy your own sync server, as the
   [self-hosting guide](../self-hosting/guide.md) says.
2. Set up your recovery key in an app of shkriuss.app that can allow
   the join, such as Water, Reminders, Tasks, Notes, Budget or Meals
   ([Your recovery key](recovery-key.md)). Use the same 24 words in
   every app that syncs.

Sync never sees your 24 words. An app that keeps your recovery key
allows each phone to join.

## Join a server

Sync opens on these steps until this phone has joined a server.

1. Tap **Join a server**.
2. Type your server's address, such as `sync.example.workers.dev`, and
   tap **Next**. Sync adds `https://` itself. It shows "Asking the
   server" while it checks the address.
3. Under **How to add this phone**, pick one:
   - **A code from another device**, if another of your phones or
     tablets has joined this server.
   - **A setup code in the Cloudflare dashboard**, for your first
     device, or when none of your devices has joined. A server that
     has no device yet says "This server has no devices yet." and shows
     only this one.
4. With a code from another device: on that device, open Sync, then
   **Devices**, then **Add a device**. Type its 8 characters in
   **Code** here, and tap **Next**.

   With a setup code: Sync shows a code of 26 characters. Tap **Copy**,
   save the code as the secret `SETUP_CODE` of your Worker, as the
   self-hosting guide says
   ([Join your server](../self-hosting/guide.md#join-your-server)),
   come back, and tap **Continue**.
5. **Allow it in an app with your recovery key.** Tap the button of an
   app that keeps your recovery key, such as **Continue in Budget**.
   Budget opens on "Add this phone to sync", which asks "Add this phone
   to your sync server at sync.example.workers.dev?". Tap **Allow**, and
   confirm that it is you with your fingerprint or your phone's screen
   lock. Budget then goes back to Sync.

   If no app keeps your recovery key, Sync says "No app on this phone
   keeps your recovery key. Enter the words in one of your apps." Tap
   **Enter the words in Budget**, or in another app, and enter all 24
   words there. That app uses them once to sign, and keeps nothing.

   Under each button is the short name of that app's recovery key, such
   as "Key 1a2b3c4d". While any app keeps its recovery key, Sync lists
   only the apps that keep one. So if the app that has your server's
   key does not keep its words, it is not listed. Then open that app's
   security screen, tap **Enter the words to keep it here** and enter
   the 24 words. Come back to Sync, tap **Back**, and go on to this step
   again: Sync asks the apps each time this step opens.
6. Sync shows "Joining the server" while it joins.
7. If you used a setup code, Sync says "This phone has joined. Now
   delete the secret SETUP_CODE of your Worker in the Cloudflare
   dashboard, so that no one can use it again." Delete it, then tap
   **Done**.

Then Sync opens on **Apps**. Now turn on **Sync with your server** in
the Settings of each app that should sync, such as
[Budget](budget.md#sync). An app whose sync is still on from an earlier
server starts at once with this one, and sends everything it holds,
deleted items too. To keep an app off this server, turn its sync off
before you join.

What Sync can say while you join:

| Sync says | What to do |
|---|---|
| "Enter only the address, such as sync.example.workers.dev." | Type only the server's address: no path, no `http://`, no IP address. |
| "Could not reach the server. Check the address and that the phone is online." | Check both, then tap **Next** again. |
| "The server's certificate is not valid at this phone's date and time. If this phone's clock is off, set it in Android's settings, then try again." | Check the phone's date, time and time zone. If one is wrong, set it right, then try again. If all are right, leave them: the server's certificate has expired. Cloudflare renews it by itself. With your own domain, look at the domain in the Cloudflare dashboard. If the line stays, something else may answer in the server's place, such as a Wi-Fi that wants you to sign in first: try another network. |
| "The server's certificate is not one this phone trusts." | Check the address. A `workers.dev` address always has a certificate that Android trusts. Check the phone's date too ([Known problems](#known-problems), point 12). |
| "This address does not answer as a sync server." | Check the address. Check that the deploy of your server worked ([self-hosting guide](../self-hosting/guide.md#8-the-first-deploy)). |
| "Update the Sync app." or "Update your server." | Update the one it names ([Update your server](../self-hosting/guide.md#update-your-server)). |
| "This server was closed. Deploy a new server to sync again." | A closed server takes no phone again ([Move to another server](../self-hosting/guide.md#move-to-another-server)). |
| "This phone's clock is off by 7 minutes. Set the time in Android's settings, then try again." | Set the right time in Android's settings. |
| "Enter the 8 characters of the code." | Type the code again. Spaces and hyphens do not matter. |
| "Delete the setup codes that Sync lists first." | Delete the secrets that Sync lists under "Setup codes", then tap their **Done**. |
| "These words are for another recovery key." | The app where you typed the words says this. Enter the 24 words of that app's own recovery key. |
| "Sync cannot use Water: one of the two is signed otherwise or not up to date. Update both apps." | Update both apps, then try again. |
| "Water does not keep the recovery key now." | Pick another app, or enter the words in one. |
| "Water did not answer. Update Water, or open it once, then try again." | Do so, then tap **Try again**. |
| "Install an app of shkriuss.app and set up its recovery key first." | Do so, then tap **Try again**. |
| "Update both apps, Water and Sync." | Update both. |
| "The code is wrong, used or too old." | A code from another device works once, for 10 minutes: get a new one. A setup code: "Check the secret SETUP_CODE in the dashboard: this code, with no spaces." |
| "This server belongs to another recovery key, with the short name 1a2b3c4d. Join with an app that keeps that key, or deploy a new server." | Your apps have another recovery key than the one this server was first joined with. If an app has that key but does not keep its words, make it keep them (step 5), then try again. |
| "The server refused this phone. Try again later." | Try again later. |
| "Could not reach the server." | Tap **Try again**. |
| "Sync could not make a key for this phone. Try again." | Tap **Try again**. If it stays, restart the phone. |
| "Sync could not save. Try again." | Free some storage on the phone, then tap **Try again**. |

The steps that show or take a code block screenshots. **Copy** puts the
code on the clipboard, marked so that Android does not show it, and
Sync takes it off again when you come back to Sync
([Privacy](privacy.md#sync-and-your-server)).

Until you tap **Done**, Sync lists each server whose secret you still
have to delete, under "Setup codes": "Delete the secret SETUP_CODE of
the Worker at sync.example.workers.dev in the Cloudflare dashboard, so
that no one can use it."

Sync has three places once this phone has joined, in a bar along the
bottom of the screen: **Apps**, **Devices** and **Settings**. On a
tablet, or a phone on its side, the bar is a rail along the side.
**Back** from Devices or Settings goes to Apps.

## Apps

- At the top, when this phone last synced: "Synced today at 14:05.",
  "Not synced yet.", or "Syncing" while Sync runs. When something stops
  sync, it says so there instead, with its button
  ([Problems](#problems)).
- **Sync now** runs Sync at once. If Android does not take the run, it
  says "Could not start a run. Try again."
- A row for each app of shkriuss.app on this phone. Under its name, the
  first line that applies:

  | Line | What it means |
  |---|---|
  | "Update both apps, Water and Sync." | One of the two is too old for the other, or they are not signed alike. |
  | "Open Water once, so that it can sync again." | Water did not answer. Opening it once lets Android start it again. |
  | "Water did not answer." | Water gave Sync no answer. Open Water once, or update it. |
  | "Sync is off in Water." | Turn on **Sync with your server** in Water's Settings. |
  | "Water cannot use its keys now. Open Water." | Open Water, and follow what it says. |
  | "Update Water." | Another phone sent data of a newer Water. |
  | "Enter the new recovery key in Water.", "Water waits for the server to take its new recovery key." or "The server names an older recovery key than Water's." | The recovery key changed ([Known problems](#known-problems)), or Water has other words than your server ([Water](water.md#sync)). |
  | "Fetching changes", "Sending changes", "Comparing everything", "Sending files: 120 MB of 1.2 GB" or "Fetching files: 20 MB of 75 MB" | Sync is serving Water now. |
  | "The server could not handle one item of Water. Sync tries again later." | One item or file of Water was too much work for the server. Your other apps sync all the same, and nothing is lost. In Water, what comes after that item waits with it ([Known problems](#known-problems), point 14). Sync tries again at the next runs, and after three times every 4 hours. **Sync now** tries at once. If the line stays, look at the [known limits of the server](../self-hosting/guide.md#known-limits). |
  | "Files wait for Wi-Fi." | Turn on **Files on mobile data** to move them now ([Settings](#settings)). It also shows when only deleted files wait to be taken off the server, which happens on any network ([Known problems](#known-problems)). |
  | "Comparing everything. It goes on at 04:00." | The server's share of the day for comparing is used. |
  | "Comparing everything." | Water checks each of its items against the server. |
  | "Has changes to send." or "Has files to move." | They go at the next run. |
  | "Up to date." | Nothing to do. |

- A second line counts what did not go as planned, when there is any:
  "12 records skipped" (locked with another recovery key, damaged,
  made by a newer version of the app, or not valid), "3 records not
  sent" (too large, or refused by the server) and "1 file did not
  match" (a fetched file that was not what was sent).
- Tap a row to see when that app last synced, with **Compare
  everything**, **Open Water** and **Close**. **Compare everything**
  asks "Compare everything in Water?": Water checks each of its records
  against the server and sends what the server lacks. This can take a
  day or more. Use it when an app seems to miss something.
- With no app of shkriuss.app on this phone, Apps says "Install an app
  of shkriuss.app and turn on Sync in its settings."

A long transfer of files shows on its row, and goes on over as many runs
as it needs.

## Devices

The devices that have joined your server: this phone first, then the
others by name. Each row says when the device was added, and the day
it was last seen, such as "Added 2 Oct 2026 · Last seen 14 Nov".

- **Add a device** asks "Show a code to add a device?": anyone who has
  your recovery words and sees the code in the next 10 minutes can add a
  device. **Show the code** shows 8 characters: "On the new device, open
  Sync, tap Join a server, and type this code. It works once, until
  14:15." The code is not shown in screenshots. After its end, tap
  **New code** for another.
- Tap this phone for **Rename** and **Leave the server**. A name has 1
  to 40 characters. Other devices see it; the server cannot read it.
- Tap another device for **Remove**. It asks "Remove Pixel 6a?": the
  device can no longer sync with this server, and what is on it stays on
  it. If it is lost, see
  [A lost device](../self-hosting/guide.md#a-lost-device).
- **Leave the server** asks "Leave the server?": this phone stops
  syncing, and its apps keep everything. To sync again, it joins as a
  new device. If Sync cannot reach the server, it asks "Could not reach
  the server. Leave anyway?". With **Leave anyway**, the server keeps
  this phone in its list until another device removes it. If you
  removed another device while the server could not be reached, the
  question also says "A device you removed while the server could not
  be reached stays in it too. Remove it again on another device."
- While sync is stopped, a tap on a device offers only **Close**.

A device whose name this phone cannot read shows as "A device with a
name this phone cannot read". If the list cannot be read, Devices says
"Could not read the list of devices.", with **Try again**. A list it
showed before stays, with that line above it. With no list, there is no
device to tap, and so no **Leave the server**: to leave a server that
cannot be reached, clear Sync's storage ([Your data](#your-data)).

## Settings

Network:

- **Files on mobile data**: off at first. While it is off, what files
  and photos hold moves only on Wi-Fi and other networks that are not
  metered. Everything else goes on any network, such as the text of a
  note, and the name of a file that another phone added. So a note can
  list a file that is still "Not on this phone". A file you add here
  shows on your other phones only once the server has all of it.

Server:

- **Server**: the address of your server.
- **Close the server**: asks "Close the server?". Every device stops
  syncing with it, for good. Nothing on any phone is deleted. To sync
  again, you deploy a new server. Once it is closed, Sync says "Now
  delete the Worker, its database and its bucket in the Cloudflare
  dashboard. That removes your data from the server."
  ([Delete everything](../self-hosting/guide.md#delete-everything)).
  If the server did not answer, Settings says "Waits for the server."
  under **Close the server**. Sync then sends the close again each time
  it starts, until the server answers. Until then, sync goes on. If you
  want to keep the server, tap **Cancel** there. That cannot help if the
  first request did arrive: the server is closed then, and Apps says so
  at the next run.

About:

- **Version**, and **Licences**: the parts made by others that Sync
  contains, each with its notice and its licence.

The buttons that remove, leave or close, and the steps that show a
code, ignore a tap that comes through another app's window.

## When Sync runs

1. About every 15 minutes while the phone has a network, soon after an
   app has a change, and when you tap **Sync now**.
2. Android decides when Sync really runs. A phone that sleeps, or a
   Sync that you rarely open, can be hours behind. A change made on a
   tablet reaches a phone at the phone's next run, not at once.
3. Sync runs while your apps and the phone are locked, but not after a
   restart before you first unlock the phone. If you force-stop Sync, it
   does not run until you open it.
4. Files move only on Wi-Fi and other networks that are not metered,
   unless **Files on mobile data** is on. A new file's own record waits
   until its bytes are on the server. The note it belongs to does not
   wait: on your other phones, a note can come without its photo. The
   photo shows there once this phone has sent it, and says "Not on this
   phone" until that phone has fetched it.
5. Each run does what it can. A long first sync, or a large file, goes
   on at the next runs by itself.
6. Once a day Sync also asks every app where it stands, and reads the
   list of devices.

## Problems

When something stops sync on this phone, the line at the top of Apps
says so. Each app's own **Sync** line in its Settings says so too, but
for the line about a server that was put back, which shows only on
Apps.

| The line | What to do |
|---|---|
| "This server was closed. Nothing on this phone changed." | Tap **Join another server** to join a new one. |
| "This phone was removed from the server. Its apps keep everything." | Another device removed it. Tap **Join again** to join as a new device. |
| "The server does not know this phone." | Tap **Join again**. |
| "Sync lost this phone's keys for the server. Join again, then remove the old entry of this phone on another device." | Tap **Join again**. Then, on another device, remove this phone's old entry in **Devices**. |
| "Update the Sync app." or "Update your server." | Update the one it names, then tap **Try again**. |
| "This phone's clock is off by 7 minutes. Set the time in Android's settings." | Set the right time, then tap **Try again**. |
| "Sync has a fault: the server refused a request." | Tap **Try again**. If it stays, update your server and Sync. |
| "The server's limit for today is used. Sync goes on at 04:00." | Nothing. The time is midnight UTC, in your phone's time ([The limits](../self-hosting/guide.md#the-limits)). |
| "The server is full. Changes wait on this phone. The self-hosting guide says what to do." | See [When the server is full](../self-hosting/guide.md#when-the-server-is-full). |
| "The server's certificate is not valid at this phone's date and time. If this phone's clock is off, set it in Android's settings." | Check the phone's date, time and time zone. If one is wrong, set it right, then tap **Try again**. If all are right, leave them: the server's certificate has expired. Cloudflare renews it by itself, and Sync tries every 4 hours. If the line stays, something else may answer in the server's place, such as a Wi-Fi that wants you to sign in first: try another network. |
| "Could not reach the server since 14:05. Sync tries every 4 hours." | Check that the phone is online, that its date is right and that your server works. **Try again** tries at once. The line goes as soon as a request reaches the server, but a run that then fails still counts. |
| "The server was put back to an earlier time. Check the list of devices." | Someone put your server's database back to an earlier day. Tap **Devices**, and remove any device that should not be there. |

Nothing is lost while sync stops. The changes wait in your apps.

## TalkBack

- The line at the top of Apps is one item. TalkBack reads a change of it
  once, not at each step of a transfer.
- Each row is one item, such as "Water, sending files, 120 megabytes of
  1.2 gigabytes, 12 records skipped", or "Pixel 9 Pro, this phone,
  added 16 November 2026". Its action is "Show details".
- A code is read one character at a time. **Copy** says "Copy the setup
  code".
- The title of each join step, the section **Apps** and the sections of
  Settings are headings.
- A line that a join step shows, such as "No app on this phone keeps
  your recovery key", is read when it shows.
- Each **Done** beside a setup code line says its address, such as
  "Done for sync.example.workers.dev".
- **Cancel** beside a close that waits says "Cancel closing the server".

## Permissions

Sync asks Android for three permissions, and no other:

| Permission | What it is for | Who decides |
|---|---|---|
| Full network access | To talk to your own server, and to nothing else | Android, at install |
| View network connections | To wait for a network, and to tell Wi-Fi from mobile data | Android, at install |
| Run at start-up | To keep running every 15 minutes after a restart | Android, at install |

Sync shows no notifications, sets no alarms, and has no storage or
camera permission. The details are in
[permissions.md](../security/permissions.md#sync-appshkriusssync).

## Your data

Sync keeps no items of your apps. On the phone it keeps only where this
phone stands with your server: the server's address, this phone's name
and its key, and where each app stands. Its key never leaves the phone.
While you join with a setup code, it also keeps that code, until the
join ends or you cancel it. A join left for a day is cancelled at the
next start. One case is different: Sync had asked the server to take
this phone, and saw no answer. Then the next start asks the server
whether it did. If it did, this phone has joined, and sync starts. If
you do not want that, leave the server as below. If it did not, go
**Back** to the first step to cancel the join.

What it keeps, and what it sends to your server, is in the
[data inventory](../security/data-inventory.md#sync-appshkriusssync).

Sync talks only to the server you typed, over HTTPS. Nothing goes to
shkriuss.app, to Google or to anyone else.

To delete it:

- In Sync, open **Devices**, tap this phone, then **Leave the server**.
  It removes this phone from the server and deletes its keys. After
  **Leave anyway**, the server keeps this phone in its list: remove it
  on another device. While sync is stopped, Devices offers no **Leave
  the server**. Tap **Join again** or **Join another server** on Apps,
  which forgets the server and deletes this phone's keys. While Sync or
  the server needs an update, Apps offers neither: clear Sync's
  storage. Clear it too while Devices shows only "Could not read the
  list of devices.", with no device to tap.
- In Android's Settings, open **Apps**, then **Sync**, **Storage**, and
  tap **Clear storage**, or uninstall Sync. The server keeps this phone
  in its list until another device removes it.
- What is on your server goes when you delete it
  ([Delete everything](../self-hosting/guide.md#delete-everything)).

## Known problems

Version 1.1.1 has these known problems and limits.

Not known yet:

1. Whether Sync and the apps of the suite work together on a real
   phone in every case. The automatic tests run Sync and a data app
   together on an emulator, signed alike or not, with a data app that
   was stopped or never opened. They do not yet cover GrapheneOS, a
   Sync that was never opened, or a locked phone.
2. How often Android runs Sync on GrapheneOS when you rarely open it.
3. Whether Cloudflare's answers to a used-up day and to a lack of CPU
   time are the ones Sync expects. The server has not been deployed on a
   live account yet
   ([Known limits](../self-hosting/guide.md#known-limits)).

Limits:

4. Sync shows no notification when sync stops. Look at **Apps**, or at
   the **Sync** line in each app's Settings.
5. A new recovery key: Sync cannot move a server to it. After you make
   one, your apps stop syncing with your server and say so
   ([Known limits](../self-hosting/guide.md#known-limits)).
6. If the key that locks the names of your devices is lost or damaged,
   this phone has to join again.
7. One server at a time. To move, close the old one and join a new one
   ([Move to another server](../self-hosting/guide.md#move-to-another-server)).
8. Anyone who knows your server's address can use up its requests for
   the day. Your data stays safe, and sync goes on the next day. On
   Cloudflare's paid plan, they add to your bill instead, up to the
   spending limit that the self-hosting guide asks for
   ([When the server is full](../self-hosting/guide.md#when-the-server-is-full)).
9. "Files wait for Wi-Fi." can show on a row when only deleted files
   wait to be taken off the server. That goes on any network, and the
   line goes once it is done.
10. If Sync lost the server's answer while it joined, and you go back
    and cancel the join, the server may keep this phone in its list.
    Remove it on another device. For your first device, save a new
    setup code in the Cloudflare dashboard before you join again.
11. Water 1.0.2, Reminders 1.0.1, Tasks 1.0.0, Notes 1.0.0 and older
    versions cannot sync, and cannot allow a phone to join a server:
    update them. For each of these four on the phone, step 5 of
    [Join a server](#join-a-server) says, for example, "Notes did not
    answer. Update Notes, or open it once, then try again." **Try
    again**, opening the app, and setting up its recovery key again do
    not help. If none of Water 1.1.0, Reminders 1.1.0, Tasks 1.1.0,
    Notes 1.1.0, Budget and Meals on the phone has a recovery key, step
    5 also says "Install an app of shkriuss.app and set up its recovery
    key first."
12. If the phone's clock is very far off, for example by a year, Sync
    cannot say by how much: Android checks the certificate's dates
    against the phone's clock, and ends the connection before the server
    can tell the time. Only the join steps and the line at the top of
    Apps name the clock. Devices, Settings and your other apps say that
    the server could not be reached, or that the list could not be read.
    If the clock was set back while Sync was open, Sync can also say
    that the certificate is not one this phone trusts, or that it could
    not reach the server.
13. If Android cannot read Sync's settings file when Sync starts, Sync
    opens on **Join a server**, although this phone has joined. Do not
    join again at once. Swipe Sync away in the list of recent apps, and
    open it again. If that does not help, restart the phone. Sync goes on
    once Android can read the file. If Sync still opens on **Join a
    server** after the restart, the file is lost: join again. It is also
    lost once you have begun to join again, even if you then went
    **Back**. After you join again, this phone is a new device: remove
    its old entry in **Devices**. Your apps keep everything.
14. While the server cannot handle one item of an app, what comes after
    it in the same app waits too. If the item is a file, only the files
    that sync takes after it wait, and the rest of the app syncs. If it
    is anything else, the later changes and the files of the app wait.
    Your other apps sync all the same.

Not in this version:

- Notifications, and work in the foreground.
- A new recovery key for a server.
- Several servers at once.
- Settings for how often Sync runs, for charging only, to pause, or for
  one app.
- Cloudflare Access, a QR code, an app lock, and Android's own prompt
  before a code or a removal.
- Links that open the Cloudflare dashboard or the guide.
- Widgets, tiles, shortcuts, a watch app, and other languages than
  English.
