# 0059 How Grammar's engine is built

- Status: Accepted
- Date: 2026-12-26
- Source: the security design of Grammar's engine
  ([grammar-engine.md](../architecture/grammar-engine.md)). On 2026-12-26
  the owner chose to take Harper as it is published, at one fixed version,
  with every package pinned by its checksum and listed, and all of it built
  from source, and agreed to the plan by which a release builds the engine
  twice and compares. Claude proposed the rest.

## Context

- Hard rule 5 of [CLAUDE.md](../../CLAUDE.md): a dependency is pinned and
  needs a decision record. A tool outside Gradle is pinned with checksums in
  an owner-only folder. Gradle's own check of dependencies
  ([0020](0020-dependency-verification.md)) does not see Rust packages.
- Harper is published only as source for Rust. Rust's tool Cargo fetches it
  and what it needs.
- Of the packages, 32 run a program while they are built, and 22 run inside
  the compiler.
- A release is built twice and compared byte for byte
  ([0014](0014-release-flow-and-reproducible-builds.md)).
- A trial build with Rust 1.100.1 and the NDK r30 gave a library of 8 MB,
  with no C code in it. Two builds in different folders gave the same file
  only with fixed folder names and a fixed number in `CONST_RANDOM_SEED`.
- The machines of GitHub bring a Rust and an NDK of their own, and change
  them without notice.

## Decision

1. **All of the engine is built from source, in GitHub Actions.** No
   ready-made library is fetched, and none is committed.
2. **Packages come only from crates.io**, pinned in `Cargo.lock` with their
   SHA-256. That file starts from the one that Harper publishes. No Git
   address, no changed copy.
3. **The packages are listed for people** in `packages.txt`, with version,
   licence and use. A check compares it with `Cargo.lock`, and holds the
   licences to a fixed list.
4. **A version is at least one month old** when it comes in, but for a fix
   of a security fault.
5. **The tools are Rust, a stable version, and Google's NDK**, fetched from
   their makers and pinned by SHA-256 in the owner-only folder
   `.github/engine-tools/`. Not the ones on GitHub's machines.
6. **The engine is built in a job of its own**, with no secret, no cache and
   rights to read only, as a user without administrator rights, and with no
   network once everything is fetched. Other jobs take only the library, by
   its SHA-256. The Rust tests run in another job of the same kind.
7. **A release builds the engine twice**, on two machines without a cache.
   The first library goes into the first build of the app and the second
   into the second. The comparison of the two that every release has then
   covers the engine too.
8. **The APK rules check allows Grammar exactly this one library**, by its
   SHA-256, and no other app any.
9. **Our own Rust code** has one function for Android, and one file in which
   `unsafe` is allowed. Its one package besides Harper is `jni-sys`, which
   declares the types that Android uses.

## Options rejected

- **A ready-made library**, from Harper or anyone else. Nobody could tell
  what is in it. It would also not pass the comparison.
- **Committing the library to the repository.** A change to it could not be
  read in a pull request.
- **Copying the source of all packages into the repository.** Nobody would
  read it, and the checksums give the same guarantee.
- **Building the engine inside the Gradle build.** Programs of 32 packages
  would run on the machine that builds the app, and Gradle would need one
  more plugin.
- **An unfinished version of Rust**, for more of the processor's checks. It
  changes daily, and its results are tested less.
- **A tool for checking packages**, such as `cargo-deny`. It is one more
  program with many packages of its own. GitHub's warnings and a small
  script do what is needed.

## Consequences

- Two equal builds show that no single machine changed the engine. They do
  not show that the source is good. The sealed process
  ([0058](0058-grammar-runs-harper-sealed-and-holds-no-key.md)) is the
  answer to a harmful package.
- The first checksum of the NDK is taken on trust, since Google publishes no
  signature for it.
- The build needs changes to owner-only files. They are listed in
  [Owner-only files](../architecture/grammar-engine.md#owner-only-files).
- A new version of Harper, Rust or the NDK is a pull request of its own.
- Whether GitHub's machines can take the network away from the compiler is
  not tried yet. If not, it is a question to the owner.
