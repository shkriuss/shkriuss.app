# Trades changelog

Trades (`app.shkriuss.trades`) is a journal of your trades: what you
bought and sold at the prices and fees you type, why you did it, what came
of it and what you learned. Its specification is
[docs/apps/trades/spec.md](../../../docs/apps/trades/spec.md).

## Unreleased

Not released yet.

- The app starts, and shows one line: "Trades' screens are not built
  yet." The screens replace it.
- Everything Trades stores is in place, behind the screens that come next:
  trades, their buys and sells, and the currency that new trades start
  in, in one database on the phone.
- Prices and quantities are whole numbers of hundred-millionths, and
  amounts whole cents, never floating point. A value is worked out exactly
  and rounded once.
- The result of a trade is its sells, minus its buys, minus every fee,
  once as much was sold as bought. Before that the trade is open and has
  none. Nothing is converted between currencies.
- The rules of the specification work as plain code, with tests: the
  limits of every value; the list, with open trades first and closed ones
  by month; Results, with each currency on its own, which moves to the new
  year on 1 January; and the three forms, which ask before they close with
  changes and write only what you changed.
- Deleting a trade, or one buy or sell, offers **Undo**. When the Undo
  ends, what was deleted is wiped. At every start Trades wipes what a stop
  left.
- Every screen of Trades is behind the app lock, and a test checks it for
  every screen, from now on.
- Permissions: the two of the app lock's screens
  ([permissions.md](../../../docs/security/permissions.md#trades-appshkriusstrades)).
  No network, no notifications, no storage. Trades never looks up a
  price.
- No other app can reach any part of Trades but its screen, the two parts
  of the handover between apps and the courier provider of sync. The
  handover gives nothing, since Trades keeps no recovery key yet, and the
  courier provider answers nothing until Trades syncs.
