# Cryptography design

Every key the apps use, where it lives, what it protects, and the exact
bytes of everything the apps encrypt. All cryptography in the suite
follows this page.

- Status: built, with unit tests. Emulator tests check the hardware
  keys with the real Android Keystore
  ([emulator-tests.md](../development/emulator-tests.md#what-the-tests-showed)).
  What an emulator cannot show is listed in
  [emulator-tests.md](../development/emulator-tests.md#what-an-emulator-cannot-check).
- The recovery key screens and the app lock screens are in
  `android/core/security`
  ([security-screens.md](../architecture/security-screens.md)).
- Sealing file keys again in the database is built with Notes, the
  first app that stores files
  ([Notes' spec](../apps/notes/spec.md#before-the-recovery-key-the-file-key-move)).
- The keys of sync ([Sync keys](#sync-keys)) are in
  `android/core/crypto`, and the mode "Sign a device" of the handover is
  in `android/core/security`. The Sync app uses them, in
  `android/feature/sync`. A new recovery key is not built yet
  ([A new recovery key](#a-new-recovery-key)). The sync server checks
  both signatures of sync, in `backend/`.
- The code is `android/core/crypto`. It must follow this page exactly.
  If this page is wrong or unclear, the fix is a change to this page
  first, agreed with the owner.
- Decisions: [ADR 0006](../adr/0006-tink-and-key-hierarchy.md) (Tink and
  the key hierarchy) and
  [ADR 0007](../adr/0007-recovery-key-instead-of-passwords.md) (the
  recovery key), and
  [ADR 0041](../adr/0041-the-handover-between-apps.md) (the handover
  between apps). Related:
  [0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md),
  [0005](../adr/0005-no-network-permission-in-data-apps.md),
  [0008](../adr/0008-backup-file-format.md) and
  [0009](../adr/0009-sync-protocol-and-server.md).
- A change to any byte layout, label or parameter on this page is a
  format change: a new version number, readers for every older version,
  and a decision record ("Changing formats" in
  [CLAUDE.md](../../CLAUDE.md)).

The page ends with every [assumption](#assumptions), the
[owner's decisions](#the-owners-decisions), and every
[open question](#open-questions) that is left.

## At a glance

| Part | Choice |
|---|---|
| Library | Tink for Java, artifact `tink-android` 1.24.0. Nothing else. |
| Records for sync | XChaCha20-Poly1305, one sealed blob per record |
| Files and backups | AES-256-GCM-HKDF streaming, 1 MiB segments |
| Key derivation | HKDF-SHA256, through Tink's `KeysetDeriver` |
| Account | One random 256-bit recovery key, shown as 24 words |
| Files | One random key per file. The file is encrypted once. |
| Hardware keys | Four AES-256-GCM keys per app in the Android Keystore, StrongBox where the phone has it |
| App lock | Optional. One system prompt unlocks the file keys. Sync and reminders go on while locked. |
| Sync identity | One signing key for each device, in the Sync app's Keystore. One account key that comes from the recovery key and signs who may join. |
| Database rows | Not encrypted by the app. Android's file-based encryption protects them ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)). |
| Every blob | Starts with `SHK`, a version byte and a kind byte |

## Rules

1. Only constructions that Tink provides. Nothing on this page is a new
   cipher, mode or protocol. Our own additions are names: the labels for
   key derivation, a five-byte header, what is bound as associated
   data, and the bytes that a signature of sync signs. One key is made
   and used by Android alone, not by Tink: the device key of sync
   ([Sync keys](#sync-keys)).
2. All cryptography is in `core/crypto`. No other module calls Tink,
   `javax.crypto` or the Android Keystore.
3. Our code never chooses a nonce, an IV or a salt. Tink and the Keystore
   make them, at random, for every encryption.
4. No key, no recovery word and no plaintext ever appears in a log, an
   error message, a `toString` or a crash.
5. Every blob carries a version. A reader that meets a version or a kind
   it does not know stops with a clear error. It never guesses.
6. Nothing is used before it is checked. Tink releases a record only
   after its tag is verified, and a stream segment only after that
   segment's tag is verified.
7. A key is used for one purpose only.

## Words used on this page

- **Recovery key.** 32 random bytes. The root of a user's account.
- **Key ID.** Four public bytes that name a recovery key.
- **Keyset.** Tink's container for one or more keys of one kind. One of
  them is the primary, which is used to encrypt.
- **Hardware key.** A key inside the Android Keystore. It cannot be read
  out, not even by the app.
- **Blob.** One encrypted thing: a sealed record, an encrypted file, a
  wrapped key.
- **Associated data.** Bytes that are not secret but are checked together
  with a blob. A blob opens only with the same associated data it was
  made with.
- **App name.** The part of the application ID after `app.shkriuss.`, for
  example `water`. Lower-case letters `a` to `z` only. A preview build
  (`app.shkriuss.water.preview`) has the same app name as its app.
- **Keeper app.** An app that keeps the recovery key on the phone.

## What the design protects

The whole threat model is [threat-model.md](threat-model.md). This table
is the part of it that the keys on this page answer.

| Against | What protects the data |
|---|---|
| A lost or stolen phone | Android's file-based encryption. Keys are wrapped by hardware keys that never leave the phone, where the phone has key hardware ([StrongBox and other hardware](#strongbox-and-other-hardware)). With the app lock on, file keys also need the system prompt. The prompt also takes the phone's PIN, pattern or password, so all of it is as strong as the screen lock. |
| Other apps on the phone | The app sandbox. Each app has its own hardware keys and its own derived keys. Android's own backup is off. A key reaches another app of the suite only when the user types the words there, or through the handover: a keeper's screen that gives keys only to a data app of the suite signed with exactly the keeper's current certificate, which it checks itself before anything else, and only that app's own keys, after the user allows it and the system prompt ([Setting up a second app on the same phone](#setting-up-a-second-app-on-the-same-phone)). |
| A network attacker, a curious or hostile sync server | They see only sealed records and encrypted files, with the key ID in the clear. A changed, cut or swapped blob does not open. What else they learn is in [threat-model.md](threat-model.md#what-the-sync-server-and-the-network-can-still-learn). |
| A malicious library inside one app | It can reach that app's data and derived keys. It can read the recovery key while it is in that app's memory: while it is created, entered or shown. With it, it could make the keys of every app. It cannot read the kept copy without a system prompt. It cannot connect to the network itself: a data app has no network permission. |
| Someone who gets a backup file | The stream under the `backup` key. The file shows its app, the key ID, the format version and its size ([backup-format.md](../architecture/backup-format.md#what-a-changed-or-cut-file-does)). |
| Someone who finds the paper with the words | Nothing on the phone. With a backup file or the sync data, the words open everything of every app. There is no password on top ([threat-model.md](threat-model.md#what-the-24-words-open)). |
| A weak or reused password | There is no password ([ADR 0007](../adr/0007-recovery-key-instead-of-passwords.md)). The phone's screen lock still matters: file-based encryption and the system prompt rest on it. |

Not protected, by decision or by nature:

- A compromised operating system, an unlocked phone in an attacker's
  hands, a malicious keyboard or accessibility service, coercion, and
  traffic analysis (plan section 10,
  [threat-model.md](threat-model.md#out-of-scope)).
- Sizes, counts and timing. An encrypted file is as long as the file plus
  a small overhead. A sealed record is as long as the record plus 50
  bytes.
- Replay and withholding. A server can hand out an old sealed record
  again, or hold one back. Both are valid blobs. What sync does about
  each is in
  [sync-protocol.md](../architecture/sync-protocol.md#attacks-considered).
- Database rows at rest, beyond Android's file-based encryption
  ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)).

## The library

1. The only cryptography library is Tink for Java: the Maven artifact
   `com.google.crypto.tink:tink-android`, version 1.24.0, released on
   2026-10-16. It is in the version catalog and in the dependency
   verification file
   ([build.md](../development/build.md#where-trust-comes-from)).
2. Why `tink-android` and not `tink`: the plain `tink` artifact depends
   on an HTTP client and on `conscrypt-openjdk-uber`, which holds native
   libraries (hard rules 2 and 4). `tink-android` has neither. It holds
   no native library and no network code. Checked in the jar of 1.24.0.
3. `tink-android` 1.24.0 brings four small libraries with it:
   `com.google.code.gson:gson` 2.13.2,
   `com.google.code.findbugs:jsr305` 3.0.2,
   `com.google.errorprone:error_prone_annotations` 2.41.0 and
   `androidx.annotation:annotation-jvm` 1.8.2. Its protobuf code is
   packed inside the artifact under Tink's own package name. Gson is used
   only by Tink's JSON keyset and JWT code, which the apps never call.
   The owner accepted the four as they come.
4. Tink features that are used: the AEAD, Streaming AEAD, PRF and key
   derivation primitives, the binary keyset format
   (`TinkProtoKeysetFormat`), the Keystore helper
   (`integration.android.AndroidKeystore`), and for sync its Ed25519
   signature (`Ed25519Sign`, `Ed25519Verify`, without a prefix) for the
   account key and its check that a point is on the curve P-256
   (`EllipticCurves.pointDecode`) for a device's public key.
5. Tink features that are not used: JSON keysets, JWT, hybrid encryption,
   MAC, deterministic AEAD, `AndroidKeysetManager`, shared
   preferences, any key management service client, and FIPS mode.
6. Signatures with a device key are made by the Android Keystore, not
   by Tink ([Where Android does the work, not Tink](#where-android-does-the-work-not-tink)).

### No Play services provider

Tink asks Java for its ciphers. On Android it looks up two providers by
name: first `AndroidOpenSSL`, which is part of Android, then
`GmsCore_OpenSSL`, which belongs to Google Play services. For random
bytes it looks for the same two and then for one named `Conscrypt`. Tink
never installs a provider. `GmsCore_OpenSSL` exists in an app only if the
app itself calls Play services' `ProviderInstaller`, and `Conscrypt`
only if the app ships that library. The apps do neither, so both cannot
exist. Two checks make sure it stays so:

1. `core/crypto` refuses to work if a provider named `GmsCore_OpenSSL`
   is installed. It looks for that provider at every way into the module,
   every time, because a provider can be installed at any moment. Only
   this name is refused. A unit test installs a fake one and expects the
   refusal.
2. The APK rules check
   ([build.md](../development/build.md#the-play-services-class-rule))
   fails if an APK holds a class under `com.google.android.gms`. The
   check is an owner-only file. It reads the class names in the APK's
   dex files. That works because the build never renames classes, and
   because an R8 rule keeps every class of that package as it is, so
   that R8 cannot fold one into another class (the owner's decision).

### Where Android does the work, not Tink

A hardware key cannot leave the Keystore, so the Keystore itself must do
every operation with it. Tink has a helper for that,
`AndroidKeystore`. `core/crypto` uses the helper where it can, and calls
Android directly in these places:

| Task | How |
|---|---|
| Make a hardware key | Tink: `AndroidKeystore.generateNewKeyWithSpec` |
| Use a hardware key that needs no prompt | Tink: `AndroidKeystore.getAead(alias)` |
| Delete a hardware key | Tink: `AndroidKeystore.deleteKey` |
| Ask whether one hardware key exists | Direct: `KeyStore.getKey` on the `AndroidKeyStore` key store, for that exact alias. It answers "no" only for "not found", and throws for every other failure. |
| List the app's hardware keys | Direct: `KeyStore.aliases` on the same key store. Tink has no call for it. |
| Use a hardware key that needs the system prompt | Direct: `javax.crypto.Cipher`, `AES/GCM/NoPadding`, on the key from the `AndroidKeyStore` key store. The prompt must be given the cipher object, and Tink's helper keeps its cipher to itself. |
| Read whether a key is in StrongBox | Direct: `SecretKeyFactory` and `KeyInfo` |
| The checksum of the recovery words | Direct: `java.security.MessageDigest`, SHA-256. Tink has no public plain hash. It is a checksum, not a secret. |
| For sync: make the device key, read its public key, sign with it and delete it | Direct: `KeyPairGenerator`, `KeyStore.getCertificate`, `Signature` (`SHA256withECDSA`) and `KeyStore.deleteEntry` on the `AndroidKeyStore` key store. Tink's helper makes only AES keys and has no signatures. |
| For sync: the hash of a stream (`StreamHash`) | Direct: `MessageDigest`, SHA-256, as for the words. It is not a secret. |
| For sync: the hash of a request and of a public key | Direct: `MessageDigest`, SHA-256, as for the words. Neither is a secret. |

The direct cipher call makes exactly the bytes that Tink's helper makes:
a 12-byte IV chosen by the Keystore, the ciphertext, and a 16-byte tag.
A test vector below proves the layout.

The order of the calls is not the order in Tink's helper. Android's
Keystore cipher sends associated data to the Keystore at once, and the
Keystore refuses it before the user has answered the prompt. So for a
key that needs the prompt:

1. `init` the cipher. To decrypt, with the IV from the blob and a
   128-bit tag. To encrypt, with no IV.
2. Put the cipher into a `CryptoObject` and show the prompt.
3. Only after the prompt succeeds: `updateAAD`, then `doFinal`. After
   encrypting, read the IV from the cipher.
4. One cipher serves one prompt. If the prompt is cancelled or fails,
   the cipher is thrown away. The next try starts at step 1.

A unit test with a software key cannot find a mistake here. The
emulator tests check it, through the real prompt
([assumption 24](#assumptions)).

#### Asking which keys exist

The owner decided this. Tink's `hasKey` is not used. In the
source of Android 15 and 16 it also answers "no" when the Keystore only
failed for a moment. A living key would then count as gone, and its
keyset file could be written over.

1. "Does this key exist" is asked with `KeyStore.getKey` for the exact
   alias. Only "not found" means no. If `getKey` throws, the answer is
   "the Keystore cannot say", and the key counts as not usable now.
2. The list from `KeyStore.aliases` has the same weakness as `hasKey`:
   in the source of Android 15 and 16 it comes back empty when the
   Keystore fails.
   So an empty or short list is never proof that a key is gone.
3. The list is used for two things only: to pick the next number of a
   new key (rule 4 below), and to find keys that no keyset file names
   (rule 8 below).
4. Before a key is made under an alias, that exact alias is asked for
   with `getKey`. If a key is there, the next number is taken. If
   `getKey` throws, the code stops: no key is made and nothing is
   written.
5. Rule 8 deletes only keys that the list shows. So a list that failed
   deletes nothing.
6. The emulator tests check what the real Keystore answers for a
   key that exists and for one that does not
   ([assumptions 28 and 29](#assumptions)). A test cannot make the real
   Keystore fail, so what it answers then is still only read from
   Android's source. The rules for that case are tested with the
   stand-in (`HardwareKeyRulesTest`).

Whether the phone has a screen lock is asked from Android's
`KeyguardManager.isDeviceSecure`. That is not cryptography, so it is not
in the table.

### The system prompt

The system prompt is Android's own `BiometricPrompt`
(`android.hardware.biometrics`), not the AndroidX Biometric library. The
owner decided this.

1. Android's own prompt does everything the design needs: a
   `CryptoObject` that holds a cipher, and a prompt that takes a
   fingerprint or the device credential for it. Read in Android 16's
   source.
2. The AndroidX library exists to support older Android versions and to
   carry a prompt through a screen rotation. The first is not needed.
   The second is simple here: when the screen goes away the app cancels
   the prompt and its operation, and starts a new one.
3. The AndroidX library needs a `FragmentActivity`. The apps are Compose
   apps and have no fragments.
4. `core/crypto` hands the screen code a ready
   `BiometricPrompt.CryptoObject`. The screen code never sees a cipher.
   `core/crypto` gets no new dependency for this.
5. Showing the prompt needs the permission
   `android.permission.USE_BIOMETRIC`. Android grants it to every app
   that declares it. It is still a permission:
   [ADR 0031](../adr/0031-use-biometric-for-the-system-prompt.md) records
   it, and [permissions.md](permissions.md) lists it. `core/security`,
   which shows the prompt, declares it. The APK rules check allows it per
   app, Water included.
6. Only `core/security` shows the prompt. When the screen goes away, it
   cancels the prompt and the step; the user taps again for a new one.

## Keys

### The picture

```text
Hardware keys (Android Keystore, one set per installed app)

  Background key ---- wraps --- record keyset
  Unlocked key ------ wraps --- backup keyset
                                file-key keyset    (app lock off)
  Lock key ---------- wraps --- file-key keyset    (app lock on)
  Recovery guard ---- wraps --- recovery keyset

Recovery key (32 random bytes, the same on every device)

  recovery key
    |-- key ID             4 public bytes
    |-- record keyset      seals records for sync
    |-- backup keyset      encrypts a backup file
    +-- file-key keyset    wraps file keys
                             +-- file key  (random, one per file)
                                   +-- the file
```

Two roots meet here. The hardware keys protect what is stored on one
phone. The recovery key makes the keys that must be the same on every
device. An app with no recovery key has only the left side, plus a
file-key keyset that it made at random.

Sync adds three keys to the picture: one hardware key in the Sync app,
and two that come from the recovery key ([Sync keys](#sync-keys)).

### Hardware keys

Each installed app has its own. All are AES-256-GCM keys made inside the
Android Keystore. They wrap keysets, which are small. They never encrypt
records or files, because StrongBox is slow.

| | Background key | Unlocked key | Lock key | Recovery guard |
|---|---|---|---|---|
| Kind number | 1 | 2 | 3 | 4 |
| Exists | From the first need | From the first need | While the app lock is on | While this app keeps the recovery key |
| Usable | Whenever the app runs | While the phone is unlocked | After the system prompt, once per prompt | After the system prompt, once per prompt |
| System prompt | No | No | Every use | Every use, app lock on or off |
| Needs a screen lock | No | No | Yes | Yes |
| Removed by removing the screen lock | No | No | Yes | Yes |
| Removed by a fingerprint change | No | No | No | No |
| Wraps | `record` | `backup`, `file-key-old`, `file-key-kept`. `file-key` while the app lock is off. | `file-key` | `recovery` |

"Whenever the app runs" means after the first unlock since the phone
started. Before that, Android keeps the app's storage locked and the app
does not run.

The settings, as given to `KeyGenParameterSpec.Builder`:

| Setting | Background | Unlocked | Lock | Recovery guard |
|---|---|---|---|---|
| Algorithm and size | AES, 256 bits | same | same | same |
| Purposes | Encrypt and decrypt | same | same | same |
| Block mode, padding | GCM, none | same | same | same |
| `setIsStrongBoxBacked(true)` | Where the phone has StrongBox | same | same | same |
| `setUnlockedDeviceRequired(true)` | No | Yes | No | No |
| `setUserAuthenticationRequired(true)` | No | No | Yes | Yes |
| `setUserAuthenticationParameters` | Not set | Not set | Timeout 0, types `AUTH_BIOMETRIC_STRONG` and `AUTH_DEVICE_CREDENTIAL` | same as Lock |
| `setInvalidatedByBiometricEnrollment(false)` | Not set | Not set | Yes | Yes |

Notes:

1. Timeout 0 means the key works for one operation per prompt. The user
   answers the prompt with a fingerprint or with the phone's PIN, pattern
   or password.
2. The alias of a hardware key is `shk.<kind>.<number>`, for example
   `shk.lock.3`. `<kind>` is `background`, `unlocked`, `lock` or
   `recovery`. `<number>` starts at 1 and goes up by one each time a new
   key of that kind is made. Rule 4 below says exactly which number a
   new key gets. Every wrapped keyset names the kind and the number of
   the key that wrapped it.
3. The two prompt keys do not also ask for an unlocked phone. A prompt
   for every use is the stronger rule, and fewer settings mean fewer
   differences between Android versions.

#### Rules for making, replacing and losing a hardware key

A keyset file under a hardware key can be the only way to a user's
files. These rules keep a mistake or a stop in the middle from
destroying it.

1. A hardware key is gone only if its alias does not exist, or Android
   answers `KeyPermanentlyInvalidatedException`. Every other failure
   means "not usable now": the phone is locked, the prompt was not
   answered, or the Keystore is busy. Then nothing is deleted and nothing
   is made again.
   - "Does not exist" is the answer of `KeyStore.getKey` for that exact
     alias, never a list that does not show it
     ([Asking which keys exist](#asking-which-keys-exist)).
   - `KeyPermanentlyInvalidatedException` counts when it comes from the
     cipher. A key that fails to load is "not usable now".
   - A tag that the Keystore refuses is neither: the blob is "damaged or
     changed". Only `AEADBadTagException` says so. Its parent class,
     `BadPaddingException`, is also the answer to a call that the Keystore
     took for a wrong one. It says nothing about the blob, so it counts as
     "not usable now" ([Assumptions](#assumptions), 33).
2. A keyset file that cannot be opened is never deleted or written over,
   unless rule 1 says its hardware key is gone. This rule has seven
   exceptions. Each one writes over or removes a file
   whose hardware key lives, or may live. Each one is safe for the reason
   given:
   - **Repair.** A damaged `record`, `backup` or `file-key` is written
     over with the keyset the recovery words derive. Only if the words
     are proven. Safe: the damaged bytes are first copied to the
     set-aside folder and kept
     ([A damaged keyset file](#a-damaged-keyset-file)).
   - **A file that cannot be read.** Proven words also write a `record`,
     `backup` or `file-key` over a file that Android cannot read. No copy
     can be made. Safe: that file held a keyset that words derive. For
     `file-key` that is sure only while a `record` file is there
     ([A keyset file that cannot be read](#a-keyset-file-that-cannot-be-read)).
   - **From memory.** A damaged `file-key` or `file-key-old` whose keyset
     is still in memory is written over with that very keyset. Safe: the
     damaged bytes are first copied to the set-aside folder and kept
     ([Turning it on, unlocking, turning it off](#turning-it-on-unlocking-turning-it-off)).
   - **Giving up.** A damaged keyset that no words can bring back is
     copied to the set-aside folder and then removed, when the user asks.
     Safe: nothing could open it, and the copy is kept
     ([A damaged keyset file](#a-damaged-keyset-file)).
   - **Start over.** Start over removes `record`, writes over `backup`
     and grows `file-key-old`, although their hardware keys live and the
     files open. The old words grow it too, after a start over that
     stopped. Safe: that `record` and that `backup` are first copied
     to the set-aside folder, and `file-key-old` only gains keys
     ([Starting over without the words](#starting-over-without-the-words)).
   - **A kept recovery key that is of no use.** A `recovery` that two
     prompts in a row found damaged, or that is another recovery key than
     the app's and whose words the user has seen, is copied to the
     set-aside folder. Then it is written over when the user keeps the
     app's own key, or removed at the end of a start over. Safe: a second
     try could not open it either, or its words were on the screen
     ([A kept key that is another recovery key](#a-kept-key-that-is-another-recovery-key)).
   - **The keys of a damaged database.** While such a database is put
     aside, a damaged `file-key-kept` is copied to the set-aside folder
     and then written over or removed. Safe: nothing could open it, and
     the copy is kept. Once none is put aside, `file-key-kept` is deleted
     without a copy, whether it opens or not. Safe: nothing needs it
     ([The keys of a damaged database](#the-keys-of-a-damaged-database)).
3. A keyset is made only when its file does not exist. "Does not exist"
   is Android's certain answer for that file. A file that Android cannot
   look at may be there: it counts as "not usable now", and nothing is
   made or written over, but by proven words (rule 2). Five cases are not
   "made" in this sense:
   - a keyset whose hardware key is gone is stored again from the
     recovery words (rule 2);
   - the random `file-key` is replaced by the derived one
     ([The file-key keyset without a recovery key](#the-file-key-keyset-without-a-recovery-key));
   - a `file-key` or `file-key-old` that is only in memory, or whose file
     is damaged, is stored again as it is
     ([Turning it on, unlocking, turning it off](#turning-it-on-unlocking-turning-it-off));
   - a keyset whose file is damaged or cannot be read is stored again by
     a repair (rule 2);
   - start over stores the keysets of the new recovery key (rule 2).

   The random `file-key` of an app with no recovery key is made only if
   nothing shows that the app ever had one
   ([Unfinished, or a new app](#unfinished-or-a-new-app)). A random key
   in the place of a derived one that went missing would hide the loss.
4. A new hardware key gets the number that is one above the highest
   number of its kind, counted over the aliases that exist and the
   numbers that keyset files name. A key is never made under an alias
   that exists. Tink's helper would replace the old key without a word.
   So the exact alias is asked for first, and the next number is taken
   if a key is there. If the Keystore cannot say, nothing is made. A
   number can come back after its key was deleted and no file names it.
   - A keyset file that Android cannot read may name any number, but only
     of the kinds of key that can wrap it. So no key of such a kind is
     made then, unless proven words are about to write over that very
     file. The new number is then higher by 1,000 and a random number
     below a million. The unreadable file may name a key that is gone,
     also one that an earlier repair made this way. If a stop comes in
     between and the file can be read again, it does not name the new
     key. An unreadable `recovery` stops only a new Recovery guard, and
     holds no words back.
5. Making, replacing and deleting hardware keys and keyset files happens
   one step at a time, under one lock in the app. A prompt that waits for
   the user does not hold that lock, so sync goes on behind it.
6. A keyset file is replaced like this: write a new file, flush it to
   storage, rename it over the old one, flush the folder. Where the new
   hardware key needs no prompt, the app first opens the new blob again
   to check it.
   - If one of these steps fails, for example on a full phone, the app
     gets the answer "needs keys this app does not have now". What was
     there before stays, or the new file is there, whole.
   - If the new file is in place, and only the flush of the folder
     failed, the app first writes the same file once more, with all the
     steps. Storage that failed only for a moment then costs nothing.
   - If that fails too, the setup of a recovery key reads what is stored
     before a screen says how it went. The keys are called "not stored"
     only if that is certain. Otherwise the user could throw the only
     copy of the words away. If a keyset cannot be read then, the screen
     says that the app cannot tell, and to keep the paper.
   - A removal gets the same answer, unless Android says that the file is
     gone and the folder is flushed.
   - One write that fails gives another answer: that of the first random
     `file-key` of an app with no recovery key. It is a plain storage
     error, as when the file itself cannot be written, and the app says
     that the phone may be full. The answer above would send the user to
     a recovery key that the app does not have.
7. An old hardware key is deleted only after every keyset it wrapped is
   safely stored under another key. Right before, the app looks twice at
   which keys the keyset files name, because one wrong read can show
   another key than the file does. While Android cannot read a file that
   this kind of key can wrap, the key stays. A file of another kind does
   not count, as in rule 4: a key is made beside it, and each try that
   failed would leave one behind.
8. At start, the app deletes hardware keys of its own that no keyset
   file names. It does this only if it could read the header of every
   keyset file. It deletes only keys that the Keystore's list shows. A
   file in `shk-keys/` that the code does not know counts as "could not
   read every header". So does a keyset file that Android cannot look at
   at that moment.
   - Each keyset file must be read, or Android must say for certain that
     it is not there. The list of the folder does not count as proof:
     when Android cannot read the folder to its end, the list is short or
     empty, and nothing says so.
   - The header is not enough. A wrong copy of a file in the phone's
     memory names the same wrong key at every read, and the key that the
     file needs would go. So the contents must show it too, for each file
     that such a key can wrap: it opens under another key, or it is
     missing for certain. Nobody can open a file under a Lock key or a
     Recovery guard without the prompt, so there the key that the file
     names must exist. While one of these files is damaged, has lost its
     key or cannot be opened now, the unused key stays for a later start.
     Rule 7 does without this. The app has just written a file there, and
     an old Unlocked key must go when the app lock is turned on.
   - So if the app stopped right before the last step of turning the app
     lock on, or the Keystore did not delete the old Unlocked key there,
     this key stays until a start finds the phone unlocked and the other
     files whole, such as `backup`. The owner chose that. To use this
     key, somebody needs an old copy of `file-key` from the phone's
     storage. A key that is deleted by mistake can close files for good.
   - While the header of one file cannot be read, a try that fails can
     leave its new key behind, as when the phone is too full to store a
     keyset. Such keys open nothing. They go by this rule once every
     header can be read, and stay if that file is never readable again.
   - A `.tmp` file that a stopped or failed write left behind does not
     count, also when it cannot be deleted now
     ([Where keys are stored](#where-keys-are-stored)). A hardware key
     that only such a file names is deleted. Nothing is lost: nothing
     uses a keyset before its file is in place.
   - The set-aside folder is not read here. A set-aside file names no
     hardware key, so the key that wrapped it is deleted like any key
     that no keyset file names. The Keystore refused that blob, so the
     key could never open it again. The copy of a `backup` that a start
     over replaced could still be opened, but no code does that. Nor does
     any code open the copy of a `recovery`.
   - The Sync app's device keys, `shk.device.<number>`, are not counted
     here: no keyset file names them. The Sync app deletes them itself
     at its start, after this rule ran: every device key that the
     Keystore's list shows, but the one its state names
     (`SyncKeys.deleteOtherDeviceKeys`). Only keys that the list shows,
     so a list that failed deletes nothing. A start that finds its state
     file there but cannot read it deletes none either: it does not know
     which key the state names.

#### Why four keys

- **Background key.** Sync must go on while the app is locked and while
  the phone is locked, so that a reminder made on a tablet rings on a
  phone in a pocket. The record keyset opens only records. Their content
  is in the database anyway, which the app does not encrypt. So this key
  gives the record keyset the same protection the rows already have.
  This amends point 3 of ADR 0006 for this key, by the owner's decision.
- **Unlocked key.** Everything else that needs no prompt is usable only
  while the phone is unlocked, as ADR 0006 says.
- **Lock key.** With the app lock on, file keys need the prompt.
- **Recovery guard.** The kept recovery key needs the prompt for every
  single use, with the app lock on or off. Day-to-day work never touches
  it.

#### The Unlocked key needs Android 15

Android's reference for `setUnlockedDeviceRequired` advises it only on
Android 15 and later, where such a key works without a screen lock and
stays when the screen lock is removed.

The minimum is Android 15
([ADR 0040](../adr/0040-minimum-android-15.md)). So the Unlocked key is
safe on every supported phone, and there is one key layout. The code does
not check the Android version itself: Android refuses to install an app
on a version below its minimum.

### Keysets

| Name | Tink key type and parameters | Made | Wrapped by |
|---|---|---|---|
| `recovery` | `HkdfPrfKey`: HKDF-SHA256, 32-byte key, no salt. One key per recovery key. The key's value is the recovery key. | When a recovery key is created or entered in this app | Recovery guard |
| `record` | `XChaCha20Poly1305Key`, variant `TINK` | Derived from the recovery key | Background key |
| `backup` | `AesGcmHkdfStreamingKey`, the predefined `AES256_GCM_HKDF_1MB` | Derived from the recovery key | Unlocked key |
| `file-key` | `XChaCha20Poly1305Key`, variant `TINK` | No recovery key: one random key. With one: derived from it. | Lock key if the app lock is on, else Unlocked key |
| `file-key-old` | `XChaCha20Poly1305Key`, variant `TINK`. One or more keys: the random key, and after a start over also the keys of each setup that was left. | Kept from `file-key` when the app gets its derived keys, or by start over | Unlocked key |
| `file-key-kept` | As `file-key-old` | Kept from `file-key-old` at the end of the move, while a damaged database is put aside | Unlocked key |
| File key | `AesGcmHkdfStreamingKey`, `AES256_GCM_HKDF_1MB` | Random, one per file content | The `file-key` keyset |

`AES256_GCM_HKDF_1MB` means: a 32-byte key, a 32-byte AES-256-GCM key
derived for each stream, HKDF-SHA256, and ciphertext segments of
1,048,576 bytes.

After a keyset is read, the code checks that it holds only the key type
and parameters of this table, and that every key has its own ID.
Anything else is refused.

Which hardware key may wrap which keyset. A reader refuses every other
pair:

| Keyset | Background key | Unlocked key | Lock key | Recovery guard |
|---|---|---|---|---|
| `record` | Yes | No | No | No |
| `backup` | No | Yes | No | No |
| `file-key` | No | Yes, while the app lock is off | Yes, while the app lock is on | No |
| `file-key-old` | No | Yes | No | No |
| `file-key-kept` | No | Yes | No | No |
| `recovery` | No | No | No | Yes |

### The recovery key and its key ID

1. A recovery key is 32 bytes from Tink's random source. Tink makes it as
   a new `HkdfPrfKey`.
2. Its key ID is four bytes:

   ```text
   key ID = HKDF-SHA256(ikm = recovery key, salt = empty,
                        info = "shkriuss.app/v1/key-id", length = 4)
   ```

   Computed with Tink's PRF primitive on that `HkdfPrfKey`. Read as a
   big-endian 32-bit number, it is the Tink key ID of this recovery key
   in the `recovery` keyset and of every key derived from it.
3. The key ID is public. It lets an app say "this backup was made with
   another recovery key" before it tries to decrypt, and it gives the
   same key the same ID on every device with no coordination. HKDF
   outputs under different labels are independent, so the ID tells
   nothing about any key.
4. A new recovery key whose key ID is 0, or equal to the ID of any key in
   a keyset the app stores, is thrown away and made again. The chance is
   about 1 in 4 billion.
5. A wrapped file key names the key that sealed it only by its ID. So no
   ID may stand for two different keys in `file-key` and `file-key-old`.
   Entered words whose ID already stands for another key there are
   refused: nothing is stored, and the answer says that the key ID is in
   use. The chance is the same.

### Deriving keys

All derived keys come from Tink's key derivation primitive,
`KeysetDeriver`, with a `PrfBasedKeyDerivationKey` built on the
`HkdfPrfKey`. In plain terms each key is:

```text
key = HKDF-SHA256(ikm = recovery key, salt = empty,
                  info = label, length = 32)
```

HKDF is RFC 5869. An empty salt means 32 zero bytes, as the RFC says. The
label is ASCII text with no end byte.

| Keyset | Label | Derived key type |
|---|---|---|
| `record` | `shkriuss.app/v1/<app>/record` | XChaCha20-Poly1305, variant `TINK`, ID = key ID |
| `backup` | `shkriuss.app/v1/<app>/backup` | `AES256_GCM_HKDF_1MB` |
| `file-key` | `shkriuss.app/v1/<app>/file-key` | XChaCha20-Poly1305, variant `TINK`, ID = key ID |

1. `<app>` is the app name, for example
   `shkriuss.app/v1/water/record`.
2. Every app gets its own three keys. An app cannot compute the keys of
   another app from its own.
3. `v1` is the version of this derivation scheme. It changes only if the
   scheme changes.
4. A label is never reused for another key type or another purpose. New
   purposes get new labels. Labels that start with `shkriuss.app/v1/sync/`
   belong to sync ([Sync keys](#sync-keys)).
5. `KeysetDeriver` gives each derived key the ID and the primary flag of
   the recovery key it came from. With two recovery keys, each derived
   keyset has two keys, and the one from the current recovery key is the
   primary.
6. How the call is built: for each key of the `recovery` keyset, one
   `PrfBasedKeyDerivationKey` with that `HkdfPrfKey`, the derived key
   type of the table, and the same key ID. They go into one keyset with
   the same primary. The label is the argument that
   `KeysetDeriver.deriveKeyset` calls `salt`. It is HKDF's `info`, not
   HKDF's salt.
7. No data keys are derived for the app names `sync` and `catalog`.
   Those apps hold no data. A keeper refuses to derive `record`,
   `backup` and `file-key` for them in a request for keys. For `sync`
   it derives one keyset, which seals only the names of devices, and
   only in the two modes that the Sync app may use
   ([Sync keys](#sync-keys)).

### File keys

1. Every file has its own record in the database. The file ID is that
   record's `id`.
2. Each file content gets a new random file key: a Tink keyset with one
   `AES256_GCM_HKDF_1MB` key. New content, for example an edited file,
   gets a new key and a new stream.
3. The file is encrypted once, into a file stream. The same bytes are
   stored on the phone, sent to the server and stored on every other
   device. Nobody re-encrypts a file.
4. The file key is stored in the file's database row, as a wrapped file
   key: sealed by the `file-key` keyset.
5. The same wrapped bytes travel inside the file's sealed record and
   inside a backup. Sync and backup never unwrap a file key.
6. So the Sync app can move a file's ciphertext, and the data app can
   seal and open the file's record, without any key that is behind the
   prompt.

What protects a file key on the phone:

| App lock | The file key is sealed by | which is wrapped by | which needs |
|---|---|---|---|
| Off | `file-key` keyset | Unlocked key | An unlocked phone |
| On | `file-key` keyset | Lock key | The system prompt |

#### The file-key keyset without a recovery key

Adding files needs no recovery key. Until the app has one, `file-key`
holds one random key that exists only on this phone.

When the app gets its recovery-key-derived keys:

1. The old keyset is stored as `file-key-old`. Only then does the derived
   keyset become `file-key`. If `file-key-old` already exists, it is
   written again only to add keys, never to replace one. So doing this
   twice, after a stop in the middle, cannot lose the old keyset. Only
   start over adds keys, and the old words after a start over that
   stopped
   ([Starting over without the words](#starting-over-without-the-words)).
2. The app opens each wrapped file key with the old keyset and seals it
   again with the new one. It writes the row through `RecordWriter`.
   This can stop and go on later.
3. When no row is left, `file-key-old` is deleted. Only once `record`
   exists: before that, the setup is not finished. A damaged
   `file-key-old` is copied to the set-aside folder first. While a
   damaged database is put aside, the keys are kept for it
   ([The keys of a damaged database](#the-keys-of-a-damaged-database)).
   An app that
   stores files first flushes the new rows to storage, with a checkpoint
   of its write-ahead file. A power loss can take back a row that is not
   flushed, and only `file-key-old` opens the row before it. If the
   checkpoint cannot finish, `file-key-old` stays, and the app tries
   again later.
4. To open a wrapped file key, the app tries `file-key` first, then
   `file-key-old`. A `file-key-old` that is damaged, or whose hardware
   key is gone, counts as absent here, so the files that `file-key`
   sealed still open. The user can give up the others
   ([A damaged keyset file](#a-damaged-keyset-file)).
5. The app makes a backup, sends file records to sync and can turn the
   app lock on only when both are true: `record` exists, and
   `file-key-old` does not, not even in memory only. A file key sealed
   by a key that exists only on this phone must never leave it.
   `core/crypto` itself refuses to encrypt a backup and to turn the app
   lock on before that. It cannot tell which sealed record is a file's
   record, so the code that hands records to sync asks `core/crypto` for
   this state and holds file records back.
6. Sealing a file key again is not an edit by the user. It needs its own
   `RecordWriter` function, as restoring a backup and importing from sync
   get theirs ([ADR 0027](../adr/0027-record-fields-and-stamping.md),
   point 8). That function also covers deleted rows, because a deletion
   can be undone and the file must then open. It changes only the wrapped
   file key and the change number, and leaves `updatedAt` as it is. Each
   app says which of its tables hold wrapped file keys. The function is
   `RecordWriter.sealFileKeyAgain`
   ([data.md](../architecture/data.md#writes-that-are-not-edits)). Notes,
   the first app that stores files, uses it for its table `attachment`.
7. The keys of [thumbnails](../architecture/large-files.md#thumbnails)
   are not sealed again. The app deletes every thumbnail before
   `file-key-old` goes, and makes them again from their files.

#### The keys of a damaged database

**Start empty** puts a damaged database aside, with the encrypted files
that its rows name ([data.md](../architecture/data.md#a-damaged-file)).
Its rows hold the wrapped file keys, and nobody can seal them again. If
the app had no recovery key, only the random keyset opens them. The move
above finds no such row in the new, empty database, and would delete that
keyset at once. So
([ADR 0053](../adr/0053-the-old-file-keys-stay-with-a-damaged-database.md)):

1. The app says to `core/crypto` whether a damaged database may be put
   aside (`finishFileKeyMove(keepOld)`). "No" needs a certain answer:
   Android says that the folder is not there, or two answers agree that
   nothing is in it. A list of it ends without a failure and is empty, and
   then Android removes the folder. Neither is enough alone. On some
   storage a list can end early with no error, and ext4 on Linux 5.4 and
   older removes a folder that it cannot read. In every other case the
   keys are kept, also while the folder holds only the mark of a damaged
   database.
2. Then the keys of `file-key-old` go into `file-key-kept`, and only
   after that is `file-key-old` deleted. `file-key-kept` only gains keys.
   A `file-key-old` that is only in memory is stored again first.
   - A key that `file-key` holds is left out. After setups that stopped,
     `file-key-old` can hold it too
     ([Starting over without the words](#starting-over-without-the-words)).
     Kept, it would open every file without the prompt of the app lock.
     `file-key` opens what it sealed. If no key is left, nothing is kept.
   - If `file-key` does not open now, if `file-key-kept` cannot be
     written, or if a key ID would stand for two keys, `file-key-old`
     stays, and the move is still pending.
3. `file-key-kept` never opens or seals anything of the app that runs.
   So it stops no backup, no sync and no app lock. It only leaves the way
   open for a later version that reads such a database.
4. It is deleted when the user deletes the last database that was put
   aside, in Settings. A start of an app that stores files does it too, if
   none is there: the app may have stopped in between. Both need the
   certain answer of point 1.
5. It never leaves the phone, like `file-key-old`.
6. The app lock moves it to the new Unlocked key, as it moves `backup`.
   It does not go behind the system prompt
   ([What the prompt guards](#what-the-prompt-guards)). A damaged one is
   copied to the set-aside folder and removed then: no words repair it,
   and it must not hold the app lock back.

### Where keys are stored

| What | Where | Form |
|---|---|---|
| Hardware keys | Android Keystore | Cannot be read out |
| `record`, `backup`, `file-key`, `file-key-old`, `file-key-kept`, `recovery` | One file each in `shk-keys/` inside the app's no-backup files folder | Keyset wrapped by a hardware key (kind 5) |
| File keys | The file's database row | Wrapped file key (kind 4) |
| Files | The app's private storage | File stream (kind 2) |
| Thumbnails, each with a key of its own | One file each in `thumbnails/`, next to the folder of the files | The wrapped key (kind 4), then the picture (kind 2), both bound to [the thumbnail's ID](#associated-data) |
| The recovery key in the clear | Nowhere. On paper, with the user. | 24 words |
| A keyset file that was damaged, a `record` or `backup` that a start over replaced, or a `recovery` that was of no use | One file each in `shk-keys-set-aside/`, next to `shk-keys/`, named `<name>-<n>` | The bytes, as they were |
| The note of the recovery key | The file `shk-keys-recovery-key-id`, next to `shk-keys/` | The key ID of the app's recovery key: 4 bytes, big-endian, not encrypted |

1. Every app turns Android's own backup and device transfer off, as
   Catalog does (`android:allowBackup="false"` and data extraction rules
   that exclude everything).
2. A keyset file is replaced as rule 6 under "Hardware keys" says.
   - A file has the name of its keyset, with no ending: `record`,
     `backup`, `file-key`, `file-key-old`, `file-key-kept`, `recovery`.
   - While a file is replaced, the new one is written as `<name>.tmp`. A
     write that fails before the rename deletes it. One that a stop left
     behind is deleted at start, and only a file whose whole name is
     that one: a keyset file that Android cannot look at for a moment is
     never taken for it. If storage refuses the deletion, the app starts
     all the same, and each start tries again. No code reads a `.tmp`
     file. It must go all the same: one from a turn-off of the app lock
     that stopped before the rename holds the file keys under the
     Unlocked key, while the app lock is still on.
   - Before a damaged keyset file is written over or given up, before a
     start over removes a `record` or a `recovery` or writes over a
     `backup`, and before a `recovery` of another recovery key is written
     over, the file is copied to `shk-keys-set-aside/<name>-<n>`. The copy
     is written as a new file, flushed, renamed to the next free number
     without replacing anything, and the folder is flushed. A copy with the same
     bytes is not made twice. Nothing deletes a set-aside file.
   - The set-aside folder is not inside `shk-keys/`: there, a file the
     code does not know would stop rule 8 for good.
3. The app's storage is credential-encrypted. No part of an app runs
   before the first unlock after a restart.
4. The note of the recovery key says that a data app has, or had, a
   recovery key, and which one.
   - It is written just before `record`, in the same way as a keyset
     file (rule 6), and only if it does not say the same already. An app
     that has a `record` but no note writes it at start. Start over
     writes it also just before it removes a `record`.
   - It counts only while there is no `record` that opens
     ([Unfinished, or a new app](#unfinished-or-a-new-app),
     [A damaged keyset file](#a-damaged-keyset-file)). While `record`
     opens, `record` counts.
   - It is not in `shk-keys/`, for the reason the set-aside folder is
     not, and so that what loses the files there does not reach it.
   - It holds only the key ID, which is not secret and opens nothing.
     Each backup file and each sealed record names it too.
   - It is a weak proof: 4 bytes, which nothing protects. So a `backup`
     that opens goes before it, and a repair goes by it only if no keyset
     opens. A note that was changed can then make the app refuse the
     right words or take other words. It cannot open anything. Whoever
     can change it can delete the keyset files as well.
   - A damaged note, one that is not 4 bytes long, says only that the
     app had a recovery key, and checks no words.
   - The Sync app writes none. Its `record` is the name key, which the
     words do not bring back.

### Keys in memory

1. The recovery key is in memory only while it is created, entered,
   shown, used to derive keys (also for another app, in a handover), or
   checked before the app lock is turned on (also, in a keeper, four
   words for another app). Then every reference is dropped.
2. The `record` keyset is loaded when needed and may stay for the life of
   the process.
3. The `backup` keyset is loaded for one backup or restore and then
   dropped.
4. The `file-key` keyset is loaded when a file is opened or added. With
   the app lock on it is loaded by the prompt and dropped when the app
   locks.
5. Every keyset except `record` is dropped when the phone's screen
   turns off while the app is on the screen. The app sees this as its
   screen stops, while the phone is no longer interactive. With the app
   lock off, the app also drops them whenever it leaves the screen. They
   load again without a prompt. A backup, a restore or a file that is
   being read or written at that moment may finish. Nothing new starts.
   - An app that waits in the background with the app lock on and a
     timer keeps `file-key` in memory until it comes back or locks.
     Android holds the screen-off broadcast back while such an app
     waits, and work after a screen stopped is not sure to run.
     `ACTION_SCREEN_OFF` cannot be declared in a manifest. So such an app
     may not learn in time that the screen was off.
   - A screen-off broadcast that arrives after the screen is on again is
     ignored. A lock then would show the app's content first and lock
     after.
   - With "When it leaves the screen", the keys are dropped as the app
     leaves, so nothing waits. The user guide says so
     ([app-lock.md](../user/app-lock.md#when-the-app-locks)).
6. Kotlin cannot wipe memory for certain. Dropping references is the best
   the app can do. Keys are held as Tink objects, never as text.
7. Every keyset in memory is dropped when any keyset file is written or
   removed. The next use reads the files again. A keyset kept from before
   a change that failed half way would seal with the wrong key. Only the
   app lock keeps `file-key` again right after its own write.
   - A write or a removal that failed drops them too. The file may be
     changed or gone all the same, and what its old keyset sealed from
     then on might not open after the next start.
   - A `file-key` or a `file-key-old` whose file does not open any more
     is the only one left. The change of another file does not drop it,
     also while nobody can say whether its file opens. It stays while the
     app stores it again, whether that works or not
     ([Turning it on, unlocking, turning it off](#turning-it-on-unlocking-turning-it-off)).
   - A `file-key` in memory stays after a write that failed, if it is the
     very keyset that was written. It fits the old file and the new one.
   - A change of `file-key-kept` drops nothing. That keyset is never held
     in memory and seals nothing. So an unlocked app stays unlocked when
     the user deletes a damaged file.

## Sync keys

`core/crypto` makes, uses and stores them (`SyncKeys`, `DeviceJoin.kt`,
`KeySetup.beginSignDevice` and `KeySetup.signDeviceWithWords`). The
server checks both signatures (`backend/src/signatures.ts`). What each
key is for, how a device joins and what the server checks are in
[sync-protocol.md](../architecture/sync-protocol.md#keys-and-identity).
This section fixes the keys themselves. Decision:
[ADR 0009](../adr/0009-sync-protocol-and-server.md), points 14 to 18.

| Key | Kind | Where | Signs or seals |
|---|---|---|---|
| Device key | ECDSA, curve P-256, SHA-256. Made by the Android Keystore. | The Sync app's Keystore | Every request of the device |
| Account key | Ed25519. Made from the recovery key. | Nowhere. In memory for one signature. | Who may join, and a new account key |
| Name key | The `record` keyset of the app name `sync` | The Sync app, under its Background key | The names of devices |

### The device key

The fifth hardware key of the suite, and the only one that signs. Only
the Sync app has one.

| Setting | Value |
|---|---|
| Algorithm | EC, curve `secp256r1` |
| Purposes | Sign |
| Digest | SHA-256 |
| `setIsStrongBoxBacked(true)` | Where the phone has StrongBox |
| `setUnlockedDeviceRequired(true)` | No |
| `setUserAuthenticationRequired(true)` | No |

1. It has the settings of a Background key, so that sync goes on while
   the phone is locked. StrongBox must support this curve.
2. Its alias is `shk.device.<number>`. The rules for making, replacing
   and losing a hardware key apply
   ([Hardware keys](#hardware-keys)): the next number, counted over the
   device keys that the Keystore lists, never an alias that exists,
   StrongBox first and then without it. The Sync app stores the number
   first and then makes the key, so a stop in between makes the key
   under the same number at the next try. A device key is gone only as
   rule 1 says.
3. A device key belongs to one server. The Sync app makes a new one
   each time it starts to join, and deletes the key when the device
   leaves or was removed.
4. The public key is given out as 65 bytes: `04`, X, Y. The **device
   ID** is the first 16 bytes of the SHA-256 of those 65 bytes.
5. The Keystore signs with `SHA256withECDSA` and gives the signature in
   its DER form. `core/crypto` turns it into 64 bytes, r and then s,
   each 32 bytes, which is what the server checks. It takes only a
   well-formed sequence of two positive integers that fit in 32 bytes.
6. `core/crypto` puts the signed bytes of a request together itself,
   with type `10`, so that a device key signs nothing else. Before each
   signature it checks that the key under the alias still has the
   public key the caller names.
7. A lost device key loses nothing. The device joins again with a new
   one.

### The account key

1. Its 32 private bytes are:

   ```text
   HKDF-SHA256(ikm = recovery key, salt = empty,
               info = "shkriuss.app/v1/sync/account", length = 32)
   ```

   They are the private key of Ed25519, as RFC 8032 defines it. The
   public key is the 32 bytes that RFC 8032 gives for it.
2. Tink makes the key and signs: its Ed25519 key without a prefix, so
   that a signature is the 64 bytes of RFC 8032 and nothing more.
3. `core/crypto` makes it only while it holds the recovery key for
   another reason already: in a keeper inside the step of a system
   prompt, or in an app where the user just entered all 24 words. It
   signs one statement and drops the key. The key is never stored,
   never handed to another app, and never leaves `core/crypto`.
4. After a new recovery key there are two account keys, one for each
   recovery key in the `recovery` keyset. The old one then signs only
   two things: the statement that names the new one, and a join
   statement for a server that has not taken the new key yet.
5. The key signs only the two statements of
   [sync-protocol.md](../architecture/sync-protocol.md#the-statements).
   A device key signs only a request
   ([Signed requests](../architecture/sync-protocol.md#signed-requests)).
   All three start with `SHKSYNC`, a version and a type byte, so that
   no signature can be taken for another.

### The name key

1. The `record` keyset that the recovery key derives for the app name
   `sync`: label `shkriuss.app/v1/sync/record`, XChaCha20-Poly1305,
   variant `TINK`, ID = key ID, as every `record` keyset.
2. The Sync app stores it as `record` in its own `shk-keys/`, wrapped
   by its own Background key.
3. It seals one thing: the name of a device, as a sealed record
   (kind 1) under the device ID: its 16 bytes are the record ID in the
   associated data. The plaintext is `01` and the name in UTF-8. A name
   has 1 to 40 code points, at most 160 bytes, no control character, no
   line or paragraph separator, and no space at either end. A sealed
   name that holds anything else is "damaged or changed".
4. It is not a data key. No record of any app opens with it, because
   every app's `record` key comes from that app's own label. Only the
   Sync app stores it: `core/crypto` refuses to store a name key in any
   other app, where it would take the place of that app's own `record`.
5. A new name key takes the place of the old one. A damaged one is
   first copied to the set-aside folder. When the phone leaves, or
   stops for any reason but a version, the name key and its Background
   key are deleted. A stop for a version keeps them, for the day the
   versions match again.

### The handover format, version 2

Version 1 hands a data app its keys. Version 2 adds three modes. The
checks, the screens and the prompt of
[Setting up a second app on the same phone](#setting-up-a-second-app-on-the-same-phone)
stay as they are, with the changes below.

| Mode | Who may ask | What the keeper gives |
|---|---|---|
| Sign a device | Only the Sync app | A join statement with its signature, the account public key, and the name key |
| A new account key | Only the Sync app | A new account key statement with the old key's signature, and the name key for both recovery keys |
| New keys | A data app that has keys of an older recovery key of this keeper | The three keysets, with the new key as the primary |

1. The Sync app passes the caller check only for the first two modes.
   In every other mode it is refused, as before. No other app may ask in
   them. The Sync app passes when it is `app.shkriuss.sync`, with
   `.preview` exactly when the data app is a preview, and has exactly
   one signer whose certificate bytes are the data app's own current
   certificate.
2. In the two modes of the Sync app the request carries the server's
   ID and address, and the keeper's screen names the server. In "Sign
   a device" the request also carries the device's public key.
3. In "New keys" the asking app takes the keysets only if they hold
   its own current key, the same ID and the same key, as a key that is
   not the primary. Else it refuses them, as it refuses the keys of
   another recovery key in version 1.
4. A reader of version 2 still reads version 1. An asking app writes a
   request in the first version that has its mode: version 1 for the
   keys and the check of four words, so that a keeper of an older
   version still answers them, and version 2 for "Sign a device".
5. Only "Sign a device" is built. The other two come with
   [a new recovery key](../architecture/sync-protocol.md#a-new-recovery-key).

The request of "Sign a device", in the extras of the intent that opens
the data app's handover screen:

| Name | Type | Content |
|---|---|---|
| `app.shkriuss.handover.REQUEST_VERSION` | int | `2` |
| `app.shkriuss.handover.MODE` | string | `SIGN_DEVICE` |
| `app.shkriuss.handover.SERVER_ID` | bytes | The server ID, 16 bytes |
| `app.shkriuss.handover.SERVER_ADDRESS` | string | The address, as a statement holds it |
| `app.shkriuss.handover.DEVICE_PUBLIC_KEY` | bytes | 65 bytes, a point of P-256 |
| `app.shkriuss.handover.KEY_ID` | int, only if there | The key ID of the recovery key to sign with. Missing: the current one. |

A request with a value that a statement cannot hold is refused as
`REFUSED`: a server ID that is not 16 bytes, an address that is not
`https://`, a lower-case host name and a port other than 443 if any, 9
to 255 characters, or a host of digits and dots only, or a public key
that is not on the curve.

The result, with `RESULT_OK`:

| Name | Type | Content |
|---|---|---|
| `app.shkriuss.handover.VERSION` | int | `2` |
| `app.shkriuss.handover.STATEMENT` | bytes | The join statement |
| `app.shkriuss.handover.SIGNATURE` | bytes | Its Ed25519 signature, 64 bytes |
| `app.shkriuss.handover.ACCOUNT_PUBLIC_KEY` | bytes | 32 bytes |
| `app.shkriuss.handover.NAME_KEY` | bytes | Tink's binary keyset of the name key: one key, under the statement's key ID |

The Sync app takes it only if all of it fits: the version, a join
statement of the protocol's layout, the signature of that account key on
it, and the name key under the statement's key ID. It then checks that
the statement names the server, the address, the device key and, if it
asked for one, the key ID of its request. A higher version is "update
both apps"; anything else is "unreadable".

Without keys, the result is cancelled, and `app.shkriuss.handover.REFUSAL`
says why, as in version 1: `REFUSED`, `UPDATE`, `NOT_KEEPER` (the app
has no keys, or its kept copy is gone, damaged or
[another recovery key](#a-kept-key-that-is-another-recovery-key)), or, in
version 2 only, `OTHER_KEY`: the request named a key ID that this app has
no keys of. The app says so before it shows anything else.

How a data app signs:

1. **A keeper.** It names the Sync app, the server and the short name
   of the key. **Allow** opens the system prompt of the Recovery guard.
   Inside the prompt step it opens the kept `recovery` keyset, takes
   the recovery key that the request names, or else the current key of
   its own `record`, the one its screen named, makes the account key,
   signs the join statement with the time of that moment, derives the
   name key, and drops the recovery key and the account key. If the
   kept keyset does not hold that key, it signs nothing
   ([A kept key that is another recovery key](#a-kept-key-that-is-another-recovery-key)).
   The account key's private bytes are wiped; the
   copies that Tink's objects hold go with them, as for every key in
   memory.
2. **An app that has its keys but does not keep the recovery key.** It
   shows the same question. **Allow** opens the screen of all 24 words,
   as when the words are entered. It takes the words only if their key
   ID is the one the request names, or its own current one, and its
   `record` keyset holds the key they derive. Else: "These words are
   for another recovery key." Then it signs as a keeper does, with no
   system prompt. Nothing is stored, and the app does not become a
   keeper. Decided by the owner.
3. **An app with no keys** signs nothing: `NOT_KEEPER`.

The status provider of ADR 0041, point 13, also answers the Sync app.
Its answer is still version 1. It names the key ID of the app's keys
whenever it has them, and says separately whether it keeps the key. So
the Sync app lists keepers, and, with none, the apps that have keys, for
the words. A data app of an older version does not know the Sync app as
a caller: its status provider gives Sync no answer, and its handover
screen answers `REFUSED`. Sync lists such an app, and one that Android
holds stopped, as one that gave no answer, with "Update Water, or open
it once" ([Sync's specification](../apps/sync/spec.md#the-join-steps),
decided by the owner).

Test vectors for the device ID, the account key, a statement, a signed
request, the name key and a sealed name are in
[Test vectors](#sync-the-account-key-a-statement-and-a-signed-request).
The server's tests check the first four, and `SyncVectorsTest` in
`core/crypto` checks all of them with Tink.

## Nonces and key IDs

Our code never makes a nonce.

| Where | Nonce | Made by |
|---|---|---|
| Sealed record, wrapped file key | 24 random bytes, new for every encryption, stored in the blob | Tink |
| File and backup stream | 32-byte random salt and 7-byte random prefix per stream, stored in the stream's header. The nonce of a segment is prefix + segment number + last-segment flag. | Tink |
| Keyset wrapped by a hardware key | 12 random bytes, new for every encryption, stored in the blob | The Android Keystore |

- A 24-byte random nonce is safe for any number of records under one key.
  That is why records use XChaCha20-Poly1305.
- A stream never reuses a nonce: every stream has its own derived key,
  and inside a stream the segment number counts up.
- The Keystore refuses a caller's own IV by default. The setting that
  allows it is never used.

Key IDs:

- A sealed record and a wrapped file key start with Tink's five-byte
  prefix: the byte `01`, then the four-byte ID of the key that sealed
  them. This is Tink's `TINK` variant. Tink picks the key by this ID.
- For keys derived from a recovery key, that ID is the recovery key's key
  ID. So the blob names the recovery key it needs.
- The random `file-key` key of an app with no recovery key gets a random
  ID from Tink. File keys also get random IDs. Those IDs are never used
  to find a key.
- Streams have no key ID. That is Tink's format. If a keyset holds
  several keys, Tink tries each. A backup file therefore carries the key
  ID in its own header (see [kind 3](#kind-3-backup-stream)).
- A keyset wrapped by a hardware key names the kind and number of the
  hardware key.

## Blob layouts

Numbers that take more than one byte are big-endian. Offsets start at 0.

### The header

Every blob starts with five bytes:

| Offset | Size | Value |
|---|---|---|
| 0 | 3 | `53 48 4B`, the ASCII letters `SHK` |
| 3 | 1 | Version of this kind's layout. Today always `01`. |
| 4 | 1 | Kind |

| Kind | Blob |
|---|---|
| `01` | Sealed record |
| `02` | File stream |
| `03` | Backup stream |
| `04` | Wrapped file key |
| `05` | Keyset wrapped by a hardware key |

### Associated data

For every blob:

```text
associated data = the blob's own bytes before the ciphertext part
                  + context
```

| Kind | Bytes before the ciphertext part | Context |
|---|---|---|
| 1 | Header (5) | Record ID, 16 bytes |
| 2 | Header (5) | File ID, 16 bytes |
| 3 | Header (5) | The whole backup header, as bytes |
| 4 | Header (5) | File ID, 16 bytes |
| 5 | Header, hardware key kind and number (10) | Keyset name, ASCII |

1. An ID is the 16 bytes of the UUID, in the order of its 32 hex digits.
   `00112233-4455-4677-8899-aabbccddeeff` is `00 11 22 ... EE FF`. Only
   the 36-character form is taken, with hex digits in either case.
2. The context is either 16 bytes or the last and only part of variable
   length. So two different inputs never give the same associated data.
3. The kind byte is inside the associated data. A blob of one kind never
   opens as another kind, even under the same key.
4. The app name is not in the associated data. It is in the key: every
   derived key is derived for one app.
5. What this stops: a blob moved to another record or file, a blob read
   as another kind, a changed version or kind byte, and a keyset file
   renamed to another keyset.
6. **The thumbnail's ID.** For the two blobs of a thumbnail, the file ID
   in this table is the ID of its file with the version digit 8 in place
   of 4, the 13th hex digit. Every record has a version 4 ID, so no record
   and no file has such an ID. A thumbnail put in the place of a file, or
   of another thumbnail, does not open
   ([The bytes of a thumbnail](../architecture/large-files.md#the-bytes-of-a-thumbnail)).

### Kind 1: sealed record

| Offset | Size | Content |
|---|---|---|
| 0 | 5 | Header: `53 48 4B 01 01` |
| 5 | 1 | `01`, Tink's prefix version |
| 6 | 4 | Key ID |
| 10 | 24 | Nonce |
| 34 | n | Ciphertext, as long as the plaintext |
| 34 + n | 16 | Poly1305 tag |

- Bytes 5 to the end are exactly what Tink's `Aead.encrypt` returns for
  an `XChaCha20Poly1305Key` of variant `TINK`.
- Keyset: `record`. Associated data: header + record ID.
- Length: plaintext + 50.
- The plaintext is the record as
  [sync-protocol.md](../architecture/sync-protocol.md#the-sealed-record)
  lays it out. For the name of a device it is the byte `01` and the
  name ([The name key](#the-name-key)).
- The reader takes the record ID from what came with the blob. If the
  sender lied about the ID, the blob does not open.
- The whole record is in memory while it is sealed or opened. Records are
  small. Files are not records.

### Kind 2: file stream

| Offset | Size | Content |
|---|---|---|
| 0 | 5 | Header: `53 48 4B 01 02` |
| 5 | 1 | `28`, Tink's stream header length, 40 |
| 6 | 32 | Salt |
| 38 | 7 | Nonce prefix |
| 45 | ... | Segments |

- Bytes 5 to the end are exactly what Tink's
  `StreamingAead.newEncryptingStream` writes for `AES256_GCM_HKDF_1MB`.
  Tink sees the stream starting at byte 5.
- Key: the file's file key. Associated data: header + file ID.
- Inside Tink's format:
  - Stream key = HKDF-SHA256(ikm = file key, salt = the salt, info = the
    associated data, length = 32).
  - Each segment is AES-256-GCM: ciphertext, then a 16-byte tag.
  - Nonce of segment i = nonce prefix (7) + i as 4 bytes + one byte that
    is `01` for the last segment and `00` for all others.
  - The first segment holds up to 1,048,520 bytes of plaintext. Every
    later one holds up to 1,048,560.
  - The last segment may be shorter. An empty file is one segment with no
    plaintext.
- Length for a plaintext of P bytes: 5 + 40 + P, plus 16 for each
  segment. There is one segment if P is at most 1,048,520. Each further
  1,048,560 bytes, or part of them, add one more.
- What Tink's format gives: a cut stream fails, because no segment says
  "last". Segments that are swapped, repeated or dropped fail, because
  the segment number is in the nonce. A reader may jump to any segment
  and check it alone, so a large file can be read from the middle.
- **Reading from the middle** (`FileKey.decryptingChannel`) is Tink's
  `StreamingAead.newSeekableDecryptingChannel` over the same bytes, with
  the same key and the same associated data. Tink takes the length of the
  file from the length of the stream, unchecked. So the call gets the
  size that the file's record says. It refuses a stream of another length
  than that size gives, and it checks the last segment before it gives
  out a byte. Plain bytes come only from a segment that passed.
- A reader gets the segments it has read so far before it reaches a cut.
  So a file counts as whole only when its stream has ended without an
  error.
- Tink reads up to 2^31 segments, about 2,000 terabytes.

### Kind 3: backup stream

| Offset | Size | Content |
|---|---|---|
| 0 | 5 | Header: `53 48 4B 01 03` |
| 5 | ... | A Tink stream, as in kind 2 |

- Keyset: `backup`. Associated data: header + the whole backup header.
- The backup header, the place of this stream in the file, and what is
  inside the stream belong to
  [ADR 0008](../adr/0008-backup-file-format.md). They are in
  [backup-format.md](../architecture/backup-format.md). This page asks
  five things of that format:
  1. The backup header is not secret and is given to `core/crypto` as
     the context, byte for byte.
  2. It contains the key ID, so the app can say "wrong recovery key"
     before it decrypts.
  3. A backup never contains the recovery key, any keyset, or anything
     wrapped by a hardware key.
  4. A backup contains file keys only as wrapped file keys, exactly as
     they are in the rows.
  5. A restore changes nothing in the app until the whole stream has
     ended without an error. A cut backup fails only where it is cut.

### Kind 4: wrapped file key

| Offset | Size | Content |
|---|---|---|
| 0 | 5 | Header: `53 48 4B 01 04` |
| 5 | 1 | `01`, Tink's prefix version |
| 6 | 4 | ID of the `file-key` key that sealed it |
| 10 | 24 | Nonce |
| 34 | n | Ciphertext |
| 34 + n | 16 | Poly1305 tag |

- Keyset: `file-key`. Associated data: header + file ID.
- The plaintext is the file key as Tink's binary keyset:
  `TinkProtoKeysetFormat.serializeKeyset`. Today that is 123 to 131
  bytes, most often 131, so the blob is 173 to 181 bytes. The length
  depends on the random ID that Tink gives the file key. Code never
  checks or assumes this length.
- Sealing a keyset with an AEAD is how Tink itself stores a keyset under
  another key. Doing it for one key per file is our use of two Tink
  primitives together, not a primitive of its own.
- The keyset says its own parameters. So a later change of segment size
  needs no new version here.

### Kind 5: keyset wrapped by a hardware key

| Offset | Size | Content |
|---|---|---|
| 0 | 5 | Header: `53 48 4B 01 05` |
| 5 | 1 | Hardware key kind: `01` Background, `02` Unlocked, `03` Lock, `04` Recovery guard |
| 6 | 4 | Hardware key number |
| 10 | 12 | IV |
| 22 | n | Ciphertext |
| 22 + n | 16 | GCM tag |

- Bytes 10 to the end are exactly what Tink's `AndroidKeystore` AEAD
  returns, and what the direct cipher call returns for the prompt keys.
- Key: the hardware key `shk.<kind>.<number>`. Associated data: the first
  10 bytes + the keyset name (`record`, `backup`, `file-key`,
  `file-key-old`, `file-key-kept` or `recovery`).
- The plaintext is the keyset as Tink's binary keyset.
- The reader checks that the hardware key kind is one that may wrap this
  keyset. For example `recovery` under any kind but 4 is refused.

Why not Tink's `serializeEncryptedKeyset` for kinds 4 and 5: it does the
same encryption, but adds a second copy of the key types and IDs in the
clear, and it hides the IV inside a protobuf message. The prompt needs
the IV before it decrypts.

### Reading a blob

A reader answers with one of these, and nothing more detailed:

| Answer | When |
|---|---|
| Not one of ours | The first three bytes are not `SHK` |
| Made by a newer version of the app | The version byte is higher than the reader knows |
| Wrong kind | The kind byte is not the one expected here |
| Needs another recovery key | Kinds 1 and 4: the key ID is not in the keyset. The answer names the key ID. |
| Needs keys this app does not have now | The hardware key is gone, or the app is locked |
| Damaged or changed | Tink or the Keystore refuses the blob. Also for a stream that fails at any segment. |

No answer contains plaintext or key bytes.

How a reader gets to its answer:

1. It checks the magic first, then the kind, then the version. The
   version is the version of that kind's layout, so it is read only when
   the kind is the expected one. A version byte `00` is "damaged or
   changed".
2. Fewer than three bytes, or other bytes than `SHK`, is "not one of
   ours". `SHK` on a blob that is shorter than the smallest blob of its
   kind is "damaged or changed".
3. Whatever a reader refuses for its content is "damaged or changed": a
   keyset with another key type or other parameters, a hardware key kind
   that may not wrap this keyset, a hardware key kind outside 1 to 4,
   and a hardware key number 0.
4. "Needs keys this app does not have now" is also the answer when the
   keyset file does not exist, when its hardware key is not usable now,
   when a kind 5 blob names a hardware key that does not exist, and when
   a blob is to be made but its keys are not there.
5. For a wrapped file key, `file-key` is tried first and then
   `file-key-old`. If neither opens it, the answer is "damaged or
   changed" when one of them holds the key ID the blob names, and "needs
   another recovery key" when none does.
6. A record ID or a file ID that is not a UUID is a mistake of the code
   that calls, not an answer about a blob.
7. A read of the storage that fails while a stream is decrypted stays a
   failed read. It is not turned into "damaged or changed".

## The app lock

The app lock is optional and is set per app. Its screens are in
`android/core/security`
([security-screens.md](../architecture/security-screens.md#the-app-lock)).
This section fixes what it means for keys.

### What the prompt guards

| Behind the system prompt | Not behind the system prompt |
|---|---|
| The `file-key` keyset, while the app lock is on. With it: every file key, so every file and attachment. | The `record` keyset |
| The `recovery` keyset, always | The `backup` keyset |
| | The `file-key-kept` keyset, while a damaged database is put aside. With it: the files that were put aside, if they are from before the recovery key. |
| | The database rows. The app lock only hides them behind a screen ([ADR 0004](../adr/0004-room-on-system-sqlite-no-sqlcipher.md)). |

Every app has a `file-key` keyset once it has a recovery key, also an app
with no files. So the prompt always unlocks a real hardware key.

### Rules

1. The app lock can be turned on only if all of these are true:
   - the phone has a screen lock,
   - the app has its recovery-key-derived keys,
   - `file-key-old` does not exist.
2. Turning it on checks the recovery words first. That proves the paper
   copy exists before the app depends on it.
   - A keeper app asks for four of the words, at positions it picks at
     random, and compares them with the kept recovery key.
   - An app that does not keep the recovery key asks for all 24 words, on
     the screen of "Entering it". Words that give this app's own `record`
     key are the proof: they must be the current recovery key of the
     stored `record`. It asks for no four words on top. The key is not
     kept by this check. Keeping stays the user's own choice on the
     security screen. The owner decided this.
   - `core/crypto` enforces the check: turning on needs a `WordsProof`,
     which only `checkFourWords`, `checkAllWords` and `checkWordsAtKeeper`
     make. None of them stores anything or drops a key from memory. A proof names the key ID of the
     `record` key it was checked against, and turning on refuses a proof
     whose key ID is not the one of the `record` key stored now.
   - In a keeper app, the kept recovery key that was read for the four
     words leaves memory when the screen stops, as on the screen that
     shows the words. A turn of the phone does not count. The prompt asks
     again on the way back.
   - An app that does not keep the key can let a keeper check four words
     for it instead, when a keeper of its recovery key is on the phone
     ([ADR 0041](../adr/0041-the-handover-between-apps.md), point 19).
     The keeper shows the prompt of its Recovery guard, asks four words
     at random positions against its kept key, and hands over the asking
     app's keys marked "words checked", made from the kept key alone.
     The asking app takes that as the proof only if the one `record` key
     that comes back is the current key of its own stored `record`,
     under the same ID: `KeySetup.checkWordsAtKeeper` makes the third
     kind of `WordsProof`. Older keys that its `record` holds after a new
     recovery key do not count. Nothing is stored by the check.
3. Why rule 1: the Lock key is removed when the screen lock is removed.
   The `file-key` keyset is then gone from the phone. Because it derives
   from the recovery key, the words bring it back. A random keyset could
   never come back.
4. The screen that turns the app lock on says plainly: if the screen lock
   is removed and the recovery words are lost, the files of this app on
   this phone can never be opened again. The user guide says the same.
   The owner accepted this case.
5. The app lock is on exactly when the `file-key` keyset file names a
   Lock key. Nothing else stores that state. So a stop in the middle of
   turning it on or off leaves it clearly on or clearly off.
6. If the file names a Lock key that no longer exists, or Android says
   the key is permanently invalidated, the app lock is off and the app
   says that it was reset. See "When things change".
7. So the code knows three states: on (the file names a Lock key that
   exists), reset (it names one that is gone), and off.
   - If the first bytes of the file cannot be read, it names no key, so
     the state reads as off, but nobody can tell (`isStateCertain` is
     false). Notifications then hide their text, also those already
     shown. If the phone has a screen lock, the app lock may be on, and
     the app counts it as on: its screens
     wait for the system prompt ("Unlock"). The file keys stay closed
     until the words repair the file ([A damaged keyset
     file](#a-damaged-keyset-file)).

### Turning it on, unlocking, turning it off

Turn on:

1. Check the recovery words (rule 2). In a keeper app this reads the
   kept recovery key, so it is one prompt of the Recovery guard, and
   then four words. If the kept key cannot be read, or is another
   recovery key than the app's, it is all 24 words. In an app that does
   not keep the key, it is all 24 words and no prompt, or the prompt and
   four words in a keeper of the same key.
2. Make a new key of the kind that wraps `file-key` now, the Unlocked
   key. Move the other keysets of the old one to it. `file-key` stays under the old key for
   now.
3. Make a new Lock key.
4. Show the system prompt for an encrypt operation with that key.
5. Wrap the `file-key` keyset with it and replace the keyset file. The
   app lock is now on.
6. Delete the old key of step 2. Without steps 2 and 6, an old copy of
   the keyset file that is still somewhere on the phone's storage could
   be opened without the prompt.

So turning the lock on shows two prompts in a keeper app, and one in an
app that does not keep the key: two when a keeper checks its words.

The order is the owner's decision. Making the Lock key and wrapping
`file-key` first, and replacing the old key only then, would not be
safe: a stop right after that would leave the old key in place for
good, because nothing records that the last step is still due. In this
order a stop at any point is harmless:

- Before step 5 the app lock is off and every keyset opens. A key that
  was made and that no file names yet is deleted at a later start
  (rule 8).
- After step 5 no file names the old key. If step 6 did not happen, a
  later start deletes it, as soon as the header of every keyset file can
  be read, and every other file that the key could wrap opens under
  another key or is missing (rule 8). That is so too if storage goes on
  failing at the end of step 5, with the new file in place (rule 6): the
  app lock is on, and a power loss could still bring the old file back,
  which only the old key opens (rule 7).
- If the prompt is cancelled, the app lock stays off and the new Lock
  key is deleted. The other keysets already sit under the new key of
  step 2. The next try has nothing to move.
- No two operations with hardware keys are open at the same time.

Unlock:

1. Read the IV from the `file-key` keyset file. Start a decrypt operation
   with the Lock key.
2. Show the system prompt for that one operation.
3. Decrypt, in the order of calls given under "Where Android does the
   work". The keyset stays in memory until the app locks.

One prompt, one operation, one unlock. No other key is behind this
prompt.

While the state cannot be read (rule 7), no Lock key can be named. The
prompt then has no operation: it opens only the screens, and no key
comes into memory.

Turn off, while unlocked:

1. Wrap the `file-key` keyset with the Unlocked key. Open the new blob
   again to check it. Replace the keyset file.
2. Delete the Lock key.

If the app finds the Lock key gone while the `file-key` keyset is still
in memory, it does the same at once. Then no words are needed. If the
file cannot be written now, the keyset stays in memory, and the next use
tries again. This helps only if the app was unlocked when the screen lock
was removed.

It does the same, with the app lock on or off, for a `file-key` or a
`file-key-old` that is in memory when its file or its hardware key is
gone for certain. Two looks must say so. One wrong read can name another
hardware key, and must not turn an app lock off. Before words, keys from
another app or a start over write anything, this must have worked. If it
cannot work now, nothing is written, and the app says "not usable now". A
hardware key that a failed try made is deleted again (rule 7). If the
screen turns off before a try works, the keyset is dropped like any
other, and only the words can bring back `file-key`. Nothing brings back
`file-key-old`.

It also does the same for a `file-key` or a `file-key-old` in memory
whose file is damaged. The damaged file is copied to the set-aside folder
first. This needs a look into the files. So it is done when the security
screen shows, and before words, keys from another app, a start over or
giving up change anything. A `file-key` that the system prompt brought
into memory is left out: stored under a key that needs no prompt, it
would turn the app lock off. The words repair that file.

### What works while an app is locked

| Task | App locked, phone unlocked | Phone locked |
|---|---|---|
| Seal changed records and hand them to the Sync app | Works | Works |
| Take in sealed records and write them to the database | Works | Works |
| Hand out and take in file ciphertext | Works. No key is needed. | Works |
| Records of files, in both directions | Work. The file key travels wrapped. | Work |
| Alarms and notifications | Work. They need rows only. While the app lock is on they show no text, unless the user asks ([notifications.md](../architecture/notifications.md#while-the-app-lock-is-on)). | Work |
| Open or add a file | Needs the prompt | No |
| Backup and restore | Started in the app, so the app is unlocked | No |
| Show the recovery key, set up another app | Needs its own prompt | No |
| Re-wrap file keys after a new recovery key | Needs the app unlocked | No |

- File ciphertext that arrives while the app is locked is stored as it
  is. It is checked when the file is first opened, segment by segment.
- "Phone locked" assumes the phone was unlocked once since it started.
  Before that, no app of the suite runs.
- The Sync app reaches the server while the phone is locked: its
  device key needs no prompt ([Sync keys](#sync-keys)).

## The recovery key

### What it is for

The recovery key is the account. Whoever has it can read every backup
and all synced data. If it is lost together with every device, nobody can
help ([ADR 0007](../adr/0007-recovery-key-instead-of-passwords.md)).

The copy an app keeps on the phone is a convenience, not a backup. It is
gone when the screen lock is removed, when the app's data is cleared and
when the phone is lost. The paper copy is the backup.

### Creating it

1. The app makes the recovery key and computes its key ID.
2. It shows the 24 words. It tells the user to write them on paper, in
   order, and to keep the paper somewhere safe.
3. The user confirms: the app asks for four of the words, at positions it
   picks at random. A wrong answer goes back to step 2.
4. Only now does the app derive `record`, `backup` and `file-key`, wrap
   them and store them, in this order: `file-key-old` if a random
   `file-key` exists, then `file-key`, `backup`, the
   [note of the recovery key](#where-keys-are-stored), and `record` last.
   The app has its derived keys when `record` exists. If the app stops
   before that, the user enters the words again and the steps run again.
   Each step can be done twice without harm.
   - Before anything is stored, the app looks at every derived keyset
     that is stored already and opens. `backup` and `record` must be the
     ones this recovery key derives. `file-key` must be the one it
     derives, or the old keyset: the one `file-key-old` holds, or, if
     there is no `file-key-old` yet, any other keyset, which then becomes
     `file-key-old`. If `file-key-old` holds the one that this recovery
     key derives, a start over from it stopped: `file-key` can then be
     any other keyset too, and its keys join `file-key-old`. So can it
     if `backup` opens: that start over did not store its own yet. If
     neither `record` nor `backup` opens, `file-key` must be exactly the
     one that this recovery key derives, or the note of the recovery key
     must name it. After a start over that stopped, the first is not
     always enough
     ([Starting over without the words](#starting-over-without-the-words),
     point 6). An app that has no note then, but whose app lock is
     on, checks the `file-key` that the prompt unlocked: the app lock
     needs a finished setup, so that keyset is a derived one. While the
     app is locked, the answer is "not usable now".
   - If that check fails, nothing is stored and the answer is "a
     different recovery key". So after a stop, only the same words can
     finish a setup that already stored a derived keyset. Other words
     would leave keysets of two recovery keys, or lose the keys of files
     that were added in between. The owner decided this.
     A user who cannot give the same words can start over
     ([Starting over without the words](#starting-over-without-the-words)).
   - A stored keyset that cannot be opened now stops the setup, and
     nothing is written: "not usable now" if its hardware key cannot be
     used or its file cannot be read. A damaged file stops it too, with
     "damaged or changed". But proven words repair a damaged file
     ([A damaged keyset file](#a-damaged-keyset-file)) and one that
     cannot be read
     ([A keyset file that cannot be read](#a-keyset-file-that-cannot-be-read)).
     A damaged `file-key-old` does not stop it, and is left as it is.
   - While no setup is finished, the app looks at the files before it
     shows or asks for any words, so that nobody writes or types 24
     words for nothing. While Android cannot read `file-key`,
     `file-key-old`, `backup` or the note, the screens ask to try again.
     One of the last two is enough: a `backup` does not stop them if the
     note names the recovery key, nor the note if `backup` opens. The
     words write the other one again. If a damaged `file-key` would stop
     every recovery key, they say that it must be given up first. An app
     that has its keys already asks for the words first, for example for
     a repair. Only after them does it say that the keys could not be
     stored now.
   - A stored keyset is left as it is when it is the right one. It is
     stored again only when its file is missing, its hardware key is
     gone, or its file is repaired. `file-key` under a Lock key
     cannot be opened without the prompt. It is left as it is, unless
     prompts found it damaged.
5. If the phone has a screen lock, the app keeps the recovery key: it
   makes a Recovery guard, shows the system prompt, and stores the
   `recovery` keyset. The app is now a keeper. If the user cancels the
   prompt, the key is not kept and everything else still works. The app
   keeps only the current recovery key of its stored `record`. Any other
   key is refused, so the words it shows again are always the ones its
   keys come from.
6. Before step 5, if another app of the suite on the phone keeps the
   same recovery key, the app asks whether to keep the key here too:
   "Water already keeps this recovery key." With no such keeper it keeps
   the key without asking. It learns of the keepers from their status
   providers ([Setting up a second app on the same phone](#setting-up-a-second-app-on-the-same-phone)).
7. The recovery key is dropped from memory.

If the user leaves before step 4, nothing was stored and the key is
gone. Starting again makes a new one.

### The words

1. The 24 words are the BIP-39 encoding of the 32 bytes, with the BIP-39
   English word list of 2048 words. SHA-256 of the list file `english.txt`:
   `2f5eed53a4727b4bf8880d8f3f199efc90e58503646d9ff8eff3a2ed3b24dbda`.
   A test checks the list in the app against this value.
   - Source: the file `src/mnemonic/wordlist/english.txt` of Trezor's
     [python-mnemonic](https://github.com/trezor/python-mnemonic), the
     reference implementation of BIP-39. Its hash is the value above.
   - Licence: MIT, "Copyright (c) 2013-2016 Pavol Rusnak". The MIT licence
     asks that this notice and the licence text go with every copy.
   - The list is
     `android/core/crypto/src/main/resources/app/shkriuss/core/crypto/words/english.txt`,
     with the MIT licence text next to it as `LICENSE.txt`. Both are
     packed into the app together.
     [third-party.md](../development/third-party.md) lists the word
     list, Tink and the four libraries it brings, and everything else
     that ships in an app: each with its source, its licence and its
     notice.
2. Encoding: take the 32 bytes. Add one byte: the first byte of their
   SHA-256. Cut the 264 bits into 24 groups of 11 bits. Each group is the
   number of a word, 0 to 2047.
3. Only the encoding of BIP-39 is used. The BIP-39 seed (PBKDF2 with a
   passphrase) is not. The 32 bytes are the recovery key.
4. The words are English in every app language. No other language has a
   list here.
5. The words look like a cryptocurrency wallet phrase. They are not one.
   The user guide must say so.

### The QR code

Not built. The owner decided: words only for now.
Nothing draws or scans a QR code.

Why:

1. A QR code on a screen gives the whole account to one photo. Words
   must be written down one by one.
2. Scanning would add the camera permission to every data app, and a
   decoder: each a decision record, and a library in every app.
3. The words already work. A QR code saves typing mainly when a new
   phone is set up from an old one, and that comes with sync.

Decided again with the sync design, the same way: words only. A new
phone is set up by typing the 24 words once, in one data app
([sync-protocol.md](../architecture/sync-protocol.md#decided-by-the-owner)).

### Entering it

1. The user types 24 words. The field offers words from the list. The
   first four letters of a word are enough to know it. When the typed
   letters start no word of the list, the field says so at once, under
   it (the owner's decision).
2. The app trims spaces, makes the text lower case, and splits it at
   spaces. Any run of white space counts as one space. Lower case is made
   the same way in every app language. Only whole words count: the first
   four letters are for the entry field, not for this check.
3. It checks: 24 words, each in the list, and the checksum byte.
4. Messages: "Word 7 is not in the word list." or "These words do not
   belong together. Check each word." Nothing more. A word that is not in
   the list is reported first, the first such word by its position. A
   wrong number of words gets the second message.
5. If the app already has derived keys, it derives the `record` key from
   the entered words and compares it with the one it has. They must be
   equal. The key ID alone is a name, not a proof: other words with the
   same four bytes can be found. A different recovery key is taken only
   through "new recovery key" (see [Key rotation](#key-rotation)).
   - Without a `record` that opens, a stored `backup` that opens is
     compared in the same way. If neither opens, the note of the recovery
     key checks the words by their key ID. Nothing protects the bytes of
     the note, so it never refuses words that the `backup` proves.
   - The code gives one of four results: the current recovery key, an
     older recovery key of the keyset, a different one, or a key whose
     key ID is in use
     ([The recovery key and its key ID](#the-recovery-key-and-its-key-id),
     point 5). For the last three nothing is stored. The screen says:
     "these are the words of an older recovery key of this app", "this
     app has its keys from another recovery key", with its key ID, or
     that the words cannot be used here. In an app that lacks keys, other
     words offer to start over instead, where starting over is offered
     ([Starting over without the words](#starting-over-without-the-words)).
     A damaged `file-key` or `file-key-old` would stop that, so there is
     no offer then. The screen says that the damaged file must be given
     up first. But while the right words would still repair a file, or
     bring back what a finished setup lost, it says only that these words
     belong to another recovery key.
   - Entered words whose key ID is 0 are accepted. Only a new recovery
     key with that ID is made again.
6. Then as "Creating it" from step 4. The app stores each derived keyset
   whose file is missing, whose hardware key is gone, or whose file is
   repaired. It leaves the others as they are. An app where the
   words were entered is a keeper, if the phone has a screen lock.

### Screens that show or take the words

1. The window blocks screenshots, screen recording and the recent-apps
   preview (`FLAG_SECURE`, and `setRecentsScreenshotEnabled(false)`).
2. The app never puts the words on the clipboard. Shown words cannot be
   selected. In the entry field a typed word can be selected, but
   selecting it offers no menu and no copy, and the app turns off smart
   selection, so the word never goes to Android's text classifier.
3. The entry field turns off autofill, spell check and keyboard learning.
   It offers no paste, so the words are less likely to sit in a clipboard
   or a notes app.
4. TalkBack reads the words aloud if it is on. The screen says so before
   it shows them.
5. The recovery key is never in a log, a crash, a notification, a backup
   file, Android's own backup, or a sealed record.
6. Other apps cannot draw over these screens: Android hides their
   windows while a screen shows. A tap under another app's window does
   nothing
   ([ADR 0033](../adr/0033-hide-overlay-windows-for-the-security-screens.md)).
7. Only accessibility services that declare themselves accessibility
   tools, such as TalkBack, can read these screens or act on them.

How `core/security` does this is in
[security-screens.md](../architecture/security-screens.md):

- Each screen is an activity of its own. Its window gets `FLAG_SECURE`
  in `onCreate`, before anything is drawn. Autofill and content capture
  are off for the whole window.
- The keyboard is asked for a password field that shows its letters,
  with `IME_FLAG_NO_PERSONALIZED_LEARNING` and
  `TYPE_TEXT_FLAG_NO_SUGGESTIONS`.
- The field's text menu shows nothing. A change of more than one letter
  at once is refused, so a paste never lands, also not through TalkBack.
- Suggestions are drawn in the screen, never in a popup window.
- The window hides other apps' windows (`setHideOverlayWindows`), drops
  a tap under another app's window (`filterTouchesWhenObscured`), and is
  marked `accessibilityDataSensitive`. Its dialogs take the same.
- The recovery key lives in the screen's ViewModel, never in a saved
  state. It ends with the screen. The shown words leave memory when the
  screen stops.

### Showing it again

1. Only a keeper app can. The user asks for it in the app's settings.
2. The app starts a decrypt operation with the Recovery guard and shows
   the system prompt. One prompt, one showing.
3. It shows the words. When the screen closes, or stops because the
   phone's screen turns off or another app comes to the front, the key
   is dropped from memory. A new prompt shows the words again.
4. If the kept key is not the one that the app has its keys from, the
   screen says so beside the words
   ([A kept key that is another recovery key](#a-kept-key-that-is-another-recovery-key)).

### Keeper apps and other apps

A keeper is an app where the recovery key was created or the words were
entered, on a phone with a screen lock. Several apps can be keepers.

| Question | Answer |
|---|---|
| What does an app that is not a keeper show? | If a keeper of its recovery key is on the phone: "The recovery key is kept in Water", with a button that opens Water. If none is: that this phone does not keep it, with the choice to enter the words. |
| The keeper is uninstalled, or its data is cleared | Its copy is gone. The other apps keep working with their own keys. No app can show the key or set up a new app until the words are entered in some app. Nothing else is lost. |
| How does another app become a keeper? | The user enters the 24 words in that app. It derives the `record` key from them and compares it with its own, then stores the recovery key under its own Recovery guard after the prompt. An app set up by the handover becomes a keeper only this way. |
| The words are entered in an app while another keeper of the same key is on the phone | The app asks whether to keep the key here too. With no such keeper it keeps it without asking. |
| How is a second app set up? | From a keeper, through the handover below, with no words to type. Or by entering the words, as before; such an app is a keeper. |

### A kept key that is another recovery key

The `recovery` file can hold another recovery key than the one the app
has its keys from. That takes two faults. For example, all other key
files and the note go missing, and the user then enters the words of
another recovery key. Without a check, the app would show the old words
as its own, and give another app keys that its own backups do not use.
Only a prompt opens the file, so only a prompt can tell.

1. Each use compares the kept key with what the app has: with `record`,
   or while that does not open with `backup`, or else, by its key ID,
   with the note. If the app has none of the three, nothing shows another
   key, and the kept one can bring everything back. While Android cannot
   read one that is asked, nobody can tell.
2. The words show all the same, because other apps on the phone and old
   backups may need them. The screen says that they are not the words of
   this app, names the key ID they belong to, says to write them down,
   and offers to enter the words of this app. While nobody can tell, it
   says nothing about it.
3. Everything else needs the app's own key: the keys for another app, the
   four words before the app lock, and signing for the Sync app, which
   needs the very key that the request or `record` names. With another
   one nothing is given: the handover screen says that the kept key is
   not the one that the app uses, and the app lock asks for all 24 words.
4. Once a prompt found that out, the app counts as one that does not keep
   its recovery key, for as long as it runs: no other app takes it for a
   keeper, and the security screen says that the phone keeps another key
   and offers to show its words. That alone lets nothing take the place
   of the other key. Its words can be the only copy. A later use that
   proves the kept key to be the app's own ends that.
5. Once the words were on the screen too, the app's own key may take
   their place: when the user enters the app's own words and keeps them,
   or [starts over](#starting-over-without-the-words). The file is copied
   to the set-aside folder first, but the hardware key that opens it is
   deleted. Until then the security screen can show the words again.
6. If the app gets its keys from that other key after all, for example by
   a start over with those very words, the file stays, and it is the
   app's own from then on.
7. Until a prompt has opened the file in this run of the app, the app
   takes it for its own. So the security screen says that this phone
   keeps the recovery key, and so does the end of entering the words.

### Setting up a second app on the same phone

Decided by the owner: the second app gets its own derived keys and
never the recovery key. The whole decision is
[ADR 0041](../adr/0041-the-handover-between-apps.md). The screens are in
[security-screens.md](../architecture/security-screens.md#the-handover-between-apps).

1. The asking app, for example Reminders, opens the handover screen of a
   keeper, for example Water, for a result. The screen is exported with
   no permission: the suite defines none for the handover
   ([permissions.md](permissions.md#the-handover-between-apps)). So any
   app may start it, and step 2 is the only gate.
2. The keeper checks the caller itself, before it reads anything else
   from the request or shows anything, and again before it gives the
   keys:
   - Android's calling package, the app that gets the result, is not
     the keeper, is `app.shkriuss.<name>` with `.preview` exactly when
     the keeper is a preview, and `<name>` holds data keys;
   - it has exactly one signer, whose certificate bytes are the same as
     the keeper's own current certificate. Not the lineage: during a key
     rotation an updated and a not-updated app refuse each other.

   A caller that fails gets a cancelled result that says `REFUSED`. The
   screen closes at once and shows nothing.
3. The keeper names the asking app and the short name of its recovery
   key, and asks the user to allow it.
4. The keeper shows the system prompt. Its Recovery guard needs it, so
   the hardware enforces this step.
5. Inside the prompt step, `core/crypto` first checks that the kept key is
   the keeper's own
   ([A kept key that is another recovery key](#a-kept-key-that-is-another-recovery-key)).
   Then it derives the three keysets for the asking app's name from the
   whole `recovery` keyset (`KeySetup.beginHandOver`). After a new
   recovery key that keyset holds the older key too, with the current
   one as the primary, so the asking app also opens what the older key
   sealed
   ([A new recovery key](#a-new-recovery-key)). The name comes from the
   calling package, never from what the caller says. The recovery key is
   dropped at once; the screen code never holds it.
6. The keeper returns the three keysets in the activity result, as
   version 1 of the handover format below, and closes.
7. The asking app checks the keeper in the same way, before it opens it
   and when the keys come back. It reads the keysets and stores them
   with `KeySetup.storeHandedOverKeys`: exactly as "Entering it" stores
   the keysets of entered words, with the same checks against what is
   stored, the same order and the same results. It is not a keeper.

So an app set up this way never holds the root, even for a moment.

What a handover does in an app that already has keys, or has its app
lock on, follows from step 7. Keys of the same recovery key change
nothing, or finish a setup that stopped, repair a keyset file that is
damaged or cannot be read, with the same proof as for words, and store
again a keyset whose hardware key is gone: the `file-key` of an app lock
that was reset, for example. Keys of another recovery key are refused,
and nothing is stored. A `file-key` under a Lock key is left as it is.
Starting over takes words only.

The keysets go from app to app through Android's own call, with no
further encryption. Only Android itself can see them, and a compromised
Android is out of scope. To encrypt them for the receiver, the keeper
would need a key it knows to be the receiver's; Android's name of the
receiver, with the certificate check, is that knowledge already.

The keysets are never in a broadcast, a file, the clipboard, a
notification, a screen's saved state or a log. The asking screen's
callback for the result stays registered for as long as the screen
exists, also while it is stopped. So Android hands it the result at
once, and AndroidX never holds it back as a pending result, which would
go into the saved state
([ADR 0041](../adr/0041-the-handover-between-apps.md), point 20).

#### The handover format, version 1

The result of the keeper's screen is an intent whose extras hold:

| Key | Type | Value |
|---|---|---|
| `app.shkriuss.handover.VERSION` | int | `1` |
| `app.shkriuss.handover.RECORD` | bytes | The `record` keyset, as Tink's binary keyset |
| `app.shkriuss.handover.BACKUP` | bytes | The `backup` keyset, as Tink's binary keyset |
| `app.shkriuss.handover.FILE_KEY` | bytes | The `file-key` keyset, as Tink's binary keyset |
| `app.shkriuss.handover.WORDS_CHECKED` | boolean | True if the keeper checked four words just before (the check for the app lock). Missing means false. |

1. `core/crypto` writes and reads it (`HandedOverKeys.writeTo` and
   `readFrom`). Nothing else touches the keysets.
2. A reader takes it only if the version is 1, each keyset holds only
   keys of its type and parameters of the table "Keysets", each under
   its own ID, and all three hold the same key IDs with the same
   primary. A higher version is "made by a newer version". Anything
   else is "damaged or changed". Other extras are ignored.
3. The keysets are in the clear. A bundle's own text form lists the
   bytes it holds, so the result is never shown or logged.
4. The request carries `app.shkriuss.handover.REQUEST_VERSION`, the int
   `1`, and `app.shkriuss.handover.MODE`, `KEYS` or `CHECK_WORDS`. It
   names no app. A keeper that gives no keys says why in
   `app.shkriuss.handover.REFUSAL`:
   - `NOT_KEEPER`: it does not keep the recovery key now, or its kept
     copy turned out damaged, or another recovery key, when the prompt
     ran;
   - `UPDATE`: the request is of a newer version than it knows;
   - `REFUSED`: the caller fails step 2, or the request cannot be read;
   - nothing: the user did not allow it, or left the keeper's screen.
5. A change to any of these names or values is a format change: a new
   version, and readers for every older one ("Changing formats" in
   [CLAUDE.md](../../CLAUDE.md)).

#### How an app finds the keepers

1. Every data app's handover screen has an intent filter for the action
   `app.shkriuss.action.HANDOVER`, with no category, so it opens only
   when it is named. `core/security` asks for that action in
   `<queries>`, so the suite's apps see each other.
2. Every data app has a status provider, `<application ID>.keeper`,
   exported with no permission. It checks its caller as in step 2 first,
   and gives a refused caller no answer. Its one call, `status`, answers
   whether the app keeps the recovery key now, and the key ID of its
   current key, the primary of its `record`: the ID of the kept key,
   because a keeper keeps only that key.
3. The answer is live: a keeper whose Recovery guard went with the
   screen lock answers "no" at once.
4. The asking app lists the apps with the handover action, keeps those
   that pass step 2, and asks each one's provider. A key ID is always the
   current one, on both sides. "The recovery key is kept in Water", "keep
   it here too" and the check of the words for the app lock offer only
   keepers of the app's own key ID. The "Get the keys" choices offer the
   keepers of the app's own key ID when it is known, and every keeper
   when it is not: no recovery key yet, a setup that stopped, or a
   damaged `record`. Storing refuses keys of another recovery key anyway.

#### Preview builds

1. A preview defines nothing, as the real app. So it installs next to
   the real apps and next to previews of other apps.
2. A preview never takes part in a handover with a real app: another
   certificate, and the build-kind check of step 2.
3. The preview workflow signs every preview of one run with one
   throwaway key, made and deleted in one job
   ([ci.md](../development/ci.md#pr-preview)). So two previews of the
   same run take part with each other. Previews of different runs refuse
   each other.
4. A preview makes the same keys as the real app from the same words.
   Testers make a new test key in a preview, never type real words.

### A phone with no screen lock

1. A Recovery guard and a Lock key cannot be made. Android makes keys
   that need a prompt only on a phone with a screen lock.
2. The recovery key is created and confirmed as usual, and the derived
   keys are stored. The key itself is not kept. The app says so.
3. Showing it again, setting up a second app from this one, and the app
   lock are not available.
4. Backup, sync and files work.
5. When the user later sets a screen lock, any app can become a keeper by
   taking the words once.
6. The app's security screen says that the phone has no screen lock and
   what that means.

### Unfinished, or a new app

An app with no `record` is one of two things. The security screen of a
new app offers to create a recovery key. An unfinished setup must ask for
the words it had: its setup stopped half way, or its `record` went
missing later, alone or with other key files. A new recovery key made
there as in a new app could close files for good.

1. The setup is unfinished if Android says for certain that `record` is
   not there, and one of these is, or may be, there:
   - the [note of the recovery key](#where-keys-are-stored);
   - a kept recovery key, `recovery`;
   - a `file-key` under a Lock key: the app lock needs a finished setup;
   - `backup`, `file-key-old` or `file-key-kept`.

   No app that never had a recovery key has any of them. If only a
   `backup` or a `file-key-old` could show it, and Android cannot read
   that file now, nobody can tell, and the screens ask to try again.
2. A `file-key` alone shows nothing. It can be the random one. So an app
   counts as new, and its words finish it all the same, in two cases:
   - its first setup stopped after `file-key` and before `backup`;
   - an app without the note, from a version before it, lost `record` and
     `backup`, keeps no recovery key and has its app lock off.
3. While the setup is unfinished, no random `file-key` is made. Adding a
   file asks for the words first. The app asks Android once whether
   `record` is there and goes by that answer. A second look could fail,
   and the app would then look like a new one.
4. The same words finish it ("Creating it", step 4). If the phone still
   keeps the recovery key, the security screen shows the words after the
   system prompt, and the user then enters them.
5. A `record` that is there and cannot be read, or is damaged, belongs to
   a finished setup. The words write it again.

### Starting over without the words

Decided by the owner (open question 11).

The same words finish an unfinished setup, and bring back every key that
a finished one lost. A user who cannot give them can start over:

1. Start over is offered only to an app that lacks keys which no other
   way brings back:
   - its setup is [unfinished](#unfinished-or-a-new-app), or
   - its setup is finished, and `record`, `backup` or `file-key` is gone
     for certain: its file, or its hardware key. The Lock key of an app
     lock that was reset counts too.

   It is not offered:
   - while the phone keeps a recovery key that it can use, or may keep
     one. A kept key brings everything back. One that the user saw to be
     [another recovery key](#a-kept-key-that-is-another-recovery-key)
     does not count;
   - while another app of the suite on the phone keeps the recovery key.
     Its keys bring everything back too, with no words to type
     ([Setting up a second app on the same phone](#setting-up-a-second-app-on-the-same-phone)).
     An app that keeps another recovery key does not count, because its
     keys would be refused (`KeySetup.mayTakeKeysOf`). While nobody can
     tell, it counts;
   - while `file-key` is under a Lock key that lives. The user turns the
     app lock off first: the prompt then opens `file-key`, and start over
     can keep it;
   - in a finished setup, while one of the three keysets is damaged. The
     words repair it. After a start over that stopped, nothing could
     prove them any more;
   - in a finished setup, while Android cannot read one of the three,
     `file-key-old` or the note now. The right words do not wait for the
     note while a key file proves them;
   - in an unfinished setup, while Android cannot read `backup` or the
     note. Start over needs a copy of the one and the key ID in the
     other. The words write either again.

   The user asks for start over, and makes a new recovery key or enters
   other words. If Android cannot read a file that decides this for an
   unfinished setup, the security screen asks to try again.
2. A finished setup becomes an unfinished one first. The hardware key for
   the new `record` is there, and the note names the old recovery key.
   Then `record` is copied to the set-aside folder, if it opens, and
   removed. So a stop at any point after that leaves an app that asks for
   words. Point 6 says which ones finish it.
3. The stored `file-key` is kept. It joins `file-key-old`, which then
   holds every key it held before and every key of `file-key`. The
   primary of `file-key-old` stays its primary. `file-key-old` is
   written only when it gains a key.
   - If `file-key` is missing, or its hardware key is gone, there is
     nothing to keep. The files that it sealed can then never be opened
     again: only the old words could bring it back. Before the user
     confirms, the screen says so plainly, and that everything else
     stays. The owner decided that this is allowed after the warning,
     because a user who has lost the words has lost those files already.
   - `file-key` or `file-key-old` can be in memory only, after a reset of
     the app lock for example
     ([Turning it on, unlocking, turning it off](#turning-it-on-unlocking-turning-it-off)).
     It is stored again first, and then kept. If that fails, start over
     stops and writes nothing.
   - A `file-key` that opens may be another one: that of a start over
     that stopped, or a random one that a version before the note made
     after the loss. So the screen gives the warning also if neither
     `file-key` nor `file-key-old` holds a key with the key ID of the
     setup. A `record` that opens names that key ID, or else the note,
     or, without both, a `backup` that opens. The warning comes too while
     Android cannot open or read a file that decides this. Only a start
     over that stopped after its last file but `record` no longer gives
     it: the note is the new one then. That user has confirmed the
     warning already.
4. Then `file-key`, `backup`, the note and `record` are stored from the
   new recovery key, in the order of "Creating it". The old `backup` is
   copied to the set-aside folder, then written over. A `recovery` file
   that is still there goes last: it is copied to the set-aside folder
   and removed. It is one that the app cannot use, but often only this
   run of the app knows that, and a later one would show the old words.
   A `recovery` that holds the new recovery key itself stays: the user
   started over with the words that this phone keeps.
   If it cannot go now, it stays, and
   [the check of each use](#a-kept-key-that-is-another-recovery-key) still
   tells it from the new recovery key.
5. The move of
   [The file-key keyset without a recovery key](#the-file-key-keyset-without-a-recovery-key)
   then seals every file key again under the new `file-key`.
6. Each step can be done twice without harm. After a stop part way, start
   over runs again, with the same words or with other words. Entering
   words alone finishes it too:
   - The old words, until the new `file-key` is stored. After that, while
     the old `backup` opens, or while `backup` is gone and `file-key-old`
     holds their key. `file-key-old` then takes in the keys that
     `file-key` has by now, and `file-key` is the old one again.
   - The new words, once the new `file-key` is stored, unless the old
     `backup` still opens. Nor do they count if `file-key-old` went
     missing or is damaged, the old words can still bring back the key it
     held, and start over is offered, or will be once the user has looked
     at the words that this phone keeps. The new words would close those
     files for good without a word, and start over warns first (point 3).
     While Android cannot read that kept key, the answer is "not usable
     now", unless the note names the new words already.

   Other words answer "a different recovery key", or that a file is
   damaged or cannot be read now. Where start over is not offered again,
   one of the two must always work: a kept key that one run read as
   damaged can open in the next, and `backup` can be a file that Android
   can never read again.
7. Start over stops, and writes nothing, if a keyset cannot be judged
   now, if `file-key` or `file-key-old` is damaged (the user gives those
   files up first), or if a key ID would stand for two keys. It looks
   twice at a `file-key` or `file-key-old` whose hardware key seems to be
   gone, because one wrong read can name another hardware key.

Start over replaces keyset files whose hardware key lives. That is an
exception to rule 2 under "Rules for making, replacing and losing a
hardware key". It is safe:

- The `backup` keyset of a setup that stopped was never used. A backup
  can be made only once `record` exists. If key files went missing later,
  backup files may need the keyset. They then open with the old words
  only, and the screen says so before the user confirms. The copy in the
  set-aside folder keeps the bytes, and no code reads it. It opens only
  as long as its hardware key lives: the app lock deletes that key when
  it is turned on, because no keyset file names it any more.
- The `record` keyset seals nothing that the app stores. It opens what
  the app synced with the old words, and what is on this phone is not
  sealed by it. The set-aside folder keeps a copy of it too, and no code
  reads that.
- `file-key-old` only gains keys. Every file key that it or `file-key`
  opened before still opens.
- A `record` that is there is removed first, and the new one is written
  last. So a finished setup never holds keysets of two recovery keys.
- No recovery key that the phone can use is kept, or it is another one
  whose words the user has seen. What is left of it goes aside at the
  end, so no kept key can pass the old words off as the new ones.
- Records on this phone are not sealed by any of these keys. An app that
  synced before has another recovery key than the server from then on,
  and nothing of it syncs. The screen says so before the user confirms.

### A damaged keyset file

Decided by the owner (open question 12).

A keyset file that is missing beside a `record` needs none of the ways
below. Its words store it again ("Entering it", step 6), and the security
screen asks for them (`KeySetup.keysAreMissing`), also when the keyset is
there and its hardware key is gone. A user who does not have the words
can [start over](#starting-over-without-the-words). Without `record`, the
setup counts as [unfinished](#unfinished-or-a-new-app).

A keyset file is damaged when the Keystore refuses its tag, or when what
it opens is not a keyset of the right kind. A `file-key` or
`file-key-old` that the app still holds in memory is stored again at once
([Turning it on, unlocking, turning it off](#turning-it-on-unlocking-turning-it-off)).
When the screen turns off or the app locks, this also happens before the
keys leave memory, for the two that no words bring back: `file-key-old`,
and a `file-key` in an app without a recovery key. It is tried twice
then, because one look or one write can fail only for a moment. A phone
that is locked by then refuses both, and the key is gone.
For everything else there are two ways out.

**Repair with proven words**, for `record`, `backup`, `file-key` and
`recovery`:

1. The user enters the 24 words.
2. The words must be proven:
   - Another of `record`, `backup` and `file-key` opens now and is
     exactly the keyset they derive: the same keys, no more and no fewer.
     A `file-key` in memory counts as one that opens.
   - If none of the three opens, the
     [note of the recovery key](#where-keys-are-stored) holds the key ID
     of the words. That is a weaker proof: one in about 4 billion other
     recovery keys passes it. The key ID is public, so somebody can also
     search for such a key on purpose. It helps them only if the user
     types those words in place of their own. So the note never counts
     beside a keyset that opens.

   Then each damaged keyset among the three is repaired. If nothing
   proves the words, nothing is written. An app where nothing opens and
   that has no note cannot be repaired. Every app writes the note at a
   start while its `record` opens.
3. The app looks at the file once more, and the second look counts. One
   wrong read must not cost a good file: after a start over that stopped,
   `file-key` can be the only keyset that opens the newest files. The
   same goes for a file whose hardware key seems to be gone.

   A damaged file is then copied to the set-aside folder and kept. If
   that fails, nothing is written. Else the keyset is written over it in
   the usual way (rule 6). It is never moved: a stop in between would
   leave `record` missing, and a finished app would then look
   unfinished.
4. A file under a key that needs the prompt shows its damage only when a
   prompt opens it. One refusal can come from one wrong read of the file
   or one wrong answer of the Keystore, and what follows from "damaged"
   can cost a good kept key. So the first time the app says "not usable
   now", and the user tries again. Only when the next prompt refuses the
   same bytes, the file counts as damaged. The app remembers that in
   memory, for as long as it runs and the file holds those bytes. Then:
   - `file-key` under a Lock key is stored again under a key that needs
     no prompt: the Unlocked key. The Lock key is deleted, and the app
     lock is off. The app lock screens tell the user.
   - A kept recovery key is replaced when the user keeps the words again.
     The damaged file is copied aside first. Just before, the file is
     read again. If it changed since the step began, nothing happens.
5. The security screen says when a keyset file can be repaired.

**Give up the files**, for the keysets that no words can bring back:

- a damaged `file-key-old`;
- a `file-key-old` whose hardware key is gone for certain. Only once
  `record`, `backup` and `file-key` open: that hardware key wrapped other
  keysets too, and the words or a start over bring those back first;
- a damaged `file-key` while the app has no `record`. That is an app with
  no recovery key yet, whose `file-key` is random, or an unfinished
  setup. There the words may still bring it back, so the screen asks for
  them first.

1. It is offered only for such a keyset. Never while it opens, so never
   for a move that is only unfinished. A `file-key` or `file-key-old` in
   memory still opens its files, whatever its own file says, so it is not
   given up either. It is stored again first
   ([Turning it on, unlocking, turning it off](#turning-it-on-unlocking-turning-it-off)).
   The app looks at each file twice, as before a repair: one wrong read
   never gives up a keyset that opens.
2. Before the user confirms, the screen says plainly that those files
   can then not be opened, on any device.
3. The keyset file is copied to the set-aside folder, then removed.
4. Backup, sync of file records and the app lock then work again. An app
   with no recovery key makes a new random `file-key` for its next file.
5. A damaged `file-key` of a finished setup is never given up. The words
   repair it, and without it the app could never make a `file-key`
   again.

Until then, such a `file-key-old` counts as absent when a file is
opened, so the files that `file-key` sealed still open. How an app shows
the files that were given up is an [open question](#open-questions).

Writing over or removing a damaged file is an exception to rule 2. It is
safe: the damaged bytes are kept in the set-aside folder, and the keyset
that replaces them is the one the proven words derive, or the one that
was in memory.

### A keyset file that cannot be read

Decided by the owner (open question 12).

Android can answer a read with an error, although the file is there. The
app cannot tell storage that is busy for a moment from storage that is
worn out for good. So such a file counts as "not usable now": nothing is
made in its place, nothing is given up, and starting over is not offered.
But the 24 words can write the file again.

1. This is for `record`, `backup` and `file-key`. The words must be
   proven, as for [a damaged file](#a-damaged-keyset-file).
2. Before a file counts as unreadable, the app reads it once more.
3. No copy can be made. Nothing is lost, because the file held a keyset
   that words derive:
   - `record` and `backup` never hold anything else.
   - `file-key` holds a derived keyset if Android says for certain that a
     `record` file is there, whether it can be read or not. `record` is
     stored last, and a start over removes it first.
   - Without a `record` file, `file-key` can be the random one, which no
     words bring back. It is never written over then, and the answer
     stays "not usable now".
4. A new hardware key gets a number that the unreadable file cannot name
   (rule 4). The hardware key of that file is deleted at a later start
   (rule 8).
5. `file-key` is stored under the Unlocked key, also if it was under a
   Lock key: nobody could tell. The app lock is off then, and the end of
   the flow says so.
6. The security screen asks to try again first, and offers the words
   beside it (`KeySetup.canWriteUnreadableAgain`).
7. No words bring back `file-key-old`. While Android cannot read it, its
   files stay closed, and words change nothing.
8. The [note of the recovery key](#where-keys-are-stored) can become
   unreadable too. The words do without it while another keyset proves
   them, and write it again together with `record`. If only the note
   could prove them, the app asks to try again.

## When things change

What happens to every key, and what the user does.

| Event | Background key | Unlocked key | Lock key | Recovery guard |
|---|---|---|---|---|
| Screen lock changed, for example a new PIN | Stays | Stays | Stays | Stays |
| Screen lock removed, or reset by a device administrator | Stays | Stays | Deleted | Deleted |
| Fingerprint added or removed | Stays | Stays | Stays | Stays |
| Phone restarted | Stays | Stays | Stays | Stays |
| App data cleared, or app uninstalled | Deleted | Deleted | Deleted | Deleted |
| New phone, or factory reset | None | None | None | None |

What the user does:

1. **Screen lock changed.** Nothing.
2. **Fingerprint added or removed.** Nothing. Android's reference says a
   key that needs a prompt for every use is not invalidated by a
   fingerprint change when the device credential is among its
   authenticators.
3. **Screen lock removed, app lock was off.** Files, sync and backup go
   on. No app keeps the recovery key any more. To keep it again: set a
   screen lock and enter the words in one app.
4. **Screen lock removed, app lock was on.** The app lock is off. The
   app's files are closed, because the `file-key` keyset was under the
   Lock key. Records, sync and reminders go on. To open the files: enter
   the 24 words in the app. It derives its keys again and the files
   open. An app that was set up by a keeper can also get its keys from a
   keeper again, once a keeper has the words again. Set a screen lock to
   turn the app lock on again. If no app keeps the recovery key and the
   words are lost, the user can start over with a new recovery key. The
   files stay closed for good then
   ([Starting over without the words](#starting-over-without-the-words)).
5. **App data cleared.** Android deletes the app's hardware keys together
   with its data. Set the app up again: from a keeper app, or with the
   words. Then sync, or restore a backup. Without a recovery key and
   without a backup, the data is gone. That is what clearing data means.
6. **New phone.** No key moves to a new phone. Install the apps. Enter
   the words, from the paper or from a keeper app on the old phone.
   Then sync, or restore a backup.

### No phone setting destroys files

The owner's rule. How the design keeps it:

1. With the app lock off, the `file-key` keyset is under a hardware key
   that no screen lock change and no fingerprint change removes. This
   holds with or without a recovery key.
2. With the app lock on, the keyset is under the Lock key, which a
   removed screen lock deletes. The app lock is allowed only when the
   keyset derives from the recovery key, so the words bring it back.
3. The file itself and its wrapped file key are ordinary app data. No
   setting touches them.

One case is left: the app lock is on, the screen lock is removed, and
the words are lost. Then the files of that app on that phone can never be
opened. Other devices and the server copy are not affected. The design
lowers the chance: the app lock needs a recovery key, and turning it on
asks for four of the words. It cannot remove the case, because a key that
needs the prompt dies with the screen lock. The owner accepted this. The
app-lock screen and the user guide say it plainly.

## StrongBox and other hardware

1. If the phone reports `FEATURE_STRONGBOX_KEYSTORE`, a hardware key is
   made with `setIsStrongBoxBacked(true)`.
2. If making the key with StrongBox fails, with
   `StrongBoxUnavailableException` or any other error, the key is made
   once more without that setting. It then lives in the trusted execution
   environment (TEE). It still cannot be read out. If that fails too, the
   app shows the error and makes nothing.
3. After making a key, the app reads its security level from `KeyInfo`.
   Android has five answers: StrongBox, TEE, "secure, kind unknown",
   software, and unknown. The app counts the last two as software.
4. The app's security screen shows the level of each key.
5. A key is never moved to a weaker level by itself. When a key counts as
   gone is rule 1 under "Rules for making, replacing and losing a
   hardware key". What the user then does is in "When things change".
6. A phone with a software-only Keystore is allowed. The security screen
   says clearly that its keys are not protected by hardware. Emulators
   are such phones.
7. StrongBox is slow and handles few operations at a time. That is why
   hardware keys wrap only keysets, and why `core/crypto` uses them one
   at a time.
8. The owner's three test devices all have StrongBox. An emulator has
   none, so no automatic test takes the StrongBox path. No release waits
   for a check of it on a device
   ([ADR 0039](../adr/0039-no-manual-checklist-for-a-release.md)).
   The security screen shows the level of each key (point 4).

## Key rotation

There is no rotation by calendar. Keys change on these events.

| Key | Changes when | How |
|---|---|---|
| Lock key | The app lock is turned on. A new key each time. | See "Turning it on". It is deleted when the lock is turned off. |
| Unlocked key | The app lock is turned on, so that the old no-prompt copy of `file-key` can never be opened | Make the key with the next number. Wrap its other keysets with it. Replace their files. Delete the old key last, after `file-key` is under the Lock key. A stop in the middle leaves the old key in use, or named by no file. Then a start deletes it, once the other files show that none needs it (rule 8). See "Turning it on". |
| Any hardware key | It was lost | A new key with the next number. There is nothing to wrap again: the keysets it held are gone and are derived again from the words, or handed over again. See "When things change". |
| File key | The file's content changes | A new key and a new stream. The old stream and key are dropped with the old content. |
| Random `file-key` key | The app gets a recovery key | See "The file-key keyset without a recovery key" |
| Recovery key | The user asks for a new one, for example after a device was lost | See below |
| Algorithm or layout | A decision record says so | A new version byte for that kind. Readers for every older version stay. |
| Tink | A new release | Tink keeps its formats stable. The test vectors on this page catch a change. |

### A new recovery key

There is no "new recovery key" flow yet. The code has what the flow
will need: keysets that hold several keys, and blobs that name their key
ID. What the server, the other apps of the phone and the other devices
do is in
[sync-protocol.md](../architecture/sync-protocol.md#a-new-recovery-key).
The screens of the flow are not designed.

What is fixed now:

1. A new recovery key is created exactly as the first one: shown,
   written down, confirmed.
2. It becomes the primary in `recovery`. The old one stays in the keyset.
   The [note of the recovery key](#where-keys-are-stored) names the new
   one from then on.
3. Each derived keyset gets a second key. New records, backups and
   wrapped file keys use the new one. Old blobs still open, because the
   old keys stay and every blob names its key ID.
4. File keys are sealed again under the new `file-key` key, row by row,
   with the `RecordWriter` function described under "File keys". The
   files themselves are not touched.
5. A new recovery key cannot take back what the old key could already
   open.
6. Old blobs still open in the app. Sync is stricter: an app that syncs
   with the new key takes no record that was sealed with the old one
   ([sync-protocol.md](../architecture/sync-protocol.md#in-every-data-app-on-every-device)).

Rules the flow must keep, so that no file is lost on the way:

1. Until every wrapped file key names the new key, the app makes no
   backup. Such a backup would hold file keys that the new words cannot
   open.
2. Until then, the user keeps the old words too, and the app says so. If
   the Lock key is lost in between, both the old and the new words are
   needed, so "Entering it" must be able to take an older recovery key as
   a key that is not the primary.
3. A backup made before the change opens only with the old recovery key.
4. Prompts: one to read `recovery`, one to store it, and with the app
   lock on one more to store `file-key`.

## Test vectors

All values are hexadecimal unless marked. They were computed twice: by a
small independent program that uses only HKDF, AES-GCM and
ChaCha20-Poly1305 from another library, and by Tink 1.24.0, with both
`tink` and `tink-android`. The two agree on every value. Tink opened
every blob below, and refused each with one changed byte.

Tink cannot be told which nonce to use. So the blobs below are tests for
opening. Sealing is tested by a round trip.

### Published vectors that the tests include

1. HKDF-SHA256: [RFC 5869](https://www.rfc-editor.org/rfc/rfc5869),
   appendix A, test cases 1 to 3.
2. XChaCha20-Poly1305:
   [draft-irtf-cfrg-xchacha-03](https://datatracker.ietf.org/doc/html/draft-irtf-cfrg-xchacha-03),
   appendix A.3.1.
3. BIP-39, 256 bits, from the
   [BIP-39 specification](https://github.com/bitcoin/bips/blob/master/bip-0039.mediawiki)
   test vectors:

   | 32 bytes | Words |
   |---|---|
   | `00` 32 times | `abandon` 23 times, then `art` |
   | `7f` 32 times | `legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth useful legal winner thank year wave sausage worth title` |
   | `80` 32 times | `letter advice cage absurd amount doctor acoustic avoid letter advice cage absurd amount doctor acoustic avoid letter advice cage absurd amount doctor acoustic bless` |
   | `ff` 32 times | `zoo` 23 times, then `vote` |
   | `68a79eaca2324873eacc50cb9c6eca8cc68ea5d936f98787c60c7ebc74e6ce7c` | `hamster diagram private dutch cause delay private meat slide toddler razor book happy fancy gospel tennis maple dilemma loan word shrug inflict delay length` |
   | `9f6a2878b2520799a44ef18bc7df394e7061a224d2c33cd015b157d746869863` | `panda eyebrow bullet gorilla call smoke muffin taste mesh discover soft ostrich alcohol speed nation flash devote level hobby quick inner drive ghost inside` |
   | `066dca1a2bb7e8a1db2832148ce9933eea0f3ac9548d793112d9a95c9407efad` | `all hour make first leader extend hole alien behind guard gospel lava path output census museum junior mass reopen famous sing advance salt reform` |
   | `f585c11aec520db57dd353c69554b21a89b20fb0650966fa0a9d6f74fd989d8f` | `void come effort suffer camp survey warrior heavy shoot primary clutch crush open amazing screen patrol group space point ten exist slush involve unfold` |

### Recovery key, words, key ID

```text
recovery key  000102030405060708090a0b0c0d0e0f
              101112131415161718191a1b1c1d1e1f

words         abandon amount liar amount expire adjust cage candy
              arch gather drum bullet absurd math era live
              bid rhythm alien crouch range attend journey unaware

key ID        b19d376f
```

### Derived keys, app name `water`

```text
label  shkriuss.app/v1/water/record
key    2ea787db61b3469728cb62c4d9ce8189
       1169363dc3a25bfd24db275641f13980

label  shkriuss.app/v1/water/backup
key    856f496f008216060733447a8093752b
       3bc04195cb164396e13b034e92c7c463

label  shkriuss.app/v1/water/file-key
key    7a32e58cfa189148f623776170c5e9ba
       b5da910ee080bc94930ba8e8a37362d1
```

The `record` keyset that `KeysetDeriver` returns, as Tink's binary
keyset, 119 bytes:

```text
08efeef48c0b126f0a630a3b747970652e676f6f676c65617069732e636f6d2f
676f6f676c652e63727970746f2e74696e6b2e584368614368613230506f6c79
313330354b657912221a202ea787db61b3469728cb62c4d9ce81891169363dc3
a25bfd24db275641f139801801100118efeef48c0b2001
```

The `recovery` keyset, 113 bytes:

```text
08efeef48c0b12690a5d0a31747970652e676f6f676c65617069732e636f6d2f
676f6f676c652e63727970746f2e74696e6b2e486b64665072664b6579122612
0208031a20000102030405060708090a0b0c0d0e0f101112131415161718191a
1b1c1d1e1f1801100118efeef48c0b2003
```

### Kind 1: sealed record

```text
record ID        00112233-4455-4677-8899-aabbccddeeff
plaintext        7365616c6564207265636f72642074657374
                 (the ASCII text "sealed record test")
nonce            404142434445464748494a4b4c4d4e4f5051525354555657
associated data  53484b010100112233445546778899aabbccddeeff

blob, 68 bytes
53484b010101b19d376f404142434445464748494a4b4c4d4e4f505152535455
56579de67bfa1e55912b5ad2d254cb6bda565a1a54d613396f3c713edc2a0fe2
ac872b70
```

It must not open with the record ID changed in its last byte.

### Kind 2: file stream

```text
file key         a0a1a2a3a4a5a6a7a8a9aaabacadaeaf
                 b0b1b2b3b4b5b6b7b8b9babbbcbdbebf
file ID          0f1e2d3c-4b5a-4978-8695-a4b3c2d1e0ff
salt             606162636465666768696a6b6c6d6e6f
                 707172737475767778797a7b7c7d7e7f
nonce prefix     10111213141516
associated data  53484b01020f1e2d3c4b5a49788695a4b3c2d1e0ff
stream key       89e679d7dddafc7dadf998c023639cfc
                 39417066b3fa378bd44ba32d10af66cc
```

Empty plaintext, blob of 61 bytes:

```text
53484b010228606162636465666768696a6b6c6d6e6f70717273747576777879
7a7b7c7d7e7f10111213141516d342b9778f744a3bcac7ee6f3c6f72ca
```

Plaintext `66696c652073747265616d2074657374`, the ASCII text
"file stream test", blob of 77 bytes:

```text
53484b010228606162636465666768696a6b6c6d6e6f70717273747576777879
7a7b7c7d7e7f101112131415169a858c7fe385e11df99795433c2849a9996fb1
94fa42f38705612211e018459a
```

Longer plaintexts. Byte number i of the plaintext, counted from 0, is
i mod 251. The test builds the blob from the values above, with the salt
and nonce prefix given, compares its SHA-256, and lets Tink open it.

| Plaintext bytes | Segments | Blob bytes | SHA-256 of the blob |
|---|---|---|---|
| 1,048,520 | 1 | 1,048,581 | `6cfb3b27f59afea137cdc6381b7b0b66728933abc71323f67fdce4133f6e9f77` |
| 1,048,521 | 2 | 1,048,598 | `1c5ff74f80ca384cde7d51f1aca07ccb0ecf0672518d6304243b7544f03e6fa6` |
| 2,500,000 | 3 | 2,500,093 | `d1d38e3431844f0154f450fe9956c8c26d08fc9d7a7b016c43228ad9ee7df5bb` |

SHA-256 of the three plaintexts, in the same order:

```text
c1d229c473a1b2dc6f785f4e20919bd921a161c53a45d1af65b9cd0c5fb245a6
ede29c24f5b1c799ee3fb2bd2522bca23e2c21b928eb7ff19d4a3c97129599e7
bd597bc684f3effbd30ef55f519679760ca77831d212eddc15fb862e7ffb8c8f
```

Each of the three must fail when its last 17 bytes are cut off.

### Kind 3: backup stream

The real backup header is in
[backup-format.md](../architecture/backup-format.md#the-backup-header),
which has an example file of its own. This vector uses the ASCII text
"example backup header" in its place.

```text
key              the backup key for water, above
salt             303132333435363738393a3b3c3d3e3f
                 404142434445464748494a4b4c4d4e4f
nonce prefix     70717273747576
plaintext        6261636b75702073747265616d2074657374
                 (the ASCII text "backup stream test")
associated data  53484b01036578616d706c65206261636b757020686561646572

blob, 79 bytes
53484b010328303132333435363738393a3b3c3d3e3f40414243444546474849
4a4b4c4d4e4f707172737475762f4c25bad40f340da5313be45aabfc5ca63a14
c51f4668b6db5e9affd782c515e5ee
```

### Kind 4: wrapped file key

The file key and file ID of kind 2, in a keyset whose own key ID is
`f1020304`, sealed by the `file-key` key for water. An ID this high is
the usual case and gives a keyset of 131 bytes.

```text
file key as Tink's binary keyset, 131 bytes
08848688880f127b0a6f0a3d747970652e676f6f676c65617069732e636f6d2f
676f6f676c652e63727970746f2e74696e6b2e41657347636d486b6466537472
65616d696e674b6579122c120808808040102018031a20a0a1a2a3a4a5a6a7a8
a9aaabacadaeafb0b1b2b3b4b5b6b7b8b9babbbcbdbebf180110011884868888
0f2003

nonce            808182838485868788898a8b8c8d8e8f9091929394959697
associated data  53484b01040f1e2d3c4b5a49788695a4b3c2d1e0ff

blob, 181 bytes
53484b010401b19d376f808182838485868788898a8b8c8d8e8f909192939495
9697cbcbd5a521af018ed74a13ea64fbbe296353cabfef7eb6763a10d101c998
fd871dee2a714739c22cc81c1910f4e485dd0bde9248d796be04fd4f7386a016
cf774dbb16b8010c32089de847b1133a229e418a73800db4463912ca3b3c1f09
602277ee917ce22f2fadd8c5b02f4fc7d65c6f2cadd30c68fe9afa9e00519fe8
25245026b44ae130026fe0affce40112527007f95c
```

### Kinds 4 and 2 in a thumbnail

The thumbnail of the file of kind 2, as
[large-files.md](../architecture/large-files.md#the-bytes-of-a-thumbnail)
lays it out: the length of the wrapped key, 181, in two bytes, then the
wrapped key, then the stream. The file key, the salt, the nonces and the
`file-key` key are those of kinds 2 and 4. Plaintext
`7468756d626e61696c2074657374`, the ASCII text "thumbnail test".

```text
thumbnail's ID   0f1e2d3c-4b5a-8978-8695-a4b3c2d1e0ff
associated data  53484b01040f1e2d3c4b5a89788695a4b3c2d1e0ff
                 53484b01020f1e2d3c4b5a89788695a4b3c2d1e0ff

thumbnail, 258 bytes
00b553484b010401b19d376f808182838485868788898a8b8c8d8e8f90919293
94959697cbcbd5a521af018ed74a13ea64fbbe296353cabfef7eb6763a10d101
c998fd871dee2a714739c22cc81c1910f4e485dd0bde9248d796be04fd4f7386
a016cf774dbb16b8010c32089de847b1133a229e418a73800db4463912ca3b3c
1f09602277ee917ce22f2fadd8c5b02f4fc7d65c6f2cadd30c68fe9afa9e0051
9fe825245026b48e1438d82e3e538db4fa1be7345f6d7c53484b010228606162
636465666768696a6b6c6d6e6f707172737475767778797a7b7c7d7e7f101112
13141516b365c425a8dc81b1dd5180abc4b8e74ca54419b6a7897c495b0abd20
cfb2
```

### Kind 5: keyset wrapped by a hardware key

A hardware key cannot have a known value. This vector uses an ordinary
AES-256-GCM key in its place. It proves the layout: Tink's AES-GCM key
with no prefix opens bytes 10 to the end.

```text
key standing in  c0c1c2c3c4c5c6c7c8c9cacbcccdcecf
                 d0d1d2d3d4d5d6d7d8d9dadbdcdddedf
hardware key     kind 1 (Background), number 1
keyset           the record keyset for water, above
IV               202122232425262728292a2b
associated data  53484b010501000000017265636f7264

blob, 157 bytes
53484b01050100000001202122232425262728292a2b49dafd91121a02df2886
16f8de4f9979d93f76878ea3a72717a5a0624c108e790fbc0caf9ba2b93e77a8
fc1c20c4584b5ea7f0ce51eb96e825c29ab93e3d2a16247d912331ec1ab09468
3f263e4f8d759739b98b501e3f969f646a5d75b426ddefcf8c17facaf120d099
de01854b108f58a9ff8768fca193f7fce8d937f5dc0b2efa4402b2edb7
```

### Sync: the account key, a statement and a signed request

Computed with Python's `cryptography` package, 50.0.1, and again by the
server's tests in Node.js
([`backend/test/vectors.test.mjs`](../../backend/test/vectors.test.mjs)).
The Worker's Web Crypto checks both signatures, and refuses the request
signature with one changed byte. `SyncVectorsTest` in `core/crypto`
makes the same bytes with Tink, and the same Ed25519 signature.

The recovery key and its key ID are the ones of
[Recovery key, words, key ID](#recovery-key-words-key-id). The device
key is the P-256 key of RFC 6979, appendix A.2.5. Its signature below
is the deterministic one of RFC 6979. A device's own signatures are
random, so a test checks a signature, it does not compare it.

```text
account key      HKDF-SHA256(recovery key, salt empty,
                 "shkriuss.app/v1/sync/account", 32)
private          09a1f1161f66bb9f5b2222bd59305e2dc520b760cd602c035eb5bbbf9ead0ed4
public           59f0ee643d495c2d326a58558728cb7a28536daa950bc8be80cff2e3eef0d3b2

device key       c9afa9d845ba75166b5c215767b1d6934e50c3db36e89b127b8a622b120f6721
public, 65 bytes 0460fed4ba255a9d31c961eb74c6356d68c049b8923b61fa6ce669622e60f29f
                 b67903fe1008b8bc99a41ae9e95628bc64f2f1b20c2d7e9f5177a3c294d44622
                 99
device ID        b18b86ce1389e46de87aa4a5131ce83c

server ID        0f0e0d0c0b0a09080706050403020100
address          https://sync.example.workers.dev
time             1767225600000 (2026-01-01T00:00:00Z)

join statement, 135 bytes
53484b53594e4301010f0e0d0c0b0a09080706050403020100b19d376f000001
9b76daa8002068747470733a2f2f73796e632e6578616d706c652e776f726b65
72732e6465760460fed4ba255a9d31c961eb74c6356d68c049b8923b61fa6ce6
69622e60f29fb67903fe1008b8bc99a41ae9e95628bc64f2f1b20c2d7e9f5177
a3c294d4462299

its Ed25519 signature
42f7cfec0f61f657951108eb309a24cd6b1f7af049cea9951dbfe232c7a0cf2d
5fd7f6fc42cc00eb6bced8a54c0d139a9b5121953259cf55574844ec076e5907

signed request   GET /v1/heads, no body, time 1767225660000
bytes, 93 bytes
53484b53594e4301100f0e0d0c0b0a09080706050403020100b18b86ce1389e4
6de87aa4a5131ce83c0000019b76db92600100092f76312f6865616473e3b0c4
4298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855

its ECDSA signature, r then s
2d55454e770f3f27f5cb83e3869fcb76acb563a7f86e0dbcecf2cef843825bf9
b75946bff6aebbcb477595a46515b46e56580bf4b60b8ad9fdb5d31550b58f72

name key         HKDF-SHA256(recovery key, salt empty,
                 "shkriuss.app/v1/sync/record", 32), one key b19d376f
                 645600ae76271c4ebf4d5255e3b2348f90c05207da737b49b7c570c27c3ba9a4

sealed name      "Pixel 9 Pro" of the device b18b86ce1389e46de87aa4a5131ce83c,
                 kind 1, 62 bytes
53484b010101b19d376f0a06008d2574b58f5bca24e039f577a59182f8e48f82
9495ba56270ac7f093080a0e1b47e21c4251f5283d2ea71c18c10a28ef52
```

The sealed name was made by `core/crypto`, and opened again with
Python's `cryptography` package: HChaCha20 on the first 16 bytes of the
nonce, then ChaCha20-Poly1305, with the associated data `53484b0101`
and the 16 bytes of the device ID. Its plaintext is `01` and the name.

## What the tests must cover

Items 1 to 8 and 10 to 18 are unit tests
([build.md](../development/build.md#unit-tests)). Item 9 runs on
emulators, in the emulator job of CI. Those tests and what they showed
are in
[emulator-tests.md](../development/emulator-tests.md#the-tests-of-the-hardware-keys).

Unit tests run on the JVM with Robolectric, where no Keystore exists. So
`core/crypto` takes its hardware keys through an interface passed in by
constructor, and the tests pass a software one with the same byte layout.

1. Every vector on this page, and the published ones. That of a
   thumbnail is in `ThumbnailStoreTest` of `core/photos`. The RFC's HKDF
   cases use a key shorter than 32 bytes, which Tink's `HkdfPrfKey` does
   not take. They are tested with Tink's `subtle.Hkdf`, the same code
   that the streams use.
2. Round trips for every kind, with empty, small and large input. A
   stream larger than memory, without loading it. A file stream read from
   the middle gives the bytes that a read from the start gives, also
   beyond 2,147,483,647 bytes, and refuses whatever that one refuses. In
   `SeekableStreamTest`.
3. For every kind: one changed byte anywhere, a cut blob, a wrong key, a
   wrong ID in the associated data, a wrong kind, a higher version, a
   wrong magic.
4. Every answer of "Reading a blob", and that no answer, log line or
   `toString` holds key bytes, words or plaintext.
5. The words: every published vector, a wrong checksum, a word not in
   the list, upper case and extra spaces, the hash of the word list.
6. A keyset with two recovery keys: both open old blobs, the primary
   seals.
7. The move from a random `file-key` key to a derived one, stopped in the
   middle and continued. The keys that are kept for a damaged database:
   a stop between the two writes, keys that are only in memory, the app
   lock, damage, and their deletion. In `FileKeyMoveTest`.
8. The provider check, and a check that no module but `core/crypto`
   imports Tink, `javax.crypto`, `java.security.KeyStore` or
   `android.security.keystore`.
9. Emulator tests in GitHub Actions on Android 15, the minimum, and the
   newest. Each hardware key kind is made and used. After the screen
   lock is changed, removed and set again, each key is there or gone as
   the table in "When things change" says. The tests are in
   `android/core/crypto/src/androidTest/`. What an emulator cannot
   check, such as StrongBox and a real fingerprint, is in
   [emulator-tests.md](../development/emulator-tests.md#what-an-emulator-cannot-check).
10. Key files that went missing: every one of `record`, `backup` and
    `file-key`, alone and together, with the recovery key kept or not,
    the app lock on or off, the move of the file keys under way or not,
    and with the note or without. The app asks for the words, the right
    ones bring every file back, others are refused, and no random
    `file-key` takes the place of a lost one. In `MissingKeysetsTest`,
    and for the screens in `MissingKeyFilesTest` of `core/security`.
    Start over. Stopped before each change, then
    started over with the same words and with other words, also from a
    finished setup that lost keysets; not offered while this app or
    another one may keep the recovery key, the app lock is on, one of the
    three is damaged, or a file that it needs cannot be read now; files
    added in between. `file-key-old` only grows. A key ID that would
    stand for two keys is refused. In `StartOverTest` and
    `MissingKeysetsTest`. After a stop, the old words or the new ones
    finish the setup, whatever became of `backup`, and one bad read of
    `file-key` or `file-key-old` costs no file. In
    `StoppedStartOverTest`.
    The warning that files are lost, also after such a stop, beside
    another `file-key`, and when any one read fails; file keys that are
    only in memory, before words, before a start over, and when one look
    at their file fails while another file changes; one look that fails
    never makes an unfinished setup look like a new app; and a note with
    wrong bytes. In `MissingKeysetsTest`.
11. A damaged keyset file. Repaired with proven
    words; the note as the proof when no keyset opens, and never beside
    one that opens; refused without proof, with other words, and with a
    proof that holds more keys; a stop after the copy; a set-aside copy is
    never written over; damage that a prompt found, but only the second
    prompt in a row, for the same bytes; an answer after a prompt that is
    no wrong tag, which marks nothing; giving up, but never a good keyset
    after one wrong read, also a `file-key-old` whose hardware key is gone, but not before the other
    keys are back; what is never given up, also a `file-key-old` in
    memory; giving up when the file cannot be removed. In `RepairTest`
    and `KeysetFilesTest`. Which exception says what, in
    `HardwareKeyRulesTest`.
12. Every keyset in memory is dropped after a write
    ([Keys in memory](#keys-in-memory), point 7),
    so that a change that failed half way leaves nothing stale behind.
    In `StartOverTest`. A change of `file-key-kept` locks nothing. In
    `FileKeyMoveTest`. A write or a removal that failed drops them too,
    but for the keysets that rule names. In `RepairTest`,
    `FileKeyMoveTest`, `AppLockTest` and `SyncKeysTest`.
13. The checks of the words before the app lock.
    Four words of the kept key, and all 24 words, give a proof that names
    the key ID of `record`; a wrong word, another recovery key, three or
    five positions and an app with no recovery key do not; the checks
    store nothing and keep the app unlocked; a `record` that cannot be
    judged stops them; turning on refuses a proof for another `record`
    key and changes nothing. In `WordsProofTest`. When the app locks, and the screens, are tested in
    `core/security`
    ([security-screens.md](../architecture/security-screens.md#tests)).
14. The handover between apps. A keeper derives exactly the keysets that
    the words would give the asking app, behind the prompt of its
    Recovery guard, only for another data app; the keysets travel
    through a bundle unchanged; every way a bundle is refused; the
    asking app stores them as entered words, in an app with no keys, with
    the same keys, with another recovery key, after a setup that stopped,
    with a damaged keyset file, with the app lock on and after it was
    reset; four words checked by a keeper are the proof for the app lock
    only with the asking app's own `record`. In `HandoverTest`.
15. Storage that refuses a change of a keyset file. A write on a full
    phone, at each write of a setup and of the app lock: it is reported,
    the old file is whole, and a second try finishes it. The first random
    `file-key` that cannot be stored is a storage error, not an answer
    about keys. A removal that fails, or that may not survive a power
    loss, is reported. After a setup that failed, the app knows whether
    all its keys are stored, or that it cannot tell. A left-over `.tmp`
    file that cannot be deleted
    does not stop the start. A keyset file that Android cannot look at
    for a moment is not deleted at start, and neither is a hardware key,
    also when the list of the folder is short or empty.
    In `KeysetFilesTest`, `HardwareKeyRulesTest`, `FileKeyMoveTest`,
    `KeySetupTest` and `AppLockTest`.
16. A kept recovery key that is not the app's own. Its words show, and
    the app can tell whose they are, by `record`, `backup` or the note;
    they can show again until the app's own key takes their place; it
    gives no keys, no proof and no signature, and after such a refusal the
    app is no keeper, but nothing takes the place of the key; the app's
    own key takes its place once the words were shown; while nobody can
    tell, nothing goes out. A start over moves a kept key that is of no
    use aside as its last step, also when that fails or a stop comes in
    between, and leaves the key that it starts over with. After such a
    stop, the words of the kept key or the new ones finish the setup. One
    look at the file that fails or is wrong costs no kept key. In
    `OtherKeptKeyTest`.
17. A keyset file that cannot be read. Proven words write it again, with
    the app lock on or off, and after one read that fails it stays as it
    is; other words and words without a proof change nothing; a
    `file-key` without a `record` file is never written over; the number
    of a new hardware key, and which files stop one or keep an unused
    one; an unreadable `recovery` beside each loss, which holds no words
    back, and uses of a `file-key` that only memory holds beside it,
    which leave no key behind when they fail; a stop at each step, after
    which the old file can be read again; and
    every mix of whole, damaged, missing and unreadable files among the
    four, with the note and without; a note that cannot be read, whatever
    became of `record`. In
    `UnreadableKeysetsTest` and `HardwareKeyRulesTest`, and for the
    screens in `MissingKeyFilesTest` of `core/security`.
18. A `file-key` or `file-key-old` in memory whose file is damaged. It is
    stored again, for the security screen, for words, for a start over,
    and at the end of the move; on a full phone it stays in memory and is
    not given up; the change of another file, a screen that turns off,
    one read that fails, and two looks in a row that fail while the file
    is gone do not cost it; behind the app lock it is left alone, and one
    wrong read never turns the app lock off. In `RepairFromMemoryTest`.

## Assumptions

Things this page takes as true, or chose without a decision by the
owner. Each one is a place to object.

1. Deriving keys with Tink's `KeysetDeriver` and our labels counts as a
   construction that Tink provides. The labels are names, not
   cryptography.
2. Four bytes of HKDF output, under their own label, are safe to publish
   as a key ID.
3. Sealing a keyset means Tink's AEAD over Tink's binary keyset, not
   `serializeEncryptedKeyset`. The reason is under kind 5. Sealing one
   key per file this way is our use of two Tink primitives together.
4. The direct Keystore cipher call for the prompt keys is the same
   construction as Tink's `AndroidKeystore` AEAD: AES-256-GCM, a random
   12-byte IV from the Keystore, a 16-byte tag, the same layout.
5. The HKDF salt is empty. That is sound because the recovery key is
   uniformly random.
6. All streams use `AES256_GCM_HKDF_1MB`. One megabyte of memory per open
   stream is fine on every supported phone.
7. Every file has its own record, and the file ID is that record's `id`.
8. The header is `SHK`, a version and a kind, with the kind numbers on
   this page. The keyset names and the alias pattern `shk.<kind>.<number>`
   are as written here.
9. The words are BIP-39 English, 24 words, encoding only.
10. A recovery key whose key ID is 0, or is already known to the app, is
    made again.
11. Android behaves as its reference says, also on GrapheneOS, in a
    secondary profile and in Private Space: keys that need a prompt are
    removed with the screen lock and not by a fingerprint change;
    `setUnlockedDeviceRequired` is safe from Android 15; a key with no
    such setting is not removed by any lock or fingerprint setting. Read
    in the reference of `KeyGenParameterSpec.Builder`. The binding of a
    prompt key to the device credential, and the deletion of an app's
    keys when its data is cleared, were also read in Android 16's source.
    - The emulator tests, on AOSP emulators with Android 15 and 17,
      confirmed it for the screen lock. A key that needs the prompt stays when the PIN is
      changed, and still works after it. It is deleted at once when the
      screen lock is removed, and does not come back when a lock is set
      again. A key that needs no prompt stays through all of it. The
      Unlocked key is made and used with no screen lock,
      stays when the lock is removed, and is refused while the emulator
      is locked.
    - Not confirmed, because an emulator cannot check them: a
      fingerprint added or removed, GrapheneOS, a second profile,
      Private Space, and app data cleared
      ([emulator-tests.md](../development/emulator-tests.md#what-an-emulator-cannot-check)).
12. A key that accepts fingerprint and device credential can be made with
    no fingerprint enrolled. Read in Android 16's source. The emulator
    tests confirmed it on emulators with Android 15 and 17: they have no
    fingerprint, and the Lock key and the Recovery guard were made. With
    no screen lock, making them fails, as the page says.
13. `setInvalidatedByBiometricEnrollment(false)` is set although the
    device credential already makes it unnecessary. It makes the intent
    plain.
14. The prompt keys do not also set `setUnlockedDeviceRequired`.
15. Android refuses to install an app on a version below its minimum,
    Android 15. So no app runs where the Unlocked key would be deleted
    with the screen lock, and the code does not check the version.
16. `GmsCore_OpenSSL` exists only if an app installs it. Read in Tink's
    source at tag `v1.24.0`.
17. Tink keeps its key and ciphertext formats stable across releases, as
    it promises.
18. Kotlin cannot wipe memory for certain. Dropping references and
    dropping keysets when the screen turns off is enough for this threat
    model.
19. Android's own backup stays off in every app, as in Catalog.
20. A sealed record is small enough to hold in memory.
21. The Sync app holds no key that opens data
    ([ADR 0005](../adr/0005-no-network-permission-in-data-apps.md)). It
    holds its device key and the keyset for the names of devices
    ([Sync keys](#sync-keys)).
22. A wrapped file key sealed by a random `file-key` key never leaves the
    phone: no backup and no file record goes out while `file-key-old`
    exists.
23. Android's own `BiometricPrompt` takes a cipher together with
    fingerprint or device credential, also when no fingerprint is
    enrolled. Read in Android 16's source. The emulator tests confirmed
    it on emulators with Android 15 and 17: the prompt took the cipher of
    a Lock key and of a Recovery guard and was answered with the PIN, to
    encrypt and to decrypt. A fingerprint as the answer, and a key in
    StrongBox, are not confirmed, because an emulator cannot check them.
24. For a key that needs the prompt, the cipher can be started before the
    prompt, and associated data must wait until after it. An encrypt
    operation gives its IV when it is done. Read in Android's source. The
    emulator tests confirmed it on emulators with Android 15 and 17:
    - In the page's order every step works, and the IV read after
      encrypting is 12 bytes.
    - Without the prompt, the last step fails and nothing is stored. One
      prompt serves one operation: a second cipher is not opened by it.
    - With associated data given before the prompt, Android does not
      complain at that call. The operation is lost all the same: it
      fails at its last step, also after a prompt that succeeded.
25. No part of an app runs before the first unlock after a restart, and
    the keyset files are in credential-encrypted storage.
26. `RecordWriter` can get a function that seals file keys again without
    moving `updatedAt`, as ADR 0027 point 8 allows for restore and
    import.
27. Flushing a file and its folder to storage, then renaming, is enough
    to survive a power loss on the supported phones.
28. `KeyStore.getKey` on the Android Keystore answers "no key" only for
    "not found", and throws for every other failure. Read in the source
    of Android 15 and 16. The emulator tests confirmed the first half on
    emulators with Android 15 and 17: "no key" for an alias that was
    never made, that was deleted, and that Android deleted with the
    screen lock. The second half cannot be tested: a test cannot make
    the real Keystore fail.
29. `KeyStore.aliases` comes back empty or short when the Keystore
    fails. Read in the source of Android 15 and 16. The code never
    depends on the list being complete. The emulator tests confirmed that
    the list shows each key from when it is made until it is gone. A list
    from a failing Keystore cannot be tested.
30. `KeyPermanentlyInvalidatedException` reaches the app from the cipher.
    When a key is loaded, Android reports the same state as a key that
    cannot be recovered, which the code counts as "not usable now". Read
    in Android's source. The emulator tests could not confirm it: no test met
    this state. On emulators with Android 15 and 17, a key that Android
    deleted with the screen lock is simply "not found", which the code
    counts as gone. Starting a cipher for it also answers "gone".
31. A folder can be flushed to storage through a `FileChannel` opened on
    it. That is how the code flushes `shk-keys/`. The emulator tests confirmed on
    emulators with Android 15 and 17 that the call works on Android's
    file system: every keyset file in the tests is replaced this way.
    That the file survives a loss of power (assumption 27) cannot be
    tested.
32. Tink's code path for Android is the same construction as the one a
    JVM test runs. A JVM test never runs the Android path, because Tink
    tells Android from a desktop by Java's vendor name. The emulator tests ran
    every vector of this page and the published ones on emulators with
    Android 15 and 17. All pass. Android's own provider is there, and no
    Play services provider.
33. The Keystore answers a blob whose tag is wrong with
    `AEADBadTagException`, and every other failure with another
    exception, also after a prompt that succeeded. Read in the source of
    Android 15 and 16: only the error `VERIFICATION_FAILED` becomes that
    exception, and the interface of the secure hardware asks for that
    error when a tag is wrong. The emulator tests confirm it, with and
    without a prompt, on emulators with Android 15 and 17. Not known for
    a phone whose hardware does not keep to the interface. The app counts
    a file as damaged only on that exception, and a file behind the prompt
    only when two prompts in a row end with it. That matters, because a
    wrong mark on a kept recovery key can offer the user to start over,
    which moves that key aside. A repair is safe also after a wrong mark:
    it needs the proven words, and stores the keyset those words derive.

## The owner's decisions

The owner's decisions on this page. Each is built into the page above,
or into [security-screens.md](../architecture/security-screens.md#the-app-lock)
and [notifications.md](../architecture/notifications.md#while-the-app-lock-is-on).

| Question | Decision |
|---|---|
| App lock on, screen lock removed, words lost | Accepted. The app-lock screen and the user guide say it plainly. The security screen offers to start over with a new recovery key, after the same warning as for lost key files ([Starting over without the words](#starting-over-without-the-words)). |
| When the handover between apps is built | A piece of work of its own, with its decision record ([ADR 0041](../adr/0041-the-handover-between-apps.md)). |
| Protecting the handover on its way | No extra encryption. The keeper also checks the caller's signing certificate itself. [ADR 0041](../adr/0041-the-handover-between-apps.md) confirms both. |
| Entering the words in a second app | It asks "keep it here too" only when another keeper of the same recovery key is on the phone. Otherwise it keeps the key without asking. |
| A permission for the handover | None. The handover screen and the status provider are exported with no permission, and each checks the caller's certificate itself before anything else ([ADR 0041](../adr/0041-the-handover-between-apps.md), points 6 to 8). |
| The handover in preview builds | Previews of one run take part with each other: the workflow signs them with one throwaway key. Never with a real app ([ADR 0041](../adr/0041-the-handover-between-apps.md), points 21 and 22). |
| How an app finds the keepers | A status provider in each data app, which answers only callers that pass the keeper's check, with a live answer and the current key ID. |
| A handover in an app that already has keys (open question 2) | It does what the words do, except keeping and starting over. |
| The word list | `english.txt` from Trezor's python-mnemonic, MIT licence, the same SHA-256. Source and licence are recorded with the project's third-party material. |
| The QR code (open question 3) | Words only. Nothing draws or scans a QR code. Decided again with the sync design, the same way ([The QR code](#the-qr-code)). |
| Pasting the words | Not offered. |
| How many words to confirm | Four at setup, four when the app lock is turned on. |
| A software-only Keystore | Allowed, with a clear notice. |
| Preview builds share derived keys with their app | Accepted. The guide tells testers never to type real recovery words into a preview build ([test-a-pull-request.md](../development/test-a-pull-request.md#safety)). |
| Tink's four companion libraries | Accepted as they come. |
| The build check for Play services classes | In the APK rules check. |
| StrongBox cannot be tested in an emulator | No release waits for a manual check of it ([ADR 0039](../adr/0039-no-manual-checklist-for-a-release.md)). |
| The emulator tests | In the emulator job of CI ([emulator-tests.md](../development/emulator-tests.md)). |
| The system prompt | Android's own `BiometricPrompt`. No AndroidX Biometric in `core/crypto`. |
| Where third-party material is listed | In [third-party.md](../development/third-party.md): the word list, Tink and its four libraries, and everything else that ships in an app. The MIT text is next to the word list. |
| Sealing file keys again in the database | Its own `RecordWriter` function, `sealFileKeyAgain`, built with Notes, the first app that stores files. |
| How the code asks whether a hardware key exists, and how it lists keys | Two more direct calls: `KeyStore.getKey` for "exists" and `KeyStore.aliases` for the list. Tink's `hasKey` is not used. A list is never proof that a key is gone, a key is made only after its exact alias was asked for, and rule 8 deletes only keys the list shows. The emulator tests check it. |
| A setup that stopped half way, then a different recovery key | Nothing is stored unless every derived keyset that is stored already, and the note of the recovery key, fit the given recovery key. A `backup` that opens, and a `file-key` that is exactly the derived one, go before the note, the second only if that closes no older files that start over would warn of. A user who cannot give the same words can start over (open question 11, below). |
| The order of steps when the app lock is turned on | Move first: the new key and the other keysets first, then the Lock key and the prompt, then `file-key`, and the old key is deleted last. If the app stops before that, the old key waits until the files show that none needs it (rule 8). |
| How a user starts over after a setup that stopped half way (open question 11) | An explicit start over. The old file keys join `file-key-old`, and the `backup` of the unfinished setup is copied aside and written over. It is an exception to rule 2, and the page says why it is safe ([Starting over without the words](#starting-over-without-the-words)). |
| A user who lost key files and the 24 words (open question 11) | May start over with a new recovery key, after a warning that the app's files can then never be opened again. Without the words nothing brings them back, and without start over the app could never make a backup or take a file again. The apps offer it whichever of `record`, `backup` and `file-key` is gone, or only their hardware keys ([Starting over without the words](#starting-over-without-the-words), step 1). |
| A keyset file that is damaged while its hardware key lives (open question 12) | Repair with proven words: an exact match of another stored keyset or, if none opens, the key ID in the note of the recovery key. The damaged file is copied aside and kept, never deleted, and the keyset is stored again ([A damaged keyset file](#a-damaged-keyset-file)). |
| A keyset file that Android can never read again (open question 12) | Proven words write `record`, `backup` or `file-key` again over it. No copy can be made, and none is needed: the words derive the same keyset. `file-key-old` stays as it is, because no words bring it back ([A keyset file that cannot be read](#a-keyset-file-that-cannot-be-read)). |
| A key of files in memory whose file is damaged (open question 12) | It is stored again, never given up ([Turning it on, unlocking, turning it off](#turning-it-on-unlocking-turning-it-off)). |
| A damaged keyset that no words can bring back | "Give up these files", offered only when `file-key-old`, or the `file-key` of an app without `record`, is damaged, or when the hardware key of `file-key-old` is gone and the app has its other keys. A plain warning comes first: those files can then not be opened on any device. |
| The random file keys of a database that is damaged and put aside | Kept until the user deletes that database ([The keys of a damaged database](#the-keys-of-a-damaged-database), [ADR 0053](../adr/0053-the-old-file-keys-stay-with-a-damaged-database.md)). |
| `file-key` damaged under the app lock | Repaired under a key that needs no prompt. The app lock is then off, and the app lock screens tell the user. |
| The permission `USE_BIOMETRIC` (open question 4) | [ADR 0031](../adr/0031-use-biometric-for-the-system-prompt.md): `core/security` declares it, Catalog removes it, and the APK rules check allows it per app. |
| AndroidX Biometric (open question 5) | Used nowhere. The app lock uses Android's own prompt too. ADR 0003, point 4, says so. |
| Checking the words in an app that does not keep the recovery key (open question 1) | All 24 words, on the screen of "Entering it". Words that give this app's own `record` key are the proof. No four words on top, and the key is not kept. A keeper asks for four words, as before. A keeper of the same key can also check four words for it ([ADR 0041](../adr/0041-the-handover-between-apps.md), point 19). |
| Proving the check in code | `AppLock.beginTurnOn` takes a `WordsProof`. Only `KeySetup.checkFourWords`, `KeySetup.checkAllWords` and `KeySetup.checkWordsAtKeeper` make one. It names the key ID of the `record` key it was checked against, and `beginTurnOn` refuses a proof for another key. |
| A keeper app that cannot read its kept recovery key | It asks for all 24 words instead: the same check as an app that does not keep the key. |
| A kept recovery key that is not the app's own | It is checked at each use. Its words show, with a line that they are not this app's and that other apps and old backups may need them, and can show again as long as the phone keeps it. It is never used as the app's own. Once its words were shown, the app's own key takes its place when the user enters and keeps the app's words, and a start over moves it aside ([A kept key that is another recovery key](#a-kept-key-that-is-another-recovery-key)). |
| Which answer of the Keystore says that a key file is damaged | Only the one for a wrong tag. After any other error the app says to try again (rule 1). Behind the prompt it takes that answer twice in a row ([A damaged keyset file](#a-damaged-keyset-file)). |
| The kept recovery key during the four words | It leaves memory when the screen stops, as on the screen that shows the words, and when an error ends the turn-on. A turn of the phone does not count. The prompt asks again on the way back. |
| When the app locks | When it leaves the screen (the default), or after 1, 5 or 15 minutes or 1 hour away. Time away is counted with a clock the user cannot change. The app always locks when the screen turns off with the app on it, and after Android stopped it. |
| What a waiting app learns of a screen that turned off | Nothing sure. Android holds the screen-off broadcast back, and a late one is ignored. "Keys in memory", point 5, says what happens; the user guide says it plainly. |
| What a notification shows while the app lock is on | Only its channel's name and a fixed text, unless the user turns on "Show the text in notifications". Turning the app lock on posts the shown notifications again in that form. If the state cannot be read, the text is hidden. |
| The app lock screen | It asks for the system prompt each time it opens while the app lock is on, before it shows anything. Closing the prompt closes the screen. |
| A state of the app lock that cannot be read | Counted as on, if the app lock may be on (rule 7): the screens stay behind the gate and Android keeps no picture of them. The system prompt, with no key, opens the screens until the next lock. The file keys stay closed, and the security screen offers the repair. On a phone without a screen lock the app lock cannot be on, and the app opens as with it off. |

Where the page was silent, the owner approved these readings of it:

1. A reader checks the magic, then the kind, then the version. The
   answers for short input, for a version `00` and for refused content
   are fixed ([Reading a blob](#reading-a-blob)).
2. "Needs keys this app does not have now" also covers a missing keyset
   file and a hardware key that is not usable now.
3. Which failure of a hardware key is "gone", which is "not usable now"
   and which is "damaged or changed" (rule 1).
4. The names of the keyset files and of the file that is written while
   one is replaced ([Where keys are stored](#where-keys-are-stored)).
5. Rule 4 decides the number of a new hardware key. A number can come
   back.
6. What "a keyset is made" means in rule 3. Rule 2 has seven exceptions
   ([Rules for making, replacing and losing a hardware key](#rules-for-making-replacing-and-losing-a-hardware-key)).
7. `file-key-old` is wrapped by the Unlocked key, as `backup` is.
8. The three states of the app lock.
9. How typed words are read, and the three results for entered words
   ([Entering it](#entering-it)).
10. Record and file IDs come only in the 36-character form.
11. `core/crypto` itself refuses a backup and the app lock while
    `file-key-old` exists.
12. The screen lock is asked from `KeyguardManager`. The provider check
    runs at every way into the module.

## Open questions

What is left, with what decides it.

1. **Checking the paper copy in an app that is not a keeper**, before
   the app lock is turned on. Decided: all 24 words, or four words in a
   keeper of the same key (rule 2 of "The app lock",
   [ADR 0041](../adr/0041-the-handover-between-apps.md)).
2. **The handover interface.** Decided
   ([Setting up a second app on the same phone](#setting-up-a-second-app-on-the-same-phone),
   [ADR 0041](../adr/0041-the-handover-between-apps.md)).
3. **The QR code.** Decided: words only, also with sync
   ([The QR code](#the-qr-code)).
4. **The permission `USE_BIOMETRIC`.** Decided
   ([ADR 0031](../adr/0031-use-biometric-for-the-system-prompt.md)).
5. **AndroidX Biometric.** Decided: used nowhere
   ([ADR 0031](../adr/0031-use-biometric-for-the-system-prompt.md)).
6. **A new recovery key.** Decided in outline: how other devices, other
   apps and the server learn of it, that old keys are never dropped by
   themselves, how old sealed records are sealed again, and how sealing
   file keys again fits "last writer wins"
   ([sync-protocol.md](../architecture/sync-protocol.md#a-new-recovery-key)).
   Open: the screens of the flow.
7. **The sync signing key.** Decided: ECDSA P-256 in the Keystore, with
   the settings of a Background key ([Sync keys](#sync-keys)).
8. **The largest sealed record.** Decided: 524,288 bytes
   ([sync-protocol.md](../architecture/sync-protocol.md#the-sealed-record)).
9. **File ciphertext that arrives while the app is locked.** Decided:
   the file's sealed record carries the length and the SHA-256 of the
   stream. Only a stream that a record names is fetched, and it is
   stored only if both fit
   ([sync-protocol.md](../architecture/sync-protocol.md#fetching-a-file)).
   The stream is still checked segment by segment when the file is
   first opened.
10. **The threat model page.** Done:
    [threat-model.md](threat-model.md).
11. **Starting over after a setup that stopped half way, or after keys
    were lost.** Decided
    ([Starting over without the words](#starting-over-without-the-words)).
12. **A keyset file that is damaged while its hardware key lives, or
    that cannot be read.** Decided
    ([A damaged keyset file](#a-damaged-keyset-file),
    [A keyset file that cannot be read](#a-keyset-file-that-cannot-be-read)).
13. **Files whose keys were given up.** Their records stay, and their
    files can never be opened again. How does an app show them: hide
    them, mark them, or offer to delete them? Answered for Notes in its
    [specification](../apps/notes/spec.md#files-that-cannot-be-opened):
    each stays as a row that says "This file can no longer be opened"
    and offers **Remove**. Each later app with files decides in its own
    spec.
14. **Repair once a keyset holds keys of two recovery keys.** Repair
    needs an exact match of another stored keyset. After a new recovery
    key, each keyset holds keys of two recovery keys, and the new words
    alone derive only one of them. So repair does not work then.
    Open, with the screens of a new recovery key
    ([sync-protocol.md](../architecture/sync-protocol.md#open-questions),
    question 2).
