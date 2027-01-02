# Sync protocol

How the apps keep their records and files the same on several devices,
through a server that the user runs and that is never trusted. Every
byte that leaves a phone for sync, every call, and every rule a device
follows.

- Status: the server is built, in `backend/`
  ([backend.md](../development/backend.md)), and what each data app
  does, in `android/core/sync-client`, with the courier provider that
  every data app has. The Sync app is built, with its screens. Water,
  Reminders, Tasks, Notes, Budget, Meals, Calendar and Trades sync. The
  points the owner decided are in
  [Decided by the owner](#decided-by-the-owner).
- The code is `backend/` (the server), `android/core/sync-client`
  (what each data app does, and the names and layouts both sides of the
  courier interface share), `android/feature/sync` and
  `android/app/sync` (the Sync app), and parts of `android/core/crypto`
  and `android/core/security`. All of it must follow this page exactly. If
  this page is wrong or unclear, the fix is a change to this page
  first, agreed with the owner.
- Decisions: [ADR 0009](../adr/0009-sync-protocol-and-server.md) (the
  protocol and the server) and
  [ADR 0005](../adr/0005-no-network-permission-in-data-apps.md) (the
  Sync app and the courier interface). The keys are in
  [crypto-design.md](../security/crypto-design.md#sync-keys). The
  record fields are in [data.md](data.md). The bytes of a record are
  those of a backup ([backup-format.md](backup-format.md#record)).
- A change to any byte layout, call, limit or rule on this page is a
  format change: a new version number, readers for every older
  version, and a decision record ("Changing formats" in
  [CLAUDE.md](../../CLAUDE.md)).

The page ends with what the tests must cover, every
[assumption](#assumptions), the
[attacks that were considered](#attacks-considered) and every
[open question](#open-questions).

## At a glance

| Part | Choice |
|---|---|
| Server | One Cloudflare Worker in the user's own account. D1 holds sealed records, R2 holds file chunks. One server, one account. |
| What the server stores | Ciphertext, public keys, numbers and names of apps. Nothing that opens data. |
| Who talks to it | Only the Sync app. Data apps have no network permission. |
| Between a data app and the Sync app | The courier interface: a content provider in each data app, which checks the caller's signing certificate itself |
| A record on its way | One sealed record (blob kind 1). Its plaintext is the record entry of a backup. |
| A file on its way | Its stored stream (blob kind 2), in chunks of 4 MiB, never encrypted again |
| Who may join | A device with a statement signed by the account key, which comes from the recovery key, and a one-time code |
| Every request | Signed by the device's own key, which cannot leave the phone |
| Order on the server | One counter for each app. A device fetches what is above its cursor. |
| Conflicts | Decided on the device. The later `updatedAt` wins. The same `updatedAt` follows one fixed order. |
| Deletion markers | Kept. Never purged in this version. |
| A hostile server | Cannot read, change or forge. It can hold back and refuse. |
| Format versions | The plaintext of a sealed record: 1. The courier interface: 1. The server interface: 1. |

## Rules

1. The server is never trusted. Whoever runs it, Cloudflare included,
   may read, keep, change, hold back or replay everything it stores.
   No rule on this page rests on the server being honest. An honest
   server only makes sync work.
2. The server stores only ciphertext and what
   [What the server stores](#what-the-server-stores) lists.
3. Only the Sync app uses the network. It never holds a key that opens
   data, the recovery words, or plaintext.
4. A data app decides everything about its records: what to send, what
   to take, and which version wins. It trusts neither the server nor
   the order in which records arrive.
5. A device never throws away its own data because of something a
   server said. The devices are the source. The server is a copy.
6. No cryptography of its own. Every blob is one of
   [crypto-design.md](../security/crypto-design.md#blob-layouts). The
   two signatures of this page are in
   [crypto-design.md](../security/crypto-design.md#sync-keys).
7. Every call can be sent twice without harm. The second time leaves
   the server as the first did, though the answer can differ. There
   are two exceptions. A new device code replaces the one before. An
   [`enrol`](#enrol) with a wrong device code costs one of that code's
   tries each time it is sent ([Joining](#joining), step 5.6).
8. Numbers that take more than one byte are big-endian. Times are
   milliseconds since 1970-01-01T00:00:00Z, as signed 64-bit numbers.
   An ID is 16 bytes. Hex is lower case.
9. A reader that meets a version, a type or an answer it does not know
   stops with a clear message. It never guesses.
10. Nothing on this page is logged: no record ID, no app content, no
    address of a server (hard rule 10).

## Words used on this page

- **Data app.** An app of the suite that holds records, for example
  Water.
- **Sync app.** `app.shkriuss.sync`, the only app with the network
  permission.
- **Server.** The Worker with its D1 database and its R2 bucket, in
  the user's own Cloudflare account.
- **Account.** Everything that one recovery key opens. One server
  holds one account.
- **Device.** One Sync app on one phone or tablet, with its own device
  key.
- **Sealed record.** Blob kind 1 of crypto-design.md: one record,
  encrypted with the app's `record` key.
- **Stream.** Blob kind 2: one file, encrypted once with its own file
  key.
- **Number.** The sequence number the server gives a record when it
  stores it. Each app has its own count.
- **Head.** The highest number the server has given for an app.
- **Cursor.** The number up to which a data app has taken in what the
  server holds.
- **Known.** The highest number the server ever told a data app for
  its records.
- **App name.** As in crypto-design.md: the part of the application ID
  after `app.shkriuss.`, 1 to 32 lower-case letters `a` to `z`. A
  preview has its app's name.
- **Epoch.** 16 random bytes that name one life of the server's
  database. A new epoch means that numbers start to mean something
  else.
- **Key ID.** The four public bytes that name a recovery key
  ([crypto-design.md](../security/crypto-design.md#the-recovery-key-and-its-key-id)).
- **Keeper.** A data app that keeps the recovery key on the phone.

## The parts

```text
 data app                Sync app                    server
 (no network)            (network, no data keys)     (never trusted)

 records, files   <-->   the courier interface
 seals and opens         carries blobs       <-->    D1: sealed records
 decides conflicts       signs each request          R2: file chunks
                         with the device key         checks signatures
```

| Part | Holds | Never holds |
|---|---|---|
| Data app | Its records and files. Its `record`, `backup` and `file-key` keysets. Its cursor. | A network permission |
| Sync app | The device key. The name key. The server's address. | A key that opens data. The recovery words. Plaintext of any record or file. |
| Server | Sealed records, file chunks, the public keys of the account and its devices | Any private key. Anything that opens a blob. |

1. A data app works fully without the Sync app, and the Sync app
   without any one data app.
2. Sync is turned on in each data app on each device. An app that has
   it off gives the Sync app nothing and takes nothing.
3. A data app that syncs needs the keys that come from the recovery
   key. It gets them as it does for a backup: the dialog of
   [ADR 0035](../adr/0035-recovery-key-when-first-needed.md), with its
   own short reason.
4. One server holds one account. A second recovery key needs a second
   server. A [new recovery key](#a-new-recovery-key) replaces the old
   one on the same server.

## Keys and identity

The exact parameters are in
[crypto-design.md](../security/crypto-design.md#sync-keys). This page
says what each key is for.

| Key | Where it lives | What it does |
|---|---|---|
| Device key | The Sync app's Android Keystore. It cannot leave the phone. | Signs every request of this device. |
| Account key | Nowhere. It is made from the recovery key for one signature, inside a data app, and dropped. | Signs the two statements below. |
| Name key | The Sync app, as its `record` keyset | Seals and opens the names of devices. Nothing else. |

### The device key

1. ECDSA with the curve P-256 and SHA-256, made inside the Android
   Keystore, in StrongBox where the phone has it. It needs no prompt
   and works while the phone is locked, as the Background key does.
2. The Sync app makes a new device key each time it starts to join a
   server. A key belongs to one server. When the device leaves or is
   removed, the key is deleted.
3. On the wire the public key is 65 bytes: `04`, then X and Y, 32
   bytes each. A signature is 64 bytes: r, then s.
4. The **device ID** is the first 16 bytes of the SHA-256 of those 65
   bytes. So a device ID cannot be given to another key.

### The account key

1. An Ed25519 key pair. Its private part is 32 bytes made from the
   recovery key with the label `shkriuss.app/v1/sync/account`. So it
   is the same on every device, with no coordination.
2. It is made only inside `core/crypto`, in a data app that has the
   recovery key in hand: a keeper, after the system prompt of its
   Recovery guard, or an app where the user just entered all 24 words.
   It signs one statement and is dropped. It is never stored and never
   leaves that app.
3. The server keeps the public half, 32 bytes, and the key ID of the
   recovery key it comes from: the **current key ID**.
4. Whoever has the words can make this key. The words alone still do
   not add a device ([Joining](#joining)).

### The name key

1. A `record` keyset for the app name `sync`, label
   `shkriuss.app/v1/sync/record`. The Sync app stores it under its own
   Background key, as a data app stores its `record` keyset.
2. It seals one thing: the name of a device, as a sealed record whose
   record ID is the device ID. The plaintext is the byte `01` and then
   the name in UTF-8, 1 to 40 characters and at most 160 bytes.
3. A device's first name is its model, for example "Pixel 9 Pro". The
   user can change it in the Sync app.
4. The key opens no record of any data app. Each app's keys come from
   its own label.

### The statements

A statement is a short run of bytes that the account key signs. The
signature is 64 bytes.

| Offset | Size | Content |
|---|---|---|
| 0 | 7 | `53 48 4B 53 59 4E 43`, the ASCII letters `SHKSYNC` |
| 7 | 1 | Version of this layout: `01` |
| 8 | 1 | Type: `01` join, `02` new account key |
| 9 | 16 | The server ID |
| 25 | 4 | The key ID of the recovery key that signs |
| 29 | 8 | When the statement was made |
| 37 | 1 | A, the length of the server's address, 9 to 255 |
| 38 | A | The server's address, ASCII, lower case, for example `https://sync.example.workers.dev` |
| 38 + A | ... | The body |

The body of a **join** statement:

| Size | Content |
|---|---|
| 65 | The device's public key |

The body of a **new account key** statement:

| Size | Content |
|---|---|
| 32 | The new account public key |
| 4 | The key ID of the new recovery key |

1. The server's address is `https://`, the host name and, if it is not
   443, a colon and the port. Nothing after it. It is what the user
   typed into the Sync app, in lower case.
2. A statement names one server by its ID and its address. It is
   worth nothing at another server.
3. A join statement is good for 10 minutes from its time. Its time
   may also be up to 5 minutes ahead of the server's clock, as a
   request's may. A new account key statement has no end.
4. The same letters `SHKSYNC`, the version and a type byte also start
   what a device key signs ([Signed requests](#signed-requests)). The
   type byte keeps the three apart: the account key signs only types
   `01` and `02`, a device key only type `10`.

### How the Sync app gets its statement and its name key

The Sync app never sees the words.

1. It asks a keeper: it opens the keeper's handover screen
   ([ADR 0041](../adr/0041-the-handover-between-apps.md)) in a new
   mode, `SIGN_DEVICE`, of handover format version 2. The request
   carries the server's ID and address and the device's public key.
2. The keeper checks the caller as for every handover, with one
   change: for this mode, and only for it, the caller must be the Sync
   app.
3. The keeper's screen says: "Add this phone to your sync server at
   sync.example.workers.dev?" It names the Sync app and the short name
   of the recovery key. **Allow** opens the system prompt of the
   Recovery guard.
4. Inside the prompt step, `core/crypto` makes the account key, signs
   the join statement with the time of that moment, derives the name
   key, and drops the recovery key.
5. The keeper returns the statement, its signature, the account
   public key and the name key. The Sync app checks the keeper as a
   data app does (ADR 0041, point 11).
6. On a phone with no screen lock no app is a keeper. A data app that
   has its keys then asks for all 24 words on its own screen, takes only
   the words of its own keys, and does steps 4 and 5.
7. The Sync app never asks for, and a keeper never gives it, a
   `record`, `backup` or `file-key` keyset of a data app. A request of
   the Sync app in any other mode is refused.
8. A keeper signs with the account key of its current recovery key.
   If the server answers `0A` and names an older key that the keeper
   also holds, the Sync app asks again, and the keeper signs with
   that one. That happens only between the making of a
   [new recovery key](#a-new-recovery-key) and the moment the server
   takes it.

The exact names of the request and the result are in
[crypto-design.md](../security/crypto-design.md#the-handover-format-version-2).

### Joining

A device joins with three things: its own device key, a join
statement, and a one-time code. The words alone do not add a device.

The code is one of two kinds.

| Kind | Who makes it | How long | Form |
|---|---|---|---|
| Device code | The server, when a device that is in asks for one. That device shows it. | 10 minutes, one use, void after 5 wrong tries. A new one voids the one before. | 8 characters |
| Setup code | The Sync app of the device that wants to join. The user saves it as the secret `SETUP_CODE` of the Worker, in the Cloudflare dashboard. | Until it is used once, or replaced | 26 characters |

Both use the letters `A` to `Z` without `I` and `O`, and the digits
`2` to `9`. A setup code is for the first device of a new server, and
for a user who has no device left. The server ignores spaces and line
breaks around the saved `SETUP_CODE`. A saved `SETUP_CODE` that is not
26 such characters, such as one cut short when it was pasted, takes no
code: a few characters must never be enough to claim an empty server.

The steps, on the device that joins:

1. The user types the server's address. The Sync app asks the server
   for [`info`](#info). It learns the server's ID, and whether an
   account is there.
2. The user picks how to get a code:
   - **From another device.** On a device that is in, the Sync app
     shows a device code. The user types it here.
   - **From the Cloudflare dashboard.** The Sync app makes a setup
     code and shows it. The user saves it as `SETUP_CODE` and comes
     back.
3. The Sync app makes its device key and gets its statement and its
   name key (the section above).
4. It sends [`enrol`](#enrol).
5. The server checks, in this order, and stores nothing before the
   check of the code:
   1. That it is not closed, and that the request's time is within 5
      minutes of its own clock.
   2. The request's own signature, with the device key that the
      statement holds.
   3. The statement: its layout, type `01`, this server's ID, the
      address the request came to, and a time within 10 minutes.
   4. The account key's signature on the statement. On a server with
      no account, the account key is the one the request brings. Else
      it is the stored one, and the statement's key ID must be the
      current key ID.
   5. The device key. If it is a device of this server already, the
      answer is "done" and nothing changes. If it was removed from
      this server, the answer is "removed".
   6. The code. A server with no account takes only a setup code. A
      wrong device code costs one of its tries.
6. The server stores the device. On a server with no account it also
   stores the account public key and the current key ID. The server
   is now in use.
7. A used setup code is remembered by its hash and never taken again.
8. The server keeps that hash in its database, and a database that is
   put back to an earlier time forgets it. So once a device has
   joined with a setup code, the Sync app tells the user to delete
   the secret `SETUP_CODE` in the dashboard.

So on a server that has an account, a code alone does nothing: the
statement is checked first, and only someone with the words can make
one. A statement alone does nothing either.

A server with no account is different. It has no account key yet, so
it takes the one that the request brings, and the setup code alone
decides who claims it. Decided by the owner: this stays so.

1. Someone who has the setup code and the server's address can claim
   the empty server with a key of their own, if they are faster than
   the user.
2. They get an empty server. The user's own `enrol` is then answered
   `0A`, and the Sync app says that the server belongs to another
   recovery key. No data app sends anything, so nothing is exposed
   and nothing is lost.
3. The user then deploys a new server, with a new setup code.

### The list of devices

1. Each device of the account can read the list: for each device its
   ID, its public key, its sealed name, when it was added and the day
   it was last seen, both by the server's clock, and whether it was
   removed.
2. The Sync app opens the names with the name key. A name that does
   not open is shown as "A device with a name this phone cannot read".
3. The list comes from the server, so it can be wrong. A device that
   the server added by itself has no statement and no keys, and can
   read nothing.

### Removing a device

1. Any device of the account can remove another, or itself.
2. The server then refuses the removed key, and says "removed" to it.
   The key can never join again.
3. A removed device keeps all its data. Its Sync app says that this
   device was removed, and stops. To sync again it joins as a new
   device.
4. Removing does not take back the keys the device holds. For that,
   see [A lost device](#a-lost-device).
5. Each Sync app remembers the IDs of the devices it has seen as
   removed. If one of them is ever in again, or the server's account
   revision goes back, it removes them again ([`heads`](#heads),
   points 4 to 6).

## The courier interface

How a data app and the Sync app talk on one phone. The data app hands
out sealed records and streams and takes them in. The Sync app
carries them. This completes
[ADR 0005](../adr/0005-no-network-permission-in-data-apps.md).

### No permission of our own

1. Each data app exports one content provider,
   `<application ID>.courier`: `CourierProvider` of
   `android/core/sync-client`, which that module's manifest declares
   once for every data app that uses it. The Sync app exports one too,
   with the same name pattern, and removes the module's. No permission protects them, and the suite
   defines none: a permission that several apps define breaks every
   update after a rotation of the signing key, and its name is free
   for any app once the app that owned it is gone
   ([ADR 0041](../adr/0041-the-handover-between-apps.md), points 6 to
   8).
2. So any app may call. The provider's own check is the only gate. It
   runs first, before the provider reads anything else from the call.
   A caller that fails gets no answer.
3. A data app's provider takes a caller only if:
   - Android's name of the calling package is `app.shkriuss.sync`, or
     `app.shkriuss.sync.preview` exactly when the data app is a
     preview, and that package belongs to the calling user ID;
   - its signing information has exactly one signer, and that
     certificate's bytes are the same as the data app's own current
     certificate. The lineage is not compared.
4. The Sync app checks each data app in the same way before it calls
   it, and takes only an app whose name holds data keys. Its own
   provider takes only such an app as a caller.
5. The Sync app finds the data apps as they find keepers: it lists the
   apps with the handover action, keeps those that pass the check, and
   asks each one's courier for `status`. A data app names the Sync
   app's two courier authorities in its `<queries>`.
6. The Sync app takes a data app's name only from Android's package
   name, never from an answer.

### What a data app answers

All calls are `call` on the provider. Version 1 has these.

| Call | The Sync app gives | The data app gives back |
|---|---|---|
| `status` | Nothing | Where the app stands. See below. |
| `compare` | Nothing | Nothing. The app starts a [comparison of everything](#comparing-everything). |
| `export` | Whether it wants ordinary changes or the records of a comparison, and the most records and the most bytes it can carry | One [batch](#a-batch), as a file descriptor, or "nothing to send" |
| `exported` | The batch's token and the server's answer | Nothing |
| `import` | One [page](#a-page) from the server, as a file descriptor | How many records it took, and its new cursor |
| `streams` | Nothing | The streams it wants sent, fetched and deleted, as a file descriptor |
| `readStream` | A file ID | A descriptor to read the stored stream |
| `streamSent` | A file ID, the stream's hash, and how it went: sent, or "the stream on this phone does not fit its hash" | Nothing |
| `writeStream` | A file ID and how many bytes are there | A descriptor to write the rest |
| `finishStream` | A file ID | Stored, or wrong, or not wanted |
| `streamDeleted` | A file ID | Nothing |

1. Batches, pages and streams always pass as file descriptors. What a
   call carries itself stays far under the 1 MB that Android allows.
2. Every call names the version it speaks. A data app that does not
   know the version answers `UPDATE`, and both apps say "Update both
   apps."
3. Every call also carries the server ID, the epoch, the device ID and
   the server's current key ID, as the Sync app last learned them. A
   data app that has stored another server ID, epoch or device ID
   starts a comparison of everything ([The cursor](#the-cursor)).
4. The Sync app runs one thing at a time for each data app. A data
   app gives out one batch at a time: a new `export` voids the token
   of the batch before.
5. A call starts the data app's process if it is not running. No part
   of the data app shows on the screen. Android may hold an app
   stopped until the user opens it: an app that the user force-stopped
   in Android's settings, or one that was never opened. A call to
   such an app may get no answer. The Sync app then leaves that app
   for this run and goes on with the others. If the app's last
   `status` said that sync is on in it, the Sync app says, with the
   app's name: "Open Water once, so that it can sync again." Nothing
   is lost: the app's changes wait in the app, and what the server
   has for it waits on the server.
6. All of it works while the data app is locked and while the phone
   is locked, after the first unlock since the phone started: the
   `record` keyset is under the Background key
   ([crypto-design.md](../security/crypto-design.md#what-works-while-an-app-is-locked)).
7. A data app trusts nothing the Sync app gives it. A page is checked
   as if the server had handed it over itself, because it has.
8. The layouts of what `status` and `streams` give are below, and the
   names of the calls' arguments under [Names of the calls](#names-of-the-calls).
   The server sees none of them.

`status` answers with:

- the version of the courier interface, and the app's data version;
- whether sync is on in this app, and whether the app can sync now.
  It cannot while it has no `record` keyset;
- the epoch, the cursor and Known;
- the key ID of the app's current key;
- whether a [comparison of everything](#comparing-everything) is
  running;
- whether it has ordinary changes to send, records of a comparison to
  send, and streams to move;
- how many records it skipped, by reason
  ([Records that are skipped](#records-that-are-skipped)), and
  whether it has stopped sending.

### What `status` gives

115 bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 7 | `SHKSYNC` |
| 7 | 1 | Version: `01` |
| 8 | 1 | Type: `21`, a status |
| 9 | 1 | The version of the courier interface: `01` |
| 10 | 4 | The app's data version |
| 14 | 1 | `01` if sync is on in this app, else `00` |
| 15 | 1 | `01` if the app can sync now, else `00`: it has no `record` keyset it can use now |
| 16 | 16 | The epoch the cursor belongs to, or zeros before the first call |
| 32 | 8 | The cursor |
| 40 | 8 | Known |
| 48 | 1 | `01` if a key ID follows, else `00` and four zeros |
| 49 | 4 | P, the key ID of the app's current key |
| 53 | 1 | The comparison of everything: `00` none, `01` fetching, `02` sending |
| 54 | 1 | `01` if it has ordinary changes to send, also while each of them is held back ([Sending](#sending), point 4) |
| 55 | 1 | `01` if it has records of a comparison to send |
| 56 | 1 | `01` if it has streams to move |
| 57 | 1 | `01` if it needs one more fetch before it follows a [new recovery key](#a-new-recovery-key) |
| 58 | 1 | Why it sends nothing: `00` nothing stops it, `01` a newer record came ("Update Water"), `02` the server names a key it does not hold ("Enter the new recovery key"), `03` its new key waits for the server, `04` the server names an older key |
| 59 | 8 | Records skipped as "another recovery key" |
| 67 | 8 | Records skipped as "damaged" |
| 75 | 8 | Records skipped as "newer" |
| 83 | 8 | Records skipped as "not valid" |
| 91 | 8 | Records not sent because they would be too large |
| 99 | 8 | Records the server refused as not a sealed record (`03`) |
| 107 | 8 | Fetched streams that did not fit their length or hash |

### What `streams` gives

The first nine bytes, then one entry of 73 bytes for each stream, to
the end.

| Offset | Size | Content |
|---|---|---|
| 0 | 7 | `SHKSYNC` |
| 7 | 1 | Version: `01` |
| 8 | 1 | Type: `22`, a list of streams |

Each entry:

| Size | Content |
|---|---|
| 1 | `01` send, `02` fetch, `03` delete |
| 16 | The file ID |
| 32 | The stream's SHA-256. Zeros for `03`. |
| 8 | The stream's length. 0 for `03`. |
| 8 | For `02`, how many bytes of a fetch are here. Else 0. |
| 8 | For `03`, the number under which this phone's batch stored the file's deleted record. Else 0. |

A list names at most 200,000 streams, the most that the Sync app
reads. The rest are listed once those are done.

### A batch

What `export` gives. The Sync app sends it to the server as it is,
without the first 17 bytes.

| Offset | Size | Content |
|---|---|---|
| 0 | 7 | `SHKSYNC` |
| 7 | 1 | Version: `01` |
| 8 | 1 | Type: `20`, a batch |
| 9 | 8 | The token. It means something only to the data app. |
| 17 | 16 | The epoch the cursor belongs to |
| 33 | 8 | The cursor the batch was made at |
| 41 | 8 | Known |
| 49 | 1 | `01` if the batch holds records of a comparison of everything, else `00` |
| 50 | 4 | How many records follow, 1 to 100 |
| 54 | ... | The records |

Each record:

| Size | Content |
|---|---|
| 16 | The record ID |
| 4 | L, the length of the blob, 50 to 524,288 |
| L | The sealed record |

1. The data app reads the cursor, Known and the records in one
   transaction. So the cursor is never newer than the records.
2. The blobs of one batch are together at most the byte limit that
   the Sync app gave. One record alone is always allowed, up to
   524,288 bytes.
3. A record is in a batch at most once.

### A page

What the server answers to a fetch, and what `import` takes, byte for
byte: [Fetch](#fetch) has the layout. The data app takes a page only
if all of this holds:

1. its epoch is the app's own, and its Since is the app's cursor;
2. Through is not below Since;
3. the numbers of its records go up, and each is above Since and not
   above Through;
4. its blobs are together at most 524,288 bytes, the largest byte limit
   that `info` may name, or it holds one record alone;
5. Through is the number of its last record, or Since when it holds
   none. A cut page ends at its last record, and an uncut one at the
   head, which is the number of the last record stored. A page that
   moved past records it does not hold would make the app skip them.

Any other page is dropped, and nothing is written. The Sync app checks
the same before it hands a page on.

### What the Sync app answers

| Call | A data app gives | The Sync app gives back |
|---|---|---|
| `poke` | Nothing | Nothing. The Sync app asks Android for a run soon. |
| `state` | Nothing | Whether this device has joined a server, when a run for this app last ended well, and what stops sync now, if anything |

A data app pokes after a write that leaves something to send, and
when sync is turned on in it. A poke starts no network call by
itself. A poke that is lost loses nothing
([When the Sync app runs](#when-the-sync-app-runs), point 2).

A Sync app that the user force-stopped does not run until the user
opens it ([When the Sync app runs](#when-the-sync-app-runs), point
6). A data app whose call gets no answer says that the Sync app is
not running, and offers to open it.

### What `state` gives

29 bytes:

| Offset | Size | Content |
|---|---|---|
| 0 | 7 | `SHKSYNC` |
| 7 | 1 | Version: `01` |
| 8 | 1 | Type: `23`, a state |
| 9 | 1 | The version of the courier interface: `01` |
| 10 | 1 | `01` if this device has joined a server, else `00` |
| 11 | 8 | When a run last ended well for the app that asks, or 0 for never |
| 19 | 1 | What stops sync now: `00` nothing, `01` not joined (also closed, removed, or Sync lost its keys), `02` update the Sync app, `03` update the server, `04` the clock, `05` a fault, `06` the day's limit, `07` the server is full, `08` the server cannot be reached |
| 20 | 8 | For `06` the end of the wait, 00:00 UTC. For `04` the server's clock minus the phone's, in milliseconds. Else 0. |
| 28 | 1 | `01` if this app's files wait for a network that is not metered: **Files on mobile data** is off and the phone's network is metered now. Else `00`. |

1. Byte 10 is `00` exactly when byte 19 is `01`.
2. A put-back server, a wait of a comparison for the day and a run that
   goes are not in it: each app's own row shows its comparison.
3. Each data app's specification words what it shows for each value.

### Names of the calls

A call is `ContentResolver.call` on the provider
`<application ID>.courier`, with the call's name as its method. Its
arguments are the extras, and its answer is a `Bundle`. Every name of
an argument starts with `app.shkriuss.courier.`; the table leaves that
out. The code that both sides use is `Courier` in
`android/core/sync-client`.

Every call carries:

| Name | Type | What |
|---|---|---|
| `VERSION` | Int | The version of the courier interface the caller speaks: 1 |

Every call of the Sync app also carries what it last learned:

| Name | Type | What |
|---|---|---|
| `SERVER_ID` | 16 bytes | The server ID |
| `EPOCH` | 16 bytes | The epoch |
| `DEVICE_ID` | 16 bytes | The device ID |
| `KEY_ID` | Int | The server's current key ID, its four bytes as one big-endian number |

The calls of a data app:

| Call | Its arguments | Its answer |
|---|---|---|
| `status` | None | `BYTES`: the 115 bytes of [`status`](#what-status-gives) |
| `compare` | None | Empty |
| `export` | `COMPARISON` (Boolean), `MOST_RECORDS` (Int, 1 to 100), `MOST_BYTES` (Int, 50 to 524,288: the byte limit of `info`, halved after each lack of CPU time) | `RESULT` `BATCH` and `DESCRIPTOR`, the read end of a pipe that gives the [batch](#a-batch); or `RESULT` `NOTHING` |
| `exported` | `TOKEN` (Long, the batch's bytes 9 to 16), `ANSWER` (bytes, the server's whole answer to the batch) | `RESULT`: `TAKEN` or `IGNORED` |
| `import` | `PAGE`: the read end of a pipe that gives the [page](#a-page) as the server answered it | `RESULT` `TAKEN`, with `RECORDS` (Int, how many it took) and `CURSOR` (Long, its cursor now); or `RESULT` `DROPPED` |
| `streams` | None | `DESCRIPTOR`: the read end of a pipe that gives the [list](#what-streams-gives) |
| `readStream` | `FILE_ID` (16 bytes) | `DESCRIPTOR`: the read end that gives the stored stream; none when the app has no stream for it, or cannot open it now |
| `streamSent` | `FILE_ID`, `HASH` (32 bytes, as `streams` named it), `FITS` (Boolean: true when every chunk is on the server, false when the stream did not fit its hash) | Empty |
| `writeStream` | `FILE_ID`, `BYTES_HERE` (Long, as `streams` listed it) | `DESCRIPTOR`: the write end that takes the rest of the stream; none when the app does not want it |
| `finishStream` | `FILE_ID` | `RESULT`: `STORED`, `WRONG` or `NOT_WANTED` |
| `streamDeleted` | `FILE_ID` | Empty |

The calls of the Sync app:

| Call | Its arguments | Its answer |
|---|---|---|
| `poke` | None | Empty |
| `state` | None | `BYTES`: the 29 bytes of [`state`](#what-state-gives) |

1. A call refused as a whole answers only `REFUSAL`: `UPDATE` for
   another version, and for a data app `OFF` when sync is off in it and
   `NOT_NOW` when its `record` keyset cannot be used now. Nothing was
   written.
2. A caller that fails the check gets no answer at all, and nor does a
   call of another name.
3. An answer that breaks its layout counts as no answer. The other side
   writes nothing for it.
4. The batch, the page and the list pass through pipes, so a call
   itself stays small. The side that gives a pipe end closes its own
   copy once the call has answered. The side that takes one closes it
   once it has read or written what it needs.
5. The Sync app calls `<application ID>.courier` only when that
   application declares it: an authority is free for any app to declare
   while the data app that should hold it has none. Android installs no
   second app with an authority that one already has.

### Turning sync on in a data app

1. Each data app has **Sync** in its settings. It is off at first.
2. Turning it on needs the app's keys from the recovery key. An app
   with no keys asks for them first.
3. If the Sync app is not installed, or has not joined a server, the
   data app says so and offers to open it.
4. On and off are state of this phone. They are not a record, not in
   a backup and not synced
   ([ADR 0036](../adr/0036-app-settings-as-records.md), point 3).
5. Turning it off stops this app on this device. What is on the
   server and on other devices stays.

### During a rotation of the signing key

The exact current certificate is compared. So an app on the new key
and an app on the old key refuse each other until both are updated
([ADR 0037](../adr/0037-signing-key-rotation.md)). Sync for that data
app waits. The Sync app names the app to update. Nothing is lost: the
changes wait in the data app.

### Preview builds

1. Previews of one run talk to each other, as in the handover: the
   workflow signs them with one key. A preview never talks to a real
   app.
2. A preview of the Sync app joins whatever server the tester types.
   Testers use a server and words made for testing
   ([test-a-pull-request.md](../development/test-a-pull-request.md#safety)).

## The sealed record

One encoding serves a backup and sync. The plaintext of a sealed
record is the record entry of a backup, with five bytes before it and
a stream part after it.

| Size | Content |
|---|---|
| 1 | Version of this layout: `01` |
| 4 | The data version of the app that sealed it, 1 to 2,147,483,647 |
| 39 + T + N, or 8 more | The Record entry of [backup-format.md](backup-format.md#record), from its tag `02` to the end of its content |
| 1 | `00`: the record has no stream. `01`: it has one. |
| 8 | The length of the stream. Only there after `01`. |
| 32 | The SHA-256 of the stream. Only there after `01`. |

1. The data app seals it with `RecordSealer.seal`, under the record's
   ID. The blob is
   [kind 1](../security/crypto-design.md#kind-1-sealed-record): 50
   bytes longer than the plaintext.
2. The record ID is inside the entry and next to the blob. A reader
   opens the blob with the ID that came next to it, and then checks
   that the ID inside is the same.
3. The change number is never in it.
4. A record of a file has `01`, with the length and the hash of the
   file's stored stream as it is on the phone
   ([Files](#files)). A wiped record of a file has `00`.
5. A sealed record is at most 524,288 bytes. Notes' largest is about
   401,000. A record that would be larger is not sent. The app counts
   it and says so in `status`. An app whose records can be larger
   says in its specification what it does about that, before it
   syncs.

Next to the blob, in the clear, travel only: the app's name, the
record ID, and the number the server gave. Not the type, not the
times, not whether the record is deleted.

### What a reader checks

In this order. Each "skipped" is one of
[Records that are skipped](#records-that-are-skipped).

1. The app's `record` keyset can be used now. If not, `import` fails
   as a whole: nothing is written, the cursor stays, and the Sync app
   tries again later.
2. The blob names, in its bytes 6 to 9, the key ID the app syncs
   with. Another key ID: skipped, "another recovery key".
   [A new recovery key](#a-new-recovery-key) has the one exception,
   its last fetch.
3. The blob opens with the app's `record` keyset and the record ID.
   If Tink refuses it: skipped, "damaged". A blob whose own header
   names a newer version is "damaged" too: that byte is read before
   anything is checked, so a server can change it.
4. The version byte is `01`. A higher one: skipped, "newer".
5. The data version is not above the app's own. A higher one:
   skipped, "newer".
6. The entry is whole, with nothing left over after the stream part.
   The ID inside is the ID outside. The type is one the app has in
   that data version. The three times are ones a record can hold. The
   content passes every check the app makes on a record of a backup
   of that data version. A stream part is there exactly when the
   record is a file's that is not wiped, and its length is the one
   the record's own size gives. Anything else: skipped, "not valid".
   A text that a restore would clean first, such as a title with a
   space at its start, is not valid here
   ([ADR 0061](../adr/0061-texts-that-sqlite-stored-in-another-form.md),
   point 5).
7. A record of a lower data version is read by the app's reader for
   that version, as in a restore. The app then holds it as it holds
   every record of its own version.

## The server interface

Version 1. Every path starts with `/v1/`.

### The connection

Decided by the owner.

1. HTTPS only. The Sync app's manifest forbids cleartext traffic.
2. The Sync app trusts only the certificate authorities built into
   Android. It trusts none that a user added. Its network security
   configuration says so.
3. No pin. The server's certificate comes from Cloudflare and changes
   every few months, and a user's own domain has another one. A pin
   would stop sync for everyone when an authority changes. A false
   certificate gives an attacker only what the server has, and this
   page trusts the server with nothing.
4. The Sync app follows no redirect. It talks only to the address the
   user typed: `https://`, a host name and, if needed, a port.
5. Certificate transparency is checked where Android checks it.
6. The Sync app uses Android's own HTTP client. It adds no HTTP
   library. It sends one fixed `User-Agent`, the same on every phone,
   so that a request does not name the phone's model.
7. A request body and an answer body are bytes, with the layouts of
   this page. Nothing is JSON.

### Signed requests

Every request but `info` is signed with the device key. Three headers
carry it:

| Header | Value |
|---|---|
| `shk-device` | The device ID, 32 hex digits |
| `shk-time` | The device's clock, as a decimal number |
| `shk-signature` | The signature, 128 hex digits |

The bytes that are signed:

| Offset | Size | Content |
|---|---|---|
| 0 | 7 | `SHKSYNC` |
| 7 | 1 | Version: `01` |
| 8 | 1 | Type: `10`, a request |
| 9 | 16 | The server ID |
| 25 | 16 | The device ID |
| 41 | 8 | The time of `shk-time` |
| 49 | 1 | The method: `01` GET, `02` POST |
| 50 | 2 | P, the length of the path and the query |
| 52 | P | The path and the query, exactly as sent, ASCII |
| 52 + P | 32 | The SHA-256 of the signed part of the body |

1. The signed part of the body is the whole body. The one exception
   is [`files/send`](#filessend), where it ends before the chunks.
   With no body it is the SHA-256 of nothing. A GET has no body: one
   with a body is answered `04`.
2. The server checks, in this order: that it is not closed; that the
   device is one of its own and not removed; that the time is within
   5 minutes of its own clock; and the signature. For the signature
   it puts the bytes above together itself, with the hash that it
   computes from the signed part of the body. No hash is sent.
3. A request that is caught and sent again within those 5 minutes
   does no harm, but for the two exceptions of rule 7.
4. The Worker never hashes a file chunk. The chunk's hash is in the
   signed part, and R2 checks it when it stores the chunk.

### Answers

Every answer of the Worker has HTTP status 200 and a body that starts
with one answer byte.

| Byte | Meaning | Then | What the device does |
|---|---|---|---|
| `00` | Done | What the call says | Goes on |
| `01` | The server does not speak this version | The lowest and the highest version it speaks, 1 byte each | Says "Update the Sync app", or "Update your server", and makes no more requests until one of them changed |
| `02` | Not a device of this server | Nothing | Says so, and makes no more requests. The user joins again. |
| `03` | This device was removed | Nothing | Says so, deletes its device key, and makes no more requests. The user can join again as a new device. |
| `04` | The request does not check: its signature or its layout | Nothing | Tries once more. Then says that sync has a fault, and waits. |
| `05` | The clock | The server's clock, 8 bytes | Says "This phone's clock is off by …", and waits |
| `06` | Closed: this server was closed for all devices | Nothing | Says so, and makes no more requests to this server. No data on the phone changes. |
| `07` | The day's writes are used | `01`: only for a comparison of everything. `02`: for all. | Waits until 00:00 UTC. After `01` it still sends ordinary batches. |
| `08` | The server is full | Nothing | Says so. Sending waits. Fetching goes on while the server can still answer it. |
| `09` | The code is wrong, used or too old | Nothing | Asks for a code again |
| `0A` | The statement is not of this account | The current key ID, 4 bytes | Says which recovery key the server belongs to |
| `0B` | Another epoch | The epoch, 16 bytes | Drops what it was doing. Every app starts a [comparison of everything](#comparing-everything). |
| `0C` | Too much in one request | Nothing | Reads `info` again and asks for less |

1. A path that does not start with `/v1/` is answered `01`. A call or
   a method under `/v1/` that this page does not name is answered
   `04`, or `06` on a closed server.
2. The server answers `07 02` also when D1's row reads of the day are
   used. Then too the device waits until 00:00 UTC.

An answer with another status, or without a known answer byte, did
not come from the Worker. Cloudflare sends such answers when the
day's requests are used, when a request ran out of CPU time, and when
something is down.

1. The day's requests are used: the Sync app waits until 00:00 UTC.
2. Out of CPU time: the Sync app halves what it puts into one request
   or asks for in one page, down to one record, and tries again. It
   grows again after a day. A request for one app that cannot get
   smaller and still fails, also after a `0C`, holds one item. The Sync
   app then leaves out only that app for this run, says so at the app,
   and goes on with the others. If the item is a file or a part of one,
   it sends the app's records first.
3. Anything else: the next periodic run tries again. After three
   failed runs in a row, the Sync app tries only every 4 hours, until
   any request to the server passes, also one outside a run, such as a
   read of the list of devices. The user can always ask for a run.

The Sync app takes HTTP status 429, Cloudflare's answer for the day's
requests of the free plan, as the first, and 503, its answer for a
Worker that ran out of CPU time, as the second. That is checked on the
first deployed server ([Assumptions](#assumptions)).

### `info`

`GET /v1/info`. Not signed. Anyone who knows the address can ask.

| Size | Content |
|---|---|
| 1 | `00` |
| 1 | The lowest version of this interface the server speaks |
| 1 | The highest |
| 16 | The server ID |
| 8 | The server's clock |
| 1 | `00`: no account yet. `01`: in use. `02`: closed. |
| 4 | The most records in one batch or page, 1 to 100 |
| 4 | The most bytes of blobs in one batch or page, 65,536 to 524,288 |
| 4 | The most chunks, streams or files that one file request may name, 1 to 256 |

A device obeys the last three inside these bounds, and treats a value
outside them as the nearest bound.

The last limit holds for all four file calls
([`files/send`](#filessend) and the three after it). A request that
names more is answered `0C`.

The byte limit only says how many records go together. One record
alone always fits, in a batch and in a page, whatever this limit
says, up to the 524,288 bytes of the format. So a record that the
server once stored can always be fetched, and a record that an app
may seal can always be sent.

### `enrol`

`POST /v1/enrol`. Signed with the device key that the statement
holds.

| Size | Content |
|---|---|
| 1 | The kind of code: `01` device code, `02` setup code |
| 1 | C, the length of the code |
| C | The code, ASCII |
| 2 | S, the length of the statement |
| S | The join statement |
| 64 | The account key's signature of the statement |
| 32 | The account public key |
| 2 | N, the length of the sealed name, 52 to 211 |
| N | The device's sealed name |

The answer is `00` and the epoch, or `03`, `04`, `05`, `06`, `09` or
`0A`. What the server checks, and in which order, is under
[Joining](#joining). A device that is in already gets `00` again,
whatever its code: so an answer that was lost costs no second code.

### `enrol-code`

`POST /v1/enrol-code`, with no body. The answer is `00`, the 8
characters of a new device code, and the time it ends, 8 bytes. The
server keeps the hash of the code, its end, and how many wrong tries
are left.

### `devices`

`GET /v1/devices`. The answer is `00`, a count of 2 bytes, and for
each device:

| Size | Content |
|---|---|
| 16 | The device ID |
| 65 | Its public key |
| 1 | `01`: in. `02`: removed. |
| 8 | When it was added, by the server's clock |
| 8 | The day it was last seen, as the first millisecond of that day, UTC |
| 2 | N |
| N | Its sealed name |

`POST /v1/devices/remove`, with a device ID of 16 bytes, removes that
device. `POST /v1/devices/name`, with N (2 bytes, 52 to 211) and a
sealed name, gives the calling device a new name. Both answer `00`
and the account revision after the change (8 bytes), so that the
device that made the change knows it ([`heads`](#heads), point 4).
Removing a device that is removed already, or that the server does
not know, changes nothing: the answer is `00` and the revision as it
is.

### `heads`

`GET /v1/heads`. The check a device makes when it has nothing to
send.

| Size | Content |
|---|---|
| 1 | `00` |
| 16 | The epoch |
| 4 | The current key ID |
| 8 | The account revision |
| 1 | How many apps follow |
| ... | For each app: A (1 byte), the app's name (A bytes), its head (8 bytes), and the highest number the server told this device for it (8 bytes) |

1. The Sync app remembers each app's cursor and Known from the app's
   last `status` in a run that served it. So it need not wake a data
   app whose head is still that cursor, whose server told this device
   no less than that Known, and that has nothing to do
   ([When the Sync app runs](#when-the-sync-app-runs), point 2).
2. It also compares, for each app, the number the server says it told
   this device with the app's Known. If the server's number is lower,
   the server lost something, even when the head is the app's cursor
   again. The Sync app then fetches for that app, and the fetch makes
   the server start a new epoch ([The epoch](#the-epoch)).
3. An app that the answer does not name has the head 0, and the
   server told this device 0 for it. So an app that the server no
   longer knows is found in the same way.
4. The account revision is a number that goes up by one, in the same
   step, whenever a device joins, is renamed or removed, a setup code
   is used, or the account key changes. Each Sync app remembers the
   last one it saw, here or in the answer to a change it made itself
   ([`devices`](#devices)).
5. The Sync app reads the list of devices whenever the revision is
   not the one it last saw, and at least once a day. The server was
   put back to an earlier time if the revision is lower than the last
   one, or if a device that this Sync app knows was removed is in
   again. The Sync app then removes again every device it knows was
   removed ([Removing a device](#removing-a-device)), and tells the
   user: "The server was put back to an earlier time. Check the list
   of devices."
6. The revision alone is not enough. A server that was put back can
   count up again to the number a device last saw. So the list is
   also read once a day, and a removed device that is in again is
   found by its ID.

### Fetch

`GET /v1/changes?app=<name>&since=<number>&known=<number>&epoch=<32 hex digits>&most=<1 to 100>`.
The numbers are decimal. The answer is a page:

| Size | Content |
|---|---|
| 1 | `00` |
| 16 | The epoch |
| 8 | Since: the number the request gave |
| 8 | Through |
| 1 | `01` if more records wait above Through, else `00` |
| 4 | How many records follow, 0 to 100 |
| ... | The records |

Each record:

| Size | Content |
|---|---|
| 16 | The record ID |
| 8 | Its number |
| 4 | L |
| L | The sealed record |

1. The page holds the app's records whose number is above Since,
   lowest number first, until it holds `most` records or a limit of
   `info` is reached. When a record waits, the page holds at least
   one, also when that record alone is over the byte limit of `info`.
2. Through is the number of the last record of a page that was cut.
   Else it is the app's head.
3. The server reads the records and the head in one step, so no
   record can get a number at or below Through after the page was
   read.
4. If the request's epoch is not the server's, the answer is `0B`
   with the server's epoch. No new epoch is made.
5. If Known is above what the server told this device for this app,
   the server has lost something. It makes a new epoch and answers
   `0B` ([The epoch](#the-epoch)).
6. The server remembers Through as the highest number it told this
   device for this app, if it is higher than before.

### Send

`POST /v1/changes?app=<name>`. The body is a [batch](#a-batch) from
its epoch on:

| Size | Content |
|---|---|
| 16 | The epoch the batch was made under |
| 8 | The cursor the batch was made at |
| 8 | Known |
| 1 | `01` for records of a comparison of everything, else `00` |
| 4 | How many records follow, 1 to 100 |
| ... | The records: ID (16), L (4), the sealed record (L) |

The answer:

| Size | Content |
|---|---|
| 1 | `00` |
| 16 | The epoch |
| 8 | The app's head before this batch |
| 8 | The app's head after it |
| 4 | How many results follow: one for each record, in order |
| ... | For each record: one result byte, and after `00` or `04` its new number (8 bytes) |

| Result | Meaning |
|---|---|
| `00` | Stored, under the number that follows |
| `01` | Not stored: the server's copy changed after the batch's cursor |
| `02` | Not stored: the blob names another key ID than the current one |
| `03` | Not stored: not a sealed record of 50 to 524,288 bytes |
| `04` | Stored, under the number that follows. The chunks of this record's file were deleted before: the stream must be sent again. |
| `05` | Not stored, for now: the chunks of this record's file are being deleted. The record goes again at a later run. |

1. If the batch's epoch is not the server's, the answer is `0B` with
   the server's epoch, and no new epoch is made. If Known is above
   what the server told this device for this app, the server makes a
   new epoch and answers `0B`, as for a fetch.
2. The server does all of a batch in one step. It stores a record
   only if it has no copy of it, or its copy's number is at or below
   the batch's cursor.
3. A stored record replaces the server's copy and gets a number above
   the app's head. Numbers go up in the order of the batch. They need
   not follow each other without a gap.
4. The server looks at a blob only this far: its length, its first
   six bytes `53 48 4B 01 01 01`, and its key ID in bytes 6 to 9.
5. A batch of a comparison of everything that would pass 70,000 row
   writes of the day, as the server counts them
   ([The free plan](#the-free-plan), point 4), is answered `07` with
   `01`. A batch that is over a limit of `info` is answered `0C`, but
   never a batch of one record.
6. The server remembers the head after the batch as the highest
   number it told this device for this app.
7. A record that would be stored over one marked "its chunks are
   being deleted" is not stored, and gets the result `05`. A record
   that is stored over one marked "its chunks were deleted" gets the
   result `04`, and the mark is taken off. A mark "its chunks are
   being deleted" that is more than 10 minutes old counts here as
   "its chunks were deleted"
   ([`files/delete`](#fileshave-filesfetch-filesdelete)).
8. A batch that holds the same record twice is done in its order. If
   the first is stored, the second finds a copy whose number is above
   the batch's cursor, and gets `01`.

### `files/send`

`POST /v1/files/send?app=<name>`.

| Size | Content |
|---|---|
| 2 | How many chunks follow, 1 to 256 |
| 88 each | For each chunk: the file ID (16), the stream's SHA-256 (32), the chunk's number (4), its length (4), its SHA-256 (32) |
| ... | The bytes of the chunks, in the same order |

1. The signed part of the body ends before the bytes of the chunks.
2. The chunks of one request are at most 4,194,304 bytes together.
3. The server stores each chunk as one object in R2, and R2 checks
   the chunk's SHA-256. The object's name is the app's name, the file
   ID as 32 hex digits, the stream's hash as 64 hex digits and the
   chunk's number in decimal, with `/` between them.
4. The answer is `00` and one byte for each chunk: `00` stored, `01`
   the hash did not fit. Storing the same chunk again changes
   nothing.

### `files/have`, `files/fetch`, `files/delete`

`POST /v1/files/have?app=<name>`: a count of 2 bytes, 1 to 256, and
for each stream its file ID (16) and its hash (32). The answer is
`00` and, for each stream, 4 bytes: how many of its chunks the server
has, counted from chunk 0 without a gap. Counting costs one call to R2
for each chunk the server has, and one more. One request may make at
most 1,000 calls to Cloudflare's own services, so the server stops at
900 calls to R2 and answers `0C`. The limit that `info` names keeps the
files of today's apps below that
([ADR 0043](../adr/0043-backend-tools-tests-and-deploy.md), point 8).

`POST /v1/files/fetch?app=<name>`: a count of 2 bytes, 1 to 256, and
for each chunk its file ID (16), the stream's hash (32) and the
chunk's number (4). The answer is `00`, then for each chunk one byte,
`00` here or `01` not here, and after `00` its length (4). Then come
the bytes of the chunks that are here, in order. A device asks for at
most 4,194,304 bytes at once. It knows each length before it asks. A
request for more is answered `0C`.

`POST /v1/files/delete?app=<name>`: a count of 2 bytes, 1 to 256, and
for each file its ID (16) and the number under which the device's
batch stored the file's deleted record (8). The answer is `00` and
one byte for each file: `00` deleted, `01` not deleted, `02` not now.

1. The server deletes a file's chunks only if its copy of the record
   with that ID still has that number. If the record changed since,
   another device stored a newer version. Nothing is deleted, and
   the answer is `01`.
2. A record can carry a mark. The mark is "its chunks are being
   deleted", with the time it was set by the server's clock, or "its
   chunks were deleted".
3. In the same step as the check of point 1, and before it deletes
   any chunk, the server sets the mark "its chunks are being
   deleted". Then it deletes the chunks. Then, in one step, it
   changes the mark to "its chunks were deleted", but only if the
   record still has that number and the mark is the one this request
   set. The answer is `00`.
4. While a record is marked "its chunks are being deleted", and the
   mark is at most 10 minutes old, no record is stored over it: Send
   gives the result `05` ([Send](#send)). So no device is told to
   send a stream again while chunks of it may still go.
5. A record that is stored over one marked "its chunks were deleted"
   gets the result `04`, so that the device that sent it sends the
   stream again. No deletion runs then. So `files/have` tells that
   device truly which chunks are there, and it sends the others.
6. A request deletes no chunk later than 5 minutes after it set its
   mark. If it has not ended by then, it stops and answers `02`. So
   a mark "its chunks are being deleted" that is more than 10 minutes
   old is of a request that has ended, whatever became of it. Send
   counts such a mark as "its chunks were deleted". So a request that
   was cut off cannot keep a file from coming back.
7. Asking again, for a record that still has that number:
   - marked "its chunks were deleted": the answer is `00`, and the
     server deletes nothing again. A device may have sent the chunks
     again since, ahead of its record;
   - marked "its chunks are being deleted", and the mark is at most
     10 minutes old: the answer is `02`, and nothing changes;
   - marked "its chunks are being deleted", and the mark is older:
     the server sets the mark again, with the time now, in the same
     step as these checks, and goes on as in point 3. So a deletion
     that was cut off is finished.

### `account-key`

`POST /v1/account-key`: S (2 bytes), a new account key statement, and
the signature of the account key the server has now (64 bytes).

1. The server checks the statement: its layout, type `02`, its own ID
   and address, the signing key ID, which must be the current one,
   and the signature.
2. It then stores the new account public key and the new key ID as
   the current ones. The devices stay as they are.
3. The answer is `00`. It is also `00` when the statement's new key
   is the current one already. A statement signed by a key that is
   not the current one gets `0A`.

### `account/delete`

`POST /v1/account/delete`, with the server ID (16 bytes) as its body.

1. In one step the server marks itself closed and deletes its
   devices, its codes and the account public key. The answer is `00`.
2. From then on it answers `06` to every request but `info`, without
   checking who asks.
3. It does not delete the records and the chunks one by one. On the
   free plan that would take days of row writes. They go when the
   user deletes the database and the bucket in the Cloudflare
   dashboard
   ([Closing the server](#closing-the-server-and-deleting-everything)).
4. A closed server stays closed. To sync again the user deploys a new
   one.

### What the server stores

| Where | What | Written |
|---|---|---|
| D1, one row | The server ID, the epoch, the state, the account public key, the current key ID, the account revision, the version of its tables | When it is first run, on a new epoch, on closing, and whenever a device joins, is renamed or removed, a setup code is used or the account key changes |
| D1, a row for each device | Its ID, public key, sealed name, state, when added, last day seen | On join, rename, remove, and once on each day the device calls |
| D1, a row for each app | The app's head | With every stored batch |
| D1, a row for each device and app | The highest number the server told it | With every page and every stored batch that moves it |
| D1, a row for each record | The app, the record ID, its number, the blob, and the mark of [`files/delete`](#fileshave-filesfetch-filesdelete) with its time. An index on app and number. | With every stored record: two row writes. Two more when a file's chunks are deleted. |
| D1, a few rows | The device code's hash, the hashes of used setup codes, the row writes of the day | When a code is made or used, with every stored batch |
| R2 | One object for each chunk | When a chunk is sent |

1. The server keeps one blob for each record: the last one stored.
   It keeps no older version.
2. No table has a hidden row ID, and only the records have an index.
   So a stored record costs two row writes, and every other write on
   this page costs one. A test asserts the row writes of each call.
3. D1's read copies in other regions stay off. A copy that lags would
   show a head below a device's cursor.
4. The server logs nothing about a request: no ID, no name, no
   address.

## Numbers, cursors and the epoch

### Numbers

1. The server gives every stored record the next number of its app.
   Numbers only go up. A record that is stored again gets a new, higher
   number and moves to the end of the order.
2. A number says in which order the server stored things. It says
   nothing about which version is newer. Only `updatedAt` inside the
   sealed record does.
3. A device never trusts a number. A wrong number can make a device
   fetch too much or too little, which is what a server that holds
   records back does anyway
   ([Attacks considered](#attacks-considered)).

### The cursor

1. Each data app keeps its cursor in its own database, together with
   the server ID, the epoch and the device ID it belongs to
   ([What a data app keeps for sync](#what-a-data-app-keeps-for-sync)).
   Next to it the app keeps **Known**: the highest number the server
   ever told it, as the Through of a page or as the head after a
   batch. Known is never below the cursor.
2. The cursor moves forward in two ways only:
   - `import` sets it to the page's Through, in the same write
     transaction that takes the page's records;
   - `exported` sets it to the head after the batch, if the head
     before the batch was the cursor. Then nothing but this batch
     lies between.
3. It moves back only to the
   [first skipped number](#records-that-are-skipped), and to 0.
4. If the server ID, the epoch or the device ID is not the stored
   one, the cursor and Known are 0 and the app
   [compares everything](#comparing-everything). So a device that
   joined again starts from 0.
5. The Sync app fetches for an app whenever the app's head is not its
   cursor. A head above the cursor means there is something to fetch.
   A head below the cursor means the server lost something, and the
   fetch makes the server say so. It also fetches when `heads` shows
   that the server told this device less than the app's Known
   ([`heads`](#heads), point 2).

### The epoch

1. The server makes its ID and its first epoch when its database is
   first used.
2. Every fetch and every batch carries Known. If Known is above the
   highest number the server remembers having told that device for
   that app, the server lost something. That happens when the user
   puts the database back to an earlier time. The server then makes a
   new epoch, forgets what it told every device, and answers `0B`.
3. A device learns of a new epoch from `heads` or from `0B`. Each of
   its data apps then compares everything. So whatever the server
   lost is sent again by a device that has it.
4. Putting the database back also brings back what changed since: a
   device that was removed is in again, a used setup code is good
   again, and the account key is the older one. No record's number
   moves by that. So the server also keeps an account revision
   ([`heads`](#heads), point 4). A device that sees it go back, or
   sees a device in again that it knows was removed, removes the
   removed devices again and tells the user. A device
   whose keeper holds both recovery keys sends the new account key
   statement again ([A new recovery key](#a-new-recovery-key)).
5. The user can also ask for a comparison of everything in the Sync
   app, on any device, at any time.
6. A server that changes its epoch again and again only makes the
   devices work.

## Sending and fetching

### What a data app keeps for sync

Seven small tables in the data app's own database, whose names start
with `sync_` ([ADR 0044](../adr/0044-sync-tables-in-each-data-app.md)).
They are not records, they are never in a backup, and they are never
synced.

| What | For |
|---|---|
| The server ID, the epoch, the device ID | What the rest belongs to |
| The cursor, and Known | Fetching, and the proof that a server lost something |
| The key ID the app syncs with | [A new recovery key](#a-new-recovery-key) |
| The send mark | The change number up to which every local change was looked at |
| Just taken | Each record that `takeFromSync` wrote, with the change number it got, until the send mark has passed it |
| To send | The IDs of records that must go to the server. Each is marked "ordinary" or "comparison". |
| Skipped | The lowest number of a record that was skipped and may open later, the counts by reason, and the IDs of records whose damaged version was answered |
| Comparison | Its state: none, fetching or sending. While it fetches: the IDs it has seen on the server. |
| Streams | For each file: its stream's hash, whether the server is known to have it, whether it is to be deleted there and the number its deleted record was stored under, whether the stream here is another one, the mark of a damaged one, and how many bytes of a fetch are here |
| Stopped | Why the app sends nothing now, if so |

They are in the same database as the records, so that a cursor and
the records it stands for can never be apart
([data.md](data.md#the-change-number), point 8).

### Sending

`export` works in one transaction of the app's database:

1. It reads the changes above the send mark, lowest change number
   first (`changedSince`). A record that is in **Just taken** with
   exactly that change number came from sync, and is passed over.
   The ID of every other record goes into **To send** as "ordinary".
   The send mark moves past each change that was dealt with.
2. It goes on until **To send** holds enough for one batch of the
   kind the Sync app asked for, or no change is left.
3. It builds the batch from **To send**: "ordinary" records, or
   "comparison" records, as asked, up to the limits the Sync app
   gave. A record stays in **To send** until the server has stored
   it, apart from the records that points 4 and 5 take out, and one
   more kind. An ID for which the app gives no record is taken out:
   no record is stored under it, or its app never sends that record
   ([Deletion markers](#deletion-markers), point 1).
4. It leaves out a record that is held back. Held back are:
   - in an app that wipes, a deleted record that is not wiped yet
     ([Conflict rules](#conflict-rules), point 9);
   - the record of a file that is not deleted, whose stream the
     server is not known to have ([Files](#files)). A deleted file
     needs no stream on the server, only the hash its record names;
   - a file's record whose wrapped key does not name the key ID the
     app syncs with;
   - every file's record while a file key is sealed by a key that
     exists only on this phone
     ([crypto-design.md](../security/crypto-design.md#the-file-key-keyset-without-a-recovery-key),
     point 5).

   In an app that does not wipe, a deleted file's record cannot be
   sealed when its stream is not on this phone and no version of it
   that came named the hash: its plaintext needs the hash. Such a
   record is taken out of **To send**. A version of it that comes
   names the hash. If the stored deletion wins against it, the
   deletion goes into **To send** again
   ([Conflict rules](#conflict-rules)). While its stream may be on this
   phone, and only cannot be read now, the record is held back instead.
5. A record whose blob would be over the 524,288 bytes of the format
   is taken out of **To send**, and counted.
6. While the app has stopped sending, `export` gives nothing.
7. The token names this batch. The next `export` voids it.

The batch's records, its cursor and Known come from that one
transaction.

`exported` takes an answer only if its head after is the number of the
last record it stored, or the head before when it stored none, as the
Sync app checks too. Any other answer is ignored, and changes nothing:
the token still takes the server's answer. `exported` then, in
one transaction, for the batch its token names:

1. takes each stored record out of **To send**, and keeps the number
   of a file's deleted record. After a result `04` the file's stream
   counts as not known to be on the server;
2. leaves each record that was refused with `01` in **To send**. If
   it is a file's record, its stream counts as not known to be on the
   server;
3. leaves each record that got `05` in **To send**, and changes
   nothing else for it;
4. takes each record that was refused with `03` out of **To send**,
   and counts it;
5. after a `02`, stops the app: "needs the new recovery key". The stop
   ends when a later call names another current key ID of the server
   than the call at that time, or another server ID, epoch or device
   ID, or when the user asks for a comparison of everything;
6. sets Known to the head after the batch, and moves the cursor if it
   may ([The cursor](#the-cursor), point 2).

After a batch with a refusal `01`, the Sync app fetches to the head
before it asks that app for the next batch. The fetch brings the
version that was in the way, and the merge decides.

After a batch with a result `05`, the Sync app asks that app for no
further batch in this run. The record goes again at each later run
until it is stored. That is once the deletion is over, or its mark
is more than 10 minutes old. The record is then stored with `04`,
and its stream is sent again.

A record that changes while its batch is on the way has a change
number above the send mark. The next `export` finds it and puts it
into **To send** again.

If the Sync app stops between a batch and its `exported`, the records
are still in **To send**. They go again and are refused with `01`,
and the fetch that follows finds them "the same". A file's record that
a fetch finds "the same" while it is still in **To send** may have got
`04`: if its stream is on this phone, it then counts as not known to be
on the server, and the Sync app sends the chunks that the server lacks.

### Fetching

1. The Sync app fetches for an app when the app's head is not its
   cursor, after a refusal, and in a comparison of everything.
2. It hands each page to `import`. The data app checks the page
   ([A page](#a-page)). Then, in one write transaction, it puts every
   record through [What a reader checks](#what-a-reader-checks) and
   [`takeFromSync`](#conflict-rules), sets the cursor to Through,
   and raises Known to Through if Known is lower. A page never lowers
   Known ([The cursor](#the-cursor), point 1). A failure rolls the
   whole page back.
3. It goes on while a page says that more wait.
4. After the last page the app sets its alarms again, as after a
   restore, and lists the streams it wants. It changes no record
   then ([Conflict rules](#conflict-rules), point 10). An app whose
   state of this phone only follows its records, as the entries of
   Reminders and Tasks do, may follow each page once it is written, so that
   nothing runs on what the page made old; it changes no record then
   either. Calendar does this too, and with it makes the one write that
   [Conflict rules](#conflict-rules), point 10, allows it: a changed date
   that lost is deleted and wiped.

### Comparing everything

The way to make the server and a device agree from nothing. It runs:

- when sync is first turned on in an app on a device;
- when the server ID, the epoch or the device ID changed;
- after the app took [new keys](#a-new-recovery-key);
- when the user asks for it in the Sync app (`compare`).

The steps:

1. The cursor and Known are 0. The comparison is "fetching". The seen
   IDs are empty. Every stream counts as not known to be on the
   server, also one on this phone whose file's record a fetch takes
   before its stream is checked.
2. Fetch every page. For each record whose server copy the app took,
   or found the same as its own, the app adds the ID to the seen IDs.
3. The page that says that no more wait ends the fetching. In the
   same transaction that takes it, every stored record whose ID is
   not seen goes into **To send** as "comparison": the server does
   not have it, or has a version that loses, or one that this app
   does not take. The comparison is now "sending", and the seen IDs
   are dropped.
4. The Sync app asks for batches of "comparison" records after the
   ordinary ones. The server may stop such batches for the day, so
   that ordinary changes still get through
   ([The free plan](#the-free-plan)).
5. `streams` lists every stream the app has. The Sync app asks the
   server which of them it has, and sends the others
   ([Sending a file](#sending-a-file)).
6. When no "comparison" record is left in **To send**, the comparison
   is over.

A comparison can stop at any step and go on later: all of its state
is in the table above. Local changes made while it runs are
"ordinary" and go out first. A record of a comparison that the user
changes becomes "ordinary".

## Conflict rules

Conflicts are decided on the device, record by record, by a new
`RecordWriter` function, `takeFromSync`
([ADR 0027](../adr/0027-record-fields-and-stamping.md) gives sync its
own). It gets a record that passed
[What a reader checks](#what-a-reader-checks).

| Answer | When | What is written |
|---|---|---|
| Taken | No record with this ID is stored, or the one that came wins, or the stored record gives way to it (point 14) | The record that came. It gets a new change number, which goes into **Just taken**. The ID leaves **To send**. |
| The same | The stored record and the one that came are the same | Nothing. The ID leaves **To send**. |
| The stored one wins | The stored record wins | Nothing to the record. The ID goes into **To send** as "ordinary". If the stored record is a file's, deleted or not, and the one that came is deleted, the file's stream counts as not known to be on the server. |

Which record wins, but for point 14:

1. The one with the later `updatedAt`.
2. With the same `updatedAt`, the first of these that tells them
   apart:
   1. A record that is not deleted wins over a deleted one. Decided
      by the owner: nothing the user typed is lost.
   2. Of two deleted records, the wiped one wins
      ([ADR 0042](../adr/0042-wiping-the-content-of-deleted-records.md)).
      Each app says what its wiped form is.
   3. Of two records with a wrapped file key, the one whose wrapped
      key names the key ID the app syncs with wins. The key ID is in
      the clear in bytes 6 to 9 of the wrapped key, so this works
      while the app is locked.
   4. The one whose plaintext is larger wins: the two plaintexts of
      [The sealed record](#the-sealed-record), as this app writes
      them in its own data version, compared byte by byte as unsigned
      numbers. If one is the start of the other, the longer one is
      larger. A stored stream whose hash this phone does not know, as it
      was never hashed and is not here or cannot be read now, counts as
      one with a hash of 32 zero bytes.
3. This order belongs to version `01` of the plaintext. A change to
   it is a format change.

Rules that keep every device ending the same:

4. A write that keeps `updatedAt` must make a record that wins step 2
   over the one it replaced. A wipe does (step 2.2). Sealing a file
   key again under the current key does (step 2.3). The repair of a
   record outside the limits keeps it when only `createdAt` or a day is
   outside them, and the repair of a text keeps it always. It need not
   win, because no device takes the record it replaces
   ([times](data.md#the-repair-of-times-outside-the-limits),
   [texts](data.md#the-repair-of-texts)). No
   other write keeps `updatedAt`.
5. The record keeps its `id`, `createdAt`, `updatedAt` and
   `deletedAt` as they came. The clock and the ID source are not
   used. It gets the next change number of this database only when it
   is written.
6. Taking the same records twice writes nothing the second time. The
   order in which records arrive does not change the end.
7. A record that came from sync is not sent back: **Just taken**
   makes `export` pass it over. This only saves work. Without it the
   exchange would still end, because "the same" writes nothing.
8. A tie with a record that came sealed in a lower data version than
   the app's own: the winner goes into **To send**, and so goes out
   sealed in the app's own version. Devices on two versions of an app
   then end the same once both are updated.
9. An app that wipes sends a deleted record only in its wiped form. A
   deleted record that is not wiped yet is held back. Otherwise
   another device could wipe it while **Undo** is still open on the
   first device, and **Undo** would bring back an empty record. Today
   Notes, Budget, Meals, Calendar, Trades, Shelf and Repairs wipe.
10. An app writes to a record only for the user's own action on that
    record, to wipe it, to seal its file key again, to delete it with
    the time of the record it belongs to, as below, or to repair a time,
    a day or a text stored outside the limits, which no device takes
    ([times](data.md#the-repair-of-times-outside-the-limits),
    [texts](data.md#the-repair-of-texts)).
    It never deletes or changes a record with the time of now because
    another record is deleted or missing. Such a write would carry the time of now, win
    on every device, and could destroy a record that another device
    just added. The one write with another record's time is
    `deleteAndWipeAt` of `RecordWriter`
    ([ADR 0046](../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)):
    Notes deletes and wipes a file of a note that is deleted and
    wiped, with the note's `updatedAt`, only when the file is not
    deleted and its `updatedAt` is before the note's. Every device that
    has both records writes the very same record. A file added or
    brought back after the deletion wrote its note later, so that
    version of the note wins and the note comes back. A file with the
    note's time is left alone: deleted, it would lose the tie of step
    2.1, and devices would send it back and forth
    ([Notes' spec](../apps/notes/spec.md#a-file-of-a-deleted-note)).
    Meals does the same for a photo of a meal
    ([Meals' spec](../apps/meals/spec.md#sync), point 3), Trades for a
    buy or sell of a trade
    ([Trades' spec](../apps/trades/spec.md#what-syncs), point 5), Budget
    for a limit of a category
    ([Budget's spec](../apps/budget/spec.md#a-limit-of-a-deleted-category)),
    Shelf for a photo of an item
    ([Shelf's spec](../apps/shelf/spec.md#deleting-and-the-wipe)), and
    Repairs for a photo of an entry
    ([Repairs' spec](../apps/repairs/spec.md#deleting-and-the-wipe)).
    Calendar does it with two records of one kind: when two phones each
    changed the same date of a repeating event, the changed record that
    is older is deleted and wiped with the `updatedAt` of the one that
    counts, and one with the very same time is left alone
    ([Calendar's spec](../apps/calendar/spec.md#deleting-and-the-wipe),
    point 6).
    Kept as a known limit by the owner, against point 6: when the note
    comes back through an edit made elsewhere before that device saw the
    deletion, whether an older file of it stays depends on whether the
    file or the edit arrived first. Every device ends the same. A server
    that changes the order can use this race, not cause it
    ([Attacks considered](#attacks-considered)). The same holds in Meals
    for a photo of a meal, and in Trades for a buy or sell of a trade.
    In Calendar the order decides about a changed date in one case: one
    phone changes a date of a repeating event, and another changes the
    same date later and then deletes the event. If the later change
    reaches the first phone before the deletion, the older change is
    deleted. If only the deletion reaches it, the older change stays, as
    an entry of its own. Every device ends the same there too.
11. Records may arrive in any order, and one may never arrive. A
    record can name another record that is not here, for example a
    file whose note has not come yet. Each app says in its
    specification what it shows then, before it syncs.
12. A device whose clock is more than 5 minutes off cannot sync
    ([Answers](#answers), `05`). So the clocks that stamp `updatedAt`
    are close when devices sync, and "later" is close to true. A
    record that was stamped with a wrong clock keeps its stamp. The
    next edit on a device that has that version still wins over it,
    because `updatedAt` only moves forward
    ([data.md](data.md#writing-records)).
13. These rules are about two versions of one record. Where an app
    must pick one of two different records with the same `updatedAt`,
    for example the settings record in use
    ([ADR 0036](../adr/0036-app-settings-as-records.md), point 2), the
    one with the larger `id` counts, as Water's specification says.
    Every device picks the same.
14. A deleted file's record that came wins over the stored version of
    that file when the stored version is not deleted, would win, and
    this device does not hold the file's stream: the stream is not on
    this device, or is damaged. A stream that counts as one that does not
    fit is hashed again first, by the data app itself, and is sent again
    if it does fit. One that does not fit is held until the app has read
    it with the file's key and found it damaged
    ([A stream that does not fit](#a-stream-that-does-not-fit)): until
    then it may be the good one. A stream that cannot be looked at or
    read now counts as held, and so does one that a restore is moving
    in, whatever the app knew of the one it replaces. A version without
    its stream could never go if it waits in **To send**: the deletion
    may have deleted the stream from the server and from every device. A
    version that is already on the server gives way too, when an older
    deletion comes: from an honest server only after its database was
    put back to an earlier day, from a hostile one at any time
    ([Attacks considered](#attacks-considered)). The device takes the
    deletion as it came, with its `updatedAt`, so the stored record
    moves back to that time ([ADR 0050](../adr/0050-a-file-that-cannot-be-sent-gives-way-to-its-deletion.md)).
    A device that holds the stream keeps its version, sends the stream
    again and then the record, and every device takes it, as it is
    later than the deletion. So every device ends with the file deleted,
    or, when one that holds the stream brought it back, with the file.
    The order of steps 1 and 2 does not change: only the device whose
    own version cannot go uses this rule. Decided by the owner.

What follows for the user: the last edit of a record wins as a whole.
Two devices that edit the same note at the same time keep one of the
two texts.

### Records that are skipped

A record that does not pass
[What a reader checks](#what-a-reader-checks) is never written. The
cursor still moves past it.

| Reason | What the app does | When it looks again |
|---|---|---|
| Another recovery key: the blob names a key ID that is not the one the app syncs with | Counts it. If the app syncs with the server's current key and stores this record, the ID goes into **To send**. Else nothing is sent in answer. | When the app has taken new keys |
| Damaged: the key is right and Tink refuses the blob | Counts it. If the app stores this record, the ID goes into **To send**, and the app notes the ID. It does not answer a damaged version of that record again until a version of it opens. | When a new version comes |
| Newer: a higher version byte or data version | Counts it. The app stops sending, so that an older app cannot write over a field it does not know. | When the app was updated |
| Not valid: it opens, but breaks a limit or a layout | Counts it. | When a new version comes |

1. The app remembers the lowest number among the records it skipped
   for "another recovery key" and "newer". When it has taken new
   keys, or was updated, it sets its cursor back to just below that
   number and fetches again.
2. `status` gives the counts. The Sync app and the data app's own
   **Sync** setting say what to do: "Enter the new recovery key in
   Water", "Update Water".
3. No count and no message holds a record ID or any content.

## Files

1. A file is encrypted once, into its stream
   ([crypto-design.md](../security/crypto-design.md#file-keys)). The
   same bytes are on the phone, on the server and on every other
   device. Nothing encrypts a stream again, and the Sync app holds no
   key for it.
2. The file's key travels only inside the file's sealed record, as a
   wrapped file key.
3. The stream's length and its SHA-256 are inside the same sealed
   record ([The sealed record](#the-sealed-record)). The data app
   computes the hash from the stored stream when it first needs it,
   and keeps it.

### Chunks

1. A stream is cut into chunks of 4,194,304 bytes. The last chunk is
   what is left, at least one byte. Chunk 0 starts at byte 0 of the
   stream.
2. A chunk is named by the app, the file ID, the stream's hash and
   its number ([`files/send`](#filessend)). A stream with other bytes
   has another hash and so other names. Chunks are never changed.
3. One request carries one or more chunks, at most 4,194,304 bytes
   together. So one chunk of a large file fills a request, and many
   small files can share one. The Sync app sends small files together,
   and fetches the chunks of one file a request
   ([The free plan](#the-free-plan), point 5).

### Sending a file

1. `streams` lists the streams the app wants sent: the streams of
   file records that are not deleted, that are on the phone, and that
   the server is not known to have. It lists them only while the app
   sends records: while P, S and C are the same and nothing stopped it
   ([A new recovery key](#a-new-recovery-key)). Fetching and deleting
   go on.
2. For those the Sync app asks the server which chunks it has
   ([`files/have`](#fileshave-filesfetch-filesdelete)). It reads each
   stream through `readStream`, cuts it, and sends the chunks the
   server lacks.
3. Before it sends any chunk of a stream, the Sync app hashes what
   `readStream` gives. If the SHA-256 is not the one that `streams`
   named, it sends nothing of that stream and says so in `streamSent`.
   The data app then hashes the stored stream itself. If that hash is
   another one too, the stored file changed after its hash was taken:
   the app counts the stream as one that does not fit
   ([A stream that does not fit](#a-stream-that-does-not-fit)). So
   damaged bytes never go to the server under the name of the good
   stream. If that hash fits, or
   if the file is deleted or cannot be read now, nothing changes: the
   Sync app gets no bytes of a file that the user removes meanwhile, and
   **Undo** can bring that file back. Bytes that end before the length
   that `streams` named prove nothing, as when the phone's storage cannot
   read the file: the Sync app sends nothing more of that stream and says
   nothing about it. In each of these cases the app's other files go on.
   A restore can put a whole stream in the place of a damaged one
   ([backup-format.md](backup-format.md#the-restore-rule), point 5). So
   in the transaction in which it takes the records, an app that does
   this writes down that each stream that the restore brings does not
   fit, without a mark, and that it is not on this phone yet. After the
   streams have moved in, it hashes again each stream that did not fit.
   One that fits now is on this phone again: it is not fetched, and it
   goes to the server if the server may not have it. If the app stops in
   between, the next look at the streams settles them. While a restore
   moves a stream in, the bytes that are still here tell nothing about
   it: the app sends nothing of them, and a page with the file's record
   does not make the stream count as here or as on the server.
4. When every chunk of a stream is on the server, the Sync app calls
   `streamSent`. Only then does the file's record go into a batch.
   So an honest server never has a record whose file is missing.
5. A send that stops goes on at the first chunk that is not stored.
6. The app forgets that the server has a stream when a comparison of
   everything starts, when the file's record was refused, when the
   answer to its batch was `04`, when a fetch finds the file's record
   "the same" while it is still in **To send** and the stream is on
   this phone ([Sending](#sending)),
   when the file's record, deleted or not, won over a deleted one,
   when the app takes a deleted version of the file's record
   ([Conflict rules](#conflict-rules)), and when the server has stored
   this phone's own deletion of the file. This device or another one
   may have asked the server to delete it. While the record is live, the
   app lists the stream again. Taking a live version of the file's
   record keeps what the app knew of its stream on this phone. A stream
   new to the app counts as on the server, except while a comparison
   fetches.
7. A stream that is not on this phone, this phone cannot send. It
   counts as on the server again whenever a fetch takes the file's
   live record, finds it "the same", or finds this phone's live
   version newer than a live one. So after a comparison of everything,
   the phone's own later versions of the record, such as the one that
   **Undo** brings back, are not held back for a stream that it does
   not have. At each of these times, and when the app is about to send
   the record, it also looks whether the stream is still here. If it is
   not, because it went missing without a word or because a restore
   brought back the record alone, the app wants it fetched. A live
   version does not win over a deleted one while its stream is not on
   this phone: it gives way to the deletion
   ([Conflict rules](#conflict-rules), point 14). A version that
   **Undo** brings back after this phone's deletion won over another
   one still waits for its stream, as no new deletion comes after it:
   the deletion may have deleted the stream from the server and from
   every phone. It waits until the user removes the file again, until a
   restore moves the stream in
   ([backup-format.md](backup-format.md#the-restore-rule), point 5), or
   until a comparison of everything fetches the deletion again, and the
   version gives way to it. Decided by the owner. A backup made on this
   phone before the deletion came may hold the version that gave way.
   A restore brings that version back, as it is later than the
   deletion, and it waits in the same way: its stream is not known to
   be on the server since the deletion came (point 6). So does a version
   that a restore brings back, without its stream, on the phone that
   deleted the file.

### Fetching a file

1. After a page, the app wants the stream of each file record that is
   not deleted, whose stream is not on the phone, and that the app
   wants now (`wantsStream`): Notes waits for the file's note, so a
   file that would show nowhere is not fetched, and keeps its files on
   the phone within its 1 GB. Meals does the same for a photo, with its
   meal and its 2 GB. The bytes of a fetch that stopped go while
   the app does not want the stream. `streams` lists them,
   each with its length, its hash and how many bytes are here. An app
   with files also deletes, at its start, the bytes of a fetch whose
   file is deleted, so that they go while sync is off too.
2. The Sync app fetches the missing chunks and writes them through
   `writeStream`, in order. A fetch that stops goes on where the
   bytes end.
3. `finishStream`: the data app checks the length and the SHA-256 of
   the whole stream. If both fit, it moves the stream in, as after a
   restore. If not, it deletes the bytes, counts it, and wants the
   stream again, at most once a day. If the data app could not write
   every byte it was given, as when the phone is full and the last bytes
   fit in the pipe, it gives no answer and keeps the bytes that are
   there: the Sync app goes on where they end at a later run. If the
   record is no longer live once the data app holds its own lock to move
   the stream in, or its bytes went because the app stopped wanting it,
   the answer is "not wanted": the stream is fetched again once it is
   wanted.
4. The Sync app fetches only what a data app lists, never more bytes
   than the listed length, and keeps nothing that a data app did not
   take. So a server cannot fill a phone with bytes that no record
   names. This answers
   [crypto-design.md](../security/crypto-design.md#open-questions),
   question 9.
5. Until its stream is here, a file's record is on the phone without
   its file. Notes shows "Not on this phone"
   ([Notes' spec](../apps/notes/spec.md#files-that-cannot-be-opened)).
6. The stream is still checked segment by segment when the file is
   opened, as every stream is.

### A stream that does not fit

The stream on a phone can be another one than the file's record names:
right in its length, with another hash. Each of two phones that were
restored from one backup hashes its own stream, and the storage of one
of them may have changed a byte before. A stream can also be damaged
later. The hash does not say which of the two streams is the good one.
Only the file's key does, and the app may use it only while it is on the
screen and unlocked
([crypto-design.md](../security/crypto-design.md#keys-in-memory), point
5). So:

1. Sync never replaces a stream of the right length because of its hash
   alone. The one here stays, is not sent, and nothing is fetched for it.
   In the app it is the file it was. The stream that the record names
   counts as on the server, so later versions of the record go, unless
   the server is not known to have it.
2. While the app is on the screen and unlocked, it reads such a stream to
   its end with the file's key (`SyncClient.lookAtStreams`): when that
   begins, and each time sync finds another one. Only a stream that two
   reads find damaged is damaged. What cannot be told, because the key
   cannot be used or the storage cannot be read, waits for the next time.
3. A damaged stream is fetched. The app keeps a mark of its bytes, the
   first 8 bytes of their hash, and replaces just those bytes: if others
   are here once the fetched stream is checked, as after a restore, they
   stay, and are read again. The mark counts only for bytes that sync
   read just now: when the storage fails to read them, they may be
   others, and wait for the app again.
4. A whole one stays for good, under its own hash. It goes to the server,
   and the phone's next version of the record names it. The version that
   is on the server is sent again with that hash only if it wins over the
   same version with the other hash
   ([Conflict rules](#conflict-rules), step 2.4). Every phone follows
   that order, so two phones that each hold a whole stream do not answer
   each other for ever.
5. A phone that never told anyone a hash of its stream takes the hash
   that comes with another version of the record, also for the order of
   conflicts. So the hash of a stream that was damaged before the first
   sync does not win over that of the good one, if the good one was on
   the server first.

Known limits. If the damaged stream was on the server first and its hash
is the larger one, the other phones keep it until the file's record
changes on the phone with the good one. An app of an older version
replaces its stream as soon as the hash is another one: Notes 1.1.1 and
Meals 1.0.0 do.

### Removing a file

1. A device asks the server to delete a file's chunks only when its
   own batch stored the file's deleted record there, wiped where the
   app wipes. The app then lists the file in `streams` as "to
   delete", with the number that record got. If the answer to that
   batch was lost, the record is still in **To send** when a page
   brings the same record back: the app then takes the number from
   the page. After another server ID or epoch, the app forgets the
   number, but the delete stays due. It is listed again once the
   app has a number: from a page that brings the same deleted record,
   or from the answer to a batch that stores it. The Sync app calls
   `files/delete`. After the answer `00` or `01` for a file it calls
   `streamDeleted`. After `02`, or with no answer, it asks again at
   a later run. Taking a version of the file's record that is not
   deleted also drops the mark "to delete". While the record is live
   again because a restore brought it back, the app does not list the
   file as "to delete": its chunks may be all that is left of it, and
   the app wants them fetched. If the user then removes the file again,
   an app that wipes lists it only once the record is wiped: until then
   **Undo** can bring it back.
2. The server deletes the chunks only while that deleted record is
   still its copy. So a deletion that lost against a newer version of
   the file's record deletes no chunks, however late the request
   comes.
3. If another device brings the file back after the chunks were
   deleted, its batch gets the result `04`, and that device sends the
   stream again. While the chunks are being deleted, its record is
   not stored yet (`05`). So that device never asks which chunks are
   there while some of them may still go.
4. Every other device removes its own copy of the stream when it
   takes the deleted record.
5. A server that keeps the chunks keeps bytes it cannot open.

## Deletion markers

Decided by the owner: a deletion marker is never purged in this
version. Not on a device, and not on the server.

1. A deleted record stays as a row with `deletedAt` set, and goes to
   the server and to every device like any other record. In an app
   that wipes, its content is gone and the row is small. One exception:
   Tasks keeps a deleted record whose own ID is not a version 4 UUID on
   the device only. No device takes such a record from sync, and of
   the restores only that of Tasks 1.0.0 takes one, which did not check
   a record's own ID. So no copy of it can come back on a device with a
   later version
   ([Tasks' spec](../apps/tasks/spec.md#backup-contents), point 5;
   [ADR 0047](../adr/0047-tasks-leaves-out-a-deleted-record-with-another-kind-of-id.md)).
2. Why never: the marker is the only proof that a record was deleted.
   Without it, any older copy brings the record back: a device that
   was offline for a year, a backup made before the deletion, or a
   server that replays what it kept.
3. What it costs: one row on each device and one on the server for
   each deleted record, for good. Reminders and Tasks do not wipe, so
   the titles of their deleted items stay in those rows.
4. [backup-format.md](backup-format.md#the-restore-rule) stays right:
   an old backup cannot bring a deleted record back, because the
   marker is newer.
5. A later version may purge. It would need at least: a proof from
   every device of the account that it has taken the marker; a rule
   for a device that comes back after the purge; and a rule for
   backups made before it. Each is a format change with its own
   decision record. `@PurgesDeletedRecords` in `core/data` stays
   unused until then.

## The free plan

The design keeps to the limits of Cloudflare's free plan
([ADR 0009](../adr/0009-sync-protocol-and-server.md) says when they
were read).

| Limit | What uses it |
|---|---|
| 100,000 requests a day | Every check, page, batch and file request is one |
| 10 ms of CPU time for a request | One signature check, one hash of a body of at most about 526,000 bytes, and reading one batch |
| 100,000 row writes a day in D1 | Two for each stored record, three for each batch, one for each page that is fetched |
| 5,000,000 row reads a day in D1 | A few for each request, and one or two for each record sent or fetched |
| 500 MB in one D1 database | The latest sealed version of every record |
| 10 GB-month of storage a month in R2 | The chunks of every file, counted over the month: 10 GB kept all month, or more for less of it |
| 1,000,000 writes a month in R2 | One for each chunk sent, and at least one listing for each file whose chunks are deleted: R2 counts a listing with the writes |
| 10,000,000 reads a month in R2 | One for each chunk fetched or asked for |

What that means:

1. **A quiet day.** A device that has nothing to send makes one
   request, `heads`, at each run. It costs a few row reads and no
   write. Three devices that run every 15 minutes make 288 requests a
   day.
2. **An ordinary change** is one batch: one request and five row
   writes for one record. Each other device then fetches one page,
   which costs one row write.
3. **A full batch** of 100 records costs 203 row writes. So a day
   holds about 49,000 stored records in full batches. When each record
   goes alone, each costs five row writes and one more for each other
   device that fetches it (point 2): about 20,000 with one device, about
   17,000 with two and about 14,000 with three.
4. **A comparison of everything** is held to 70,000 row writes a day,
   about 34,000 records, so that ordinary changes still get through.
   The server counts only the row writes of the batches that store
   records: two for each record stored and three for the batch. It
   does not count its other writes, such as the one of each page that
   moves what it told a device, or those of `files/delete`. So the
   day's real writes can pass 70,000 before comparisons stop, and many
   fetches or deleted files in a day leave less for ordinary changes.
   Notes with 5,000 notes and 20 files in each has 105,000 records. Its
   first sync takes a little over three days and goes on by itself, if
   they fit: 5,000 notes of the largest size need about 2 GB (point 7).
5. **Files.** 1 GB of files is at least 239 requests. 100,000 small
   files are sent 128 to a request, as `info` names now: about 782
   requests to ask which chunks the server has, 782 to send, and
   100,000 writes in R2. If `info` allows only 40 to a request, they
   take 2,500 requests of each kind. Asking which chunks the server
   has costs one reading operation of R2 for each chunk asked. A
   device fetches one file a request, so each device that fetches them
   makes 100,000 requests: a day's limit, so their first sync takes
   each device more than a day.
6. **When a limit is reached**, the server says so
   ([Answers](#answers), `07` and `08`), or Cloudflare does. The
   device waits. Nothing is lost: the changes wait in the data apps.
7. **Size.** 500 MB holds, for example, 1,200 notes of the largest
   size, or millions of small records. The server answers "full"
   when D1 refuses a write. What the user can do then is in the
   self-hosting guide.
8. **CPU time** cannot be shown in a local test. It is measured on
   the first deployed Worker on the free plan, after the server is
   built ([ADR 0043](../adr/0043-backend-tools-tests-and-deploy.md),
   point 7). The limits that `info` names are set by that measurement. They may
   only be lower than the numbers on this page, and they only say how
   many records go together. One request must always take one record
   of 524,288 bytes. If the measurement shows that it cannot, the
   largest sealed record on this page changes before any server is
   used.
9. Anyone who knows the server's address can use up its requests of
   a day with requests that fail. The data is safe, and sync goes on
   the next day. Decided by the owner: this version has no rate limit.
   Cloudflare's rate-limiting rules work only on a domain in the
   user's own zone, and the server keeps its `workers.dev` address,
   where the deploy checks it. The
   [self-hosting guide](../self-hosting/guide.md#the-limits) says so
   ([Open questions](#open-questions), question 15).

## When the Sync app runs

1. Android's JobScheduler runs it every 15 minutes while the phone has
   a network, soon after a data app poked it, and when the user asks
   ([ADR 0045](../adr/0045-sync-runs-through-jobscheduler.md)).
2. A run asks for `heads`. Then it serves every data app that needs
   it:
   - an app whose head is not its cursor, or whose Known is above
     what `heads` says the server told this device;
   - an app that poked;
   - an app whose last `status` said that it has something to send,
     to fetch or to compare;
   - every data app, when the user asked for the run.

   It asks every data app for its `status` at least once a day. So a
   poke that was lost, or work that a full day stopped, is found
   again. A data app that gives no answer is left for this run
   ([What a data app answers](#what-a-data-app-answers), point 5). So is
   one with an item that the server cannot handle ([Answers](#answers)).
   After three such runs in a row, the app is served once every 4
   hours, and whenever the user asks for a run.
   Once a day it also reads the list of devices
   ([`heads`](#heads), point 5).
3. In a run, for every app in turn: the fetch and the ordinary
   batches first, then streams, then the batches of a comparison of
   everything. So a reminder does not wait behind a first upload.
4. It works while the apps are locked and while the phone is locked,
   after the first unlock since the phone started.
5. Android ends a run after some minutes. Everything on this page
   can stop and go on, so the next run continues.
6. Android decides when background work really runs. A phone that
   sleeps, or a Sync app that is rarely opened, can be hours behind.
   A reminder made on a tablet reaches a phone at the phone's next
   run, not at once. A Sync app that the user force-stopped does not
   run at all until the user opens it.
7. The Sync app keeps only state of this phone: its device key, the
   name key, the server's ID and address, each app's cursor and Known
   from the last run that served it, the account revision it saw, the
   IDs of the devices it saw as removed, and how far each transfer
   got. Android's own backup is off, as in every
   app.

The Sync app's screens, its settings, which networks it uses for
files, and what it shows during a long transfer are in its
[specification](../apps/sync/spec.md).

## A lost device

1. On another device, the user opens the list of devices in the Sync
   app and removes the lost one. From then on an honest server takes
   nothing from it and gives it nothing.
2. With no device left, the user sets up a new phone: the words in
   one data app, the Sync app, and a setup code saved in the
   Cloudflare dashboard. Then they remove the lost device.
3. Removing does not take back keys. The lost phone still holds the
   keys of its apps, behind its screen lock. If someone can unlock
   it, or may get its keys in another way, the user makes a new
   recovery key.
4. A removed device keeps its data and works as before, without
   sync.

## A new recovery key

[crypto-design.md](../security/crypto-design.md#a-new-recovery-key)
fixes what happens to the keys in one app: the new key becomes the
primary, the old one stays in every keyset, and file keys are sealed
again row by row. This section fixes the rest: the server, the other
apps and the other devices. The screens are not designed
([Open questions](#open-questions)).

Three key IDs matter to a data app:

- **P**, the primary key ID of its `record` keyset;
- **S**, the key ID it syncs with, in its table for sync;
- **C**, the server's current key ID, which the Sync app passes on
  with every call.

On an ordinary day all three are the same. Two rules hold always:

- an app sends only while P, S and C are the same;
- S only ever changes to P, and only while C is P.

### On the device where it is made

1. The user makes a new recovery key in a keeper, as the first one
   was made: shown, written down, confirmed. The keeper's keysets now
   hold both keys, and P is the new key ID.
2. The Sync app asks the keeper, in a new mode of the handover, for
   two things: a "new account key" statement, signed with the old
   account key, and the name key for both recovery keys. The keeper
   shows what it is asked, and the system prompt runs.
3. The Sync app sends [`account-key`](#account-key). The server's
   current key ID is now the new one. From here on only the new words
   can add a device, and the server takes no more blobs of the old
   key.
4. Until the server has taken the statement, the keeper sends
   nothing: P is not C. It still fetches, and takes what is sealed
   with S.
5. Any device whose keeper holds both recovery keys can make that
   statement and send it. So the device where the key was made need
   not be the one that sends it, and can send it again if the server
   was put back to an earlier time.

### In every data app, on every device

An app learns C from the Sync app. What it does depends on the keys
it holds.

1. **C is a key the app does not hold.** It says "Enter the new
   recovery key", and stops sending. It still fetches, and takes what
   is sealed with S. It gets the new keys in one of two ways:
   - on the phone where the new key is kept, by the handover. The
     app takes handed-over keysets of another primary only if they
     also hold its own current key: the same ID and the same key;
   - on any other device, by the user typing the new 24 words in one
     data app there. The other apps of that phone then use the
     handover.

   The new key never travels through the server, in any form.
2. **P is the new key, and C is still S.** The server has not taken
   the statement yet. The app sends nothing and waits.
3. **P is the new key, and C is P.** The app does, in this order:
   1. One last fetch, up to the head that `heads` named when the
      fetch began and no further. It takes records sealed with S or
      with P. So nothing that was stored before the change is lost.
   2. It sets S to P. From now on a record sealed with another key
      is skipped as "another recovery key", and the app's own
      version of it goes into **To send**.
   3. It seals its file keys again under the new key. A file's
      record is held back until its wrapped key names S.
   4. It [compares everything](#comparing-everything). Every record
      the server holds under the old key is "not seen", so the app
      seals and sends it again. A device that has only the new words
      can then open all of it.
4. **C is an older key that the app holds, and not S.** The app does
   not follow. It sends nothing, and says that the server names an
   older recovery key. An honest server does this only after its
   database was put back. A device whose keeper holds both keys then
   sends the statement again.
5. An app that kept the old words is no longer a keeper: it keeps
   only the current recovery key of its `record`
   ([crypto-design.md](../security/crypto-design.md#creating-it),
   point 5). It is a keeper again when the new words are entered
   there.
6. The Sync app of each device gets the new name key from a keeper
   on its phone and seals its own name again. The key ID of a sealed
   name is in the clear, so every Sync app can show which devices
   have the new key already.

### What the rules give

1. A device that is behind cannot write over newer records: the
   server refuses blobs of the old key, and an app that syncs with
   the new key takes none.
2. A lost device that holds only old keys cannot read what is sealed
   from now on. It cannot feed records to an app that syncs with the
   new key, even with the server's help.
3. Nothing is lost on a device that is behind. Its changes wait, and
   go out sealed with the new key once it has it.
4. Two devices that each make a new key: the server takes the first
   statement. The other device gets `0A` and says "Another new
   recovery key was made on another device. Enter its words here."
   Its own new key stays in its keysets as an older key and is not
   used.
5. Old keys stay in every keyset. Nothing drops one by itself. A
   backup made before the change opens with the old key, in an app
   that still holds it.

### What they do not give

1. A new recovery key cannot take back what the old key could
   already open.
2. Until an app syncs with the new key, it trusts the old one. A
   record sealed with the old key that reaches it in that time is
   taken. That is also true for a forged record, made by someone who
   holds the old key and has the server's help. When the app later
   compares everything, it seals such a record with the new key and
   sends it, like every other record it has. So the user enters the
   new words on every device soon, and the Sync app shows which
   devices still wait.
3. A server that hides from a device that there is a new key keeps
   that device sealing with the old key, until the user enters the
   new words there.
4. If the server never took the statement, and no device is left
   whose keeper holds both keys, the server stays on the old key. The
   user then moves to a new server
   ([Moving to another server](#moving-to-another-server)).
5. Repairing a damaged keyset file once it holds keys of two recovery
   keys ([crypto-design.md](../security/crypto-design.md#open-questions),
   question 14) is part of the screens of this flow, and open with
   them.

## Deleting everything, and moving

### Closing the server and deleting everything

1. In the Sync app the user chooses to close the server. The Sync app
   calls [`account/delete`](#accountdelete).
2. The server is then closed, and its devices, its codes and the
   account key are gone. Every other device learns it at its next
   run, says so, and makes no more requests. Without that mark the
   other devices would see an empty server and send everything again.
3. Nothing on any phone is deleted.
4. The user then deletes the Worker, the database and the bucket in
   the Cloudflare dashboard. That is what removes the records and the
   chunks. It also works alone, without step 1: the devices then
   cannot reach the server, and say so.
5. A hostile server keeps what it wants. Deleting is a request.

### Moving to another server

1. The user deploys a new server and joins it with one device, with
   a setup code. The other devices join with device codes.
2. Every data app sees another server ID and compares everything. The
   new server fills from the devices.
3. The old server is closed and deleted as above.

## What the server can still learn

Whoever runs the server, and Cloudflare, see this for certain:

| What | Why |
|---|---|
| Which apps of the suite the user syncs | The app's name travels in the clear |
| How many records each app has, and how large each sealed record is | One row for each record. A sealed record is its plaintext plus 50 bytes. |
| The ID of every record and file | Random 16 bytes. They say nothing by themselves, but they tie the versions of one record together. |
| How often and when each record changes, and which device sent it | Every stored batch. The time of storing is close to the time of the change. |
| Which records belong to files, and how large each file is | A file's chunks carry the file ID. A stream is the file plus 45 bytes, plus 16 for each segment. |
| That a record was deleted, most of the time | In an app that wipes, the sealed record gets small. In the others it gets 8 bytes longer. |
| The key ID | Four bytes at the start of every sealed record. They tie all of a user's data together. |
| Each device's public key, when it joined, the days it was seen | The list of devices |
| The length of each device's name | The name is sealed |
| The network address and the time of every request | As any web server |

What it is not told: any content; the type of a record, though it can
tell a file's record by its chunks and may guess a type from a size;
the times inside a record; the name of any file or device; the
recovery key; any private key.

1. The Sync app sends the same `User-Agent` from every phone. Android
   would otherwise name the phone's model in it, which is also a
   device's first name.
2. Anyone who knows the address can ask for `info`. They learn that
   a sync server is there, its ID, and whether it is in use. With a
   key of their own and a join statement under another key ID, they
   also get `0A` from `enrol`, which names the current key ID
   ([Joining](#joining), step 5.4). Decided by the owner: it stays so.
   A device that joins with an old recovery key needs that answer, and
   the key ID opens nothing.
3. Someone who only watches the network sees that the Sync app talks
   to the server, when, and how much. Hiding sizes and timing is out
   of scope
   ([threat-model.md](../security/threat-model.md#out-of-scope)).

## Versions

| What has a version | Where | Now | A reader that meets a higher one |
|---|---|---|---|
| The plaintext of a sealed record, with the order for ties | Its first byte | 1 | Skips the record as "newer", and stops sending |
| An app's data | Bytes 1 to 4 of the plaintext | Each app's own | The same |
| The courier interface | Every call | 1 | Answers `UPDATE`: "Update both apps." |
| The server interface, with the server's tables | The path, `/v1/` | 1 | Answers `01`: "Update the Sync app" or "Update your server" |
| A statement and a signed request | Byte 7 | 1 | Refuses it |
| The handover | Its request | 2 | Answers `UPDATE` |
| The blobs | [crypto-design.md](../security/crypto-design.md#the-header) | 1 | "Made by a newer version of the app" |

1. Decided by the owner: nothing forces a user to update the Sync
   app, and the Sync app never asks shkriuss.app for anything. The
   only checks are the ones in this table, between the user's own
   apps and the user's own server. A user learns of updates through
   Obtainium, as for every app.
2. A server keeps speaking every older version of its interface that
   a released Sync app speaks. A new server version moves its tables
   forward when it is deployed.
3. A change to anything in this table is a format change, with a
   decision record.

## What the tests must cover

The server:

1. Every call, every answer byte, and every refusal of a body that is
   cut, too long or of a wrong layout.
2. The order of the checks of a signed request.
3. Send: a record is stored only if the server's copy is at or below
   the batch's cursor; a batch is one step; the results are in order;
   a blob of another key ID is refused.
4. Fetch: Through is read with the page. A test writes between two
   reads and finds no gap.
5. What the server told a device, and the new epoch when a fetch or a
   batch shows that a device knows more. A request with an older
   epoch gets the server's epoch and makes no new one. A database put
   back and filled again to the same head is still found, through
   `heads`.
6. `files/delete`: chunks go only while the deleted record is still
   the server's copy. A record sent over it while its chunks are
   being deleted gets `05` and is not stored. One sent after gets
   `04`. A deletion that was cut off after its mark: a record is
   stored over it once the mark is 10 minutes old, and asking again
   then finishes it. Asking again after the end deletes nothing.
7. The account revision goes up with every change of the account, in
   the same step, and the answers of `devices/remove` and
   `devices/name` carry it. An app that the database no longer knows is
   answered as head 0. One record of 524,288 bytes always fits in a
   batch and in a page, whatever `info` says.
8. The codes: one use, the end, the wrong tries, a setup code that
   was used.
9. The order of the checks of `enrol`: nothing is stored before the
   check of the code, and a device that is in already gets `00`.
10. The row writes of each call, asserted from D1's own count.
11. Every call sent twice does no harm, and the two exceptions of
    rule 7 do only what that rule says.
12. A closed server.
13. The test vectors of
    [crypto-design.md](../security/crypto-design.md#sync-keys): a
    statement, a signed request, both signatures.

`core/sync-client`:

1. Property tests: several devices, many random edits, deletions,
   wipes and file keys sealed again, with pages delivered in any
   order, twice, or late. Every device ends with the same records.
2. Every step of the order for ties, each against each.
3. A stop between any two writes, then going on: nothing is lost and
   nothing is sent twice for good.
4. The send rules: **Just taken**, **To send**, every reason to
   hold a record back, each refusal, the cursor's two moves, and a
   stop between a batch and its `exported`.
5. A comparison of everything: against an empty server, a full one,
   one that lost records, and after new keys. It ends, also when it
   was stopped at each step. Ordinary changes go out before it.
6. Every reason to skip, the first skipped number, and stopping.
7. Hostile pages: a wrong epoch, a wrong start, an ID inside that is
   not the ID outside, a record that is too large, a page that is
   cut.
8. Streams: a wrong hash, a wrong length, a fetch that stops and
   goes on, a file that came back before, while and after another
   device asked the server to delete its chunks, a stored stream
   that no longer fits its hash, which is not sent, and a file brought
   back on a device without its stream, which gives way to the deletion
   there, also when a comparison of everything brings the deletion
   again, and which waits for its stream when a restore brings it back,
   while a device with its stream brings it back everywhere, also when
   the Sync app said that its stream does not fit. A file that is removed
   while the Sync app reads it, and brought back. A stream that cannot be
   looked at, or that a restore moves in, when an older deletion comes. A
   file that a restore brings back on the device that deleted it: before
   the deletion goes out, before and after its chunks go, and when the
   user removes it again and takes that back before its bytes came. A
   stream that is missing here, which a comparison fetches. A damaged
   stream that a restore replaced, which is sent and not fetched. Two
   phones with different streams of one file, in either order, with and
   without a later edit: a good stream is never replaced, a damaged one
   is once the app read it, and two good ones do not go back and forth.
   A stream that the app cannot judge. Bytes that change between the
   app's look and the end of a fetch.
9. A new recovery key: the three key IDs in every combination. S
   never moves to an older key.

The courier interface and the Sync app, on the emulators:

1. The caller check: a stranger, another certificate, a lineage, a
   preview with a real app, Catalog, a data app calling a data app.
2. A data app that is not running. A locked phone. A data app that
   was force-stopped, and one that was never opened: each either
   answers, or the Sync app leaves it and goes on with the other
   apps, and names the force-stopped one. Both pass.
3. The connection: cleartext is refused, a certificate authority that
   the user added is refused, a redirect is not followed.
4. The manifest: what the Sync app exports and which permissions it
   asks for.
5. Waiting, halving, and the message for a wrong clock.
6. The account revision: a lower one, another one, and the reading of
   the list of devices once a day. A device that the Sync app knows
   was removed and that is in again is removed again, and the user is
   told.

## Assumptions

Things this page takes as true. Each is checked when its part is
built, and those that need Cloudflare itself on the first deployed
server ([ADR 0043](../adr/0043-backend-tools-tests-and-deploy.md)). If
one is wrong, the fix is a change to this page first.

1. A call to a data app's content provider starts the app's process
   when it is not running. Whether that also holds for an app that
   Android holds stopped, because the user force-stopped it or never
   opened it, is not taken as true. The design works either way
   ([What a data app answers](#what-a-data-app-answers), point 5).
2. Tink 1.24.0 makes an Ed25519 key pair from 32 given bytes and
   signs as RFC 8032 says. The Worker's Web Crypto checks such a
   signature.
3. The Android Keystore makes a P-256 key in StrongBox. Its signature
   converts to the 64 bytes that the Worker's Web Crypto checks.
4. `core/crypto` seals a record under any 16 bytes written as a UUID,
   so that a device ID can stand where a record ID stands.
5. D1 runs a batch of statements as one step, reads a head and a page
   in one such step, and counts row writes as
   [What the server stores](#what-the-server-stores) says.
6. R2 checks the SHA-256 that comes with a chunk and refuses a chunk
   that does not fit.
7. One request with one record of 524,288 bytes stays under 10 ms of
   CPU time. How many records go together beyond that is what `info`
   names.
8. The Sync app can tell Cloudflare's answer for "the day's requests
   are used" from its answer for "out of CPU time".
9. Android's own HTTP client can do what
   [The connection](#the-connection) asks.
10. Android checks certificate transparency for the Sync app on
    Android 17 by itself, and on Android 16 when the network security
    configuration asks for it. Android 15 has no such check.
11. The SHA-256 of the largest file an app allows is quick enough to
    compute once on a phone.
12. The server's clock is right.
13. Every record of today's four apps fits into 524,288 bytes when
    sealed.
14. One request to the Worker may make 256 calls to R2 beside its
    calls to D1. Cloudflare counts both as calls to its own services,
    which have a higher limit than calls to other hosts. If fewer
    fit, `info` names a lower number for the four file calls.
15. A D1 database that is full still takes the small update that a
    fetch makes.
16. Android's own HTTP client lets the Sync app set its `User-Agent`.

## Decided by the owner

| Question | Decision |
|---|---|
| A way to make users update the Sync app ([threat-model.md](../security/threat-model.md#found-while-writing-this-page), point 5) | No forced update. The Sync app checks versions only with the user's own server, and never contacts shkriuss.app ([Versions](#versions)). |
| The Sync app's TLS settings, and a pin (point 6) | HTTPS only, no cleartext, only the certificate authorities built into Android, none added by the user, no redirect, no pin ([The connection](#the-connection)). |
| Whether the recovery words alone can add a device (point 12) | No. A new device needs the words and a one-time code: from a device that is in, or saved in the Cloudflare dashboard ([Joining](#joining)). |
| When deletion markers may be purged | Never in this version ([Deletion markers](#deletion-markers)). |
| The QR code | Words only, still. Nothing draws or scans a QR code. The server's address and the code are typed. |
| Which settings stay on one device ([ADR 0036](../adr/0036-app-settings-as-records.md), point 5) | None. Every record syncs, Water's settings record too. Every device that has the app reminds. Marks, snoozes and Done on a notification stay on one device. In Tasks, Done on a notification ticks the task, a change of its record, so it reaches every device, and the notification goes there too ([Tasks' spec](../apps/tasks/spec.md#every-phone-reminds)). To silence one device, the user turns off that app's notifications there. |
| How the list of devices names a device | A name that the server stores sealed. The Sync app holds one key for it, made from the recovery key, which opens nothing else ([The name key](#the-name-key)). |
| A deletion and an edit with the same `updatedAt` | The edit wins, on every device ([Conflict rules](#conflict-rules)). |
| A file's version that a device cannot send, because the file's stream is not on it, when the file's deletion comes | The deletion wins on that device. A device that holds the stream keeps its version and sends it again, and then the file comes back on every device ([Conflict rules](#conflict-rules), point 14, [ADR 0050](../adr/0050-a-file-that-cannot-be-sent-gives-way-to-its-deletion.md)). |
| A file of a note that another device deleted | Once the note is deleted and wiped, each of its files that is not deleted and is older than the note is deleted and wiped with the note's `updatedAt`, not the time of now. Every device writes the same record ([Conflict rules](#conflict-rules), point 10, [ADR 0046](../adr/0046-a-file-of-a-deleted-note-goes-with-the-notes-time.md)). |
| A hostile server that shows a new device a record that was deleted since | Kept as a known limit of this version. Nothing proves to a new device that it was shown everything ([Attacks considered](#attacks-considered), [Open questions](#open-questions), question 5). |
| The stop after a refusal `02`, a page's bytes, a blob whose header names a newer version, a deleted file's record | The stop ends with another key ID of the server, another server, epoch or device, or a comparison the user asks for ([Sending](#sending)). A page whose blobs pass 524,288 bytes, with more than one record, is dropped ([A page](#a-page)). Such a blob is "damaged" ([What a reader checks](#what-a-reader-checks)). A deleted file's record never waits for its stream ([Sending](#sending)). |
| A deleted file's record that cannot be sealed, and Known after a page | In an app that does not wipe, a deleted file's record whose hash this phone does not know leaves **To send**, and goes in again once a version of it names the hash ([Sending](#sending), point 4). A page never lowers Known ([Fetching](#fetching), point 2). |
| How the tables of sync in a data app are written ([data.md](data.md#rules-for-daos), point 5) | As the change counter is: only `SyncStore` of `core/sync-client` writes them, with SQL on the connection of its transaction. No DAO reads or writes them, and `checkDaoRules` stays as it is ([ADR 0044](../adr/0044-sync-tables-in-each-data-app.md)). |
| `status` byte 54 while every ordinary change is held back | It stays `01`: it counts what is in **To send**, not only what `export` would give now. So the Sync app calls `export` of that app at each run, and gets "nothing to send" while the records wait. Counting only what `export` gives would scan every waiting record at each `status` ([What `status` gives](#what-status-gives)). |
| Where the courier provider of a data app is declared | Once, in the manifest of `android/core/sync-client`, with lint's one ignore of `ExportedContentProvider`. Every data app that syncs has it, and the Sync app removes it ([No permission of our own](#no-permission-of-our-own)). |
| A server with no account, which the setup code alone protects | Kept. The setup code is not bound to the recovery key. Someone who has the code and is faster than the user gets an empty server, and the user deploys a new one ([Joining](#joining)). |

## Attacks considered

Each line says how the attempt fails. A line marked **Does not fail**
says so plainly, with what limits the harm.

Someone on the network:

| Attempt | How it fails |
|---|---|
| Reads the traffic. | HTTPS. Inside it is only ciphertext. |
| Has a false certificate for the server's name. | They see and can do what the server can, and no more: the lines for the server below apply. |
| Catches a request and sends it again. | Within 5 minutes it does no harm, but for the two exceptions of rule 7: a sent-again `enrol-code` voids the device code shown, and an `enrol` with a wrong device code costs another of its 5 tries. A device code alone joins nothing. After that the time is refused. |
| Sends the Sync app to another host, or to cleartext. | No redirect is followed, and cleartext is off. |

The server, or whoever took over the Cloudflare account:

| Attempt | How it fails |
|---|---|
| Reads a record or a file. | It has no key. |
| Changes a blob. | Tink refuses it. The record is skipped, and a device that has it sends its own again. |
| Hands out a blob under another record's ID, or another app's. | The record ID is bound to the blob and is inside it. Each app has its own key. |
| Hands out other bytes for a file, or a part of them. | The length and the hash are inside the file's sealed record. The file ID is bound to the stream. |
| Hands out an older version of a record. | **Does not fully fail.** On a device that has a newer one, it loses by `updatedAt`, but for an old deletion of a file on a device that does not hold the file's stream (rule 14). That device removes the file, even when its version is already on the server and on the other devices, and gets it back only with the record's next change or **Compare everything**. The server reaches no bytes, and no other device changes. |
| Hands out a record that was deleted since. | On a device that holds the marker, the marker is newer. Markers are never purged. |
| Changes the order, or sends a record many times. | **Does not fully fail.** The end does not depend on the order, but for one case in Notes, and the same in Meals for a photo of a meal and in Trades for a buy or sell of a trade: a file added on one device while another deletes its note, after which the first device edits the note before it sees the deletion. Handed out before that edit, the file goes on every device with its note's time; after it, the file stays (rule 10). The server can use that race when it happens, not cause it, and it touches only such a file. In Budget it can happen to a limit of a deleted category that is renamed on another device, but only if the server holds the new name back until Budget has started again. In Calendar it can happen to a date of a repeating event that two devices changed, when the later one then deletes the event: whether the older change stays depends on whether the first device saw the later change before the deletion (rule 10). The same record twice writes nothing. |
| Holds records back, or shows a device an older state. | **Does not fully fail.** It cannot be told from "the other device is offline". Nothing on a device is lost. When the server shows everything again, the devices end the same, except where a record was left out before the end of a page: honest numbers have gaps, so a device cannot tell, and its cursor moves past it. That record reaches the device again only with its next change, or a comparison of everything. |
| Shows a new device an older state, with a record that was deleted since. | **Does not fully fail.** A new device has no marker. If the user edits that record there, the edit is newer than the marker and wins everywhere. The device also stores every such old record it is shown, in every app, with no cap: only records the user's own devices sealed, so the user's own history bounds it. Files are bounded further: Notes fetches only within its 1 GB, and Meals within its 2 GB. |
| Tells each device another story. | Each device's end depends only on the records it took. While the stories differ, records are held back, as above. |
| Lies about numbers, heads or epochs. | A device checks the numbers of a page against its cursor. A cursor that a lie pushed above every head is found at the next run, and ends in a comparison of everything. Beyond that a device fetches too much or too little: holding back, or work. |
| Says "stored" and stores nothing, or stores what it should refuse. | Holding back. No rule of a device rests on the server's checks. |
| Adds a device of its own. | That device has no keys. It reads nothing, and seals nothing that a device takes. |
| Lets a removed device stay. | Together they have what the removed device had. A new recovery key limits it to that. |
| Keeps what it was asked to delete: old versions, chunks, everything. | **Does not fail.** It keeps ciphertext. With the words, it opens what it kept. |
| Fills a phone's storage. | A device fetches only streams that a sealed record names, up to the named length, and keeps a stream only if its hash fits. A wrong stream is deleted and fetched again at most once a day. A file that the app shows nowhere, such as an old one handed out without its note, is not fetched, and Notes fetches files only within its 1 GB, Meals photos within its 2 GB. Pages and records have limits. |
| Says "closed", "removed" or "your clock is wrong" when it is not so. | Sync stops and says why. No data on the phone changes. After "removed" the device has to join again. |
| Names a recovery key that no device has. | Every app says that the server names a recovery key this phone does not know, and sends nothing. No data changes. The words are only ever typed into a data app's own screen. |
| Hides from one device that a new recovery key was made. | **Does not fully fail.** That device goes on sealing with the old key until the user enters the new words there. A device with the new key shows which devices still wait. |
| Makes a join statement, or hands a device code to a stranger. | It has no account key, and a code alone does nothing. |
| Sends an old "new account key" statement again. | It counts only when the key that signed it is the current one. |
| Learns who syncs what and when. | **Does not fail.** See [What the server can still learn](#what-the-server-can-still-learn). |

A stranger on the internet:

| Attempt | How it fails |
|---|---|
| Asks for `info`. | **Does not fail.** They learn that a sync server is there, its ID, and whether it is in use. |
| Sends `enrol` with a statement of a key of their own. | **Does not fail.** The answer `0A` names the current key ID: four public bytes that open nothing, but tie the user's data together. Nothing is stored. |
| Finds the address and joins. | Needs a statement, so the words, and a code. |
| Claims a new, empty server before the user does. | Needs the setup code, which is in the user's own dashboard. With the code: **does not fully fail.** They get an empty server. The user's own join is refused and says why, and the user deploys a new server. No data is there. |
| Guesses a device code. | The statement is checked first. Then 5 tries in 10 minutes. |
| Floods the server. | **Does not fail.** The day's requests are used and sync waits a day. The data is safe. No rate limit holds it back ([The free plan](#the-free-plan), point 9). |

Someone who has the 24 words:

| Attempt | How it fails |
|---|---|
| Joins with the words alone. | No code. |
| Makes a new account key and locks the user out. | `account-key` must come from a device that is in. |
| Has the words and what the server stores. | **Does not fail.** The words open everything. They are the account ([threat-model.md](../security/threat-model.md#what-the-24-words-open)). |
| Has the words and sees a device code while it is good. | **Does not fail.** They join. The new device shows in every list of devices. |

Someone who has a device:

| Attempt | How it fails |
|---|---|
| A lost phone that is locked. | Android's encryption. The user removes the device. |
| A lost phone that is unlocked. | Out of scope. Removing it and a new recovery key limit what comes after. |
| A removed device with old keys and the server's help reads new data. | New data is sealed with the new key. |
| The same feeds records to other devices. | An app that syncs with the new key takes none. An app that still waits for the new words takes them, and later sends them on: **does not fully fail** ([What they do not give](#what-they-do-not-give)). |
| A device that is behind writes old records over new ones. | The server refuses a batch made at an older cursor for a record that changed, and blobs of an old key. A device sends its own again. |

Another app on the phone:

| Attempt | How it fails |
|---|---|
| Calls a courier provider. | The certificate check runs first. No answer. |
| Takes the Sync app's package name on a phone without it. | Both sides compare the exact current certificate. |
| Is signed with an old signing key, or a lineage. | The same. |
| A preview talks to a real app. | Another certificate, and the build-kind check. |

A Sync app that was taken over, for example by a harmful library:

| Attempt | How it fails |
|---|---|
| Reads data. | It holds ciphertext and the name key. It learns the names of devices. |
| Feeds data apps bad pages. | A page is checked as if it came from a hostile server. |
| Asks a keeper to sign an attacker's device. | The keeper's own screen names the server and asks the user, and the system prompt follows. If the user allows it: **does not fully fail**, the attacker's device is in. It gets ciphertext, and can close the server or remove devices. |
| Closes the server, or removes every device. | Nothing on a phone is lost. The user joins again, or deploys a new server, and the devices fill it. |
| Says that a file's bytes on a phone do not fit their hash, then gives that phone an old deletion of the file. | Before the phone's version gives way to the deletion ([Conflict rules](#conflict-rules), point 14), the data app hashes its bytes itself. Bytes that fit, or that cannot be read, are kept, and so is the version. Bytes that do not fit are kept until the app has read them with the file's key and found them damaged ([A stream that does not fit](#a-stream-that-does-not-fit)). |
| Deletes the chunks of a file that is not deleted, with the number a page gave it. | **Does not fully fail.** The server checks only that its copy has that number, not that it is deleted. Every phone keeps its own copy of the file. A phone without it sees "Not on this phone" until a phone that has it sends it again, at the file's next change or a comparison of everything. |
| Stores records under 256 app names or more. | **Does not fully fail.** `heads` names at most 255 apps, so it fails from then on, and sync stops on every phone, as after a close. Nothing on a phone is lost. The user deploys a new server, and the devices fill it. A server that has had more than 1,000 devices, removed ones included, stops sync in the same way: a phone takes no list of more than 1,000 devices. |

A data app that was taken over:

| Attempt | How it fails |
|---|---|
| Seals harmful records. | **Does not fail** for that app: it has that app's key, as before sync. It reaches no other app's key and no network. |

Old versions, clocks and accidents:

| Case | What happens |
|---|---|
| An older app writes over a field that a newer one added. | It stops sending when it meets a newer data version. |
| A clock that is wrong. | More than 5 minutes: no sync. A wrong stamp does not last: the next edit on a device that has that version wins over it. |
| A device comes back after a year. | It takes what came since. Its edits compete by `updatedAt`. What was deleted stays deleted. |
| An old backup is restored on a device that syncs. | The restore rule: the newest edit wins. Markers are there. What the restore wrote is sent like any change. One exception: a file's version that gave way to an older deletion ([Conflict rules](#conflict-rules), point 14) is later than that marker, so a backup that holds it brings it back. It then waits for its stream ([Sending a file](#sending-a-file), point 7). |
| The user puts the database back to an earlier day. | The first device that knows more than the server makes it start a new epoch, and every app compares everything. A device that was removed since is in again until a device that knows of the removal sees that the account revision moved, or reads the list of devices, at the latest a day later. It then removes that device again and tells the user. |
| A file is deleted on one device and brought back on another at the same moment. | The record that brings it back is not stored while the chunks are being deleted. Stored after that, it makes its device send the stream again. |
| The user force-stops a data app, or the Sync app. | Android may hold it stopped until the user opens it. A stopped data app is left out, and the Sync app says which app to open. A stopped Sync app does not run, and each data app says so. Nothing is lost: the changes wait. |
| Two devices make a new recovery key. | The server takes the first. |
| A stop between any two steps. | Each step is one transaction, or can be done twice. |

## Open questions

Not decided here. Each says what decides it.

1. **The Sync app's specification.** Its screens and settings, which
   networks carry files, what a long transfer shows, and its
   notification
   ([notifications.md](notifications.md#open), question 3). Decided in
   [its specification](../apps/sync/spec.md).
2. **The screens of a new recovery key**, with repair once a keyset
   holds two keys
   ([crypto-design.md](../security/crypto-design.md#open-questions),
   question 14) and what users do after a harmful update
   ([ADR 0038](../adr/0038-a-stolen-signing-key.md)). Building that
   flow is a piece of work of its own.
3. **For the owner:** one measurement of CPU time on a deployed
   Worker on the free plan, which takes a Cloudflare account.
4. **Each app's own sync points**, in its specification before it
   syncs: what it shows for a record whose parent is missing, and what
   follows for a record whose parent is deleted. Water, Reminders,
   Tasks, Notes, Budget, Meals, Calendar and Trades say it in their Sync
   sections.

   That a reminder comes on every device, and that Done on one does
   not clear the notification on another, is known and accepted for
   this version. In Tasks, Done ticks the task, so the notification
   goes on every device once it takes the task.
5. **A proof that nothing is held back.** This version has none.
6. **Purging deletion markers**, in a later version
   ([Deletion markers](#deletion-markers), point 5).
7. **A hash for each chunk.** Today a wrong stream is found at its
   end. Fine for 25 MB. To decide before Drive and Photos sync, with
   what else they need
   ([large-files.md](large-files.md#what-sync-needs-first)). Chunks
   that are wrong on the server are found only by a device that
   fetches them, and nothing replaces them in this version.
8. **Records that do not fit D1.** 500 MB on the free plan, and
   524,288 bytes for a record. Larger records could go to R2.
9. **Chunks without a record.** A device that sent a stream and was
   lost before it sent the record leaves chunks that nothing names.
   Nothing removes them in this version.
10. **Faster delivery.** A change reaches another device at that
    device's next run. A push from the server would need more than
    one Worker ([ADR 0009](../adr/0009-sync-protocol-and-server.md),
    "Options rejected").
11. **Cloudflare Access as an extra lock**
    ([ADR 0007](../adr/0007-recovery-key-instead-of-passwords.md),
    "Consequences"). The Sync app of this version cannot send its
    token.
12. **Hiding which apps sync.** The app's name is in the clear.
13. **One ID in two record types of an app.** An app's IDs are random
    version 4 UUIDs, so a list and a task, or a drink and a goal, never
    share one. But nothing refuses such a pair: a restore refuses an ID
    twice only within one type, and sync takes each type on its own. A
    backup or a sealed record made with the user's own keys could bring
    one in. The server knows a record only by its ID, so one of the two
    would never reach it, and another device would miss it. Kept as a
    known limit of this version by the owner. Refusing a record whose ID
    another type of the app holds, in a restore and in sync, is a format
    change with its own decision record. It touches Water, Tasks,
    Notes, Budget, Meals, Calendar and Trades, the apps with more than
    one record type that sync.
14. **A newer data version across a new recovery key.** The comparison
    that follows the last fetch under the old key clears the stop
    that asks to update the app. So an app that met a newer data
    version under the old key can answer that record with its own older
    copy under the new key. Nothing meets this while every app has
    data version 1. To decide before any app has data version 2.
15. **A rate limit.** Anyone who knows the address can use up the
    day's requests ([The free plan](#the-free-plan), point 9). A limit
    in the Worker's own code, such as Cloudflare's rate-limit binding,
    runs after Cloudflare has counted the request. It would spare D1's
    rows and CPU time, not the day's requests, and it counts in each
    Cloudflare location on its own. It needs a change of the Worker's
    configuration and a decision record. Only a rule in front of the
    Worker, on a domain of the user's own, holds requests back, and the
    `workers.dev` address would still answer.
