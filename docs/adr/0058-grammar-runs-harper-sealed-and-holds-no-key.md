# 0058 Grammar runs Harper in a sealed process and holds no key

- Status: Accepted
- Date: 2026-12-26
- Source: the specification of Grammar
  ([spec.md](../apps/grammar/spec.md)) and the security design of its engine
  ([grammar-engine.md](../architecture/grammar-engine.md)). On 2026-12-26
  the owner chose the recommended answer to each of five questions: which
  text Grammar sees, whether it keeps any, whether it gets the recovery
  key, Harper as it is published with its small trained model, and a try on
  the owner's phone before the first release. The owner also agreed to the
  plan with the sealed process. Claude proposed the rest.

## Context

- Grammar is the one app with native code
  ([0011](0011-no-native-code-grammar-exception.md)). Its engine is Harper,
  written in Rust. 0011 says it runs with no language model.
- `harper-core` 3.2.0 brings about 215 packages by others. About 125 of
  them have code in which Rust does not check each access to memory.
- It also brings a small neural network of 0.8 MB, which marks groups of
  words that belong together. It cannot be left out without changing
  Harper.
- Harper knows only English.
- Every other app holds the recovery key once it is needed. That key opens
  the backups of all apps and the synced data.
- Android can run a part of an app in a process with no permission, no
  network and no files (`android:isolatedProcess`).
- Android has a menu entry for selected text, a list for shared text, and a
  service for spell checkers. A spell checker gets the sentences typed in
  other apps.
- An emulator has no memory tagging. [0039](0039-no-manual-checklist-for-a-release.md)
  asks to decide again on a check by hand before Grammar's first release.

## Decision

1. **The engine runs in a sealed process**: isolated, not exported, with
   nothing but the text and the kind of English. Each screen with a text
   has a process of its own, and the own words never go into one. The
   app's own process never loads native code, and trusts no answer. The app
   ends such a process by disconnecting from it, so its end does not depend
   on the engine.
2. **Grammar never holds a key.** It has no recovery key, and so no
   encrypted backup, no app lock, no sync and no handover to another app.
   It does not use `core/crypto`.
3. **Grammar sees only text that it is given**: typed or pasted, shared, or
   selected in another app and sent with **Check grammar**. It is not a
   spell checker of the phone.
4. **No text is stored.** It is in memory only. What Grammar stores is the
   own words and two settings, protected by Android's encryption. The own
   words can be saved to a plain text file and read from one.
5. **Harper is used exactly as published**, at one fixed version. Its small
   trained model is accepted. "No language model" in 0011 means from here
   on: no model that writes text, and none that is fetched or runs
   elsewhere.
6. **Memory tagging is asked for in its strict form** for all of Grammar's
   processes. Settings says whether it is on.
7. **The owner tries Grammar on a phone with memory tagging before its
   first release**, with the list in
   [The owner's try](../architecture/grammar-engine.md#the-owners-try). This
   is what 0039, point 4, left to decide for Grammar. No later release and
   no other app waits for a try by hand.

## Options rejected

- **The engine in the app's own process.** A fault in it would reach the
  own words, the database and the text on the screen, and a crash would
  take the text along.
- **One sealed process for all of Grammar.** A text that another app
  prepared could then reach the text on Check.
- **The own words in the engine's word list.** Every text from another app
  would be checked beside them. Leaving their findings out in the app did as
  well in a trial.
- **A spell checker of the phone.** It would see what is typed in most
  apps, and run all the time. It can be added later.
- **Keeping the last text, or a list of texts.** It would make Grammar one
  more place with private text, and that needs the lock and the backup.
- **The recovery key in Grammar, for a backup and the lock.** The key to
  everything would be in the one app with 215 packages by others, for a
  list of words.
- **Harper without its model.** It needs a changed copy of Harper, to be
  carried along with each new version, and some of Harper's rules use what
  the model finds.
- **No try on a phone.** What only a phone with memory tagging shows would
  first be seen in a public release.

## Consequences

- Someone who takes over the engine through a text sees the text of that one
  screen, and no own words. There is no network to send it with and no file
  to keep it in. What is left is the answer: words on the screen, and with
  **Replace**, after the user's taps, the text for the app that sent it.
- Whoever holds the unlocked phone can open Grammar and see the own words.
- After a loss of the phone the own words are gone, unless they were saved
  to a file.
- Grammar is outside
  [0035](0035-recovery-key-when-first-needed.md): its pattern for the
  recovery key is for apps that have one.
- [0011](0011-no-native-code-grammar-exception.md) and
  [0039](0039-no-manual-checklist-for-a-release.md) are marked. The rest of
  both stays.
- Whether a later version of Harper needs another try is open. It is
  decided when the first one comes.
