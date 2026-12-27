# Trades

Documents for Trades (`app.shkriuss.trades`): a journal of your trades,
with the prices and fees you type, why you made each trade, its result
and what you learned.

Pages:

- [Specification](spec.md): every screen, how a result is worked out, the
  data and its limits, deleting and the wipe, what happens when something
  goes wrong, backup contents, sync, permissions and TalkBack notes, and
  what is out of scope for version 1.

Decisions:

- [ADR 0052](../../adr/0052-prices-and-quantities-as-hundred-millionths.md):
  prices and quantities as whole hundred-millionths.
- [ADR 0048](../../adr/0048-money-as-whole-minor-units.md): money as
  whole minor units.

Code:

- `android/feature/trades`: the data and logic. The screens, backup and
  restore and sync come next.
- `android/app/trades`: the app. Until the screens come, it shows one
  line.
- What changed:
  [CHANGELOG.md](../../../android/app/trades/CHANGELOG.md).
- How the modules fit together:
  [modules.md](../../architecture/modules.md).
