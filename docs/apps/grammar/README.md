# Grammar

Documents for Grammar (`app.shkriuss.grammar`): check English text on
your phone, with nothing sent anywhere and nothing of the text kept.

Pages:

- [Specification](spec.md): every screen, which text Grammar sees and
  what happens to it, how a text is checked, your own words, the data and
  its limits, what happens when something goes wrong, permissions and
  TalkBack notes, and what is out of scope for version 1.
- [Grammar's engine](../../architecture/grammar-engine.md): the security
  design of the one piece of native code in the suite: the sealed process
  it runs in, the packages it is made of, how it is built and checked, and
  what a phone has to show before the first release.

Decisions:

- [ADR 0011](../../adr/0011-no-native-code-grammar-exception.md): no
  native code, but for Grammar.
- [ADR 0058](../../adr/0058-grammar-runs-harper-sealed-and-holds-no-key.md):
  Grammar runs Harper in a sealed process and holds no key.
- [ADR 0059](../../adr/0059-how-grammars-engine-is-built.md): how
  Grammar's engine is built.

Code, once it is built:

- `android/feature/grammar`: the screens, the rules for what is shown,
  the own words and the settings. No native code.
- `android/app/grammar`: the app, the sealed process and the Rust code.
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
