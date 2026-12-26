# 0011 No native code, Grammar exception

- Status: Accepted. Its sentence on the GrapheneOS checklist superseded
  by [0039](0039-no-manual-checklist-for-a-release.md). "No language model"
  in point 2 narrowed by
  [0058](0058-grammar-runs-harper-sealed-and-holds-no-key.md), point 5.
- Date: 2026-11-10
- Source: [plan](../plan/PLAN.md) sections 2 (decision 7), 3 and 16, the
  owner's review of
  [pull request 4](https://github.com/shkriuss/shkriuss.app/pull/4), and the
  owner's decision on
  [pull request 5](https://github.com/shkriuss/shkriuss.app/pull/5)
  (point 4)

## Context

- The database driver was chosen with no bundled native code (section 3,
  and [0004](0004-room-on-system-sqlite-no-sqlcipher.md)).
- Every release is checked on GrapheneOS with the hardened memory
  allocator and memory tagging on, and native code debugging blocked
  (section 16).

## Decision

1. No native libraries and no JNI in any app or module.
2. The one exception is Grammar, `android/app/grammar`. It uses the Harper
   engine, written in Rust. It runs on the device, with no language model.
3. Grammar is the only app with native code. It is built last, in Phase 9.
4. Native code that a library brings in is left out of the APK. It is
   never a second exception. Today this is the JNI library of
   `androidx.graphics:graphics-path`, which Compose UI depends on.

## Options rejected

- **A language model for Grammar.** On-device models are large, and their
  runtimes are C++. A hosted model would send text to a third party.
- **Allowing the JNI library of `androidx.graphics:graphics-path` as a
  second exception.** The plan allows no C or C++. GrapheneOS turns memory
  tagging on by default only for user-installed apps without native
  libraries.

## Consequences

- Every other app and module ships no native code. Every APK build checks
  this and fails if a `.so` file gets in
  ([build.md](../development/build.md#apk-rules-check)).
- Compose loads the graphics-path library only when code walks through a
  `Path`. Without the library, that code would crash on every Android
  version. A second build check reads every class an app runs and fails if
  any can reach that library. If it fails, stop and ask the owner. Details
  in [build.md](../development/build.md#native-code-from-compose).
- Before any Grammar code, its Rust build, its supply chain and its memory
  tagging tests need their own design doc and the owner's approval
  ([PROMPTS.md](../development/PROMPTS.md)). That doc is
  [Grammar's engine](../architecture/grammar-engine.md).
- Grammar passes the same GrapheneOS checklist as every other app. See
  [0002](0002-grapheneos-first-minimum-android-13.md).
  - Superseded by [0039](0039-no-manual-checklist-for-a-release.md),
    on 2026-11-15: no release waits for a manual checklist. 0039 is
    decided again before the first release of Grammar, because of its
    native code. [0058](0058-grammar-runs-harper-sealed-and-holds-no-key.md),
    point 7, decides it.
- No WebView and no runtime code loading are in
  [0019](0019-no-webview-no-runtime-code-loading.md).
