# Grammar's engine

The security design of the only native code in the suite: what it is, how
it is kept away from everything else on the phone, what the app believes
of its answers, how it is built, and what checks it.

- Status: agreed for Grammar. Not built. No code of the engine is written
  before the owner has approved this page
  ([ADR 0011](../adr/0011-no-native-code-grammar-exception.md)).
- Decisions:
  [ADR 0058](../adr/0058-grammar-runs-harper-sealed-and-holds-no-key.md)
  for what runs and where,
  [ADR 0059](../adr/0059-how-grammars-engine-is-built.md) for how it is
  built.
- What the app shows is in
  [its specification](../apps/grammar/spec.md).

## At a glance

| Part | Choice |
|---|---|
| What checks the text | [Harper](https://writewithharper.com/), the package `harper-core`, version 3.2.0, unchanged, without its list of synonyms |
| Language model | None that writes text. Harper brings one very small trained model, 0.8 MB, that finds groups of words belonging together. |
| Code of our own in Rust | One small package around Harper, with one function that Android calls |
| Where it runs | A sealed process for each screen with a text: no permission, no network, none of Grammar's files |
| What it gets | A text and the kind of English. Not the own words, and never a key: Grammar has none. |
| What the app believes of its answer | Nothing, until every value was held to its limits |
| Memory safety | Rust. Also Android's allocator, and memory tagging where the phone has it |
| Packages from others | About 215, from crates.io only, each pinned by its SHA-256 and named in a list that a check compares |
| Built | From source, in GitHub Actions, in a job of its own with no secret, no network while it compiles, and pinned tools |
| A release | Builds the engine twice on two machines. A single byte of difference stops it. |
| Size | About 8 MB in the app |

## Words used on this page

- **Harper.** The program that finds mistakes in English, by its authors,
  under the Apache licence 2.0.
- **Our package.** The Rust code of this repository around Harper.
- **The engine.** Both, as one library: `libgrammar.so`.
- **Package.** One piece of Rust code that others publish on crates.io,
  the public place for Rust packages.
- **Request** and **answer.** What goes into the sealed process, and what
  comes out.

## What we defend against

Native code matters for two reasons. A fault in it can be worse than one in
Kotlin, and it comes here with some 215 packages by strangers.

1. **A prepared text.** Any app can open **Check grammar** with any text. A
   text can also come from a web page or a message. It could make the
   engine crash, hang or use all memory, or use a fault in it to run code.
2. **A harmful package.** Harper or a package under it could be changed by
   someone who took over its publisher, now or in a later version. Its code
   runs twice: on the build machine and on the phone.
3. **A changed build.** The library in a release could be something else
   than what the source gives.
4. **A leak by accident**: a text in a log, a crash report or a file.

The design assumes that the engine can be taken over, and asks what an
attacker has then. The answer is
[the text of that one screen](#what-stays-possible), for as long as the
process lives, and no network to send it with.

## Rules

1. The engine runs only in the sealed process. The app's own process never
   loads it. Two screens never share one.
2. The sealed process gets a request and gives an answer, both plain bytes.
   It gets no file, no address, no Android object and no way back into the
   app.
3. The app checks every value of an answer before it uses it.
4. Our package adds no rule for English and changes nothing in Harper.
5. Harper and every other package are used exactly as published. No copy
   with changes, no package from Git, no ready-made binary.
6. `unsafe` Rust of our own is in one file only: the one that takes the
   bytes from Android and gives them back.
7. Nothing of a text goes to a log, to a file or into an error.
8. A fault that shows only with memory tagging or GrapheneOS's other
   protections on is a bug. Turning a protection off is never the fix
   ([ADR 0039](../adr/0039-no-manual-checklist-for-a-release.md)).

## The parts

```mermaid
flowchart LR
  A["Grammar's process<br/>screens, own words, settings"] -- "request: text, English" --> B["Sealed process<br/>libgrammar.so with Harper"]
  B -- "answer: places, messages, suggestions" --> A
```

1. `feature/grammar` knows the engine only as a Kotlin interface: a request
   goes in, a list of findings or a failure comes out. Its tests use a
   stand-in.
2. `app/grammar` has the real one: the sealed service, the code that calls
   it, and the Rust package.

## The sealed process

1. It is a service of Grammar with `android:isolatedProcess="true"` and
   `android:process` of its own, not exported, with no intent filter. This
   is the same kind of process as
   [the PDF process](large-files.md#the-pdf-process) of Drive.
2. Android gives such a process a user ID of its own for each start. It has
   no permission of the app. Android's access rules (SELinux) let it open
   no file of an app, no network connection and no storage, and reach only
   a few of Android's services.
3. The app class of Grammar runs in this process too. It starts nothing
   there: no database, no own words, no settings.
4. The service answers one call, which is written by hand on Android's
   `Binder`. Any other call gets no answer. It has one thread for the
   engine, and handles one request at a time.
5. It loads the library by its name with `System.loadLibrary`, from the
   app's own signed APK. The APK rules forbid the calls that take a path
   ([build.md](../development/build.md#apk-rules-check), rule 9).
6. **One for each screen with a text.** Check has its own, and so has each
   text from another app. The app starts them with
   `Context.bindIsolatedService` and a random name for each, of letters and
   digits. So a text that
   another app prepared never meets the text on Check.
7. **When it starts:** with the first text to check. Harper then reads its
   word list and its rules, which takes about half a second on a computer.
   It stays, so the next check is fast.
8. **When it ends:** the app disconnects from it, and Android then ends it.
   Android does so for every isolated process that serves nobody any more.
   Nothing here depends on code inside the process. The app disconnects:
   - when the screen closes,
   - 5 seconds after the screen has gone from view,
   - on Check, once **Clear** can no longer be undone: its **Undo** has
     ended, or there is a new text, which then gets a new process,
   - at once after every failure,
   - and when Grammar itself ends.

   With the process goes everything that the engine still had in its
   memory. Until then, parts of texts that were checked before on the same
   screen can still be there.
9. **No start by itself.** Android starts a service again when its process
   crashed and the app is still connected. That is why the app disconnects
   at once.
10. **While a check runs** and its screen goes from view for longer than
    5 seconds, the check ends with the process. It starts again when the
    screen shows.

## The request

| Field | Limit |
|---|---|
| Kind of English | 0 to 4 |
| Text, UTF-8 | At most 20,000 characters |

The largest request has under 100,000 bytes. Android allows about 1 MB for
all calls of a process at one time. Our package checks these limits again
and refuses a request outside them.

**The own words stay in the app.** Harper marks them like any word that it
does not know, and the app leaves those findings out
([How a text is checked](../apps/grammar/spec.md#how-a-text-is-checked),
point 7). In a trial with six short texts and 14 own words, no finding was
lost or added by this. Harper with the own words in its list still marked
some of them, such as those with 's.

The app prepares the text first
([How a text is checked](../apps/grammar/spec.md#how-a-text-is-checked),
point 4). Without that, one word of 20,000 letters makes Harper use about
700 MB of memory.

## The answer

An answer is a list of at most 1,000 findings, and a mark that says whether
there were more. Our package sorts them by their place and cuts the list.
The app then checks, before anything shows:

| Value | What the app asks of it | Else |
|---|---|---|
| The whole answer | At most 256 KiB, read to its end with nothing left over | The answer counts as a failure |
| Number of findings | At most 1,000 | Failure |
| Start and end, in characters | Inside the text, the start before the end, in the order of the text | Failure |
| Kind | One of the 21 that are known | Failure |
| Importance | 0 to 255 | Failure |
| Memory tagging, once for each answer | On, off or not known. The Kotlin part of the service adds it. | Failure |
| Message | 1 to 500 characters | Failure |
| Suggestions | At most five, each a change that is known: put this in place, put this after, or remove | Failure |
| Words of a suggestion | At most 200 characters | Failure |
| Any words | No control character, and none that is not visible or turns the direction of writing | A suggestion with one is left out. In a message, each becomes a space. |

1. Our package keeps to the same limits before it answers. It cuts a long
   message, gives the first five suggestions, leaves out a finding that
   marks nothing, and stops the list when the answer is full. So a real
   finding never counts as a failure.
2. A finding shows as plain text. No link in it can be tapped, and no
   formatting is read.
3. **A suggestion changes the text only on a tap**, and only in the marked
   place. The user sees the words first.

## When the engine fails

1. **A fault that Rust notices** (a "panic"). Rust would write a message
   first, and such a message can hold words of the text. On Android it
   would go into the crash log of the phone. So our package sets its own
   handler before anything else. It writes nothing and ends the process at
   once with `_exit`, never with `abort`: Android writes a crash report for
   the second and not for the first. It never tries to go on after such a
   fault.
2. **Arithmetic that overflows** counts as such a fault. The check for it
   is on in the release too.
3. **A fault that the processor notices**, as from memory tagging. Android
   ends the process and writes a crash report, which can hold small parts
   of its memory, and so of a text. Grammar cannot turn this off, and has
   no crash reporter of its own (hard rule 3). Who can read the report:
   - No normal app. Android itself, and system apps with the right to read
     such reports.
   - On GrapheneOS, the user. It can show a notice from which the report
     can be copied.
   - On a phone with Google's services and "Usage & diagnostics" turned on,
     crash data goes to Google. Whether the parts with memory go along was
     not found out. GrapheneOS has none of these by default.
4. **No answer within 20 seconds.** The app gives up on this check.
5. **Too little memory.** Android ends the process. If Android refuses
   memory instead, or if the thread of the engine has used up its stack,
   Rust ends the process with `abort` and never asks our handler. Then
   point 3 holds.

In each case the app disconnects, so that Android ends the process if it
still runs. The app's own process goes on, with the text as it was. What
the user sees, and that nothing starts again by itself, is in
[The engine fails](../apps/grammar/spec.md#the-engine-fails).

## Memory safety

1. **Rust** checks each access to memory in normal code. Code marked
   `unsafe` is where the author takes over that duty. `harper-core` has
   none. About 125 of the packages under it have some. Our own is in one
   file.
2. **Android's allocator.** The engine brings none of its own, so on
   GrapheneOS it uses the hardened one, as every app does.
3. **Memory tagging.** Newer Pixels, from the Pixel 8, can mark each piece
   of memory with a tag and end a program that uses a piece with the wrong
   one. Grammar asks for it for all of its processes, with
   `android:memtagMode="sync"`: the strict form, which stops at the very
   access. GrapheneOS leaves tagging off for apps with native code of
   their own unless the user or the app turns it on. This is how the app
   does.
4. **Settings says whether it is on.** The Kotlin part of the service asks
   Android for the state of its own process (`Os.prctl`) and puts it into
   each [answer](#the-answer). The Pixel 6a and the Pixel Tablet
   have no memory tagging. They show "Not on", and Grammar works.
5. **What today's stable Rust does not offer**: marking jumps and return
   addresses for the processor's checks, and tagging of the stack.
   Unfinished versions of Rust can. Grammar does not use one.
6. The library allows no writable memory that is also code, has its
   address tables read-only after the start, and no fixed address. The
   checks of the APK look for all three. It is aligned to pages of 16 KB.

## Our package

It is in `android/app/grammar/engine/`, and small enough to read in one
sitting.

1. One file for the bytes: it copies the request out of Android's memory
   and the answer back in. It is the only one with `unsafe`. The types for
   it come from `jni-sys`, which holds only their declarations. It is the
   one package besides Harper that our package names.
2. One file for the request and the answer, with their limits.
3. One file for Harper: it runs the rules, and turns what Harper finds into
   the answer.
4. The library offers one function by name, the one that Android calls.
5. Lint warnings are errors, as in Kotlin. `unsafe` outside the one file
   fails the build.

## Packages from others

1. **Only crates.io**, and only versions that are published there. No Git
   address, no path outside our package, no other registry.
2. **Pinned.** `Cargo.lock` names each package with its version and its
   SHA-256. Cargo refuses a file with another one. The build never changes
   that file.
3. **Harper's own choice of versions.** Harper publishes the list of
   versions that its authors test with. Our `Cargo.lock` starts from it.
   Every version is at least one month old when it comes in, but for a fix
   of a security fault.
4. **A list for people**, `packages.txt`: name, version, licence, and
   whether the package is in the app, runs only on the build machine, or
   both. A check makes the list again and compares. So a new package is a
   line in a pull request that cannot be missed.
5. **Licences** are held to a fixed list: MIT, Apache-2.0, BSD, Zlib,
   Unicode-3.0, CC0-1.0, Unlicense and MPL-2.0. Another one fails the check
   and goes to the owner. MPL-2.0 is the licence of three packages. It
   allows this use and asks that the source of those three can be found.
6. **Left out:** Harper's list of synonyms, 25 MB, by building without its
   default parts. Nothing shows synonyms, and it would bring the only C
   code.
7. **What is not done.** Nobody reads the source of 215 packages. The
   sealed process is the answer to that, not trust.
8. **Known faults.** GitHub reads `Cargo.lock` by itself and warns of
   packages with a known security fault, as it does for the libraries of
   the other apps.
9. **A new version of Harper** is a pull request of its own, with the
   changes of `packages.txt` in its description, and a run of all tests on
   this page.

## The build

### The tools

1. Rust, at one stable version, and Google's NDK, which brings the program
   that links the library for Android. The trial build used 1.100.1 and
   r30.
2. Both are pinned in an owner-only folder, `.github/engine-tools/`, with
   the address and the SHA-256 of each file, from `static.rust-lang.org`
   and `dl.google.com`. The Rust and the NDK that GitHub's machines bring
   are not used, and neither is Rust's own installer.
3. The first SHA-256 of a Rust file is recorded after its signature by the
   Rust project was checked. For the NDK, Google publishes an older kind of
   checksum (SHA-1) and no signature, so its first SHA-256 is taken on
   trust, over HTTPS.

### The steps

1. Fetch the tools and check them. Fetch the packages, which Cargo checks.
2. Take the network away.
3. Compile. For a release only `arm64-v8a`, the kind of processor in every
   phone and tablet that Grammar supports. For debug builds also `x86_64`,
   for the emulator tests.
4. Give out the library with its SHA-256.

**The same source gives the same bytes.** The build sets fixed names for
all folders, one fixed number for a package that else picks a random one
while it compiles (`CONST_RANDOM_SEED`), and one compile unit. A trial
build in two different folders gave the same file only with these.

### The jobs

| Job | When | What it may do |
|---|---|---|
| **Engine** | Every pull request and every push to `main` that changes the engine, its settings or its tools, or for which no library is left (point 5), and every release of Grammar | Read the repository. No secret, no cache. |
| **Engine again** | Every release of Grammar | The same, on a second machine |
| **Engine tests** | With **Engine**, for a pull request and a push to `main` | The same. It runs the Rust tests and the lint, and compares `packages.txt` and the rows of the licences with `Cargo.lock`. |

1. Of the packages, 32 run a program of their own while they are built, and
   22 more run inside the compiler. That is code by strangers on the build
   machine. So each of these jobs has a machine for itself.
2. **What could leave such a job besides the library**, and what stops it:
   - The cache that the jobs of the other apps read. A job started by a push
     to `main` may write it, unless it says otherwise. These three jobs set
     `cache-mode: none`, and GitHub then refuses them any cache.
   - The rights of the job itself. The packages are compiled, and the tests
     run, as a user without administrator rights who cannot reach the
     programs and the token of GitHub's runner.
   - A file under another name, added to the same run. Every job that takes
     a file from an earlier one compares its SHA-256 with the value that
     the job which made the file has reported. The release does so already.
     "Sign the previews" has to do it too before Grammar is built there.
3. In a release, **Build** puts the library of **Engine** into the APK, and
   **Rebuild and compare** that of **Engine again**. That job compares the
   two APKs byte for byte already
   ([release.md](../development/release.md)), so a difference in the engine
   stops the release. Both take the library only if its SHA-256 is the one
   that its job reported.
4. The jobs that sign and publish never see the packages, the tools or the
   source of the engine.
5. The checks of every pull request and of every push to `main` build an APK
   of every app, and so need the library too. If nothing of the engine
   changed, they take the one that a run on `main` made from the same
   source, tools and settings, by its SHA-256. GitHub keeps such a file for
   90 days at most. If there is none any more, **Engine** runs, for a pull
   request and for a push to `main` alike. The one from `main` then serves
   the next 90 days. A release never takes an older one.
6. `./gradlew check` needs no engine. Only an APK of Grammar does. Without
   the library that build stops, and says how to get it.
7. **What two equal builds do not show:** that the source is good. They show
   that neither machine changed the result alone.

## The checks of the APK

Rule 1 of the [APK rules](../development/build.md#apk-rules-check) refuses
every native library. For Grammar, and by name for no other app, it becomes:

1. Exactly one library, `lib/arm64-v8a/libgrammar.so`. A debug APK may also
   hold the one for `x86_64`.
2. Its SHA-256 is the one of the job **Engine**.
3. It is stored uncompressed, for pages of 16 KB.
4. It asks for three libraries of Android and no more: `libc`, `libm` and
   `libdl`.
5. It asks for no function outside a committed list. The list has none that
   opens a connection or starts a program. That is no wall: code that was
   taken over could look a function up by its name, or ask Android's kernel
   directly. The sealed process is what refuses it. This check is there to
   notice a new package that wants more than before.
6. It offers one function of ours, and has the three properties of
   [Memory safety](#memory-safety), point 6.
7. The manifest has the service as in
   [The sealed process](#the-sealed-process), point 1, and
   `memtagMode="sync"`.
8. In an APK that ships, no class of Tink and none of `core/crypto` is in
   the code: Grammar holds no key. It uses the words for a damaged file from
   `core/security`, a module that depends on both. The build cuts code that
   nothing uses. If something of it stays, those words move to a module of
   their own.

The library of `androidx.graphics:graphics-path` stays out of Grammar too.

## The licences

1. The **Licences** screen has one row for each package in the app, with
   its name, version, licence and text, under the header "The engine". A
   script makes the rows from the pinned packages, and a check compares
   them.
2. A package that offers a choice of licences is used under Apache-2.0
   where that is one of them, else under MIT.
3. The rows of the packages under MPL-2.0 say where their source is.
4. Harper's word list and its small model come inside its packages, under
   the licence that those packages name.

## Attacks considered

| Attack | What stops it | What is left |
|---|---|---|
| A prepared text runs code in the engine | Rust, the hardened allocator, memory tagging. Then a sealed process for that one screen. | The attacker has the text they made themselves, and false suggestions for it. A text that the user typed or pasted beside it on the same screen, too. |
| A prepared text makes the engine hang or crash | The limits of the text, the 20 seconds, and that the app disconnects at once | That text is not checked |
| A harmful package reads the texts | The sealed process has no network, no files and no way to other apps | It could write parts of a text to the phone's log, which other normal apps cannot read |
| A harmful package gives false suggestions | Each is shown before it is taken, held to its limits, with no hidden characters | A wrong word that the user accepts |
| A harmful package attacks the app through its answer | A short, simple form, read in Kotlin, every value checked | A fault in that small reader |
| A harmful package takes over the build machine | A machine of its own, no secret, read-only access, no cache, no administrator rights, and a SHA-256 for every file that another job takes ([The jobs](#the-jobs), point 2) | A harmful library, which runs sealed |
| A package is exchanged at crates.io | The SHA-256 in `Cargo.lock` | A version that was harmful when it was pinned |
| The library is exchanged between the jobs | Its SHA-256, two builds compared, the rule of the APK | None known without control of GitHub |
| Another app talks to the sealed process | The service is not exported | None known |
| Another app opens **Check grammar** with a text | It is only text, with a limit, on a screen of its own. Nothing goes back without a tap on **Replace**. | The user sees a text that they did not choose |
| Grammar is used to reach the other apps' data | It has no key, no permission of the suite, and no other app gives it anything | None |

### What stays possible

1. Someone who has taken over the engine through a text sees that text, and
   what the user writes on the same screen until its process ends. They see
   no text of another screen and no own words.
2. A harmful package sees every text that is checked, each in a process of
   its own that has no files to keep anything in.
3. Neither has a network. What they can still do is answer: a message or a
   suggestion shows on the screen, and with **Replace** the text goes back
   to the app it came from, after the user has tapped a suggestion and
   **Replace**. Both hold only what that one process saw.
4. To get further, they need a second fault, in Android itself.

## The owner's try

Emulators have no memory tagging and are not GrapheneOS. So the owner tries
Grammar on the Pixel 9 Pro before its first release, for about five
minutes. The session that prepares the release gives the list, with sample
texts to copy, and it works in a browser and on the phone only:

1. In Android's **App info** of Grammar, under **Exploit protection**:
   memory tagging is on, and the compatibility mode is off.
2. In Grammar, **Settings** says "Memory tagging: On".
3. Check the sample texts, one of them close to 20,000 characters.
4. Select words in another app and take **Check grammar**, once with
   **Replace** and once with **Copy**. Share a text to Grammar.
5. Turn the phone during a check. Leave Grammar and come back.

If Grammar crashes, says that it could not check a text, or a notice about
a crash shows, the release waits until the cause is fixed. The answer goes
into the pull request of the release, and no page records it.

## Tests

| Where | What |
|---|---|
| Rust, on the build machine | The request and the answer at each limit and one past it. Each kind has its place. Each kind of English. Places in texts with emoji, joined signs and Georgian letters. |
| Rust, with random and prepared texts | Many thousand texts made of words, signs and random characters, with a fixed start number: no fault, and no place outside the text. The slow and the large ones by name: brackets, apostrophes and emoji only, one letter again and again. |
| Kotlin, on the build machine | The reader of the answer with cut, longer and random bytes: always a clean failure, never a crash of the app |
| The emulator | The real engine in the sealed process, on both Android versions: a check from end to end |
| The emulator | A test service that is sealed in the same way tries to open Grammar's database, its files, a network connection and the Keystore: each is refused |
| The emulator | The engine ends in the middle of a check, gives no answer, and gives a broken one: the app goes on, and there is no new start by itself |
| The emulator | An engine that never ends by itself: its process is gone after each case of [The sealed process](#the-sealed-process), point 8 |
| The emulator | Check and a text from another app at the same time: two processes with two user IDs |
| The emulator | A fault in Rust while a known text is checked: no part of that text is in Android's log, and Android notes that the process ended by itself, with no crash and no crash report |
| The checks of the build | Each point of [The checks of the APK](#the-checks-of-the-apk), with an APK that breaks it |

What makes the engine fail on purpose for these tests is in debug builds
only.

## Owner-only files

The build of Grammar needs changes to files that only the owner can ask
for. The session that builds it asks for each with a sentence to copy:

1. `.github/engine-tools/`, new: the pinned tools.
2. The workflows for pull requests, previews and releases: the three jobs.
   The emulator jobs also get Grammar's tests, and "Sign the previews" gets
   the comparison of the SHA-256.
3. `.github/CODEOWNERS`: `Cargo.toml`, `Cargo.lock`, Cargo's settings,
   `packages.txt` and the list of allowed functions become owner-only, as
   the checksums of the other libraries are.
4. The APK rules check, the plugin for apps and their tests.
5. `android/settings.gradle.kts`: Grammar's modules.
6. `CLAUDE.md`: that the packages of the engine are pinned in `Cargo.lock`
   and `packages.txt` instead of the two files that hard rule 5 names, and
   the command that builds the engine.

## Assumptions

1. 5 seconds until the app disconnects, 20 seconds for one check, and the
   limits of the answer.
2. The engine loads once for a screen and stays while it shows, rather than
   one process for each check. A new one each time would take half a second
   or more on each pause in typing. Two screens side by side need the memory
   twice.
3. One month as the least age of a package.
4. The names of the folders and files.
5. `packages.txt` and the licence rows are made by a small script of our
   own, so that no further tool has to be trusted.

## Open

1. **Speed and memory on the phones**, with memory tagging on
   ([the specification](../apps/grammar/spec.md#open), points 1 and 2).
2. **How the network is taken away** while the engine compiles on GitHub's
   machines. The build tries it first. If it cannot be done, it is a
   question to the owner.
3. **Whether a later version of Harper needs the owner's try again.**
   Decided when the first one comes. What bears on it: the emulators run the
   library for `x86_64`, so no automatic test runs the one that ships, for
   `arm64-v8a`. From the second release on, users would be the first to run
   it. The build tries to run the Rust tests on one of GitHub's ARM machines
   too. That tests the same source on the same kind of processor, but not
   the library itself.
4. **Where Harper's authors took the word list and the training texts of
   the model from** was not checked. The packages name one licence for all
   of it.
